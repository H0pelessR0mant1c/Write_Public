package app.write.core.crypto

import java.security.SecureRandom

/**
 * The only source of randomness for keys, salts and nonces: the platform CSPRNG (NIST SP 800-90A DRBG on current
 * Android and on Windows via the JDK's native provider).
 */
object Rng {
    private val random = SecureRandom()

    fun bytes(n: Int): ByteArray {
        require(n > 0) { "length must be positive" }
        return ByteArray(n).also { random.nextBytes(it) }
    }

    /** 128 random bits as lowercase hex: used for record IDs, so file names reveal nothing about content. */
    fun id(): String = bytes(16).toHex()
}

private val HEX = "0123456789abcdef".toCharArray()

fun ByteArray.toHex(): String {
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xff
        out[i * 2] = HEX[v ushr 4]
        out[i * 2 + 1] = HEX[v and 0x0f]
    }
    return String(out)
}

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "odd hex length" }
    return ByteArray(length / 2) { i ->
        val hi = Character.digit(this[i * 2], 16)
        val lo = Character.digit(this[i * 2 + 1], 16)
        require(hi >= 0 && lo >= 0) { "not hex" }
        ((hi shl 4) or lo).toByte()
    }
}
