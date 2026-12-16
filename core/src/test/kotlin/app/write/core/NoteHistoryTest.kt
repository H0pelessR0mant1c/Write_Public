package app.write.core

import app.write.core.model.Block
import app.write.core.notes.HistoryPolicy
import app.write.core.notes.NoteHistory
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Rolling a note back: nothing typed is lost to an accident, a sync or a restore. */
class NoteHistoryTest {
    @TempDir lateinit var dir: Path
    private val pass = pw("midnight nib inkwell")
    private val clock = FakeClock()
    private val minute = 60_000L
    private val day = 24 * 60 * minute

    private val long = "Walked the ridge at dawn; the fog lifted over the valley by nine and the river shone."

    @Test fun `wiping a note by accident keeps what it held, and restoring brings it back (and can be undone)`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val n = s.notes.create("Field notes", listOf(Block.Paragraph("a", long)))
            clock.advance(10_000)
            // Everything deleted at once, seconds after: kept anyway, it's a big loss.
            val wiped = s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", ""))))
            val versions = s.notes.history.versions(n.id)
            assertEquals(1, versions.size)
            assertEquals(long, versions[0].note.plainText())
            assertEquals("Before most of it was removed", versions[0].why)
            clock.advance(10_000)
            val back = assertNotNull(s.notes.restoreVersion(n.id, versions[0].at))
            assertEquals(long, back.plainText())
            // The wiped state became a version too, so the restore itself can be undone.
            assertTrue(s.notes.history.versions(n.id).any { it.note.blocks == wiped.blocks })
        }
        // Versions are kept in the library (encrypted like notes) across lock and unlock.
        Library(dir, clock).unlock(pass).use { s -> assertTrue(s.notes.history.versions(s.notes.active().single().id).isNotEmpty()) }
    }

    @Test fun `small edits make a version at most every five minutes`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val n = s.notes.create("List", listOf(Block.Paragraph("a", long)))
            for (i in 1..10) { clock.advance(20_000); s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", "$long $i")))) }
            assertEquals(1, s.notes.history.versions(n.id).size)       // the first edit's "before"; then too soon
            clock.advance(6 * minute)
            s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", "$long again"))))
            assertEquals(2, s.notes.history.versions(n.id).size)
        }
    }

    @Test fun `the window is counted back from the note's last change, not from today`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            s.notes.history.policy = HistoryPolicy(days = 7)
            val n = s.notes.create("Diary", listOf(Block.Paragraph("a", long)))
            clock.advance(minute)
            s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", ""))))   // wiped
            // A month later, untouched: what it held is still there.
            clock.advance(30 * day)
            s.notes.history.applyPolicy { id -> s.notes.get(id)?.updatedAt }
            assertEquals(long, s.notes.history.versions(n.id).single().note.plainText())
            // Versions older than 7 days before the last change go once the note changes again.
            clock.advance(minute)
            s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", "New start, written a month later and long enough to count."))))
            assertTrue(s.notes.history.versions(n.id).none { it.note.plainText() == long })
        }
    }

    @Test fun `keep everything never drops a version, and clearing empties history`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            s.notes.history.policy = HistoryPolicy(keepAll = true)
            val n = s.notes.create("Diary", listOf(Block.Paragraph("a", long)))
            repeat(5) { i -> clock.advance(40 * day); s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", "$long, entry $i")))) }
            assertEquals(5, s.notes.history.versions(n.id).size)
            assertTrue(s.notes.history.size() > 0)
            s.notes.history.clear()
            assertEquals(0, s.notes.history.versions(n.id).size)
        }
    }

    @Test fun `a picture used only by an earlier version isn't deleted`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            val blob = s.notes.putBlob(ByteArray(2000) { 3 })
            val n = s.notes.create("Photo", listOf(Block.Image("i", blob, 10, 10)))
            clock.advance(minute)
            s.notes.update(s.notes.get(n.id)!!.copy(blocks = emptyList()))     // picture removed: kept as a version
            assertTrue(blob in s.notes.history.blobRefs())
            val other = s.notes.create("Other"); s.notes.moveToTrash(other.id); s.notes.purge(other.id)   // runs the clean-up
            assertNotNull(s.notes.getBlob(blob))
            val back = s.notes.restoreVersion(n.id, s.notes.history.versions(n.id).first().at)!!
            assertEquals(blob, (back.blocks.single() as Block.Image).blob)
        }
    }

    @Test fun `size is trimmed oldest first when a number of days is chosen`() {
        Library(dir, clock).create(pass, FAST).use { s ->
            s.notes.history.policy = HistoryPolicy(days = 365, maxBytes = 6_000)
            val n = s.notes.create("Big", listOf(Block.Paragraph("a", "x".repeat(1500))))
            repeat(8) { i -> clock.advance(10 * minute); s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", "$i".repeat(1500))))) }
            assertTrue(s.notes.history.size() <= 6_000, "size ${s.notes.history.size()}")
            val kept = s.notes.history.versions(n.id)
            assertTrue(kept.isNotEmpty())
            assertTrue(kept.none { it.note.plainText().startsWith("x") }, "the oldest went first")
        }
    }

    @Suppress("unused") private val unused = NoteHistory.INTERVAL
}
