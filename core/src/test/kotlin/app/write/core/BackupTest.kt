package app.write.core

import app.write.core.model.Block
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupTest {
    @TempDir lateinit var dir: Path
    private val pass = pw("amber quill folio")

    private fun backupOf(lib: Library): ByteArray = ByteArrayOutputStream().also { o -> lib.unlock(pass).use { it.exportBackup(o) } }.toByteArray()

    @Test fun `backup restores every note and attachment on another device`() {
        val a = Library(dir.resolve("a"))
        a.create(pass, FAST).use { s ->
            val blob = s.notes.putBlob(ByteArray(5000) { 3 })
            val book = s.notes.createNotebook("Work")
            s.notes.create("Site visit", listOf(Block.Paragraph("p", "Bring the laser measure."), Block.Image("i", blob, 10, 10)), book.id)
        }
        val zip = backupOf(a)
        assertFalse(String(zip, Charsets.ISO_8859_1).contains("laser measure"))   // nothing readable in the file
        val b = Library(dir.resolve("b"))
        b.restoreBackup(ByteArrayInputStream(zip))
        b.unlock(pass).use { s ->
            val n = s.notes.active().single()
            assertEquals("Site visit", n.title)
            assertEquals("Work", s.notes.notebooks.value[n.notebookId]!!.name)
            assertEquals(5000, s.notes.getBlob((n.blocks[1] as Block.Image).blob)!!.size)
            assertTrue(s.newWarnings.isEmpty())
        }
    }

    @Test fun `won't overwrite an existing library`() {
        val a = Library(dir.resolve("a")); a.create(pass, FAST).close()
        val zip = backupOf(a)
        assertThrows<IllegalStateException> { a.restoreBackup(ByteArrayInputStream(zip)) }
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    @Test fun `hostile or broken files are refused and leave nothing behind`() {
        val info = """{"format":1,"app":"Write","createdAt":1}""".toByteArray()
        val bad = listOf(
            zipOf("write-backup.json" to info, "../../evil.txt" to "x".toByteArray()),
            zipOf("write-backup.json" to info, "rec/notes/../../x.wr" to "x".toByteArray()),
            zipOf("write-backup.json" to info, "/etc/passwd" to "x".toByteArray()),
            zipOf("write-backup.json" to info),                                       // no keyring
            zipOf("keyring.json" to "{}".toByteArray()),                               // no info
            zipOf("write-backup.json" to info, "keyring.json" to "{not json".toByteArray()),
            zipOf("write-backup.json" to """{"format":9,"app":"Write","createdAt":1}""".toByteArray(), "keyring.json" to "{}".toByteArray()),
            "definitely not a zip".toByteArray(),
            ByteArray(0),
        )
        for ((i, z) in bad.withIndex()) {
            val target = dir.resolve("t$i")
            assertThrows<BackupException>("case $i") { Library(target).restoreBackup(ByteArrayInputStream(z)) }
            assertFalse(Files.exists(target.resolve("keyring.json")), "case $i left a library")
        }
        Files.list(dir).use { s -> assertTrue(s.noneMatch { it.fileName.toString().startsWith(".restore-") }) }
        assertFalse(Files.exists(dir.resolve("../evil.txt").normalize()))
    }

    @Test fun `a zip bomb is stopped`() {
        val info = """{"format":1,"app":"Write","createdAt":1}""".toByteArray()
        val big = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z ->
                z.putNextEntry(ZipEntry("write-backup.json")); z.write(info); z.closeEntry()
                z.putNextEntry(ZipEntry("rec/notes/aa.wr"))
                val chunk = ByteArray(1 shl 20)
                repeat(600) { z.write(chunk) }   // 600 MB of zeros, compresses to under 1 MB
                z.closeEntry()
            }
        }.toByteArray()
        assertTrue(big.size < 2_000_000)
        assertThrows<BackupException> { Library(dir.resolve("bomb")).restoreBackup(ByteArrayInputStream(big)) }
    }
}
