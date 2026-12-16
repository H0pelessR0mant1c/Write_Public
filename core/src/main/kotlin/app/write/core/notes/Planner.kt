package app.write.core.notes

import app.write.core.crypto.Rng
import app.write.core.model.Block
import app.write.core.model.DayPage
import app.write.core.model.MoneyEntry
import app.write.core.model.Note
import app.write.core.model.Notebook
import app.write.core.model.PlannerSetup
import app.write.core.model.TrackerCatalogue
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 1.6.4: the planner. Each day is a page (a note) in a planner notebook; pages are made only once something is put on
 * them, so an empty day costs nothing. With work and personal kept apart, each side has its own planner notebook.
 */
class Planner(private val repo: NoteRepository) {

    /** The planner notebook for [side] ("" when work and personal aren't kept apart, which uses the personal one). */
    fun book(side: String): Notebook? {
        val books = repo.notebookList().filter { it.planner != null }
        return if (side == "work") books.firstOrNull { it.side == "work" } else books.firstOrNull { it.side != "work" }
    }

    fun ensureBook(side: String): Notebook = book(side) ?: repo.createNotebook(
        Notebook(id = "", name = if (side == "work") "Work planner" else "Planner", color = if (side == "work") "#2F5DA8" else "#3F7F5C", cover = "cloth",
            sheet = "dot", createdAt = 0, planner = PlannerSetup(TrackerCatalogue.starters(side)), side = side))

    fun setup(bookId: String): PlannerSetup = repo.notebooks.value[bookId]?.planner ?: PlannerSetup()

    fun saveSetup(bookId: String, setup: PlannerSetup) {
        val b = repo.notebooks.value[bookId] ?: return
        repo.updateNotebook(b.copy(planner = setup))
    }

    /** Every day page in the planner, by date. Two pages for one day (made on two devices before they synced) are merged. */
    fun pages(bookId: String): Map<LocalDate, Note> {
        val all = repo.inNotebook(bookId).filter { it.day != null }
        val out = HashMap<LocalDate, Note>()
        for ((date, same) in all.groupBy { it.day!!.date }) {
            val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: continue
            out[d] = if (same.size == 1) same[0] else merge(same)
        }
        return out
    }

    fun page(bookId: String, date: LocalDate): Note? = pages(bookId)[date]

    fun ensurePage(bookId: String, date: LocalDate): Note = page(bookId, date) ?: run {
        val n = repo.create(title = title(date), notebookId = bookId)
        repo.update(n.copy(day = DayPage(date.toString()), side = repo.notebooks.value[bookId]?.side.orEmpty()))
    }

    private fun merge(same: List<Note>): Note {
        val keep = same.minBy { it.createdAt }
        var blocks = keep.blocks
        var day = keep.day!!
        for (o in same) if (o.id != keep.id) {
            blocks = blocks + o.blocks.filter { b -> blocks.none { it.id == b.id } }
            val od = o.day!!
            day = day.copy(values = od.values + day.values, money = day.money + od.money.filter { m -> day.money.none { it.id == m.id } })
            repo.moveToTrash(o.id)
        }
        return repo.update(keep.copy(blocks = blocks, day = day))
    }

    // ---- what goes on a page ----

    /** A to-do on [date]'s page. [unsure]: the words came from a scan the reader wasn't sure of, so they're underlined to check. */
    fun addTodo(bookId: String, date: LocalDate, text: String, unsure: Boolean = false): Note = edit(bookId, date) {
        val t = text.trim()
        it.copy(blocks = it.blocks + Block.Check(Rng.id(), t, spans = if (unsure && t.isNotEmpty()) listOf(app.write.core.model.Span(0, t.length, app.write.core.model.SpanStyle.UNDERLINE)) else emptyList()))
    }

    /** Today's top three: up to three of the day's to-dos, starred. Starring a fourth leaves the oldest star off. */
    fun toggleTop(bookId: String, date: LocalDate, blockId: String) = edit(bookId, date) { n ->
        val d = n.day!!
        val top = topOf(n)
        val next = if (blockId in top) top - blockId else (top + blockId).takeLast(3)
        n.copy(day = d.copy(values = if (next.isEmpty()) d.values - TOP else d.values + (TOP to next.joinToString(","))))
    }

    fun addNote(bookId: String, date: LocalDate, text: String): Note = edit(bookId, date) { it.copy(blocks = it.blocks + Block.Paragraph(Rng.id(), text.trim())) }

    fun toggle(noteId: String, blockId: String) {
        val n = repo.get(noteId) ?: return
        repo.update(n.copy(blocks = n.blocks.map { if (it is Block.Check && it.id == blockId) it.copy(done = !it.done) else it }))
    }

    /** "→ tomorrow": an unfinished to-do moves to the next day's page. */
    fun moveToNextDay(bookId: String, date: LocalDate, blockId: String) {
        val n = page(bookId, date) ?: return
        val b = n.blocks.firstOrNull { it.id == blockId } as? Block.Check ?: return
        repo.update(n.copy(blocks = n.blocks.filter { it.id != blockId }))
        edit(bookId, date.plusDays(1)) { it.copy(blocks = it.blocks + b) }
    }

    fun setValue(bookId: String, date: LocalDate, tracker: String, value: String?) = edit(bookId, date) { n ->
        val d = n.day!!
        n.copy(day = d.copy(values = if (value.isNullOrEmpty()) d.values - tracker else d.values + (tracker to value)))
    }

    fun addMoney(bookId: String, date: LocalDate, tracker: String, what: String, cents: Long, category: String = "", scanned: Boolean = false) = edit(bookId, date) { n ->
        val d = n.day!!
        n.copy(day = d.copy(money = d.money + MoneyEntry(Rng.id(), tracker, what.trim(), cents, category, scanned)))
    }

    fun removeMoney(bookId: String, date: LocalDate, id: String) = edit(bookId, date) { n -> n.copy(day = n.day!!.copy(money = n.day.money.filter { it.id != id })) }

    private fun edit(bookId: String, date: LocalDate, f: (Note) -> Note): Note {
        val n = ensurePage(bookId, date)
        return repo.update(f(n))
    }

    companion object {
        const val TOP = "top"

        /** The starred to-dos' ids, still on the page. */
        fun topOf(page: Note?): List<String> {
            val ids = page?.day?.values?.get(TOP)?.split(',')?.filter { it.isNotEmpty() } ?: return emptyList()
            val have = page.blocks.filterIsInstance<Block.Check>().map { it.id }.toSet()
            return ids.filter { it in have }
        }

        private val TITLE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.UK)
        fun title(date: LocalDate): String = TITLE.format(date)

        /** The day pages among [notes] in planner [bookId], by date, without changing anything (the oldest wins if a day has two). */
        fun pagesOf(notes: Collection<Note>, bookId: String): Map<LocalDate, Note> = notes.asSequence()
            .filter { !it.isTrashed && it.notebookId == bookId && it.day != null }
            .mapNotNull { n -> runCatching { LocalDate.parse(n.day!!.date) }.getOrNull()?.let { it to n } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, v) -> v.minBy { it.createdAt } }

        /** Weeks start on Monday. */
        fun weekStart(date: LocalDate): LocalDate = date.minusDays((date.dayOfWeek.value - 1).toLong())

        /**
         * Days in a row with [tracker] recorded, counting back from [today] (today counts once done; a day not yet done
         * today doesn't break the streak).
         */
        fun streak(pages: Map<LocalDate, Note>, tracker: String, today: LocalDate): Int {
            fun has(d: LocalDate) = pages[d]?.day?.values?.get(tracker).let { !it.isNullOrEmpty() && it != "0" }
            var d = if (has(today)) today else today.minusDays(1)
            var n = 0
            while (has(d) && n < 10_000) { n++; d = d.minusDays(1) }
            return n
        }

        /** Day of the cycle on [date] (1 = first period day), from the last run of period days on or before it; null if none recorded. */
        fun cycleDay(pages: Map<LocalDate, Note>, tracker: String, date: LocalDate): Int? {
            fun on(d: LocalDate) = pages[d]?.day?.values?.get(tracker) == "1"
            var d = date
            var guard = 0
            while (!on(d) && guard++ < 120) d = d.minusDays(1)
            if (!on(d)) return null
            while (on(d.minusDays(1))) d = d.minusDays(1)
            return (date.toEpochDay() - d.toEpochDay()).toInt() + 1
        }

        fun moneyTotal(page: Note?, tracker: String): Long = page?.day?.money?.filter { it.tracker == tracker }?.sumOf { it.cents } ?: 0

        /** "£14.20" from 1420. */
        fun money(cents: Long, currency: String): String = (if (cents < 0) "-" else "") + currency + "%d.%02d".format(Math.abs(cents) / 100, Math.abs(cents) % 100)

        /** "14.2", "£14.20", "14,20" → 1420; null when it isn't an amount. */
        fun parseMoney(s: String): Long? {
            val t = s.trim().replace(Regex("[^0-9.,-]"), "")
            if (t.isEmpty() || t == "-") return null
            val norm = if (Regex(",\\d{1,2}$").containsMatchIn(t) && '.' !in t) t.replace(',', '.') else t.replace(",", "")
            val v = norm.toBigDecimalOrNull() ?: return null
            return v.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
        }
    }
}

/** Work hours: work reminders that would ring outside them wait until they start (when that's turned on). */
@kotlinx.serialization.Serializable
data class WorkHours(
    /** Minutes after midnight. */
    val start: Int = 9 * 60,
    val end: Int = 17 * 60 + 30,
    /** ISO days of the week, 1 = Monday. */
    val days: Set<Int> = setOf(1, 2, 3, 4, 5),
) {
    fun contains(t: java.time.ZonedDateTime): Boolean {
        val m = t.hour * 60 + t.minute
        return t.dayOfWeek.value in days && m >= start && m < end
    }

    /** [at] if it falls within work hours, otherwise the next time they start. */
    fun defer(at: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        if (days.isEmpty() || start >= end) return at
        val t = Instant.ofEpochMilli(at).atZone(zone)
        if (contains(t)) return at
        var d = t.toLocalDate()
        val begin = LocalTime.of(start / 60, start % 60)
        if (t.dayOfWeek.value in days && t.toLocalTime().isBefore(begin)) return d.atTime(begin).atZone(zone).toInstant().toEpochMilli()
        repeat(8) {
            d = d.plusDays(1)
            if (DayOfWeek.from(d).value in days) return d.atTime(begin).atZone(zone).toInstant().toEpochMilli()
        }
        return at
    }

    fun label(): String {
        fun hm(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val ds = days.sorted()
        val dayText = when {
            ds == listOf(1, 2, 3, 4, 5) -> "Mon–Fri"
            ds.size == 7 -> "Every day"
            ds.zipWithNext().all { (a, b) -> b == a + 1 } && ds.size > 2 -> names[ds.first() - 1] + "–" + names[ds.last() - 1]
            else -> ds.joinToString(", ") { names[it - 1] }
        }
        return "$dayText, ${hm(start)}–${hm(end)}"
    }
}

/** Work and personal kept apart: which side something is on. Anything not marked work counts as personal. */
object Sides {
    const val WORK = "work"
    const val PERSONAL = "personal"

    fun of(note: Note, books: Map<String, Notebook>): String {
        books[note.notebookId]?.side?.takeIf { it.isNotEmpty() }?.let { return it }
        note.reminder?.kind?.takeIf { it == WORK || it == PERSONAL }?.let { return it }
        return note.side.ifEmpty { PERSONAL }
    }

    /** Whether something on [side] shows while you're on [current]. */
    fun shows(side: String, current: String): Boolean = if (current == WORK) side == WORK else side != WORK

    /** Notebooks kept apart too: one marked for a side shows only there; unmarked ones show on both. */
    fun bookShows(book: Notebook, current: String): Boolean = book.side.isEmpty() || shows(book.side, current)
}
