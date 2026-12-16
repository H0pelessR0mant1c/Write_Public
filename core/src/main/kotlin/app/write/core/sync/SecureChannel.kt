package app.write.core.sync

import app.write.core.crypto.Kdf
import app.write.core.crypto.Rng
import app.write.core.crypto.wipe
import org.bouncycastle.crypto.generators.MLKEMKeyPairGenerator
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.MLKEMKeyGenerationParameters
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters
import org.bouncycastle.math.ec.rfc7748.X25519
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class HandshakeException(message: String) : IOException(message)

/**
 * The encrypted link between two paired devices.
 *
 * Handshake (one round trip, then key confirmation):
 * ```
 * C → S  "WRT1" | mode | X25519 eph pub (32) | ML-KEM-768 encaps key (1184) | nonce (32) | who-tag (16)
 * S → C  "WRT1" | X25519 eph pub (32) | ML-KEM-768 ciphertext (1088) | nonce (32)
 * keys = HKDF-SHA256(ikm = X25519 secret ‖ ML-KEM secret ‖ pairing key, salt = SHA-256(transcript))
 * C → S  confirm_C,  S → C  confirm_S      (HMAC over the transcript, inside the encrypted channel)
 * ```
 * - Mutual authentication comes from the 256-bit pairing key: without it nobody can derive the channel keys.
 * - Forward secrecy and post-quantum protection come from fresh X25519 + ML-KEM-768 keys every time (hybrid, so
 *   breaking one of the two isn't enough).
 * - The who-tag is an HMAC of a fresh nonce under the pairing key, so the server can find which device is calling
 *   without any fixed identifier ever being sent in the clear.
 *
 * Frames afterwards: 4-byte length ‖ AES-256-GCM(direction key, nonce = frame counter). Replayed, reordered or
 * truncated frames fail authentication and end the connection.
 */
class SecureChannel private constructor(
    private val input: DataInputStream,
    private val output: DataOutputStream,
    sendKey: ByteArray,
    recvKey: ByteArray,
    /** Six digits both devices can show, derived from the handshake: equal on both sides only if nobody is in between. */
    val safetyCode: String,
    /** The pairing key used (lets the server side know which device connected). */
    val peerKey: ByteArray,
    /** Extra key material for pairing: becomes the long-term pairing key. */
    internal val exporter: ByteArray,
) : AutoCloseable {
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val recvKey = SecretKeySpec(recvKey, "AES")
    private var sendCounter = 0L
    private var recvCounter = 0L

    @Synchronized fun send(payload: ByteArray) {
        require(payload.size <= MAX_FRAME) { "frame too large" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(sendCounter++)))
        val ct = c.doFinal(payload)
        output.writeInt(ct.size); output.write(ct); output.flush()
    }

    fun receive(): ByteArray {
        val len = input.readInt()
        if (len < 16 || len > MAX_FRAME + 16) throw IOException("bad frame length")
        val ct = ByteArray(len); input.readFully(ct)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, recvKey, GCMParameterSpec(128, nonce(recvCounter++)))
        return try { c.doFinal(ct) } catch (e: java.security.GeneralSecurityException) { throw IOException("frame failed authentication") }
    }

    override fun close() {
        try { output.close() } catch (_: IOException) { }
        try { input.close() } catch (_: IOException) { }
    }

    private fun nonce(counter: Long) = ByteBuffer.allocate(12).putInt(0).putLong(counter).array()

    companion object {
        const val MAX_FRAME = 4 * 1024 * 1024
        private val MAGIC = "WRT1".toByteArray()
        const val MODE_PAIR: Byte = 1
        const val MODE_SYNC: Byte = 2
        private val kem = MLKEMParameters.ml_kem_768
        private val rng = SecureRandom()

        /** Calling side. [psk] is the pairing key (or the one-time pairing secret from the QR code when pairing). */
        fun connect(input: InputStream, output: OutputStream, mode: Byte, psk: ByteArray): SecureChannel {
            val din = DataInputStream(input); val dout = DataOutputStream(output)
            val ephPriv = ByteArray(32).also { X25519.generatePrivateKey(rng, it) }
            val ephPub = ByteArray(32).also { X25519.generatePublicKey(ephPriv, 0, it, 0) }
            val kp = MLKEMKeyPairGenerator().apply { init(MLKEMKeyGenerationParameters(rng, kem)) }.generateKeyPair()
            val kemPub = (kp.public as MLKEMPublicKeyParameters).encoded
            val nonceC = Rng.bytes(32)
            val tag = hmac(psk, "who".toByteArray() + byteArrayOf(mode) + nonceC).copyOf(16)
            val m1 = MAGIC + byteArrayOf(mode) + ephPub + kemPub + nonceC + tag
            dout.write(m1); dout.flush()

            val m2 = readExactly(din, 4 + 32 + kem.encapsulationLength + 32)
            if (!m2.copyOf(4).contentEquals(MAGIC)) throw HandshakeException("not a Write device")
            val sPub = m2.copyOfRange(4, 36)
            val kemCt = m2.copyOfRange(36, 36 + kem.encapsulationLength)
            val dh = ByteArray(32)
            if (!X25519.calculateAgreement(ephPriv, 0, sPub, 0, dh, 0)) throw HandshakeException("bad key")
            val kemSecret = MLKEMExtractor(kp.private as MLKEMPrivateKeyParameters).extractSecret(kemCt)
            ephPriv.wipe()
            return finish(din, dout, m1, m2, dh, kemSecret, psk, client = true)
        }

        /**
         * Answering side. [findKey] gets the caller's mode and a check function; it returns the pairing key whose
         * tag matches, or null to drop the connection without a word (unknown callers learn nothing).
         */
        fun accept(input: InputStream, output: OutputStream, findKey: (mode: Byte, matches: (ByteArray) -> Boolean) -> ByteArray?): SecureChannel {
            val din = DataInputStream(input); val dout = DataOutputStream(output)
            val m1 = readExactly(din, 4 + 1 + 32 + KEM_PUB + 32 + 16)
            if (!m1.copyOf(4).contentEquals(MAGIC)) throw HandshakeException("not a Write device")
            val mode = m1[4]
            if (mode != MODE_PAIR && mode != MODE_SYNC) throw HandshakeException("unknown mode")
            var o = 5
            val cPub = m1.copyOfRange(o, o + 32); o += 32
            val kemPub = m1.copyOfRange(o, o + KEM_PUB); o += KEM_PUB
            val nonceC = m1.copyOfRange(o, o + 32); o += 32
            val tag = m1.copyOfRange(o, o + 16)
            val msg = "who".toByteArray() + byteArrayOf(mode) + nonceC
            val psk = findKey(mode) { k -> MessageDigest.isEqual(hmac(k, msg).copyOf(16), tag) } ?: throw HandshakeException("unknown device")

            val ephPriv = ByteArray(32).also { X25519.generatePrivateKey(rng, it) }
            val ephPub = ByteArray(32).also { X25519.generatePublicKey(ephPriv, 0, it, 0) }
            val enc = MLKEMGenerator(rng).generateEncapsulated(MLKEMPublicKeyParameters(kem, kemPub))
            val m2 = MAGIC + ephPub + enc.encapsulation + Rng.bytes(32)
            dout.write(m2); dout.flush()
            val dh = ByteArray(32)
            if (!X25519.calculateAgreement(ephPriv, 0, cPub, 0, dh, 0)) throw HandshakeException("bad key")
            ephPriv.wipe()
            return finish(din, dout, m1, m2, dh, enc.secret, psk, client = false)
        }

        private val KEM_PUB = 1184

        private fun finish(din: DataInputStream, dout: DataOutputStream, m1: ByteArray, m2: ByteArray, dh: ByteArray, kemSecret: ByteArray, psk: ByteArray, client: Boolean): SecureChannel {
            val th = MessageDigest.getInstance("SHA-256").digest(m1 + m2)
            val ikm = dh + kemSecret + psk
            val okm = Kdf.hkdf(ikm, th, "write/sync/v1/keys".toByteArray(), 160)
            ikm.wipe(); dh.wipe(); kemSecret.wipe()
            val c2s = okm.copyOfRange(0, 32); val s2c = okm.copyOfRange(32, 64); val confirm = okm.copyOfRange(64, 96)
            val exporter = okm.copyOfRange(96, 128); val code = okm.copyOfRange(128, 160)
            okm.wipe()
            val safety = (ByteBuffer.wrap(code).int.toLong() and 0xffffffffL).rem(1_000_000).toString().padStart(6, '0')
            val ch = SecureChannel(din, dout, if (client) c2s else s2c, if (client) s2c else c2s, safety, psk, exporter)
            val mine = hmac(confirm, (if (client) "C" else "S").toByteArray() + th)
            val theirs = hmac(confirm, (if (client) "S" else "C").toByteArray() + th)
            try {
                if (client) { ch.send(mine); check(ch.receive(), theirs) } else { check(ch.receive(), theirs); ch.send(mine) }
            } catch (e: IOException) {
                throw HandshakeException("the other device doesn't hold the same pairing key")
            } finally { confirm.wipe() }
            return ch
        }

        private fun check(got: ByteArray, want: ByteArray) { if (!MessageDigest.isEqual(got, want)) throw IOException("confirmation mismatch") }

        internal fun hmac(key: ByteArray, msg: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(msg) }

        private fun readExactly(din: DataInputStream, n: Int): ByteArray = ByteArray(n).also {
            try { din.readFully(it) } catch (e: EOFException) { throw HandshakeException("connection closed during handshake") }
        }
    }
}
