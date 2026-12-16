package app.write.core.vault

import java.net.URLDecoder
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Time-based one-time passwords (RFC 6238 / RFC 4226), computed on the device. */
data class Totp(val secret: ByteArray, val digits: Int = 6, val period: Int = 30, val algorithm: String = "SHA1", val issuer: String = "", val account: String = "") {
    init {
        require(digits in 6..8) { "digits must be 6–8" }
        require(period in 10..300) { "period must be 10–300 s" }
        require(algorithm in setOf("SHA1", "SHA256", "SHA512")) { "unsupported algorithm" }
        require(secret.isNotEmpty()) { "empty secret" }
    }

    fun code(timeMillis: Long): String = hotp(Math.floorDiv(timeMillis / 1000, period.toLong()))

    fun secondsLeft(timeMillis: Long): Int = period - ((timeMillis / 1000) % period).toInt()

    internal fun hotp(counter: Long): String {
        val mac = Mac.getInstance("Hmac$algorithm")
        mac.init(SecretKeySpec(secret, "Hmac$algorithm"))
        val h = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array())
        val o = h[h.size - 1].toInt() and 0x0f
        val bin = ((h[o].toInt() and 0x7f) shl 24) or ((h[o + 1].toInt() and 0xff) shl 16) or ((h[o + 2].toInt() and 0xff) shl 8) or (h[o + 3].toInt() and 0xff)
        var mod = 1; repeat(digits) { mod *= 10 }
        return (bin % mod).toString().padStart(digits, '0')
    }

    override fun equals(other: Any?) = other is Totp && secret.contentEquals(other.secret) && digits == other.digits && period == other.period && algorithm == other.algorithm
    override fun hashCode() = secret.contentHashCode()
    override fun toString() = "Totp(redacted)"

    companion object {
        /** Accepts a bare base32 secret (spaces allowed) or an `otpauth://totp/...` URI. Returns null if neither. */
        fun parse(text: String): Totp? {
            val t = text.trim()
            if (t.isEmpty()) return null
            return try {
                if (t.startsWith("otpauth://", ignoreCase = true)) parseUri(t) else Totp(Base32.decode(t))
            } catch (_: IllegalArgumentException) { null }
        }

        private fun parseUri(uri: String): Totp? {
            val rest = uri.substring("otpauth://".length)
            if (!rest.startsWith("totp/", ignoreCase = true)) return null
            val label = URLDecoder.decode(rest.substring(5).substringBefore('?'), "UTF-8")
            val params = rest.substringAfter('?', "").split('&').filter { '=' in it }
                .associate { it.substringBefore('=').lowercase() to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val secret = params["secret"] ?: return null
            return Totp(
                secret = Base32.decode(secret),
                digits = params["digits"]?.toIntOrNull() ?: 6,
                period = params["period"]?.toIntOrNull() ?: 30,
                algorithm = (params["algorithm"] ?: "SHA1").uppercase(),
                issuer = params["issuer"] ?: label.substringBefore(':', ""),
                account = label.substringAfter(':'),
            )
        }
    }
}

object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun decode(s: String): ByteArray {
        val clean = s.uppercase().filter { it != ' ' && it != '-' && it != '=' }
        require(clean.isNotEmpty() && clean.all { it in ALPHABET }) { "not base32" }
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0; var bits = 0
        for (c in clean) {
            buffer = (buffer shl 5) or ALPHABET.indexOf(c)
            bits += 5
            if (bits >= 8) { bits -= 8; out.write((buffer shr bits) and 0xff) }
        }
        return out.toByteArray()
    }

    fun encode(b: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0; var bits = 0
        for (x in b) {
            buffer = (buffer shl 8) or (x.toInt() and 0xff); bits += 8
            while (bits >= 5) { bits -= 5; sb.append(ALPHABET[(buffer shr bits) and 31]) }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }
}
