package app.write.core

import app.write.core.model.Block
import app.write.core.model.ParaStyle
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NotesTest {
    @TempDir lateinit var dir: Path
    private val pass = pw("midnight nib inkwell")
    private val clock = FakeClock()

    private fun lib() = Library(dir, clock)

    @Test fun `notes, notebooks and attachments persist across lock and unlock`() {
        val img = ByteArray(1234) { 7 }
        lib().create(pass, FAST).use { s ->
            val book = s.notes.createNotebook("Work · 2026")
            val blob = s.notes.putBlob(img)
            s.notes.create("Site visit", listOf(
                Block.Paragraph("p1", "Bring the laser measure.", ParaStyle.BODY),
                Block.Check("c1", "Photograph damp patch", done = true),
                Block.Check("c2", "Measure bay window"),
                Block.Table("t1", listOf(listOf("Room", "Size"), listOf("Lounge", "4.20 × 5.65 m"))),
                Block.Image("i1", blob, 800, 600, "Kitchen wall"),
            ), book.id)
        }
        lib().unlock(pass).use { s ->
            val n = s.notes.active().single()
            assertEquals("Site visit", n.title)
            assertEquals(1 to 2, n.checklistProgress())
            assertEquals("Work · 2026", s.notes.notebooks.value[n.notebookId]?.name)
            val image = n.blocks.filterIsInstance<Block.Image>().single()
            assertTrue(img.contentEquals(s.notes.getBlob(image.blob)))
            assertTrue(n.plainText().contains("Lounge\t4.20 × 5.65 m"))
        }
    }

    @Test fun `editing bumps the time only when something changed`() {
        lib().create(pass, FAST).use { s ->
            val n = s.notes.create("A")
            clock.advance(1000)
            assertSame(n, s.notes.update(n.copy()))
            val e = s.notes.update(n.copy(title = "B"))
            assertEquals(n.createdAt + 1000, e.updatedAt)
            // createdAt can't be rewritten by an edit
            assertEquals(n.createdAt, s.notes.update(e.copy(title = "C", createdAt = 1)).createdAt)
            assertThrows<NoSuchElementException> { s.notes.update(n.copy(id = "nope")) }
        }
    }

    @Test fun `trash, restore and permanent delete`() {
        lib().create(pass, FAST).use { s ->
            val keep = s.notes.create("keep")
            val gone = s.notes.create("gone")
            assertThrows<IllegalArgumentException> { s.notes.purge(gone.id) }  // must be in the trash first
            s.notes.moveToTrash(gone.id)
            assertEquals(listOf(keep.id), s.notes.active().map { it.id })
            s.notes.restore(gone.id)
            assertEquals(2, s.notes.active().size)
            s.notes.moveToTrash(gone.id)
            s.notes.purge(gone.id)
            assertNull(s.notes.get(gone.id))
        }
        lib().unlock(pass).use { s -> assertEquals(listOf("keep"), s.notes.active().map { it.title }); assertTrue(s.newWarnings.isEmpty()) }
    }

    @Test fun `trash empties itself after 30 days`() {
        lib().create(pass, FAST).use { s ->
            val old = s.notes.create("old"); s.notes.moveToTrash(old.id)
            clock.advance(20L * 86_400_000)
            val newer = s.notes.create("newer"); s.notes.moveToTrash(newer.id)
            clock.advance(11L * 86_400_000)
            s.notes.purgeExpired()
            assertEquals(listOf("newer"), s.notes.trash().map { it.title })
        }
    }

    @Test fun `shared attachments are kept until the last note using them is deleted`() {
        lib().create(pass, FAST).use { s ->
            val blob = s.notes.putBlob(ByteArray(10) { 1 })
            val a = s.notes.create("a", listOf(Block.Image("i", blob, 1, 1)))
            val b = s.notes.create("b", listOf(Block.Attachment("f", blob, "x.png", "image/png", 10)))
            s.notes.moveToTrash(a.id); s.notes.purge(a.id)
            assertNotNull(s.notes.getBlob(blob))
            s.notes.moveToTrash(b.id); s.notes.purge(b.id)
            assertNull(s.notes.getBlob(blob))
        }
    }

    @Test fun `deleting a notebook keeps its notes`() {
        lib().create(pass, FAST).use { s ->
            val book = s.notes.createNotebook("Recipes")
            val n = s.notes.create("Paella", notebookId = book.id)
            s.notes.deleteNotebook(book.id)
            assertNull(s.notes.get(n.id)!!.notebookId)
            assertThrows<IllegalArgumentException> { s.notes.create("x", notebookId = book.id) }
            assertThrows<IllegalArgumentException> { s.notes.createNotebook("   ") }
        }
    }

    @Test fun `search ignores case and accents, works without spaces, needs every word`() {
        lib().create(pass, FAST).use { s ->
            s.notes.create("Café receipts", listOf(Block.Paragraph("p", "Paid at the café on Rua das Flores")))
            s.notes.create("Lisbon", listOf(Block.Paragraph("p", "Flights to Lisbon, hotel on Rua das Flores")))
            s.notes.create("书法练习", listOf(Block.Paragraph("p", "永字八法 每天练习")))
            assertEquals(listOf("Café receipts"), s.notes.search("CAFE").map { it.note.title })
            assertEquals(listOf("Lisbon", "Café receipts"), s.notes.search("flores lisbon").map { it.note.title }.take(1) + s.notes.search("cafe flores").map { it.note.title })
            assertEquals(listOf("书法练习"), s.notes.search("八法").map { it.note.title })
            assertTrue(s.notes.search("flores nothere").isEmpty())
            assertTrue(s.notes.search("   ").isEmpty())
            val t = s.notes.create("Flores")
            assertEquals(t.id, s.notes.search("flores").first().note.id)   // title matches rank first
        }
    }
}
