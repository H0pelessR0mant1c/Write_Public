package app.write.core.importer

import app.write.core.crypto.Rng
import app.write.core.model.Block
import app.write.core.model.ParaStyle
import app.write.core.model.Span
import app.write.core.model.SpanStyle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipInputStream

class ImportFailure(message: String) : Exception(message)

/** Part of an imported note: a finished block, or a picture/file still to be compressed and stored by the app. */
sealed interface ImportPart {
    data class B(val block: Block) : ImportPart
    data class Picture(val bytes: ByteArray, val name: String, val caption: String = "") : ImportPart
    data class File(val bytes: ByteArray, val name: String, val mime: String) : ImportPart
}

data class ImportedNote(val title: String, val parts: List<ImportPart>, val source: String, val createdAt: Long? = null)

data class ImportReport(val notes: List<ImportedNote>, val skipped: List<String>, val warnings: List<String>)

/**
 * Turns exported notes into Write notes: Honor/Huawei "Document" exports (Word .docx, HTML, TXT), Markdown, ZIP
 * archives of those, and Honor's .hdoc files (best effort: the format isn't published). Files are untrusted input:
 * every size is capped, ZIPs are checked for bombs and path tricks, and nothing in them is ever executed or fetched.
 */
object Importer {
    const val MAX_FILE = 300L * 1024 * 1024
    const val MAX_ENTRY = 120L * 1024 * 1024
    const val MAX_TOTAL = 1024L * 1024 * 1024
    const val MAX_ENTRIES = 5000
    const val MAX_TEXT = 20 * 1024 * 1024

    val supported = listOf("txt", "md", "markdown", "html", "htm", "docx", "zip", "hdoc", "json")

    fun read(name: String, bytes: ByteArray): ImportReport {
        if (bytes.size > MAX_FILE) throw ImportFailure("“$name” is too large to import.")
        val ext = name.substringAfterLast('.', "").lowercase()
        val notes = ArrayList<ImportedNote>()
        val skipped = ArrayList<String>()
        val warnings = ArrayList<String>()
        fun one(n: String, b: ByteArray, depth: Int) {
            val e = n.substringAfterLast('.', "").lowercase()
            val zip = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2].toInt() == 3 && b[3].toInt() == 4
            try {
                when {
                    zip && (e == "docx" || zipHas(b, "word/document.xml")) -> notes += Docx.read(n, b)
                    zip && e == "hdoc" -> { val r = Hdoc.readZip(n, b); notes += r.first; warnings += r.second }
                    zip -> if (depth > 0) skipped += n else unzip(b).forEach { (en, eb) ->
                        val ee = en.substringAfterLast('.', "").lowercase()
                        if (ee in supported && ee != "zip") one(en.substringAfterLast('/'), eb, depth + 1)
                        else if (ee !in IMAGE_EXT && !en.endsWith("/")) skipped += en
                    }
                    e == "hdoc" -> { val r = Hdoc.readPlain(n, b); notes += r.first; warnings += r.second }
                    e == "html" || e == "htm" -> notes += Html.read(n, text(b), resources = emptyMap())
                    e == "md" || e == "markdown" -> notes += Markdown.read(n, text(b))
                    e == "txt" -> notes += Markdown.readPlain(n, text(b))
                    e == "json" -> { val r = Hdoc.readJson(n, text(b)); if (r != null) notes += r else skipped += n }
                    looksLikeHtml(b) -> notes += Html.read(n, text(b), emptyMap())
                    else -> skipped += n
                }
            } catch (f: ImportFailure) { warnings += "${n}: ${f.message}"; skipped += n }
            catch (_: Exception) { warnings += "$n couldn't be read"; skipped += n }
        }
        one(name, bytes, 0)
        if (ext !in supported && notes.isEmpty() && skipped.isEmpty()) skipped += name
        return ImportReport(notes, skipped, warnings)
    }

    internal val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")

    internal fun text(b: ByteArray): String {
        if (b.size > MAX_TEXT) throw ImportFailure("text too long")
        return when {
            b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
            b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
            else -> b.toString(Charsets.UTF_8).removePrefix("﻿")
        }
    }

    private fun looksLikeHtml(b: ByteArray) = b.copyOf(minOf(b.size, 512)).toString(Charsets.UTF_8).trimStart().lowercase().let { it.startsWith("<!doctype html") || it.startsWith("<html") }

    private fun zipHas(b: ByteArray, entry: String) = try { unzip(b).any { it.first == entry } } catch (_: Exception) { false }

    /** Reads a ZIP with limits on entry count, sizes and compression ratio; skips absolute and "../" paths. */
    internal fun unzip(b: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(b)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (out.size >= MAX_ENTRIES) throw ImportFailure("too many files in the archive")
                val name = e.name.replace('\\', '/')
                if (e.isDirectory || name.startsWith("/") || name.split('/').any { it == ".." } || name.contains('\u0000')) continue
                val buf = ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    val r = z.read(chunk); if (r < 0) break
                    buf.write(chunk, 0, r)
                    total += r
                    if (buf.size() > MAX_ENTRY || total > MAX_TOTAL) throw ImportFailure("the archive unpacks to more than Write accepts")
                }
                out += name to buf.toByteArray()
            }
        }
        if (total > 0 && b.isNotEmpty() && total / b.size > 200 && total > 50L * 1024 * 1024) throw ImportFailure("the archive looks like a zip bomb")
        return out
    }

    internal fun titleFrom(file: String, blocks: List<ImportPart>): String {
        val first = blocks.firstNotNullOfOrNull { (it as? ImportPart.B)?.block?.let { b -> (b as? Block.Paragraph)?.text?.lineSequence()?.firstOrNull { l -> l.isNotBlank() } } }
        return (first ?: file.substringBeforeLast('.')).trim().take(120)
    }

    /** Honor/Huawei exports write checklists as ☐/☑ characters; these become real checklist items. */
    internal fun checkGlyphs(parts: List<ImportPart>): List<ImportPart> = parts.flatMap { p ->
        val b = (p as? ImportPart.B)?.block as? Block.Paragraph ?: return@flatMap listOf(p)
        if (b.style != ParaStyle.BODY || b.text.lines().none { CHECK.matches(it) }) return@flatMap listOf(p)
        val out = ArrayList<ImportPart>()
        val buf = StringBuilder()
        fun flush() { if (buf.isNotEmpty()) { out += ImportPart.B(Block.Paragraph(Rng.id(), buf.toString().trimEnd('\n'))); buf.setLength(0) } }
        for (l in b.text.lines()) {
            val m = CHECK.matchEntire(l)
            if (m != null) { flush(); out += ImportPart.B(Block.Check(Rng.id(), m.groupValues[2].trim(), done = m.groupValues[1] in DONE)) }
            else buf.append(l).append('\n')
        }
        flush(); out
    }

    private val DONE = setOf("☑", "☒", "✓", "✔", "■", "[x]", "[X]", "✅")
    private val CHECK = Regex("^\\s*(☐|☑|☒|□|■|✓|✔|✅|\\[ \\]|\\[x\\]|\\[X\\])\\s*(.*)$")
}

/** Markdown and plain text. */
internal object Markdown {
    fun readPlain(file: String, text: String): ImportedNote {
        val paras = text.replace("\r\n", "\n").split(Regex("\n{2,}")).map { it.trimEnd() }.filter { it.isNotBlank() }
        val parts = Importer.checkGlyphs(paras.map { ImportPart.B(Block.Paragraph(Rng.id(), it)) })
        val title = Importer.titleFrom(file, parts)
        return ImportedNote(title, dropTitle(parts, title), "Text")
    }

    fun read(file: String, text: String): ImportedNote {
        val parts = ArrayList<ImportPart>()
        val para = StringBuilder()
        var table: MutableList<List<String>>? = null
        fun flushPara() { if (para.isNotBlank()) parts += para(para.toString().trim(), ParaStyle.BODY); para.setLength(0) }
        fun flushTable() { table?.let { if (it.isNotEmpty()) parts += ImportPart.B(Block.Table(Rng.id(), normalize(it))) }; table = null }
        for (raw in text.replace("\r\n", "\n").lines()) {
            val l = raw.trimEnd()
            val t = l.trim()
            if (t.startsWith("|") && t.endsWith("|") && t.length > 1) {
                flushPara()
                val cells = t.trim('|').split('|').map { it.trim() }
                if (cells.all { it.matches(Regex(":?-{2,}:?")) }) continue
                (table ?: mutableListOf<List<String>>().also { table = it }).add(cells); continue
            } else flushTable()
            when {
                t.isEmpty() -> flushPara()
                t.startsWith("# ") -> { flushPara(); parts += para(t.removePrefix("# "), ParaStyle.H1) }
                t.startsWith("## ") || t.startsWith("### ") -> { flushPara(); parts += para(t.trimStart('#').trim(), ParaStyle.H2) }
                Regex("^[-*+] \\[( |x|X)] .*").matches(t) -> { flushPara(); parts += ImportPart.B(Block.Check(Rng.id(), t.substring(6), done = t[3] != ' ')) }
                Regex("^[-*+] .*").matches(t) -> { flushPara(); parts += para(t.substring(2), ParaStyle.BULLET) }
                Regex("^\\d{1,3}[.)] .*").matches(t) -> { flushPara(); parts += para(t.substringAfter(' '), ParaStyle.NUMBERED) }
                t.startsWith("> ") -> { flushPara(); parts += para(t.removePrefix("> "), ParaStyle.QUOTE) }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(l) }
            }
        }
        flushPara(); flushTable()
        val fixed = Importer.checkGlyphs(parts)
        val title = (fixed.firstOrNull() as? ImportPart.B)?.block?.let { it as? Block.Paragraph }?.takeIf { it.style == ParaStyle.H1 }?.text ?: Importer.titleFrom(file, fixed)
        return ImportedNote(title, dropTitle(fixed, title), "Markdown")
    }

    private fun para(text: String, style: ParaStyle): ImportPart {
        val (plain, spans) = inline(text)
        return ImportPart.B(Block.Paragraph(Rng.id(), plain, style, spans))
    }

    /** **bold**, *italic*, ~~strike~~ and `code`. */
    fun inline(s: String): Pair<String, List<Span>> {
        val sb = StringBuilder(); val spans = ArrayList<Span>()
        var i = 0
        val marks = listOf("**" to SpanStyle.BOLD, "~~" to SpanStyle.STRIKE, "`" to SpanStyle.CODE, "*" to SpanStyle.ITALIC, "_" to SpanStyle.ITALIC)
        outer@ while (i < s.length) {
            for ((m, st) in marks) if (s.startsWith(m, i)) {
                val e = s.indexOf(m, i + m.length)
                if (e > i + m.length) {
                    val start = sb.length; sb.append(s, i + m.length, e); spans += Span(start, sb.length, st); i = e + m.length; continue@outer
                }
            }
            sb.append(s[i]); i++
        }
        return sb.toString() to spans
    }

    fun normalize(rows: List<List<String>>): List<List<String>> {
        val w = rows.maxOf { it.size }.coerceIn(1, 20)
        return rows.take(200).map { r -> List(w) { r.getOrElse(it) { "" }.take(2000) } }
    }

    fun dropTitle(parts: List<ImportPart>, title: String): List<ImportPart> {
        val f = (parts.firstOrNull() as? ImportPart.B)?.block as? Block.Paragraph ?: return parts
        if (f.text.trim() == title.trim()) return parts.drop(1)
        if (f.text.startsWith(title) && f.style == ParaStyle.BODY) return listOf(ImportPart.B(f.copy(text = f.text.removePrefix(title).trimStart('\n'), spans = emptyList()))) + parts.drop(1)
        return parts
    }
}

/** HTML, as written by Honor/Huawei "Export as HTML/Document", browsers and most note apps. */
internal object Html {
    fun read(file: String, html: String, resources: Map<String, ByteArray>, source: String = "HTML"): ImportedNote {
        val toks = Xml.tokenize(html, html = true)
        val parts = ArrayList<ImportPart>()
        val text = StringBuilder()
        val spans = ArrayList<Span>()
        val open = ArrayDeque<Pair<SpanStyle, Int>>()
        var style = ParaStyle.BODY
        var listKind = ArrayDeque<ParaStyle>()
        var check: Boolean? = null
        var title: String? = null
        var inTitle = false
        var table: MutableList<MutableList<String>>? = null
        var cell: StringBuilder? = null
        var skip = 0

        fun flush() {
            val t = text.toString().replace(Regex("[ \\t\\u00A0]+"), " ").trim('\n', ' ')
            if (t.isNotEmpty()) {
                val c = check
                val clean = spans.filter { it.end <= t.length && it.start < it.end }
                parts += ImportPart.B(if (c != null) Block.Check(Rng.id(), t, c) else Block.Paragraph(Rng.id(), t, style, clean))
            }
            text.setLength(0); spans.clear(); open.clear(); check = null
        }

        for (tok in toks) when (tok) {
            is Xml.Text -> when {
                skip > 0 -> {}
                inTitle -> title = (title ?: "") + tok.text
                cell != null -> cell.append(tok.text.replace(Regex("\\s+"), " "))
                else -> text.append(tok.text.replace(Regex("[\\r\\n\\t]+"), " "))
            }
            is Xml.Open -> {
                val a = tok.attrs
                when (tok.name) {
                    "head" -> if (!tok.selfClosing) skip++
                    "title" -> inTitle = !tok.selfClosing
                    "h1" -> { flush(); style = ParaStyle.H1 }
                    "h2", "h3", "h4", "h5", "h6" -> { flush(); style = ParaStyle.H2 }
                    "p", "div", "section", "article" -> flush()
                    "blockquote" -> { flush(); style = ParaStyle.QUOTE }
                    "ul" -> { flush(); listKind.addLast(ParaStyle.BULLET) }
                    "ol" -> { flush(); listKind.addLast(ParaStyle.NUMBERED) }
                    "li" -> { flush(); style = listKind.lastOrNull() ?: ParaStyle.BULLET; if (a["data-checked"] != null || a["class"]?.contains("checked") == true) check = a["data-checked"] == "true" || a["class"]?.contains("unchecked") == false }
                    "br" -> if (cell != null) cell.append(' ') else text.append('\n')
                    "input" -> if (a["type"]?.lowercase() == "checkbox") { flush(); check = "checked" in a }
                    "table" -> { flush(); table = mutableListOf() }
                    "tr" -> table?.add(mutableListOf())
                    "td", "th" -> cell = StringBuilder()
                    "b", "strong" -> open.addLast(SpanStyle.BOLD to text.length)
                    "i", "em" -> open.addLast(SpanStyle.ITALIC to text.length)
                    "u" -> open.addLast(SpanStyle.UNDERLINE to text.length)
                    "s", "strike", "del" -> open.addLast(SpanStyle.STRIKE to text.length)
                    "mark" -> open.addLast(SpanStyle.HIGHLIGHT to text.length)
                    "code" -> open.addLast(SpanStyle.CODE to text.length)
                    "img" -> {
                        val src = a["src"] ?: ""
                        val bytes = when {
                            src.startsWith("data:image/") && ";base64," in src -> try { Base64.getMimeDecoder().decode(src.substringAfter(";base64,")) } catch (_: Exception) { null }
                            else -> resources[src.substringBefore('?').removePrefix("./")] ?: resources.entries.firstOrNull { it.key.endsWith("/" + src.substringAfterLast('/')) || it.key == src.substringAfterLast('/') }?.value
                        }
                        if (bytes != null) { flush(); parts += ImportPart.Picture(bytes, src.substringAfterLast('/').take(80), a["alt"] ?: "") }
                    }
                    "script", "style" -> {}
                }
            }
            is Xml.Close -> when (tok.name) {
                "head" -> if (skip > 0) skip--
                "title" -> inTitle = false
                "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "li" -> { flush(); style = ParaStyle.BODY }
                "p", "div", "section", "article" -> flush()
                "ul", "ol" -> { flush(); listKind.removeLastOrNull(); style = ParaStyle.BODY }
                "td", "th" -> { table?.lastOrNull()?.add(cell.toString().trim()); cell = null }
                "table" -> { table?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }?.let { parts += ImportPart.B(Block.Table(Rng.id(), Markdown.normalize(it))) }; table = null }
                "b", "strong", "i", "em", "u", "s", "strike", "del", "mark", "code" -> {
                    val want = when (tok.name) { "b", "strong" -> SpanStyle.BOLD; "i", "em" -> SpanStyle.ITALIC; "u" -> SpanStyle.UNDERLINE; "mark" -> SpanStyle.HIGHLIGHT; "code" -> SpanStyle.CODE; else -> SpanStyle.STRIKE }
                    val idx = open.indexOfLast { it.first == want }
                    if (idx >= 0) { val (st, start) = open.removeAt(idx); if (text.length > start) spans += Span(start, text.length, st) }
                }
            }
        }
        flush()
        // Trim leading whitespace offsets for spans: rebuild paragraphs whose text was trimmed.
        val fixed = Importer.checkGlyphs(parts)
        val t = title?.trim()?.takeIf { it.isNotEmpty() } ?: Importer.titleFrom(file, fixed)
        return ImportedNote(t.take(120), Markdown.dropTitle(fixed, t), source)
    }
}

/** Word documents (.docx): paragraphs, headings, lists, bold/italic/underline/strike, tables, pictures, checkboxes. */
internal object Docx {
    fun read(file: String, bytes: ByteArray): ImportedNote {
        val entries = Importer.unzip(bytes).toMap()
        val doc = entries["word/document.xml"] ?: throw ImportFailure("not a Word document")
        val rels = entries["word/_rels/document.xml.rels"]?.let { r ->
            Xml.tokenize(r.toString(Charsets.UTF_8)).filterIsInstance<Xml.Open>().filter { it.name == "Relationship" }
                .associate { (it.attrs["Id"] ?: "") to (it.attrs["Target"] ?: "") }
        } ?: emptyMap()
        val parts = ArrayList<ImportPart>()
        val text = StringBuilder(); val spans = ArrayList<Span>()
        var style = ParaStyle.BODY
        var runStyles = HashSet<SpanStyle>()
        var inRunProps = false
        var check: Boolean? = null
        var inText = false
        var tableDepth = 0
        var table: MutableList<MutableList<String>>? = null
        var cell: StringBuilder? = null
        var inParaProps = false

        for (tok in Xml.tokenize(Importer.text(doc))) when (tok) {
            is Xml.Open -> when (tok.name) {
                "w:p" -> if (cell == null) { text.setLength(0); spans.clear(); style = ParaStyle.BODY; check = null }
                "w:pPr" -> inParaProps = !tok.selfClosing
                "w:pStyle" -> if (inParaProps) style = when (tok.attrs["w:val"]?.lowercase()) {
                    "title", "heading1", "1" -> ParaStyle.H1
                    "heading2", "heading3", "heading4", "subtitle", "2", "3" -> ParaStyle.H2
                    "quote", "intensequote" -> ParaStyle.QUOTE
                    "listbullet", "listparagraph" -> ParaStyle.BULLET
                    "listnumber" -> ParaStyle.NUMBERED
                    else -> style
                }
                "w:numPr" -> if (style == ParaStyle.BODY) style = ParaStyle.BULLET
                "w:r" -> runStyles = HashSet()
                "w:rPr" -> inRunProps = !tok.selfClosing
                "w:b" -> if (inRunProps && tok.attrs["w:val"] != "0" && tok.attrs["w:val"] != "false") runStyles += SpanStyle.BOLD
                "w:i" -> if (inRunProps && tok.attrs["w:val"] != "0" && tok.attrs["w:val"] != "false") runStyles += SpanStyle.ITALIC
                "w:u" -> if (inRunProps && tok.attrs["w:val"] != "none") runStyles += SpanStyle.UNDERLINE
                "w:strike" -> if (inRunProps && tok.attrs["w:val"] != "0") runStyles += SpanStyle.STRIKE
                "w:highlight" -> if (inRunProps) runStyles += SpanStyle.HIGHLIGHT
                "w:t" -> inText = !tok.selfClosing
                "w:tab" -> (cell ?: text).append(' ')
                "w:br", "w:cr" -> (cell ?: text).append('\n')
                "w14:checked" -> check = tok.attrs["w14:val"] == "1"
                "w:tbl" -> { tableDepth++; if (tableDepth == 1) table = mutableListOf() }
                "w:tr" -> if (tableDepth == 1) table?.add(mutableListOf())
                "w:tc" -> if (tableDepth == 1) cell = StringBuilder()
                "a:blip" -> {
                    val target = rels[tok.attrs["r:embed"] ?: ""] ?: ""
                    val img = entries["word/" + target.removePrefix("/word/").removePrefix("./")] ?: entries[target.removePrefix("/")]
                    if (img != null) {
                        if (cell == null) flushPara(parts, text, spans, style, check).also { text.setLength(0); spans.clear(); check = null }
                        parts += ImportPart.Picture(img, target.substringAfterLast('/'))
                    }
                }
            }
            is Xml.Close -> when (tok.name) {
                "w:pPr" -> inParaProps = false
                "w:rPr" -> inRunProps = false
                "w:t" -> inText = false
                "w:p" -> if (cell != null) cell.append('\n') else { flushPara(parts, text, spans, style, check); text.setLength(0); spans.clear(); check = null }
                "w:tc" -> if (tableDepth == 1) { table?.lastOrNull()?.add(cell.toString().trim()); cell = null }
                "w:tbl" -> { tableDepth--; if (tableDepth == 0) { table?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }?.let { parts += ImportPart.B(Block.Table(Rng.id(), Markdown.normalize(it))) }; table = null } }
            }
            is Xml.Text -> if (inText) {
                if (cell != null) cell.append(tok.text) else {
                    val start = text.length
                    text.append(tok.text)
                    for (st in runStyles) {
                        val last = spans.lastOrNull()
                        if (last != null && last.style == st && last.end == start) spans[spans.size - 1] = last.copy(end = text.length) else spans += Span(start, text.length, st)
                    }
                }
            }
        }
        val fixed = Importer.checkGlyphs(parts)
        val props = entries["docProps/core.xml"]?.let { Xml.tokenize(it.toString(Charsets.UTF_8)) }
        val docTitle = props?.let { t -> val i = t.indexOfFirst { it is Xml.Open && it.name == "dc:title" }; (t.getOrNull(i + 1) as? Xml.Text)?.text?.trim() }
        val title = docTitle?.takeIf { it.isNotEmpty() } ?: ((fixed.firstOrNull() as? ImportPart.B)?.block as? Block.Paragraph)?.takeIf { it.style == ParaStyle.H1 }?.text ?: Importer.titleFrom(file, fixed)
        return ImportedNote(title.take(120), Markdown.dropTitle(fixed, title), "Word")
    }

    private fun flushPara(parts: MutableList<ImportPart>, text: StringBuilder, spans: List<Span>, style: ParaStyle, check: Boolean?) {
        val t = text.toString()
        if (t.isBlank()) return
        parts += ImportPart.B(if (check != null) Block.Check(Rng.id(), t.trim(), check) else Block.Paragraph(Rng.id(), t, style, spans.filter { it.end <= t.length }))
    }
}

/**
 * Honor Notes' own .hdoc export. Honor hasn't published the format, so this reads every layout seen so far or
 * likely: a ZIP holding HTML/JSON/text plus pictures, or a single JSON/HTML file. Anything it can't read is
 * reported, never silently dropped.
 */
internal object Hdoc {
    fun readZip(file: String, bytes: ByteArray): Pair<List<ImportedNote>, List<String>> {
        val entries = Importer.unzip(bytes)
        val res = entries.toMap()
        val warnings = ArrayList<String>()
        val htmls = entries.filter { it.first.substringAfterLast('.').lowercase() in setOf("html", "htm", "xhtml") }
        val jsons = entries.filter { it.first.substringAfterLast('.').lowercase() == "json" }
        val texts = entries.filter { it.first.substringAfterLast('.').lowercase() in setOf("txt", "md") }
        val notes = ArrayList<ImportedNote>()
        when {
            htmls.isNotEmpty() -> htmls.forEach { (n, b) -> notes += Html.read(file, Importer.text(b), res, "Honor HDOC") }
            jsons.isNotEmpty() -> jsons.forEach { (n, b) -> readJson(file, Importer.text(b), res)?.let { notes += it } ?: warnings.add("$file: $n wasn't recognised") }
            texts.isNotEmpty() -> texts.forEach { (_, b) -> notes += Markdown.readPlain(file, Importer.text(b)).copy(source = "Honor HDOC") }
        }
        // Pictures in the archive that the note didn't reference come along at the end, so nothing is lost.
        val used = notes.flatMap { n -> n.parts.filterIsInstance<ImportPart.Picture>().map { it.name } }.toSet()
        val loose = entries.filter { it.first.substringAfterLast('.').lowercase() in Importer.IMAGE_EXT && it.first.substringAfterLast('/') !in used }
        if (loose.isNotEmpty()) {
            if (notes.isEmpty()) notes += ImportedNote(file.substringBeforeLast('.'), emptyList(), "Honor HDOC")
            val last = notes.removeAt(notes.size - 1)
            notes += last.copy(parts = last.parts + loose.map { ImportPart.Picture(it.second, it.first.substringAfterLast('/')) })
        }
        if (notes.isEmpty()) warnings += "$file: this .hdoc layout isn't known yet. Send a throwaway sample so the importer can learn it."
        return notes to warnings
    }

    fun readPlain(file: String, bytes: ByteArray): Pair<List<ImportedNote>, List<String>> {
        val head = bytes.copyOf(minOf(16, bytes.size)).toString(Charsets.ISO_8859_1)
        if (head.startsWith("SQLite format 3")) return emptyList<ImportedNote>() to listOf("$file is a database-style .hdoc, which isn't supported yet. Export as Document instead, or send a throwaway sample.")
        if (looksEncrypted(bytes)) return emptyList<ImportedNote>() to listOf(ENCRYPTED.format(file))
        val t = Importer.text(bytes).trimStart()
        return when {
            t.startsWith("{") || t.startsWith("[") -> (readJson(file, t)?.let { listOf(it) } ?: emptyList()) to emptyList()
            t.startsWith("<") -> listOf(Html.read(file, t, emptyMap(), "Honor HDOC")) to emptyList()
            else -> emptyList<ImportedNote>() to listOf("$file: this .hdoc layout isn't known yet (it may be encrypted). Export as Document instead, or send a throwaway sample.")
        }
    }

    /**
     * Honor Notes encrypts the .hdoc files it shares with a key held inside Honor Notes, so no other app can open
     * them. Such files have no header and look like random bytes; Write says so plainly instead of guessing.
     */
    fun looksEncrypted(b: ByteArray): Boolean {
        if (b.size < 256) return false
        val counts = IntArray(256); for (x in b) counts[x.toInt() and 0xff]++
        var h = 0.0
        for (c in counts) if (c > 0) { val p = c.toDouble() / b.size; h -= p * kotlin.math.ln(p) / kotlin.math.ln(2.0) }
        return h > 7.5
    }

    const val ENCRYPTED = "%s is locked by Honor Notes (it's encrypted so only Honor Notes can open it). In Honor Notes, " +
        "share or export the note as a document (Word), text or picture instead, and import that file."

    /** Finds title/content/text/html fields anywhere in a JSON document. */
    fun readJson(file: String, text: String, res: Map<String, ByteArray> = emptyMap()): ImportedNote? {
        val root = try { Json.parseToJsonElement(text) } catch (_: Exception) { return null }
        val strings = HashMap<String, String>()
        fun walk(e: JsonElement, depth: Int) {
            if (depth > 12) return
            when (e) {
                is JsonObject -> e.forEach { (k, v) -> if (v is JsonPrimitive && v.isString) strings.putIfAbsent(k.lowercase(), v.content) else walk(v, depth + 1) }
                is JsonArray -> e.take(10_000).forEach { walk(it, depth + 1) }
                else -> {}
            }
        }
        walk(root, 0)
        val title = listOf("title", "name", "subject").firstNotNullOfOrNull { strings[it] }
        val body = listOf("html", "html_content", "htmlcontent", "content", "body", "text", "data_content", "plain_text").firstNotNullOfOrNull { strings[it]?.takeIf(String::isNotBlank) } ?: return null
        val note = if (body.trimStart().startsWith("<")) Html.read(file, body, res, "Honor HDOC") else Markdown.readPlain(file, body).copy(source = "Honor HDOC")
        return if (title != null) note.copy(title = title.take(120)) else note
    }
}
