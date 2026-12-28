package app.write.ui

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.write.core.model.Notebook
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.coroutines.launch

/**
 * Abstract covers: an acrylic pour drawn by Write, not stored as a picture. Smooth noise is warped by itself twice
 * (the way paint folds into itself), mapped onto the palette's colours, with thin dark veins where colours meet and a
 * soft gloss. Each notebook has its own seed, so no two covers are alike. Each pour is drawn once, as a master at 720p
 * and a bit, in the background; smaller covers (lists, shelf, sidebar) are scaled down from it. Only the pours on your
 * notebooks (and the one being tried in the studio) are kept; others are dropped at once.
 */
object Pour {
    /** Palettes, dark to light. "own" is built from the notebook's colour. */
    val palettes: List<Pair<String, String>> = listOf(
        "ink" to "Ink", "ocean" to "Ocean", "ember" to "Ember", "moss" to "Moss", "dusk" to "Dusk", "sunrise" to "Sunrise",
        "burgundy" to "Burgundy", "emerald" to "Emerald", "sapphire" to "Sapphire", "rosequartz" to "Rose quartz", "graphite" to "Graphite", "own" to "Your colour",
        "mix" to "Your mix",
    )

    /**
     * Your own mix: four colours picked by the person, kept in the notebook's finish as "mix:#RRGGBB,…" so it syncs
     * with the notebook (older copies of Write that don't know it pour from the notebook's colour instead). The
     * colours pour from darkest to lightest whatever order they were picked in.
     */
    const val MIX = "mix"
    fun isMix(finish: String) = finish == MIX || finish.startsWith("$MIX:")
    fun mixOf(finish: String): List<Color>? {
        if (!finish.startsWith("$MIX:")) return null
        val cs = finish.removePrefix("$MIX:").split(',').mapNotNull { hexColor(it.trim()) }
        return cs.takeIf { it.size == 4 }
    }
    fun mixKey(cs: List<Color>): String = "$MIX:" + cs.joinToString(",") { toHex(it) }
    fun toHex(c: Color): String = "#%02X%02X%02X".format((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())
    /** A mix's colours in pouring order, darkest first. */
    fun ordered(cs: List<Color>): List<Color> = cs.sortedBy { it.luminance() }

    private val colours = mapOf(
        "ink" to listOf(0xFF0E0E10, 0xFF8E8780, 0xFFA27D96, 0xFFF4F1EC),
        "ocean" to listOf(0xFF0B2E4A, 0xFF1F6F8B, 0xFF9BD3D0, 0xFFF1F6F4),
        "ember" to listOf(0xFF2A0F0A, 0xFFB3361F, 0xFFF08A3A, 0xFFF7D08A),
        "moss" to listOf(0xFF1E2A16, 0xFF55703A, 0xFFA9B97E, 0xFFE6E2C8),
        "dusk" to listOf(0xFF1D1A3A, 0xFF5B4B8A, 0xFFC27BA0, 0xFFF2C4A8),
        "sunrise" to listOf(0xFF7A5A2E, 0xFFD9B77E, 0xFFF2E3C2, 0xFFFFF8EA),
        "burgundy" to listOf(0xFF1A0A0D, 0xFF5E1A27, 0xFFA8455E, 0xFFE8B4BE),
        "emerald" to listOf(0xFF0B2A1E, 0xFF1F7A55, 0xFF6CC5A0, 0xFFF4F7F2),
        "sapphire" to listOf(0xFF0A1633, 0xFF1F4E9C, 0xFF7FA6E8, 0xFFE8EEF8),
        "rosequartz" to listOf(0xFFC98E9E, 0xFFE7B8C0, 0xFFF7E1E3, 0xFFFFFFFF),
        "graphite" to listOf(0xFF141416, 0xFF4A4A4F, 0xFF9A9AA0, 0xFFD8D8DC),
    )

    fun colours(key: String, base: Color): List<Color> = colours[key]?.map { Color(it) }
        ?: mixOf(key)?.let { ordered(it) }
        ?: listOf(lerp(base, Color.Black, 0.65f), base, lerp(base, Color.White, 0.45f), lerp(base, Color.White, 0.9f))

    /**
     * The most involved part of a pour: a tall, narrow window (the shape of the bar beside a note) where its colours
     * and veins mix the most, as fractions of the cover, and that window's own colour for places that take one
     * colour only (chips, the widget). Found on a small copy of the pour, once per pour.
     */
    class Slice(val x: Float, val y: Float, val w: Float, val h: Float, val colour: Color)

    private val slices = HashMap<String, Slice>()

    fun slice(b: Notebook): Slice {
        val id = keyOf(b)
        synchronized(slices) { slices[id]?.let { return it } }
        val gw = 48; val gh = 68
        val pal = colours(Covers.finish(b).ifEmpty { "ink" }, hexColor(b.color) ?: Color(0xFF8A3329))
        val px = render(seedOf(b), pal, gw, gh)
        fun c(i: Int) = Color(px[i])
        // How much each cell differs from its right and lower neighbours: high where colours meet and veins run.
        val busy = FloatArray(gw * gh)
        for (y in 0 until gh) for (x in 0 until gw) {
            val a = c(y * gw + x)
            fun d(o: Color) = kotlin.math.abs(a.red - o.red) + kotlin.math.abs(a.green - o.green) + kotlin.math.abs(a.blue - o.blue)
            busy[y * gw + x] = (if (x + 1 < gw) d(c(y * gw + x + 1)) else 0f) + (if (y + 1 < gh) d(c((y + 1) * gw + x)) else 0f)
        }
        fun chroma(o: Color): Float { val mx = maxOf(o.red, o.green, o.blue); val mn = minOf(o.red, o.green, o.blue); return (mx - mn) * (1f - kotlin.math.abs((mx + mn) / 2f - 0.55f) * 1.6f) }
        val ww = 4; val wh = gh / 2
        var best = -1f; var bx = 0; var by = 0
        for (y in 0..gh - wh step 2) for (x in 1..gw - ww - 1) {
            var e = 0f; var col = 0f
            for (yy in y until y + wh) for (xx in x until x + ww) { val k = yy * gw + xx; e += busy[k]; col += chroma(c(k)).coerceAtLeast(0f) }
            // Involved: lots of change, and colour in it (not just dark-on-light veins).
            val score = e + 0.6f * col
            if (score > best) { best = score; bx = x; by = y }
        }
        // Its colour: the most colourful quarter of the window, averaged.
        val cells = (by until by + wh).flatMap { yy -> (bx until bx + ww).map { xx -> c(yy * gw + xx) } }.sortedByDescending(::chroma)
        val top = cells.take(maxOf(1, cells.size / 4))
        val colour = Color(top.sumOf { it.red.toDouble() }.toFloat() / top.size, top.sumOf { it.green.toDouble() }.toFloat() / top.size, top.sumOf { it.blue.toDouble() }.toFloat() / top.size)
        val out = Slice(bx / gw.toFloat(), by / gh.toFloat(), ww / gw.toFloat(), wh / gh.toFloat(), colour)
        synchronized(slices) { if (slices.size > 64) slices.clear(); slices[id] = out }
        return out
    }

    /** The colour a notebook shows as where only one colour fits: its pour's most involved part, or its own colour. */
    fun accentOf(b: Notebook): Color = if (b.cover == "abstract") slice(b).colour else parseColor(b.color)

    fun seedOf(b: Notebook) = if (b.seed != 0) b.seed else b.id.hashCode()

    /** Which pour a notebook has: its palette, seed and colour. */
    fun keyOf(b: Notebook) = "${Covers.finish(b).ifEmpty { "ink" }}|${seedOf(b)}|${b.color}"

    /** A coarse stand-in, drawn straight away (a few milliseconds) while the master is drawn in the background. */
    private val standIns = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 48
    }

    private fun standIn(b: Notebook): ImageBitmap {
        val id = keyOf(b)
        synchronized(standIns) { standIns[id]?.let { return it } }
        val w = 40; val h = 56
        val px = render(seedOf(b), colours(Covers.finish(b).ifEmpty { "ink" }, hexColor(b.color) ?: Color(0xFF8A3329)), w, h)
        val bmp = ImageBitmap(w, h)
        val canvas = androidx.compose.ui.graphics.Canvas(bmp)
        val paint = Paint()
        for (y in 0 until h) for (x in 0 until w) { paint.color = Color(px[y * w + x]); canvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint) }
        synchronized(standIns) { standIns[id] = bmp }
        return bmp
    }

    /** The pour as ARGB pixels, [w] × [h]. Pure arithmetic, so it's the same on every device for the same seed. */
    fun render(seed: Int, pal: List<Color>, w: Int, h: Int): IntArray = IntArray(w * h).also { renderRows(seed, pal, w, h, 0, h, it) }

    /** Rows [from] until [to] of the pour into [out] (so a large one can be drawn on several cores at once). */
    fun renderRows(seed: Int, pal: List<Color>, w: Int, h: Int, from: Int, to: Int, out: IntArray) {
        val ox = (seed and 0xFFF) * 0.37f; val oy = ((seed ushr 12) and 0xFFF) * 0.29f
        val stops = floatArrayOf(0.30f, 0.52f, 0.72f)
        // The value at the pixel to the left and above, so a vein is never thinner than the colour's change across a
        // pixel (otherwise, drawn large, veins break into dots).
        var above = FloatArray(w) { Float.NaN }; var row = FloatArray(w)
        for (y in from until to) { var left = Float.NaN; for (x in 0 until w) {
            val u = x / w.toFloat() * 2.2f + ox; val v = y / h.toFloat() * 3.1f + oy
            // Domain warping: q, then r from q, then the final value from r.
            val qx = fbm(u, v, seed); val qy = fbm(u + 5.2f, v + 1.3f, seed)
            val rx = fbm(u + 4f * qx + 1.7f, v + 4f * qy + 9.2f, seed); val ry = fbm(u + 4f * qx + 8.3f, v + 4f * qy + 2.8f, seed)
            val f = fbm(u + 4f * rx, v + 4f * ry, seed)
            // Palette: four colours along f, nudged by the warp so bands curl.
            val t = (f * 0.85f + rx * 0.15f).coerceIn(0f, 1f)
            var c = when {
                t < stops[0] -> lerp(pal[0], pal[1], smooth(t / stops[0]) * 0.35f)
                t < stops[1] -> lerp(pal[1], pal[2], smooth((t - stops[0]) / (stops[1] - stops[0])))
                t < stops[2] -> lerp(pal[2], pal[3], smooth((t - stops[1]) / (stops[2] - stops[1])))
                else -> lerp(pal[3], pal[2], smooth((t - stops[2]) / (1f - stops[2])) * 0.25f)
            }
            // Veins: thin dark lines where colours meet.
            val step = maxOf(if (left.isNaN()) 0f else abs(t - left), if (above[x].isNaN()) 0f else abs(t - above[x]))
            val band = maxOf(0.012f, step * 0.9f)
            val d = stops.minOf { abs(t - it) }
            if (d < band) c = lerp(c, lerp(pal[0], Color.Black, 0.5f), (1f - d / band) * 0.55f * (0.012f / band).coerceAtLeast(0.45f))
            left = t; row[x] = t
            // Soft gloss from the top left.
            val g = (1f - (x / w.toFloat() * 0.8f + y / h.toFloat() * 0.6f)).coerceIn(0f, 1f)
            c = lerp(c, Color.White, g * g * 0.10f)
            out[y * w + x] = (0xFF shl 24) or ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()
        }; val swap = above; above = row; row = swap }
    }

    // ---- one master per pour, at 720p and a bit (a book open on a laptop), scaled down for everything smaller ----

    /** The master's size: enough for a cover filling a 720p-plus page; anything smaller is scaled down from it. */
    const val MASTER_W = 768
    const val MASTER_H = 1086

    /** Turns pixels into an image on this platform (set by the app; via PNG, which every platform decodes). */
    @Volatile var make: ((Argb) -> ImageBitmap?)? = null
    /** Bumped when a master is ready, so covers showing the stand-in draw again. */
    val ready = androidx.compose.runtime.mutableIntStateOf(0)
    /** At most 8 masters (about 3 MB each) at once, the most recently shown; the small scaled copies stay. */
    private val masters = object : LinkedHashMap<String, ImageBitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 8
    }
    /** Scaled copies of a master, by "key|width". */
    private val scaled = HashMap<String, ImageBitmap>()
    private val pending = java.util.Collections.synchronizedSet(HashSet<String>())
    private val work = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    /** Pours on your notebooks, and the one being tried in the notebook studio: only these are kept. */
    @Volatile var kept: Set<String> = emptySet(); private set
    @Volatile var preview: String? = null

    /** Keeps the masters (and their scaled copies) of [inUse] and the studio's preview; the rest are dropped at once. */
    fun keepOnly(inUse: Set<String>) {
        kept = inUse
        val keep = inUse + listOfNotNull(preview)
        synchronized(masters) {
            masters.keys.retainAll(keep)
            scaled.keys.removeAll { k -> k.substringBeforeLast('|') !in keep }
        }
        // Covers waiting on a stand-in may now be allowed a master.
        ready.intValue++
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
    }

    private fun master(b: Notebook): ImageBitmap? {
        val id = keyOf(b)
        synchronized(masters) { masters[id]?.let { return it } }
        // Only pours on a notebook (or being tried in the studio) get a master; a swatch keeps its stand-in.
        if (id !in kept && id != preview) return null
        val maker = make ?: return null
        if (pending.add(id)) work.launch {
            try {
                val pal = colours(Covers.finish(b).ifEmpty { "ink" }, hexColor(b.color) ?: Color(0xFF8A3329))
                val px = IntArray(MASTER_W * MASTER_H)
                val parts = Runtime.getRuntime().availableProcessors().coerceIn(1, 6)
                (0 until parts).map { i -> launch { renderRows(seedOf(b), pal, MASTER_W, MASTER_H, MASTER_H * i / parts, MASTER_H * (i + 1) / parts, px) } }.forEach { it.join() }
                val img = maker(Argb(MASTER_W, MASTER_H, px))
                // Dropped meanwhile (a "Pour again" moved on): don't keep it.
                if (img != null && (id in kept || id == preview)) {
                    synchronized(masters) { masters[id] = img }
                    // A plain write from this background thread: Compose's own snapshot manager picks it up on the UI
                    // thread and the covers draw again on the next frame. (Sending apply notifications from here, as
                    // 1.6.0 to 1.6.9 did, ran Compose's change handling on this thread while the UI thread could be
                    // drawing: the likely cause of a rare precondition failure seen once on Windows CI, 27 Dec.)
                    ready.intValue++
                }
            } catch (_: Exception) { } finally { pending.remove(id) }
        }
        return null
    }

    /**
     * The pour for a cover [w] × [h] pixels: the master (or a copy scaled down from it, smoothly) once it's ready;
     * until then a coarse stand-in.
     */
    fun image(b: Notebook, w: Float, h: Float): ImageBitmap {
        if (w < 260f) synchronized(masters) { scaled[keyOf(b) + "|" + (kotlin.math.ceil(w / 32f).toInt() * 32).coerceIn(32, MASTER_W)]?.let { return it } }
        val m = master(b) ?: return standIn(b)
        if (w >= MASTER_W * 0.75f) return m
        // Scaled copies in steps of 32 px, so a few sizes cover every list, shelf and sidebar.
        val tw = (kotlin.math.ceil(w / 32f).toInt() * 32).coerceIn(32, MASTER_W)
        val th = (tw * MASTER_H / MASTER_W)
        val id = keyOf(b) + "|" + tw
        synchronized(masters) { scaled[id]?.let { return it } }
        val out = ImageBitmap(tw, th)
        androidx.compose.ui.graphics.Canvas(out).drawImageRect(m, IntOffset.Zero, IntSize(m.width, m.height), IntOffset.Zero, IntSize(tw, th),
            Paint().apply { filterQuality = FilterQuality.High; isAntiAlias = true })
        synchronized(masters) { if (keyOf(b).let { k -> k in kept || k == preview }) scaled[id] = out }
        return out
    }

    private fun smooth(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * (3 - 2 * x) }

    private fun hash(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777215f
    }

    private fun noise(x: Float, y: Float, seed: Int): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val xf = x - xi; val yf = y - yi
        val a = hash(xi, yi, seed); val b = hash(xi + 1, yi, seed); val c = hash(xi, yi + 1, seed); val d = hash(xi + 1, yi + 1, seed)
        val u = xf * xf * (3 - 2 * xf); val v = yf * yf * (3 - 2 * yf)
        return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v
    }

    private fun fbm(x: Float, y: Float, seed: Int): Float {
        var sum = 0f; var amp = 0.5f; var fx = x; var fy = y
        repeat(4) { sum += amp * noise(fx, fy, seed); fx = fx * 2.02f + 13.1f; fy = fy * 2.03f + 7.7f; amp *= 0.5f }
        return sum / 0.9375f
    }
}

/** Draws the pour filling the cover. */
fun DrawScope.pour(b: Notebook, @Suppress("UNUSED_PARAMETER") small: Boolean) {
    @Suppress("UNUSED_VARIABLE") val tick = Pour.ready.intValue   // draw again once the master is ready
    val bmp = Pour.image(b, size.width, size.height)
    drawImage(bmp, IntOffset.Zero, IntSize(bmp.width, bmp.height), IntOffset.Zero, IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
        filterQuality = FilterQuality.High)
}

/** The most involved part of the pour ([Pour.slice]), filling this area: the bar beside a note, a schedule strip. */
fun DrawScope.pourSlice(b: Notebook) {
    @Suppress("UNUSED_VARIABLE") val tick = Pour.ready.intValue
    val sl = Pour.slice(b)
    // A copy big enough that the slice has at least as many pixels as the area it fills.
    val need = maxOf(size.width / sl.w, size.height / sl.h * Pour.MASTER_W / Pour.MASTER_H)
    val bmp = Pour.image(b, need, need * Pour.MASTER_H / Pour.MASTER_W)
    val sx = (sl.x * bmp.width).toInt(); val sy = (sl.y * bmp.height).toInt()
    val sw = (sl.w * bmp.width).toInt().coerceIn(1, bmp.width - sx); val sh = (sl.h * bmp.height).toInt().coerceIn(1, bmp.height - sy)
    drawImage(bmp, IntOffset(sx, sy), IntSize(sw, sh), IntOffset.Zero, IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
        filterQuality = FilterQuality.High)
}

/**
 * The bar or mark that shows which notebook something is in: a slice of an ink-pour cover's pour, or the notebook's
 * colour; a neutral line for no notebook.
 */
@androidx.compose.runtime.Composable
fun BookMark(b: Notebook?, modifier: androidx.compose.ui.Modifier, shape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.RoundedCornerShape(2.dp)) {
    if (b?.cover == "abstract") androidx.compose.foundation.Canvas(modifier.clip(shape)) { pourSlice(b) }
    else androidx.compose.foundation.layout.Box(modifier.background(bookAccent(b), shape))
}

/** Cover logos, decoded once from the encrypted library and dropped when Write locks. */
object CoverLogos {
    @Volatile var loader: ((String) -> ImageBitmap?)? = null
    private val map = HashMap<String, ImageBitmap?>()
    fun get(id: String): ImageBitmap? = synchronized(map) { if (map.containsKey(id)) map[id] else null }
        ?: loader?.invoke(id)?.also { synchronized(map) { map[id] = it } }
    fun clear() = synchronized(map) { map.clear() }

    /**
     * Prepares a logo picture: kept at most 512 px across; when it sits on one flat colour (all four corners alike) and
     * [removeBackground] is on, that colour becomes transparent. Returns the pixels to store, or null.
     */
    fun prepare(a: Argb, removeBackground: Boolean): Argb {
        val step = maxOf(1, maxOf(a.width, a.height) / 512)
        val w = a.width / step; val h = a.height / step
        val px = IntArray(w * h) { i -> a.px[(i / w) * step * a.width + (i % w) * step] }
        if (removeBackground && flatBackground(px, w, h)) {
            val bg = px[0]
            for (i in px.indices) if (close(px[i], bg, 28)) px[i] = 0
        }
        return Argb(w, h, px)
    }

    fun flatBackground(px: IntArray, w: Int, h: Int): Boolean {
        val corners = listOf(px[0], px[w - 1], px[(h - 1) * w], px[h * w - 1])
        if ((corners[0] ushr 24) < 200) return false
        return corners.all { close(it, corners[0], 18) }
    }

    private fun close(a: Int, b: Int, tol: Int): Boolean =
        abs(((a shr 16) and 0xff) - ((b shr 16) and 0xff)) <= tol && abs(((a shr 8) and 0xff) - ((b shr 8) and 0xff)) <= tol && abs((a and 0xff) - (b and 0xff)) <= tol

}

/** A notebook's colour as shown on this screen: [Pour.accentOf], moved just enough to stand out on the background. */
@androidx.compose.runtime.Composable
fun bookAccent(b: Notebook?): Color {
    val p = LocalPalette.current
    return if (b == null) p.line else p.standOut(Pour.accentOf(b))
}
