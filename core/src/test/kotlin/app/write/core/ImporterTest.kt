package app.write.core

import app.write.core.importer.ImportPart
import app.write.core.importer.Importer
import app.write.core.model.Block
import app.write.core.model.ParaStyle
import app.write.core.model.SpanStyle
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImporterTest {
    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bo ->
        ZipOutputStream(bo).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun blocks(n: app.write.core.importer.ImportedNote) = n.parts.filterIsInstance<ImportPart.B>().map { it.block }

    @Test fun `plain text with checklist glyphs`() {
        val r = Importer.read("Packing.txt", "Packing list\n\n☐ passport\n☑ tickets\nmisc notes".toByteArray())
        val n = r.notes.single()
        assertEquals("Packing list", n.title)
        val b = blocks(n)
        assertEquals(listOf(false, true), b.filterIsInstance<Block.Check>().map { it.done })
        assertEquals("misc notes", (b.last() as Block.Paragraph).text)
    }

    @Test fun `markdown headings, lists, tasks, tables and inline styles`() {
        val md = "# Trip\n\nSome **bold** and *italic* text.\n\n- item one\n1. first\n- [x] booked\n- [ ] packed\n> quoted\n\n| a | b |\n|---|---|\n| 1 | 2 |\n"
        val n = Importer.read("trip.md", md.toByteArray()).notes.single()
        assertEquals("Trip", n.title)
        val b = blocks(n)
        val p = b[0] as Block.Paragraph
        assertEquals("Some bold and italic text.", p.text)
        assertEquals(setOf(SpanStyle.BOLD, SpanStyle.ITALIC), p.spans.map { it.style }.toSet())
        assertEquals(ParaStyle.BULLET, (b[1] as Block.Paragraph).style)
        assertEquals(ParaStyle.NUMBERED, (b[2] as Block.Paragraph).style)
        assertEquals(listOf(true, false), b.filterIsInstance<Block.Check>().map { it.done })
        assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), b.filterIsInstance<Block.Table>().single().rows)
    }

    @Test fun `HTML with checkboxes, tables, embedded pictures and no script`() {
        val png = Random.nextBytes(64)
        val html = """<!DOCTYPE html><html><head><title>Recipe</title><style>p{}</style><script>alert(1)</script></head><body>
            <h1>Recipe</h1><p>Mix <b>flour</b> &amp; water</p><ul><li>salt</li></ul>
            <div><input type="checkbox" checked>oven on</div><div><input type="checkbox">serve</div>
            <table><tr><th>g</th><th>item</th></tr><tr><td>500</td><td>flour</td></tr></table>
            <img src="data:image/png;base64,${java.util.Base64.getEncoder().encodeToString(png)}"></body></html>"""
        val n = Importer.read("recipe.html", html.toByteArray()).notes.single()
        assertEquals("Recipe", n.title)
        val b = blocks(n)
        val p = b.filterIsInstance<Block.Paragraph>().first()
        assertEquals("Mix flour & water", p.text)
        assertEquals("flour", p.text.substring(p.spans.single().start, p.spans.single().end))
        assertEquals(listOf(true, false), b.filterIsInstance<Block.Check>().map { it.done })
        assertEquals(2, b.filterIsInstance<Block.Table>().single().rows.size)
        assertTrue(n.parts.filterIsInstance<ImportPart.Picture>().single().bytes.contentEquals(png))
        assertTrue(b.none { (it as? Block.Paragraph)?.text?.contains("alert") == true })
    }

    @Test fun `Word document with styles, list, table, picture and checkbox`() {
        val img = Random.nextBytes(100)
        val doc = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><w:document xmlns:w="w" xmlns:a="a" xmlns:r="r" xmlns:w14="w14"><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Minutes</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Bold</w:t></w:r><w:r><w:t xml:space="preserve"> plain &xxe;</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/></w:numPr></w:pPr><w:r><w:t>point</w:t></w:r></w:p>
            <w:p><w:sdt><w:sdtPr><w14:checkbox><w14:checked w14:val="1"/></w14:checkbox></w:sdtPr></w:sdt><w:r><w:t>done item</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            <w:p><w:r><w:drawing><a:blip r:embed="rId9"/></w:drawing></w:r></w:p>
            </w:body></w:document>"""
        val rels = """<Relationships><Relationship Id="rId9" Target="media/image1.png"/></Relationships>"""
        val n = Importer.read("minutes.docx", zip("word/document.xml" to doc.toByteArray(), "word/_rels/document.xml.rels" to rels.toByteArray(), "word/media/image1.png" to img)).notes.single()
        assertEquals("Minutes", n.title)
        val b = blocks(n)
        val p = b[0] as Block.Paragraph
        assertEquals("Bold plain &xxe;", p.text)   // entity left as text: never resolved
        assertEquals(SpanStyle.BOLD, p.spans.single().style)
        assertEquals(ParaStyle.BULLET, (b[1] as Block.Paragraph).style)
        assertEquals(true, (b[2] as Block.Check).done)
        assertEquals(listOf(listOf("A", "B")), (b[3] as Block.Table).rows)
        assertTrue(n.parts.filterIsInstance<ImportPart.Picture>().single().bytes.contentEquals(img))
    }

    @Test fun `HDOC archive with HTML and pictures, and a ZIP of several files`() {
        val pic = Random.nextBytes(50); val loose = Random.nextBytes(40)
        val hdoc = zip("note.html" to "<html><body><p>Hello</p><img src=\"images/a.jpg\"></body></html>".toByteArray(), "images/a.jpg" to pic, "images/b.jpg" to loose)
        val n = Importer.read("Note.hdoc", hdoc).notes.single()
        assertEquals(2, n.parts.filterIsInstance<ImportPart.Picture>().size)
        val many = zip("a.txt" to "first".toByteArray(), "b.md" to "# Second".toByteArray(), "c.exe" to ByteArray(10))
        val r = Importer.read("export.zip", many)
        assertEquals(listOf("first", "Second"), r.notes.map { it.title })
        assertEquals(listOf("c.exe"), r.skipped)
        val json = """{"data":{"title":"From JSON","content":"line one\n\nline two"}}"""
        assertEquals("From JSON", Importer.read("x.hdoc", json.toByteArray()).notes.single().title)
        assertTrue(Importer.read("enc.hdoc", Random.nextBytes(500)).warnings.isNotEmpty())
    }

    @Test fun `hostile archives are refused or sanitised`() {
        val traversal = zip("../../evil.txt" to "x".toByteArray(), "/abs.txt" to "y".toByteArray(), "ok.txt" to "fine".toByteArray())
        assertEquals(listOf("fine"), Importer.read("t.zip", traversal).notes.map { it.title })
        val bomb = zip("big.txt" to ByteArray(200 * 1024 * 1024))
        val r = Importer.read("bomb.zip", bomb)
        assertTrue(r.notes.isEmpty() && r.warnings.isNotEmpty())
    }

    @Test fun `fuzzing with random and mutated input never crashes`() {
        val rnd = Random(42)
        val seeds = listOf("<html><p>x</p><table><tr><td>1".toByteArray(), "# a\n| x |\n- [ ] y".toByteArray(), zip("word/document.xml" to "<w:p><w:t>hi".toByteArray()))
        repeat(400) { i ->
            val base = seeds[i % seeds.size].copyOf()
            val b = if (i % 4 == 0) rnd.nextBytes(rnd.nextInt(1, 2000)) else base.also { arr -> repeat(rnd.nextInt(1, 8)) { if (arr.isNotEmpty()) arr[rnd.nextInt(arr.size)] = rnd.nextInt(256).toByte() } }
            val name = listOf("a.html", "a.md", "a.docx", "a.hdoc", "a.zip", "a.txt", "a.json")[i % 7]
            Importer.read(name, b)
        }
    }

    @Test fun `encrypted hdoc files are recognised and explained`() {
        val r = Importer.read("note.hdoc", java.security.SecureRandom().let { rnd -> ByteArray(9840).also { rnd.nextBytes(it) } })
        assertTrue(r.notes.isEmpty())
        assertTrue(r.warnings.single().contains("locked by Honor Notes"))
    }
}
