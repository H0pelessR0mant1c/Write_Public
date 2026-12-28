package app.write.core

import app.write.core.link.LaraInbox
import app.write.core.link.LinkStore
import app.write.core.link.LockedAlarm
import app.write.core.model.Block
import app.write.core.notes.Planner
import app.write.link.Answer
import app.write.link.Delivery
import app.write.link.ItemState
import app.write.link.Refusal
import app.write.link.WriteLink
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lara's tools (1.6.10): what she adds lands where it should, once, and nothing of Boss's is lost or changed. */
class LaraInboxTest {
    @TempDir lateinit var dir: Path
    private val pass = pw("cedar quill ledger")
    private val zone = ZoneId.of("Asia/Dubai")
    // Mon 28 Dec 2026, 10:00 in Dubai.
    private val clock = FakeClock(LocalDateTime.parse("2026-12-28T10:00").atZone(zone).toInstant().toEpochMilli())

    private class Mem : LinkStore { var text: String? = null; override fun read() = text; override fun write(text: String) { this.text = text } }

    private fun inbox(store: Mem = Mem()) = LaraInbox(store, clock, { zone })
    private fun call(i: LaraInbox, s: Library.Session?, tool: String, args: JsonObject = JsonObject(emptyMap())): Answer =
        WriteLink.parseAnswer(i.handle(WriteLink.request(tool, args), s))
    private fun note(rid: String, title: String, text: String) = buildJsonObject { put("request_id", rid); put("title", title); put("text", text) }
    private fun todo(rid: String, text: String, day: String? = null) = buildJsonObject { put("request_id", rid); put("text", text); day?.let { put("day", it) } }
    private fun reminder(rid: String, title: String, at: String, every: String? = null, days: List<String>? = null) = buildJsonObject {
        put("request_id", rid); put("title", title); put("at", at)
        if (every != null) putJsonObject("repeat") { put("every", every); days?.let { d -> putJsonArray("days") { d.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } } } }
    }
    private fun id(rid: String) = buildJsonObject { put("id", rid) }

    @Test fun `a note goes into From Lara, once, however often it's retried`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val i = inbox()
            val a = call(i, s, WriteLink.Tools.ADD_NOTE, note("r1", "Boiler", "Vaillant 832"))
            assertEquals("ID", a.result)
            val n = s.notes.active().single { it.title == "Boiler" }
            assertEquals(LaraInbox.FROM_LARA, s.notes.notebooks.value[n.notebookId]!!.name)
            assertEquals("Vaillant 832", n.plainText())
            // A retry (the connection dropped): the same id, no second note.
            assertEquals(a.id, call(i, s, WriteLink.Tools.ADD_NOTE, note("r1", "Boiler", "Vaillant 832")).id)
            assertEquals(1, s.notes.active().count { it.title == "Boiler" })
            // The same request_id for something else: refused.
            assertEquals(Refusal.REQUEST_ID_REUSED, call(i, s, WriteLink.Tools.ADD_NOTE, note("r1", "Other", "x")).refused)
            assertEquals(ItemState.NEW, call(i, s, WriteLink.Tools.DELIVERY_STATUS, id(a.id!!)).state)
            assertEquals(Delivery.ON_PHONE, call(i, s, WriteLink.Tools.DELIVERY_STATUS, id(a.id!!)).delivery)
        }
    }

    @Test fun `a to-do lands on the planner's day, and Lara hears when Boss ticks or moves it`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val i = inbox()
            val a = call(i, s, WriteLink.Tools.ADD_TODO, todo("t1", "Oat milk"))
            val planner = Planner(s.notes)
            val book = planner.book("")!!
            val page = planner.page(book.id, LocalDate.parse("2026-12-28"))!!
            val block = page.blocks.filterIsInstance<Block.Check>().single { it.text == "Oat milk" }
            val first = call(i, s, WriteLink.Tools.CHANGES_SINCE)
            val cursor = first.cursor!!
            // Boss ticks it off.
            planner.toggle(page.id, block.id)
            val ch = call(i, s, WriteLink.Tools.CHANGES_SINCE, buildJsonObject { put("cursor", cursor) })
            assertEquals(listOf(a.id to ItemState.DONE), ch.changes!!.map { it.id to it.state })
            // Asked again from the new cursor: nothing new. And her text never comes back in changes.
            assertTrue(call(i, s, WriteLink.Tools.CHANGES_SINCE, buildJsonObject { put("cursor", ch.cursor!!) }).changes!!.isEmpty())
            // Undone by Lara now? Refused: Boss changed it.
            assertEquals(Refusal.CHANGED_BY_BOSS, call(i, s, WriteLink.Tools.UNDO_ITEM, id(a.id!!)).refused)
            // A second one, moved to tomorrow by Boss: MOVED with its new day.
            val b = call(i, s, WriteLink.Tools.ADD_TODO, todo("t2", "Bin bags"))
            val p2 = planner.page(book.id, LocalDate.parse("2026-12-28"))!!
            planner.moveToNextDay(book.id, LocalDate.parse("2026-12-28"), p2.blocks.filterIsInstance<Block.Check>().single { it.text == "Bin bags" }.id)
            val moved = call(i, s, WriteLink.Tools.CHANGES_SINCE, buildJsonObject { put("cursor", ch.cursor!!) }).changes!!.single { it.id == b.id }
            assertEquals(ItemState.MOVED, moved.state); assertEquals("2026-12-29", moved.day)
        }
    }

    @Test fun `reminders on chosen days start on the next chosen day, bad ones are refused`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val i = inbox()
            // Asked for Tuesday 08:00, Mon and Thu: starts Thursday 31 Dec 08:00.
            val a = call(i, s, WriteLink.Tools.ADD_REMINDER, reminder("m1", "Meds", "2026-12-29T08:00", "week", listOf("MON", "THU")))
            assertEquals("ID", a.result)
            val n = s.notes.active().single { it.title == "Meds" }
            assertTrue(n.reminderOnly)
            assertEquals(LocalDateTime.parse("2026-12-31T08:00"), Instant.ofEpochMilli(n.reminder!!.dueAt).atZone(zone).toLocalDateTime())
            assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), s.notes.reminderExtras.daysFor(n, zone))
            assertEquals(Refusal.DAYS_NEED_WEEK, call(i, s, WriteLink.Tools.ADD_REMINDER, reminder("m2", "X", "2026-12-29T08:00", "day", listOf("MON"))).refused)
            assertEquals(Refusal.BAD_DATE, call(i, s, WriteLink.Tools.ADD_REMINDER, reminder("m3", "X", "tomorrow at 3")).refused)
            assertEquals(Refusal.BAD_DATE, call(i, s, WriteLink.Tools.ADD_REMINDER, reminder("m4", "X", "2026-12-27T08:00")).refused)
            // A day with no time: 09:00 that day.
            call(i, s, WriteLink.Tools.ADD_REMINDER, reminder("m5", "Bins out", "2026-12-30"))
            val bins = s.notes.active().single { it.title == "Bins out" }
            assertEquals(LocalDateTime.parse("2026-12-30T09:00"), Instant.ofEpochMilli(bins.reminder!!.dueAt).atZone(zone).toLocalDateTime())
        }
    }

    @Test fun `while locked, adds are queued with ids, reminders still ring, and nothing is lost when Write opens`() {
        val store = Mem()
        val alarms = mutableListOf<LockedAlarm>()
        Library(dir, clock).create(pass, FAST).use { s ->
            val i = inbox(store)
            Planner(s.notes).addTodo(Planner(s.notes).ensureBook("").id, LocalDate.parse("2026-12-28"), "Boss's own to-do")
            i.keepCountsAtLock(s, titles = true)
        }
        // Locked: no library.
        val i = inbox(store).also { it.onLockedAlarm = { a -> alarms += a } }
        val counts0 = call(i, null, WriteLink.Tools.TODAY_COUNTS)
        assertEquals(1, counts0.due); assertEquals(0, counts0.done)
        val t = call(i, null, WriteLink.Tools.ADD_TODO, todo("q1", "Call the bank"))
        val r = call(i, null, WriteLink.Tools.ADD_REMINDER, reminder("q2", "Plumber", "2026-12-28T15:00"))
        val gone = call(i, null, WriteLink.Tools.ADD_TODO, todo("q3", "Never mind"))
        assertEquals("ID", t.result); assertEquals("ID", r.result)
        assertEquals(listOf("Plumber"), alarms.map { it.title }, "a reminder set while locked rings anyway")
        assertEquals(Delivery.QUEUED, call(i, null, WriteLink.Tools.DELIVERY_STATUS, id(t.id!!)).delivery)
        // Due today while locked: the kept number goes up with each add due today, and down again when one is undone.
        assertEquals(4, call(i, null, WriteLink.Tools.TODAY_COUNTS).due)
        assertEquals("UNDONE", call(i, null, WriteLink.Tools.UNDO_ITEM, id(gone.id!!)).result)
        assertEquals(3, call(i, null, WriteLink.Tools.TODAY_COUNTS).due)
        // A retry of the request already undone: UNDONE, and it doesn't come back.
        assertEquals("UNDONE", call(i, null, WriteLink.Tools.ADD_TODO, todo("q3", "Never mind")).result)
        // What needs the library says LOCKED.
        assertEquals(Refusal.LOCKED, call(i, null, WriteLink.Tools.CHANGES_SINCE).refused)
        // Unlocked: the two go in, the undone one doesn't.
        Library(dir, clock).unlock(pass).use { s ->
            assertEquals(2, i.fileQueued(s))
            val page = Planner(s.notes).page(Planner(s.notes).book("")!!.id, LocalDate.parse("2026-12-28"))!!
            val texts = page.blocks.filterIsInstance<Block.Check>().map { it.text }
            assertEquals(listOf("Boss's own to-do", "Call the bank"), texts)
            assertNotNull(s.notes.active().singleOrNull { it.title == "Plumber" && it.reminder != null })
            assertEquals(Delivery.ON_PHONE, call(i, s, WriteLink.Tools.DELIVERY_STATUS, id(t.id!!)).delivery)
            // Filing twice never doubles anything.
            assertEquals(0, i.fileQueued(s))
            assertEquals(2, Planner(s.notes).page(Planner(s.notes).book("")!!.id, LocalDate.parse("2026-12-28"))!!.blocks.size)
        }
        // A new start of Write reads the same state back.
        assertEquals(Delivery.ON_PHONE, WriteLink.parseAnswer(inbox(store).handle(WriteLink.request(WriteLink.Tools.DELIVERY_STATUS, id(t.id!!)), null)).delivery)
    }

    @Test fun `undo takes back only what Boss hasn't changed, and Boss's own undo sticks`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val i = inbox()
            val a = call(i, s, WriteLink.Tools.ADD_NOTE, note("u1", "Draft", "first words"))
            assertEquals("UNDONE", call(i, s, WriteLink.Tools.UNDO_ITEM, id(a.id!!)).result)
            // Into Recently deleted, not gone.
            assertTrue(s.notes.trash().any { it.title == "Draft" })
            // Changed by Boss: refused.
            val b = call(i, s, WriteLink.Tools.ADD_NOTE, note("u2", "Plan", "step one"))
            val n = s.notes.active().single { it.title == "Plan" }
            s.notes.update(n.copy(blocks = listOf(Block.Paragraph("a", "step one, and Boss's step two"))))
            assertEquals(Refusal.CHANGED_BY_BOSS, call(i, s, WriteLink.Tools.UNDO_ITEM, id(b.id!!)).refused)
            assertEquals("step one, and Boss's step two", s.notes.get(n.id)!!.plainText())
            // Kept by Boss: Lara can't take it back either.
            val c = call(i, s, WriteLink.Tools.ADD_NOTE, note("u3", "Keep me", "x"))
            i.keep(c.id!!)
            assertEquals(ItemState.KEPT, call(i, s, WriteLink.Tools.DELIVERY_STATUS, id(c.id!!)).state)
            assertEquals(Refusal.CHANGED_BY_BOSS, call(i, s, WriteLink.Tools.UNDO_ITEM, id(c.id!!)).refused)
            // Undone by Boss: a retry from Lara gets UNDONE, nothing comes back.
            val d = call(i, s, WriteLink.Tools.ADD_NOTE, note("u4", "Not wanted", "x"))
            i.undoByBoss(d.id!!, s)
            assertEquals("UNDONE", call(i, s, WriteLink.Tools.ADD_NOTE, note("u4", "Not wanted", "x")).result)
            assertEquals(0, s.notes.active().count { it.title == "Not wanted" })
            // Not hers: refused.
            assertEquals(Refusal.NOT_HERS, call(i, s, WriteLink.Tools.UNDO_ITEM, id("nope")).refused)
        }
    }

    @Test fun `today counts to-dos due today and all of Lara's reminders today, done ones counted`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val i = inbox()
            call(i, s, WriteLink.Tools.ADD_TODO, todo("c1", "A"))
            call(i, s, WriteLink.Tools.ADD_TODO, todo("c2", "B", "2026-12-29"))       // tomorrow: not today
            call(i, s, WriteLink.Tools.ADD_REMINDER, reminder("c3", "Call", "2026-12-28T15:00"))
            call(i, s, WriteLink.Tools.ADD_REMINDER, reminder("c4", "Meds", "2026-12-28T20:00", "week", listOf("MON", "THU")))
            assertEquals(3, call(i, s, WriteLink.Tools.TODAY_COUNTS).due)
            assertEquals(0, call(i, s, WriteLink.Tools.TODAY_COUNTS).done)
            // Boss ticks the to-do and today's Meds.
            val planner = Planner(s.notes)
            val page = planner.page(planner.book("")!!.id, LocalDate.parse("2026-12-28"))!!
            planner.toggle(page.id, page.blocks.first().id)
            s.notes.reminderExtras.markDone(s.notes.active().single { it.title == "Meds" }.id, LocalDate.parse("2026-12-28"))
            val c = call(i, s, WriteLink.Tools.TODAY_COUNTS)
            assertEquals(3, c.due); assertEquals(2, c.done)
            // Locked the next day: the numbers kept are yesterday's, so UNKNOWN.
            i.keepCountsAtLock(s, titles = false)
            clock.advance(24 * 3_600_000L)
            assertEquals("UNKNOWN", call(i, null, WriteLink.Tools.TODAY_COUNTS).result)
        }
    }

    @Test fun `junk, unknown tools and floods are refused politely`() {
        val i = inbox()
        assertEquals(Refusal.BAD_REQUEST, WriteLink.parseAnswer(i.handle("not json", null)).refused)
        assertEquals(Refusal.BAD_REQUEST, call(i, null, "delete_everything").refused)
        assertEquals(Refusal.BAD_REQUEST, call(i, null, WriteLink.Tools.ADD_TODO, buildJsonObject { put("text", "no id") }).refused)
        repeat(LaraInbox.ADDS_PER_HOUR) { k -> assertEquals("ID", call(i, null, WriteLink.Tools.ADD_TODO, todo("f$k", "x$k")).result) }
        assertEquals(Refusal.TOO_MANY, call(i, null, WriteLink.Tools.ADD_TODO, todo("f-over", "one too many")).refused)
        clock.advance(3_600_001L)
        assertEquals("ID", call(i, null, WriteLink.Tools.ADD_TODO, todo("f-later", "later")).result)
        assertNull(call(i, null, WriteLink.Tools.TODAY_COUNTS).due)
    }

    @Test fun `the tool list Ollama gets has all seven tools`() {
        val names = WriteLink.ollamaTools().toString()
        for (t in WriteLink.Tools.all) assertTrue("\"$t\"" in names, t)
    }
}
