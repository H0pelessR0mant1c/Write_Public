package app.write.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.write.core.export.Pdf
import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.Notebook
import app.write.core.model.ParaStyle
import app.write.core.model.PlannerSetup
import app.write.core.model.Reminder
import app.write.core.model.Tracker
import app.write.core.model.TrackerCatalogue
import app.write.core.model.TrackerKind
import app.write.core.notes.NoteRepository
import app.write.core.notes.Planner
import app.write.core.scan.FoundBill
import app.write.core.scan.FoundList
import app.write.core.scan.FoundReceipt
import app.write.core.scan.Layout
import app.write.core.scan.PlannerScan
import app.write.core.scan.TextLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------------------------------------------------------------- what a day says, for sharing and the widget

/** One line of a shared page or the widget. */
/**
 * One line of a page to share. [cells] are a table row's cells (ROW, HEADROW); [picture] is a picture (PICTURE), with
 * [text] as its caption.
 */
class PageLine(val text: String, val kind: Kind, val cells: List<String> = emptyList(), val picture: ImageBitmap? = null) {
    enum class Kind { TITLE, SUB, HEAD, BODY, TODO, DONE, H1, H2, QUOTE, BULLET, ROW, HEADROW, PICTURE }
}

/** A note as lines to share: its title, text, lists, checklists, tables and pictures ([picture] decodes one). */
fun noteLines(n: Note, picture: (String) -> ImageBitmap?): List<PageLine> = buildList {
    add(PageLine(n.title.ifBlank { "Untitled" }, PageLine.Kind.TITLE))
    var number = 0
    for (b in n.blocks) {
        if (!(b is Block.Paragraph && b.style == ParaStyle.NUMBERED)) number = 0
        when (b) {
            is Block.Paragraph -> when (b.style) {
                ParaStyle.H1 -> add(PageLine(b.text, PageLine.Kind.H1))
                ParaStyle.H2 -> add(PageLine(b.text, PageLine.Kind.H2))
                ParaStyle.QUOTE -> add(PageLine(b.text, PageLine.Kind.QUOTE))
                ParaStyle.BULLET -> add(PageLine("•  " + b.text, PageLine.Kind.BULLET))
                ParaStyle.NUMBERED -> { number++; add(PageLine("$number.  " + b.text, PageLine.Kind.BULLET)) }
                ParaStyle.BODY -> add(PageLine(b.text, PageLine.Kind.BODY))
            }
            is Block.Check -> add(PageLine(b.text, if (b.done) PageLine.Kind.DONE else PageLine.Kind.TODO))
            is Block.Table -> b.rows.forEachIndexed { i, r -> add(PageLine("", if (i == 0 && b.header) PageLine.Kind.HEADROW else PageLine.Kind.ROW, cells = r)) }
            is Block.Image -> picture(b.blob)?.let { add(PageLine(b.caption, PageLine.Kind.PICTURE, picture = it)) }
                ?: add(PageLine("[Picture" + (if (b.caption.isNotBlank()) ": ${b.caption}" else "") + "]", PageLine.Kind.SUB))
            is Block.Attachment -> add(PageLine("[File: ${b.name}]", PageLine.Kind.SUB))
            else -> {}
        }
    }
}

/** A tracker's value as a few words ("1.25 of 2 L", "Good", "7 h 15"), or null if nothing was recorded. */
fun trackerText(t: Tracker, page: Note?, pages: Map<LocalDate, Note>, date: LocalDate, setup: PlannerSetup): String? {
    val v = page?.day?.values?.get(t.id).orEmpty()
    fun fmt(x: Double) = if (x == Math.floor(x)) x.toLong().toString() else "%.2f".format(x).trimEnd('0').trimEnd('.')
    return when (t.kind) {
        TrackerKind.MOOD -> v.toIntOrNull()?.takeIf { it in 1..5 }?.let { Moods[it - 1].first }
        TrackerKind.WATER -> v.toIntOrNull()?.let { "${fmt(it / 1000.0)} of ${fmt(setup.waterGoal / 1000.0)} L" }
        TrackerKind.HOURS -> v.toDoubleOrNull()?.let { "${it.toInt()} h ${"%02d".format(Math.round((it % 1) * 60))}" }
        TrackerKind.MINUTES -> v.toDoubleOrNull()?.let { "${fmt(it)} min" }
        TrackerKind.SCALE -> v.toDoubleOrNull()?.let { "${fmt(it)} / 5" }
        TrackerKind.NUMBER -> v.toDoubleOrNull()?.let { fmt(it) + if (t.unit.isNotEmpty()) " ${t.unit}" else "" }
        TrackerKind.YESNO -> if (v == "1") "Yes" else null
        TrackerKind.TEXT, TrackerKind.CHIPS -> v.ifEmpty { null }
        TrackerKind.CHECKS -> v.split(',').mapNotNull { it.toIntOrNull() }.mapNotNull { t.options.getOrNull(it) }.takeIf { it.isNotEmpty() }?.joinToString(", ")
        TrackerKind.CYCLE -> Planner.cycleDay(pages, t.id, date)?.let { "Day $it" }
        TrackerKind.MONEY -> page?.day?.money?.filter { it.tracker == t.id }?.takeIf { it.isNotEmpty() }?.let { es ->
            Planner.money(es.sumOf { it.cents }, setup.currency) + " (" + es.joinToString(", ") { it.what.ifBlank { "amount" } + " " + Planner.money(it.cents, setup.currency) } + ")"
        }
    }
}

/** A day as lines: its schedule, top three, to-dos, notes and trackers (private ones only if [withPrivate]). */
fun dayLines(page: Note?, pages: Map<LocalDate, Note>, schedule: List<Note>, date: LocalDate, setup: PlannerSetup, withPrivate: Boolean, side: String): List<PageLine> = buildList {
    add(PageLine(date.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.UK)), PageLine.Kind.TITLE))
    if (side.isNotEmpty()) add(PageLine(side.replaceFirstChar { it.uppercase() }, PageLine.Kind.SUB))
    if (schedule.isNotEmpty()) {
        add(PageLine("Schedule", PageLine.Kind.HEAD))
        schedule.forEach { n ->
            val r = n.reminder!!
            val t = if (r.allDay) "All day" else Instant.ofEpochMilli(r.dueAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
            add(PageLine("$t  ${n.title.ifBlank { "Untitled" }}", PageLine.Kind.BODY))
        }
    }
    val checks = page?.blocks?.filterIsInstance<Block.Check>().orEmpty()
    val top = Planner.topOf(page)
    if (top.isNotEmpty()) {
        add(PageLine("Top three", PageLine.Kind.HEAD))
        top.mapNotNull { id -> checks.firstOrNull { it.id == id } }.forEach { add(PageLine(it.text, if (it.done) PageLine.Kind.DONE else PageLine.Kind.TODO)) }
    }
    val rest = checks.filter { it.id !in top }
    if (rest.isNotEmpty()) {
        add(PageLine("To-dos", PageLine.Kind.HEAD))
        rest.forEach { add(PageLine(it.text, if (it.done) PageLine.Kind.DONE else PageLine.Kind.TODO)) }
    }
    val notes = page?.blocks?.mapNotNull { (it as? Block.Paragraph)?.text?.takeIf { t -> t.isNotBlank() } }.orEmpty()
    if (notes.isNotEmpty()) { add(PageLine("Notes", PageLine.Kind.HEAD)); notes.forEach { add(PageLine(it, PageLine.Kind.BODY)) } }
    val tracked = setup.trackers.filter { withPrivate || !it.private }.mapNotNull { t -> trackerText(t, page, pages, date, setup)?.let { t.name to it } }
    if (tracked.isNotEmpty()) { add(PageLine("Trackers", PageLine.Kind.HEAD)); tracked.forEach { (n, v) -> add(PageLine("$n: $v", PageLine.Kind.BODY)) } }
}

fun plainText(lines: List<PageLine>): String = lines.joinToString("\n") { l ->
    when (l.kind) {
        PageLine.Kind.HEAD -> "\n" + l.text.uppercase()
        PageLine.Kind.H1, PageLine.Kind.H2 -> "\n" + l.text
        PageLine.Kind.TODO -> "☐ " + l.text
        PageLine.Kind.DONE -> "☑ " + l.text
        PageLine.Kind.QUOTE -> "> " + l.text
        PageLine.Kind.ROW, PageLine.Kind.HEADROW -> l.cells.joinToString(" | ")
        PageLine.Kind.PICTURE -> "[Picture" + (if (l.text.isNotBlank()) ": ${l.text}" else "") + "]"
        else -> l.text
    }
}.trim()

// ---------------------------------------------------------------- sharing

/** Draws [lines] on one page of [paper] in [font], [width] pixels wide, as tall as they need. */
fun renderPage(measurer: TextMeasurer, lines: List<PageLine>, paper: PaperStyle, font: FontFamily, width: Int = 1240): ImageBitmap =
    renderPages(measurer, lines, paper, font, width, null).first()

/**
 * Draws [lines] on pages of [paper] in [font], [width] pixels wide. With [pageHeight], they're split into pages that
 * tall (never through a line); without, one page as tall as they need.
 */
fun renderPages(measurer: TextMeasurer, lines: List<PageLine>, paper: PaperStyle, font: FontFamily, width: Int = 1240, pageHeight: Int? = null): List<ImageBitmap> {
    val margin = 96f
    val inner = (width - 2 * margin).toInt()
    val ink = paper.ink
    val muted = ink.copy(alpha = 0.6f)
    val density = Density(1f)
    fun style(k: PageLine.Kind) = when (k) {
        PageLine.Kind.TITLE -> TextStyle(fontFamily = Fonts.display, fontSize = 56.sp, lineHeight = 66.sp, color = ink)
        PageLine.Kind.SUB -> TextStyle(fontFamily = font, fontSize = 28.sp, color = muted)
        PageLine.Kind.HEAD -> TextStyle(fontFamily = font, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, color = muted)
        PageLine.Kind.H1 -> TextStyle(fontFamily = font, fontSize = 44.sp, lineHeight = 54.sp, fontWeight = FontWeight.Bold, color = ink)
        PageLine.Kind.H2 -> TextStyle(fontFamily = font, fontSize = 38.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold, color = ink)
        PageLine.Kind.QUOTE -> TextStyle(fontFamily = font, fontSize = 34.sp, lineHeight = 46.sp, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = muted)
        PageLine.Kind.DONE -> TextStyle(fontFamily = font, fontSize = 34.sp, lineHeight = 46.sp, color = muted, textDecoration = TextDecoration.LineThrough)
        PageLine.Kind.ROW -> TextStyle(fontFamily = font, fontSize = 28.sp, lineHeight = 38.sp, color = ink)
        PageLine.Kind.HEADROW -> TextStyle(fontFamily = font, fontSize = 28.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, color = ink)
        PageLine.Kind.PICTURE -> TextStyle(fontFamily = font, fontSize = 26.sp, lineHeight = 34.sp, color = muted)
        else -> TextStyle(fontFamily = font, fontSize = 34.sp, lineHeight = 46.sp, color = ink)
    }
    // On ruled paper the text sits on the rules, as in the editor: rules a whole number of pixels apart, every line of
    // text one rule tall (titles and headings two), each baseline on its rule, and everything else taking whole rules.
    val ruled = paper.pattern == "lined" || paper.pattern == "cornell"
    val pitch = 54f
    fun rules(k: PageLine.Kind) = if (k == PageLine.Kind.TITLE || k == PageLine.Kind.H1) 2 else 1
    fun styleFor(k: PageLine.Kind): TextStyle = style(k).let { st ->
        if (!ruled) st else st.copy(lineHeight = (pitch * rules(k)).sp, lineHeightStyle = Ruled.lineStyle)
    }
    /** How far down to draw text so its first baseline sits on the rule [n] rules below where it starts. */
    fun onRule(m: androidx.compose.ui.text.TextLayoutResult, n: Int, fontPx: Float) = if (!ruled) 0f else n * pitch - maxOf(1f, fontPx * 0.05f) - m.firstBaseline
    fun snap(h: Float) = if (!ruled) h else kotlin.math.ceil((h - 2f) / pitch).coerceAtLeast(1f) * pitch
    val maxPic = (pageHeight?.let { it - 2 * margin - 80f } ?: (inner * 1.4f))
    /** One laid-out line: its height and how to draw it at a given top. */
    class Item(val line: PageLine, val height: Float, val draw: androidx.compose.ui.graphics.drawscope.DrawScope.(Float) -> Unit)
    val items = lines.map { l ->
        val st = styleFor(l.kind)
        val fontPx = st.fontSize.value
        when (l.kind) {
            PageLine.Kind.ROW, PageLine.Kind.HEADROW -> {
                val n = l.cells.size.coerceAtLeast(1)
                val colW = inner / n
                val ms = l.cells.map { c -> measurer.measure(c, st, constraints = Constraints(maxWidth = (colW - 24).coerceAtLeast(10)), density = density) }
                val h = if (ruled) snap((ms.maxOfOrNull { it.size.height } ?: 0).toFloat()) else (ms.maxOfOrNull { it.size.height } ?: 0) + 20f
                Item(l, h) { y ->
                    ms.forEachIndexed { i, m -> drawText(m, topLeft = Offset(margin + i * colW + 12f, y + if (ruled) onRule(m, 1, fontPx) else 10f)) }
                    // On ruled paper the rules already part the rows; only the header gets its own line.
                    if (!ruled || l.kind == PageLine.Kind.HEADROW)
                        drawLine(ink.copy(alpha = if (l.kind == PageLine.Kind.HEADROW) 0.6f else 0.18f), Offset(margin, y + h), Offset(margin + colW * n, y + h), if (l.kind == PageLine.Kind.HEADROW) 2.5f else 1.5f)
                }
            }
            PageLine.Kind.PICTURE -> {
                val pic = l.picture!!
                val sc = minOf(inner.toFloat() / pic.width, maxPic / pic.height, 2f)
                val w = (pic.width * sc).toInt().coerceAtLeast(1); val ph = (pic.height * sc).toInt().coerceAtLeast(1)
                val cap = l.text.takeIf { it.isNotBlank() }?.let { measurer.measure(it, st, constraints = Constraints(maxWidth = inner), density = density) }
                // On ruled paper a picture takes whole rules, its caption on the rule below it.
                val picH = if (ruled) snap(ph.toFloat()) else ph.toFloat()
                Item(l, picH + (cap?.let { if (ruled) snap(it.size.height.toFloat()) else it.size.height + 10f } ?: 0f)) { y ->
                    drawImage(pic, srcOffset = androidx.compose.ui.unit.IntOffset.Zero, srcSize = androidx.compose.ui.unit.IntSize(pic.width, pic.height),
                        dstOffset = androidx.compose.ui.unit.IntOffset((margin + (inner - w) / 2f).toInt(), y.toInt()), dstSize = androidx.compose.ui.unit.IntSize(w, ph))
                    cap?.let { drawText(it, topLeft = Offset(margin, if (ruled) y + picH + onRule(it, 1, fontPx) else y + ph + 10f)) }
                }
            }
            else -> {
                val box = l.kind == PageLine.Kind.TODO || l.kind == PageLine.Kind.DONE
                val quote = l.kind == PageLine.Kind.QUOTE
                val text = if (l.kind == PageLine.Kind.HEAD) l.text.uppercase() else l.text
                val indent = if (box) 60 else if (quote) 36 else 0
                val m = measurer.measure(text, st, constraints = Constraints(maxWidth = inner - indent), density = density)
                val sh = onRule(m, rules(l.kind), fontPx)
                Item(l, snap(m.size.height.toFloat())) { y0 ->
                    val y = y0 + sh
                    if (box) {
                        // On ruled paper the box rests on the line, like the text beside it.
                        val s = 30f; val top = if (ruled) y + m.firstBaseline - s + 1f else y + (m.firstBaseline - s) / 2f + 2f
                        drawRoundRect(if (l.kind == PageLine.Kind.DONE) muted else ink, Offset(margin, top), Size(s, s), androidx.compose.ui.geometry.CornerRadius(6f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
                        if (l.kind == PageLine.Kind.DONE) drawLine(muted, Offset(margin + 7f, top + 15f), Offset(margin + 13f, top + 22f), 3f).also { drawLine(muted, Offset(margin + 13f, top + 22f), Offset(margin + 24f, top + 8f), 3f) }
                    }
                    if (quote) drawLine(muted, Offset(margin + 6f, y + 4f), Offset(margin + 6f, y + m.size.height - 4f), 4f)
                    drawText(m, topLeft = Offset(margin + indent, y))
                }
            }
        }
    }
    fun gap(k: PageLine.Kind) = if (ruled) when (k) {
        // Whole rules: a blank line before headings, pictures and tables.
        PageLine.Kind.HEAD, PageLine.Kind.H1, PageLine.Kind.H2, PageLine.Kind.PICTURE, PageLine.Kind.HEADROW -> pitch; else -> 0f
    } else when (k) {
        PageLine.Kind.HEAD -> 44f; PageLine.Kind.H1 -> 40f; PageLine.Kind.H2 -> 30f; PageLine.Kind.TITLE -> 0f
        PageLine.Kind.PICTURE, PageLine.Kind.QUOTE -> 24f; PageLine.Kind.ROW -> 0f; PageLine.Kind.HEADROW -> 20f; else -> 10f
    }
    // Where writing starts: on ruled paper, on the rule grid.
    val start = if (ruled) pitch * 2 else margin
    // Split into pages: a line that doesn't fit goes to the next page, never cut through.
    val pages = mutableListOf(mutableListOf<Pair<Item, Float>>())
    var y = start
    for (it in items) {
        val g = if (pages.last().isEmpty()) 0f else gap(it.line.kind)
        if (pageHeight != null && pages.last().isNotEmpty() && y + g + it.height > pageHeight - margin) { pages += mutableListOf<Pair<Item, Float>>(); y = start }
        else y += g
        pages.last() += it to y
        y += it.height
    }
    val mark = measurer.measure("Write", TextStyle(fontFamily = Fonts.display, fontSize = 22.sp, color = muted), density = density)
    return pages.mapIndexed { i, page ->
        val bottom = page.lastOrNull()?.let { (it2, top) -> top + it2.height } ?: margin
        val height = pageHeight ?: (bottom + margin + 40).toInt().coerceAtLeast((width * 1.2f).toInt())
        val bmp = ImageBitmap(width, height)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(bmp), Size(width.toFloat(), height.toFloat())) {
            if (ruled) drawSheet(paper, pitch, top = start, marginX = margin - 20f) else drawRect(paper.page)
            page.forEach { (item, top) -> item.draw(this, top) }
            if (pages.size > 1) drawText(measurer.measure("${i + 1} / ${pages.size}", TextStyle(fontFamily = font, fontSize = 22.sp, color = muted), density = density),
                topLeft = Offset(margin, height - margin / 2f - 24f))
            drawText(mark, topLeft = Offset(width - margin - 70f, height - margin / 2f - 24f))
        }
        bmp
    }
}

/** The paper a share starts on: the notebook's own if it's offered (a ruled notebook shares ruled), else Ivory. */
fun sharePaperFor(book: Notebook?): String = PaperStyles.of(book).key.takeIf { k -> sharePapers().any { it.key == k } } ?: "ivory"

/** The papers offered for sharing: the plain ones, the ruled ones and a few coloured. */
private fun sharePapers() = PaperStyles.all.filter { it.pattern == "plain" || it.key in setOf("lined", "college", "kraft", "midnight", "sage", "slate") }.distinctBy { it.key }

private fun ImageBitmap.argb(): Argb { val px = IntArray(width * height); readPixels(px); return Argb(width, height, px) }

/**
 * Share a planner page: a live preview, Write's papers and fonts, as an image, a PDF or plain text, saved to your
 * device (or, on Android, passed to an app you pick). Write never uploads it. Private trackers stay out unless included.
 */
@Composable
fun ShareSheet(title: String, fileStem: String, build: (withPrivate: Boolean) -> List<PageLine>, hasPrivate: Boolean, onClose: () -> Unit, startPaper: String = "ivory", startFont: String = "figtree") {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer()
    var format by remember { mutableStateOf("image") }
    var paperKey by remember { mutableStateOf(startPaper) }
    var fontKey by remember { mutableStateOf(startFont) }
    var withPrivate by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    // Built away from the screen's thread: a note's pictures are decoded here.
    val lines by produceState<List<PageLine>?>(null, withPrivate) { value = withContext(Dispatchers.Default) { build(withPrivate) } }
    val paper = PaperStyles.of(paperKey)
    val preview by produceState<ImageBitmap?>(null, lines, paperKey, fontKey) {
        value = lines?.let { l -> withContext(Dispatchers.Default) { renderPage(measurer, l, paper, NoteFonts.family(fontKey), 620) } }
    }
    platform.BackHandler(true, onClose)
    fun bytes(): Pair<ByteArray, String>? { val lines = lines ?: return null; return when (format) {
        "text" -> plainText(lines).toByteArray(Charsets.UTF_8) to "text/plain"
        else -> {
            if (format == "pdf") {
                // A4 pages, split between lines.
                val pages = renderPages(measurer, lines, paper, NoteFonts.family(fontKey), 1240, 1754).map { it.argb() }
                pages.map { a -> platform.encodeJpeg(a, 92)?.let { Pdf.Page(it, a.width, a.height) } }.takeIf { ps -> ps.all { it != null } }
                    ?.let { ps -> Pdf.ofJpegs(ps.filterNotNull()) to "application/pdf" }
            } else platform.encodePng(renderPage(measurer, lines, paper, NoteFonts.family(fontKey)).argb())?.let { it to "image/png" }
        }
    } }
    val ext = when (format) { "pdf" -> "pdf"; "text" -> "txt"; else -> "png" }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(indication = null, interactionSource = null, onClick = onClose), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(12.dp).widthIn(max = 560.dp).heightIn(max = 860.dp).clip(RoundedCornerShape(18.dp)).background(p.bg).border(1.dp, p.line, RoundedCornerShape(18.dp))
            .clickable(indication = null, interactionSource = null) {}.padding(16.dp).testTag("share-sheet")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = Type.h2, color = p.fg, modifier = Modifier.weight(1f))
                IconButton(Icons.close, "Close", size = 34.dp, onClick = onClose)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 340.dp).clip(RoundedCornerShape(10.dp)).background(p.s1).verticalScroll(rememberScrollState()).padding(10.dp).testTag("share-preview"),
                    contentAlignment = Alignment.TopCenter) {
                    val l = lines; val pv = preview
                    if (l == null || (format != "text" && pv == null)) Text("Getting it ready…", style = Type.small, color = p.muted, modifier = Modifier.padding(20.dp))
                    else if (format == "text") Text(plainText(l), style = Type.small, color = p.fg, modifier = Modifier.fillMaxWidth())
                    else Image(pv!!, "Preview", Modifier.widthIn(max = 260.dp).aspectRatio(pv.width.toFloat() / pv.height).clip(RoundedCornerShape(4.dp)))
                }
                SectionLabel("As")
                Segmented(listOf("image" to "Image", "pdf" to "PDF", "text" to "Text"), format, Modifier.fillMaxWidth(), fill = true) { format = it }
                if (format != "text") {
                    SectionLabel("Paper")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        sharePapers().forEach { ps ->
                            Chip(ps.label, paperKey == ps.key, color = ps.page) { paperKey = ps.key }
                        }
                    }
                    SectionLabel("Font")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NoteFonts.all.filter { it.key !in setOf("kaishu", "roboto") }.forEach { f -> Chip(f.label, fontKey == f.key) { fontKey = f.key } }
                    }
                }
                if (hasPrivate) Row(Modifier.padding(top = 12.dp).clip(RoundedCornerShape(8.dp)).clickable { withPrivate = !withPrivate }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(withPrivate, "Include private trackers") { withPrivate = it }
                    Spacer(Modifier.width(8.dp))
                    Text("Include private trackers (medication, cycle, spending…)", style = Type.small, color = p.fg)
                }
                msg?.let { Text(it, style = Type.small, color = p.muted, modifier = Modifier.padding(top = 8.dp).testTag("share-msg")) }
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Save", icon = Icons.download, modifier = Modifier.testTag("share-save")) {
                    scope.launch {
                        val b = withContext(Dispatchers.Default) { bytes() } ?: run { msg = "Couldn't make the file."; return@launch }
                        val ok = runCatching { platform.save("$fileStem.$ext", b.second) { it.write(b.first) } }.getOrDefault(false)
                        msg = if (ok) "Saved. Write didn't upload it anywhere." else "Not saved."
                    }
                }
                if (platform.canShareFiles) SecondaryButton("Send to an app", icon = Icons.share) {
                    scope.launch {
                        val b = withContext(Dispatchers.Default) { bytes() } ?: return@launch
                        if (!platform.shareFile("$fileStem.$ext", b.second, b.first)) msg = "No app to send it to."
                    }
                }
                if (format == "text") SecondaryButton("Copy") { lines?.let { platform.copyText(plainText(it)); msg = "Copied." } }
            }
        }
    }
}

// ---------------------------------------------------------------- scanning into the planner

private sealed interface ScanResult {
    data class Receipt(val r: FoundReceipt) : ScanResult
    data class Bill(val b: FoundBill) : ScanResult
    data class Todos(val l: FoundList) : ScanResult
    data class Text(val text: String, val unsure: Boolean) : ScanResult
}

/**
 * The planner's scan button: a photo of a receipt goes into Spending, a bill into Bills due with a reminder two days
 * before, a list into to-dos and anything else into the day's notes. It's read on this device; the photo isn't kept.
 */
@Composable
fun PlannerScanSheet(state: AppState, planner: Planner, bookId: String, date: LocalDate, setup: PlannerSetup, side: String, onClose: () -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val repo = state.session?.notes ?: return
    var camera by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ScanResult?>(null) }
    var kind by remember { mutableStateOf("") }
    // Editable fields, filled from what was read.
    var what by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Shopping") }
    var day by remember { mutableStateOf(date) }
    val items = remember { mutableStateListOf<Pair<String, Boolean>>() }
    var text by remember { mutableStateOf("") }
    /** The currency the receipt or bill was in, if it said. */
    var found by remember { mutableStateOf<String?>(null) }
    platform.BackHandler(true, onClose)

    fun read(bytes: ByteArray) {
        val ocr = platform.ocr ?: run { error = "Text recognition isn't available on this device."; return }
        busy = true; error = null
        scope.launch {
            val lines: List<TextLine> = withContext(Dispatchers.Default) {
                runCatching { platform.pixels(bytes)?.let { px -> ocr.readLines(px).also { px.px.fill(0) } } }.getOrNull().orEmpty()
            }
            busy = false
            if (lines.isEmpty()) { error = "No text found in that picture."; return@launch }
            val today = LocalDate.now()
            val r: ScanResult = PlannerScan.bill(lines, today)?.let { ScanResult.Bill(it) }
                ?: PlannerScan.list(lines)?.let { ScanResult.Todos(it) }
                ?: PlannerScan.receipt(lines, today)?.let { ScanResult.Receipt(it) }
                ?: ScanResult.Text(Layout.rows(lines).joinToString("\n") { row -> row.joinToString(" ") { it.text.trim() } }, lines.any { it.confidence < 0.6f })
            result = r
            when (r) {
                is ScanResult.Receipt -> { found = r.r.currency; kind = "spend"; what = r.r.shop; amount = "%d.%02d".format(r.r.cents / 100, r.r.cents % 100); category = r.r.category; day = r.r.date?.takeIf { !it.isAfter(today) } ?: date }
                is ScanResult.Bill -> { found = r.b.currency; kind = "bill"; what = r.b.payee; amount = r.b.cents?.let { "%d.%02d".format(it / 100, it % 100) }.orEmpty(); day = r.b.due }
                is ScanResult.Todos -> { kind = "todos"; items.clear(); r.l.items.forEachIndexed { i, s -> items += s to (i in r.l.unsure) } }
                is ScanResult.Text -> { kind = "note"; text = r.text }
            }
            if (kind != "note") text = Layout.rows(lines).joinToString("\n") { row -> row.joinToString(" ") { it.text.trim() } }
            if (kind != "todos" && items.isEmpty()) text.lines().filter { it.isNotBlank() }.take(30).forEach { items += it.trim() to false }
        }
    }

    fun save() {
        val currency = setup.currency
        when (kind) {
            "spend" -> {
                val cents = Planner.parseMoney(amount) ?: run { error = "Type the amount, like 14.20."; return }
                var next = setup
                if (next.trackers.none { it.id == "spend" }) TrackerCatalogue.all["spend"]?.let { next = next.copy(trackers = next.trackers + it) }
                // The first amount ever recorded sets the planner's currency to the receipt's.
                val f = found
                if (f != null && f != next.currency && planner.pages(bookId).values.none { it.day?.money?.isNotEmpty() == true }) next = next.copy(currency = f)
                if (next != setup) planner.saveSetup(bookId, next)
                planner.addMoney(bookId, day, "spend", what.ifBlank { "Receipt" }, cents, category, scanned = true)
                state.pendingNotice = "Added ${Planner.money(cents, next.currency)} to Spending on ${day.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK))}."
            }
            "bill" -> {
                val cents = Planner.parseMoney(amount)
                val title = "Pay ${what.ifBlank { "the bill" }}" + (cents?.let { " (${Planner.money(it, currency)})" } ?: "")
                val due = day.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val n = repo.create(title = title)
                repo.update(n.copy(reminder = Reminder.of(due, listOf(0, 2880), allDay = true, kind = "event").copy(icon = "bill"), reminderOnly = true, side = side))
                planner.addTodo(bookId, day, title)
                if (setup.trackers.none { it.id == "bills" }) TrackerCatalogue.all["bills"]?.let { planner.saveSetup(bookId, setup.copy(trackers = setup.trackers + it.copy(options = emptyList()))) }
                state.refreshReminders()
                state.pendingNotice = "Bill due ${day.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK))}: a to-do that day, and reminders two days before and on the day."
            }
            "todos" -> { items.filter { it.first.isNotBlank() }.forEach { (t, u) -> planner.addTodo(bookId, date, t, unsure = u) }; state.pendingNotice = "Added ${items.size} to-dos." }
            else -> { planner.addNote(bookId, date, text); state.pendingNotice = "Added to the day's notes." }
        }
        onClose()
    }

    if (camera) {
        platform.DocumentCamera(autoCapture = state.securePrefs.scanAutoCapture, onAutoCapture = { v -> state.updateSecure { it.copy(scanAutoCapture = v) } },
            onPhoto = { b -> camera = false; read(b) }, onCancel = { camera = false })
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(indication = null, interactionSource = null, onClick = onClose), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(12.dp).widthIn(max = 520.dp).heightIn(max = 820.dp).clip(RoundedCornerShape(18.dp)).background(p.bg).border(1.dp, p.line, RoundedCornerShape(18.dp))
            .clickable(indication = null, interactionSource = null) {}.padding(16.dp).testTag("plan-scan")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Scan into the planner", style = Type.h2, color = p.fg, modifier = Modifier.weight(1f))
                IconButton(Icons.close, "Close", size = 34.dp, onClick = onClose)
            }
            Text("Read on this device; the photo isn't kept.", style = Type.small, color = p.muted)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 10.dp)) {
                if (result == null) {
                    Text("A receipt goes into Spending, a bill into Bills due with a reminder, a list into to-dos, anything else into the day's notes.", style = Type.body, color = p.fg)
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (platform.canScanDocuments) PrimaryButton("Take a photo", icon = Icons.camera) { camera = true }
                        SecondaryButton("Choose a picture", icon = Icons.image, modifier = Modifier.testTag("plan-scan-pick")) {
                            scope.launch {
                                val f = runCatching { platform.pick(PickKind.IMAGE) }.getOrNull() ?: return@launch
                                read(withContext(Dispatchers.IO) { Pictures.readLimited(f.open(), Pictures.MAX_FILE) })
                            }
                        }
                    }
                    if (busy) Text("Reading…", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 10.dp))
                } else {
                    Segmented(listOf("spend" to "Spending", "bill" to "Bill", "todos" to "To-dos", "note" to "Note"), kind, Modifier.fillMaxWidth().testTag("plan-scan-kind"), fill = true) {
                        kind = it
                        if (it == "todos" && items.isEmpty()) text.lines().filter { l -> l.isNotBlank() }.forEach { l -> items += l.trim() to false }
                    }
                    Spacer(Modifier.height(10.dp))
                    when (kind) {
                        "spend", "bill" -> {
                            LabeledField(if (kind == "bill") "Who to pay" else "Shop", what, { what = it.take(80) }, modifier = Modifier.testTag("scan-what"))
                            LabeledField("Amount (${(found ?: setup.currency).trim()})", amount, { amount = it.take(12) }, modifier = Modifier.testTag("scan-amount"))
                            found?.takeIf { it != setup.currency }?.let { f ->
                                Text("This is in ${f.trim()}; the planner counts in ${setup.currency.trim()}" + " (change it in Edit trackers). It's added as written.", style = Type.small, color = p.muted)
                            }
                            Text(if (kind == "bill") "Due" else "Date", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(Icons.chevronLeft, "Day before", size = 30.dp) { day = day.minusDays(1) }
                                Text(day.format(DateTimeFormatter.ofPattern("EEE d MMMM yyyy", Locale.UK)), style = Type.body, color = p.fg, modifier = Modifier.testTag("scan-day"))
                                IconButton(Icons.chevronRight, "Day after", size = 30.dp) { day = day.plusDays(1) }
                            }
                            if (kind == "spend") {
                                Text("Category", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("Groceries", "Eating out", "Transport", "Health", "Home", "Clothes", "Bills", "Shopping").forEach { c -> Chip(c, category == c) { category = c } }
                                }
                            }
                        }
                        "todos" -> items.forEachIndexed { i, (t, unsure) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                                Box(Modifier.weight(1f)) { Field(t, { v -> items[i] = v to unsure }, "To-do", style = if (unsure) Type.body.copy(textDecoration = TextDecoration.Underline) else Type.body) }
                                IconButton(Icons.close, "Remove", size = 30.dp) { items.removeAt(i) }
                            }
                        }
                        else -> Field(text, { text = it.take(20_000) }, "Text", singleLine = false)
                    }
                    if (kind == "todos" && items.any { it.second }) Text("Underlined: the reader wasn't sure of those words. Check them.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                }
                error?.let { Text(it, style = Type.small, color = p.warn, modifier = Modifier.padding(top = 8.dp)) }
            }
            if (result != null) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Add", modifier = Modifier.testTag("plan-scan-add")) { save() }
                SecondaryButton("Scan another") { result = null; items.clear(); text = ""; error = null }
            }
        }
    }
}

// ---------------------------------------------------------------- widget

/** What the home-screen widget shows: today's events and to-dos, and the water so far. Never private trackers. */
class WidgetDay(val title: String, val rows: List<WidgetRow>,
    /** When the widget goes back to "locked" by itself if Write hasn't refreshed it (e.g. the system closed Write). */
    val until: Long = 0) {
    /** The rows as plain lines (for a widget that can't show a list). */
    val lines: List<String> get() = rows.map { r -> if (r.heading) r.text.uppercase() else listOf(r.time, r.text).filter { it.isNotEmpty() }.joinToString("  ") }
}

/** One row of the widget: a heading ("Work"), or an item with its time, its colour (notebook or side) and whether it's a to-do. */
class WidgetRow(val text: String, val time: String = "", val color: Int = 0, val heading: Boolean = false, val todo: Boolean = false)

/** One side's day for the widget: its name when work and personal are apart (else null), its page, schedule and trackers. */
class WidgetSide(val name: String?, val page: Note?, val schedule: List<Note>, val setup: PlannerSetup, val books: Map<String, app.write.core.model.Notebook>)

private val sideColour = mapOf("Work" to 0xFF2F5FD0.toInt(), "Personal" to 0xFF3FA37C.toInt())

fun widgetDay(sides: List<WidgetSide>, date: LocalDate, accent: Int, until: Long = 0): WidgetDay {
    val rows = buildList {
        for (sd in sides) {
            val base = sd.name?.let { sideColour[it] } ?: accent
            if (sd.name != null) add(WidgetRow(sd.name, heading = true, color = base))
            val before = size
            sd.schedule.forEach { n ->
                val r = n.reminder!!
                val c = sd.books[n.notebookId]?.let { Pour.accentOf(it).toArgb() } ?: base
                add(WidgetRow(n.title.ifBlank { "Untitled" }, if (r.allDay) "All day" else Instant.ofEpochMilli(r.dueAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")), c))
            }
            val checks = sd.page?.blocks?.filterIsInstance<Block.Check>().orEmpty()
            val top = Planner.topOf(sd.page)
            (checks.filter { it.id in top } + checks.filter { it.id !in top }).filter { !it.done }.forEach { add(WidgetRow(it.text, color = base, todo = true)) }
            val water = sd.setup.trackers.firstOrNull { it.kind == TrackerKind.WATER && !it.private }?.let { t -> sd.page?.day?.values?.get(t.id)?.toIntOrNull() }
            if (water != null) add(WidgetRow("Water %.2f of %.1f L".format(water / 1000.0, sd.setup.waterGoal / 1000.0).replace(".00 ", " "), color = 0xFF4F9AD8.toInt()))
            if (size == before) add(WidgetRow("Nothing planned.", color = base))
        }
    }
    return WidgetDay(date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)), rows, until)
}

/** The old single-side form, kept for callers that have one planner. */
fun widgetDay(page: Note?, schedule: List<Note>, setup: PlannerSetup, date: LocalDate, until: Long = 0): WidgetDay =
    widgetDay(listOf(WidgetSide(null, page, schedule, setup, emptyMap())), date, 0xFF9DB8F2.toInt(), until)

/**
 * Share a note: the same sheet as a planner page (image, PDF or text, on Write's papers and fonts), with its pictures,
 * tables and checklists. Saved to the device or, on Android, passed to an app you pick; Write never uploads it.
 */
@Composable
fun NoteShareSheet(repo: NoteRepository, note: Note, book: Notebook?, onClose: () -> Unit) {
    val platform = LocalPlatform.current
    val stem = note.title.ifBlank { "Note" }.replace(Regex("[\\\\/:*?\"<>|]"), " ").take(80)
    // Over everything, wherever it's opened from (the note's menu or the list).
    androidx.compose.ui.window.Popup(onDismissRequest = onClose, properties = androidx.compose.ui.window.PopupProperties(focusable = true)) {
        ShareSheet("Share “${note.title.ifBlank { "Untitled" }.take(40)}”", stem,
            build = { _ -> noteLines(note) { blob -> try { repo.getBlob(blob)?.let { platform.decodeImage(it) } } catch (_: Exception) { null } } },
            hasPrivate = false, onClose = onClose, startPaper = sharePaperFor(book))
    }
}
