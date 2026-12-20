package app.write.ui

import androidx.compose.ui.graphics.drawscope.clipPath

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.write.core.model.Notebook
import app.write.core.model.Paper
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// ---------------------------------------------------------------------------------------------------------------
// Paper
// ---------------------------------------------------------------------------------------------------------------

/** A paper: its colour, ink colour, and how it's ruled. Sizes are real millimetres. */
class PaperStyle(val key: String, val label: String, val page: Color, val ink: Color, val rule: Color, val margin: Color?, val pattern: String,
    /** A surface drawn under the ruling: "linen", "watercolour", "washi", "recycled", "chalk" or none. */
    val texture: String = "")

object PaperStyles {
    private val blueRule = Color(0x592F5DA8)
    private val red = Color(0x80D24646)
    val all = listOf(
        PaperStyle("ivory", "Ivory", Color(0xFFFFFDF7), Color(0xFF1B1B20), blueRule, null, "plain"),
        PaperStyle("lined", "Lined", Color(0xFFFFFDF7), Color(0xFF1B1B20), blueRule, red, "lined"),
        PaperStyle("college", "College ruled", Color(0xFFFBF8F0), Color(0xFF1B1B20), blueRule, red, "lined"),
        PaperStyle("grid", "Grid", Color(0xFFFFFEF9), Color(0xFF1B1B20), Color(0x402F5DA8), null, "grid"),
        PaperStyle("dot", "Dot", Color(0xFFFBF7EE), Color(0xFF1B1B20), Color(0x731E1E28), null, "dot"),
        PaperStyle("engineering", "Engineering", Color(0xFFEFF5E8), Color(0xFF1B1B20), Color(0x664E7A2E), null, "grid"),
        PaperStyle("isometric", "Isometric", Color(0xFFFFFEF9), Color(0xFF1B1B20), Color(0x402F5DA8), null, "iso"),
        PaperStyle("cornell", "Cornell", Color(0xFFFFFDF7), Color(0xFF1B1B20), blueRule, red, "cornell"),
        PaperStyle("fourline", "Four-line", Color(0xFFFFFDF7), Color(0xFF1B1B20), blueRule, null, "fourline"),
        PaperStyle("music", "Music", Color(0xFFFDFBF5), Color(0xFF1B1B20), Color(0x8C1E1E28), null, "staff"),
        PaperStyle("kraft", "Kraft", Color(0xFFC59A68), Color(0xFF2A1A0C), Color(0x40503010), null, "plain"),
        PaperStyle("midnight", "Midnight", Color(0xFF18181B), Color(0xFFECECEF), Color(0x38FFFFFF), null, "dot"),
        PaperStyle("blueprint", "Blueprint", Color(0xFF1D4E89), Color(0xFFF4F8FF), Color(0x40FFFFFF), null, "grid"),
        PaperStyle("linen", "Linen", Color(0xFFF6F1E6), Color(0xFF1F1C18), Color(0x33504030), null, "lined", "linen"),
        PaperStyle("watercolour", "Watercolour", Color(0xFFFCFAF4), Color(0xFF1B1B20), Color(0x00000000), null, "plain", "watercolour"),
        PaperStyle("washi", "Washi", Color(0xFFF8F3E8), Color(0xFF1B1B20), Color(0x26503020), null, "plain", "washi"),
        PaperStyle("recycled", "Recycled", Color(0xFFE9E6DE), Color(0xFF1E1E22), Color(0x403A4A6A), null, "lined", "recycled"),
        PaperStyle("sage", "Sage", Color(0xFFE3EBDD), Color(0xFF1C241A), Color(0x3A3E5A34), null, "dot", "linen"),
        PaperStyle("slate", "Slate", Color(0xFF2B3031), Color(0xFFEDEFEA), Color(0x26FFFFFF), null, "grid", "chalk"),
    )

    /** Papers with their own colour, kept even in the dark themes. */
    val ownColours = setOf("kraft", "midnight", "blueprint", "linen", "watercolour", "washi", "recycled", "sage", "slate")

    fun of(key: String): PaperStyle = all.firstOrNull { it.key == key } ?: all[1]

    /** The notebook's paper (falls back to the 1.0–1.2 four-value field). */
    fun of(b: Notebook?): PaperStyle = when {
        b == null -> all[1]
        b.sheet.isNotEmpty() -> of(b.sheet)
        else -> when (b.paper) { Paper.PLAIN -> all[0]; Paper.LINED -> all[1]; Paper.GRID -> all[3]; Paper.DOTTED -> all[4] }
    }

    /**
     * The page colour a paper actually shows: its own colour for papers that keep it, otherwise the app theme's
     * paper when [themed] is given (the editor in the dark themes).
     */
    fun page(paper: PaperStyle, themed: Palette?): Color = if (themed != null && paper.key !in ownColours) themed.paper else paper.page

    /**
     * The text colour on that page: the paper's own ink on papers that keep their colours, else the theme's ink, and
     * always at least [MIN_CONTRAST] against the page, so no paper and theme combination leaves text hard to read.
     */
    fun ink(paper: PaperStyle, themed: Palette?): Color {
        val page = page(paper, themed)
        val want = if (themed != null && paper.key !in ownColours) themed.ink else paper.ink
        return readable(want, page)
    }

    const val MIN_CONTRAST = 4.5f

    /** WCAG contrast ratio between two opaque colours. */
    fun contrast(a: Color, b: Color): Float {
        val la = a.compositeOver(Color.White).luminance(); val lb = b.compositeOver(Color.White).luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    /** [fg] moved just far enough towards black or white (whichever reads better on [bg]) to reach [min] contrast. */
    fun readable(fg: Color, bg: Color, min: Float = MIN_CONTRAST): Color {
        if (contrast(fg, bg) >= min) return fg
        val target = if (contrast(Color.Black, bg) >= contrast(Color.White, bg)) Color.Black else Color.White
        var t = 0f
        while (t < 1f) { t += 0.05f; val c = lerp(fg, target, t.coerceAtMost(1f)); if (contrast(c, bg) >= min) return c }
        return target
    }

    fun label(b: Notebook) = "${b.size.ifBlank { "A5" }} ${of(b).label.lowercase()}"

    /** The closest of the four papers older copies understand, stored alongside [Notebook.sheet]. */
    fun legacy(key: String): Paper = when (of(key).pattern) { "plain" -> Paper.PLAIN; "grid", "iso" -> Paper.GRID; "dot" -> Paper.DOTTED; else -> Paper.LINED }
}

/** Page sizes in millimetres (width × height, portrait). "Endless" pages grow with what you write. */
val PageSizes = linkedMapOf("A4" to (210f to 297f), "A5" to (148f to 210f), "B5" to (176f to 250f), "Letter" to (216f to 279f),
    "Square" to (180f to 180f), "16:9" to (240f to 135f), "A6" to (105f to 148f))

/**
 * Draws a paper's ruling over the whole canvas, every [pitch] pixels, starting [top] pixels down. [themed] uses the
 * app's own paper colours (for the editor in the dark themes) while keeping the paper's pattern.
 */
fun DrawScope.drawSheet(paper: PaperStyle, pitch: Float, top: Float = 0f, marginX: Float = 28.dp.toPx(), themed: Palette? = null, background: Boolean = true) {
    val keepOwnColours = paper.key in PaperStyles.ownColours
    val page = PaperStyles.page(paper, themed)
    val rule = if (themed != null && !keepOwnColours) themed.rule.copy(alpha = if (themed.dark) 0.10f else 0.22f).let { if (themed.dark) Color.White.copy(alpha = 0.09f) else Color(0x332846C8) } else paper.rule
    val margin = paper.margin?.let { if (themed != null && themed.dark && !keepOwnColours) themed.margin else it }
    if (background) drawRect(page)
    if (background) texture(paper.texture, page)
    val w = size.width; val h = size.height
    when (paper.pattern) {
        "lined" -> { var y = top + pitch; while (y < h) { drawLine(rule, Offset(0f, y), Offset(w, y), 1f); y += pitch } }
        "cornell" -> {
            var y = top + pitch; while (y < h * 0.78f) { drawLine(rule, Offset(0f, y), Offset(w, y), 1f); y += pitch }
            drawLine(margin ?: rule, Offset(0f, h * 0.78f), Offset(w, h * 0.78f), 1.6f)
        }
        "grid" -> {
            val s = pitch / 2
            var y = top; while (y < h) { drawLine(rule, Offset(0f, y), Offset(w, y), 1f); y += s }
            var x = 0f; while (x < w) { drawLine(rule, Offset(x, 0f), Offset(x, h), 1f); x += s }
        }
        "dot" -> { val s = pitch / 1.4f; var y = top + s; while (y < h) { var x = s; while (x < w) { drawCircle(rule, 1.3f, Offset(x, y)); x += s }; y += s } }
        "iso" -> {
            val s = pitch / 1.2f
            var y = top; while (y < h) { drawLine(rule, Offset(0f, y), Offset(w, y), 0.8f); y += s }
            val dx = s / kotlin.math.tan(PI.toFloat() / 6)
            var x = -h * 2; while (x < w + h * 2) { drawLine(rule, Offset(x, 0f), Offset(x + h * 1.732f, h), 0.8f); drawLine(rule, Offset(x, 0f), Offset(x - h * 1.732f, h), 0.8f); x += dx }
        }
        "fourline" -> {
            var y = top + pitch; var k = 0
            while (y < h) { drawLine(if (k % 4 == 3) rule.copy(alpha = rule.alpha * 1.8f) else rule.copy(alpha = rule.alpha * 0.6f), Offset(0f, y), Offset(w, y), 1f); y += pitch / 3; k++ }
        }
        "staff" -> {
            var y = top + pitch; val gap = pitch / 4
            while (y + gap * 4 < h) { for (i in 0..4) drawLine(rule, Offset(0f, y + i * gap), Offset(w, y + i * gap), 1f); y += pitch * 2.2f }
        }
    }
    if (margin != null && paper.pattern != "cornell") drawLine(margin, Offset(marginX, 0f), Offset(marginX, h), 1.4f)
    if (paper.pattern == "cornell") drawLine(margin ?: rule, Offset(w * 0.28f, 0f), Offset(w * 0.28f, h * 0.78f), 1.4f)
    if (paper.key == "kraft") speckle(page, 0.06f, 900)
}

/** Paper surfaces. Deterministic (seeded), so a page looks the same every time it's drawn. Dust is batched into a few draw calls. */
private fun DrawScope.texture(kind: String, page: Color) {
    if (kind.isEmpty()) return
    var s = kind.hashCode() or 1
    fun next(): Float { s = s * 1103515245 + 12345; return ((s ushr 8) and 0xFFFF) / 65535f }
    fun dust(color: Color, count: Int, alphas: List<Float>, width: Float) {
        for (a in alphas) drawPoints(List(count / alphas.size) { Offset(next() * size.width, next() * size.height) },
            androidx.compose.ui.graphics.PointMode.Points, color.copy(alpha = a), width, androidx.compose.ui.graphics.StrokeCap.Round)
    }
    val w = size.width; val h = size.height
    val dark = page.luminance() < 0.3f
    when (kind) {
        "linen" -> {
            // A fine woven cross-hatch with uneven threads.
            val c = if (dark) Color.White else Color(0xFF5A4630)
            for (a in listOf(0.025f, 0.05f)) {
                val pts = ArrayList<Offset>()
                var y = 0f; while (y < h) { if (next() > 0.5f) { pts += Offset(0f, y); pts += Offset(w, y) }; y += 1.8f + next() * 1.6f }
                var x = 0f; while (x < w) { if (next() > 0.5f) { pts += Offset(x, 0f); pts += Offset(x, h) }; x += 1.8f + next() * 1.6f }
                drawPoints(pts, androidx.compose.ui.graphics.PointMode.Lines, c.copy(alpha = a), 1f)
            }
        }
        "watercolour" -> {
            // Cold-press grain: soft shallow pits and a faint mottled tone.
            repeat(((w * h) / 12000f).toInt().coerceIn(30, 260)) {
                val r = 6f + next() * 26f
                drawCircle(Color(0xFF8A7A60).copy(alpha = 0.018f + next() * 0.02f), r, Offset(next() * w, next() * h))
            }
            dust(Color.Black, ((w * h) / 900f).toInt().coerceIn(200, 6000), listOf(0.025f, 0.045f), 1.6f)
        }
        "washi" -> {
            // Long curling kozo fibres.
            repeat(((w * h) / 4000f).toInt().coerceIn(40, 420)) {
                val x0 = next() * w; val y0 = next() * h
                val len = 14f + next() * 60f; val a = next() * 6.283f
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(x0, y0)
                    quadraticTo(x0 + kotlin.math.cos(a + 0.6f) * len * 0.5f, y0 + kotlin.math.sin(a + 0.6f) * len * 0.5f, x0 + kotlin.math.cos(a) * len, y0 + kotlin.math.sin(a) * len)
                }
                drawPath(path, Color(0xFF6B5532).copy(alpha = 0.05f + next() * 0.05f), style = androidx.compose.ui.graphics.drawscope.Stroke(0.6f + next() * 0.7f))
            }
        }
        "recycled" -> {
            val n = ((w * h) / 700f).toInt().coerceIn(200, 8000)
            dust(Color(0xFF2A2620), n, listOf(0.06f, 0.1f), 1.8f)
            dust(Color(0xFF34507A), n / 6, listOf(0.1f), 2.2f)
        }
        "chalk" -> {
            // Slate with chalk dust and a few faint wiped arcs.
            dust(Color.White, ((w * h) / 800f).toInt().coerceIn(200, 8000), listOf(0.025f, 0.05f), 1.8f)
            repeat(6) {
                val cx = next() * w; val cy = next() * h; val r = 80f + next() * 220f
                drawArc(Color.White.copy(alpha = 0.025f), next() * 360f, 50f + next() * 80f, false, Offset(cx - r, cy - r), androidx.compose.ui.geometry.Size(r * 2, r * 2),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(18f + next() * 20f))
            }
        }
    }
}

/** Deterministic flecks, for kraft paper and leather grain. */
private fun DrawScope.speckle(base: Color, strength: Float, count: Int, seed: Int = 7, dark: Boolean = true) {
    var s = seed * 1103515245 + 12345
    fun next(): Float { s = s * 1103515245 + 12345; return ((s ushr 8) and 0xFFFF) / 65535f }
    val c = if (dark) Color.Black.copy(alpha = strength) else Color.White.copy(alpha = strength)
    repeat(count) { drawCircle(c, 0.6f + next() * 1.4f, Offset(next() * size.width, next() * size.height)) }
}

// ---------------------------------------------------------------------------------------------------------------
// Covers
// ---------------------------------------------------------------------------------------------------------------

object Covers {
    val materials = listOf("leather" to "Leather", "cloth" to "Cloth", "art" to "Art", "abstract" to "Abstract")
    val finishes = mapOf(
        "leather" to listOf("pebbled" to "Pebbled", "nappa" to "Smooth nappa", "saffiano" to "Saffiano", "patina" to "Patina", "suede" to "Suede",
            "croc" to "Croc-embossed", "distressed" to "Distressed", "tooled" to "Tooled border"),
        "cloth" to listOf("linen" to "Linen", "canvas" to "Canvas", "corduroy" to "Corduroy", "velvet" to "Velvet", "softtouch" to "Soft-touch"),
        "art" to listOf("marbled" to "Marbled", "waves" to "Seigaiha waves", "mountains" to "Ink mountains", "nightsky" to "Night sky", "terrazzo" to "Terrazzo"),
        "abstract" to Pour.palettes,
    )
    val logoPlaces = listOf("tl" to "Top left", "tc" to "Top centre", "tr" to "Top right", "c" to "Centre", "bl" to "Bottom left", "bc" to "Bottom centre",
        "br" to "Bottom right", "above" to "Above the title", "below" to "Below the title", "spine" to "On the spine")
    val logoFinishes = listOf("print" to "As printed", "gold" to "Gold foil", "silver" to "Silver foil", "deboss" to "Debossed", "white" to "White ink", "black" to "Black ink")
    val colours = listOf("#8A3329", "#8E4A2B", "#B0703A", "#4A2C1E", "#1E1E20", "#25365C", "#2F4A35", "#6B6A2E", "#5A2A4A", "#235A5C", "#4F5560", "#B8892A", "#B97A86", "#D9CDB4")
    val stitches = listOf("none" to "None", "tonal" to "Tonal", "gold" to "Gold thread", "white" to "White", "red" to "Red")
    val bands = listOf("none" to "None", "black" to "Black", "tonal" to "Tonal", "red" to "Red", "cream" to "Cream")
    val foils = listOf("gold" to "Gold foil", "silver" to "Silver foil", "debossed" to "Debossed", "none" to "No title")
    val wires = listOf("silver" to Color(0xFFC8CCD2), "gold" to Color(0xFFD4AF5A), "black" to Color(0xFF2A2A2E), "white" to Color(0xFFF2F2F2),
        "copper" to Color(0xFFC07A4E), "match" to Color.Unspecified)

    fun finish(b: Notebook) = b.finish.ifEmpty { finishes[b.cover]?.first()?.first ?: "pebbled" }
}

/**
 * A notebook cover, drawn rather than loaded from pictures: base colour with light from the top left, then the
 * finish's texture, stitching, the elastic band, the ribbon and the title. [small] leaves out fine detail for
 * thumbnails.
 */
@Composable
fun CoverArt(b: Notebook, modifier: Modifier, small: Boolean = false, showTitle: Boolean = !small) {
    var w by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box(modifier.onSizeChanged { w = it.width }) {
        Canvas(Modifier.matchParentSize()) { drawCover(b, small) }
        if (b.logo.isNotEmpty() && w > 0 && (b.logoAt != "spine" || !small)) CoverLogo(b, w / density.density)
        if (showTitle && b.foil != "none" && w > 0) {
            // On a light abstract pour, foil darkens so the title still reads.
            val light = b.cover == "abstract" && Pour.colours(Covers.finish(b), hexColor(b.color) ?: Color.Black).let { pal -> pal[1].luminance() + pal[2].luminance() > 1.1f }
            val c = when (b.foil) { "gold" -> if (light) Color(0xFF7A5A1E) else Color(0xFFE3C27A); "silver" -> if (light) Color(0xFF4A4D55) else Color(0xFFDADDE2); else -> Color.Black.copy(alpha = 0.38f) }
            val wd = w / density.density
            Text(b.name, style = Type.h1.copy(fontSize = (wd / 9.5f).coerceIn(8f, 30f).sp, lineHeight = (wd / 8f).coerceIn(10f, 36f).sp, textAlign = TextAlign.Start),
                color = c, maxLines = 3, modifier = Modifier.align(Alignment.TopStart).padding(start = (wd * 0.17f).dp, top = (wd * 0.14f).dp, end = (wd * 0.2f).dp))
        }
    }
}

/** The notebook's logo, placed, sized and finished as chosen (gold or silver foil, debossed, white or black ink, or as printed). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.CoverLogo(b: Notebook, widthDp: Float) {
    val bmp = androidx.compose.runtime.remember(b.logo) { CoverLogos.get(b.logo) } ?: return
    val size = (widthDp * b.logoSize.coerceIn(0.08f, 0.7f)).dp
    val m = (widthDp * 0.12f).dp
    val (align, pad) = when (b.logoAt) {
        "tl" -> Alignment.TopStart to Modifier.padding(start = m + (widthDp * 0.05f).dp, top = m)
        "tc" -> Alignment.TopCenter to Modifier.padding(top = m)
        "tr" -> Alignment.TopEnd to Modifier.padding(end = m, top = m)
        "c" -> Alignment.Center to Modifier
        "bl" -> Alignment.BottomStart to Modifier.padding(start = m + (widthDp * 0.05f).dp, bottom = m)
        "bc" -> Alignment.BottomCenter to Modifier.padding(bottom = m)
        "above" -> Alignment.TopStart to Modifier.padding(start = (widthDp * 0.17f).dp, top = (widthDp * 0.03f).dp)
        "below" -> Alignment.TopStart to Modifier.padding(start = (widthDp * 0.17f).dp, top = (widthDp * 0.46f).dp)
        "spine" -> Alignment.CenterStart to Modifier.padding(start = (widthDp * 0.005f).dp)
        else -> Alignment.BottomEnd to Modifier.padding(end = m, bottom = m)
    }
    val tint = when (b.logoFinish) {
        "gold" -> Color(0xFFE3C27A); "silver" -> Color(0xFFDADDE2); "white" -> Color(0xFFF4F1EA); "black" -> Color(0xFF141414)
        "deboss" -> Color.Black.copy(alpha = 0.38f); else -> null
    }
    androidx.compose.foundation.Image(bmp, "Logo", contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        colorFilter = tint?.let { androidx.compose.ui.graphics.ColorFilter.tint(it, androidx.compose.ui.graphics.BlendMode.SrcIn) },
        modifier = Modifier.align(align).then(pad).size(if (b.logoAt == "spine") (widthDp * 0.075f).dp else size))
}

private fun luminanceOf(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

fun DrawScope.drawCover(b: Notebook, small: Boolean) {
    val base = hexColor(b.color) ?: Color(0xFF8A3329)
    val w = size.width; val h = size.height
    val r = min(w, h) * 0.06f
    val finish = Covers.finish(b)
    // Spine on the left, rounded fore-edge on the right.
    val shape = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, w, h, CornerRadius(r * 0.4f), CornerRadius(r), CornerRadius(r), CornerRadius(r * 0.4f)))
    }
    clipPath(shape) {
        drawRect(Brush.linearGradient(listOf(lerp(base, Color.White, 0.10f), base, lerp(base, Color.Black, 0.35f)), Offset(0f, 0f), Offset(w, h)))
        when (b.cover) {
            "abstract" -> pour(b, small)
            "cloth" -> cloth(base, finish, small)
            "art" -> art(base, finish)
            else -> leather(base, finish, small)
        }
        // Spine shadow and hinge.
        drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.32f), Color.Transparent), 0f, w * 0.08f), size = Size(w * 0.08f, h))
        drawLine(Color.Black.copy(alpha = 0.25f), Offset(w * 0.085f, 0f), Offset(w * 0.085f, h), 1.2f)
    }
    if (!small || w > 60) {
        val inset = min(w, h) * 0.06f
        val tone = if (b.cover == "abstract") Pour.colours(finish, base)[1] else base
        val sc = when (b.stitch) { "gold" -> Color(0xFFD9B45A); "white" -> Color(0xF0F4F0E6); "red" -> Color(0xFFC0392B); "tonal" -> lerp(tone, Color.White, 0.3f); else -> null }
        if (sc != null) drawRoundRect(sc, Offset(w * 0.12f, inset), Size(w * 0.88f - inset - w * 0.12f + w * 0.0f, h - inset * 2), CornerRadius(r * 0.6f),
            style = Stroke(width = (w / 140f).coerceAtLeast(1f), pathEffect = PathEffect.dashPathEffect(floatArrayOf(w / 40f, w / 60f))))
    }
    val band = when (b.band) { "black" -> Color(0xFF151517); "tonal" -> lerp(base, Color.Black, 0.35f); "red" -> Color(0xFFB3261E); "cream" -> Color(0xFFEDE3CC); else -> null }
    if (band != null) {
        val bx = w * 0.86f
        drawRect(band, Offset(bx, 0f), Size(w * 0.05f, h))
        drawRect(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent, Color.Black.copy(alpha = 0.25f)), bx, bx + w * 0.05f), Offset(bx, 0f), Size(w * 0.05f, h))
    }
    if (b.ribbon) {
        val rx = w * 0.36f; val rw = w * 0.045f
        val p = Path().apply { moveTo(rx, h * 0.96f); lineTo(rx + rw, h * 0.96f); lineTo(rx + rw, h + h * 0.04f); lineTo(rx + rw / 2, h + h * 0.02f); lineTo(rx, h + h * 0.04f); close() }
        drawPath(p, Color(0xFFB8262E))
    }
}

private class Rand(seed: Int) {
    private var s = seed.toLong() * 6364136223846793005L + 1442695040888963407L
    fun f(): Float { s = s * 6364136223846793005L + 1442695040888963407L; return ((s ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF }
}

private fun DrawScope.leather(base: Color, finish: String, small: Boolean) {
    val w = size.width; val h = size.height
    val rnd = Rand(finish.hashCode())
    val n = if (small) 150 else 1400
    when (finish) {
        "pebbled", "distressed" -> {
            repeat(n) {
                val x = rnd.f() * w; val y = rnd.f() * h; val rr = (0.6f + rnd.f() * 1.8f) * (w / 220f).coerceAtLeast(0.5f)
                drawCircle(Color.White.copy(alpha = 0.09f), rr, Offset(x - rr * 0.3f, y - rr * 0.3f))
                drawCircle(Color.Black.copy(alpha = 0.16f), rr, Offset(x + rr * 0.3f, y + rr * 0.3f))
            }
            if (finish == "distressed") repeat(5) {
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent), Offset(rnd.f() * w, rnd.f() * h), w * (0.15f + rnd.f() * 0.25f)))
            }
        }
        "saffiano" -> {
            val step = (w / 46f).coerceAtLeast(2f)
            var d = -h; while (d < w) { drawLine(Color.Black.copy(alpha = 0.16f), Offset(d, 0f), Offset(d + h, h), 0.8f); drawLine(Color.White.copy(alpha = 0.06f), Offset(d + h, 0f), Offset(d, h), 0.8f); d += step }
        }
        "patina" -> drawRect(Brush.radialGradient(listOf(lerp(base, Color(0xFFE8B27A), 0.45f), base, lerp(base, Color.Black, 0.55f)), Offset(w * 0.45f, h * 0.35f), w * 0.85f))
        "suede" -> repeat(n * 2) { drawCircle(if (rnd.f() > 0.5f) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.07f), 0.7f, Offset(rnd.f() * w, rnd.f() * h)) }
        "croc" -> {
            val s = (w / 9f).coerceAtLeast(6f)
            var y = 0f; var row = 0
            while (y < h + s) {
                var x = if (row % 2 == 0) 0f else s / 2
                while (x < w + s) {
                    drawRoundRect(Color.Black.copy(alpha = 0.32f), Offset(x - s / 2 + 1, y - s * 0.35f + 1), Size(s - 2, s * 0.7f - 2), CornerRadius(s * 0.22f), style = Stroke(1.4f))
                    drawRoundRect(Color.White.copy(alpha = 0.07f), Offset(x - s / 2 + 3, y - s * 0.35f + 3), Size(s - 6, s * 0.7f - 6), CornerRadius(s * 0.2f))
                    x += s
                }
                y += s * 0.7f; row++
            }
        }
        "tooled" -> {
            val i = min(w, h) * 0.12f
            drawRoundRect(Color.Black.copy(alpha = 0.3f), Offset(i, i), Size(w - 2 * i, h - 2 * i), CornerRadius(i * 0.3f), style = Stroke(2.5f))
            drawRoundRect(Color.White.copy(alpha = 0.12f), Offset(i + 2, i + 2), Size(w - 2 * i, h - 2 * i), CornerRadius(i * 0.3f), style = Stroke(1f))
        }
        else -> drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.Transparent, Color.Black.copy(alpha = 0.2f))))   // nappa
    }
}

private fun DrawScope.cloth(base: Color, finish: String, small: Boolean) {
    val w = size.width; val h = size.height
    val step = when (finish) { "canvas" -> 2.6f; "corduroy" -> (w / 28f).coerceAtLeast(3f); else -> 1.8f }.coerceAtLeast(1.2f)
    when (finish) {
        "corduroy" -> { var x = 0f; while (x < w) { drawRect(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Black.copy(alpha = 0.20f)), x, x + step), Offset(x, 0f), Size(step, h)); x += step } }
        "velvet" -> drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.18f), Color.Transparent), Offset(w * 0.3f, h * 0.25f), w))
        "softtouch" -> drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.06f), Color.Black.copy(alpha = 0.08f))))
        else -> if (!small) {
            var y = 0f; while (y < h) { drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, y), Offset(w, y), 0.7f); y += step }
            var x = 0f; while (x < w) { drawLine(Color.Black.copy(alpha = 0.09f), Offset(x, 0f), Offset(x, h), 0.7f); x += step }
        }
    }
}

private fun DrawScope.art(base: Color, finish: String) {
    val w = size.width; val h = size.height
    val rnd = Rand(finish.hashCode() + 3)
    val light = lerp(base, Color.White, 0.55f); val dark = lerp(base, Color.Black, 0.45f)
    when (finish) {
        "marbled" -> repeat(26) {
            val y0 = rnd.f() * h; val amp = h * (0.03f + rnd.f() * 0.08f); val c = if (it % 3 == 0) light.copy(alpha = 0.6f) else dark.copy(alpha = 0.45f)
            val p = Path().apply { moveTo(0f, y0); var x = 0f; while (x <= w) { lineTo(x, y0 + sin((x / w * 4 + it) * PI.toFloat()) * amp); x += w / 40 } }
            drawPath(p, c, style = Stroke(1f + rnd.f() * 3f))
        }
        "waves" -> {
            val s = w / 6
            var y = 0f; var row = 0
            while (y < h + s) {
                var x = if (row % 2 == 0) 0f else s / 2
                while (x < w + s) { for (k in 0..3) drawArc(if (k % 2 == 0) light.copy(alpha = 0.7f) else dark, 180f, 180f, false, Offset(x - s / 2 + k * s / 8, y - s / 2 + k * s / 8), Size(s - k * s / 4, s - k * s / 4), style = Stroke(1.4f)); x += s }
                y += s / 2; row++
            }
        }
        "mountains" -> for (k in 0..3) {
            val p = Path().apply { moveTo(0f, h); var x = 0f; lineTo(0f, h * (0.45f + k * 0.12f)); while (x <= w) { lineTo(x, h * (0.45f + k * 0.12f) - (sin(x / w * 7 + k * 2.1f) * 0.5f + 0.5f) * h * 0.12f); x += w / 30 }; lineTo(w, h); close() }
            drawPath(p, lerp(light, dark, k / 3f).copy(alpha = 0.75f))
        }
        "nightsky" -> {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF0B1230), lerp(base, Color(0xFF0B1230), 0.6f))))
            repeat(120) { drawCircle(Color.White.copy(alpha = 0.4f + rnd.f() * 0.6f), 0.5f + rnd.f() * 1.3f, Offset(rnd.f() * w, rnd.f() * h)) }
            drawCircle(Color(0xFFF2E6C4), w * 0.08f, Offset(w * 0.72f, h * 0.2f))
        }
        else -> repeat(90) { // terrazzo
            val c = listOf(light, dark, Color(0xFFE9D9B6), Color(0xFF3A5A50))[it % 4]
            val cx = rnd.f() * w; val cy = rnd.f() * h; val rr = w * (0.01f + rnd.f() * 0.035f)
            val p = Path().apply { for (k in 0 until 5) { val a = k / 5f * 2 * PI.toFloat() + rnd.f(); val q = rr * (0.6f + rnd.f() * 0.6f); if (k == 0) moveTo(cx + cos(a) * q, cy + sin(a) * q) else lineTo(cx + cos(a) * q, cy + sin(a) * q) }; close() }
            drawPath(p, c)
        }
    }
}

/**
 * Writing on ruled paper: every line of text sits on a rule, as it would written by hand. The rules are a whole
 * number of pixels apart (so nothing drifts from them further down the page), every line of text is exactly one rule
 * tall (no trimming of the first or last line), and each piece of text is moved down so its baseline lands just on
 * its rule, measured for the font actually in use.
 */
object Ruled {
    val lineStyle = androidx.compose.ui.text.style.LineHeightStyle(
        androidx.compose.ui.text.style.LineHeightStyle.Alignment.Proportional, androidx.compose.ui.text.style.LineHeightStyle.Trim.None)

    /** The rule spacing for text [fontSp] big: 1.6 lines, rounded to whole pixels. */
    fun pitchPx(fontSp: Float, d: androidx.compose.ui.unit.Density): Float = kotlin.math.round(fontSp * 1.6f * d.density * d.fontScale).coerceAtLeast(8f)

    /** The same spacing in sp, for a text style's line height. */
    fun pitchSp(pitchPx: Float, d: androidx.compose.ui.unit.Density): androidx.compose.ui.unit.TextUnit = (pitchPx / (d.density * d.fontScale)).sp
}

/**
 * How far to move text in [style] down so its first line's baseline sits on the rule at the bottom of its first
 * [lines] lines ([pitch] pixels each), with a hair's gap, as ink does on ruled paper.
 */
@androidx.compose.runtime.Composable
fun rememberRuleShift(style: androidx.compose.ui.text.TextStyle, lines: Int, pitch: Float): Float {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val d = LocalDensity.current
    return androidx.compose.runtime.remember(style, lines, pitch, d) {
        val r = measurer.measure("Hg", style.copy(lineHeightStyle = Ruled.lineStyle))
        val fontPx = with(d) { style.fontSize.toPx() }
        val gap = maxOf(1f, fontPx * 0.05f)
        lines * pitch - gap - r.firstBaseline
    }
}

/** Moves text down by [shift] pixels (from [rememberRuleShift]) without changing how much room it takes. */
fun Modifier.onRule(shift: Float): Modifier = offset { androidx.compose.ui.unit.IntOffset(0, kotlin.math.round(shift).toInt()) }
