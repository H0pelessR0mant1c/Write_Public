package app.write.ui

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A page's corners in a picture, each as a fraction of the picture's width and height (0..1):
 * top-left, top-right, bottom-right, bottom-left.
 */
data class Quad(val tlx: Float, val tly: Float, val trx: Float, val try_: Float, val brx: Float, val bry: Float, val blx: Float, val bly: Float) {
    val xs get() = floatArrayOf(tlx, trx, brx, blx)
    val ys get() = floatArrayOf(tly, try_, bry, bly)

    fun with(corner: Int, x: Float, y: Float): Quad {
        val cx = x.coerceIn(0f, 1f); val cy = y.coerceIn(0f, 1f)
        return when (corner) { 0 -> copy(tlx = cx, tly = cy); 1 -> copy(trx = cx, try_ = cy); 2 -> copy(brx = cx, bry = cy); else -> copy(blx = cx, bly = cy) }
    }

    /** Largest corner movement from [o], as a fraction of the picture. */
    fun distance(o: Quad): Float = (0..3).maxOf { maxOf(abs(xs[it] - o.xs[it]), abs(ys[it] - o.ys[it])) }

    /** Area as a fraction of the picture (shoelace formula). */
    fun area(): Float {
        var a = 0f
        for (i in 0..3) { val j = (i + 1) % 4; a += xs[i] * ys[j] - xs[j] * ys[i] }
        return abs(a) / 2
    }

    /** True if the corners go round without crossing (a usable page outline). */
    fun isConvex(): Boolean {
        var sign = 0
        for (i in 0..3) {
            val a = i; val b = (i + 1) % 4; val c = (i + 2) % 4
            val cross = (xs[b] - xs[a]) * (ys[c] - ys[b]) - (ys[b] - ys[a]) * (xs[c] - xs[b])
            val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
            if (s == 0) return false
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    companion object {
        /** The whole picture, slightly inset so the handles are easy to grab. */
        val WHOLE = Quad(0.04f, 0.04f, 0.96f, 0.04f, 0.96f, 0.96f, 0.04f, 0.96f)
    }
}

/**
 * Finds a page in a photo and flattens it, entirely on the device and without any library.
 *
 * Since 1.6 the page is found by its edges, not its brightness: strong colour and brightness edges are found, straight
 * lines are fitted to them (a Hough transform), and every four-sided shape made from two roughly horizontal and two
 * roughly vertical lines is scored by how much of each side lies on a real edge, how different inside and outside
 * are along it, and whether it looks like a page or card rather than the picture's own border. Glare and reflections
 * (bright areas without straight edges) don't make a page. The 1.5 method (largest bright region) remains as one more
 * candidate, judged by the same score. The flattening is a perspective transform with bilinear sampling, and the
 * person can always move the corners themselves.
 */
object DocumentScan {
    private const val WORK = 256

    /** Finds the page in a picture, or null if no clear page outline stands out. */
    fun detect(a: Argb): Quad? {
        val (r, w, h) = gray(a.width, a.height) { x, y -> (a.px[y * a.width + x] shr 16) and 0xff }
        val (g, _, _) = gray(a.width, a.height) { x, y -> (a.px[y * a.width + x] shr 8) and 0xff }
        val (b, _, _) = gray(a.width, a.height) { x, y -> a.px[y * a.width + x] and 0xff }
        val l = IntArray(w * h) { (r[it] * 299 + g[it] * 587 + b[it] * 114) / 1000 }
        return detectPlanes(listOf(l, r, g, b), w, h)
    }

    /** Same, for a camera frame's brightness plane ([rowStride] bytes per row). */
    fun detectLuma(y: ByteArray, width: Int, height: Int, rowStride: Int = width): Quad? {
        val (g, w, h) = gray(width, height) { x, yy -> y[yy * rowStride + x].toInt() and 0xff }
        return detectGray(g, w, h)
    }

    /** Brightness only (the camera's preview frames). */
    internal fun detectGray(g: IntArray, w: Int, h: Int): Quad? = detectPlanes(listOf(g), w, h)

    /** The first plane is brightness; any others (red, green, blue) add colour edges. */
    private fun detectPlanes(planes: List<IntArray>, w: Int, h: Int): Quad? {
        if (w < 8 || h < 8) return null
        val blurred = planes.map { blur(it, w, h) }
        val edge = edges(blurred, w, h)
        val candidates = ArrayList<Quad>()
        candidates += fromLines(edge, w, h)
        val bright = brightRegion(blurred[0], w, h)
        bright?.let { candidates += it }
        var best: Quad? = null; var bestScore = 0f
        for (q in candidates) {
            val s = score(q, edge, blurred, w, h)
            if (s > bestScore) { bestScore = s; best = q }
        }
        // Nothing with clear straight edges: fall back to the 1.5 reading (white paper on a darker surface), which
        // also copes with a page whose corner is cut off by the picture's edge.
        // The fallback must still look like a page: not a band of the picture running off two or more of its sides
        // (in 1.6.0 a laptop's keyboard deck, touching the bottom and both sides, was called "Page found").
        return best?.takeIf { bestScore >= MIN_SCORE } ?: bright?.takeIf { sidesOnFrame(it) <= 1 }
    }

    private const val MIN_SCORE = 0.42f

    /** How many of [q]'s sides lie along the picture's own border. */
    internal fun sidesOnFrame(q: Quad): Int {
        val xs = q.xs; val ys = q.ys; var n = 0
        for (i in 0..3) {
            val j = (i + 1) % 4
            if (xs[i] < F && xs[j] < F || xs[i] > 1 - F && xs[j] > 1 - F || ys[i] < F && ys[j] < F || ys[i] > 1 - F && ys[j] > 1 - F) n++
        }
        return n
    }
    /** How close to the picture's border (fraction) a side must run to count as lying on it. */
    private const val F = 0.02f

    private fun blur(g: IntArray, w: Int, h: Int): IntArray {
        val b = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0; var n = 0
            for (dy in -1..1) for (dx in -1..1) { val xx = x + dx; val yy = y + dy; if (xx in 0 until w && yy in 0 until h) { s += g[yy * w + xx]; n++ } }
            b[y * w + x] = s / n
        }
        return b
    }

    /** Edge strength 0..1 per pixel: the strongest Sobel gradient over the planes, scaled to the picture's own range. */
    internal fun edges(planes: List<IntArray>, w: Int, h: Int): FloatArray {
        val m = FloatArray(w * h)
        for (p in planes) for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = (p[i - w + 1] + 2 * p[i + 1] + p[i + w + 1]) - (p[i - w - 1] + 2 * p[i - 1] + p[i + w - 1])
            val gy = (p[i + w - 1] + 2 * p[i + w] + p[i + w + 1]) - (p[i - w - 1] + 2 * p[i - w] + p[i - w + 1])
            val v = kotlin.math.sqrt((gx * gx + gy * gy).toFloat())
            if (v > m[i]) m[i] = v
        }
        val sorted = m.copyOf().also { it.sort() }
        val top = max(24f, sorted[(sorted.size * 0.97).toInt().coerceAtMost(sorted.size - 1)])
        for (i in m.indices) m[i] = min(1f, m[i] / top)
        return m
    }

    private class Line(val rho: Float, val theta: Float, val votes: Float)

    /** Straight lines through strong edges (Hough transform), strongest first, without near-duplicates. */
    private fun lines(edge: FloatArray, w: Int, h: Int): List<Line> {
        val thetas = 180
        val diag = hypot(w.toFloat(), h.toFloat()).toInt() + 1
        val acc = FloatArray(thetas * (2 * diag + 1))
        val cos = FloatArray(thetas) { kotlin.math.cos(Math.PI * it / thetas).toFloat() }
        val sin = FloatArray(thetas) { kotlin.math.sin(Math.PI * it / thetas).toFloat() }
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val e = edge[y * w + x]; if (e < 0.35f) continue
            for (t in 0 until thetas) {
                val r = (x * cos[t] + y * sin[t]).roundToInt() + diag
                acc[t * (2 * diag + 1) + r] += e
            }
        }
        val out = ArrayList<Line>()
        val minVotes = min(w, h) * 0.12f
        val order = acc.indices.filter { acc[it] >= minVotes }.sortedByDescending { acc[it] }
        for (i in order) {
            val t = i / (2 * diag + 1); val r = i % (2 * diag + 1) - diag
            val theta = (Math.PI * t / thetas).toFloat()
            if (out.any { o -> abs(o.rho - r) < 6 && angleGap(o.theta, theta) < 0.09f || abs(o.rho + r) < 6 && angleGap(o.theta, theta) > 3.05f }) continue
            out += Line(r.toFloat(), theta, acc[i])
            if (out.size >= 24) break
        }
        return out
    }

    private fun angleGap(a: Float, b: Float) = abs(a - b)

    private fun cross(a: Line, b: Line): Pair<Float, Float>? {
        val ca = kotlin.math.cos(a.theta); val sa = kotlin.math.sin(a.theta)
        val cb = kotlin.math.cos(b.theta); val sb = kotlin.math.sin(b.theta)
        val d = ca * sb - sa * cb
        if (abs(d) < 1e-3f) return null
        return ((a.rho * sb - b.rho * sa) / d) to ((ca * b.rho - cb * a.rho) / d)
    }

    /**
     * Four-sided shapes from two pairs of lines: each pair roughly parallel, the pairs roughly at right angles (in any
     * rotation, so a page lying at 45° is found too).
     */
    private fun fromLines(edge: FloatArray, w: Int, h: Int): List<Quad> {
        val pi = Math.PI.toFloat()
        val ls = lines(edge, w, h)
        fun gap(a: Float, b: Float): Float { val d = abs(a - b) % pi; return min(d, pi - d) }
        val pairs = ArrayList<Pair<Line, Line>>()
        for (i in ls.indices) for (j in i + 1 until ls.size) if (gap(ls[i].theta, ls[j].theta) < 0.6f) pairs += ls[i] to ls[j]
        val out = ArrayList<Quad>()
        for (a in pairs.indices) for (b in a + 1 until pairs.size) {
            val (a1, a2) = pairs[a]; val (b1, b2) = pairs[b]
            if (gap(a1.theta, b1.theta) < 0.85f) continue
            val pts = listOf(cross(a1, b1), cross(a1, b2), cross(a2, b2), cross(a2, b1))
            if (pts.any { it == null }) continue
            val p = pts.map { it!! }
            if (p.any { (x, y) -> x < -0.02f * w || x > 1.02f * w || y < -0.02f * h || y > 1.02f * h }) continue
            order(p.map { (x, y) -> x / w to y / h })?.let { out += it }
            if (out.size > 4000) return out
        }
        return out
    }

    /** Corners in the order top-left, top-right, bottom-right, bottom-left, or null if they don't make a page outline. */
    private fun order(p: List<Pair<Float, Float>>): Quad? {
        val c = p.map { (x, y) -> x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f) }
        val tl = c.minBy { it.first + it.second }; val br = c.maxBy { it.first + it.second }
        val tr = c.maxBy { it.first - it.second }; val bl = c.minBy { it.first - it.second }
        if (setOf(tl, tr, br, bl).size < 4) return null
        val q = Quad(tl.first, tl.second, tr.first, tr.second, br.first, br.second, bl.first, bl.second)
        return q.takeIf { it.isConvex() }
    }

    /**
     * How page-like [q] is (0..1): each side must lie on an edge along most of its length and separate different
     * inside and outside; its corners near right angles (allowing for perspective); a sensible size; and not the
     * picture's own border.
     */
    private fun score(q: Quad, edge: FloatArray, planes: List<IntArray>, w: Int, h: Int): Float {
        val area = q.area()
        if (area < 0.03f || area > 0.93f) return 0f
        val xs = q.xs; val ys = q.ys
        // Sides lying on the frame: an area running off two or more sides is background, not a page.
        var onFrame = 0
        for (i in 0..3) {
            val j = (i + 1) % 4
            val ax = xs[i]; val ay = ys[i]; val bx = xs[j]; val by = ys[j]
            if ((ax < F && bx < F) || (ax > 1 - F && bx > 1 - F) || (ay < F && by < F) || (ay > 1 - F && by > 1 - F)) onFrame++
        }
        // A page running out of view is a big one; a small shape against the border is a corner of the background.
        if (onFrame >= 3 || onFrame == 2 && area < 0.35f || onFrame == 1 && area < 0.2f) return 0f
        // A thin strip (a shelf edge, a band of pattern) isn't a page or card.
        val sideLens = (0..3).map { i -> val j = (i + 1) % 4; hypot((xs[j] - xs[i]) * w, (ys[j] - ys[i]) * h) }
        if (sideLens.min() / sideLens.max() < 0.22f) return 0f
        val cover = FloatArray(4); val contrast = FloatArray(4)
        for (i in 0..3) {
            val j = (i + 1) % 4
            val ax = xs[i] * w; val ay = ys[i] * h; val bx = xs[j] * w; val by = ys[j] * h
            val len = hypot(bx - ax, by - ay); if (len < 8) return 0f
            // A side along the picture's border: the page carries on out of view, so there's no edge to find there.
            if (xs[i] < F && xs[j] < F || xs[i] > 1 - F && xs[j] > 1 - F || ys[i] < F && ys[j] < F || ys[i] > 1 - F && ys[j] > 1 - F) {
                cover[i] = -1f; contrast[i] = -1f; continue
            }
            val nx = -(by - ay) / len; val ny = (bx - ax) / len
            // Inward normal: towards the centre.
            val cx = xs.average().toFloat() * w; val cy = ys.average().toFloat() * h
            val sign = if ((cx - (ax + bx) / 2) * nx + (cy - (ay + by) / 2) * ny > 0) 1f else -1f
            val steps = (len / 2).toInt().coerceAtLeast(8)
            var hit = 0; var diff = 0f; var n = 0
            for (s in 1 until steps) {
                val t = s.toFloat() / steps
                if (t < 0.08f || t > 0.92f) continue // corners may be rounded
                val px = ax + (bx - ax) * t; val py = ay + (by - ay) * t
                var e = 0f
                for (o in -3..3) { val x = (px + nx * o).roundToInt(); val y = (py + ny * o).roundToInt(); if (x in 0 until w && y in 0 until h) e = max(e, edge[y * w + x]) }
                if (e > 0.3f) hit++
                val ix = (px + nx * sign * 4).roundToInt(); val iy = (py + ny * sign * 4).roundToInt()
                val ox = (px - nx * sign * 4).roundToInt(); val oy = (py - ny * sign * 4).roundToInt()
                if (ix in 0 until w && iy in 0 until h && ox in 0 until w && oy in 0 until h) {
                    var d = 0; for (p in planes) d = kotlin.math.max(d, abs(p[iy * w + ix] - p[oy * w + ox])); diff += d
                }
                n++
            }
            if (n == 0) return 0f
            cover[i] = hit.toFloat() / n
            contrast[i] = min(1f, diff / n / 40f)
        }
        // Sides along the picture's border (cover -1): the page carries on out of view, so there's no edge to find there.
        val real = (0..3).filter { cover[it] >= 0f }
        val minCover = real.minOf { cover[it] }; val meanCover = real.map { cover[it] }.average().toFloat()
        val meanContrast = real.map { contrast[it] }.average().toFloat()
        if (minCover < 0.25f) return 0f
        // With a side on the border, the others have to be clearly real edges with a clear change across them.
        if (onFrame >= 1 && (minCover < 0.5f || meanContrast < 0.5f)) return 0f
        // Corner angles: a page seen at an angle still has corners between about 50° and 130°.
        var angle = 1f
        for (i in 0..3) {
            val a = (i + 3) % 4; val b = (i + 1) % 4
            val ux = (xs[a] - xs[i]) * w; val uy = (ys[a] - ys[i]) * h; val vx = (xs[b] - xs[i]) * w; val vy = (ys[b] - ys[i]) * h
            val cos = (ux * vx + uy * vy) / (hypot(ux, uy) * hypot(vx, vy))
            if (abs(cos) > 0.64f) return 0f
            angle -= abs(cos) * 0.25f
        }
        val sizeBonus = min(1f, area / 0.15f) * 0.15f + 0.85f
        return (0.55f * meanCover + 0.25f * minCover + 0.2f * meanContrast) * angle * sizeBonus * (1f - 0.12f * onFrame)
    }

    /** Down-scales to at most [WORK] px on the long side with a box filter. */
    private inline fun gray(width: Int, height: Int, at: (Int, Int) -> Int): Triple<IntArray, Int, Int> {
        val step = max(1, (max(width, height) + WORK - 1) / WORK)
        val w = max(1, width / step); val h = max(1, height / step)
        val g = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0; var n = 0
            val y0 = y * step; val x0 = x * step
            var yy = y0; while (yy < min(height, y0 + step)) { var xx = x0; while (xx < min(width, x0 + step)) { sum += at(xx, yy); n++; xx += max(1, step / 2) }; yy += max(1, step / 2) }
            g[y * w + x] = if (n == 0) 0 else sum / n
        }
        return Triple(g, w, h)
    }

    private fun lum(c: Int): Int = (((c shr 16) and 0xff) * 299 + ((c shr 8) and 0xff) * 587 + (c and 0xff) * 114) / 1000

    /** The 1.5 method: the largest bright region (paper on a darker surface), corners at its extreme points. */
    private fun brightRegion(b: IntArray, w: Int, h: Int): Quad? {
        if (w < 8 || h < 8) return null
        val t = otsu(b)
        // Print on the page is dark: close small dark gaps inside bright areas by treating near-threshold pixels as page.
        val bright = BooleanArray(w * h) { b[it] > t }
        // Largest connected bright region.
        val label = IntArray(w * h) { -1 }
        val queue = IntArray(w * h)
        var best = -1; var bestSize = 0
        for (start in 0 until w * h) {
            if (!bright[start] || label[start] >= 0) continue
            var head = 0; var tail = 0
            queue[tail++] = start; label[start] = start
            while (head < tail) {
                val p = queue[head++]; val x = p % w; val y = p / w
                if (x > 0) { val q = p - 1; if (bright[q] && label[q] < 0) { label[q] = start; queue[tail++] = q } }
                if (x < w - 1) { val q = p + 1; if (bright[q] && label[q] < 0) { label[q] = start; queue[tail++] = q } }
                if (y > 0) { val q = p - w; if (bright[q] && label[q] < 0) { label[q] = start; queue[tail++] = q } }
                if (y < h - 1) { val q = p + w; if (bright[q] && label[q] < 0) { label[q] = start; queue[tail++] = q } }
            }
            if (tail > bestSize) { bestSize = tail; best = start }
        }
        val total = w * h
        if (best < 0 || bestSize < total * 0.12f || bestSize > total * 0.97f) return null
        // Corners: the region's extreme points along the two diagonals.
        var tl = Int.MAX_VALUE; var br = Int.MIN_VALUE; var tr = Int.MIN_VALUE; var bl = Int.MAX_VALUE
        var tlp = 0; var brp = 0; var trp = 0; var blp = 0
        for (p in 0 until total) {
            if (label[p] != best) continue
            val x = p % w; val y = p / w
            val s = x + y; val d = x - y
            if (s < tl) { tl = s; tlp = p }
            if (s > br) { br = s; brp = p }
            if (d > tr) { tr = d; trp = p }
            if (d < bl) { bl = d; blp = p }
        }
        fun fx(p: Int) = ((p % w) + 0.5f) / w
        fun fy(p: Int) = ((p / w) + 0.5f) / h
        val q = Quad(fx(tlp), fy(tlp), fx(trp), fy(trp), fx(brp), fy(brp), fx(blp), fy(blp))
        if (!q.isConvex() || q.area() < 0.10f) return null
        return q
    }

    /** Otsu's threshold on 0..255 values. */
    private fun otsu(v: IntArray): Int {
        val hist = IntArray(256); for (x in v) hist[x.coerceIn(0, 255)]++
        val total = v.size.toDouble()
        var sum = 0.0; for (i in 0..255) sum += i * hist[i].toDouble()
        var sumB = 0.0; var wB = 0.0; var bestVar = -1.0; var best = 127
        for (i in 0..255) {
            wB += hist[i]; if (wB == 0.0) continue
            val wF = total - wB; if (wF == 0.0) break
            sumB += i * hist[i].toDouble()
            val mB = sumB / wB; val mF = (sum - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > bestVar) { bestVar = between; best = i }
        }
        return best
    }

    /**
     * Flattens the page inside [q] into an upright rectangle, sized from the page's own edge lengths and at most
     * [maxSide] px on its long side.
     */
    fun warp(src: Argb, q: Quad, maxSide: Int = 2480): Argb {
        val W = src.width.toFloat(); val H = src.height.toFloat()
        val px = FloatArray(4) { q.xs[it] * W }; val py = FloatArray(4) { q.ys[it] * H }
        fun len(a: Int, b: Int) = hypot(px[a] - px[b], py[a] - py[b])
        var ow = max(len(0, 1), len(3, 2)); var oh = max(len(0, 3), len(1, 2))
        val scale = min(1f, maxSide / max(ow, oh))
        ow *= scale; oh *= scale
        val outW = max(1, ow.roundToInt()); val outH = max(1, oh.roundToInt())
        val m = homography(floatArrayOf(0f, outW.toFloat(), outW.toFloat(), 0f), floatArrayOf(0f, 0f, outH.toFloat(), outH.toFloat()), px, py)
        val out = IntArray(outW * outH)
        val sw = src.width; val sh = src.height; val s = src.px
        for (y in 0 until outH) {
            val fy = y + 0.5f
            for (x in 0 until outW) {
                val fx = x + 0.5f
                val d = m[6] * fx + m[7] * fy + 1f
                val u = (m[0] * fx + m[1] * fy + m[2]) / d - 0.5f
                val v = (m[3] * fx + m[4] * fy + m[5]) / d - 0.5f
                val x0 = u.toInt().coerceIn(0, sw - 1); val y0 = v.toInt().coerceIn(0, sh - 1)
                val x1 = min(sw - 1, x0 + 1); val y1 = min(sh - 1, y0 + 1)
                val ax = (u - x0).coerceIn(0f, 1f); val ay = (v - y0).coerceIn(0f, 1f)
                out[y * outW + x] = mix(mix(s[y0 * sw + x0], s[y0 * sw + x1], ax), mix(s[y1 * sw + x0], s[y1 * sw + x1], ax), ay)
            }
        }
        return Argb(outW, outH, out)
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(sh: Int) = (((a shr sh) and 0xff) * (1 - t) + ((b shr sh) and 0xff) * t).roundToInt().coerceIn(0, 255)
        return (0xff shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /**
     * The 3×3 projective transform (as 8 values, the last fixed at 1) taking points (x[i], y[i]) to (u[i], v[i]).
     * Solved by Gaussian elimination with partial pivoting.
     */
    internal fun homography(x: FloatArray, y: FloatArray, u: FloatArray, v: FloatArray): FloatArray {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0..3) {
            a[2 * i] = doubleArrayOf(x[i].toDouble(), y[i].toDouble(), 1.0, 0.0, 0.0, 0.0, -(x[i] * u[i]).toDouble(), -(y[i] * u[i]).toDouble(), u[i].toDouble())
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x[i].toDouble(), y[i].toDouble(), 1.0, -(x[i] * v[i]).toDouble(), -(y[i] * v[i]).toDouble(), v[i].toDouble())
        }
        for (c in 0 until 8) {
            var p = c; for (r in c + 1 until 8) if (abs(a[r][c]) > abs(a[p][c])) p = r
            val tmp = a[c]; a[c] = a[p]; a[p] = tmp
            val d = a[c][c]; if (abs(d) < 1e-12) return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)
            for (k in c until 9) a[c][k] /= d
            for (r in 0 until 8) if (r != c) { val f = a[r][c]; if (f != 0.0) for (k in c until 9) a[r][k] -= f * a[c][k] }
        }
        return FloatArray(8) { a[it][8].toFloat() }
    }
}
