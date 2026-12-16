package app.write.core

import app.write.core.crypto.Aead
import app.write.core.crypto.Argon2Params
import app.write.core.crypto.CryptoException
import app.write.core.crypto.Kdf
import app.write.core.crypto.Padding
import app.write.core.crypto.SecretBytes
import app.write.core.crypto.hexToBytes
import app.write.core.crypto.toHex
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CryptoTest {
    @Test fun `HKDF-SHA256 matches RFC 5869 test case 1`() {
        val okm = Kdf.hkdf(ByteArray(22) { 0x0b }, "000102030405060708090a0b0c".hexToBytes(), "f0f1f2f3f4f5f6f7f8f9".hexToBytes(), 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.toHex())
    }

    @Test fun `Argon2id matches RFC 9106 section 5_3 test vector`() {
        val tag = Kdf.argon2idRaw(
            password = ByteArray(32) { 1 }, salt = ByteArray(16) { 2 },
            params = Argon2Params(memoryKiB = 32, iterations = 3, parallelism = 4),
            secret = ByteArray(8) { 3 }, additional = ByteArray(12) { 4 }, outLen = 32,
        )
        assertEquals("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659", tag.toHex())
    }

    @Test fun `Argon2id refuses parameters below the floor`() {
        assertThrows<IllegalArgumentException> { Kdf.argon2id(pw("correct horse battery"), ByteArray(32), Argon2Params(1024, 1, 1)) }
        assertTrue(Argon2Params.DEFAULT.meetsFloor()); assertTrue(Argon2Params.LIGHT.meetsFloor()); assertTrue(Argon2Params.FLOOR.meetsFloor())
        assertFalse(Argon2Params(19 * 1024, 1, 1).meetsFloor())
    }

    @Test fun `passphrases are Unicode-normalised so the same words always unlock`() {
        val salt = ByteArray(32) { 9 }
        val composed = Kdf.argon2id(pw("caf\u00e9 au lait, s'il vous pla\u00eet"), salt, FAST)
        val decomposed = Kdf.argon2id(pw("cafe\u0301 au lait, s'il vous plai\u0302t"), salt, FAST)
        assertTrue(composed.contentEquals(decomposed))
        val other = Kdf.argon2id(pw("cafe au lait, s'il vous plait"), salt, FAST)
        assertFalse(composed.contentEquals(other))
    }

    @Test fun `AES-GCM round trip, fresh randomness every time`() {
        val key = SecretBytes.random(32)
        val msg = "Bring the laser measure.".toByteArray()
        val a = Aead.seal(key, msg, "ctx".toByteArray())
        val b = Aead.seal(key, msg, "ctx".toByteArray())
        assertNotEquals(a.toHex(), b.toHex())
        assertContentEquals(msg, Aead.open(key, a, "ctx".toByteArray()))
        assertContentEquals(ByteArray(0), Aead.open(key, Aead.seal(key, ByteArray(0), ByteArray(0)), ByteArray(0)))
    }

    @Test fun `changing any single byte is detected`() {
        val key = SecretBytes.random(32)
        val sealed = Aead.seal(key, ByteArray(100) { it.toByte() }, "aad".toByteArray())
        for (i in sealed.indices) {
            val t = sealed.copyOf(); t[i] = (t[i].toInt() xor 0x01).toByte()
            assertThrows<CryptoException>("byte $i") { Aead.open(key, t, "aad".toByteArray()) }
        }
    }

    @Test fun `wrong key, wrong context, truncation and junk are all refused`() {
        val key = SecretBytes.random(32)
        val sealed = Aead.seal(key, "secret".toByteArray(), "notes|a".toByteArray())
        assertThrows<CryptoException> { Aead.open(SecretBytes.random(32), sealed, "notes|a".toByteArray()) }
        assertThrows<CryptoException> { Aead.open(key, sealed, "notes|b".toByteArray()) }
        assertThrows<CryptoException> { Aead.open(key, sealed.copyOf(sealed.size - 1), "notes|a".toByteArray()) }
        assertThrows<CryptoException> { Aead.open(key, ByteArray(10), "notes|a".toByteArray()) }
        assertThrows<CryptoException> { Aead.open(key, ByteArray(0), "notes|a".toByteArray()) }
        assertThrows<IllegalArgumentException> { Aead.seal(SecretBytes.random(16), ByteArray(1), ByteArray(0)) }
    }

    @Test fun `wiped keys can't be used and never print`() {
        val key = SecretBytes.random(32)
        assertEquals("SecretBytes(redacted)", key.toString())
        key.close()
        assertTrue(key.isClosed)
        assertThrows<IllegalStateException> { Aead.seal(key, ByteArray(1), ByteArray(0)) }
    }

    @Test fun `Padme padding round-trips every length and hides exact sizes`() {
        var last = 0
        for (n in 0..5000) {
            val data = ByteArray(n) { (it * 31).toByte() }
            val p = Padding.pad(data)
            assertContentEquals(data, Padding.unpad(p), "length $n")
            assertTrue(p.size >= n + 4 && p.size >= last)
            last = p.size
            if (n > 1000) assertTrue(p.size <= (n + 4) * 1.12 + 1, "overhead at $n")
        }
        assertTrue(Padding.pad(ByteArray(10)).size == Padding.pad(ByteArray(200)).size)
    }

    @Test fun `bad padding is refused`() {
        val p = Padding.pad("hello".toByteArray())
        assertThrows<CryptoException> { Padding.unpad(p.copyOf().also { it[0] = 0x7f }) }
        assertThrows<CryptoException> { Padding.unpad(p.copyOf().also { it[it.size - 1] = 1 }) }
        assertThrows<CryptoException> { Padding.unpad(ByteArray(2)) }
    }
}
