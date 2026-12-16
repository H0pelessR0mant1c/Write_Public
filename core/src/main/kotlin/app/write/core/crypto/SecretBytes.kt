package app.write.core.crypto

import java.security.MessageDigest

/**
 * Key material held in memory. Wiped with [close]; never printed.
 *
 * The JVM can't guarantee that no copy of a byte array survives (the garbage collector may move it), so this is
 * best effort, as documented in docs/security/CRYPTO.md. What it does guarantee is that Write's own code drops and
 * zeroes keys on lock, and that a key can't leak through logs or toString().
 */
class SecretBytes private constructor(private var bytes: ByteArray?) : AutoCloseable {

    val size: Int get() = checkOpen().size

    /** Runs [block] with direct access to the bytes. The array must not be kept beyond the block. */
    inline fun <T> withBytes(block: (ByteArray) -> T): T = block(unsafeBytes())

    @PublishedApi internal fun unsafeBytes(): ByteArray = checkOpen()

    fun copy(): SecretBytes = SecretBytes(checkOpen().copyOf())

    val isClosed: Boolean get() = bytes == null

    override fun close() {
        bytes?.fill(0)
        bytes = null
    }

    /** Constant-time comparison. */
    fun contentEquals(other: SecretBytes): Boolean = MessageDigest.isEqual(checkOpen(), other.checkOpen())

    override fun toString(): String = "SecretBytes(redacted)"
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)

    private fun checkOpen(): ByteArray = bytes ?: throw IllegalStateException("key material was wiped")

    companion object {
        /** Takes ownership of [bytes]: the caller must not use or wipe the array afterwards. */
        fun adopt(bytes: ByteArray): SecretBytes = SecretBytes(bytes)

        /** Copies [bytes]; the caller still owns (and should wipe) the original. */
        fun copyOf(bytes: ByteArray): SecretBytes = SecretBytes(bytes.copyOf())

        fun random(length: Int): SecretBytes = SecretBytes(Rng.bytes(length))
    }
}

fun ByteArray.wipe() = fill(0)
fun CharArray.wipe() = fill('\u0000')
