package app.write.core

import app.write.core.keys.Keyring
import app.write.core.keys.RecoveryCode
import app.write.core.keys.WrongPassphraseException
import app.write.core.model.Block
import app.write.core.vault.VaultItem
import app.write.core.vault.VaultKind
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecoveryAndBackupTest {
    @TempDir lateinit var dir: Path
    private val pass = pw("amber quill folio")

    @Test fun `recovery code is 32 characters, readable and forgiving to type`() {
        val c = RecoveryCode.generate()
        assertEquals(32, c.size)
        assertTrue(c.all { it in RecoveryCode.ALPHABET })
        val shown = RecoveryCode.format(c)
        assertEquals(39, shown.length)                        // 8 groups of 4, dashes between
        // Lower case, spaces, O for 0 and I/L for 1 all read back the same.
        val typed = String(shown.toCharArray()).lowercase().replace('-', ' ').replace('0', 'o').replace('1', 'l')
        assertContentEquals(c, RecoveryCode.normalise(typed.toCharArray()))
        assertNull(RecoveryCode.normalise("too short".toCharArray()))
        assertNull(RecoveryCode.normalise(CharArray(32) { 'U' }))   // U isn't in the alphabet
    }

    @Test fun `a library with no passphrase opens with its recovery code and nothing else`() {
        val lib = Library(dir.resolve("l"))
        val (s, code) = lib.createWithRecovery(null, FAST)
        s.use { it.notes.create("Private") }
        assertFalse(lib.hasPassphrase); assertTrue(lib.hasRecoveryCode)
        assertThrows<WrongPassphraseException> { lib.unlock(pass) }
        assertThrows<WrongPassphraseException> { lib.unlock(CharArray(0)) }
        lib.unlockWithRecovery(RecoveryCode.format(code).lowercase().toCharArray()).use { assertEquals("Private", it.notes.active().single().title) }
        val wrong = RecoveryCode.generate()
        assertThrows<WrongPassphraseException> { lib.unlockWithRecovery(wrong) }
    }

    @Test fun `passphrase and recovery code open the same library but can't stand in for each other`() {
        val lib = Library(dir.resolve("l"))
        val (s, code) = lib.createWithRecovery(pass, FAST)
        s.close()
        lib.unlock(pass).close()
        lib.unlockWithRecovery(code).close()
        assertThrows<WrongPassphraseException> { lib.unlock(code) }                  // the code isn't a passphrase
        assertThrows<WrongPassphraseException> { lib.unlockWithRecovery(pass) }
        // Swapping the wrapped keys between the two slots fails authentication (AAD binds the slot).
        val f = lib.readKeyring()
        val swapped = f.copy(passphrase = f.recovery, recovery = f.passphrase)
        Files.write(lib.dir.resolve("keyring.json"), Keyring.encode(swapped))
        assertThrows<Exception> { lib.unlockWithRecovery(code) }
    }

    @Test fun `passphrase can be added, changed and removed, but never leaving no way back in`() {
        val lib = Library(dir.resolve("l"))
        val (s, code) = lib.createWithRecovery(null, FAST)
        s.use {
            it.addPassphrase(pass)
            assertTrue(it.hasPassphrase)
            assertThrows<IllegalStateException> { it.addPassphrase(pw("second one here")) }
            // Removing needs phone lock as well as the recovery code, so a forgotten code isn't the only way in.
            assertThrows<IllegalStateException> { it.removePassphrase(pass) }
            it.enableDeviceUnlock(FakeDevice())
            assertThrows<WrongPassphraseException> { it.removePassphrase(pw("not it at all")) }
            it.removePassphrase(pass)
            assertFalse(it.hasPassphrase)
        }
        lib.unlockWithRecovery(code).close()
    }

    @Test fun `a new recovery code replaces the old one`() {
        val lib = Library(dir.resolve("l"))
        val (s, old) = lib.createWithRecovery(pass, FAST)
        val new = s.use { it.newRecoveryCode() }
        assertThrows<WrongPassphraseException> { lib.unlockWithRecovery(old) }
        lib.unlockWithRecovery(new).close()
        lib.unlock(pass).close()
    }

    @Test fun `libraries from before recovery codes still open and can add one`() {
        val lib = Library(dir.resolve("l"))
        lib.create(pass, FAST).close()
        // Rewrite it exactly as 1.3 wrote it: format 1, no recovery slot.
        val v1 = String(Keyring.encode(lib.readKeyring().copy(format = 1)), Charsets.UTF_8).replace(",\"recovery\":null", "")
        assertFalse(v1.contains("recovery"))
        Files.write(lib.dir.resolve("keyring.json"), v1.toByteArray())
        assertEquals(1, lib.readKeyring().format)
        assertFalse(lib.hasRecoveryCode)
        val code = lib.unlock(pass).use { it.newRecoveryCode() }
        lib.unlockWithRecovery(code).close()
        lib.unlock(pass).close()
    }

    private fun backup(s: Library.Session) = ByteArrayOutputStream().also { s.exportBackup(it) }.toByteArray()

    @Test fun `a restored backup forgets the old phone's lock and opens with the recovery code`() {
        val a = Library(dir.resolve("a"))
        val (s, code) = a.createWithRecovery(null, FAST)
        val zip = s.use { it.enableDeviceUnlock(FakeDevice()); it.notes.create("Kept"); backup(it) }
        assertNotNull(a.readKeyring().device)
        val b = Library(dir.resolve("b"))
        b.restoreBackup(ByteArrayInputStream(zip))
        assertFalse(b.hasDeviceUnlock)
        b.unlockWithRecovery(code).use { assertEquals("Kept", it.notes.active().single().title) }
    }

    @Test fun `checking a backup reads all of it and spots damage`() {
        val lib = Library(dir.resolve("l"))
        val (s, _) = lib.createWithRecovery(pass, FAST)
        s.use {
            val blob = it.notes.putBlob(ByteArray(3000) { 7 })
            it.notes.create("One", listOf(Block.Image("i", blob, 4, 4)), it.notes.createNotebook("Work").id)
            it.notes.create("Two")
            it.vault.create(VaultItem(id = "", kind = VaultKind.LOGIN, title = "Bank", username = "me", password = "hunter2hunter2", createdAt = 0, updatedAt = 0))
            val zip = backup(it)
            val r = it.checkBackup(ByteArrayInputStream(zip))
            assertTrue(r.sameLibrary)
            assertEquals(2, r.notes); assertEquals(1, r.notebooks); assertEquals(1, r.vaultItems); assertEquals(1, r.files); assertEquals(0, r.unreadable)
            // Flip a byte inside an encrypted note: the check reports it instead of silently passing.
            val damaged = corrupt(zip, Regex("rec/notes/.*"))
            val d = it.checkBackup(ByteArrayInputStream(damaged))
            assertTrue(d.unreadable > 0)
        }
        // Nothing staged is left behind next to the library.
        Files.list(dir).use { st -> assertTrue(st.noneMatch { it.fileName.toString().startsWith(".restore-") }) }
    }

    @Test fun `merging a backup brings back deleted notes and keeps both versions of edited ones`() {
        val lib = Library(dir.resolve("l"))
        val (s, _) = lib.createWithRecovery(pass, FAST)
        s.use {
            val blob = it.notes.putBlob(ByteArray(2000) { 1 })
            val keep = it.notes.create("Keep", listOf(Block.Paragraph("p", "v1")))
            val gone = it.notes.create("Gone", listOf(Block.Image("i", blob, 2, 2)))
            val zip = backup(it)
            it.notes.moveToTrash(gone.id); it.notes.purge(gone.id)
            it.notes.update(keep.copy(blocks = listOf(Block.Paragraph("p", "v2 local"))))
            val r = it.mergeBackup(ByteArrayInputStream(zip))
            assertEquals(1, r.notesAdded); assertEquals(0, r.notesCopied)     // local edit is newer: nothing to copy
            val back = it.notes.get(gone.id)!!
            assertEquals(2000, it.notes.getBlob((back.blocks[0] as Block.Image).blob)!!.size)
            assertEquals("v2 local", (it.notes.get(keep.id)!!.blocks[0] as Block.Paragraph).text)
            // Merging again changes nothing.
            val again = it.mergeBackup(ByteArrayInputStream(zip))
            assertEquals(0, again.notesAdded + again.notesCopied + again.vaultAdded + again.notebooksAdded)
        }
    }

    @Test fun `a backup of another library needs its secret and its pictures come across`() {
        val other = Library(dir.resolve("other"))
        val (o, otherCode) = other.createWithRecovery(pw("other library pass"), FAST)
        val zip = o.use {
            val blob = it.notes.putBlob(ByteArray(1234) { 9 })
            it.notes.create("From old phone", listOf(Block.Image("i", blob, 2, 2)))
            it.vault.create(VaultItem(id = "", kind = VaultKind.LOGIN, title = "Mail", username = "x", password = "correct horse battery", createdAt = 0, updatedAt = 0))
            backup(it)
        }
        val mine = Library(dir.resolve("mine"))
        val (s, _) = mine.createWithRecovery(pass, FAST)
        s.use {
            assertFalse(assertThrows<BackupSecretNeededException> { it.checkBackup(ByteArrayInputStream(zip)) }.wrong)
            assertTrue(assertThrows<BackupSecretNeededException> { it.checkBackup(ByteArrayInputStream(zip), pass) }.wrong)
            assertFalse(it.checkBackup(ByteArrayInputStream(zip), pw("other library pass")).sameLibrary)
            val r = it.mergeBackup(ByteArrayInputStream(zip), RecoveryCode.format(otherCode).toCharArray())
            assertEquals(1, r.notesAdded); assertEquals(1, r.vaultAdded); assertEquals(1, r.filesAdded)
            val n = it.notes.active().single { n -> n.title == "From old phone" }
            assertEquals(1234, it.notes.getBlob((n.blocks[0] as Block.Image).blob)!!.size)
            assertEquals("Mail", it.vault.active().single().title)
        }
        // The merged library still opens normally afterwards.
        mine.unlock(pass).use { assertTrue(it.newWarnings.isEmpty()) }
    }

    private fun corrupt(zip: ByteArray, which: Regex): ByteArray {
        val out = ByteArrayOutputStream()
        java.util.zip.ZipInputStream(ByteArrayInputStream(zip)).use { zin ->
            java.util.zip.ZipOutputStream(out).use { z ->
                var done = false
                while (true) {
                    val e = zin.nextEntry ?: break
                    val b = zin.readBytes()
                    if (!done && which.matches(e.name) && b.size > 40) { b[b.size - 5] = (b[b.size - 5].toInt() xor 1).toByte(); done = true }
                    z.putNextEntry(java.util.zip.ZipEntry(e.name)); z.write(b); z.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }
}
