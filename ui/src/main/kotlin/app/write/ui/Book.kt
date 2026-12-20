package app.write.ui

import androidx.compose.ui.layout.onSizeChanged

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.Notebook
import app.write.core.model.ParaStyle
import app.write.core.notes.NoteRepository
import kotlinx.coroutines.launch

/** A page of a book: the cover, or a note. */
private sealed interface Page {
    data class Cover(val book: Notebook) : Page
    /** A note, or part [part] of [parts] of it when it's longer than a page ([blocks] then holds that part). */
    data class Text(val note: Note, val blocks: List<Block> = note.blocks, val part: Int = 1, val parts: Int = 1) : Page
    /** The back of the book, after the last page. */
    data class Back(val book: Notebook) : Page
}

/**
 * Reading a notebook as a book, one note to a page, in the notebook's own paper and typeface. Phones show one
 * page (as a pocket diary, a spiral pad or full screen); wide windows show a two-page spread with the binding
 * in the middle. Pages turn with a swipe, a tap near the edge, the arrow keys or the scrubber.
 */
@Composable
fun BookReader(state: AppState, repo: NoteRepository, bookId: String, readAt: String?, compact: Boolean,
               onClose: () -> Unit, onOpen: (String) -> Unit, onEdit: (Notebook) -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val all by repo.notes.collectAsState()
    val books by repo.notebooks.collectAsState()
    val book = books[bookId]
    if (bookId != ALL_BOOKS && book == null) { LaunchedEffect(Unit) { onClose() }; return }
    // The page's size once laid out: long notes are then split to flow over as many pages as they need.
    var pageBox by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val screenDensity = LocalDensity.current
    val pages: List<Page> = remember(all, book, pageBox) {
        val notes = all.values.filter { !it.isTrashed && !it.reminderOnly && (bookId == ALL_BOOKS || it.notebookId == bookId) }.sortedBy { it.createdAt }
        val texts = notes.flatMap { n ->
            val parts = if (pageBox.width > 0) Paginate.split(n, book, pageBox, measurer, screenDensity) else listOf(n.blocks)
            parts.mapIndexed { i, bl -> Page.Text(n, bl, i + 1, parts.size) }
        }
        (if (book != null) listOf<Page>(Page.Cover(book)) else emptyList()) + texts + (if (book != null && notes.isNotEmpty()) listOf<Page>(Page.Back(book)) else emptyList())
    }
    platform.BackHandler(true, onClose)
    val wide = !compact
    val style = book?.book ?: "fill"
    val spiral = !wide && style == "spiral"; val pocket = !wide && style == "pocket"

    // What's turned, one unit at a time: on a wide window a spread (laid out like a printed book: the cover alone,
    // then the inside of the cover beside page 1, 2–3, … and the inside of the back cover, then the back alone);
    // on a phone a page.
    val units: List<Spread> = remember(pages, wide) {
        val texts = pages.indices.filter { pages[it] is Page.Text }.map { Face.P(it) }
        val coverI = pages.indexOfFirst { it is Page.Cover }; val backI = pages.indexOfFirst { it is Page.Back }
        if (!wide) pages.indices.map { Spread(null, Face.P(it)) }
        else buildList {
            if (book != null) {
                add(Spread(null, Face.P(coverI)))
                if (texts.isNotEmpty()) {
                    val faces = listOf<Face>(Face.Inside) + texts
                    (faces + if (faces.size % 2 == 1) listOf(Face.InsideBack) else listOf(Face.Blank, Face.InsideBack)).chunked(2).forEach { add(Spread(it[0], it[1])) }
                    if (backI >= 0) add(Spread(Face.P(backI), null))
                }
            } else (texts + if (texts.size % 2 == 1) listOf(Face.Blank) else emptyList()).chunked(2).forEach { add(Spread(it[0], it[1])) }
        }
    }
    fun unitOf(page: Int): Int = units.indexOfFirst { u -> listOf(u.left, u.right).any { it is Face.P && it.i == page } }.coerceAtLeast(0)
    fun pageOf(u: Int): Int {
        val s = units.getOrNull(u) ?: return 0
        (listOf(s.left, s.right).firstOrNull { it is Face.P && pages.getOrNull(it.i) is Page.Text } ?: listOf(s.left, s.right).firstOrNull { it is Face.P })?.let { return (it as Face.P).i }
        // A spread with no page of its own (the inside of the back cover): the last page before it.
        return (u downTo 0).firstNotNullOfOrNull { k -> listOf(units[k].right, units[k].left).firstOrNull { it is Face.P }?.let { (it as Face.P).i } } ?: 0
    }
    var cur by remember(bookId, wide) {
        mutableIntStateOf(pages.indexOfFirst { it is Page.Text && it.note.id == readAt && it.part == 1 }.takeIf { it >= 0 }?.let { unitOf(it) }
            ?: if (book != null && readAt == null) 0 else minOf(1, units.size - 1).coerceAtLeast(0))
    }
    cur = cur.coerceIn(0, (units.size - 1).coerceAtLeast(0))
    val first = pageOf(cur)

    // A turn under way: unit [k] turning over onto [k] + 1 (a backward turn is the same one played in reverse).
    var turning by remember { mutableStateOf<Int?>(null) }
    var images by remember { mutableStateOf<TurnImages?>(null) }
    // Where the turning page's corner is. Read only while drawing (never while laying out), so a turn redraws one
    // canvas each frame instead of rebuilding the reader.
    var finger by remember { mutableStateOf(Offset.Zero) }
    val mover = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    /** The next forward turn, made ready while you read so a tap or a drag starts at once. */
    var ready by remember { mutableStateOf<Pair<Int, TurnImages>?>(null) }
    var grab by remember { mutableStateOf(Offset.Zero) }
    val fade = remember { Animatable(1f) }
    val layers = remember { androidx.compose.runtime.mutableStateMapOf<Face, androidx.compose.ui.graphics.layer.GraphicsLayer>() }
    val scope = rememberCoroutineScope()
    val curl = state.securePrefs.pageCurl && platform.canCurlPages
    var geo by remember { mutableStateOf(Geo()) }

    suspend fun capture(k: Int): TurnImages? {
        val from = units.getOrNull(k) ?: return null; val to = units.getOrNull(k + 1) ?: return null
        // Pages waiting off screen get a couple of frames to finish drawing (text, pictures) before they're taken.
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        suspend fun img(f: Face?) = f?.let { layers[it]?.takeIf { l -> l.size.width > 0 }?.toImageBitmap() }
        val frontFace = from.right ?: return null
        val front = img(frontFace) ?: return null
        val backFace = if (wide) to.left else if (pages.getOrNull((frontFace as? Face.P)?.i ?: -1) is Page.Cover) Face.Inside else Face.Blank
        val back = img(backFace) ?: img(Face.Blank) ?: front
        return TurnImages(front, back, img(to.right), if (wide) img(from.left) else null,
            board = frontFace == Face.InsideBack || (frontFace is Face.P && pages.getOrNull(frontFace.i) is Page.Cover))
    }
    /**
     * How many times the pages have been drawn. A page finishing later (a picture decoded, the pour's full-size image
     * arriving) draws again; images taken before that are out of date, and a turn using them would show the plainer
     * page and then pop to the finished one as it lands.
     */
    val drawn = remember { intArrayOf(0) }
    var readyAt by remember { mutableIntStateOf(-1) }
    /** A turn's images: the ones made ready in advance if they're for this turn and still what's on the pages, otherwise taken now. */
    suspend fun imagesFor(k: Int): TurnImages? = ready?.takeIf { it.first == k && readyAt == drawn[0] }?.second ?: capture(k)
    // A turn that falls back leaves the same page showing, so what was made ready stays ready; a page that changes
    // prepares its own next turn (below).
    fun end(k: Int, forward: Boolean) { cur = if (forward) k + 1 else k; turning = null; images = null }

    /** Turns to unit [target]: next or previous with the page turn, anything further straight away. */
    fun goUnit(target: Int) {
        val t = target.coerceIn(0, (units.size - 1).coerceAtLeast(0))
        if (t == cur || turning != null) return
        if (!curl || Motion.reduced || kotlin.math.abs(t - cur) != 1) {
            scope.launch { if (curl || Motion.reduced) { fade.snapTo(0.2f); cur = t; fade.animateTo(1f, tween(Motion.QUICK)) } else cur = t }
            return
        }
        val forward = t > cur
        val k = if (forward) cur else cur - 1
        scope.launch {
            val im = imagesFor(k) ?: run { cur = t; return@launch }
            val g = Offset(geo.h + geo.w, geo.height * 0.86f)
            grab = g
            finger = Curl.path(if (forward) 0f else 1f, g, geo.height)
            images = im; turning = k
            val steps = Animatable(if (forward) 0f else 1f)
            steps.animateTo(if (forward) 1f else 0f, tween(if (im.board) Motion.COVER + 120 else Motion.PAGE + 260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) {
                finger = Curl.path(value, g, geo.height)
            }
            end(k, forward)
        }
    }
    fun next() = goUnit(cur + 1)
    fun prev() = goUnit(cur - 1)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val desk = if (p.dark) Color(0xFF0B0B0D) else Color(0xFFE9E4D8)

    Column(Modifier.fillMaxSize().background(desk).focusRequester(focus).focusable().onKeyEvent {
        if (it.type != KeyEventType.KeyDown) false else when (it.key) {
            Key.DirectionRight, Key.PageDown, Key.Spacebar -> { next(); true }
            Key.DirectionLeft, Key.PageUp -> { prev(); true }
            Key.Escape -> { onClose(); true }
            else -> false
        }
    }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.back, "Close book", onClick = onClose)
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(book?.name ?: "All notes", style = Type.label, color = p.fg, maxLines = 1)
                val n = pages.count { it is Page.Text }
                val u = units.getOrNull(cur)
                val shown = listOfNotNull(u?.left, u?.right).filterIsInstance<Face.P>().filter { pages.getOrNull(it.i) is Page.Text }.map { f -> pages.subList(0, f.i + 1).count { it is Page.Text } }
                Text(when {
                    u?.right == null && u?.left is Face.P && pages.getOrNull((u.left as Face.P).i) is Page.Back -> "Back cover · $n pages"
                    shown.isEmpty() && u?.left == null -> "Cover · $n pages"
                    shown.isEmpty() -> "Inside the back cover · $n pages"
                    shown.size == 2 -> "Pages ${shown[0]}–${shown[1]} of $n"
                    else -> "Page ${shown[0]} of $n"
                }, style = Type.small, color = p.muted, modifier = Modifier.testTag("page-count"))
            }
            (pages.getOrNull(first) as? Page.Text)?.let { pg -> IconButton(Icons.pen, "Write on this page", size = 38.dp) { onOpen(pg.note.id) } }
            // On a phone, back from a note opens its book; right here, one tap makes back go to the list instead
            // (the same setting as Settings › Notes › "Back opens the book").
            if (compact && state.securePrefs.backToBook) IconButton(Icons.list, "Back goes to the list", size = 38.dp, modifier = Modifier.testTag("back-to-list")) {
                state.updateSecure { it.copy(backToBook = false) }
                state.pendingNotice = "Back now goes to the list. Settings › Notes changes it back."
                onClose()
            }
            if (book != null) IconButton(Icons.palette, "Design this notebook", size = 38.dp) { onEdit(book) }
            if (platform.hasWindows && wide) IconButton(Icons.layout, "Fit window to the two-page spread", size = 38.dp) {
                val (w, h) = PageSizes[book?.size?.ifBlank { null } ?: "A5"]?.let { if (book?.landscape == true) it.second to it.first else it } ?: (148f to 210f)
                platform.fitWindow(2 * w / h / 0.94f, 0f)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (pages.isEmpty()) {
                Text("No pages yet. Write a note and it becomes a page.", style = Type.body, color = p.muted)
                return@BoxWithConstraints
            }
            val dens = LocalDensity.current
            val scale = (book?.bookScale ?: 1f).coerceIn(0.5f, 1f)
            val (pwMm, phMm) = PageSizes[book?.size ?: "A5"]?.let { if (book?.landscape == true) it.second to it.first else it } ?: (148f to 210f)
            val ratio = pwMm / phMm
            val fill = !wide && style == "fill"
            val pageW = if (wide) minOf(maxWidth * 0.46f, maxHeight * 0.94f * ratio) else if (fill) maxWidth else minOf(maxWidth * 0.92f * scale, maxHeight * 0.9f * ratio * scale)
            val pageH = if (fill) maxHeight else pageW / ratio
            // A sewn book's pages meet at the fold; a ring-bound one leaves room for its rings.
            val rings = book?.binding == "rings"
            val bindW = if (wide && rings) 22.dp else 0.dp
            /** Which side of an open spread each face sits on (sewn books, two pages showing): shaded into the fold. */
            val foldSide = remember(units, wide, rings) {
                if (!wide || rings) emptyMap() else buildMap { units.forEach { sp -> if (sp.left != null && sp.right != null) { put(sp.left, -1); put(sp.right, 1) } } }
            }
            val hPx = with(dens) { bindW.toPx() } / 2f
            val wPx = with(dens) { pageW.toPx() }; val hgtPx = with(dens) { pageH.toPx() }
            val boxW = with(dens) { maxWidth.toPx() }; val boxH = with(dens) { maxHeight.toPx() }
            SideEffectGeo(geo, Geo(hPx, wPx, hgtPx)) { geo = it }
            fun offsetOf(u: Int): Float { val s = units.getOrNull(u) ?: return 0f; return if (!wide) 0f else if (s.left == null) -(hPx + wPx / 2) else if (s.right == null) hPx + wPx / 2 else 0f }
            // The hinge in this box: the spine of the spread, or the left edge of a single page.
            val hingeX = if (wide) boxW / 2 else (boxW - wPx) / 2
            val topY = (boxH - hgtPx) / 2
            /** How far the book has slid (a cover opening or closing centres it); read while drawing only. */
            fun shiftNow(): Float = turning?.let { k -> offsetOf(k) + (offsetOf(k + 1) - offsetOf(k)) * Curl.progress(finger, grab) } ?: offsetOf(cur)
            // Make the next forward turn ready a moment after a page settles (the images are read back from the
            // graphics card, which on a mid-range phone takes a few frames: better now than when the finger lands).
            LaunchedEffect(cur, units, wPx, hgtPx, curl) {
                ready = null
                if (!curl || Motion.reduced || cur + 1 >= units.size) return@LaunchedEffect
                kotlinx.coroutines.delay(400)
                // Taken again if the pages draw again afterwards (a few times at most), so they match what's shown.
                repeat(4) {
                    if (turning == null) { val at = drawn[0]; capture(cur)?.let { ready = cur to it; readyAt = at } }
                    while (drawn[0] == readyAt || turning != null) kotlinx.coroutines.delay(250)
                    kotlinx.coroutines.delay(150)
                }
            }

            @Composable fun FaceView(face: Face?) {
                when (face) {
                    null -> {}
                    is Face.P -> PageFace(pages.getOrNull(face.i), book, state, pages.getOrNull(face.i) is Page.Cover, onOpen, spiral = spiral, pocket = pocket)
                    Face.Inside, Face.InsideBack -> InsideCover(book, fold = -(foldSide[face] ?: 0))
                    Face.Blank -> BlankPage(book)
                }
            }
            /** A face drawn into its own layer, kept ready as an image for a turn; [show] false: kept off screen. */
            @Composable fun Recorded(face: Face, show: Boolean, modifier: Modifier = Modifier) {
                val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
                androidx.compose.runtime.DisposableEffect(face, layer) { layers[face] = layer; onDispose { if (layers[face] === layer) layers.remove(face) } }
                val side = foldSide[face] ?: 0
                Box(modifier.size(pageW, pageH).drawWithContent {
                    drawn[0]++
                    layer.record {
                        this@drawWithContent.drawContent()
                        // Where the paper curves down into the spine: darker towards the fold, as on an open book.
                        // Part of the page's own image, so a turning page carries it too and nothing changes as it lands.
                        if (side != 0) {
                            val w = size.width * 0.12f
                            val fold = if (side < 0) size.width else 0f
                            // A soft valley: the two pages' shading meets at the same depth, so the fold reads as
                            // paper curving away, not as a line.
                            val stops = arrayOf(0f to Color.Black.copy(alpha = 0.16f), 0.12f to Color.Black.copy(alpha = 0.12f), 0.4f to Color.Black.copy(alpha = 0.05f), 1f to Color.Transparent)
                            drawRect(Brush.horizontalGradient(*stops, startX = fold, endX = fold - side * -w),
                                topLeft = Offset(if (side < 0) size.width - w else 0f, 0f), size = androidx.compose.ui.geometry.Size(w, size.height))
                        }
                    }
                    if (show) drawLayer(layer)
                }) { FaceView(face) }
            }

            // Off screen: the faces a turn either way would show, kept ready.
            val near = buildSet {
                for (u in listOf(cur - 1, cur + 1)) units.getOrNull(u)?.let { s -> s.left?.let(::add); s.right?.let(::add) }
                add(Face.Blank); if (book != null) add(Face.Inside)
            } - setOfNotNull(units.getOrNull(cur)?.left, units.getOrNull(cur)?.right)
            Box(Modifier.size(pageW, pageH).graphicsLayer { alpha = 0.99f }) { near.forEach { f -> androidx.compose.runtime.key(f) { Recorded(f, show = false) } } }

            // At rest: the spread (or page) itself, live, so it can be scrolled and tapped.
            val restShown = turning == null || images == null
            val u = units.getOrNull(cur)
            Row(Modifier.graphicsLayer { translationX = shiftNow(); alpha = if (restShown) fade.value else 0f }, verticalAlignment = Alignment.CenterVertically) {
                // A sewn spread with both pages: one book, one shadow under both, the pages meeting at the fold.
                val joined = wide && !rings && u?.left != null && u.right != null
                if (joined) {
                    Box(Modifier.size(pageW * 2, pageH).shadow(14.dp, RoundedCornerShape(4.dp)).background(PaperStyles.of(book).page)) {
                        // Paper behind the pair, so rounding to whole pixels never leaves a hairline at the fold.
                        Row {
                            androidx.compose.runtime.key(u!!.left) { Recorded(u.left!!, show = true, Modifier.onSizeChanged { pageBox = it }) }
                            androidx.compose.runtime.key(u.right) { Recorded(u.right!!, show = true) }
                        }
                    }
                } else {
                    if (wide) {
                        Box(Modifier.size(pageW, pageH)) {
                            u?.left?.let { f -> androidx.compose.runtime.key(f) { Recorded(f, show = true, Modifier.onSizeChanged { pageBox = it }.shadow(14.dp, RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp))) } }
                        }
                        Box(Modifier.width(bindW).height(pageH)) { if (u?.left != null && u.right != null) Binding(book) }
                    }
                    Box(Modifier.size(pageW, pageH)) {
                        u?.right?.let { f -> androidx.compose.runtime.key(f) {
                            Recorded(f, show = true, Modifier.onSizeChanged { pageBox = it }.then(if (fill) Modifier else Modifier.shadow(14.dp, RoundedCornerShape(if (spiral) 4.dp else 6.dp))))
                        } }
                    }
                }
            }

            // Turning: everything drawn from images of the pages, the turning one bent over its roll.
            val im = images
            val k = turning
            if (k != null && im != null) {
                val edge = PaperStyles.of(book).rule
                Canvas(Modifier.matchParentSize()) {
                    val ox = hingeX + shiftNow()
                    withTransform({ translate(ox, topY) }) {
                        fun page(img: androidx.compose.ui.graphics.ImageBitmap?, x: Float) {
                            if (img == null) return
                            for (i in 1..4) drawRect(Color.Black.copy(alpha = 0.035f), Offset(x - i * 1.5f, i * 2f), androidx.compose.ui.geometry.Size(wPx + i * 3f, hgtPx))
                            // Drawn at the size they were taken (1:1), so no costly filtering is needed.
                            drawImage(img, dstOffset = androidx.compose.ui.unit.IntOffset(x.toInt(), 0), dstSize = androidx.compose.ui.unit.IntSize(wPx.toInt(), hgtPx.toInt()),
                                filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
                        }
                        val clip = !wide
                        val body: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
                            page(im.left, -hPx - wPx)
                            page(im.under, hPx)
                            if (wide && (im.left != null || im.under != null) && hPx > 0f) drawRect(
                                Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.05f), Color.Black.copy(alpha = 0.25f)), -hPx, hPx),
                                Offset(-hPx, 0f), androidx.compose.ui.geometry.Size(2 * hPx, hgtPx))
                            val underRect = if (im.under != null) androidx.compose.ui.geometry.Rect(hPx, 0f, hPx + wPx, hgtPx) else null
                            // A cover is a stiff board: it swings round the spine in one piece. Pages roll.
                            if (im.board) drawBoard(im.front, im.back, hPx, wPx, hgtPx, Curl.progress(finger, grab),
                                under = if (wide) androidx.compose.ui.geometry.Rect(-hPx - wPx, 0f, hPx + wPx, hgtPx) else underRect, edge = edge, paints = im.paints)
                            else drawCurl(im.front, im.back, hPx, wPx, hgtPx, grab, finger, curlRadius(wPx, im.board),
                                under = underRect, edge = edge, paints = im.paints)
                        }
                        if (clip) clipRect(0f, 0f, wPx, hgtPx) { body() } else body()
                    }
                }
            }

            // Turning by hand: take hold of a page anywhere near its outer half and draw it over; let go to finish
            // (or go back if it didn't get far).
            // Where the finger first came down: the drag is only recognised a few pixels later, so which page was taken
            // hold of is decided from here.
            var downAt by remember { mutableStateOf<Offset?>(null) }
            Box(Modifier.matchParentSize().testTag("book-pages").pointerInput(Unit) {
                awaitEachGesture { downAt = awaitFirstDown(requireUnconsumed = false).position }
            }.pointerInput(cur, units.size, wide, wPx) {
                var dragging: Int? = null; var fwd = true
                var swiping = false; var swipe = 0f
                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                fun local(pos: Offset) = Offset(pos.x - (hingeX + offsetOf(cur)), pos.y - topY)
                detectDragGestures(
                    onDragStart = { pos ->
                        tracker.resetTracking()
                        val l = local(downAt ?: pos)
                        fwd = if (wide) l.x > 0f else l.x > wPx / 2
                        val kk = if (fwd) cur else cur - 1
                        swipe = 0f
                        if (!curl || Motion.reduced) { dragging = null; swiping = true; return@detectDragGestures }
                        swiping = false
                        if (turning != null || kk < 0 || kk + 1 >= units.size) { dragging = null; return@detectDragGestures }
                        dragging = kk
                        val g = Offset(hPx + wPx, l.y.coerceIn(hgtPx * 0.05f, hgtPx * 0.95f))
                        scope.launch {
                            val imgs = imagesFor(kk) ?: run { dragging = null; return@launch }
                            grab = g
                            finger = Curl.constrain(if (fwd) g else Offset(-g.x, g.y), g, hPx)
                            images = imgs; turning = kk
                        }
                    },
                    onDrag = { change, amount ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (swiping) swipe += amount.x
                        if (dragging != null && turning != null) {
                            val l = Offset(change.position.x - (hingeX + offsetOf(dragging!!)), change.position.y - topY)
                            finger = Curl.constrain(l, grab, hPx)
                        }
                    },
                    onDragEnd = {
                        // Without the curl, a swipe still turns the page (it fades).
                        if (swiping) { swiping = false; if (swipe < -60f) next() else if (swipe > 60f) prev(); return@detectDragGestures }
                        val kk = dragging ?: return@detectDragGestures
                        dragging = null
                        if (turning == null) return@detectDragGestures
                        val vx = tracker.calculateVelocity().x
                        val p0 = Curl.progress(finger, grab)
                        // Far enough to keep going: past the spine on a spread, past the middle of a single page.
                        val enough = if (wide) 0.5f else 0.28f
                        val done = vx < -600f || (vx < 600f && p0 > enough)
                        val target = if (done) Offset(-grab.x, grab.y) else grab
                        scope.launch {
                            mover.snapTo(finger)
                            mover.animateTo(target, tween(((if (done) 1f - p0 else p0) * (Motion.PAGE + 200)).toInt().coerceAtLeast(140), easing = androidx.compose.animation.core.FastOutSlowInEasing)) { finger = value }
                            end(kk, done)
                        }
                    },
                    onDragCancel = {
                        val kk = dragging ?: return@detectDragGestures
                        dragging = null
                        scope.launch { mover.snapTo(finger); mover.animateTo(if (fwd) grab else Offset(-grab.x, grab.y), tween(200)) { finger = value }; end(kk, !fwd) }
                    },
                )
            }) {
                // Tap near an edge to turn (phone).
                if (!wide) Row(Modifier.matchParentSize()) {
                    Box(Modifier.fillMaxHeight().weight(0.18f).clickable(indication = null, interactionSource = null) { prev() })
                    Spacer(Modifier.weight(0.64f))
                    Box(Modifier.fillMaxHeight().weight(0.18f).clickable(indication = null, interactionSource = null) { next() })
                }
            }
        }
        // Scrubber.
        if (pages.size > 1) Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.chevronLeft, "Previous page", size = 38.dp, enabled = cur > 0) { prev() }
            Slider(value = cur.toFloat(), onValueChange = { if (turning == null) cur = it.toInt() }, valueRange = 0f..(units.size - 1).coerceAtLeast(1).toFloat(),
                modifier = Modifier.weight(1f).testTag("scrubber"),
                colors = SliderDefaults.colors(thumbColor = p.fg, activeTrackColor = p.fg.copy(alpha = 0.7f), inactiveTrackColor = p.line))
            IconButton(Icons.chevronRight, "Next page", size = 38.dp, enabled = cur < units.lastIndex) { next() }
        }
    }
}

/** One face of a turnable unit: a page of the book, the inside of a cover, or a blank page. */
private sealed interface Face {
    data class P(val i: Int) : Face
    data object Inside : Face
    data object InsideBack : Face
    data object Blank : Face
}

/** What a turn shows: an open spread (or a page) as left and right, either of which can be missing (a closed cover). */
private data class Spread(val left: Face?, val right: Face?)

/** Images for a turn: the page turning (its front and back), what it uncovers, and the page left in place. */
private class TurnImages(val front: androidx.compose.ui.graphics.ImageBitmap, val back: androidx.compose.ui.graphics.ImageBitmap,
                         val under: androidx.compose.ui.graphics.ImageBitmap?, val left: androidx.compose.ui.graphics.ImageBitmap?, val board: Boolean) {
    /** Made once per turn, not every frame. */
    val paints = CurlPaints(front, back)
}

/** The page's size and the spine's half-width, in pixels, as last laid out. */
private data class Geo(val h: Float = 0f, val w: Float = 1f, val height: Float = 1f)

@Composable
private fun SideEffectGeo(old: Geo, new: Geo, set: (Geo) -> Unit) { if (old != new) androidx.compose.runtime.SideEffect { set(new) } }

/**
 * The inside of a cover: the cover's material turned in round the edge, endpaper inside. An ink-pour cover turns in
 * as its pour (not the plain colour stored under it), the way a printed cover wraps round its board.
 */
@Composable
private fun InsideCover(book: Notebook?, fold: Int = 0) {
    val paper = PaperStyles.of(book).page
    // [fold]: which side the spine is on (-1 left, 1 right, 0 none). The endpaper runs across the fold, as it's glued
    // over the hinge in a real book, so the cover's material shows only round the other three edges.
    fun Modifier.turnedIn(e: androidx.compose.ui.unit.Dp) = padding(start = if (fold < 0) 0.dp else e, end = if (fold > 0) 0.dp else e, top = e, bottom = e)
    if (book?.cover == "abstract") {
        val tint = Pour.accentOf(book)
        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.matchParentSize()) { pour(book, small = false) }
            Box(Modifier.matchParentSize().turnedIn(7.dp).background(lerpColor(paper, tint, 0.05f)))
        }
        return
    }
    val board = lerpColor(book?.color?.let { parseColor(it) } ?: Color(0xFF8A3329), Color.Black, 0.35f)
    Box(Modifier.fillMaxSize().background(board).turnedIn(10.dp).background(lerpColor(paper, board, 0.05f)))
}

@Composable
private fun Binding(book: Notebook?) {
    val rings = book?.binding == "rings"
    val leather = book?.let { parseColor(it.color) } ?: Color(0xFF4A2C1E)
    if (rings) {
        Canvas(Modifier.width(22.dp).fillMaxHeight()) {
            val wire = Covers.wires.firstOrNull { it.first == book?.wire }?.second ?: Color(0xFFC8CCD2)
            drawRect(Color.Black.copy(alpha = 0.15f))
            var y = size.height * 0.08f
            while (y < size.height * 0.95f) {
                drawRoundRect(wire, Offset(2f, y), androidx.compose.ui.geometry.Size(size.width - 4f, size.width * 0.38f), androidx.compose.ui.geometry.CornerRadius(99f))
                y += size.height / 7f
            }
        }
    } else if (book?.cover == "abstract") {
        // An ink-pour spine: a slice of the pour, shaded into the fold like the leather one.
        Canvas(Modifier.width(14.dp).fillMaxHeight()) {
            pourSlice(book)
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.45f), Color.Transparent)))
        }
    } else Box(Modifier.width(14.dp).fillMaxHeight().background(Brush.horizontalGradient(listOf(leather.copy(alpha = 0.95f), leather, Color.Black.copy(alpha = 0.6f), leather))))
}

@Composable
private fun BlankPage(book: Notebook?) {
    val paper = PaperStyles.of(book)
    val density = LocalDensity.current
    val pitch = with(density) { 24.sp.toPx() }
    Canvas(Modifier.fillMaxSize()) { drawSheet(paper, pitch, top = pitch * 2) }
}

@Composable
private fun PageFace(page: Page?, book: Notebook?, state: AppState, cover: Boolean, onOpen: (String) -> Unit, spiral: Boolean = false, pocket: Boolean = false) {
    when (page) {
        null -> BlankPage(book)
        is Page.Cover -> Box(Modifier.fillMaxSize().clip(RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp))) {
            CoverArt(page.book, Modifier.fillMaxSize())
        }
        is Page.Text -> NotePage(page.note, book, state, spiral, pocket, onOpen, page.blocks, page.part, page.parts)
        is Page.Back -> Box(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)).graphicsLayer { scaleX = -1f }) {
            CoverArt(page.book, Modifier.fillMaxSize(), showTitle = false)
        }
    }
}

/** One note laid out on its paper, read-only. Double-click / long text scrolls inside the page. */
@Composable
private fun NotePage(n: Note, book: Notebook?, state: AppState, spiral: Boolean, pocket: Boolean, onOpen: (String) -> Unit,
                     blocks: List<Block> = n.blocks, part: Int = 1, parts: Int = 1) {
    val p = LocalPalette.current
    val repo = LocalRepo.current
    val platform = LocalPlatform.current
    val density = LocalDensity.current
    val paper = PaperStyles.of(book)
    val ink = PaperStyles.ink(paper, null)
    val family = NoteFonts.family(book?.font)
    val fsize = (book?.fontSize?.takeIf { it in 10..32 } ?: 15).sp
    // As in the editor: rules a whole number of pixels apart, text one rule per line, sitting on its rule.
    val pitch = Ruled.pitchPx(fsize.value, density)
    val pitchSp = Ruled.pitchSp(pitch, density)
    val body = Type.body.copy(fontFamily = family, fontSize = fsize, lineHeight = pitchSp, color = ink, lineHeightStyle = Ruled.lineStyle)
    val titleStyle = Type.title.copy(color = ink, fontSize = (pitchSp.value * 1.12f).sp, lineHeight = (pitchSp.value * 2).sp, lineHeightStyle = Ruled.lineStyle)
    val titleShift = rememberRuleShift(titleStyle, 2, pitch)
    val bodyShift = rememberRuleShift(body, 1, pitch)
    val h1Style = Type.h1.copy(color = ink, fontSize = (pitchSp.value * 0.95f).sp, lineHeight = pitchSp * 2f, lineHeightStyle = Ruled.lineStyle)
    val h1Shift = rememberRuleShift(h1Style, 2, pitch)
    val top = if (spiral) 34.dp else 0.dp
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(if (pocket) 8.dp else 3.dp))) {
        Canvas(Modifier.fillMaxSize()) {
            drawSheet(paper, pitch, top = pitch + top.toPx(), marginX = 30.dp.toPx())
            if (pocket) drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.10f), Color.Transparent), 0f, 18.dp.toPx()))
        }
        if (spiral) Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val wire = Covers.wires.firstOrNull { it.first == book?.wire }?.second ?: Color(0xFFC8CCD2)
            val holes = (size.width / 22.dp.toPx()).toInt().coerceAtLeast(6)
            val gap = size.width / holes
            for (i in 0 until holes) {
                val x = gap * (i + 0.5f)
                drawCircle(Color.Black.copy(alpha = 0.45f), 3.dp.toPx(), Offset(x, size.height * 0.7f))
                drawRoundRect(wire, Offset(x - 2.dp.toPx(), 0f), androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height * 0.75f), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            }
        }
        Column(Modifier.fillMaxSize().padding(top = top).verticalScroll(rememberScrollState())
            .clickable(indication = null, interactionSource = null) { onOpen(n.id) }
            .padding(start = 38.dp, end = 18.dp, top = with(density) { pitch.toDp() }, bottom = 24.dp)) {
            if (part == 1) Text(n.title.ifBlank { "Untitled" }, style = titleStyle,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.onLines(pitch).onRule(titleShift))
            var k = 0
            for (b in blocks) {
                k = if (b is Block.Paragraph && b.style == ParaStyle.NUMBERED) k + 1 else 0
                val onIts = when { b is Block.Paragraph && b.style == ParaStyle.H1 -> h1Shift; b is Block.Paragraph || b is Block.Check -> bodyShift; else -> 0f }
                Box(Modifier.onLines(pitch).onRule(onIts)) {
                    when (b) {
                        is Block.Paragraph -> {
                            val st = when (b.style) {
                                ParaStyle.H1 -> h1Style
                                ParaStyle.H2 -> body.copy(fontWeight = FontWeight.Bold)
                                ParaStyle.QUOTE -> body.copy(fontStyle = FontStyle.Italic, fontFamily = Fonts.display)
                                else -> body
                            }
                            val prefix = when (b.style) { ParaStyle.BULLET -> "•  "; ParaStyle.NUMBERED -> "$k.  "; else -> "" }
                            Text(Spans.annotate(prefix + b.text, b.spans.map { it.copy(start = it.start + prefix.length, end = it.end + prefix.length) }, p), style = st)
                        }
                        is Block.Check -> Row(verticalAlignment = Alignment.Top) {
                            Box(Modifier.height(with(density) { pitch.toDp() }), contentAlignment = Alignment.Center) { CheckBox(b.done) }; Spacer(Modifier.width(10.dp))
                            Text(Spans.annotate(b.text, b.spans, p), style = body.copy(textDecoration = if (b.done) TextDecoration.LineThrough else null, color = if (b.done) ink.copy(alpha = 0.5f) else ink))
                        }
                        is Block.Table -> Column(Modifier.border(1.dp, ink.copy(alpha = 0.2f))) {
                            b.rows.forEachIndexed { r, row ->
                                Row { row.forEach { c -> Text(c, style = body.copy(fontSize = fsize * 0.9f, fontWeight = if (r == 0 && b.header) FontWeight.Bold else FontWeight.Normal),
                                    modifier = Modifier.width(96.dp).border(0.5.dp, ink.copy(alpha = 0.2f)).padding(horizontal = 6.dp, vertical = 2.dp), maxLines = 2) } }
                            }
                        }
                        is Block.Image -> {
                            val bmp = remember(b.blob) { state.images.get(repo, platform, b.blob) }
                            if (bmp != null) Image(bmp, b.caption.ifEmpty { "Picture" }, contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxWidth().aspectRatio(b.width.toFloat().coerceAtLeast(1f) / b.height.coerceAtLeast(1)).clip(RoundedCornerShape(4.dp)))
                        }
                        is Block.Attachment -> Text("File: ${b.name}", style = body.copy(fontStyle = FontStyle.Italic))
                        is Block.Drawing -> InkPreview(b) { onOpen(n.id) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(if (parts > 1) "$part of $parts" + (if (part == parts) " · " + fullTime(n.updatedAt) else "") else fullTime(n.updatedAt),
                style = Type.small.copy(color = ink.copy(alpha = 0.45f), fontFamily = Fonts.hand, fontSize = 15.sp), modifier = Modifier.testTag("page-footer"))
        }
    }
}

/**
 * Splits a note into page-sized parts for the book view, using the same type, sizes and line pitch as [NotePage].
 * Breaks fall between blocks; a paragraph taller than a page breaks between its lines; tables and pictures move whole
 * to the next page. Measured on the device, so changing the page size or the font re-flows it.
 */
internal object Paginate {
    fun split(n: Note, book: Notebook?, box: androidx.compose.ui.unit.IntSize, measurer: androidx.compose.ui.text.TextMeasurer,
              density: androidx.compose.ui.unit.Density): List<List<Block>> = with(density) {
        val spiral = book?.book == "spiral"
        val fsize = (book?.fontSize?.takeIf { it in 10..32 } ?: 15).sp
        val pitch = Ruled.pitchPx(fsize.value, density)
        val pitchSp = Ruled.pitchSp(pitch, density)
        val body = Type.body.copy(fontFamily = NoteFonts.family(book?.font), fontSize = fsize, lineHeight = pitchSp, lineHeightStyle = Ruled.lineStyle)
        val width = (box.width - (38 + 18).dp.toPx()).toInt().coerceAtLeast(40)
        val top = (if (spiral) 34.dp.toPx() else 0f) + pitch
        val footer = 16.dp.toPx() + 15.sp.toPx() * 1.5f + 24.dp.toPx()
        val usable = (box.height - top - footer).coerceAtLeast(pitch * 4)
        fun lines(px: Float) = kotlin.math.ceil(px / pitch).coerceAtLeast(1f) * pitch
        fun measure(text: String, style: androidx.compose.ui.text.TextStyle, w: Int = width) =
            measurer.measure(text, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = w.coerceAtLeast(1)))
        fun styleOf(b: Block.Paragraph) = when (b.style) {
            ParaStyle.H1 -> Type.h1.copy(fontSize = (pitchSp.value * 0.95f).sp, lineHeight = pitchSp * 2f, lineHeightStyle = Ruled.lineStyle)
            ParaStyle.H2 -> body.copy(fontWeight = FontWeight.Bold)
            ParaStyle.QUOTE -> body.copy(fontStyle = FontStyle.Italic, fontFamily = Fonts.display)
            else -> body
        }
        fun height(b: Block): Float = when (b) {
            is Block.Paragraph -> lines(measure((if (b.style == ParaStyle.BULLET || b.style == ParaStyle.NUMBERED) "•  " else "") + b.text, styleOf(b)).size.height.toFloat())
            is Block.Check -> lines(measure(b.text, body, width - 28.dp.roundToPx()).size.height.toFloat())
            is Block.Table -> lines(b.rows.size * (fsize.toPx() * 0.9f * 1.6f * 1.15f + 4.dp.toPx()) + 2.dp.toPx())
            is Block.Image -> lines(width * b.height.coerceAtLeast(1).toFloat() / b.width.coerceAtLeast(1))
            is Block.Attachment -> pitch
            is Block.Drawing -> lines(minOf(width.toFloat(), 620.dp.toPx()) * b.height / b.width.coerceAtLeast(1) + 16.dp.toPx())
        }
        val parts = ArrayList<List<Block>>()
        var cur = ArrayList<Block>()
        var used = lines(measure(n.title.ifBlank { "Untitled" }, Type.title.copy(fontSize = (pitchSp.value * 1.12f).sp, lineHeight = (pitchSp.value * 2).sp, lineHeightStyle = Ruled.lineStyle)).size.height.toFloat().coerceAtMost(pitch * 4))
        fun flush() { parts += cur; cur = ArrayList(); used = 0f }
        val queue = ArrayDeque(n.blocks)
        while (queue.isNotEmpty()) {
            val b = queue.removeFirst()
            val h = height(b)
            if (used + h <= usable) { cur += b; used += h; continue }
            // A paragraph that doesn't fit: as many lines as fit here, the rest on the next page.
            if (b is Block.Paragraph && b.style != ParaStyle.H1) {
                val layout = measure(b.text, styleOf(b))
                val room = ((usable - used) / pitch).toInt()
                if (room >= 2 && layout.lineCount > room) {
                    val cut = layout.getLineEnd(room - 1, visibleEnd = false).coerceIn(1, b.text.length)
                    cur += b.copy(text = b.text.substring(0, cut).trimEnd(), spans = b.spans.mapNotNull { sp -> if (sp.start >= cut) null else sp.copy(end = minOf(sp.end, cut)) })
                    flush()
                    queue.addFirst(b.copy(id = b.id + "~", text = b.text.substring(cut).trimStart(), style = if (b.style == ParaStyle.NUMBERED) ParaStyle.BODY else b.style,
                        spans = b.spans.mapNotNull { sp -> if (sp.end <= cut) null else sp.copy(start = maxOf(0, sp.start - cut), end = sp.end - cut) }.let { list ->
                            val shift = b.text.substring(cut).length - b.text.substring(cut).trimStart().length
                            list.mapNotNull { sp -> val st = (sp.start - shift).coerceAtLeast(0); val en = sp.end - shift; if (en > st) sp.copy(start = st, end = en) else null }
                        }))
                    continue
                }
            }
            // Anything else moves whole to the next page (a picture or table taller than a page gets one to itself).
            if (cur.isNotEmpty()) flush()
            cur += b; used += h
        }
        if (cur.isNotEmpty() || parts.isEmpty()) parts += cur
        parts
    }
}
