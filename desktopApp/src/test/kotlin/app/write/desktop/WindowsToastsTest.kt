package app.write.desktop

import app.write.core.model.Repeat
import app.write.ui.ScheduledReminder
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsToastsTest {
    @TempDir lateinit var dir: Path

    @Test fun `toast text is escaped and a hidden title stays hidden`() {
        val now = 1_000_000L
        val items = WindowsToasts.items(listOf(
            ScheduledReminder("n1", now + 60_000, "Call <Sam> & \"Jo\"", Repeat.NONE),
            ScheduledReminder("n2", now + 120_000, "", Repeat.NONE, key = "n2#0"),
            ScheduledReminder("n3", now - 5_000, "past", Repeat.NONE),
        ), now)
        assertEquals(2, items.size)
        val x = WindowsToasts.xml(items[0])
        assertTrue("Call &lt;Sam&gt; &amp; &quot;Jo&quot;" in x, x)
        assertTrue("write:open?note=n1" in x && "write:done?note=n1" in x)
        assertTrue("You have a reminder" in WindowsToasts.xml(items[1]))
        // Each alert of a note has its own tag, so a note's early alert and main one don't replace each other.
        assertTrue(items[0].tag != items[1].tag)
    }

    @Test fun `only well-formed write links become actions`() {
        assertEquals("open:Ab12_cd", WindowsToasts.action("write:open?note=Ab12_cd"))
        assertEquals("done:Ab12_cd", WindowsToasts.action("write:done?note=Ab12_cd"))
        assertNull(WindowsToasts.action("write:open?note=../../x"))
        assertNull(WindowsToasts.action("write:delete?note=abcd"))
        assertNull(WindowsToasts.action("https://example.org"))
        assertNull(WindowsToasts.action(null))
    }

    @Test fun `a second launch hands its request to the first`() {
        assertTrue(WindowsToasts.claim(dir, null))
        // Within the same process the lock is already held, so a second claim reports another Write is running.
        assertFalse(WindowsToasts.claim(dir, "open:abcd1234"))
        assertEquals("open:abcd1234", WindowsToasts.takeRequest(dir))
        assertNull(WindowsToasts.takeRequest(dir))
    }
}
