package app.write.core.vault

/**
 * Which saved logins may be offered for a website or an app. Matching is strict so a look-alike site or app
 * never gets a password offered automatically:
 * - Websites: the page's host must be the saved host or one of its subdomains (`login.bank.com` matches a login
 *   saved for `bank.com`; `bank.com.evil.io` and `notbank.com` don't).
 * - Apps: only logins the user linked to that exact app (stored as `androidapp://package.name`).
 */
object AutofillMatch {
    const val APP_SCHEME = "androidapp://"

    fun forDomain(items: Collection<VaultItem>, domain: String): List<VaultItem> {
        val d = normalise(domain) ?: return emptyList()
        return logins(items).filter { i -> i.urls.any { u -> !u.startsWith(APP_SCHEME) && VaultItem.hostOf(u)?.let { h -> d == h || d.endsWith(".$h") } == true } }
    }

    fun forApp(items: Collection<VaultItem>, pkg: String): List<VaultItem> =
        logins(items).filter { i -> i.urls.any { it.equals(APP_SCHEME + pkg, ignoreCase = false) } }

    /** Adds the app link so next time the login is offered straight away. */
    fun linkApp(item: VaultItem, pkg: String): VaultItem =
        if (item.urls.contains(APP_SCHEME + pkg)) item else item.copy(urls = item.urls + (APP_SCHEME + pkg))

    fun logins(items: Collection<VaultItem>) = items.filter { !it.isTrashed && it.kind == VaultKind.LOGIN && (it.password.isNotEmpty() || it.username.isNotEmpty()) }

    private fun normalise(domain: String): String? =
        domain.trim().lowercase().removePrefix("www.").trimEnd('.').takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '-' } }
}
