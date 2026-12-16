package app.write.core

import app.write.core.model.Reminder
import app.write.core.model.Repeat
import kotlin.test.Test
import kotlin.test.assertEquals

class ReminderModelTest {
    @Test fun `alerts before an event become the main time and the earlier ones`() {
        val due = 1_000_000_000_000L
        val r = Reminder.of(due, listOf(2880, 120), kind = "event", priority = 2, link = "n1")
        assertEquals(due - 120 * 60_000L, r.at)               // the latest alert is the main one
        assertEquals(listOf(due - 2880 * 60_000L), r.also)
        assertEquals(due, r.dueAt)
        assertEquals("event", r.kind); assertEquals(2, r.priority); assertEquals("n1", r.link)
        // No alerts given: at the time.
        assertEquals(due, Reminder.of(due, emptyList()).at)
        // Older reminders without a due time use their alert time.
        assertEquals(42L, Reminder(42L).dueAt)
        assertEquals(Repeat.NONE, r.repeat)
    }
}
