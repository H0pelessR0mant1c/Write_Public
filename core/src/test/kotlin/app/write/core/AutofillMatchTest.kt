package app.write.core

import app.write.core.vault.AutofillMatch
import app.write.core.vault.VaultItem
import app.write.core.vault.VaultKind
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class AutofillMatchTest {
    private fun login(title: String, vararg urls: String) =
        VaultItem(id = title, kind = VaultKind.LOGIN, title = title, username = "me", password = "pw", urls = urls.toList(), createdAt = 0, updatedAt = 0)

    private val bank = login("Bank", "https://www.bank.com/login")
    private val mail = login("Mail", "mail.example.org")
    private val app = login("App", "androidapp://com.bank.mobile")
    private val all = listOf(bank, mail, app)

    @Test fun `exact site and its subdomains match`() {
        assertEquals(listOf(bank), AutofillMatch.forDomain(all, "bank.com"))
        assertEquals(listOf(bank), AutofillMatch.forDomain(all, "www.bank.com"))
        assertEquals(listOf(bank), AutofillMatch.forDomain(all, "secure.login.bank.com"))
        assertEquals(listOf(mail), AutofillMatch.forDomain(all, "mail.example.org"))
    }

    @Test fun `look-alike sites never match`() {
        for (d in listOf("bank.com.evil.io", "notbank.com", "bank.co", "example.org", "evil-bank.com", "bank.com@evil.io", "")) {
            assertEquals(emptyList(), AutofillMatch.forDomain(all, d), d)
        }
    }

    @Test fun `apps match only logins linked to that exact package`() {
        assertEquals(listOf(app), AutofillMatch.forApp(all, "com.bank.mobile"))
        assertEquals(emptyList(), AutofillMatch.forApp(all, "com.bank.mobile.fake"))
        assertEquals(emptyList(), AutofillMatch.forApp(all, "com.bank"))
        val linked = AutofillMatch.linkApp(bank, "com.bank.mobile")
        assertEquals(listOf(linked), AutofillMatch.forApp(listOf(linked), "com.bank.mobile"))
        assertEquals(linked, AutofillMatch.linkApp(linked, "com.bank.mobile"))
    }

    @Test fun `trashed and non-login items are never offered`() {
        val gone = bank.copy(id = "x", trashedAt = 1)
        val wifi = VaultItem(id = "w", kind = VaultKind.WIFI, title = "bank.com", password = "pw", urls = listOf("bank.com"), createdAt = 0, updatedAt = 0)
        assertEquals(emptyList(), AutofillMatch.forDomain(listOf(gone, wifi), "bank.com"))
    }
}
