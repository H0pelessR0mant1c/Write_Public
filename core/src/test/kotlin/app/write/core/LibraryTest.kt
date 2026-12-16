package app.write.core

import app.write.core.keys.WrongPassphraseException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryTest {
    @TempDir lateinit var dir: Path
    private val pass = pw("iron ledger satchel")
    private val clock = FakeClock()

    @Test fun `set up once, then unlock`() {
        val lib = Library(dir, clock)
        assertFalse(lib.isSetUp)
        lib.create(pass, FAST).close()
        assertTrue(lib.isSetUp)
        assertThrows<IllegalStateException> { lib.create(pass, FAST) }
        lib.unlock(pass).use { assertTrue(it.isOpen) }
    }

    @Test fun `locking wipes keys and blocks further use`() {
        val s = Library(dir, clock).create(pass, FAST)
        s.notes.create("x")
        s.close()
        assertFalse(s.isOpen)
        assertThrows<IllegalStateException> { s.notes.create("y") }
    }

    @Test fun `repeated wrong passphrases slow down`() {
        val lib = Library(dir, clock)
        lib.create(pass, FAST).close()
        repeat(3) { assertThrows<WrongPassphraseException> { lib.unlock(pw("wrong guess number $it")) } }
        val e = assertThrows<TooManyAttemptsException> { lib.unlock(pass) }
        assertEquals(1000, e.retryAfterMillis)
        clock.advance(1000)
        assertThrows<WrongPassphraseException> { lib.unlock(pw("another wrong guess")) }
        assertEquals(2000, assertThrows<TooManyAttemptsException> { lib.unlock(pass) }.retryAfterMillis)
        clock.advance(2000)
        lib.unlock(pass).close()   // the right passphrase resets the counter
        assertThrows<WrongPassphraseException> { lib.unlock(pw("one more wrong one")) }
        lib.unlock(pass).close()
    }

    @Test fun `changing the passphrase needs the current one`() {
        val lib = Library(dir, clock)
        lib.create(pass, FAST).use { s ->
            s.notes.create("kept")
            assertThrows<WrongPassphraseException> { s.changePassphrase(pw("not the current one"), pw("new passphrase here")) }
            s.changePassphrase(pass, pw("new passphrase here"))
        }
        assertThrows<WrongPassphraseException> { lib.unlock(pass) }
        lib.unlock(pw("new passphrase here")).use { assertEquals("kept", it.notes.active().single().title) }
    }

    @Test fun `quick unlock with the device key`() {
        val lib = Library(dir, clock)
        val dev = FakeDevice()
        lib.create(pass, FAST).use { it.enableDeviceUnlock(dev); it.notes.create("hi") }
        assertTrue(lib.hasDeviceUnlock)
        lib.unlockWithDevice(dev).use { assertEquals("hi", it.notes.active().single().title) }
        lib.unlock(pass).use { it.disableDeviceUnlock(dev) }
        assertFalse(lib.hasDeviceUnlock)
    }

    @Test fun `integrity problems stay visible until dismissed`() {
        val lib = Library(dir, clock)
        lib.create(pass, FAST).use { it.notes.create("a"); it.notes.create("b") }
        Files.walk(dir.resolve("rec/notes")).use { s -> s.filter { it.toString().endsWith(".wr") }.findFirst().get() }.let(Files::delete)
        lib.unlock(pass).use { assertEquals(listOf("Missing"), it.integrityEvents.map { e -> e.kind }) }
        lib.unlock(pass).use { s -> assertEquals(1, s.integrityEvents.size); assertTrue(s.newWarnings.isEmpty()); s.dismissIntegrityEvents() }
        lib.unlock(pass).use { assertTrue(it.integrityEvents.isEmpty()) }
    }
}
