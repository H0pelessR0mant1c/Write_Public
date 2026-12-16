package app.write.ui

/**
 * A small offline blocklist of very common passwords that pass the 12-character minimum.
 * NIST SP 800-63B asks for a check against known-breached values; a fuller bundled list is tracked in docs/security.
 */
object CommonPasswords {
    val set: Set<String> = """
        123456789012 1234567890123 12345678901234 123456789123 1234567891011 111111111111 000000000000
        qwertyuiopas qwertyuiop12 qwertyuiop123 qwerty123456 qwertyqwerty 1qaz2wsx3edc 1q2w3e4r5t6y 1q2w3e4r5t6y7u
        passwordpassword password1234 password12345 password123456 passw0rd1234 p@ssw0rd1234 password!234
        iloveyou1234 iloveyouiloveyou letmein12345 welcome12345 welcome123456 administrator admin1234567
        abcdefghijkl abc123456789 abcd12345678 asdfghjklasd zxcvbnmasdfg princess1234 sunshine1234
        football1234 baseball1234 monkey123456 dragon123456 superman1234 trustno11234 changeme1234
        correcthorsebatterystaple correct horse battery staple
    """.trimIndent().split(Regex("\\s+")).filter { it.isNotBlank() }.map { it.lowercase() }.toSet() + "correct horse battery staple"
}
