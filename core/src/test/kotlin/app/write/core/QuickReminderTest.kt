package app.write.core

import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.Repeat
import app.write.core.notes.AutoFile
import app.write.core.notes.QuickReminder
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickReminderTest {
    private val zone = ZoneId.of("Europe/London")
    /** Wednesday 2 December 2026, 10:00. */
    private val now = ZonedDateTime.of(2026, 12, 2, 10, 0, 0, 0, zone)

    private fun p(s: String) = QuickReminder.parse(s, now)

    @Test fun `weekday and time come out of the title`() {
        val r = p("call Sam fri 9am")
        assertEquals("Call Sam", r.title)
        assertEquals(ZonedDateTime.of(2026, 12, 4, 9, 0, 0, 0, zone), r.at)
        assertEquals(Repeat.NONE, r.repeat)
    }

    @Test fun `remind me to is dropped and tomorrow with 24 hour time works`() {
        val r = p("Remind me to renew parking permit tomorrow at 13:30")
        assertEquals("Renew parking permit", r.title)
        assertEquals(ZonedDateTime.of(2026, 12, 3, 13, 30, 0, 0, zone), r.at)
    }

    @Test fun `repeating reminders`() {
        val r = p("put the bins out every monday 7pm")
        assertEquals("Put the bins out", r.title)
        assertEquals(Repeat.WEEKLY, r.repeat)
        assertEquals(ZonedDateTime.of(2026, 12, 7, 19, 0, 0, 0, zone), r.at)
        assertEquals(Repeat.DAILY, p("vitamins every day 8am").repeat)
        assertEquals(Repeat.WEEKDAYS, p("stand-up weekdays 9:15").repeat)
    }

    @Test fun `a day and month, and relative times`() {
        val r = p("dentist 24 dec at 10am")
        assertEquals("Dentist", r.title)
        assertEquals(ZonedDateTime.of(2026, 12, 24, 10, 0, 0, 0, zone), r.at)
        val later = p("check the oven in 20 minutes")
        assertEquals("Check the oven", later.title)
        assertEquals(now.plusMinutes(20), later.at)
        // A date already gone this year means next year.
        assertEquals(2027, p("birthday card 3 jan").at!!.year)
    }

    @Test fun `a time already passed today moves to tomorrow, and numbers that aren't times stay`() {
        assertEquals(ZonedDateTime.of(2026, 12, 3, 9, 0, 0, 0, zone), p("water plants 9am").at)
        val r = p("order 3 boxes")
        assertEquals("Order 3 boxes", r.title)
        assertNull(r.at)
        assertEquals(ZonedDateTime.of(2026, 12, 2, 20, 0, 0, 0, zone), p("call mum tonight").at)
    }

    @Test fun `auto filing learns from filed notes and explains its guess`() {
        fun n(id: String, book: String?, text: String) = Note(id, text.substringBefore('.'), listOf(Block.Paragraph("p", text)), book, createdAt = 0, updatedAt = 0)
        val notes = listOf(
            n("1", "work", "Invoice for supplier. Labour and parts, pay by Friday."),
            n("2", "work", "Meeting with supplier about rates and the invoice."),
            n("3", "work", "Quarterly report. Revenue, invoice totals, budget."),
            n("4", "home", "Paella recipe. Saffron, bomba rice, stock."),
            n("5", "home", "Shopping list. Rice, eggs, saffron, lemons."),
            n("6", "home", "Recipe: lemon cake with eggs and butter."),
        )
        val model = assertNotNull(AutoFile.train(notes))
        val g = assertNotNull(model.guess(n("7", null, "New invoice from the supplier for the boiler parts")))
        assertEquals("work", g.notebookId)
        assertTrue(g.confidence > AutoFile.SURE, "${g.confidence}")
        assertTrue("invoice" in g.because || "supplier" in g.because, g.because.toString())
        assertEquals("home", model.guess(n("8", null, "Risotto recipe with saffron and rice"))!!.notebookId)
        // Too little to go on: no notebooks, or a note with no words.
        assertNull(AutoFile.train(notes.filter { it.notebookId == "work" }))
        assertNull(model.guess(n("9", null, "ok")))
    }
}
