package app.write.core.notes

import app.write.core.model.Note
import app.write.core.model.Repeat
import app.write.core.store.EncryptedStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * What a reminder can't carry itself (1.6.10), kept in a record of its own beside the note: the days of the week a
 * weekly reminder rings on, and the days a repeating reminder was ticked off.
 *
 * Why beside the note and not in it: copies of Write before 1.6.10 drop fields they don't know when they save a note,
 * so days kept in the reminder would be lost the first time an older copy edited it. Older copies never touch this
 * record (it syncs only between copies that know it, protocol 3). The days apply while the reminder is still weekly at
 * the same time of day; if someone changes its time or repeat (on any copy), they no longer do.
 */
@Serializable
data class ReminderExtra(
    /** ISO days of the week, 1 (Monday) to 7. */
    val days: List<Int> = emptyList(),
    /** The local time of day ("HH:mm") the days were set for. */
    val time: String = "",
    /** Days a repeating reminder was ticked off ("YYYY-MM-DD"), the last couple of months. */
    val done: List<String> = emptyList(),
    val updatedAt: Long = 0,
)

class ReminderExtras(private val store: EncryptedStore, private val clock: () -> Long) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    @Synchronized fun get(noteId: String): ReminderExtra? = store.get(COLLECTION, noteId)?.let { runCatching { json.decodeFromString(ReminderExtra.serializer(), it) }.getOrNull() }
    @Synchronized fun all(): Map<String, ReminderExtra> = store.all(COLLECTION).mapNotNull { (k, v) -> runCatching { json.decodeFromString(ReminderExtra.serializer(), v) }.getOrNull()?.let { k to it } }.toMap()
    @Synchronized fun forget(noteId: String) = store.delete(COLLECTION, noteId)

    private fun put(noteId: String, e: ReminderExtra) = store.put(COLLECTION, noteId, json.encodeToString(ReminderExtra.serializer(), e))

    /** The chosen days for [note]'s reminder, if it has them and is still weekly at the time they were set for. */
    fun daysFor(note: Note, zone: ZoneId = ZoneId.systemDefault()): Set<DayOfWeek> {
        val r = note.reminder ?: return emptySet()
        if (r.repeat != Repeat.WEEKLY) return emptySet()
        val e = get(note.id) ?: return emptySet()
        if (e.days.isEmpty() || e.time != timeOf(r.dueAt, zone)) return emptySet()
        return e.days.mapNotNull { runCatching { DayOfWeek.of(it) }.getOrNull() }.toSet()
    }

    @Synchronized fun setDays(noteId: String, days: Set<DayOfWeek>, dueAt: Long, zone: ZoneId = ZoneId.systemDefault()) {
        val old = get(noteId) ?: ReminderExtra()
        put(noteId, old.copy(days = days.map { it.value }.sorted(), time = timeOf(dueAt, zone), updatedAt = stamp(old)))
    }

    /** A repeating reminder ticked off for [date]. */
    @Synchronized fun markDone(noteId: String, date: LocalDate) {
        val old = get(noteId) ?: ReminderExtra()
        val d = date.toString()
        if (d in old.done) return
        put(noteId, old.copy(done = trim(old.done + d, date), updatedAt = stamp(old)))
    }

    fun doneOn(noteId: String, date: LocalDate): Boolean = get(noteId)?.done?.contains(date.toString()) == true

    /**
     * Another device's record: the newer days and time win, the ticked days of both are kept. If the result holds
     * something the sender lacks, it's stamped newer so it goes back; once both hold the same, neither sends it again.
     */
    @Synchronized fun applyFromSync(noteId: String, incoming: ReminderExtra) {
        val mine = get(noteId)
        if (mine == null) { put(noteId, incoming); return }
        val newer = if (incoming.updatedAt > mine.updatedAt) incoming else mine
        val done = (mine.done + incoming.done).distinct().sorted()
        val merged = newer.copy(done = done, updatedAt = maxOf(mine.updatedAt, incoming.updatedAt))
        // Holding something the sender lacks (a day ticked here): newer than what it sent, so it goes back to it.
        val out = if (merged.copy(updatedAt = 0) != incoming.copy(updatedAt = 0)) merged.copy(updatedAt = merged.updatedAt + 1) else merged
        if (out != mine) put(noteId, out)
    }

    private fun stamp(old: ReminderExtra) = maxOf(clock(), old.updatedAt + 1)
    private fun trim(done: List<String>, today: LocalDate): List<String> {
        val from = today.minusDays(70).toString()
        return done.filter { it >= from }.distinct().sorted()
    }

    companion object {
        const val COLLECTION = "reminder-extras"
        fun timeOf(at: Long, zone: ZoneId): String = Instant.ofEpochMilli(at).atZone(zone).toLocalTime().let { LocalTime.of(it.hour, it.minute).toString() }
    }
}
