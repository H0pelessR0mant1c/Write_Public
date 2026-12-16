package app.write.core

import app.write.core.model.Block
import app.write.core.model.DayPage
import app.write.core.model.Reminder
import app.write.core.notes.Planner
import app.write.core.notes.Sides
import app.write.core.notes.WorkHours
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlannerTest {
    @TempDir lateinit var dir: Path
    private val pass = pw("midnight nib inkwell")
    private val clock = FakeClock()
    private val day = LocalDate.of(2026, 12, 15)

    @Test fun `day pages are made when something goes on them, and keep to-dos, notes and trackers across unlocks`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val p = Planner(s.notes)
            val book = p.ensureBook("")
            assertEquals(book.id, p.ensureBook("").id)          // one planner, not one per call
            assertTrue(p.pages(book.id).isEmpty())
            p.addTodo(book.id, day, "Call Sam back")
            p.addNote(book.id, day, "Slept well; the new pillow helps.")
            p.setValue(book.id, day, "mood", "4")
            p.setValue(book.id, day, "water", "750")
            p.addMoney(book.id, day, "spend", "Corner Grocer", 1420)
            p.addMoney(book.id, day, "spend", "Coffee", 320)
            assertEquals(1, p.pages(book.id).size)
            val page = p.page(book.id, day)!!
            assertEquals("Tuesday 15 December 2026", page.title)
            assertEquals(1740, Planner.moneyTotal(page, "spend"))
        }
        Library(dir, clock).unlock(pass).use { s ->
            val p = Planner(s.notes)
            val book = p.book("")!!
            val page = p.page(book.id, day)!!
            assertEquals(listOf("Call Sam back"), page.blocks.filterIsInstance<Block.Check>().map { it.text })
            assertEquals("Slept well; the new pillow helps.", page.plainText().lines().last())
            assertEquals("4", page.day!!.values["mood"])
            assertTrue(book.planner!!.trackers.any { it.id == "water" })
        }
    }

    @Test fun `an unfinished to-do moves to tomorrow, and ticking it counts`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val p = Planner(s.notes)
            val book = p.ensureBook("")
            p.addTodo(book.id, day, "Book the dentist")
            val n = p.addTodo(book.id, day, "Water the plants")
            val plants = n.blocks.filterIsInstance<Block.Check>().last()
            p.toggle(n.id, plants.id)
            assertEquals(1 to 2, p.page(book.id, day)!!.checklistProgress())
            val dentist = p.page(book.id, day)!!.blocks.filterIsInstance<Block.Check>().first { !it.done }
            p.moveToNextDay(book.id, day, dentist.id)
            assertEquals(1 to 1, p.page(book.id, day)!!.checklistProgress())
            assertEquals(listOf("Book the dentist"), p.page(book.id, day.plusDays(1))!!.blocks.filterIsInstance<Block.Check>().map { it.text })
        }
    }

    @Test fun `top three keeps the last three starred, and scanned unsure to-dos are underlined`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val p = Planner(s.notes)
            val book = p.ensureBook("")
            listOf("A", "B", "C", "D").forEach { p.addTodo(book.id, day, it) }
            p.addTodo(book.id, day, "cal the plumber", unsure = true)
            val ids = p.page(book.id, day)!!.blocks.map { it.id }
            ids.take(4).forEach { p.toggleTop(book.id, day, it) }
            assertEquals(ids.subList(1, 4), Planner.topOf(p.page(book.id, day)))
            p.toggleTop(book.id, day, ids[2])
            assertEquals(listOf(ids[1], ids[3]), Planner.topOf(p.page(book.id, day)))
            val unsure = p.page(book.id, day)!!.blocks.last() as Block.Check
            assertEquals(app.write.core.model.SpanStyle.UNDERLINE, unsure.spans.single().style)
        }
    }

    @Test fun `two pages for one day, made on two devices, merge into one`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val p = Planner(s.notes)
            val book = p.ensureBook("")
            val a = s.notes.create("Tuesday 15 December 2026", listOf(Block.Check("a", "From the phone")), book.id).let { s.notes.update(it.copy(day = DayPage(day.toString(), mapOf("mood" to "3")))) }
            clock.advance(1000)
            s.notes.create("Tuesday 15 December 2026", listOf(Block.Check("b", "From the laptop")), book.id).let { s.notes.update(it.copy(day = DayPage(day.toString(), mapOf("water" to "500")))) }
            val merged = p.page(book.id, day)!!
            assertEquals(a.id, merged.id)
            assertEquals(listOf("From the phone", "From the laptop"), merged.blocks.filterIsInstance<Block.Check>().map { it.text })
            assertEquals(mapOf("mood" to "3", "water" to "500"), merged.day!!.values)
            assertEquals(1, s.notes.inNotebook(book.id).size)
        }
    }

    @Test fun `streaks count back from today, and the cycle day from the last period`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val p = Planner(s.notes)
            val book = p.ensureBook("")
            for (i in 1..4) p.setValue(book.id, day.minusDays(i.toLong()), "plants", "1")
            p.setValue(book.id, day.minusDays(6), "plants", "1")
            val pages = p.pages(book.id)
            assertEquals(4, Planner.streak(pages, "plants", day))         // not done yet today: the streak still stands
            p.setValue(book.id, day, "plants", "1")
            assertEquals(5, Planner.streak(p.pages(book.id), "plants", day))
            for (i in 10..13) p.setValue(book.id, day.minusDays(i.toLong()), "cycle", "1")
            assertEquals(14, Planner.cycleDay(p.pages(book.id), "cycle", day))
            assertNull(Planner.cycleDay(p.pages(book.id), "nothing", day))
        }
    }

    @Test fun `money is read the way people type it`() {
        assertEquals(1420, Planner.parseMoney("14.20"))
        assertEquals(1420, Planner.parseMoney("£14.2"))
        assertEquals(1420, Planner.parseMoney("14,20"))
        assertEquals(123400, Planner.parseMoney("1,234"))
        assertNull(Planner.parseMoney("lunch"))
        assertEquals("£14.20", Planner.money(1420, "£"))
    }

    @Test fun `work and personal each get their own planner, reminders and notebooks`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val p = Planner(s.notes)
            val home = p.ensureBook("")
            val work = p.ensureBook(Sides.WORK)
            assertNotEquals(home.id, work.id)
            assertEquals(home.id, p.ensureBook(Sides.PERSONAL).id)
            assertTrue(work.planner!!.trackers.any { it.id == "focus" })
            val books = s.notes.notebooks.value
            val call = s.notes.create("Call the agency").let { s.notes.update(it.copy(reminder = Reminder(at = 1, kind = "work"))) }
            val plants = s.notes.create("Water the plants")
            assertEquals(Sides.WORK, Sides.of(call, books))
            assertEquals(Sides.PERSONAL, Sides.of(plants, books))
            assertTrue(Sides.shows(Sides.of(call, books), Sides.WORK))
            assertTrue(!Sides.shows(Sides.of(call, books), Sides.PERSONAL))
            assertTrue(Sides.bookShows(home.copy(side = ""), Sides.WORK))       // unmarked notebooks show on both sides
            assertTrue(!Sides.bookShows(work, Sides.PERSONAL))
        }
    }

    @Test fun `work reminders outside work hours wait until they start`() {
        val zone = ZoneId.of("Europe/London")
        val hours = WorkHours()
        fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(at(2026, 12, 15, 10, 0), hours.defer(at(2026, 12, 15, 10, 0), zone))     // Tuesday 10:00: rings
        assertEquals(at(2026, 12, 15, 9, 0), hours.defer(at(2026, 12, 15, 7, 30), zone))     // Tuesday 07:30 → 09:00
        assertEquals(at(2026, 12, 16, 9, 0), hours.defer(at(2026, 12, 15, 18, 0), zone))     // Tuesday 18:00 → Wednesday 09:00
        assertEquals(at(2026, 12, 21, 9, 0), hours.defer(at(2026, 12, 19, 11, 0), zone))     // Saturday → Monday 09:00
        assertEquals("Mon–Fri, 09:00–17:30", hours.label())
    }
}
