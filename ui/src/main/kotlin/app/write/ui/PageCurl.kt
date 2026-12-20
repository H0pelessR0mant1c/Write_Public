package app.write.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A page turning like paper: it rolls over a cylinder whose fold follows the finger (or mouse). The page is drawn
 * from an image of itself through a fine triangle mesh, so it bends smoothly and stays as sharp as the page at rest.
 *
 * Coordinates: x = 0 is the hinge (the spine on a spread, the left edge on a single page); the turning page lies at
 * x ∈ [h, h + w], y ∈ [0, height]. [grab] is where it was taken hold of (on its outer edge), [finger] where that
 * point is now. Turned over completely, the page lies mirrored at x ∈ [-h - w, -h], exactly where the left page of
 * the next spread rests, so the end of a turn is the next spread, with nothing swapped.
 */
object Curl {
    /** Where page point ([px], [py]) lands, and how far round the cylinder it is (0 flat, π turned over). */
    fun map(px: Float, py: Float, grab: Offset, finger: Offset, radius: Float): Triple<Float, Float, Float> {
        // The roll is tightest at the start and end of a turn, so the page settles exactly flat on either side.
        val r = effective(radius, finger, grab)
        val dx = grab.x - finger.x; val dy = grab.y - finger.y
        val len = hypot(dx, dy)
        if (len < 0.5f) return Triple(px, py, 0f)
        val nx = dx / len; val ny = dy / len
        val mx = (grab.x + finger.x) / 2f; val my = (grab.y + finger.y) / 2f
        val d = (px - mx) * nx + (py - my) * ny + (PI.toFloat() * r) / 2f
        return when {
            d <= 0f -> Triple(px, py, 0f)
            d < PI.toFloat() * r -> { val t = d / r; val s = -d + r * sin(t); Triple(px + s * nx, py + s * ny, t) }
            else -> { val s = -(2 * d - PI.toFloat() * r); Triple(px + s * nx, py + s * ny, PI.toFloat()) }
        }
    }

    /** Keeps the page attached at the spine: the grabbed point can't move further from the hinge than it is wide. */
    fun constrain(finger: Offset, grab: Offset, h: Float): Offset {
        val hinge = Offset(0f, grab.y)
        val reach = grab.x                  // from the hinge to the outer edge
        val v = finger - hinge
        val dist = v.getDistance()
        return if (dist <= reach || dist < 1e-3f) finger else hinge + v * (reach / dist)
    }

    /** The roll's radius part-way through a turn: full in the middle, none at either end. */
    fun effective(radius: Float, finger: Offset, grab: Offset): Float {
        val p = progress(finger, grab)
        return radius * (4f * p * (1f - p)).coerceIn(0f, 1f).let { if (p > 0f && p < 1f) maxOf(it, 0.02f) else 0f }
    }

    /** How far through the turn [finger] is: 0 at rest (at [grab]), 1 turned over (mirrored at -grab.x). */
    fun progress(finger: Offset, grab: Offset): Float = ((grab.x - finger.x) / (2f * grab.x)).coerceIn(0f, 1f)

    /** Where a turn started by a click or key goes at [t]: across, lifting a little in the middle like a real hand. */
    fun path(t: Float, grab: Offset, height: Float): Offset {
        val e = t.coerceIn(0f, 1f)
        return Offset(grab.x - 2f * grab.x * e, grab.y - sin(PI.toFloat() * e) * height * 0.035f)
    }
}

/**
 * Draws the turning page: its front from [front] and, once it rolls over, its back from [back],
 * shaded along the bend, with a soft shadow on what lies under it ([under], the rectangle it uncovers). [w] × [height]
 * is the page in these coordinates; images may be larger (they're drawn at the screen's pixels) and are scaled to fit.
 */
internal fun DrawScope.drawCurl(
    front: ImageBitmap, back: ImageBitmap, h: Float, w: Float, height: Float,
    grab: Offset, finger: Offset, r: Float, under: Rect?, edge: Color, paints: CurlPaints? = null,
) {
    // A cell every ~34 px: smooth along the roll, and light enough for a mid-range phone at its full frame rate.
    val cols = (w / 34f).toInt().coerceIn(14, 28); val rows = (height / 34f).toInt().coerceIn(18, 36)
    val n = (cols + 1) * (rows + 1)
    val sfx = front.width / w; val sfy = front.height / height
    val sbx = back.width / w; val sby = back.height / height
    val pos = ArrayList<Offset>(n); val texF = ArrayList<Offset>(n); val texB = ArrayList<Offset>(n)
    val colF = ArrayList<Color>(n); val colB = ArrayList<Color>(n)
    val theta = FloatArray(n)
    val half = PI.toFloat() / 2
    for (j in 0..rows) for (i in 0..cols) {
        val u = w * i / cols; val v = height * j / rows
        val (x, y, t) = Curl.map(h + u, v, grab, finger, r)
        pos += Offset(x, y); theta[j * (cols + 1) + i] = t
        texF += Offset(u * sfx, v * sfy); texB += Offset((w - u) * sbx, v * sby)
        val f = 1f - 0.30f * sin(t.coerceAtMost(half)); colF += Color(f, f, f)
        val b = (0.80f + 0.18f * (1f - sin(t))).coerceIn(0f, 1f); colB += Color(b, b, b)
    }

    // The shadow the lifted page casts on the page beneath, just beyond the bend.
    val re = Curl.effective(r, finger, grab)
    val dx = grab.x - finger.x; val dy = grab.y - finger.y
    val len = hypot(dx, dy)
    if (under != null && len > 1f) {
        val nx = dx / len; val ny = dy / len
        val mx = (grab.x + finger.x) / 2f; val my = (grab.y + finger.y) / 2f
        val apex = Offset(mx - nx * (PI.toFloat() * re / 2f - re), my - ny * (PI.toFloat() * re / 2f - re))
        val p = Curl.progress(finger, grab)
        val strength = (sin(PI.toFloat() * p) * 0.32f + 0.06f).coerceIn(0f, 0.38f)
        // Only the band where the shadow falls is drawn, not the whole page beneath.
        val reach = re * 3.2f + w * 0.06f
        val far = (under.width + under.height) * 2f
        val tx = -ny; val ty = nx
        val band = Path().apply {
            moveTo(apex.x - tx * far, apex.y - ty * far); lineTo(apex.x + tx * far, apex.y + ty * far)
            lineTo(apex.x + tx * far + nx * reach, apex.y + ty * far + ny * reach); lineTo(apex.x - tx * far + nx * reach, apex.y - ty * far + ny * reach); close()
        }
        clipRect(under.left, under.top, under.right, under.bottom) {
            drawPath(band, Brush.linearGradient(listOf(Color.Black.copy(alpha = strength), Color.Transparent), start = apex, end = apex + Offset(nx, ny) * reach))
        }
    }

    // Two triangle lists over the one grid: the front (still facing up) and the back (rolled over).
    val idxF = ArrayList<Int>(cols * rows * 6); val idxB = ArrayList<Int>()
    for (j in 0 until rows) for (i in 0 until cols) {
        val a = j * (cols + 1) + i; val b = a + 1; val c = a + cols + 1; val d = c + 1
        if ((theta[a] + theta[b] + theta[c]) / 3f >= half) { idxB += a; idxB += b; idxB += c } else { idxF += a; idxF += b; idxF += c }
        if ((theta[b] + theta[d] + theta[c]) / 3f >= half) { idxB += b; idxB += d; idxB += c } else { idxF += b; idxF += d; idxF += c }
    }
    val pp = paints ?: CurlPaints(front, back)
    drawIntoCanvas { canvas ->
        if (idxF.isNotEmpty()) canvas.drawVertices(Vertices(VertexMode.Triangles, pos, texF, colF, idxF), BlendMode.Modulate, pp.front)
        if (idxB.isNotEmpty()) canvas.drawVertices(Vertices(VertexMode.Triangles, pos, texB, colB, idxB), BlendMode.Modulate, pp.back)
    }

    // Soft outlines along the page's edges and the bend, so the mesh never shows a stepped edge.
    val outline = Path()
    fun at(i: Int, j: Int) = pos[j * (cols + 1) + i]
    outline.moveTo(at(0, 0).x, at(0, 0).y)
    for (i in 1..cols) at(i, 0).let { outline.lineTo(it.x, it.y) }
    for (j in 1..rows) at(cols, j).let { outline.lineTo(it.x, it.y) }
    for (i in cols - 1 downTo 0) at(i, rows).let { outline.lineTo(it.x, it.y) }
    drawPath(outline, edge.copy(alpha = 0.35f), style = Stroke(1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val bend = Path(); var started = false
    for (j in 0..rows) {
        // Where this row of the page turns past upright: the visible edge of the roll.
        var hit: Offset? = null
        for (i in 0 until cols) {
            val t0 = theta[j * (cols + 1) + i]; val t1 = theta[j * (cols + 1) + i + 1]
            if ((t0 - PI.toFloat() / 2) * (t1 - PI.toFloat() / 2) <= 0f && t0 != t1) {
                val f = ((PI.toFloat() / 2 - t0) / (t1 - t0)).coerceIn(0f, 1f)
                hit = at(i, j) + (at(i + 1, j) - at(i, j)) * f; break
            }
        }
        hit?.let { if (!started) { bend.moveTo(it.x, it.y); started = true } else bend.lineTo(it.x, it.y) }
    }
    if (started) drawPath(bend, Color.Black.copy(alpha = 0.18f), style = Stroke(1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/**
 * A cover turning as a stiff board: it swings round the spine in one piece, [p] of the way over (0 flat on the right,
 * 1 flat on the left), seen in a little perspective (its free edge grows as it rises towards you), shaded as it tilts
 * from the light, with the shadow it casts on the page beneath. Paper rolls ([drawCurl]); a board doesn't.
 */
internal fun DrawScope.drawBoard(
    front: ImageBitmap, back: ImageBitmap, h: Float, w: Float, height: Float, p: Float, under: Rect?, edge: Color, paints: CurlPaints? = null,
) {
    val th = PI.toFloat() * p.coerceIn(0f, 1f)
    val c = kotlin.math.cos(th); val sn = sin(th)
    val facing = c >= 0f
    // The shadow the rising board casts on the page it uncovers (or is about to cover), strongest when it's halfway.
    if (under != null) clipRect(under.left, under.top, under.right, under.bottom) {
        val reach = w * (0.25f + 0.45f * sn)
        val x0 = if (facing) h else -h
        drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.30f * sn), Color.Transparent), startX = x0, endX = x0 + (if (facing) reach else -reach)),
            Offset(minOf(x0, x0 + if (facing) reach else -reach), 0f), androidx.compose.ui.geometry.Size(reach, height))
    }
    val img = if (facing) front else back
    val sx = img.width / w; val sy = img.height / height
    val hinge = if (facing) h else -h
    val outer = hinge + w * c                 // where its free edge is now
    val grow = height * 0.07f * sn            // the free edge, nearer to you, looks a little taller
    val cols = 12; val rows = 12
    val pos = ArrayList<Offset>((cols + 1) * (rows + 1)); val tex = ArrayList<Offset>(pos.size); val col = ArrayList<Color>(pos.size)
    val shade = if (facing) 1f - 0.38f * sn else 0.80f + 0.20f * (1f - sn)
    for (j in 0..rows) for (i in 0..cols) {
        val a = i / cols.toFloat(); val b = j / rows.toFloat()
        val x = hinge + (outer - hinge) * a
        val e = grow * a
        val y = -e / 2f + (height + e) * b
        pos += Offset(x, y)
        // The front shows left edge at the spine; the back, once over, shows its right edge at the spine.
        val u = if (facing) w * a else w * (1f - a)
        tex += Offset(u * sx, height * b * sy)
        val f = (shade - 0.06f * a * sn).coerceIn(0f, 1f); col += Color(f, f, f)
    }
    val idx = ArrayList<Int>(cols * rows * 6)
    for (j in 0 until rows) for (i in 0 until cols) {
        val a0 = j * (cols + 1) + i; val b0 = a0 + 1; val c0 = a0 + cols + 1; val d0 = c0 + 1
        idx += a0; idx += b0; idx += c0; idx += b0; idx += d0; idx += c0
    }
    val pp = paints ?: CurlPaints(front, back)
    drawIntoCanvas { canvas -> canvas.drawVertices(Vertices(VertexMode.Triangles, pos, tex, col, idx), BlendMode.Modulate, if (facing) pp.front else pp.back) }
    // Its edges, softly, and a darker line along the free edge as it stands up (the board's thickness).
    val o = Path().apply {
        moveTo(hinge, 0f); lineTo(outer, -grow / 2f); lineTo(outer, height + grow / 2f); lineTo(hinge, height)
    }
    drawPath(o, edge.copy(alpha = 0.35f), style = Stroke(1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (sn > 0.05f) drawLine(Color.Black.copy(alpha = 0.25f * sn), Offset(outer, -grow / 2f), Offset(outer, height + grow / 2f), strokeWidth = 2.5f)
}

/** The radius of the roll: paper bends tightly, a cover board hardly at all. */
internal fun curlRadius(w: Float, board: Boolean) = if (board) w * 0.42f else (w * 0.075f).coerceAtLeast(8f)

/** For timing the turn in tests: one frame of [drawCurl] with a shadow on the page beneath. */
object CurlDraw {
    fun DrawScope.draw(front: ImageBitmap, back: ImageBitmap, h: Float, w: Float, height: Float, grab: Offset, finger: Offset, r: Float) =
        drawCurl(front, back, h, w, height, grab, finger, r, Rect(h, 0f, h + w, height), Color.Gray)
    fun DrawScope.drawNoShadow(front: ImageBitmap, back: ImageBitmap, h: Float, w: Float, height: Float, grab: Offset, finger: Offset, r: Float) =
        drawCurl(front, back, h, w, height, grab, finger, r, null, Color.Gray)
}

/** The paints for a turn's two images, made once per turn rather than every frame. */
class CurlPaints(front: ImageBitmap, back: ImageBitmap) {
    val front = Paint().apply { shader = ImageShader(front); isAntiAlias = true }
    val back = Paint().apply { shader = ImageShader(back); isAntiAlias = true }
}
