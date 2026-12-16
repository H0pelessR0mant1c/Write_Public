package app.write.ui

import androidx.compose.foundation.layout.width

import androidx.compose.foundation.layout.Spacer

import kotlinx.coroutines.launch

import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.write.core.model.Block
import app.write.core.model.InkPoint
import app.write.core.model.InkTool
import app.write.core.model.Paper
import app.write.core.model.Stroke
import app.write.core.model.StrokeCodec
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/** Drawings always sit on a light page, so ink looks the same on every device and theme. */
val PAGE = Color(0xFFFAF8F2)
private val RULE = Color(0xFFD9D3C4)

val inkColors = listOf(0xFF1B1B1B, 0xFF1F4FA8, 0xFFB3261E, 0xFF2E7D32, 0xFF7B4FB0, 0xFFE8A000)

/** Draws strokes scaled from canvas units to pixels. */
fun DrawScope.drawInk(strokes: List<Stroke>, scale: Float, decoded: Map<Stroke, List<InkPoint>> = emptyMap()) {
    for (s in strokes) drawStroke(s, decoded[s] ?: StrokeCodec.decode(s.points), scale)
}

fun DrawScope.drawStroke(s: Stroke, pts: List<InkPoint>, scale: Float) {
    if (pts.isEmpty()) return
    val base = Color(s.color.toInt())
    val brush = s.brush.ifEmpty { Pens.legacy(s.tool) }
    val color = when (brush) { "highlighter" -> base.copy(alpha = 0.35f); "pencil" -> base.copy(alpha = 0.8f); "watercolour" -> base.copy(alpha = 0.45f); else -> base }
    val cap = if (brush == "highlighter") StrokeCap.Square else StrokeCap.Round
    if (pts.size == 1) { drawCircle(color, s.width * scale / 2, Offset(pts[0].x * scale, pts[0].y * scale)); return }
    for (i in 1 until pts.size) {
        val a = pts[i - 1]; val b = pts[i]
        val dx = b.x - a.x; val dy = b.y - a.y
        val len = hypot(dx, dy).coerceAtLeast(0.001f)
        fun nib(angle: Double, thin: Float, thick: Float): Float {
            val ang = atan2(dy.toDouble(), dx.toDouble()) - angle
            return s.width * (thin + thick * abs(sin(ang)).toFloat())
        }
        val w = when (brush) {
            "fountain" -> s.width * (0.55f + 0.7f * b.pressure)
            "ballpoint" -> s.width * 0.8f
            "pencil" -> s.width * (0.6f + 0.5f * b.pressure)
            // A broad nib held at 45°: thick across the nib, thin along it.
            "broadnib" -> nib(Math.PI / 4, 0.25f, 1.1f) * (0.6f + 0.6f * b.pressure)
            "quill" -> nib(Math.PI / 6, 0.3f, 0.8f) * (0.7f + 0.5f * b.pressure)
            // Copperplate: hairline upstrokes, swelling on downstrokes as the pointed nib opens.
            "pointed" -> s.width * (0.18f + (if (dy > 0) 1.9f * (dy / len) else 0f) * (0.4f + 0.9f * b.pressure))
            // Chinese brush: pressure spreads the hairs, speed thins the line.
            "brush" -> s.width * (0.35f + 2.4f * b.pressure) * (1.15f - minOf(0.6f, len / 40f))
            "watercolour" -> s.width * (1.2f + 1.2f * b.pressure)
            else -> s.width
        }
        drawLine(color, Offset(a.x * scale, a.y * scale), Offset(b.x * scale, b.y * scale), strokeWidth = w * scale, cap = cap,
            blendMode = if (brush == "highlighter" || brush == "watercolour") BlendMode.Multiply else BlendMode.SrcOver)
    }
}

/** The nine pens: key, name, the 1.0–1.2 tool older copies draw it with, and a default width. */
object Pens {
    class Pen(val key: String, val label: String, val tool: InkTool, val width: Float)
    val all = listOf(
        Pen("fountain", "Fountain pen", InkTool.PEN, 3f), Pen("ballpoint", "Ballpoint", InkTool.PEN, 2.5f), Pen("pencil", "Pencil", InkTool.PENCIL, 2.5f),
        Pen("broadnib", "Broad nib", InkTool.CALLIGRAPHY, 6f), Pen("pointed", "Pointed nib", InkTool.PEN, 5f), Pen("brush", "Chinese brush", InkTool.PEN, 5f),
        Pen("quill", "Quill", InkTool.CALLIGRAPHY, 5f), Pen("marker", "Marker", InkTool.MARKER, 6f), Pen("highlighter", "Highlighter", InkTool.HIGHLIGHTER, 16f),
    )
    fun of(key: String) = all.firstOrNull { it.key == key } ?: all[0]
    fun legacy(t: InkTool) = when (t) { InkTool.PEN -> "fountain"; InkTool.PENCIL -> "pencil"; InkTool.MARKER -> "marker"; InkTool.HIGHLIGHTER -> "highlighter"; InkTool.CALLIGRAPHY -> "broadnib" }
}

/** Practice sheets: 米字格 / 田字格 cells for Chinese characters, slanted guide lines for copperplate. */
fun DrawScope.drawGuide(guide: String, scale: Float, w: Int, h: Int) {
    val red = Color(0x80C8463C)
    val faint = Color(0x40C8463C)
    val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
    when (guide) {
        "mi", "tian" -> {
            val cell = 250f * scale
            var y = 0f
            while (y + cell <= h * scale + 1) {
                var x = 0f
                while (x + cell <= w * scale + 1) {
                    drawRect(red, Offset(x, y), androidx.compose.ui.geometry.Size(cell, cell), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6f))
                    drawLine(faint, Offset(x + cell / 2, y), Offset(x + cell / 2, y + cell), 1f, pathEffect = dash)
                    drawLine(faint, Offset(x, y + cell / 2), Offset(x + cell, y + cell / 2), 1f, pathEffect = dash)
                    if (guide == "mi") {
                        drawLine(faint, Offset(x, y), Offset(x + cell, y + cell), 1f, pathEffect = dash)
                        drawLine(faint, Offset(x + cell, y), Offset(x, y + cell), 1f, pathEffect = dash)
                    }
                    x += cell
                }
                y += cell
            }
        }
        "copperplate" -> {
            val blue = Color(0x592F5DA8)
            val x = 40f * scale
            val unit = 36f * scale                  // x-height; ascender and descender are two units each (3:2 ratio of copperplate)
            var base = unit * 3.4f
            while (base + unit * 2 < h * scale) {
                drawLine(blue, Offset(0f, base - unit * 3), Offset(w * scale, base - unit * 3), 0.8f)
                drawLine(blue, Offset(0f, base - unit), Offset(w * scale, base - unit), 1.2f)
                drawLine(blue, Offset(0f, base), Offset(w * scale, base), 1.6f)
                drawLine(blue, Offset(0f, base + unit * 2), Offset(w * scale, base + unit * 2), 0.8f)
                base += unit * 7
            }
            // 55° slant lines.
            val dx = h * scale / kotlin.math.tan(Math.toRadians(55.0)).toFloat()
            var sx = -dx
            while (sx < w * scale) { drawLine(Color(0x262F5DA8), Offset(sx + dx, 0f), Offset(sx, h * scale), 0.8f); sx += 60f * scale }
        }
    }
}

fun DrawScope.drawPaper(paper: Paper, scale: Float, w: Int, h: Int) {
    drawRect(PAGE)
    val step = 40f * scale
    when (paper) {
        Paper.LINED -> { var y = step * 2; while (y < h * scale) { drawLine(RULE, Offset(0f, y), Offset(w * scale, y), 1f); y += step } }
        Paper.GRID -> {
            var y = step; while (y < h * scale) { drawLine(RULE, Offset(0f, y), Offset(w * scale, y), 1f); y += step }
            var x = step; while (x < w * scale) { drawLine(RULE, Offset(x, 0f), Offset(x, h * scale), 1f); x += step }
        }
        Paper.DOTTED -> { var y = step; while (y < h * scale) { var x = step; while (x < w * scale) { drawCircle(RULE, 1.6f, Offset(x, y)); x += step }; y += step } }
        Paper.PLAIN -> {}
    }
}

/** How a drawing looks inside a note: tap to open it full screen. */
@Composable
fun InkPreview(b: Block.Drawing, onOpen: () -> Unit) {
    val p = LocalPalette.current
    val decoded = remember(b.strokes) { b.strokes.associateWith { StrokeCodec.decode(it.points) } }
    Column(Modifier.padding(vertical = 8.dp)) {
        Box(Modifier.widthIn(max = 620.dp).fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).clip(RoundedCornerShape(6.dp))
            .border(1.dp, p.line, RoundedCornerShape(6.dp)).clickable(onClick = onOpen).testTag("ink-preview")) {
            Canvas(Modifier.fillMaxSize()) {
                val scale = size.width / b.width
                drawPaper(b.paper, scale, b.width, b.height)
                drawGuide(b.guide, scale, b.width, b.height)
                drawInk(b.strokes, scale, decoded)
            }
            if (b.strokes.isEmpty()) Text(if (b.guide.isNotEmpty()) "Tap to practise" else "Tap to draw or write by hand", style = Type.small, color = Color(0xFF8A8270), modifier = Modifier.align(Alignment.Center))
        }
    }
}

/**
 * Full-screen drawing. Pressure comes from the pen (M-Pencil and other styluses report it like any Android stylus).
 * Palm rejection: once a pen touches the page, finger touches stop drawing (fingers scroll instead).
 */
@Composable
fun InkEditor(initial: Block.Drawing, onDone: (Block.Drawing) -> Unit, onRemove: () -> Unit, onChange: ((Block.Drawing) -> Unit)? = null, title: String? = null) {
    val p = LocalPalette.current
    val strokes = remember { mutableStateListOf<Stroke>().apply { addAll(initial.strokes) } }
    val redo = remember { mutableStateListOf<Stroke>() }
    val cache = remember { HashMap<Stroke, List<InkPoint>>() }
    val practice = initial.guide.isNotEmpty()
    var pen by remember { mutableStateOf(if (initial.guide == "copperplate") "pointed" else if (practice) "brush" else "fountain") }
    var erasing by remember { mutableStateOf(false) }
    var color by remember { mutableStateOf(inkColors[0]) }
    var width by remember { mutableStateOf(Pens.of(pen).width) }
    var paper by remember { mutableStateOf(initial.paper) }
    var height by remember { mutableStateOf(initial.height) }
    var guide by remember { mutableStateOf(initial.guide) }
    var penSeen by remember { mutableStateOf(false) }
    val current = remember { mutableStateListOf<InkPoint>() }
    var currentPen by remember { mutableStateOf(pen) }
    var menu by remember { mutableStateOf(false) }
    var penMenu by remember { mutableStateOf(false) }
    /** Shape tool: "" (free hand), "line", "rect" or "ellipse". Drag from one corner to the other. */
    var shape by remember { mutableStateOf("") }
    val w = initial.width

    var text by remember { mutableStateOf(initial.text) }
    var reading by remember { mutableStateOf(false) }
    val platform = LocalPlatform.current
    val ocr = platform.ocr
    val scope = rememberCoroutineScope()
    fun result() = initial.copy(strokes = strokes.toList(), paper = paper, height = height, text = text, guide = guide)
    platform.BackHandler(onChange == null) { onDone(result()) }
    // Split view: every finished stroke is kept straight away, so the note on the left always has the drawing.
    if (onChange != null) androidx.compose.runtime.LaunchedEffect(strokes.size, paper, height, text, guide) {
        if (strokes.toList() != initial.strokes || paper != initial.paper || height != initial.height || text != initial.text) onChange(result())
    }
    fun eraseAt(x: Float, y: Float) {
        val r = 12f
        val hit = strokes.filter { s -> (cache.getOrPut(s) { StrokeCodec.decode(s.points) }).any { hypot(it.x - x, it.y - y) < r + s.width } }
        if (hit.isNotEmpty()) { strokes.removeAll(hit); redo.clear() }
    }

    Column(Modifier.fillMaxSize().background(p.bg)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(if (onChange != null) Icons.close else Icons.back, if (onChange != null) "Close split" else "Done", onClick = { onDone(result()) })
            Text(title ?: if (practice) "Practice" else "Drawing", style = Type.label, color = p.fg, modifier = Modifier.weight(1f).padding(start = 4.dp))
            IconButton(Icons.undo, "Undo", size = 38.dp, enabled = strokes.isNotEmpty()) { redo.add(strokes.removeAt(strokes.size - 1)) }
            IconButton(Icons.redo, "Redo", size = 38.dp, enabled = redo.isNotEmpty()) { strokes.add(redo.removeAt(redo.size - 1)) }
            if (ocr != null) IconButton(Icons.text, if (reading) "Reading…" else "Read handwriting", size = 38.dp, enabled = !reading && strokes.isNotEmpty()) {
                reading = true
                val snapshot = strokes.toList()
                scope.launch {
                    text = try { InkRaster.render(snapshot, w, height)?.let { ocr.recognise(it) }.orEmpty().trim() } catch (_: Exception) { "" }
                    reading = false
                }
            }
            Box {
                IconButton(Icons.more, "More", size = 38.dp) { menu = true }
                androidx.compose.material3.DropdownMenu(menu, { menu = false }, containerColor = p.s1) {
                    @Composable fun item(l: String, danger: Boolean = false, f: () -> Unit) = androidx.compose.material3.DropdownMenuItem(
                        text = { Text(l, color = if (danger) p.danger else p.fg, style = Type.body) }, onClick = { menu = false; f() })
                    listOf(Paper.PLAIN to "Plain page", Paper.LINED to "Lined page", Paper.GRID to "Grid page", Paper.DOTTED to "Dotted page").forEach { (pp, l) ->
                        item((if (paper == pp && guide.isEmpty()) "✓ " else "") + l) { paper = pp; guide = "" }
                    }
                    item((if (guide == "mi") "✓ " else "") + "米字格 practice") { guide = "mi"; paper = Paper.PLAIN }
                    item((if (guide == "tian") "✓ " else "") + "田字格 practice") { guide = "tian"; paper = Paper.PLAIN }
                    item((if (guide == "copperplate") "✓ " else "") + "Copperplate guide") { guide = "copperplate"; paper = Paper.PLAIN }
                    item("Longer page") { height = minOf(height + 400, 6000) }
                    item("Clear page") { redo.clear(); strokes.clear() }
                    item("Remove drawing", danger = true, f = onRemove)
                }
            }
        }
        if (text.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Read as: ", style = Type.small, color = p.muted)
            Text(text.replace('\n', ' '), style = Type.small, color = p.fg, modifier = Modifier.weight(1f), maxLines = 2)
            Spacer(Modifier.width(8.dp))
            Tag("Searchable", icon = Icons.search, color = p.ok)
            Spacer(Modifier.width(6.dp))
            Pill("Clear") { text = "" }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxSize().verticalScroll(scroll, enabled = true).padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.widthIn(max = 1100.dp).fillMaxWidth().aspectRatio(w.toFloat() / height).clip(RoundedCornerShape(4.dp))
                    .drawBehind { drawPaper(paper, size.width / w, w, height) }) {
                    // The model to trace, faded, in the first cell / on the first line.
                    if (guide.isNotEmpty() && initial.model.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxSize()) {
                        val unit = maxWidth / w.toFloat()
                        if (guide == "copperplate") Text(initial.model, style = Type.body.copy(fontFamily = NoteFonts.family("pinyon"), fontSize = androidx.compose.ui.unit.TextUnit(unit.value * 120f, androidx.compose.ui.unit.TextUnitType.Sp)),
                            color = Color(0x2E1B1B1B), modifier = Modifier.padding(start = unit * 60f, top = unit * 0f))
                        else Box(Modifier.size(unit * 250f), contentAlignment = Alignment.Center) {
                            Text(initial.model.take(1), style = Type.body.copy(fontFamily = NoteFonts.family("kaishu"), fontSize = androidx.compose.ui.unit.TextUnit(unit.value * 190f, androidx.compose.ui.unit.TextUnitType.Sp)),
                                color = Color(0x2E1B1B1B))
                        }
                    }
                    Canvas(Modifier.fillMaxSize().testTag("ink-canvas").pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val type = down.type
                            if (type == PointerType.Stylus || type == PointerType.Eraser) penSeen = true
                            // Palm rejection: with a pen in use, fingers don't draw.
                            if (type == PointerType.Touch && penSeen) return@awaitEachGesture
                            val scale = size.width / w.toFloat()
                            val eraser = erasing || type == PointerType.Eraser
                            fun pt(o: Offset, pr: Float) = InkPoint(o.x / scale, o.y / scale, if (type == PointerType.Stylus) pr.coerceIn(0.05f, 1f) else 0.6f)
                            down.consume()
                            current.clear(); currentPen = pen
                            val start = pt(down.position, 0.6f)
                            val shaping = shape.isNotEmpty() && !eraser
                            if (eraser) eraseAt(down.position.x / scale, down.position.y / scale) else current.add(if (shaping) start else pt(down.position, down.pressure))
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                c.consume()
                                if (eraser) eraseAt(c.position.x / scale, c.position.y / scale)
                                else if (shaping) { val e = pt(c.position, 0.6f); current.clear(); current.addAll(Shapes.points(shape, start, e)) }
                                else {
                                    val np = pt(c.position, c.pressure)
                                    val last = current.lastOrNull()
                                    if (last == null || hypot(np.x - last.x, np.y - last.y) > 0.8f) current.add(np)
                                }
                            }
                            if (!eraser && current.isNotEmpty()) {
                                val s = Stroke(Pens.of(currentPen).tool, color, width, StrokeCodec.encode(current.toList()), brush = currentPen)
                                cache[s] = current.toList()
                                strokes.add(s); redo.clear()
                            }
                            current.clear()
                        }
                    }) {
                        val scale = size.width / w
                        // The page itself sits under the model text, so paper is drawn by the box behind.
                        drawGuide(guide, scale, w, height)
                        drawInk(strokes, scale, cache)
                        if (current.isNotEmpty()) drawStroke(Stroke(Pens.of(currentPen).tool, color, width, "", brush = currentPen), current.toList(), scale)
                    }
                }
            }
            // Floating pen toolbar (the concept's pill at the bottom of the page).
            Row(Modifier.align(Alignment.BottomCenter).padding(12.dp).clip(RoundedCornerShape(99.dp)).background(p.s1).border(1.dp, p.line, RoundedCornerShape(99.dp))
                .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(Icons.shapes, when (shape) { "line" -> "Shape: straight line"; "rect" -> "Shape: rectangle"; "ellipse" -> "Shape: ellipse"; else -> "Shapes" },
                    size = 38.dp, on = shape.isNotEmpty()) {
                    erasing = false
                    shape = when (shape) { "" -> "line"; "line" -> "rect"; "rect" -> "ellipse"; else -> "" }
                }
                if (shape.isNotEmpty()) Text(when (shape) { "line" -> "Line"; "rect" -> "Box"; else -> "Oval" }, style = Type.small, color = p.muted)
                Box {
                    Row(Modifier.clip(RoundedCornerShape(99.dp)).background(if (!erasing) p.pill else Color.Transparent).clickable { penMenu = true; erasing = false }
                        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (pen == "highlighter") Icons.highlighter else if (pen == "brush") Icons.brush else Icons.pen, if (!erasing) p.onPill else p.fg, 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(Pens.of(pen).label, style = Type.label, color = if (!erasing) p.onPill else p.fg, maxLines = 1)
                    }
                    androidx.compose.material3.DropdownMenu(penMenu, { penMenu = false }, containerColor = p.s1) {
                        Pens.all.forEach { pe ->
                            androidx.compose.material3.DropdownMenuItem(text = { Text(pe.label, color = p.fg, style = Type.body) },
                                leadingIcon = { Canvas(Modifier.size(width = 44.dp, height = 18.dp)) {
                                    val pts = (0..20).map { i -> InkPoint(2f + i * 2f, 9f + 6f * kotlin.math.sin(i / 3.0).toFloat(), 0.4f + 0.5f * kotlin.math.sin(i / 6.0).toFloat().let { kotlin.math.abs(it) }) }
                                    drawStroke(Stroke(pe.tool, color, pe.width * 0.5f, "", brush = pe.key), pts, density)
                                } },
                                onClick = { penMenu = false; pen = pe.key; width = pe.width; erasing = false })
                        }
                    }
                }
                IconButton(Icons.eraser, "Eraser", size = 36.dp, on = erasing) { erasing = !erasing }
                inkColors.forEach { c ->
                    Box(Modifier.size(24.dp).clip(RoundedCornerShape(99.dp)).background(Color(c.toInt()))
                        .then(if (c == color) Modifier.border(2.dp, p.fg, RoundedCornerShape(99.dp)) else Modifier).clickable { color = c; erasing = false })
                }
                val base = Pens.of(pen).width
                listOf(0.5f, 1f, 2f).forEach { k ->
                    val on = kotlin.math.abs(width - base * k) < 0.01f
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(99.dp)).then(if (on) Modifier.background(p.s2) else Modifier).clickable { width = base * k }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size((4 + 5 * k).dp).clip(RoundedCornerShape(99.dp)).background(p.fg))
                    }
                }
            }
        }
    }
}

/** Straight lines, boxes and ovals, as ordinary strokes so they render, erase and sync like hand drawing. */
object Shapes {
    fun points(kind: String, a: InkPoint, b: InkPoint): List<InkPoint> {
        fun seg(x0: Float, y0: Float, x1: Float, y1: Float, out: MutableList<InkPoint>) {
            val n = (hypot(x1 - x0, y1 - y0) / 6f).toInt().coerceIn(1, 400)
            for (i in 0..n) { val t = i / n.toFloat(); out += InkPoint(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, 0.6f) }
        }
        val out = ArrayList<InkPoint>()
        when (kind) {
            "line" -> seg(a.x, a.y, b.x, b.y, out)
            "rect" -> { seg(a.x, a.y, b.x, a.y, out); seg(b.x, a.y, b.x, b.y, out); seg(b.x, b.y, a.x, b.y, out); seg(a.x, b.y, a.x, a.y, out) }
            "ellipse" -> {
                val cx = (a.x + b.x) / 2; val cy = (a.y + b.y) / 2; val rx = kotlin.math.abs(b.x - a.x) / 2; val ry = kotlin.math.abs(b.y - a.y) / 2
                val n = ((rx + ry) / 3f).toInt().coerceIn(24, 360)
                for (i in 0..n) { val t = i * 2 * PI / n; out += InkPoint(cx + (kotlin.math.cos(t) * rx).toFloat(), cy + (kotlin.math.sin(t) * ry).toFloat(), 0.6f) }
            }
            else -> { out += a; out += b }
        }
        return out
    }
}
