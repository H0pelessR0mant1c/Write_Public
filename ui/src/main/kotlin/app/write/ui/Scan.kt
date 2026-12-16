package app.write.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.write.core.crypto.Rng
import app.write.core.model.Block
import app.write.core.model.ParaStyle
import app.write.core.model.Reminder
import app.write.core.model.Span
import app.write.core.model.SpanStyle as Mark
import app.write.core.notes.NoteRepository
import app.write.core.scan.Events
import app.write.core.scan.FoundEvent
import app.write.core.scan.Layout
import app.write.core.scan.Logins
import app.write.core.scan.Reading
import app.write.core.scan.TextLine
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What goes into the note from one page. */
enum class PageKeep { BOTH, TEXT, PICTURE, CROP }

/**
 * One scanned page: the stored picture, its preview, the pieces of text read from it (with where they are) and what
 * the review decided: whether to keep the page, what to keep of it, which pieces of text to leave out.
 */
class ScanPage(
    val picture: Compressed, val bitmap: ImageBitmap?, val lines: List<TextLine>, private val plain: String,
    val advice: PictureAdvice?, val sharpness: Float, fromCamera: Boolean,
) {
    var keep by mutableStateOf(true)
    var mode by mutableStateOf(when { advice?.kind == PictureAdvice.Kind.CODE -> PageKeep.CROP; advice != null || fromCamera -> PageKeep.BOTH; else -> PageKeep.TEXT })
    val skipped = mutableStateListOf<Int>()
    var showRepeats by mutableStateOf(false)

    /** The page's text laid out (transcript, thread or plain), without the pieces left out. */
    val reading: Reading get() {
        if (lines.isEmpty()) return Reading.Plain(plain.lines())
        val kept = lines.filterIndexed { i, _ -> i !in skipped }
        val r = Layout.read(kept)
        return if (showRepeats && r is Reading.Plain) Reading.Plain(Layout.rows(kept).map { row -> row.joinToString(" ") { it.text.trim() } }) else r
    }
    val text: String get() = reading.text()
    /** Everything read, for search inside the picture block. */
    val allText: String get() = if (lines.isEmpty()) plain else Layout.read(lines).text()
}

/** A photo waiting for its corners to be checked before it's flattened. */
private class Pending(val picture: Compressed, val pixels: Argb, val bitmap: ImageBitmap?, val found: Boolean, var quad: Quad, val fromCamera: Boolean)

/**
 * Scan text from photos or pictures: pages are photographed with Write's own camera (or picked), their corners found
 * and adjusted, flattened, and read on this device (no server is ever contacted). Several pages can go into one note.
 */
@Composable
fun ScanScreen(state: AppState, repo: NoteRepository, bookId: String?, onClose: () -> Unit, onNote: (String) -> Unit, startWithCamera: Boolean = false,
               saveLogin: ((app.write.core.vault.VaultItem) -> Unit)? = null) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val pages = remember { mutableStateListOf<ScanPage>() }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var camera by remember { mutableStateOf(startWithCamera && platform.canScanDocuments) }
    /** The text as typed over in the review, or null while it simply follows the pages and choices. */
    var edited by remember { mutableStateOf<String?>(null) }
    val text = edited ?: joined(pages)
    var choosing by remember { mutableStateOf<ScanPage?>(null) }
    val now = remember { ZonedDateTime.now() }
    val event = remember(pages.size, pages.map { it.skipped.size to it.keep }) { if (state.securePrefs.scanEvents) pages.filter { it.keep }.firstNotNullOfOrNull { Events.find(it.lines, now) } else null }
    var remindEarly by remember(event) { mutableStateOf(true) }
    var remindLate by remember(event) { mutableStateOf(true) }
    val login = remember(pages.size) { pages.firstNotNullOfOrNull { Logins.find(it.lines) } }
    var loginSaved by remember(login) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    val ocr = platform.ocr
    platform.BackHandler(!camera) { if (choosing != null) choosing = null else if (pending != null) pending = null else onClose() }

    /** A new photo or picture: compressed (upright, no metadata), then its page outline looked for. */
    fun arrived(bytes: ByteArray, fromCamera: Boolean) = scope.launch {
        busy = true; error = null
        try {
            val c = withContext(Dispatchers.Default) { platform.compressImage(bytes) }
            val px = withContext(Dispatchers.Default) { platform.pixels(c.bytes) }
            val bmp = withContext(Dispatchers.Default) { platform.decodeImage(c.bytes) }
            if (px == null) { addPage(platform, c, bmp, pages, ocr, fromCamera) { error = it }; edited = null; return@launch }
            val q = withContext(Dispatchers.Default) { DocumentScan.detect(px) }
            pending = Pending(c, px, bmp, q != null, q ?: Quad.WHOLE, fromCamera)
        } catch (e: ImageRejected) { error = e.message } catch (_: Exception) { error = "That picture couldn't be opened." }
        finally { busy = false }
    }

    fun pick() = scope.launch {
        val f = platform.pick(PickKind.IMAGE) ?: return@launch
        val bytes = try { withContext(Dispatchers.Default) { Pictures.readLimited(f.open(), Pictures.MAX_FILE) } } catch (_: TooLarge) { error = "That file is over 60 MB."; return@launch }
        arrived(bytes, fromCamera = false)
    }

    /** Flattens the pending photo to its corners (or keeps it whole), reads its text and adds it as a page. */
    fun usePending(flatten: Boolean) = scope.launch {
        val pd = pending ?: return@launch
        busy = true; error = null
        try {
            val picture = if (!flatten) pd.picture else withContext(Dispatchers.Default) {
                val flat = DocumentScan.warp(pd.pixels, pd.quad, maxSide = Pictures.LONG_SIDE)
                val jpeg = platform.encodeJpeg(flat) ?: return@withContext pd.picture
                Compressed(jpeg, flat.width, flat.height, "image/jpeg", pd.picture.before, jpeg.size.toLong())
            }
            val bmp = if (picture === pd.picture) pd.bitmap else withContext(Dispatchers.Default) { platform.decodeImage(picture.bytes) }
            pending = null
            addPage(platform, picture, bmp, pages, ocr, pd.fromCamera || flatten) { error = it }
            edited = null; copied = false
        } finally { busy = false }
    }

    fun keep(withText: Boolean) = scope.launch {
        val kept = pages.filter { it.keep }
        if (kept.isEmpty()) return@launch
        busy = true
        try {
            val blocks = ArrayList<Block>()
            for (pg in kept) {
                val mode = if (withText) pg.mode else PageKeep.PICTURE
                if (mode == PageKeep.BOTH || mode == PageKeep.PICTURE)
                    blocks += Block.Image(Rng.id(), repo.putBlob(pg.picture.bytes), pg.picture.width, pg.picture.height, text = pg.allText.trim())
                if (mode == PageKeep.CROP) {
                    val crop = withContext(Dispatchers.Default) { pg.advice?.crop?.let { q -> platform.pixels(pg.picture.bytes)?.let { DocumentScan.warp(it, q, maxSide = Pictures.LONG_SIDE) } }?.let { a -> platform.encodeJpeg(a)?.let { it to a } } }
                    if (crop != null) blocks += Block.Image(Rng.id(), repo.putBlob(crop.first), crop.second.width, crop.second.height,
                        caption = pg.advice?.code?.let { "Code: $it" } ?: "", text = pg.allText.trim())
                    else blocks += Block.Image(Rng.id(), repo.putBlob(pg.picture.bytes), pg.picture.width, pg.picture.height, text = pg.allText.trim())
                }
            }
            if (withText && text.isNotBlank()) blocks += paragraphs(text, speakerColours(kept))
            val title = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(80) ?: if (kept.size > 1) "Scan, ${kept.size} pages" else "Scan"
            var n = repo.create(title = title, blocks = blocks, notebookId = bookId?.takeIf { repo.notebooks.value.containsKey(it) })
            val ev = event
            if (ev != null && (remindEarly || remindLate)) {
                val times = ev.reminders(ZonedDateTime.now()).map { it.toInstant().toEpochMilli() }
                val early = times.getOrNull(0)?.takeIf { remindEarly && times.size == 2 }
                val late = times.lastOrNull()?.takeIf { remindLate } ?: early
                if (late != null) {
                    n = n.copy(reminder = Reminder(late, also = listOfNotNull(early?.takeIf { it != late })))
                    repo.update(n)
                    state.refreshReminders()
                }
            }
            onNote(n.id)
        } finally { busy = false }
    }

    if (camera) {
        platform.DocumentCamera(
            autoCapture = state.securePrefs.scanAutoCapture,
            onAutoCapture = { v -> state.updateSecure { it.copy(scanAutoCapture = v) } },
            onPhoto = { bytes -> camera = false; arrived(bytes, fromCamera = true) },
            onCancel = { camera = false; if (pages.isEmpty() && pending == null && startWithCamera) onClose() },
        )
        return
    }

    choosing?.let { pg ->
        Column(Modifier.fillMaxSize().background(p.bg)) {
            Header("Choose the text to keep", Modifier.padding(horizontal = 8.dp), onBack = { choosing = null; edited = null }) { Tag("On this device", icon = Icons.shield, color = p.ok) }
            LinePicker(pg, Modifier.weight(1f).padding(horizontal = 16.dp))
        }
        return
    }

    Column(Modifier.fillMaxSize().background(p.bg)) {
        Header(if (pending != null) "Adjust the corners" else "Scan text", Modifier.padding(horizontal = 8.dp),
            onBack = { if (pending != null) pending = null else onClose() }) { Tag("On this device", icon = Icons.shield, color = p.ok) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val pd = pending
            when {
                pd != null -> {
                    Text(if (pd.found) "Write found the page. Drag the corners if they're off, then use it." else "No page edge stood out. Drag the corners to the page's corners.",
                        style = Type.small, color = p.muted)
                    CornerEditor(pd)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(if (busy) "Straightening…" else "Use this page", enabled = !busy, icon = Icons.crop) { usePending(true) }
                        Pill("Keep the whole photo", enabled = !busy, icon = Icons.image) { usePending(false) }
                        Pill("Retake", enabled = !busy, icon = Icons.undo) { pending = null; if (platform.canScanDocuments) camera = true }
                    }
                }
                pages.isEmpty() -> Column(Modifier.fillMaxWidth().heightIn(min = 260.dp).clip(RoundedCornerShape(16.dp)).background(p.s1).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.scan, p.muted, 40.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("Photograph a page, a receipt or a whiteboard, or pick a picture.", style = Type.body, color = p.fg)
                    Text("The text is read on this device. Photos stay inside Write: they're never saved to the gallery, and location data is removed.",
                        style = Type.small, color = p.muted)
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (platform.canScanDocuments) PrimaryButton("Take a photo", enabled = !busy, icon = Icons.camera) { camera = true }
                        if (platform.canScanDocuments) Pill(if (busy) "Reading…" else "Choose a picture", enabled = !busy, icon = Icons.image) { pick() }
                        else PrimaryButton(if (busy) "Reading…" else "Choose a picture", enabled = !busy, icon = Icons.image) { pick() }
                    }
                }
                else -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pages.forEachIndexed { i, pg ->
                            Box {
                                pg.bitmap?.let { Image(it, "Page ${i + 1}", contentScale = ContentScale.Fit, modifier = Modifier.heightIn(max = 260.dp).widthIn(max = 220.dp).clip(RoundedCornerShape(10.dp))) }
                                    ?: Box(Modifier.size(160.dp, 220.dp).clip(RoundedCornerShape(10.dp)).background(p.s1))
                                Tag("${i + 1}", modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
                                Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                                    IconButton(Icons.close, "Remove page ${i + 1}", size = 30.dp, filled = true) { pages.removeAt(i); edited = null }
                                }
                            }
                        }
                    }
                    if (busy) Tag("Reading text…", icon = Icons.scan)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (platform.canScanDocuments) Pill("Add a page", icon = Icons.camera, enabled = !busy) { camera = true }
                        Pill(if (platform.canScanDocuments) "Add a picture" else "Add a page", icon = Icons.image, enabled = !busy) { pick() }
                    }
                }
            }
            error?.let { Text(it, style = Type.small, color = p.warn) }
            if (pd == null && pages.isNotEmpty() && !busy) {
                ReviewPages(pages) { choosing = it; edited = null }
                event?.let { ev -> EventCard(ev, remindEarly, remindLate, { remindEarly = it }, { remindLate = it }) }
                login?.let { l -> if (saveLogin != null) LoginCard(l, saved = loginSaved) { saveLogin(l.toItem()); loginSaved = true } }
                SectionLabel("Text found")
                BasicTextField(text, { edited = it; copied = false }, textStyle = Type.mono.copy(color = p.fg, fontSize = 14.sp), cursorBrush = SolidColor(p.accent),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).clip(RoundedCornerShape(12.dp)).background(p.s1).padding(12.dp).testTag("scan-text"))
                Text(if (edited != null) "Edited by you. Changing the choices above starts again from what was read." else "Check it over: recognition can misread smudged or handwritten text.", style = Type.small, color = p.muted)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(if (copied) "Copied" else "Copy", icon = Icons.copy, enabled = text.isNotBlank()) { platform.copyText(text); copied = true }
                    Pill("Add to note", on = true, icon = Icons.plus, enabled = pages.any { it.keep }) { keep(true) }
                    Pill(if (pages.size > 1) "Pictures only" else "Picture only", icon = Icons.image, enabled = pages.any { it.keep }) { keep(false) }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun joined(pages: List<ScanPage>) = pages.filter { it.keep && it.mode != PageKeep.PICTURE }.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n").take(50_000)

/** Speakers' colours from the transcripts among [pages], for colouring their names in the note. */
private fun speakerColours(pages: List<ScanPage>): Map<String, Long> = pages.mapNotNull { it.reading as? Reading.Conversation }
    .flatMap { it.messages }.mapNotNull { m -> m.speaker?.let { s -> m.colour?.let { s to it } } }.toMap()

/**
 * The text as paragraphs (blank lines between them). Lines of a transcript ("Name: line") become one paragraph each,
 * with the name in bold and, where the picture gave one, in the speaker's colour.
 */
internal fun paragraphs(text: String, colours: Map<String, Long>): List<Block> = text.trim().split(Regex("\n{2,}")).flatMap { para ->
    val lines = para.lines()
    val speakerLine = Regex("^([^:\\n]{1,40}): ")
    if (colours.isNotEmpty() && lines.count { l -> speakerLine.find(l)?.groupValues?.get(1) in colours } * 2 >= lines.size)
        lines.filter { it.isNotBlank() }.map { l ->
            val name = speakerLine.find(l)?.groupValues?.get(1)
            val spans = if (name != null) listOf(Span(0, name.length, Mark.BOLD, colours[name])) else emptyList()
            Block.Paragraph(Rng.id(), l.trim(), spans = spans)
        }
    else listOf(Block.Paragraph(Rng.id(), para.trim()))
}

private suspend fun addPage(platform: Platform, c: Compressed, bmp: ImageBitmap?, pages: MutableList<ScanPage>, ocr: Ocr?, fromCamera: Boolean, onError: (String) -> Unit) {
    if (ocr == null) { onError("Text recognition isn't available on this device. You can still keep the picture as a note."); pages += ScanPage(c, bmp, emptyList(), "", null, 0f, fromCamera); return }
    val read = withContext(Dispatchers.Default) {
        runCatching {
            val px = platform.pixels(c.bytes)
            if (px == null) Triple(emptyList<TextLine>(), ocr.recognise(c.bytes), 0f to (null as PictureAdvice?))
            else {
                val lines = ocr.readLines(px)
                val plain = if (lines.isEmpty()) ocr.recognise(px) else ""
                val layout = Layout.read(lines)
                val advice = if (layout is Reading.Plain) PictureAdvice.of(lines, px) else PictureAdvice.codes(px).firstOrNull()
                Triple(lines, plain, Sharpness.of(px) to advice).also { px.px.fill(0) }
            }
        }.getOrNull()
    }
    when {
        read == null -> onError("Text recognition failed on that page. You can still keep the picture.")
        read.first.isEmpty() && read.second.isBlank() -> onError("No text found on that page.")
    }
    pages += ScanPage(c, bmp, read?.first.orEmpty(), read?.second.orEmpty().take(50_000), read?.third?.second, read?.third?.first ?: 0f, fromCamera)
}

/** How sharp a picture is (the spread of its brightness changes); used to pick the best of several alike pages. */
internal object Sharpness {
    fun of(a: Argb): Float {
        val step = maxOf(1, maxOf(a.width, a.height) / 512)
        var sum = 0.0; var sq = 0.0; var n = 0
        fun l(x: Int, y: Int): Int { val c = a.px[y * a.width + x]; return (((c shr 16) and 0xff) * 3 + ((c shr 8) and 0xff) * 6 + (c and 0xff)) / 10 }
        var y = step; while (y < a.height - step) { var x = step; while (x < a.width - step) {
            val v = 4 * l(x, y) - l(x - step, y) - l(x + step, y) - l(x, y - step) - l(x, y + step)
            sum += v; sq += v.toDouble() * v; n++; x += step }; y += step }
        if (n == 0) return 0f
        return (sq / n - (sum / n) * (sum / n)).toFloat()
    }
}

/** The photo with the page outline and four handles that can be dragged to the page's corners. */
@Composable
private fun CornerEditor(pd: Pending) {
    val p = LocalPalette.current
    var quad by remember(pd) { mutableStateOf(pd.quad) }
    val aspect = pd.pixels.width.toFloat() / pd.pixels.height
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.align(Alignment.Center).heightIn(max = 520.dp).aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f).clip(RoundedCornerShape(10.dp))) {
            pd.bitmap?.let { Image(it, "Photo of the page", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize()) }
            Canvas(Modifier.fillMaxSize().testTag("corner-editor").pointerInput(pd) {
                var grabbed = -1
                detectDragGestures(
                    onDragStart = { at ->
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        grabbed = (0..3).minByOrNull { i -> val dx = quad.xs[i] * w - at.x; val dy = quad.ys[i] * h - at.y; dx * dx + dy * dy } ?: -1
                        val dx = quad.xs[grabbed] * w - at.x; val dy = quad.ys[grabbed] * h - at.y
                        if (dx * dx + dy * dy > (56.dp.toPx() * 56.dp.toPx())) grabbed = -1
                    },
                    onDragEnd = { grabbed = -1; pd.quad = quad },
                    onDragCancel = { grabbed = -1; pd.quad = quad },
                ) { change, drag ->
                    if (grabbed < 0) return@detectDragGestures
                    change.consume()
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    val next = quad.with(grabbed, quad.xs[grabbed] + drag.x / w, quad.ys[grabbed] + drag.y / h)
                    if (next.isConvex()) { quad = next; pd.quad = next }
                }
            }) {
                val path = Path().apply {
                    moveTo(quad.tlx * size.width, quad.tly * size.height); lineTo(quad.trx * size.width, quad.try_ * size.height)
                    lineTo(quad.brx * size.width, quad.bry * size.height); lineTo(quad.blx * size.width, quad.bly * size.height); close()
                }
                drawPath(path, p.accent.copy(alpha = 0.16f))
                drawPath(path, p.accent, style = Stroke(width = 2.5.dp.toPx()))
                for (i in 0..3) {
                    val c = Offset(quad.xs[i] * size.width, quad.ys[i] * size.height)
                    drawCircle(p.bg.copy(alpha = 0.85f), 13.dp.toPx(), c)
                    drawCircle(p.accent, 13.dp.toPx(), c, style = Stroke(width = 3.dp.toPx()))
                }
            }
        }
    }
}

private val WHEN = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")

/** Each page with a tick and what to keep of it; alike pages grouped with "Keep one"; folded repeats; the picture prompt. */
@Composable
private fun ReviewPages(pages: List<ScanPage>, onChoose: (ScanPage) -> Unit) {
    val p = LocalPalette.current
    val groups = remember(pages.size, pages.map { it.allText.length }) { Layout.samePages(pages.map { it.allText }) }
    if (pages.size > 1) SectionLabel("Pages to keep")
    for (g in groups.filter { it.size > 1 }) {
        val names = g.map { it + 1 }.joinToString(" and ")
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.s1).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Pages $names look the same.", style = Type.small, color = p.fg, modifier = Modifier.weight(1f))
            Pill("Keep one", icon = Icons.check) {
                val best = g.maxBy { pages[it].sharpness }
                g.forEach { pages[it].keep = it == best }
            }
        }
    }
    pages.forEachIndexed { i, pg ->
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.s1).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(pg.keep, "Keep page ${i + 1}") { pg.keep = it }
                Spacer(Modifier.width(8.dp))
                Text(if (pages.size > 1) "Page ${i + 1}" else "This page", style = Type.label, color = p.fg, modifier = Modifier.weight(1f))
                if (pg.lines.isNotEmpty()) Pill(if (pg.skipped.isEmpty()) "Choose text" else "Choose text (${pg.skipped.size} left out)", icon = Icons.crop, enabled = pg.keep) { onChoose(pg) }
            }
            if (!pg.keep) return@Column
            when (pg.advice?.kind) {
                PictureAdvice.Kind.CODE -> Text("There's a QR code or barcode here. Text alone can't replace it, so keep the code or the whole picture." +
                    (pg.advice.code?.let { "\nIt reads: ${it.take(200)}" } ?: ""), style = Type.small, color = p.muted)
                PictureAdvice.Kind.PICTURE -> Text("Add the picture too? Here the picture may matter as much as the words.", style = Type.small, color = p.muted)
                null -> {}
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Text and picture", on = pg.mode == PageKeep.BOTH) { pg.mode = PageKeep.BOTH }
                Chip("Text only", on = pg.mode == PageKeep.TEXT) { pg.mode = PageKeep.TEXT }
                Chip("Picture only", on = pg.mode == PageKeep.PICTURE) { pg.mode = PageKeep.PICTURE }
                pg.advice?.takeIf { it.kind == PictureAdvice.Kind.CODE || it.crop != null }?.let { a ->
                    Chip(if (a.kind == PictureAdvice.Kind.CODE) "Text and just the code" else "Text and a crop", on = pg.mode == PageKeep.CROP) { pg.mode = PageKeep.CROP }
                }
            }
            (pg.reading as? Reading.Plain)?.folded?.takeIf { it.isNotEmpty() && !pg.showRepeats }?.let { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Repeated text kept once (×${f.values.max()}).", style = Type.small, color = p.muted, modifier = Modifier.weight(1f))
                    Pill("Show all ${f.values.max()}") { pg.showRepeats = true }
                }
            }
        }
    }
}

/** An event found in the pages, with the two suggested reminders ticked. */
@Composable
private fun EventCard(ev: FoundEvent, early: Boolean, late: Boolean, onEarly: (Boolean) -> Unit, onLate: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val now = ZonedDateTime.now()
    val times = ev.reminders(now)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.accent.copy(alpha = 0.10f)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.bell, p.accent, 18.dp); Spacer(Modifier.width(8.dp))
            Text("Event found: ${ev.title}", style = Type.label, color = p.fg)
        }
        Text(ev.start.format(WHEN) + (ev.place?.let { " · $it" } ?: ""), style = Type.small, color = p.muted)
        if (times.size == 2) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(early, "Remind me two days before") { onEarly(it) }; Spacer(Modifier.width(8.dp))
            Text("Two days before (${times[0].format(WHEN)})", style = Type.small, color = p.fg)
        }
        if (times.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(late, "Remind me two hours before") { onLate(it) }; Spacer(Modifier.width(8.dp))
            Text("Two hours before (${times.last().format(WHEN)})", style = Type.small, color = p.fg)
        }
        Text("Set on the note when you add it. Reminders stay on this device.", style = Type.small, color = p.muted)
    }
}

/** Login details found in a screenshot: shown for checking (password hidden until asked), then saved to the vault. */
@Composable
private fun LoginCard(l: app.write.core.scan.FoundLogin, saved: Boolean, onSave: () -> Unit) {
    val p = LocalPalette.current
    var show by remember(l) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.warn.copy(alpha = 0.10f)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.key, p.warn, 18.dp); Spacer(Modifier.width(8.dp))
            Text("Login found" + (l.site.takeIf { it.isNotBlank() }?.let { " for $it" } ?: ""), style = Type.label, color = p.fg)
        }
        if (l.username.isNotBlank()) Text("Username: ${l.username}", style = Type.small, color = p.fg)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Password: " + if (show) l.password else "•".repeat(l.password.length.coerceAtMost(16)), style = Type.mono.copy(color = p.fg, fontSize = 13.sp), modifier = Modifier.weight(1f))
            Pill(if (show) "Hide" else "Show") { show = !show }
        }
        Text(l.checkNote(), style = Type.small, color = p.muted)
        Pill(if (saved) "Saved in the vault" else "Save to vault", on = !saved, icon = Icons.lock, enabled = !saved) { onSave() }
    }
}

/**
 * The page with each piece of text outlined: tap a piece to leave it out (or bring it back), or drag over an area to
 * keep only what's inside it.
 */
@Composable
private fun LinePicker(pg: ScanPage, modifier: Modifier) {
    val p = LocalPalette.current
    val aspect = pg.picture.width.toFloat() / pg.picture.height
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Tap a piece of text to leave it out. Drag over an area to keep only what's in it.", style = Type.small, color = p.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Keep all") { pg.skipped.clear() }
            Pill("Leave all out") { pg.skipped.clear(); pg.skipped.addAll(pg.lines.indices) }
        }
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.align(Alignment.Center).heightIn(max = 640.dp).aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f).clip(RoundedCornerShape(10.dp))) {
                pg.bitmap?.let { Image(it, "The page", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize()) }
                Canvas(Modifier.fillMaxSize().testTag("line-picker").pointerInput(pg) {
                    detectTapGestures { at ->
                        val x = at.x / size.width; val y = at.y / size.height
                        val i = pg.lines.indexOfFirst { x in it.x0..it.x1 && y in it.y0..it.y1 }
                        if (i >= 0) { if (i in pg.skipped) pg.skipped.remove(i) else pg.skipped.add(i) }
                    }
                }.pointerInput(pg) {
                    detectDragGestures(
                        onDragStart = { drag = it to it },
                        onDragEnd = {
                            drag?.let { (a, b) ->
                                val x0 = minOf(a.x, b.x) / size.width; val x1 = maxOf(a.x, b.x) / size.width
                                val y0 = minOf(a.y, b.y) / size.height; val y1 = maxOf(a.y, b.y) / size.height
                                pg.skipped.clear()
                                pg.lines.forEachIndexed { i, l -> if (l.x1 < x0 || l.x0 > x1 || l.y1 < y0 || l.y0 > y1) pg.skipped.add(i) }
                            }
                            drag = null
                        },
                        onDragCancel = { drag = null },
                    ) { change, d -> change.consume(); drag = drag?.let { it.first to (it.second + d) } }
                }) {
                    pg.lines.forEachIndexed { i, l ->
                        val tl = Offset(l.x0 * size.width, l.y0 * size.height)
                        val sz = androidx.compose.ui.geometry.Size((l.x1 - l.x0) * size.width, (l.y1 - l.y0) * size.height)
                        if (i in pg.skipped) drawRect(p.bg.copy(alpha = 0.55f), tl, sz)
                        else { drawRect(p.accent.copy(alpha = 0.14f), tl, sz); drawRect(p.accent, tl, sz, style = Stroke(1.5.dp.toPx())) }
                    }
                    drag?.let { (a, b) ->
                        drawRect(p.accent.copy(alpha = 0.18f), Offset(minOf(a.x, b.x), minOf(a.y, b.y)), androidx.compose.ui.geometry.Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y)))
                    }
                }
            }
        }
        SectionLabel("Text kept")
        Text(pg.text.ifBlank { "Nothing kept from this page." }, style = Type.mono.copy(color = p.fg, fontSize = 13.sp))
        Spacer(Modifier.height(24.dp))
    }
}
