package app.write.core

import app.write.core.crypto.CryptoException
import app.write.core.keys.Keyring
import app.write.core.keys.UnlockedKeys
import app.write.core.store.EncryptedStore
import app.write.core.store.IntegrityWarning
import app.write.core.store.StoreLockedException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoreTest {
    @TempDir lateinit var dir: Path
    private lateinit var file: app.write.core.keys.KeyringFile
    private val pass = pw("copper folio ledger")

    @BeforeEach fun setUp() { file = Keyring.create(pass, FAST).also { it.second.close() }.first }

    private fun keys(): UnlockedKeys = Keyring.unlock(file, pass)
    private fun open(): EncryptedStore = EncryptedStore.open(dir, keys())
    private fun rec(c: String, id: String) = dir.resolve("rec/$c/$id.wr")

    @Test fun `records survive reopening and nothing readable is on disk`() {
        open().use { it.put("notes", "a1", "{\"title\":\"Site visit, Kensal Rd\"}") }
        open().use { assertEquals("{\"title\":\"Site visit, Kensal Rd\"}", it.all("notes")["a1"]); assertTrue(it.warnings.isEmpty()) }
        Files.walk(dir).use { s -> s.filter(Files::isRegularFile).forEach { f ->
            assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).contains("Kensal"), "plaintext in $f")
        } }
    }

    @Test fun `record files can't be swapped between notes`() {
        open().use { it.put("notes", "aa", "first"); it.put("notes", "bb", "second") }
        val a = rec("notes", "aa").readBytes()
        rec("notes", "aa").writeBytes(rec("notes", "bb").readBytes()); rec("notes", "bb").writeBytes(a)
        open().use { s ->
            assertTrue(s.all("notes").isEmpty())
            assertEquals(setOf("aa", "bb"), s.warnings.filterIsInstance<IntegrityWarning.Unreadable>().map { it.id }.toSet())
        }
    }

    @Test fun `putting back an older copy of a note is detected`() {
        open().use { it.put("notes", "aa", "v1") }
        val old = rec("notes", "aa").readBytes()
        open().use { it.put("notes", "aa", "v2") }
        rec("notes", "aa").writeBytes(old)
        open().use { s -> assertEquals(listOf<IntegrityWarning>(IntegrityWarning.RolledBack("notes", "aa")), s.warnings) }
    }

    @Test fun `a deleted file is detected`() {
        open().use { it.put("notes", "aa", "v1"); it.put("notes", "bb", "v1") }
        Files.delete(rec("notes", "aa"))
        open().use { s -> assertEquals(listOf<IntegrityWarning>(IntegrityWarning.Missing("notes", "aa")), s.warnings); assertEquals(setOf("bb"), s.all("notes").keys) }
    }

    @Test fun `restoring a permanently deleted note is refused`() {
        open().use { it.put("notes", "aa", "secret") }
        val copy = rec("notes", "aa").readBytes()
        open().use { it.delete("notes", "aa") }
        assertFalse(Files.exists(rec("notes", "aa")))
        rec("notes", "aa").writeBytes(copy)
        open().use { s -> assertNull(s.all("notes")["aa"]); assertEquals(listOf<IntegrityWarning>(IntegrityWarning.Resurrected("notes", "aa")), s.warnings) }
        // Writing it again afterwards (a genuinely new save) is fine and not flagged.
        open().use { it.put("notes", "aa", "new") }
        open().use { s -> assertEquals("new", s.all("notes")["aa"]); assertTrue(s.warnings.none { it.id == "aa" && it !is IntegrityWarning.Resurrected } ) }
    }

    @Test fun `a crash between writing a note and the manifest loses nothing and raises no alarm`() {
        open().use { it.put("notes", "aa", "v1") }
        val manifest = dir.resolve("manifest.wr").readBytes()
        open().use { it.put("notes", "aa", "v2"); it.put("notes", "bb", "new") }
        dir.resolve("manifest.wr").writeBytes(manifest)   // as if the last manifest writes never happened
        open().use { s -> assertEquals(mapOf("aa" to "v2", "bb" to "new"), s.all("notes")); assertTrue(s.warnings.isEmpty()) }
    }

    @Test fun `another library's files are refused`() {
        open().use { it.put("notes", "aa", "mine") }
        val (otherFile, otherKeys) = Keyring.create(pass, FAST)
        val other = dir.resolveSibling(dir.fileName.toString() + "-other")
        EncryptedStore.open(other, otherKeys).use { it.put("notes", "zz", "theirs") }
        Files.copy(other.resolve("rec/notes/zz.wr"), rec("notes", "zz"))
        open().use { s -> assertEquals(listOf<IntegrityWarning>(IntegrityWarning.Unreadable("notes", "zz")), s.warnings) }
        assertThrows<CryptoException> { EncryptedStore.open(other, Keyring.unlock(file, pass)) }
        Keyring.unlock(otherFile, pass).close()
    }

    @Test fun `only one window can open the library at a time`() {
        open().use {
            assertThrows<StoreLockedException> { open() }
        }
        open().close()
    }

    @Test fun `names that could escape the folder are rejected`() {
        open().use { s ->
            for (bad in listOf("../x", "a/b", "..", ".hidden", "A", "x".repeat(65), "", "a b", "a\u0000")) {
                assertThrows<IllegalArgumentException>(bad) { s.put("notes", bad, "x") }
                assertThrows<IllegalArgumentException>(bad) { s.put(bad, "ok", "x") }
            }
        }
    }

    @Test fun `attachments are stored once and verified on read`() {
        open().use { s ->
            val photo = ByteArray(50_000) { (it % 251).toByte() }
            val id = s.putBlob(photo)
            assertEquals(id, s.putBlob(photo.copyOf()))
            assertEquals(1, s.blobIds().size)
            assertContentEquals(photo, s.getBlob(id))
            val f = dir.resolve("blob/${id.take(2)}/$id.wb")
            f.writeBytes(f.readBytes().also { it[100] = (it[100] + 1).toByte() })
            assertThrows<CryptoException> { s.getBlob(id) }
            s.deleteBlob(id); assertNull(s.getBlob(id))
        }
    }

    @Test fun `a locked store can't be used`() {
        val k = keys()
        val s = EncryptedStore.open(dir, k)
        k.close()
        assertThrows<IllegalStateException> { s.put("notes", "aa", "x") }
        s.close()
        assertThrows<IllegalStateException> { s.all("notes") }
    }

    @Test fun `leftover temp files from a crash are cleaned up`() {
        open().use { it.put("notes", "aa", "v1") }
        val tmp = dir.resolve("rec/notes/.aa.wr.123.tmp"); tmp.writeBytes(ByteArray(10))
        open().use { assertTrue(it.warnings.isEmpty()) }
        assertFalse(Files.exists(tmp))
    }
}
