package app.write.core.vault

import kotlinx.serialization.Serializable

@Serializable
enum class VaultKind { LOGIN, WIFI, CARD, PIN, NOTE, IDENTITY }

@Serializable
data class CustomField(val name: String, val value: String, val hidden: Boolean = true)

/** An earlier password, kept so a change can be undone (like Firefox and Bitwarden's password history). */
@Serializable
data class PastSecret(val value: String, val until: Long)

/**
 * One vault entry. Which fields are used depends on [kind]; unused ones stay empty. Everything here is encrypted
 * twice: with the vault key, then again by the store.
 */
@Serializable
data class VaultItem(
    val id: String,
    val kind: VaultKind,
    val title: String = "",
    val username: String = "",
    val password: String = "",
    val urls: List<String> = emptyList(),
    val totp: String = "",
    val notes: String = "",
    // Card
    val cardholder: String = "",
    val cardNumber: String = "",
    val expiry: String = "",
    val cvv: String = "",
    // PIN (bank cards, phones, doors) and Wi-Fi
    val pin: String = "",
    val ssid: String = "",
    val wifiSecurity: String = "",
    // Identity
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val address: String = "",
    val fields: List<CustomField> = emptyList(),
    val history: List<PastSecret> = emptyList(),
    val favorite: Boolean = false,
    /** A logo you chose for this entry: a small PNG (at most 128 px), base64. Empty: the website's logo, or initials. */
    val logo: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val trashedAt: Long? = null,
) {
    val isTrashed get() = trashedAt != null

    /** The value that counts as "the secret" for strength and reuse checks. */
    val secret: String get() = when (kind) {
        VaultKind.LOGIN -> password
        VaultKind.WIFI -> password
        VaultKind.PIN -> pin
        VaultKind.CARD -> ""
        VaultKind.NOTE, VaultKind.IDENTITY -> ""
    }

    /** Shown under the title in lists. Never includes a secret. */
    fun subtitle(): String = when (kind) {
        VaultKind.LOGIN -> username.ifBlank { urls.firstOrNull()?.let(::hostOf) ?: "" }
        VaultKind.WIFI -> ssid
        VaultKind.CARD -> if (cardNumber.length >= 4) "•••• ${cardNumber.filter(Char::isDigit).takeLast(4)}" else cardholder
        VaultKind.PIN -> "PIN"
        VaultKind.NOTE -> ""
        VaultKind.IDENTITY -> fullName.ifBlank { email }
    }

    /** Words for vault search: titles, usernames and sites, never passwords, PINs, card numbers or notes. */
    fun searchText(): String = listOf(title, username, ssid, cardholder, fullName, email, urls.joinToString(" ")).joinToString(" ")

    companion object {
        fun hostOf(url: String): String? {
            val s = url.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringAfter('@').substringBefore(':')
            return s.removePrefix("www.").lowercase().takeIf { it.isNotEmpty() }
        }
    }
}
