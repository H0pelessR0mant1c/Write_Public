package app.write.core

import app.write.core.scan.Reading
import kotlin.test.Test
import kotlin.test.assertEquals

class ScanHyphenTest {
    @Test fun `words split across lines are joined, real dashes are not`() {
        assertEquals("impeach v. charge with serious misconduct. impeachment n.",
            Reading.Plain(listOf("impeach v. charge with serious misconduct. im-", "peachment n.")).text())
        assertEquals("Fullbody Protection -\nBumper", Reading.Plain(listOf("Fullbody Protection -", "Bumper")).text())
        assertEquals("well-\nKnown", Reading.Plain(listOf("well-", "Known")).text())
        assertEquals("a\nb", Reading.Plain(listOf("a", "b")).text())
    }
}
