package app.write.core.vault

import java.security.SecureRandom
import kotlin.math.ln

/** Password and PIN generator using the platform CSPRNG, with no modulo bias. */
object PasswordGenerator {
    private val rng = SecureRandom()
    const val LOWER = "abcdefghijkmnopqrstuvwxyz"   // no l
    const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"    // no I, O
    const val DIGITS = "23456789"                   // no 0, 1
    const val SYMBOLS = "!@#$%^&*-_=+?"

    data class Options(val length: Int = 20, val upper: Boolean = true, val digits: Boolean = true, val symbols: Boolean = true)

    fun generate(o: Options = Options()): String {
        require(o.length in 8..128) { "length must be 8–128" }
        val sets = buildList { add(LOWER); if (o.upper) add(UPPER); if (o.digits) add(DIGITS); if (o.symbols) add(SYMBOLS) }
        val all = sets.joinToString("")
        while (true) {
            val pw = CharArray(o.length) { all[rng.nextInt(all.length)] }
            // Every chosen character class appears at least once (sites often require it).
            if (sets.all { s -> pw.any { it in s } }) return String(pw)
        }
    }

    fun pin(length: Int = 6): String {
        require(length in 4..12)
        while (true) {
            val p = String(CharArray(length) { '0' + rng.nextInt(10) })
            if (p.toSet().size > 1 && !isSequence(p)) return p
        }
    }

    private fun isSequence(p: String) = p.zipWithNext().all { (a, b) -> b - a == 1 } || p.zipWithNext().all { (a, b) -> a - b == 1 }
}

data class StrengthResult(val score: Int, val bits: Double, val label: String)

/**
 * Rough, offline strength estimate (0–4). Penalises blocklisted passwords, repeats, sequences and keyboard runs.
 * It is a guide for the user, not a guarantee.
 */
object Strength {
    private val keyboardRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm", "1234567890")

    fun estimate(pw: String, blocklist: Set<String> = emptySet()): StrengthResult {
        if (pw.isEmpty()) return StrengthResult(0, 0.0, "Empty")
        if (pw.lowercase() in blocklist) return StrengthResult(0, 0.0, "Common: easy to guess")
        var pool = 0
        if (pw.any { it.isLowerCase() }) pool += 26
        if (pw.any { it.isUpperCase() }) pool += 26
        if (pw.any { it.isDigit() }) pool += 10
        if (pw.any { !it.isLetterOrDigit() }) pool += 33
        if (pool == 0) pool = 26
        // Count only "surprising" characters: runs, repeats and sequences add little.
        var effective = 0.0
        val lower = pw.lowercase()
        for (i in pw.indices) {
            val c = lower[i]
            val prev = if (i > 0) lower[i - 1] else null
            effective += when {
                prev == null -> 1.0
                c == prev -> 0.2
                c - prev == 1 || prev - c == 1 -> 0.4
                keyboardRows.any { r -> r.indexOf(prev) >= 0 && r.indexOf(c) == r.indexOf(prev) + 1 } -> 0.4
                else -> 1.0
            }
        }
        val bits = effective * (ln(pool.toDouble()) / ln(2.0))
        val score = when { bits < 28 -> 0; bits < 40 -> 1; bits < 60 -> 2; bits < 80 -> 3; else -> 4 }
        val label = listOf("Very weak", "Weak", "Fair", "Strong", "Very strong")[score]
        return StrengthResult(score, bits, label)
    }
}

object Luhn {
    fun valid(number: String): Boolean {
        val d = number.filter { it.isDigit() }
        if (d.length !in 12..19 || d.length != number.count { !it.isWhitespace() && it != '-' }) return false
        var sum = 0
        for ((i, ch) in d.reversed().withIndex()) {
            var v = ch - '0'
            if (i % 2 == 1) { v *= 2; if (v > 9) v -= 9 }
            sum += v
        }
        return sum % 10 == 0
    }
}
