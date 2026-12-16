package app.write.desktop

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Checks the Windows Runtime plumbing behind Windows Hello on a real Windows machine (CI) without showing a prompt:
 * activation factories, HSTRINGs, buffers and async polling must all work for Hello to work.
 */
@EnabledOnOs(OS.WINDOWS)
class WindowsHelloTest {
    @Test fun `bytes survive a round trip through a Windows Runtime buffer`() {
        val data = ByteArray(300) { (it * 7).toByte() }
        assertContentEquals(data, WindowsHello.bufferRoundTrip(data))
    }

    @Test fun `asking whether Hello is set up answers without failing`() {
        // CI machines have no Hello set up; what matters is that the async call completes.
        WindowsHello.supportedOrThrow()
    }

    @Test fun `signing with a key that doesn't exist is reported, not treated as a cancel`() {
        // OpenAsync on a missing credential completes (NotFound on a PC with Hello) without a prompt. It must surface
        // as a Hello status so the person is told the key is gone, rather than look like they closed the prompt.
        val e = runCatching { WindowsHello.sign("write-test-missing-key", byteArrayOf(1)) }.exceptionOrNull()
        assertNotNull(e, "a missing key must not look like a cancel")
        assertTrue(generateSequence(e) { it.cause }.any { it is HelloStatusException }, "unexpected: $e")
    }
}
