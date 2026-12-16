package app.write.core.scan

import java.time.LocalDate

/** A receipt read from a photo: where, how much, when, and a guess at the category. */
data class FoundReceipt(val shop: String, val cents: Long, val currency: String?, val date: LocalDate?, val category: String)

/** A bill read from a photo: who to pay, how much (if it says), and when it's due. */
data class FoundBill(val payee: String, val cents: Long?, val currency: String?, val due: LocalDate)

/** A handwritten (or printed) page read as a list: its items, and which of them the reader was unsure of. */
data class FoundList(val items: List<String>, val unsure: Set<Int>)

/**
 * 1.6.4: reading scans into the planner. A receipt goes into Spending, a bill into Bills due (with a reminder before
 * it's due), a list into to-dos. Everything works on the text the on-device reader found; nothing is sent anywhere.
 */
object PlannerScan {
    private val amount = Regex("(?<![\\d.,])(\\d{1,3}(?:[,\\s]\\d{3})+|\\d{1,7})[.,](\\d{2})(?![\\d])")
    private val currencies = listOf("AED" to "AED ", "DHS" to "AED ", "DH" to "AED ", "GBP" to "£", "£" to "£", "USD" to "$", "$" to "$", "EUR" to "€", "€" to "€",
        "INR" to "₹", "₹" to "₹", "RS." to "₹", "SAR" to "SAR ", "QAR" to "QAR ")
    private val totalWords = Regex("\\b(grand total|total amount|total due|amount due|balance due|amount payable|net amount|total to pay|to pay|total)\\b", RegexOption.IGNORE_CASE)
    private val notTotal = Regex("\\b(sub ?-?total|total (items|qty|quantity|savings|discount|vat|tax)|vat|tax|change|savings|discount|points)\\b", RegexOption.IGNORE_CASE)
    private val dueWords = Regex("\\b(due date|payment due|due by|due on|pay by|pay before|payable by|due)\\b", RegexOption.IGNORE_CASE)
    private val billWords = Regex("\\b(bill|invoice|statement|account number|account no|customer number|meter|direct debit|utility)\\b", RegexOption.IGNORE_CASE)
    private val dotted = Regex("\\b(\\d{1,2})[.\\-](\\d{1,2})[.\\-](\\d{4}|\\d{2})\\b")
    private val noise = Regex("(?i)^(tax invoice|invoice|receipt|digital receipt|cash sale|welcome|thank you.*|phone.*|tel.*|vat.*|t\\.?r\\.?n.*|trn.*|www\\..*|.*@.*|\\d[\\d\\s:/.\\-]*)$")

    private val categories = listOf(
        "Groceries" to listOf("grocer", "supermarket", "market", "mart", "tesco", "sainsbury", "aldi", "lidl", "asda", "morrisons", "waitrose", "co-op", "carrefour", "lulu", "spinneys", "union coop", "choithrams", "dmart", "bigbasket"),
        "Eating out" to listOf("restaurant", "rest-", "cafe", "café", "coffee", "kitchen", "pizza", "burger", "grill", "bar ", "pub", "dine in", "take away", "takeaway", "starbucks", "costa", "mcdonald", "kfc", "subway", "chicking", "bakery"),
        "Transport" to listOf("bus", "metro", "rail", "train", "taxi", "uber", "careem", "fuel", "petrol", "diesel", "parking", "rta", "transport", "ticket", "fare", "station"),
        "Health" to listOf("pharmacy", "chemist", "boots", "clinic", "medical", "hospital", "dental", "aster", "life pharmacy"),
        "Home" to listOf("hardware", "ikea", "home centre", "furniture", "ace "),
        "Clothes" to listOf("fashion", "apparel", "shoes", "zara", "h&m", "primark", "uniqlo"),
    )

    private fun rowsOf(lines: List<TextLine>): List<String> = Layout.rows(lines).map { r -> r.joinToString(" ") { it.text.trim() }.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }

    private fun cents(m: MatchResult): Long = (m.groupValues[1].replace(Regex("[,\\s]"), "") + m.groupValues[2]).toLong()

    /** Amounts on a row, leaving out dates (25.11.2026) and times (07:21:45) that look like them. */
    private fun amounts(s: String): List<Long> = amount.findAll(s.replace(dotted, " ").replace(Regex("\\b\\d{1,2}:\\d{2}(:\\d{2})?\\b"), " ")).map(::cents).toList()

    fun currencyIn(text: String): String? {
        val up = text.uppercase()
        return currencies.firstOrNull { (k, _) -> if (k.length == 1 || k == "RS.") up.contains(k) else Regex("\\b$k\\b").containsMatchIn(up) }?.second
    }

    /** A date on a receipt or bill: "19/05/2025", "25.11.2026", "2026-12-24", "24 Dec 2026", "Dec 24". */
    fun dateIn(text: String, today: LocalDate): LocalDate? {
        dotted.find(text)?.let { m ->
            val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt(); val y = m.groupValues[3].toInt().let { if (it < 100) 2000 + it else it }
            runCatching { LocalDate.of(y, mo, d) }.getOrNull()?.let { return it }
        }
        return Events.date(text, today)?.first
    }

    /** The shop: the first line near the top that reads like a name. */
    private fun shopOf(rows: List<String>): String = rows.take(6).firstOrNull { r ->
        r.count(Char::isLetter) >= 3 && !noise.matches(r.trim()) && amount.find(r) == null && !totalWords.containsMatchIn(r)
    }?.trim()?.take(60) ?: "Receipt"

    fun category(text: String): String {
        val t = text.lowercase()
        return categories.firstOrNull { (_, words) -> words.any { t.contains(it) } }?.first ?: "Shopping"
    }

    fun receipt(lines: List<TextLine>, today: LocalDate): FoundReceipt? {
        val rows = rowsOf(lines)
        if (rows.isEmpty()) return null
        val all = rows.joinToString("\n")
        // The total: on a row that says so (not a subtotal, VAT or change), else on the row under it; else the largest amount.
        var total: Long? = null
        for ((i, r) in rows.withIndex()) {
            if (!totalWords.containsMatchIn(r) || notTotal.containsMatchIn(r.replace(totalWords, ""))) continue
            if (Regex("(?i)sub ?-?total").containsMatchIn(r)) continue
            val a = amounts(r).lastOrNull() ?: rows.getOrNull(i + 1)?.let { amounts(it).lastOrNull() } ?: continue
            if (Regex("(?i)grand total|total amount|amount due|total due|to pay").containsMatchIn(r)) { total = a; break }
            if (total == null) total = a
        }
        // No total line (a ticket): an amount with a currency beside it, else the largest one.
        if (total == null) total = rows.filter { !notTotal.containsMatchIn(it) && currencyIn(it) != null }.flatMap(::amounts).maxOrNull()
            ?: rows.filter { !notTotal.containsMatchIn(it) }.flatMap(::amounts).maxOrNull()
        if (total == null || total <= 0) return null
        val shop = shopOf(rows)
        return FoundReceipt(shop, total, currencyIn(all), rows.firstNotNullOfOrNull { dateIn(it, today) }, category(all))
    }

    /** A bill: it has to say when it's due. */
    fun bill(lines: List<TextLine>, today: LocalDate): FoundBill? {
        val rows = rowsOf(lines)
        val all = rows.joinToString("\n")
        if (!billWords.containsMatchIn(all) && !Regex("(?i)due date|payment due|pay by").containsMatchIn(all)) return null
        var due: LocalDate? = null
        for ((i, r) in rows.withIndex()) {
            if (!dueWords.containsMatchIn(r)) continue
            due = dateIn(r.substring(dueWords.find(r)!!.range.first), today) ?: rows.getOrNull(i + 1)?.let { dateIn(it, today) }
            if (due != null) break
        }
        due ?: return null
        val cents = rows.firstNotNullOfOrNull { r -> if (Regex("(?i)amount due|total due|balance due|amount payable|total to pay|new balance|total").containsMatchIn(r) && !notTotal.containsMatchIn(r)) amounts(r).lastOrNull() else null }
        return FoundBill(shopOf(rows).takeIf { it != "Receipt" } ?: "Bill", cents, currencyIn(all), due)
    }

    private val bullet = Regex("^\\s*(?:[-–—•*·>o□☐▢◻❑]|\\[\\s?[xX✓]?\\s?]|\\(\\s?\\)|\\d{1,2}[.)])\\s+")

    /** A page read as a list: two or more lines that start like list items (-, •, ☐, [ ], 1.) become to-dos. */
    fun list(lines: List<TextLine>, unsureBelow: Float = 0.6f): FoundList? {
        val rows = Layout.rows(lines)
        val items = ArrayList<String>(); val unsure = HashSet<Int>()
        for (r in rows) {
            val text = r.joinToString(" ") { it.text.trim() }.trim()
            if (bullet.containsMatchIn(text)) {
                val item = text.replace(bullet, "").trim()
                if (item.isNotEmpty()) { if (r.any { it.confidence < unsureBelow }) unsure += items.size; items += item }
            } else if (items.isNotEmpty() && text.isNotEmpty() && text.first().isLowerCase()) {
                // A long item that ran onto the next line.
                items[items.size - 1] = items.last() + " " + text
            }
        }
        return if (items.size >= 2) FoundList(items, unsure) else null
    }
}
