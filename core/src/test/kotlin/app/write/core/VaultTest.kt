package app.write.core

import app.write.core.model.Block
import app.write.core.vault.Base32
import app.write.core.vault.Csv
import app.write.core.vault.ImportException
import app.write.core.vault.Luhn
import app.write.core.vault.PasswordGenerator
import app.write.core.vault.SecretScanner
import app.write.core.vault.Strength
import app.write.core.vault.Totp
import app.write.core.vault.VaultImport
import app.write.core.vault.VaultItem
import app.write.core.vault.VaultKind
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VaultTest {
    @TempDir lateinit var dir: Path
    private val pass = pw("iron ledger satchel")
    private val clock = FakeClock()

    private fun login(title: String, user: String, pw: String) = VaultItem(id = "", kind = VaultKind.LOGIN, title = title, username = user, password = pw, createdAt = 0, updatedAt = 0)

    @Test fun `vault items survive lock and are not readable as plain text on disk`() {
        val lib = Library(dir, clock)
        lib.create(pass, FAST).use { s ->
            s.vault.create(login("Bank", "me@example.com", "Very-Secret-Pa55word"))
        }
        lib.unlock(pass).use { s ->
            val i = s.vault.active().single()
            assertEquals("Very-Secret-Pa55word", i.password)
        }
        Files.walk(dir).use { files ->
            files.filter { Files.isRegularFile(it) }.forEach { f ->
                val text = Files.readAllBytes(f).toString(Charsets.ISO_8859_1)
                assertFalse("Very-Secret" in text || "me@example" in text || "Bank" in text, "plaintext found in $f")
            }
        }
    }

    @Test fun `password change keeps history, trash and purge leave a tombstone`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val i = s.vault.create(login("Mail", "a", "first-password-1"))
            clock.advance(1000)
            val u = s.vault.update(i.copy(password = "second-password-2"))
            assertEquals(listOf("first-password-1"), u.history.map { it.value })
            s.vault.moveToTrash(i.id)
            assertTrue(s.vault.active().isEmpty())
            s.vault.purge(i.id)
            assertNull(s.vault.get(i.id))
            assertTrue(i.id in s.vault.tombstones.all())
        }
    }

    @Test fun `passphrase re-check for revealing secrets`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            assertTrue(s.verifyPassphrase(pw("iron ledger satchel")))
            assertFalse(s.verifyPassphrase(pw("iron ledger satchet")))
        }
    }

    @Test fun `health finds reused, weak and common passwords`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val a = s.vault.create(login("A", "u", "Xk9#mPq2vL7!tR4w"))
            val b = s.vault.create(login("B", "u", "Xk9#mPq2vL7!tR4w"))
            val c = s.vault.create(login("C", "u", "aaaaaa"))
            val d = s.vault.create(login("D", "u", "password1234"))
            val h = s.vault.health(setOf("password1234"))
            assertEquals(setOf(a.id, b.id), h.reused)
            assertTrue(c.id in h.weak && d.id in h.weak)
            assertEquals(setOf(d.id), h.common)
        }
    }

    // RFC 6238 Appendix B test vectors.
    @Test fun `TOTP matches RFC 6238`() {
        val sha1 = Totp("12345678901234567890".toByteArray(), digits = 8, algorithm = "SHA1")
        val sha256 = Totp("12345678901234567890123456789012".toByteArray(), digits = 8, algorithm = "SHA256")
        val sha512 = Totp("1234567890123456789012345678901234567890123456789012345678901234".toByteArray(), digits = 8, algorithm = "SHA512")
        val cases = listOf(59L to Triple("94287082", "46119246", "90693936"), 1111111109L to Triple("07081804", "68084774", "25091201"),
            1234567890L to Triple("89005924", "91819424", "93441116"), 2000000000L to Triple("69279037", "90698825", "38618901"),
            20000000000L to Triple("65353130", "77737706", "47863826"))
        for ((t, e) in cases) {
            assertEquals(e.first, sha1.code(t * 1000)); assertEquals(e.second, sha256.code(t * 1000)); assertEquals(e.third, sha512.code(t * 1000))
        }
    }

    @Test fun `TOTP parses otpauth URIs and base32`() {
        val t = assertNotNull(Totp.parse("otpauth://totp/Example:alice@example.com?secret=JBSWY3DPEHPK3PXP&issuer=Example&digits=6&period=30"))
        assertEquals("Example", t.issuer); assertEquals("alice@example.com", t.account)
        assertEquals("Hello!Þ­¾ï", String(Base32.decode("JBSWY3DPEHPK3PXP"), Charsets.ISO_8859_1))
        assertNotNull(Totp.parse("jbsw y3dp ehpk 3pxp"))
        assertNull(Totp.parse("not a secret!"))
        assertNull(Totp.parse("otpauth://hotp/x?secret=JBSWY3DPEHPK3PXP"))
        assertEquals("JBSWY3DPEHPK3PXP", Base32.encode(Base32.decode("JBSWY3DPEHPK3PXP")))
    }

    @Test fun `generator honours options and strength scores sensibly`() {
        repeat(50) {
            val p = PasswordGenerator.generate(PasswordGenerator.Options(length = 16))
            assertEquals(16, p.length)
            assertTrue(p.any(Char::isUpperCase) && p.any(Char::isDigit) && p.any { it in PasswordGenerator.SYMBOLS })
        }
        assertTrue(PasswordGenerator.generate(PasswordGenerator.Options(length = 12, upper = false, digits = false, symbols = false)).all { it in PasswordGenerator.LOWER })
        assertEquals(6, PasswordGenerator.pin().length)
        assertTrue(Strength.estimate("aaaaaaaaaaaa").score <= 1)
        assertTrue(Strength.estimate("qwertyuiop").score <= 1)
        assertTrue(Strength.estimate(PasswordGenerator.generate()).score >= 3)
        assertEquals(0, Strength.estimate("correcthorse", setOf("correcthorse")).score)
    }

    @Test fun `Luhn check for card numbers`() {
        assertTrue(Luhn.valid("4111 1111 1111 1111"))
        assertTrue(Luhn.valid("5555-5555-5555-4444"))
        assertFalse(Luhn.valid("4111 1111 1111 1112"))
        assertFalse(Luhn.valid("4111a1111 1111 1111"))
    }

    @Test fun `CSV parser handles quotes, commas and newlines`() {
        val rows = Csv.parse("a,b,c\r\n\"x, y\",\"he said \"\"hi\"\"\",\"line1\nline2\"\n")
        assertEquals(listOf(listOf("a", "b", "c"), listOf("x, y", "he said \"hi\"", "line1\nline2")), rows)
    }

    @Test fun `imports Chrome, Firefox and Bitwarden exports`() {
        val chrome = VaultImport.read("name,url,username,password,note\nexample.com,https://example.com/login,me,pw123456,hello\n".toByteArray())
        assertEquals("Chrome / Edge", chrome.source)
        assertEquals("me", chrome.items.single().username); assertEquals("pw123456", chrome.items.single().password)
        val firefox = VaultImport.read("\"url\",\"username\",\"password\",\"httpRealm\",\"formActionOrigin\",\"guid\",\"timeCreated\",\"timeLastUsed\",\"timePasswordChanged\"\n\"https://www.site.org\",\"bob\",\"s3cret-pw\",,\"https://www.site.org\",\"{x}\",\"1\",\"1\",\"1\"\n".toByteArray())
        assertEquals("Firefox", firefox.source); assertEquals("site.org", firefox.items.single().title)
        val bw = VaultImport.read("""{"encrypted":false,"items":[
            {"type":1,"name":"Git","login":{"username":"dev","password":"pw-1","totp":"JBSWY3DPEHPK3PXP","uris":[{"uri":"https://git.example"}]}},
            {"type":3,"name":"Visa","card":{"cardholderName":"A B","number":"4111111111111111","expMonth":"7","expYear":"2029","code":"123"}},
            {"type":2,"name":"Note","notes":"secret note"},
            {"type":99,"name":"?"}]}""".toByteArray(), "export.json")
        assertEquals(3, bw.items.size); assertEquals(1, bw.skipped)
        assertEquals("07/29", bw.items[1].expiry)
        assertThrows<ImportException> { VaultImport.read("""{"encrypted":true,"data":"x"}""".toByteArray()) }
        assertThrows<ImportException> { VaultImport.read("hello,world\n1,2\n".toByteArray()) }
    }

    @Test fun `import skips duplicates`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val items = listOf(login("A", "u", "p1-aaaaaa"), login("A", "u", "p1-aaaaaa"), login("B", "u", "p2-bbbbbb"))
            assertEquals(2, s.vault.importAll(items))
            assertEquals(0, s.vault.importAll(items))
        }
    }

    @Test fun `finds passwords in notes and removes only the moved lines`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val n = s.notes.create("Home stuff", listOf(
                Block.Paragraph("b1", "Shopping list\nWiFi: HomeNet\nKey: correct-horse-battery\nmilk"),
                Block.Paragraph("b2", "Netflix\nemail: me@example.com\npassword: hunter2hunter2"),
                Block.Paragraph("b3", "door pin: 4821"),
                Block.Paragraph("b4", "Nothing to see here: just a passing thought"),
            ))
            val found = SecretScanner.scan(n)
            assertEquals(listOf(VaultKind.WIFI, VaultKind.LOGIN, VaultKind.PIN), found.map { it.kind })
            assertEquals("HomeNet", found[0].ssid); assertEquals("correct-horse-battery", found[0].secret)
            assertEquals("me@example.com", found[1].username); assertEquals("hunter2hunter2", found[1].secret)
            assertEquals("4821", found[2].secret)
            val cleaned = SecretScanner.removeFrom(n, found[0])
            assertEquals("Shopping list\nmilk", (cleaned.blocks[0] as Block.Paragraph).text)
        }
    }
}
