package app.write.desktop

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DataDirsTest {
    @TempDir lateinit var local: Path

    private fun library(dir: Path, marker: String) {
        Files.createDirectories(dir.resolve("library/rec/notes"))
        Files.writeString(dir.resolve("library/keyring.json"), marker)
        Files.writeString(dir.resolve("library/rec/notes/a.wr"), "note")
        Files.writeString(dir.resolve("ui.json"), "{}")
    }

    @Test fun `a new install uses its own library folder`() {
        assertEquals(local.resolve("Write Library"), DataDirs.windows(local))
    }

    @Test fun `an old library next to the program is moved once, and the program's files stay`() {
        val old = local.resolve("Write")
        library(old, "old")
        Files.createDirectories(old.resolve("app")); Files.writeString(old.resolve("Write.exe"), "exe")
        val dir = DataDirs.windows(local)
        assertEquals(local.resolve("Write Library"), dir)
        assertEquals("old", Files.readString(dir.resolve("library/keyring.json")))
        assertEquals("note", Files.readString(dir.resolve("library/rec/notes/a.wr")))
        assertTrue(Files.exists(dir.resolve("ui.json")))
        assertFalse(Files.exists(old.resolve("library")))
        assertTrue(Files.exists(old.resolve("Write.exe")) && Files.isDirectory(old.resolve("app")))
        // Next start: nothing more to do.
        assertEquals(dir, DataDirs.windows(local))
    }

    @Test fun `a library already in the new place wins and the old one is left alone`() {
        library(local.resolve("Write Library"), "new")
        library(local.resolve("Write"), "old")
        assertEquals(local.resolve("Write Library"), DataDirs.windows(local))
        assertEquals("old", Files.readString(local.resolve("Write/library/keyring.json")))
    }
}
