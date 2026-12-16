package app.write.core

import app.write.core.scan.Events
import app.write.core.scan.Layout
import app.write.core.scan.Logins
import app.write.core.scan.Reading
import app.write.core.scan.TextLine
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Made-up text laid out like real screenshots; no real notes or photos. */
class ReadingTest {
    private var y = 0.05f
    private fun line(text: String, x: Float = 0.1f, h: Float = 0.02f, accent: Long? = null, gap: Float = 0.01f) =
        TextLine(x, y, x + 0.6f, y + h, text, accent = accent).also { y += h + gap }

    @Test fun `a dialogue log becomes a transcript with speaker colours`() {
        val blue = 0xFF56ACF9; val grey = 0xFFD7D5D8
        val lines = listOf(
            line("DIALOGUE", x = 0.07f, h = 0.025f),
            line("Ava", x = 0.12f, accent = grey), line("Shall I make some tea?", x = 0.09f),
            line("Bo", x = 0.12f, accent = blue), line("No thanks.", x = 0.09f),
            line("Ava", x = 0.12f, accent = grey), line("Then let's talk about the plan,", x = 0.09f),
            line("Ava", x = 0.12f, accent = grey), line("starting from the very", x = 0.09f), line("beginning.", x = 0.09f),
        )
        val r = assertIs<Reading.Conversation>(Layout.read(lines))
        assertEquals(listOf("Ava", "Bo", "Ava", "Ava"), r.messages.map { it.speaker })
        assertEquals(blue, r.messages[1].colour)
        assertEquals("Ava: starting from the very beginning.", r.text().lines().last())
        assertTrue(r.text().startsWith("Ava: Shall I make some tea?"))
    }

    @Test fun `a half-hidden first line is marked cut off, not given a speaker`() {
        val lines = listOf(
            line("days go by and nobody notices", x = 0.09f),
            line("Kit", x = 0.12f), line("Hello there.", x = 0.09f),
            line("Lu", x = 0.12f), line("Hi!", x = 0.09f),
            line("Kit", x = 0.12f), line("Nice day.", x = 0.09f),
        )
        val r = assertIs<Reading.Conversation>(Layout.read(lines))
        assertEquals(null, r.messages.first().speaker)
        assertTrue(r.messages.first().cutOff)
        assertTrue(r.text().lines().first().endsWith("(cut off)"))
    }

    @Test fun `a post with replies keeps names and handles, drops counts`() {
        val lines = listOf(
            line("Sam Example @samex"), line("Does anyone else keep notes on paper first?"), line("7:04 AM · 1/2/26 · 10K Views"),
            line("2.1K 8.2K 188K"),
            line("Robin @robin_r · 1d"), line("Paper first, always."), line("52 98 13K 852K"),
        )
        val r = assertIs<Reading.Thread>(Layout.read(lines))
        assertEquals("Sam Example (@samex): Does anyone else keep notes on paper first?", r.text().lines()[0])
        assertEquals("↳ Robin (@robin_r): Paper first, always.", r.text().lines()[1])
    }

    @Test fun `big repeated text is kept once, small repeats stay`() {
        val lines = listOf(
            TextLine(0.1f, 0.1f, 0.6f, 0.3f, "B60"), TextLine(0.6f, 0.1f, 0.95f, 0.3f, "B6"),
            TextLine(0.1f, 0.55f, 0.6f, 0.75f, "B60"),
            TextLine(0.1f, 0.8f, 0.3f, 0.81f, "kg"), TextLine(0.1f, 0.82f, 0.3f, 0.83f, "kg"),
        )
        val r = assertIs<Reading.Plain>(Layout.read(lines))
        assertEquals(1, r.lines.count { it.contains("B60") })
        assertEquals(2, r.lines.count { it == "kg" })
        assertEquals(2, r.folded.values.first())
    }

    @Test fun `alike pages are grouped`() {
        val a = "Trust is the prerequisite; it is what creates prosperity, growth and stability"
        val b = "Trust is the prerequisite it is what creates prosperity growth and economic stability"
        val c = "773 learners registered, 127 organisations represented"
        assertEquals(listOf(listOf(0, 1), listOf(2)), Layout.samePages(listOf(a, b, c)))
    }

    private val zone = ZoneId.of("Asia/Dubai")
    private val now = ZonedDateTime.of(2026, 12, 10, 12, 0, 0, 0, zone)

    @Test fun `an invite becomes an event with reminders two days and two hours before`() {
        y = 0.05f
        val lines = listOf(
            line("You're invited", h = 0.02f), line("Garden Party 2027", h = 0.06f),
            line("14 January 2027 · Riverside Hall", h = 0.02f), line("Doors open 7:30 PM", h = 0.02f),
            line("Scan at the door", h = 0.015f),
        )
        val e = assertNotNull(Events.find(lines, now))
        assertEquals("Garden Party 2027", e.title)
        assertEquals(ZonedDateTime.of(2027, 1, 14, 19, 30, 0, 0, zone), e.start)
        assertEquals("Riverside Hall", e.place)
        assertEquals(listOf(e.start.minusDays(2), e.start.minusHours(2)), e.reminders(now))
    }

    @Test fun `timetables, past dates and dates without a time are not events`() {
        y = 0.05f
        val table = listOf(line("Timetable 2027"), line("1 Jan 2027"), line("15:00 5:30 14:45 5:15"), line("15:30 6:00 15:15 5:45"))
        assertNull(Events.find(table, now))
        y = 0.05f
        assertNull(Events.find(listOf(line("Summit"), line("26 November 2026 · 9:00")), now))
        y = 0.05f
        assertNull(Events.find(listOf(line("Summit"), line("26 March 2027")), now))
        y = 0.05f
        // A year left out means the next time that date comes round.
        assertEquals(2027, Events.find(listOf(line("Lunch"), line("Mar 3 at 1pm")), now)!!.start.year)
    }

    @Test fun `a login screenshot gives site, username and password, with look-alike characters marked`() {
        y = 0.05f
        val lines = listOf(line("Sign in to Example Mail"), line("mail.example.com"), line("Email: sam@example.org"), line("Password"), line("tr0ub4dor&3"))
        val l = assertNotNull(Logins.find(lines))
        assertEquals("mail.example.com", l.site)
        assertEquals("sam@example.org", l.username)
        assertEquals("tr0ub4dor&3", l.password)
        assertTrue(2 in l.unsure, "the 0 can be an O")
        y = 0.05f
        assertNull(Logins.find(listOf(line("Hello"), line("No secrets here"))))
    }
}
