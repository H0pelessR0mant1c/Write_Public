package app.write.core.crypto

import kotlinx.serialization.Serializable
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.HKDFParameters
import java.text.Normalizer

/**
 * Argon2id settings (RFC 9106). Stored next to each passphrase-wrapped key so the cost can be raised later.
 * Anything weaker than [FLOOR] is refused, so a tampered or downgraded file can't make cracking cheaper.
 */
@Serializable
data class Argon2Params(val memoryKiB: Int, val iterations: Int, val parallelism: Int) {
    init {
        require(memoryKiB in 1..(4 * 1024 * 1024)) { "memory out of range" }
        require(iterations in 1..100) { "iterations out of range" }
        require(parallelism in 1..16) { "parallelism out of range" }
    }

    fun meetsFloor(): Boolean =
        // OWASP Password Storage Cheat Sheet: m=46 MiB/t=1 and m=19 MiB/t=2 are equivalent minimums.
        (memoryKiB >= 46 * 1024 && iterations >= 1) || (memoryKiB >= 19 * 1024 && iterations >= 2)

    companion object {
        /** RFC 9106 §4, second recommended option: 64 MiB, t=3, p=4. Default on desktops and capable phones. */
        val DEFAULT = Argon2Params(memoryKiB = 64 * 1024, iterations = 3, parallelism = 4)
        /** For low-memory phones (the "Light" tier): OWASP's 46 MiB, t=1 floor plus one extra pass. */
        val LIGHT = Argon2Params(memoryKiB = 46 * 1024, iterations = 2, parallelism = 1)
        val FLOOR = Argon2Params(memoryKiB = 46 * 1024, iterations = 1, parallelism = 1)
    }
}

object Kdf {
    const val KEY_BYTES = 32

    /** Passphrase → 256-bit key with Argon2id v1.3. The passphrase is NFKC-normalised (NIST SP 800-63B §5.1.1.2). */
    fun argon2id(passphrase: CharArray, salt: ByteArray, params: Argon2Params): SecretBytes {
        require(params.meetsFloor()) { "Argon2id parameters below the security floor" }
        require(salt.size >= 16) { "salt too short" }
        val pw = normalizedUtf8(passphrase)
        try {
            return argon2idRaw(pw, salt, params, secret = null, additional = null, outLen = KEY_BYTES).let(SecretBytes::adopt)
        } finally {
            pw.wipe()
        }
    }

    /** Raw Argon2id, exposed for the RFC 9106 test vector. */
    internal fun argon2idRaw(
        password: ByteArray, salt: ByteArray, params: Argon2Params,
        secret: ByteArray?, additional: ByteArray?, outLen: Int,
    ): ByteArray {
        val b = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(params.iterations)
            .withMemoryAsKB(params.memoryKiB)
            .withParallelism(params.parallelism)
            .withSalt(salt)
        if (secret != null) b.withSecret(secret)
        if (additional != null) b.withAdditional(additional)
        val gen = Argon2BytesGenerator()
        gen.init(b.build())
        val out = ByteArray(outLen)
        gen.generateBytes(password, out)
        return out
    }

    /** HKDF-SHA-256 (RFC 5869). Used to derive purpose-bound subkeys from a root key. */
    fun hkdf(ikm: ByteArray, salt: ByteArray?, info: ByteArray, length: Int = KEY_BYTES): ByteArray {
        require(length in 1..(255 * 32)) { "bad HKDF length" }
        val gen = HKDFBytesGenerator(SHA256Digest())
        gen.init(HKDFParameters(ikm, salt, info))
        return ByteArray(length).also { gen.generateBytes(it, 0, length) }
    }

    fun subkey(root: SecretBytes, purpose: String): SecretBytes =
        root.withBytes { SecretBytes.adopt(hkdf(it, null, "write/key/$purpose".toByteArray(Charsets.UTF_8))) }

    private fun normalizedUtf8(passphrase: CharArray): ByteArray {
        // Normalizer needs a CharSequence; wrap the array without making a String where possible.
        val normalized = Normalizer.normalize(java.nio.CharBuffer.wrap(passphrase), Normalizer.Form.NFKC)
        val buf = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(normalized))
        val out = ByteArray(buf.remaining()).also { buf.get(it) }
        if (buf.hasArray()) buf.array().fill(0)
        return out
    }
}
