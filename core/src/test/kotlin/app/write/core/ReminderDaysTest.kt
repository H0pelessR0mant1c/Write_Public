package app.write.core

import app.write.core.devices.Peer
import app.write.core.model.Reminder
import app.write.core.model.Repeat
import app.write.core.notes.RepeatRule
import app.write.core.sync.SecureChannel
import app.write.core.sync.SyncEngine
import app.write.core.sync.SyncResult
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CompletableFuture
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Weekly reminders on chosen days (1.6.10): when they ring, ticked days, and how the days travel between devices. */
@Timeout(120)
class ReminderDaysTest {
    @TempDir lateinit var dirA: Path
    @TempDir lateinit var dirB: Path
    private val pass = pw("cedar quill ledger")
    private val zone = ZoneId.of("Asia/Dubai")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    private class Pipe {
        private val q = java.util.concurrent.LinkedBlockingQueue<Int>()
        @Volatile var closed = false
        val input = object : java.io.InputStream() {
            override fun read(): Int {
                while (true) {
                    q.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS)?.let { return it }
                    if (closed && q.isEmpty()) return -1
                }
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val first = read(); if (first < 0) return -1
                b[off] = first.toByte(); var n = 1
                while (n < len) { val x = q.poll() ?: break; b[off + n] = x.toByte(); n++ }
                return n
            }
            override fun close() { closed = true }
        }
        val output = object : java.io.OutputStream() {
            override fun write(b: Int) { if (closed) throw IOException("pipe closed"); q.put(b and 0xff) }
            override fun close() { closed = true }
        }
    }

    private val key = Random.nextBytes(32)

    private fun pair(a: Library.Session, b: Library.Session) {
        a.devices.savePeer(Peer(id = b.devices.me.value.id, name = "B", key = "k", pairedAt = 0))
        b.devices.savePeer(Peer(id = a.devices.me.value.id, name = "A", key = "k", pairedAt = 0))
    }

    /** One sync between [a] (starting it) and [b], each speaking the given protocol. */
    private fun sync(a: Library.Session, b: Library.Session, protoA: Int = 3, protoB: Int = 3): SyncResult {
        val ab = Pipe(); val ba = Pipe()
        val server = CompletableFuture.supplyAsync {
            val ch = SecureChannel.accept(ab.input, ba.output) { _, m -> key.takeIf(m) }
            SyncEngine(b, protocol = protoB).run(ch, b.devices.peer(a.devices.me.value.id)!!, initiator = false)
        }
        val ch = SecureChannel.connect(ba.input, ab.output, SecureChannel.MODE_SYNC, key)
        val r = SyncEngine(a, protocol = protoA).run(ch, a.devices.peer(b.devices.me.value.id)!!, initiator = true)
        server.get()
        return r
    }


    private val monThu = setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)

    @Test fun `a weekly reminder on Mon and Thu rings on those days only, at its time`() {
        // Mon 28 Dec 2026, 08:00.
        var r = Reminder(at = ms("2026-12-28T08:00"), repeat = Repeat.WEEKLY)
        val seen = mutableListOf<String>()
        repeat(5) { r = RepeatRule.next(r, r.at, zone, monThu)!!; seen += java.time.Instant.ofEpochMilli(r.at).atZone(zone).toLocalDateTime().toString() }
        assertEquals(listOf("2026-12-31T08:00", "2027-01-04T08:00", "2027-01-07T08:00", "2027-01-11T08:00", "2027-01-14T08:00"), seen)
        // Starting on a day that isn't chosen (Tue 29 Dec): the first one is Thursday.
        val start = RepeatRule.firstOn(java.time.Instant.ofEpochMilli(ms("2026-12-29T08:00")).atZone(zone), monThu)
        assertEquals("2026-12-31T08:00", start.toLocalDateTime().toString())
        assertTrue(RepeatRule.occursOn(r, LocalDate.parse("2027-01-18"), zone, monThu))
        assertFalse(RepeatRule.occursOn(r, LocalDate.parse("2027-01-19"), zone, monThu))
    }

    @Test fun `the days apply while the reminder stays weekly at the same time`() {
        Library(dirA, FakeClock()).create(pass, FAST).use { s ->
            val n = s.notes.create("Gym")
            val r = Reminder.of(ms("2026-12-28T08:00"), listOf(0), Repeat.WEEKLY)
            s.notes.update(n.copy(reminder = r, reminderOnly = true))
            s.notes.reminderExtras.setDays(n.id, monThu, r.dueAt, zone)
            assertEquals(monThu, s.notes.reminderExtras.daysFor(s.notes.get(n.id)!!, zone))
            // Someone (any copy) moved it to 09:00: the days no longer apply.
            s.notes.update(s.notes.get(n.id)!!.copy(reminder = Reminder.of(ms("2026-12-28T09:00"), listOf(0), Repeat.WEEKLY)))
            assertTrue(s.notes.reminderExtras.daysFor(s.notes.get(n.id)!!, zone).isEmpty())
            // Made daily: no longer either.
            s.notes.update(s.notes.get(n.id)!!.copy(reminder = Reminder.of(ms("2026-12-28T08:00"), listOf(0), Repeat.DAILY)))
            assertTrue(s.notes.reminderExtras.daysFor(s.notes.get(n.id)!!, zone).isEmpty())
        }
    }

    @Test fun `days and ticked days sync between new copies, both devices' ticks kept, never to older ones`() {
        val clockA = FakeClock(); val clockB = FakeClock()
        Library(dirA, clockA).create(pass, FAST).use { a -> Library(dirB, clockB).create(pass, FAST).use { b ->
            pair(a, b)
            val n = a.notes.create("Meds")
            val r = Reminder.of(ms("2026-12-28T08:00"), listOf(0), Repeat.WEEKLY)
            a.notes.update(n.copy(reminder = r, reminderOnly = true))
            a.notes.reminderExtras.setDays(n.id, monThu, r.dueAt, zone)
            // An older copy (protocol 2) gets the note, not the days.
            sync(a, b, 3, 2)
            assertTrue(b.notes.get(n.id) != null)
            assertTrue(b.notes.reminderExtras.get(n.id) == null, "days sent to an older copy")
            assertEquals("Already up to date", sync(a, b, 3, 2).describe())
            // Both new: the days arrive.
            sync(a, b)
            assertEquals(monThu, b.notes.reminderExtras.daysFor(b.notes.get(n.id)!!, zone))
            // Ticked on A on Monday, on B on Thursday: both days kept on both.
            clockA.advance(1000); a.notes.reminderExtras.markDone(n.id, LocalDate.parse("2026-12-28"))
            clockB.advance(2000); b.notes.reminderExtras.markDone(n.id, LocalDate.parse("2026-12-31"))
            sync(a, b); sync(b, a)
            for (s in listOf(a, b)) {
                assertTrue(s.notes.reminderExtras.doneOn(n.id, LocalDate.parse("2026-12-28")))
                assertTrue(s.notes.reminderExtras.doneOn(n.id, LocalDate.parse("2026-12-31")))
            }
            assertEquals(a.notes.reminderExtras.get(n.id), b.notes.reminderExtras.get(n.id))
            assertEquals("Already up to date", sync(a, b).describe())
            // Deleted for good on A: the record goes on both.
            a.notes.moveToTrash(n.id); a.notes.purge(n.id)
            sync(a, b)
            assertTrue(a.notes.reminderExtras.get(n.id) == null && b.notes.reminderExtras.get(n.id) == null)
        } }
    }
}
