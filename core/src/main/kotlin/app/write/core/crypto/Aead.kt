package app.write.core.crypto

import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Decryption failed: wrong key, wrong context, or the data was changed. Deliberately says nothing more. */
class CryptoException(message: String = "could not decrypt: wrong key or damaged data") : Exception(message)

/**
 * AES-256-GCM with a fresh key for every message.
 *
 * Wire format v1: `0x01 | salt (32) | nonce (12) | ciphertext | tag (16)`.
 *
 * Each message is encrypted under `HKDF-SHA256(key, salt, "write/aead/v1")` with a random 32-byte salt, so no
 * AES key ever encrypts more than one message. That removes the NIST SP 800-38D limit of 2^32 random nonces per key
 * from the picture entirely (the same idea as Tink's AES-GCM-HKDF and the AWS Encryption SDK's key derivation).
 * AES-GCM itself comes from the platform provider (BoringSSL/Conscrypt on Android, SunJCE on Windows).
 */
object Aead {
    const val VERSION: Byte = 1
    private const val SALT = 32
    private const val NONCE = 12
    private const val TAG_BITS = 128
    const val OVERHEAD = 1 + SALT + NONCE + TAG_BITS / 8
    private val INFO = "write/aead/v1".toByteArray(Charsets.UTF_8)

    fun seal(key: SecretBytes, plaintext: ByteArray, aad: ByteArray): ByteArray {
        require(key.size == 32) { "AES-256 key required" }
        val salt = Rng.bytes(SALT)
        val nonce = Rng.bytes(NONCE)
        val msgKey = key.withBytes { Kdf.hkdf(it, salt, INFO) }
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(msgKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            c.updateAAD(header(aad))
            val ct = c.doFinal(plaintext)
            return ByteBuffer.allocate(1 + SALT + NONCE + ct.size)
                .put(VERSION).put(salt).put(nonce).put(ct).array()
        } finally {
            msgKey.wipe()
        }
    }

    fun open(key: SecretBytes, message: ByteArray, aad: ByteArray): ByteArray {
        require(key.size == 32) { "AES-256 key required" }
        if (message.size < OVERHEAD || message[0] != VERSION) throw CryptoException()
        val salt = message.copyOfRange(1, 1 + SALT)
        val nonce = message.copyOfRange(1 + SALT, 1 + SALT + NONCE)
        val msgKey = key.withBytes { Kdf.hkdf(it, salt, INFO) }
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(msgKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            c.updateAAD(header(aad))
            return c.doFinal(message, 1 + SALT + NONCE, message.size - 1 - SALT - NONCE)
        } catch (_: AEADBadTagException) {
            throw CryptoException()
        } catch (_: java.security.GeneralSecurityException) {
            throw CryptoException()
        } finally {
            msgKey.wipe()
        }
    }

    // The version byte is authenticated too, so a message can't be replayed under a future format.
    private fun header(aad: ByteArray) = byteArrayOf(VERSION) + aad
}

/**
 * Padmé padding (Nikitin et al., 2019): rounds a length up so that at most O(log log n) bits of it leak.
 * Stored notes are padded before encryption, so file sizes don't give away how long a note is.
 * Format: 4-byte big-endian real length | data | zeros.
 */
object Padding {
    private const val MIN = 256

    fun paddedLength(len: Int): Int {
        val l = maxOf(len, MIN)
        val e = 31 - Integer.numberOfLeadingZeros(l)          // floor(log2 l)
        val s = (31 - Integer.numberOfLeadingZeros(e)) + 1    // floor(log2 e) + 1
        val lastBits = e - s
        val mask = (1 shl lastBits) - 1
        return (l + mask) and mask.inv()
    }

    fun pad(data: ByteArray): ByteArray {
        val total = paddedLength(data.size + 4)
        return ByteBuffer.allocate(total).putInt(data.size).put(data).array()
    }

    fun unpad(padded: ByteArray): ByteArray {
        if (padded.size < 4) throw CryptoException("bad padding")
        val len = ByteBuffer.wrap(padded, 0, 4).int
        if (len < 0 || len > padded.size - 4) throw CryptoException("bad padding")
        for (i in 4 + len until padded.size) if (padded[i] != 0.toByte()) throw CryptoException("bad padding")
        return padded.copyOfRange(4, 4 + len)
    }
}
