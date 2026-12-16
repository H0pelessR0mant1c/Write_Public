package app.write.desktop

import app.write.ui.*

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.write.core.Library
import app.write.core.crypto.Argon2Params
import app.write.core.model.Block
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EditorStateTest {
    @TempDir lateinit var dir: Path

    private fun session() = Library(dir).create("amber quill folio".toCharArray(), Argon2Params.FLOOR)

    @Test fun `empty new note isn't saved as changed`() { session().use { s ->
        val n = s.notes.create()
        val ed = EditorState(s.notes, n)
        assertTrue(ed.flush())
        assertEquals(n, s.notes.get(n.id))
    } }

    @Test fun `typing, checklist toggling and autosave content`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create())
        val b = ed.blocks[0]
        ed.setText(b, TextFieldValue("Milk"))
        ed.toggleChecklist(b.id)
        ed.title = "Shopping"
        ed.flush()
        val saved = s.notes.get(ed.id)!!
        assertEquals("Shopping", saved.title)
        assertEquals(listOf<Block>(Block.Check(b.id, "Milk")), saved.blocks)
    } }

    @Test fun `trailing empty line after a table isn't stored`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create())
        ed.setText(ed.blocks[0], TextFieldValue("Rooms"))
        ed.insertAfter(ed.blocks[0].id, Block.Table("t", listOf(listOf("a", "b"))))
        assertEquals(3, ed.blocks.size)                  // text, table, empty line to type in
        assertEquals(2, ed.build().blocks.size)
    } }

    @Test fun `spans are clamped when text gets shorter`() {
        val spans = listOf(app.write.core.model.Span(2, 10, app.write.core.model.SpanStyle.BOLD), app.write.core.model.Span(6, 9, app.write.core.model.SpanStyle.ITALIC))
        assertEquals(listOf(app.write.core.model.Span(2, 5, app.write.core.model.SpanStyle.BOLD)), EditorState.clamp(spans, 5))
    }

    @Test fun `removing the last block leaves an empty line`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create())
        ed.remove(ed.blocks[0].id)
        assertEquals(1, ed.blocks.size)
        assertIs<Block.Paragraph>(ed.blocks[0])
    } }

    @Test fun `split keeps text on both sides of the caret`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create(blocks = listOf(Block.Check("c", "MilkBread"))))
        ed.values["c"] = TextFieldValue("MilkBread", TextRange(4))
        // simulate Enter via the same code path the key handler uses
        val v = ed.value(ed.blocks[0])
        val before = v.text.substring(0, v.selection.start); val after = v.text.substring(v.selection.end)
        ed.setText(ed.blocks[0], TextFieldValue(before, TextRange(before.length)))
        ed.insertAfter("c", Block.Check("d", after))
        assertEquals(listOf("Milk", "Bread"), ed.blocks.map { EditorState.textOf(it) })
    } }

    @Test fun `deleting the open note's notebook doesn't break saving`() { session().use { s ->
        val book = s.notes.createNotebook("Recipes")
        val ed = EditorState(s.notes, s.notes.create("Paella", notebookId = book.id))
        s.notes.deleteNotebook(book.id)
        ed.title = "Paella for six"
        assertTrue(ed.flush())
        assertEquals(null, s.notes.get(ed.id)!!.notebookId)
        assertEquals("Paella for six", s.notes.get(ed.id)!!.title)
    } }

    @Test fun `a note pinned elsewhere stays pinned after the editor saves`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create("A"))
        s.notes.update(s.notes.get(ed.id)!!.copy(pinned = true))
        ed.title = "B"; ed.flush()
        assertTrue(s.notes.get(ed.id)!!.pinned)
    } }

    @Test fun `undo and redo step through edits`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create())
        val b = ed.blocks[0]
        ed.setText(b, TextFieldValue("Milk"))
        ed.insertAfter(b.id, Block.Check("c", "Eggs"))
        assertEquals(2, ed.blocks.size)
        ed.undo()
        assertEquals(1, ed.blocks.size)
        assertEquals("Milk", EditorState.textOf(ed.blocks[0]))
        ed.redo()
        assertEquals(listOf("Milk", "Eggs"), ed.blocks.map { EditorState.textOf(it) })
    } }

    @Test fun `a new line in a list starts the next item, and an empty item ends the list`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create(blocks = listOf(Block.Paragraph("p", "Eggs", app.write.core.model.ParaStyle.BULLET))))
        ed.setText(ed.blocks[0], TextFieldValue("Eggs\n"))
        assertEquals(2, ed.blocks.size)
        val second = ed.blocks[1] as Block.Paragraph
        assertEquals(app.write.core.model.ParaStyle.BULLET, second.style)
        ed.setText(second, TextFieldValue("\n"))
        assertEquals(app.write.core.model.ParaStyle.BODY, (ed.blocks[1] as Block.Paragraph).style)
    } }

    @Test fun `bold follows the text it was put on`() {
        val bold = listOf(app.write.core.model.Span(4, 8, app.write.core.model.SpanStyle.BOLD))
        // "Buy milk now" -> "Please buy milk now": the span moves with "milk".
        assertEquals(listOf(app.write.core.model.Span(11, 15, app.write.core.model.SpanStyle.BOLD)), Spans.adjust(bold, "Buy milk now", "Please buy milk now".let { "Please " + "Buy milk now" }))
        // Toggling on a covered range removes it; on part of it, splits it.
        assertEquals(emptyList(), Spans.remove(bold, 4, 8, app.write.core.model.SpanStyle.BOLD))
        assertEquals(listOf(app.write.core.model.Span(4, 5, app.write.core.model.SpanStyle.BOLD), app.write.core.model.Span(7, 8, app.write.core.model.SpanStyle.BOLD)),
            Spans.remove(bold, 5, 7, app.write.core.model.SpanStyle.BOLD))
        assertTrue(Spans.covers(Spans.add(bold, 6, 12, app.write.core.model.SpanStyle.BOLD), 4, 12, app.write.core.model.SpanStyle.BOLD))
    }

    @Test fun `markdown export keeps structure`() {
        val n = app.write.core.model.Note("n", "Trip", listOf(
            Block.Paragraph("a", "Pack", app.write.core.model.ParaStyle.H2),
            Block.Check("b", "Passport", true), Block.Check("c", "Charger"),
            Block.Paragraph("d", "one", app.write.core.model.ParaStyle.NUMBERED), Block.Paragraph("e", "two", app.write.core.model.ParaStyle.NUMBERED),
            Block.Paragraph("f", "Gate 12", spans = listOf(app.write.core.model.Span(5, 7, app.write.core.model.SpanStyle.BOLD))),
        ), createdAt = 0, updatedAt = 0)
        assertEquals("# Trip\n\n### Pack\n\n- [x] Passport\n- [ ] Charger\n1. one\n\n2. two\n\nGate **12**\n", Markdown.of(n))
    }

    @Test fun `ticked items sink to the end of their checklist and come back up`() { session().use { s ->
        val n = s.notes.create(blocks = listOf(Block.Paragraph("p", "Shop"), Block.Check("a", "Milk"), Block.Check("b", "Eggs"), Block.Check("c", "Tea"), Block.Paragraph("q", "After")))
        val ed = EditorState(s.notes, n)
        ed.toggleCheck("a")
        assertEquals(listOf("p", "b", "c", "a", "q"), ed.blocks.map { it.id })
        ed.toggleCheck("b")
        assertEquals(listOf("p", "c", "a", "b", "q"), ed.blocks.map { it.id })
        // Unticking moves it back above the ticked ones.
        ed.toggleCheck("b")
        assertEquals(listOf("p", "c", "b", "a", "q"), ed.blocks.map { it.id })
        ed.sinkTicked = false
        ed.toggleCheck("c")
        assertEquals(listOf("p", "c", "b", "a", "q"), ed.blocks.map { it.id })
        assertTrue((ed.blocks[1] as Block.Check).done)
    } }

    @Test fun `web page export escapes text and embeds pictures`() {
        val n = app.write.core.model.Note("n", "<Plans> & \"ideas\"", listOf(
            Block.Paragraph("a", "1 < 2 <script>alert(1)</script>"),
            Block.Check("b", "Buy ink", done = true),
            Block.Image("i", "blob1", 1, 1, caption = "Receipt"),
            Block.Table("t", listOf(listOf("A", "B"), listOf("<b>", "2"))),
        ), createdAt = 0, updatedAt = 0)
        val html = Html.of(n) { if (it == "blob1") byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2) else null }
        assertTrue("<script>" !in html)
        assertTrue("&lt;script&gt;" in html)
        assertTrue("&lt;Plans&gt; &amp; &quot;ideas&quot;" in html)
        assertTrue("data:image/jpeg;base64," in html)
        assertTrue("class=\"done\"" in html)
        assertTrue("<td>&lt;b&gt;</td>" in html)
    }

    @Test fun `shapes become ordinary strokes`() {
        val a = app.write.core.model.InkPoint(10f, 10f); val b = app.write.core.model.InkPoint(110f, 60f)
        val line = Shapes.points("line", a, b)
        assertEquals(10f, line.first().x); assertEquals(110f, line.last().x)
        val box = Shapes.points("rect", a, b)
        assertTrue(box.all { (it.x == 10f || it.x == 110f || it.y == 10f || it.y == 60f) })
        val oval = Shapes.points("ellipse", a, b)
        assertTrue(oval.all { it.x in 9.9f..110.1f && it.y in 9.9f..60.1f })
        assertTrue(oval.size >= 24)
    }

    @Test fun `backspace in empty table cells removes rows, then columns, then the table`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create())
        ed.setText(ed.blocks[0], TextFieldValue("Above"))
        ed.insertAfter(ed.blocks[0].id, Block.Table("t", listOf(listOf("Room", "", ""), listOf("", "", ""), listOf("Hall", "", ""))))
        fun t() = ed.blocks.single { it.id == "t" } as Block.Table
        // A cell with text in it is left to the text field.
        assertEquals(false, ed.tableBackspace("t", 0, 0))
        // Empty middle row goes; the caret moves up a row.
        assertTrue(ed.tableBackspace("t", 1, 2))
        assertEquals(listOf(listOf("Room", "", ""), listOf("Hall", "", "")), t().rows)
        assertEquals(Triple("t", 0, 2), ed.pendingCell)
        // Row 0 isn't empty, but column 2 is: the column goes.
        assertTrue(ed.tableBackspace("t", 0, 2))
        assertEquals(listOf(listOf("Room", ""), listOf("Hall", "")), t().rows)
        // Undo brings back the removed column.
        ed.undo()
        assertEquals(3, t().rows[0].size)
        // An empty cell in a row and column that both have text just moves the caret back a cell.
        ed.insertAfter("t", Block.Table("u", listOf(listOf("a", ""), listOf("b", "c"))))
        assertTrue(ed.tableBackspace("u", 0, 1))
        assertEquals(Triple("u", 0, 0), ed.pendingCell)
        assertEquals(listOf(listOf("a", ""), listOf("b", "c")), (ed.blocks.single { it.id == "u" } as Block.Table).rows)
    } }

    @Test fun `an empty table is removed and the caret goes back to the text`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create())
        ed.setText(ed.blocks[0], TextFieldValue("Above"))
        ed.insertAfter(ed.blocks[0].id, Block.Table("t", listOf(listOf("", ""), listOf("", ""))))
        assertTrue(ed.tableBackspace("t", 1, 1))       // empty row 1 goes
        assertTrue(ed.tableBackspace("t", 0, 0))       // the last, empty row: the table goes
        assertTrue(ed.blocks.none { it is Block.Table })
        assertEquals(ed.blocks[0].id to 5, ed.pendingFocus)
    } }

    @Test fun `backspace below a table marks it first and removes it on the second press`() { session().use { s ->
        val ed = EditorState(s.notes, s.notes.create())
        ed.insertAfter(ed.blocks[0].id, Block.Table("t", listOf(listOf("keep", "me"))))
        val line = ed.blocks.last()
        assertTrue(ed.backspaceBelowBlock(line.id))
        assertEquals("t", ed.marked)
        assertTrue(ed.blocks.any { it.id == "t" })
        // Typing unmarks it, so a later Backspace starts over.
        ed.setText(line, TextFieldValue("x")); ed.setText(ed.blocks.last(), TextFieldValue(""))
        assertEquals(null, ed.marked)
        assertTrue(ed.backspaceBelowBlock(line.id))
        assertTrue(ed.backspaceBelowBlock(line.id))
        assertTrue(ed.blocks.none { it.id == "t" })
        ed.undo()
        assertTrue(ed.blocks.any { it.id == "t" })
        // A plain line below a plain line isn't affected.
        assertEquals(false, ed.backspaceBelowBlock(ed.blocks[0].id))
    } }

    @Test fun `text is readable on every paper in every theme`() {
        for (theme in ThemeName.entries) for (style in UiStyle.entries) for (dark in listOf(true, false)) {
            val p = palette(theme, style, "blue", dark, null)
            for (paper in PaperStyles.all) {
                val page = PaperStyles.page(paper, p); val ink = PaperStyles.ink(paper, p)
                assertTrue(PaperStyles.contrast(ink, page) >= 4.5f, "${paper.key} in $theme/$style/dark=$dark: ${PaperStyles.contrast(ink, page)}")
                // Papers that keep their own colour use the paper's ink (when it already reads well), never the theme's.
                if (paper.key in PaperStyles.ownColours && PaperStyles.contrast(paper.ink, paper.page) >= 4.5f) assertEquals(paper.ink, ink)
            }
            for (paper in PaperStyles.all) assertTrue(PaperStyles.contrast(PaperStyles.ink(paper, null), paper.page) >= 4.5f, paper.key)
        }
        // A colour that already reads well is left alone; one that doesn't is moved only as far as needed.
        val slate = PaperStyles.of("slate").page
        assertEquals(androidx.compose.ui.graphics.Color.White, PaperStyles.readable(androidx.compose.ui.graphics.Color.White, slate))
        val fixed = PaperStyles.readable(androidx.compose.ui.graphics.Color(0xFF1B1B20), slate)
        assertTrue(PaperStyles.contrast(fixed, slate) in 4.5f..6.5f)
    }

    @Test fun `chip test verdicts`() {
        fun c(chip: String, m: ChipMethod, ok: Boolean) = ChipCheck(chip, "each use", m, ok, if (ok) "worked" else "UserNotAuthenticatedException")
        val F = ChipMethod.FINGERPRINT; val P = ChipMethod.PIN
        assertEquals(false, ChipVerdict.of(true, listOf(c("TEE", F, true), c("StrongBox", F, false), c("TEE", P, true), c("StrongBox", P, false))).second)
        assertTrue(ChipVerdict.of(true, listOf(c("TEE", F, true), c("StrongBox", F, false))).first.contains("refused"))
        assertEquals(false, ChipVerdict.of(true, listOf(c("TEE", F, true), c("StrongBox", F, true))).second)       // one method only
        assertEquals(false, ChipVerdict.of(true, listOf(c("TEE", F, true), c("StrongBox", F, true), c("StrongBox", P, false), c("TEE", P, true))).second)
        assertEquals(true, ChipVerdict.of(true, listOf(c("TEE", F, true), c("StrongBox", F, true), c("TEE", P, true), c("StrongBox", P, true))).second)
        assertTrue(ChipVerdict.of(false, listOf(c("TEE", F, true))).first.contains("no StrongBox"))
        assertTrue(ChipVerdict.of(true, listOf(c("TEE", F, false))).first.contains("refused every"))
    }
}
