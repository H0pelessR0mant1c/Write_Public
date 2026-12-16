package app.write.core

import app.write.core.crypto.Aead
import app.write.core.crypto.CryptoException
import app.write.core.crypto.SecretBytes
import app.write.core.keys.DeviceKeyProtector
import app.write.core.keys.Keyring
import app.write.core.keys.PassphrasePolicy
import app.write.core.keys.WrongPassphraseException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeyringTest {
    private val pass = pw("amber quill folio 2026")

    @Test fun `keyring file holds no plaintext key and unlocks with the passphrase`() {
        val (file, keys) = Keyring.create(pass, FAST)
        val probe = Aead.seal(keys.notes, "hi".toByteArray(), ByteArray(0))
        val text = Keyring.encode(file).toString(Charsets.UTF_8)
        // Neither the root key nor any derived key appears in the file, in base64 or hex.
        val secrets = listOf(keys.rootCopy(), keys.notes, keys.blobs, keys.manifest).map { k -> k.withBytes { it.copyOf() } }
        keys.close()
        for (k in secrets) {
            assertFalse(text.contains(java.util.Base64.getEncoder().encodeToString(k).trimEnd('=')))
            assertFalse(text.contains(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(k)))
            assertFalse(text.lowercase().contains(k.joinToString("") { "%02x".format(it) }))
        }
        val again = Keyring.unlock(Keyring.decode(text.toByteArray()), pass)
        assertContentEquals("hi".toByteArray(), Aead.open(again.notes, probe, ByteArray(0)))
    }

    @Test fun `wrong passphrase is refused`() {
        val (file, keys) = Keyring.create(pass, FAST); keys.close()
        assertThrows<WrongPassphraseException> { Keyring.unlock(file, pw("amber quill folio 2025")) }
    }

    @Test fun `editing the KDF settings in the file makes unlock fail rather than weaker`() {
        val (file, keys) = Keyring.create(pass, FAST); keys.close()
        val tampered = file.copy(passphrase = file.passphrase!!.copy(params = file.passphrase.params.copy(iterations = 2)))
        assertThrows<WrongPassphraseException> { Keyring.unlock(tampered, pass) }
        val weak = file.copy(passphrase = file.passphrase.copy(params = app.write.core.crypto.Argon2Params(1024, 1, 1)))
        assertThrows<CryptoException> { Keyring.unlock(weak, pass) }
    }

    @Test fun `changing the passphrase keeps the same data keys`() {
        val (file, keys) = Keyring.create(pass, FAST)
        val probe = Aead.seal(keys.notes, "kept".toByteArray(), ByteArray(0))
        val changed = Keyring.changePassphrase(file, keys, pw("a brand new passphrase"))
        keys.close()
        assertThrows<WrongPassphraseException> { Keyring.unlock(changed, pass) }
        val k2 = Keyring.unlock(changed, pw("a brand new passphrase"))
        assertContentEquals("kept".toByteArray(), Aead.open(k2.notes, probe, ByteArray(0)))
    }

    @Test fun `vault key is stable, separate from the notes key, and wiped on close`() {
        val (file, keys) = Keyring.create(pass, FAST)
        val v1 = Keyring.openVault(file, keys)
        val k2 = Keyring.unlock(file, pass)
        val v2 = Keyring.openVault(file, k2)
        assertTrue(v1.contentEquals(v2))
        assertFalse(v1.contentEquals(keys.notes))
        keys.close(); assertTrue(keys.isClosed)
        assertThrows<IllegalStateException> { keys.notes.size }
    }

    @Test fun `device quick-unlock works and is bound to its provider`() {
        val (file, keys) = Keyring.create(pass, FAST)
        val dev = FakeDevice()
        val withDev = Keyring.enableDeviceUnlock(file, keys, dev)
        val probe = Aead.seal(keys.notes, "x".toByteArray(), ByteArray(0)); keys.close()
        val k = Keyring.unlockWithDevice(withDev, dev)
        assertContentEquals("x".toByteArray(), Aead.open(k.notes, probe, ByteArray(0)))
        assertThrows<CryptoException> { Keyring.unlockWithDevice(withDev, FakeDevice("other")) }
        val off = Keyring.disableDeviceUnlock(withDev, dev)
        assertNull(off.device); assertTrue(dev.destroyed)
        assertThrows<IllegalStateException> { Keyring.unlockWithDevice(off, dev) }
    }

    @Test fun `damaged keyring file is reported, not crashed on`() {
        assertThrows<CryptoException> { Keyring.decode("{not json".toByteArray()) }
        assertThrows<CryptoException> { Keyring.decode("{\"format\":2}".toByteArray()) }
    }

    @Test fun `passphrase policy follows NIST 800-63B`() {
        assertIs<PassphrasePolicy.Result.TooShort>(PassphrasePolicy.check(pw("short one")))
        assertEquals(PassphrasePolicy.Result.Repetitive, PassphrasePolicy.check(pw("aaaaaaaaaaaaaaaa")))
        assertEquals(PassphrasePolicy.Result.Common, PassphrasePolicy.check(pw("Password1234"), setOf("password1234")))
        assertEquals(PassphrasePolicy.Result.Ok, PassphrasePolicy.check(pw("amber quill folio")))
        // Emoji and other scripts count by character, not by UTF-16 unit.
        assertIs<PassphrasePolicy.Result.TooShort>(PassphrasePolicy.check(pw("🔑".repeat(6))))
        assertEquals(PassphrasePolicy.Result.Ok, PassphrasePolicy.check(pw("墨水笔记本很安全的密码短语吧")))
    }
}

/** Stands in for Android Keystore / DPAPI in tests: a key that only this object holds. */
class FakeDevice(override val provider: String = "test-device") : DeviceKeyProtector {
    private val hw = SecretBytes.random(32)
    var destroyed = false
    override fun wrap(secret: ByteArray, context: ByteArray) = Aead.seal(hw, secret, context)
    override fun unwrap(wrapped: ByteArray, context: ByteArray) = Aead.open(hw, wrapped, context)
    override fun destroy() { destroyed = true }
}
