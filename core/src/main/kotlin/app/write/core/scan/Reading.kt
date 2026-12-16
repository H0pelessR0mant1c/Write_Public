package app.write.core.scan

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * A piece of text read from a picture, where it was (fractions of the picture, 0..1), how sure the reader was (0..1)
 * and, if the reader saw one, the accent colour drawn just left of it (a speaker's bar in a game's dialogue log).
 */
data class TextLine(
    val x0: Float, val y0: Float, val x1: Float, val y1: Float,
    val text: String, val confidence: Float = 1f, val accent: Long? = null,
) {
    val height get() = y1 - y0
    val cy get() = (y0 + y1) / 2
}

/** One message of a conversation: who said it (null if the name wasn't in view), their colour, and the words. */
data class Message(val speaker: String?, val colour: Long?, val text: String, val cutOff: Boolean = false)

/** One post of a thread (a social post and its replies). */
data class Post(val name: String, val handle: String, val text: String, val reply: Boolean)

/**
 * What a picture's text looks like once its layout is understood. All of it runs on the device, on text that was
 * read on the device; nothing here touches the network.
 */
sealed interface Reading {
    /** Name + line cards (a game's dialogue log, a chat): written out as `Name: line`. */
    data class Conversation(val messages: List<Message>) : Reading
    /** A post with replies: `Name (@handle): text`, replies under it. */
    data class Thread(val posts: List<Post>) : Reading
    /** Anything else: lines top to bottom; [folded] says how many times a folded line appeared. */
    data class Plain(val lines: List<String>, val folded: Map<Int, Int> = emptyMap()) : Reading

    /** The reading as plain text for a note (speaker colours are applied by the editor, not here). */
    fun text(): String = when (this) {
        is Conversation -> messages.joinToString("\n") { m ->
            val line = if (m.cutOff) "${m.text} (cut off)" else m.text
            if (m.speaker != null) "${m.speaker}: $line" else line
        }
        is Thread -> posts.joinToString("\n") { p -> (if (p.reply) "↳ " else "") + "${p.name} (${p.handle}): ${p.text}" }
        is Plain -> joinBroken(lines)
    }

    companion object {
        private val brokenEnd = Regex("\\p{Ll}{2,}[-\u00AD]$")
        /**
         * A word split across lines by a hyphen ("im-" then "peachment ...") is put back together; a dash with space
         * before it, or a next line that starts with a capital or a digit, is left as it is.
         */
        fun joinBroken(lines: List<String>): String {
            val out = StringBuilder()
            for ((i, l) in lines.withIndex()) {
                val prev = lines.getOrNull(i - 1)?.trimEnd()
                val glue = prev != null && brokenEnd.containsMatchIn(prev) && l.trimStart().firstOrNull()?.isLowerCase() == true
                if (i > 0) { if (glue) out.setLength(out.length - 1) else out.append('\n') }
                out.append(if (glue) l.trimStart() else l)
            }
            return out.toString()
        }
    }
}

object Layout {
    private val nameRx = Regex("^[\\p{Lu}][\\p{L}'’.\\-]{0,15}( [\\p{Lu}][\\p{L}'’.\\-]{0,15}){0,2}$")
    private val handleRx = Regex("@[A-Za-z0-9_]{2,30}")
    private val metaToken = Regex("^(\\d[\\d.,:/]*[kmb]?|am|pm|views?|likes?|replies|reposts?|\\d+[smhdw]|·|•|\\|)$", RegexOption.IGNORE_CASE)
    /** A row of counts, times and dates under a post ("7:04 AM · 1/2/26 · 10K Views", "52 98 13K"). */
    private fun isMeta(t: String): Boolean {
        val tokens = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        // Icons beside the counts come out as stray letters ("ll", "W"): allowed if short and outnumbered.
        val meta = tokens.count { metaToken.matches(it) }
        return tokens.all { metaToken.matches(it) || it.length <= 2 || it.length == 3 && it.none(Char::isUpperCase) } && meta * 2 >= tokens.size
    }
    private val chrome = setOf("follow", "following", "most relevant replies", "show more replies", "reply", "translate post")

    /** Works out what kind of text this is and lays it out. [lines] are the pieces read from one picture. */
    fun read(lines: List<TextLine>): Reading {
        val clean = lines.filter { it.text.isNotBlank() && it.text.any(Char::isLetterOrDigit) }.map(::withoutBar)
        conversation(clean)?.let { return it }
        thread(clean)?.let { return it }
        return plain(clean)
    }

    private val bar = Regex("^[|Il!¦]\\s?(?=\\p{Lu}\\p{Ll})")

    /**
     * A speaker's bar drawn right before a name is often read as "I" or "|" ("I Jien", "|Jin"): taken off when what's
     * left looks like a name.
     */
    internal fun withoutBar(l: TextLine): TextLine {
        val t = l.text.trim()
        val m = bar.find(t) ?: return l
        val rest = t.substring(m.range.last + 1).trim()
        val name = rest.split(' ').first()
        // Only when the rest starts with a name-like word and isn't an ordinary sentence starting with "I".
        if (t.startsWith("I ") && rest.split(' ').size > 1) return l
        return if (name.matches(nameRx)) l.copy(text = rest) else l
    }

    /** Lines grouped into rows (pieces that overlap vertically), left to right within a row. */
    fun rows(lines: List<TextLine>): List<List<TextLine>> {
        val rows = ArrayList<MutableList<TextLine>>()
        for (l in lines.sortedBy { it.cy }) {
            val r = rows.lastOrNull()
            val ref = r?.first()
            if (ref != null && l.cy > ref.y0 && l.cy < ref.y1) r.add(l) else rows.add(mutableListOf(l))
        }
        return rows.map { r -> r.sortedBy { it.x0 } }
    }

    internal fun conversation(lines: List<TextLine>): Reading.Conversation? {
        val sorted = lines.sortedBy { it.y0 }
        val names = sorted.filter { it.text.trim().matches(nameRx) && it.text.trim().length <= 24 && !isHeader(it) }
        // Names sit in one column: the biggest group of name-like lines with nearly the same left edge.
        val column = names.map { n -> names.filter { kotlin.math.abs(it.x0 - n.x0) < 0.035f } }.maxByOrNull { it.size } ?: return null
        if (column.size < 3) return null
        val distinct = column.map { it.text.trim() }.toSet()
        if (distinct.size > 6 || distinct.size == column.size) return null
        // Each name must have something under it before the next name.
        val heads = column.sortedBy { it.y0 }
        val messages = ArrayList<Message>()
        val first = heads.first()
        val before = sorted.filter { it.y1 <= first.y0 + 0.002f && it !in column && !isHeader(it) && it.x0 >= first.x0 - 0.06f && it.text.trim().length > 1 }
        if (before.isNotEmpty()) messages += Message(null, null, join(before), cutOff = true)
        var withText = 0
        for ((i, h) in heads.withIndex()) {
            val end = heads.getOrNull(i + 1)?.y0 ?: 2f
            val body = sorted.filter { it !== h && it !in column && it.y0 >= h.y1 - 0.004f && it.y0 < end - 0.002f && it.x0 >= h.x0 - 0.06f }
                .filter { it.text.trim().length > 1 || it.text.trim() == "…" || it.text.trim().all { c -> c == '.' } }
            if (body.isNotEmpty()) withText++
            val cut = i == heads.lastIndex && body.isNotEmpty() && body.maxOf { it.y1 } > 0.975f
            messages += Message(h.text.trim(), h.accent, join(body).ifEmpty { "…" }, cutOff = cut)
        }
        if (withText < heads.size - 1) return null
        return Reading.Conversation(messages)
    }

    internal fun thread(lines: List<TextLine>): Reading.Thread? {
        val rows = rows(lines).map { r -> r to r.joinToString(" ") { it.text.trim() } }
        val heads = rows.indices.filter { handleRx.containsMatchIn(rows[it].second) }
        if (heads.isEmpty()) return null
        val posts = ArrayList<Post>()
        for ((k, i) in heads.withIndex()) {
            val row = rows[i].second
            val handle = handleRx.find(row)!!.value
            var name = row.substringBefore(handle).trim().trimEnd('·', ' ').split(' ').filter { it.lowercase() !in chrome }.joinToString(" ")
            if (name.isEmpty() && i > 0 && (k == 0 || heads[k - 1] < i - 1)) name = rows[i - 1].second.trim().split(' ').filter { it.lowercase() !in chrome }.joinToString(" ")
            val stop = heads.getOrNull(k + 1)?.let { n -> if (n > 0 && !rows[n].second.substringBefore(handleRx.find(rows[n].second)!!.value).any(Char::isLetter)) n - 1 else n } ?: rows.size
            val body = (i + 1 until stop).map { rows[it].second }
                .filter { t -> t.lowercase() !in chrome && !isMeta(t) }
            posts += Post(name.ifEmpty { handle }, handle, body.joinToString(" ").trim(), reply = k > 0)
        }
        if (posts.all { it.text.isBlank() }) return null
        return Reading.Thread(posts.filter { it.text.isNotBlank() })
    }

    /**
     * Plain text, with large repeats folded: when the same big text appears more than once on a picture (the same word
     * on four window panes), it's kept once. Small repeats (units in a table) are left alone.
     */
    internal fun plain(lines: List<TextLine>): Reading.Plain {
        val big = lines.filter { it.height >= 0.04f }
        val seen = HashMap<String, TextLine>(); val counts = HashMap<String, Int>()
        val drop = HashSet<TextLine>()
        for (l in big.sortedBy { it.y0 }) {
            val k = norm(l.text); if (k.length < 2) continue
            if (seen.containsKey(k)) { drop += l; counts.merge(k, 1, Int::plus) } else { seen[k] = l; counts[k] = 1 }
        }
        val out = ArrayList<String>(); val folded = HashMap<Int, Int>()
        for (r in rows(lines.filter { it !in drop })) {
            val t = r.joinToString(" ") { it.text.trim() }
            val c = r.maxOf { counts[norm(it.text)] ?: 1 }
            if (c > 1) folded[out.size] = c
            out += t
        }
        return Reading.Plain(out, folded)
    }

    /** How alike two pages' texts are (0..1), by the words they share; 0.7 and above counts as the same page. */
    fun similarity(a: String, b: String): Double {
        val wa = words(a); val wb = words(b)
        if (wa.size < 3 || wb.size < 3) return if (norm(a) == norm(b) && norm(a).isNotEmpty()) 1.0 else 0.0
        return (wa intersect wb).size.toDouble() / (wa union wb).size
    }

    /** Groups page indexes whose texts are alike (each group in page order); single pages are their own group. */
    fun samePages(texts: List<String>, threshold: Double = 0.7): List<List<Int>> {
        val group = IntArray(texts.size) { it }
        for (i in texts.indices) for (j in 0 until i) if (group[i] == i && similarity(texts[i], texts[j]) >= threshold) group[i] = group[j]
        return texts.indices.groupBy { group[it] }.values.toList()
    }

    /** A one-word, all-capitals title near the top (a screen's heading such as "DIALOGUE"), not part of the text. */
    private fun isHeader(l: TextLine) = l.text.trim().let { it.length >= 3 && it.none(Char::isLowerCase) && ' ' !in it && l.y0 < 0.12f }
    private fun join(ls: List<TextLine>) = rows(ls).joinToString(" ") { r -> r.joinToString(" ") { it.text.trim() } }.replace(Regex("\\s+"), " ").trim()
    private fun norm(s: String) = s.lowercase().filter(Char::isLetterOrDigit)
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }.toSet()
}

/** An event found in a picture's text: an invite, a ticket, a booking. */
data class FoundEvent(val title: String, val start: ZonedDateTime, val place: String?) {
    /** The reminders Write suggests: two days before and two hours before (only those still ahead). */
    fun reminders(now: ZonedDateTime): List<ZonedDateTime> = listOf(start.minusDays(2), start.minusHours(2)).filter { it.isAfter(now) }
}

object Events {
    private const val MONTHS = "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
    private val dmy = Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+($MONTHS)\\.?,?(?:\\s+(\\d{4}))?\\b", RegexOption.IGNORE_CASE)
    private val mdy = Regex("\\b($MONTHS)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?\\b", RegexOption.IGNORE_CASE)
    private val iso = Regex("\\b(20\\d{2})-(\\d{2})-(\\d{2})\\b")
    private val slash = Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{2}|\\d{4})\\b")
    private val time = Regex("\\b(\\d{1,2})(?::(\\d{2}))?(?::\\d{2})?\\s*([ap])\\.?m\\.?\\b|\\b(\\d{1,2}):(\\d{2})(:\\d{2})?\\b", RegexOption.IGNORE_CASE)
    private val placeLabel = Regex("^(?:venue|location|where|address|place)\\s*[:\\-]\\s*(.+)$", RegexOption.IGNORE_CASE)

    private fun month(s: String) = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec").indexOf(s.lowercase().take(3)) + 1

    /**
     * Finds one event: a date with a time of day that is still ahead. Pictures with many times (a timetable, a
     * schedule) aren't one event, so they give nothing; so do dates without a time, and dates in the past.
     */
    fun find(lines: List<TextLine>, now: ZonedDateTime): FoundEvent? {
        val rows = Layout.rows(lines).map { r -> r.joinToString(" ") { it.text.trim() } to r.maxOf { it.height } }
        val all = rows.joinToString("\n") { it.first }
        val times = time.findAll(all).filter { it.groupValues[6].isEmpty() }.map { it.value.lowercase().replace(" ", "") }.toSet()
        if (times.size > 4) return null
        for ((ri, row) in rows.withIndex()) {
            val text = row.first
            val (date, dateRange) = date(text, now.toLocalDate()) ?: continue
            // A time on the same row, else on the next two rows, else anywhere.
            val t = (listOf(text.removeRange(dateRange)) + rows.drop(ri + 1).take(2).map { it.first } + rows.map { it.first })
                .firstNotNullOfOrNull { s -> time.findAll(s).firstOrNull { it.groupValues[6].isEmpty() }?.let { toTime(it) } } ?: continue
            val start = date.atTime(t).atZone(now.zone)
            if (!start.isAfter(now)) continue
            val place = rows.firstNotNullOfOrNull { placeLabel.find(it.first.trim())?.groupValues?.get(1)?.trim() }
                ?: text.split('·', '|', '•').map { it.trim() }.firstOrNull { p -> p.any(Char::isLetter) && date(p, now.toLocalDate()) == null && time.find(p) == null && p.length > 3 }
            val title = rows.filterIndexed { i, r -> i != ri && r.first.count(Char::isLetter) >= 4 && date(r.first, now.toLocalDate()) == null && time.find(r.first) == null && r.first != place }
                .maxByOrNull { it.second }?.first?.trim() ?: "Event"
            return FoundEvent(title, start, place)
        }
        return null
    }

    private fun toTime(m: MatchResult): LocalTime? {
        val g = m.groupValues
        return if (g[3].isNotEmpty()) {
            var h = g[1].toInt(); val min = g[2].ifEmpty { "0" }.toInt()
            if (h !in 1..12 || min > 59) return null
            if (g[3].lowercase() == "p" && h != 12) h += 12; if (g[3].lowercase() == "a" && h == 12) h = 0
            LocalTime.of(h, min)
        } else {
            val h = g[4].toInt(); val min = g[5].toInt()
            if (h > 23 || min > 59) null else LocalTime.of(h, min)
        }
    }

    internal fun date(text: String, today: LocalDate): Pair<LocalDate, IntRange>? {
        fun make(y: String?, m: Int, d: Int): LocalDate? {
            if (m !in 1..12 || d !in 1..31) return null
            return runCatching {
                if (!y.isNullOrEmpty()) LocalDate.of(y.toInt().let { if (it < 100) 2000 + it else it }, m, d)
                else LocalDate.of(today.year, m, d).let { if (it.isBefore(today)) it.plusYears(1) else it }
            }.getOrNull()
        }
        iso.find(text)?.let { m -> make(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let { return it to m.range } }
        dmy.find(text)?.let { m -> make(m.groupValues[3], month(m.groupValues[2]), m.groupValues[1].toInt())?.let { return it to m.range } }
        mdy.find(text)?.let { m -> make(m.groupValues[3], month(m.groupValues[1]), m.groupValues[2].toInt())?.let { return it to m.range } }
        slash.find(text)?.let { m -> make(m.groupValues[3], m.groupValues[2].toInt(), m.groupValues[1].toInt())?.let { return it to m.range } }
        return null
    }
}

/** Login details found in a screenshot, ready to check before saving to the vault. */
data class FoundLogin(val site: String, val username: String, val password: String, val unsure: Set<Int>) {
    companion object {
        /** Characters that are easy to misread for each other: marked so they can be checked. */
        const val LOOKALIKE = "0OoQDlI1|!5S2Z8B"
    }
}

object Logins {
    private val url = Regex("\\b(?:https?://)?((?:[a-z0-9-]+\\.)+(?:com|net|org|io|app|dev|ae|uk|co|me|gov|edu|info|biz|ai|tv|gg|xyz|[a-z]{2}))(?:/[^\\s]*)?", RegexOption.IGNORE_CASE)
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val signIn = Regex("(?:sign|log)\\s*in\\s+(?:to|with)\\s+(.+)", RegexOption.IGNORE_CASE)
    private val userLabel = Regex("^(?:user\\s*name|username|user\\s*id|login|e-?mail|email address|account|id)\\s*[:\\-]?\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val passLabel = Regex("^(?:pass\\s*word|password|passcode|pass|pin|key|wi-?fi password|network key)\\s*[:\\-]?\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val siteLabel = Regex("^(?:site|website|url|app|service|network|ssid|wi-?fi(?: name)?)\\s*[:\\-]\\s*(.+)$", RegexOption.IGNORE_CASE)

    /** Finds a username/password pair (and where it's for) in a screenshot's text, or null if there's no password. */
    fun find(lines: List<TextLine>): FoundLogin? {
        val rows = Layout.rows(lines).map { r -> r.joinToString(" ") { it.text.trim() } to r.minOf { it.confidence } }
        fun valueAt(i: Int, rx: Regex): Pair<String, Float>? {
            val m = rx.find(rows[i].first.trim()) ?: return null
            val same = m.groupValues[1].trim()
            if (same.isNotEmpty()) return same to rows[i].second
            return rows.getOrNull(i + 1)?.takeIf { it.first.isNotBlank() && passLabel.find(it.first) == null && userLabel.find(it.first) == null }?.let { it.first.trim() to it.second }
        }
        val pass = rows.indices.firstNotNullOfOrNull { valueAt(it, passLabel) } ?: return null
        val user = rows.indices.firstNotNullOfOrNull { valueAt(it, userLabel) }?.first
            ?: rows.firstNotNullOfOrNull { email.find(it.first)?.value } ?: ""
        val site = rows.firstNotNullOfOrNull { siteLabel.find(it.first.trim())?.groupValues?.get(1)?.trim() }
            ?: rows.firstNotNullOfOrNull { r -> url.findAll(r.first).map { it.groupValues[1].lowercase() }.firstOrNull { d -> email.findAll(r.first).none { e -> e.value.lowercase().endsWith(d) } } }
            ?: rows.firstNotNullOfOrNull { signIn.find(it.first)?.groupValues?.get(1)?.trim()?.trimEnd('.', '!') }
            ?: ""
        val pw = pass.first.split(' ').first()
        val unsure = pw.indices.filter { pw[it] in FoundLogin.LOOKALIKE || pass.second < 0.85f }.toSet()
        return FoundLogin(site, user, pw, unsure)
    }
}
