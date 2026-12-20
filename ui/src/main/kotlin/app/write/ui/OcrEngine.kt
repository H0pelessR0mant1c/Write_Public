package app.write.ui

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import java.security.MessageDigest

/** Decoded pixels, 0xAARRGGBB, row by row. */
class Argb(val width: Int, val height: Int, val px: IntArray)

/**
 * On-device text recognition with PaddleOCR's PP-OCRv6 small models (Apache-2.0) run by ONNX Runtime. Chosen over
 * PP-OCRv3/v5 (1.6.6 and earlier) on the owner's private photo set: handwriting 30% to 50% of words read, printed
 * 89% to 91%, at the same speed.
 * Nothing leaves the device: the models are bundled in the app and checked against pinned SHA-256 sums before use,
 * so a swapped model file is refused rather than run.
 *
 * Steps: find text regions (DB detector), cut each one out, read it (CTC recogniser), order lines top-to-bottom.
 */
class OnnxOcr(
    private val load: (String) -> ByteArray?, private val decode: (ByteArray) -> Argb?,
    /** Long side, in pixels, the picture is scaled to for finding text. */
    private val detLimit: Int = LIMIT,
    /** Read each line along its own slant (true), or as an upright rectangle around it (1.6.0 and earlier). */
    private val rotated: Boolean = true,
    private val detFile: String = "det-v6.onnx",
    private val recFile: String = "rec-v6.onnx",
    private val dictFile: String = "dict-v6.txt",
    private val pinned: Map<String, String> = PINNED,
    /** Feed colour channels blue, green, red, the order PaddleOCR's models were trained with. */
    private val bgr: Boolean = true,
    /** Also look for text in full-detail tiles of a large photo (small, distant text). */
    private val tiles: Boolean = false,
    /** Read unsure, upside-down or sideways lines the other way round too, keeping the surer reading. */
    private val turn: Boolean = false,
    /** How far each found line is grown back out (the detector finds a shrunk core of each line). */
    private val unclip: Float = 1.5f,
    /** Extra room at both ends of a line, as a share of its height, so first and last letters aren't cut off. */
    private val endPad: Float = 0.2f,
    /**
     * A handwriting reader (TrOCR: an image encoder and a text decoder, plus its token list), used per line: lines the
     * printed reader is unsure of, or that don't come out as real words, are read again by it and the better reading
     * is kept. Null: printed reader only.
     */
    private val hand: Triple<String, String, String>? = null,
    /** Below this confidence (0..1) a line is also tried with the handwriting reader. */
    private val handBelow: Float = 0.93f,
    /** A word list (one per line) used to tell real words from misreadings. */
    private val wordsFile: String? = null,
    /** Turn pages photographed sideways before reading (menus, notebooks shot lying down: 43% to 91% of words read). */
    private val sideways: Boolean = true,
) : Ocr {
    private class Models(val env: OrtEnvironment, val det: OrtSession, val rec: OrtSession, val chars: List<String>,
                         val henc: OrtSession? = null, val hdec: OrtSession? = null, val vocab: List<String> = emptyList(), val words: Set<String> = emptySet())

    private val lock = Mutex()
    private var models: Models? = null

    private fun open(): Models {
        models?.let { return it }
        fun get(name: String): ByteArray {
            val b = load("ocr/$name") ?: throw IllegalStateException("OCR model missing")
            val sum = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
            check(sum == pinned[name]) { "OCR model failed its integrity check" }
            return b
        }
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(maxOf(1, minOf(4, Runtime.getRuntime().availableProcessors()))) }
        val det = env.createSession(get(detFile), opts)
        val rec = env.createSession(get(recFile), opts)
        val dict = String(get(dictFile), Charsets.UTF_8).split('\n').let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        val henc = hand?.let { env.createSession(get(it.first), opts) }
        val hdec = hand?.let { env.createSession(get(it.second), opts) }
        val vocab = hand?.let { String(get(it.third), Charsets.UTF_8).split('\n') } ?: emptyList()
        val words = wordsFile?.let { String(get(it), Charsets.UTF_8).split('\n').map { w -> w.trim().lowercase() }.filter { w -> w.isNotEmpty() }.toHashSet() } ?: emptySet()
        return Models(env, det, rec, dict + " ", henc, hdec, vocab, words).also { models = it }
    }

    override suspend fun recognise(image: ByteArray): String = withContext(Dispatchers.Default) {
        lock.withLock {
            val img = decode(image) ?: return@withLock ""
            recognise(open(), img)
        }
    }

    override suspend fun recognise(image: Argb): String = withContext(Dispatchers.Default) { lock.withLock { recognise(open(), image) } }

    override suspend fun readLines(image: Argb): List<app.write.core.scan.TextLine> = withContext(Dispatchers.Default) {
        lock.withLock {
            val m = open()
            dropStrays(linesOf(m, image).mapNotNull { (b0, t, conf) ->
                val text = t.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                app.write.core.scan.TextLine(b0.x0 / image.width, b0.y0 / image.height, b0.x1 / image.width, b0.y1 / image.height, text, conf, AccentMarks.leftOf(image, b0.x0, b0.y0, b0.x1, b0.y1))
            })
        }
    }

    /**
     * The reader knows 50 languages, so on an English page it sometimes reads a keycap, a speck or a glint as a lone
     * Chinese or Japanese character. When a page is clearly in Latin letters, such short lines made only of those
     * characters are dropped. A page that is mostly Chinese keeps them all.
     */
    internal fun dropStrays(lines: List<app.write.core.scan.TextLine>): List<app.write.core.scan.TextLine> {
        fun cjk(c: Char) = Character.UnicodeScript.of(c.code).let { it == Character.UnicodeScript.HAN || it == Character.UnicodeScript.HIRAGANA || it == Character.UnicodeScript.KATAKANA || it == Character.UnicodeScript.HANGUL }
        var latin = 0; var east = 0
        for (l in lines) if (l.confidence >= 0.9f) for (c in l.text) { if (cjk(c)) east++ else if (c.isLetter()) latin++ }
        if (latin < 20 || east * 10 > latin) return lines
        return lines.filterNot { l -> val t = l.text.filterNot { it.isWhitespace() }; t.length <= 3 && t.any(::cjk) && t.all { cjk(it) || !it.isLetterOrDigit() } }
    }

    /**
     * A line of text: the upright rectangle around it ([x0]..[x1], [y0]..[y1]) and, for slanted lines, its own centre,
     * direction ([ux], [uy]) and half length and height along that direction.
     */
    private data class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float,
                           val cx: Float = 0f, val cy: Float = 0f, val ux: Float = 1f, val uy: Float = 0f, val hw: Float = 0f, val hh: Float = 0f) {
        val slanted get() = hw > 0f && (kotlin.math.abs(uy) > 0.035f || ux < 0f || kotlin.math.abs(ux) < 0.5f)
        /** The same line read the other way round (upside down). */
        fun flipped(): Box = if (hw > 0f) copy(ux = -ux, uy = -uy) else copy(cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, ux = -1f, uy = 0f, hw = (x1 - x0) / 2, hh = (y1 - y0) / 2)
        /** An upright tall box read as a sideways line, top to bottom ([down]) or bottom to top. */
        fun sideways(down: Boolean): Box = copy(cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, ux = 0f, uy = if (down) 1f else -1f, hw = (y1 - y0) / 2, hh = (x1 - x0) / 2)
    }

    private fun recognise(m: Models, img: Argb): String {
        val lines = linesOf(m, img).mapNotNull { (b, t, _) -> t.trim().takeIf { it.isNotEmpty() }?.let { b to it } }
        return order(lines)
    }

    /**
     * Text regions in the whole picture and, with [tiles] on and a large photo, also in full-detail tiles of it, so small
     * or distant text that vanishes when the whole photo is shrunk is still found. A tile's region is kept only where
     * the whole-picture pass found nothing.
     */
    private fun detectAll(m: Models, img: Argb): List<Box> {
        val whole = detect(m, img, detLimit)
        val long = maxOf(img.width, img.height)
        if (!tiles || long <= detLimit * 1.25) return whole
        val t = detLimit; val step = t - t / 8
        val out = ArrayList(whole)
        var ty = 0
        while (true) {
            var tx = 0
            val th = minOf(t, img.height - ty)
            while (true) {
                val tw = minOf(t, img.width - tx)
                val tile = Argb(tw, th, IntArray(tw * th) { i -> img.px[(ty + i / tw) * img.width + tx + i % tw] })
                for (b in detect(m, tile, t)) {
                    val g = b.copy(x0 = b.x0 + tx, x1 = b.x1 + tx, y0 = b.y0 + ty, y1 = b.y1 + ty, cx = if (b.hw > 0f) b.cx + tx else 0f, cy = if (b.hw > 0f) b.cy + ty else 0f)
                    val area = (g.x1 - g.x0) * (g.y1 - g.y0)
                    // Already covered by a line found before (in the whole picture or an overlapping tile)?
                    if (out.none { o -> overlap(o, g) > 0.3f * area }) out += g
                }
                if (tx + tw >= img.width) break
                tx = minOf(tx + step, img.width - t).coerceAtLeast(0)
            }
            if (ty + th >= img.height) break
            ty = minOf(ty + step, img.height - t).coerceAtLeast(0)
        }
        return out
    }

    private fun overlap(a: Box, b: Box): Float = maxOf(0f, minOf(a.x1, b.x1) - maxOf(a.x0, b.x0)) * maxOf(0f, minOf(a.y1, b.y1) - maxOf(a.y0, b.y0))

    /** The surest reading of a line: as found, and with [turn] on also upside down or sideways when that might be how it lies. */
    private fun bestReading(m: Models, img: Argb, b: Box): Triple<Box, String, Float> {
        val first = readScored(m, img, b)
        if (!turn) return Triple(b, first.first, first.second)
        val tall = b.hw == 0f && (b.y1 - b.y0) > (b.x1 - b.x0) * 1.6f
        val vertical = b.hw > 0f && kotlin.math.abs(b.ux) < 0.5f
        if (first.second >= 0.88f && !tall && !vertical) return Triple(b, first.first, first.second)
        val tries = buildList { add(b.flipped()); if (tall) { add(b.sideways(true)); add(b.sideways(false)) } }
        var best = Triple(b, first.first, first.second)
        for (c in tries) { val r = readScored(m, img, c); if (r.second > best.third + 0.05f && r.first.trim().length >= 2) best = Triple(c, r.first, r.second) }
        return best
    }

    private fun detect(m: Models, img: Argb, limit: Int): List<Box> {
        val s = minOf(1.0, limit.toDouble() / maxOf(img.width, img.height))
        val w = maxOf(32, Math.round(img.width * s / 32).toInt() * 32)
        val h = maxOf(32, Math.round(img.height * s / 32).toInt() * 32)
        val buf = FloatBuffer.allocate(3 * w * h)
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f); val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        sample(img, 0f, 0f, img.width.toFloat(), img.height.toFloat(), w, h) { c, i, v -> val o = if (bgr) 2 - c else c; buf.put(o * w * h + i, (v - mean[o]) / std[o]) }
        val prob = OnnxTensor.createTensor(m.env, buf, longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            m.det.run(mapOf(m.det.inputNames.first() to t)).use { r ->
                val out = (r.get(0) as OnnxTensor).floatBuffer
                FloatArray(w * h).also { out.get(it) }
            }
        }
        // Connected regions above the threshold, kept if confident enough, then grown back to the text's real extent.
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        val boxes = ArrayList<Box>()
        for (start in 0 until w * h) {
            if (seen[start] || prob[start] <= THRESH) continue
            var head = 0; var tail = 0
            queue[tail++] = start; seen[start] = true
            var x0 = w; var x1 = 0; var y0 = h; var y1 = 0; var sum = 0.0
            while (head < tail) {
                val i = queue[head++]; val x = i % w; val y = i / w
                sum += prob[i]
                if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
                if (x + 1 < w) { val j = i + 1; if (!seen[j] && prob[j] > THRESH) { seen[j] = true; queue[tail++] = j } }
                if (x > 0) { val j = i - 1; if (!seen[j] && prob[j] > THRESH) { seen[j] = true; queue[tail++] = j } }
                if (y + 1 < h) { val j = i + w; if (!seen[j] && prob[j] > THRESH) { seen[j] = true; queue[tail++] = j } }
                if (y > 0) { val j = i - w; if (!seen[j] && prob[j] > THRESH) { seen[j] = true; queue[tail++] = j } }
            }
            val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
            if (minOf(bw, bh) < 3 || sum / tail < BOX_THRESH) continue
            val sx = img.width.toFloat() / w; val sy = img.height.toFloat() / h
            if (rotated && tail >= 12) {
                // The line's own direction from the spread of its pixels (principal axis), then its extent along and across it.
                var mx = 0.0; var my = 0.0
                for (k in 0 until tail) { mx += queue[k] % w; my += queue[k] / w }
                mx /= tail; my /= tail
                var cxx = 0.0; var cyy = 0.0; var cxy = 0.0
                for (k in 0 until tail) { val dx = queue[k] % w - mx; val dy = queue[k] / w - my; cxx += dx * dx; cyy += dy * dy; cxy += dx * dy }
                val a = 0.5 * kotlin.math.atan2(2 * cxy, cxx - cyy)
                var ux = kotlin.math.cos(a).toFloat(); var uy = kotlin.math.sin(a).toFloat()
                if (ux < 0) { ux = -ux; uy = -uy }
                var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE; var lo2 = Float.MAX_VALUE; var hi2 = -Float.MAX_VALUE
                for (k in 0 until tail) {
                    val dx = (queue[k] % w - mx).toFloat(); val dy = (queue[k] / w - my).toFloat()
                    val along = dx * ux + dy * uy; val across = -dx * uy + dy * ux
                    if (along < lo) lo = along; if (along > hi) hi = along; if (across < lo2) lo2 = across; if (across > hi2) hi2 = across
                }
                val len = hi - lo + 1; val thick = hi2 - lo2 + 1
                val d = len * thick * unclip / (2f * (len + thick))
                val ccx = (mx + ux * (lo + hi) / 2 - uy * (lo2 + hi2) / 2 + 0.5).toFloat()
                val ccy = (my + uy * (lo + hi) / 2 + ux * (lo2 + hi2) / 2 + 0.5).toFloat()
                // In picture pixels (the detector's map is scaled the same way both ways, give or take rounding).
                val k = (sx + sy) / 2
                val hh = (thick / 2 + d) * k; val hw = (len / 2 + d) * k + endPad * hh
                val px = ccx * sx; val py = ccy * sy
                val ex = kotlin.math.abs(ux) * hw + kotlin.math.abs(uy) * hh; val ey = kotlin.math.abs(uy) * hw + kotlin.math.abs(ux) * hh
                boxes += Box((px - ex).coerceAtLeast(0f), (py - ey).coerceAtLeast(0f), (px + ex).coerceAtMost(img.width.toFloat()), (py + ey).coerceAtMost(img.height.toFloat()),
                    px, py, ux, uy, hw, hh)
            } else {
                val d = bw * bh * unclip / (2f * (bw + bh))
                val e = endPad * (bh + 2 * d) / 2
                boxes += Box(
                    ((x0 - d - e) * sx).coerceAtLeast(0f), ((y0 - d) * sy).coerceAtLeast(0f),
                    ((x1 + 1 + d + e) * sx).coerceAtMost(img.width.toFloat()), ((y1 + 1 + d) * sy).coerceAtMost(img.height.toFloat()),
                )
            }
            if (boxes.size >= MAX_BOXES) break
        }
        return boxes
    }

    private fun read(m: Models, img: Argb, b: Box): String = readScored(m, img, b).first

    /** GPT-2 style byte-level tokens back to text (each byte was stored as a printable character). */
    private fun bytesFromBpe(t: String): String {
        val map = HashMap<Char, Int>()
        val keep = (33..126) + (161..172) + (174..255)
        keep.forEach { map[it.toChar()] = it }
        var extra = 0
        for (b in 0..255) if (b !in keep) { map[(256 + extra).toChar()] = b; extra++ }
        val out = java.io.ByteArrayOutputStream()
        for (c in t) map[c]?.let { out.write(it) } ?: out.write(c.toString().toByteArray())
        return out.toByteArray().toString(Charsets.UTF_8)
    }

    /** Share of a reading's words (two letters or more) that are real words; null when it has none to judge. */
    private fun wordShare(m: Models, t: String): Float? {
        val ws = t.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length >= 2 }
        if (ws.isEmpty() || m.words.isEmpty()) return null
        return ws.count { it in m.words }.toFloat() / ws.size
    }

    private fun plausible(m: Models, t: String, conf: Float): Float = wordShare(m, t)?.let { 0.4f * conf + 0.6f * it } ?: conf

    /**
     * Every line's reading. Printed text is read a piece at a time, as the detector found it. A page that looks
     * handwritten (many pieces don't read as real words) has its pieces joined back into whole lines along the page's
     * slant first, since the handwriting reader reads whole lines; each line keeps the more plausible of the two readings.
     */
    private fun linesOf(m: Models, img0: Argb): List<Triple<Box, String, Float>> {
        val (img, boxes) = upright(m, img0)
        val reads = boxes.map { bestReading(m, img, it) }
        if (m.henc == null) return reads
        val doubtful = reads.count { (_, t, c) -> c < handBelow || (wordShare(m, t) ?: 1f) < 0.75f }
        if (reads.size < 4 || doubtful < reads.size * 0.3f) return reads.map { handOrPrinted(m, img, it) }
        return joinLines(reads).map { (line, parts) ->
            val printed = parts.joinToString(" ") { it.second.trim() }
            val pc = parts.map { it.third }.average().toFloat()
            val (ht, hc) = readHand(m, img, line, parts.map { it.first })
            if (ht.isNotBlank() && plausible(m, ht, hc) > plausible(m, printed, pc) + 0.02f) Triple(line, ht, hc) else Triple(line, printed, pc)
        }
    }

    /**
     * A page photographed sideways (most of its text runs up or down the picture) is turned a quarter round, whichever
     * way reads as more real words, before reading. Boxes are returned for the turned picture, mapped back afterwards
     * only through their reading order, which is all the callers use.
     */
    private fun upright(m: Models, img: Argb): Pair<Argb, List<Box>> {
        val boxes = detectAll(m, img)
        if (!sideways) return img to boxes
        var along = 0f; var across = 0f
        for (b in boxes) {
            val w = if (b.hw > 0f) 2 * b.hw else b.x1 - b.x0; val h = if (b.hw > 0f) 2 * b.hh else b.y1 - b.y0
            val area = w * h
            val vertical = if (b.hw > 0f) kotlin.math.abs(b.ux) < 0.5f else h > 1.6f * w
            if (vertical) across += area else along += area
        }
        if (boxes.size < 3 || across < along * 1.2f) return img to boxes
        fun score(i: Argb, bs: List<Box>): Float = bs.take(40).sumOf { b -> val (t, c) = readScored(m, i, b); (t.trim().length * plausible(m, t, c)).toDouble() }.toFloat()
        val cw = turned(img, true); val ccw = turned(img, false)
        val bcw = detectAll(m, cw); val bccw = detectAll(m, ccw)
        return if (score(cw, bcw) >= score(ccw, bccw)) cw to bcw else ccw to bccw
    }

    private fun turned(img: Argb, clockwise: Boolean): Argb {
        val w = img.width; val h = img.height
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val nx = if (clockwise) h - 1 - y else y; val ny = if (clockwise) x else w - 1 - x
            out[ny * h + nx] = img.px[y * w + x]
        }
        return Argb(h, w, out)
    }

    /** Pieces that sit on the same baseline (along the page's main slant), close enough to be one line, joined. */
    private fun joinLines(reads: List<Triple<Box, String, Float>>): List<Pair<Box, List<Triple<Box, String, Float>>>> {
        val dirs = reads.map { it.first }.filter { it.hw > 0f && it.ux > 0.3f }
        val ux = dirs.map { it.ux }.sorted().getOrNull(dirs.size / 2) ?: 1f
        val uy = dirs.map { it.uy }.sorted().getOrNull(dirs.size / 2) ?: 0f
        val norm = kotlin.math.sqrt(ux * ux + uy * uy); val dx = ux / norm; val dy = uy / norm
        class P(val r: Triple<Box, String, Float>, val a: Float, val p: Float, val half: Float, val h: Float)
        val ps = reads.map { r -> val b = r.first
            val cx = if (b.hw > 0f) b.cx else (b.x0 + b.x1) / 2; val cy = if (b.hw > 0f) b.cy else (b.y0 + b.y1) / 2
            val half = if (b.hw > 0f) b.hw else (b.x1 - b.x0) / 2; val h = if (b.hw > 0f) 2 * b.hh else b.y1 - b.y0
            P(r, dx * cx + dy * cy, -dy * cx + dx * cy, half, h) }
        // Chains: each piece joins the line whose last piece ends just before it, on about the same baseline (so a
        // line that curves across a bent page is followed piece by piece).
        val rows = ArrayList<MutableList<P>>()
        for (q in ps.sortedBy { it.a - it.half }) {
            val best = rows.filter { row -> val l = row.last()
                val gap = (q.a - q.half) - (l.a + l.half)
                gap > -0.5f * l.h && gap < 2.5f * maxOf(q.h, l.h) && kotlin.math.abs(q.p - l.p) < 0.5f * maxOf(q.h, l.h) }
                .minByOrNull { row -> kotlin.math.abs(q.p - row.last().p) }
            if (best != null) best += q else rows += mutableListOf(q)
        }
        val out = ArrayList<Pair<Box, List<Triple<Box, String, Float>>>>()
        for (row in rows) {
            val sorted = row.sortedBy { it.a }
            var cur = mutableListOf(sorted.first())
            fun flush() {
                val a0 = cur.minOf { it.a - it.half }; val a1 = cur.maxOf { it.a + it.half }
                val pc = cur.map { it.p }.average().toFloat(); val hh = cur.maxOf { it.h } / 2
                val ac = (a0 + a1) / 2; val hw = (a1 - a0) / 2
                val cx = dx * ac - dy * pc; val cy = dy * ac + dx * pc
                val xs = listOf(-1f, 1f).flatMap { s -> listOf(-1f, 1f).map { t -> cx + dx * hw * s - dy * hh * t } }
                val ys = listOf(-1f, 1f).flatMap { s -> listOf(-1f, 1f).map { t -> cy + dy * hw * s + dx * hh * t } }
                out += Box(xs.min(), ys.min(), xs.max(), ys.max(), cx, cy, dx, dy, hw, hh) to cur.map { it.r }
            }
            for (q in sorted.drop(1)) {
                val gap = q.a - q.half - (cur.last().a + cur.last().half)
                if (gap > 2.5f * maxOf(q.h, cur.last().h)) { flush(); cur = mutableListOf(q) } else cur += q
            }
            flush()
        }
        return out
    }

    /** Per line: keep the printed reading, or the handwriting reader's if it's the more plausible one. */
    private fun handOrPrinted(m: Models, img: Argb, r: Triple<Box, String, Float>): Triple<Box, String, Float> {
        if (m.henc == null || m.hdec == null) return r
        val (b, t, conf) = r
        val share = wordShare(m, t)
        if (conf >= handBelow && (share == null || share >= 0.75f)) return r
        val (ht, hc) = readHand(m, img, b)
        if (ht.isBlank()) return r
        return if (plausible(m, ht, hc) > plausible(m, t, conf) + 0.02f) Triple(b, ht, hc) else r
    }

    /** TrOCR: the line, stretched to 384×384, is encoded once; the text is then decoded a token at a time (greedy). */
    private fun readHand(m: Models, img: Argb, b: Box, pieces: List<Box>? = null): Pair<String, Float> {
        val enc = m.henc ?: return "" to 0f; val dec = m.hdec ?: return "" to 0f
        val n = 384
        val buf = FloatBuffer.allocate(3 * n * n)
        if (pieces != null && pieces.size > 1) {
            // Each piece straightened on its own (along its own slant) at one height, laid side by side.
            val sh = 64
            val strips = pieces.sortedBy { if (it.hw > 0f) it.cx * b.ux + it.cy * b.uy else (it.x0 + it.x1) / 2 * b.ux + (it.y0 + it.y1) / 2 * b.uy }.map { q ->
                val qh = if (q.hw > 0f) 2 * q.hh else q.y1 - q.y0; val qw = if (q.hw > 0f) 2 * q.hw else q.x1 - q.x0
                val w = Math.round((qw + qh * 0.3f) * sh / (qh * (1 + 2 * 0.12f))).coerceIn(4, 4000)
                val px = FloatArray(3 * sh * w)
                if (q.hw > 0f) sampleRotated(img, q.cx, q.cy, q.ux, q.uy, q.hw + q.hh * 0.15f, q.hh * 1.12f, w, sh) { c, i, v -> px[c * sh * w + i] = v }
                else sample(img, q.x0 - qh * 0.075f, q.y0 - qh * 0.12f, qw + qh * 0.15f, qh * 1.24f, w, sh) { c, i, v -> px[c * sh * w + i] = v }
                w to px
            }
            val gap = sh / 4
            val total = strips.sumOf { it.first } + gap * (strips.size - 1)
            // Paper colour for the gaps: the strip's median brightness.
            val paper = strips.flatMap { (w, px) -> (0 until sh * w step 7).map { px[it] } }.sorted().let { it[it.size / 2] }
            for (y in 0 until n) for (x in 0 until n) {
                val sx = (x + 0.5f) * total / n; val sy = ((y + 0.5f) * sh / n).toInt().coerceIn(0, sh - 1)
                var off = 0f; var v = floatArrayOf(paper, paper, paper)
                for ((w, px) in strips) { if (sx < off + w) { val ix = (sx - off).toInt().coerceIn(0, w - 1); v = floatArrayOf(px[sy * w + ix], px[sh * w + sy * w + ix], px[2 * sh * w + sy * w + ix]); break }; off += w + gap; if (sx < off) break }
                for (c in 0..2) buf.put(c * n * n + y * n + x, (v[c] - 0.5f) / 0.5f)
            }
            return decodeHand(m, enc, dec, buf, n)
        }
        val padH = 0.12f
        if (b.hw > 0f) sampleRotated(img, b.cx, b.cy, b.ux, b.uy, b.hw + b.hh * 0.3f, b.hh * (1 + padH), n, n) { c, i, v -> buf.put(c * n * n + i, (v - 0.5f) / 0.5f) }
        else {
            val h = b.y1 - b.y0; val w = b.x1 - b.x0
            if (w < 2 || h < 2) return "" to 0f
            sample(img, b.x0 - h * 0.15f, b.y0 - h * padH, w + h * 0.3f, h * (1 + 2 * padH), n, n) { c, i, v -> buf.put(c * n * n + i, (v - 0.5f) / 0.5f) }
        }
        return decodeHand(m, enc, dec, buf, n)
    }

    private fun decodeHand(m: Models, enc: OrtSession, dec: OrtSession, buf: FloatBuffer, n: Int): Pair<String, Float> {
        val hidden = OnnxTensor.createTensor(m.env, buf, longArrayOf(1, 3, n.toLong(), n.toLong())).use { t ->
            enc.run(mapOf(enc.inputNames.first() to t)).use { r ->
                val o = r.get(0) as OnnxTensor; val sh = o.info.shape
                Triple(FloatArray((sh[1] * sh[2]).toInt()).also { o.floatBuffer.get(it) }, sh[1], sh[2])
            }
        }
        val ids = arrayListOf(2L); var sure = 0f; var cnt = 0
        OnnxTensor.createTensor(m.env, FloatBuffer.wrap(hidden.first), longArrayOf(1, hidden.second, hidden.third)).use { h ->
            for (step in 0 until 48) {
                val next = OnnxTensor.createTensor(m.env, java.nio.LongBuffer.wrap(ids.toLongArray()), longArrayOf(1, ids.size.toLong())).use { inp ->
                    dec.run(mapOf("input_ids" to inp, "encoder_hidden_states" to h)).use { r ->
                        val o = r.get(0) as OnnxTensor; val sh = o.info.shape; val v = sh[2].toInt()
                        val all = o.floatBuffer; val base = (ids.size - 1) * v
                        val lim = minOf(v, m.vocab.size)
                        var best = 0; var bv = Float.NEGATIVE_INFINITY
                        for (k in 0 until lim) { val x = all.get(base + k); if (x > bv) { bv = x; best = k } }
                        var z = 0.0; for (k in 0 until lim) z += kotlin.math.exp((all.get(base + k) - bv).toDouble())
                        sure += (1.0 / z).toFloat(); cnt++
                        best
                    }
                }
                if (next == 2) break
                ids += next.toLong()
            }
        }
        val joined = ids.drop(1).filter { it > 3 }.joinToString("") { m.vocab.getOrElse(it.toInt()) { "" } }
        val text = (if (joined.contains('\u0120') || m.vocab.getOrNull(5)?.startsWith("\u0120") == true) bytesFromBpe(joined) else joined.replace('\u2581', ' ')).trim()
        return text to (if (cnt == 0) 0f else sure / cnt)
    }

    /** The text in [b] and how sure the reader was of it (the mean of each character's best score, 0..1). */
    private fun readScored(m: Models, img: Argb, b: Box): Pair<String, Float> {
        val slanted = b.slanted
        val bw = if (slanted) 2 * b.hw else b.x1 - b.x0; val bh = if (slanted) 2 * b.hh else b.y1 - b.y0
        if (bw < 2 || bh < 2) return "" to 0f
        val w = Math.round(bw * REC_H / bh).coerceIn(REC_H / 4, MAX_REC_W)
        val buf = FloatBuffer.allocate(3 * REC_H * w)
        if (slanted) sampleRotated(img, b.cx, b.cy, b.ux, b.uy, b.hw, b.hh, w, REC_H) { c, i, v -> buf.put((if (bgr) 2 - c else c) * REC_H * w + i, (v - 0.5f) / 0.5f) }
        else sample(img, b.x0, b.y0, bw, bh, w, REC_H) { c, i, v -> buf.put((if (bgr) 2 - c else c) * REC_H * w + i, (v - 0.5f) / 0.5f) }
        return OnnxTensor.createTensor(m.env, buf, longArrayOf(1, 3, REC_H.toLong(), w.toLong())).use { t ->
            m.rec.run(mapOf(m.rec.inputNames.first() to t)).use { r ->
                val out = r.get(0) as OnnxTensor
                val shape = out.info.shape
                val steps = shape[1].toInt(); val classes = shape[2].toInt()
                val f = FloatArray(steps * classes).also { out.floatBuffer.get(it) }
                val sb = StringBuilder(); var prev = 0; var sure = 0f; var n = 0
                for (s in 0 until steps) {
                    var best = 0; var bv = f[s * classes]
                    for (k in 1 until classes) { val v = f[s * classes + k]; if (v > bv) { bv = v; best = k } }
                    if (best != prev && best != 0 && best - 1 < m.chars.size) { sb.append(m.chars[best - 1]); sure += bv.coerceIn(0f, 1f); n++ }
                    prev = best
                }
                sb.toString() to (if (n == 0) 0f else sure / n)
            }
        }
    }

    companion object {
        /** Long side for finding text: 1920 reads small and slanted text far better than 960 (1.6.0), measured on the owner's photos. */
        const val LIMIT = 1920
        const val THRESH = 0.3f
        const val BOX_THRESH = 0.6
        const val UNCLIP = 1.5f
        const val REC_H = 48
        const val MAX_REC_W = 3200
        const val MAX_BOXES = 400

        /** SHA-256 of the bundled models (PaddleOCR PP-OCRv3 mobile detector, PP-OCRv5 English recogniser). */
        val PINNED = mapOf(
            "det-v6.onnx" to "d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e",
            "rec-v6.onnx" to "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634",
            "dict-v6.txt" to "b5f2bfe2bdd9448429e3e82b51c789775d9b42f2403d082b00662eb77e401c5d",
        )

        /** Bilinear resample of a source rectangle into [w]×[h], RGB channels 0..1, planar (channel, y, x). */
        internal inline fun sample(img: Argb, sx: Float, sy: Float, sw: Float, sh: Float, w: Int, h: Int, put: (Int, Int, Float) -> Unit) {
            val maxX = img.width - 1; val maxY = img.height - 1
            for (y in 0 until h) {
                val fy = (sy + (y + 0.5f) * sh / h - 0.5f).coerceIn(0f, maxY.toFloat())
                val y0 = fy.toInt(); val y1 = minOf(y0 + 1, maxY); val ty = fy - y0
                for (x in 0 until w) {
                    val fx = (sx + (x + 0.5f) * sw / w - 0.5f).coerceIn(0f, maxX.toFloat())
                    val x0 = fx.toInt(); val x1 = minOf(x0 + 1, maxX); val tx = fx - x0
                    val a = img.px[y0 * img.width + x0]; val b = img.px[y0 * img.width + x1]
                    val c = img.px[y1 * img.width + x0]; val d = img.px[y1 * img.width + x1]
                    val i = y * w + x
                    for (ch in 0..2) {
                        val sh8 = 16 - ch * 8
                        val top = ((a shr sh8) and 0xff) * (1 - tx) + ((b shr sh8) and 0xff) * tx
                        val bot = ((c shr sh8) and 0xff) * (1 - tx) + ((d shr sh8) and 0xff) * tx
                        put(ch, i, (top * (1 - ty) + bot * ty) / 255f)
                    }
                }
            }
        }

        /** Bilinear resample of a slanted rectangle (centre, unit direction, half sizes) into [w]×[h], straightened. */
        internal inline fun sampleRotated(img: Argb, cx: Float, cy: Float, ux: Float, uy: Float, hw: Float, hh: Float, w: Int, h: Int, put: (Int, Int, Float) -> Unit) {
            val maxX = img.width - 1; val maxY = img.height - 1
            for (y in 0 until h) {
                val across = -hh + (y + 0.5f) * 2 * hh / h
                for (x in 0 until w) {
                    val along = -hw + (x + 0.5f) * 2 * hw / w
                    val fx = (cx + ux * along - uy * across - 0.5f).coerceIn(0f, maxX.toFloat())
                    val fy = (cy + uy * along + ux * across - 0.5f).coerceIn(0f, maxY.toFloat())
                    val x0 = fx.toInt(); val x1 = minOf(x0 + 1, maxX); val tx = fx - x0
                    val y0 = fy.toInt(); val y1 = minOf(y0 + 1, maxY); val ty = fy - y0
                    val a = img.px[y0 * img.width + x0]; val b = img.px[y0 * img.width + x1]
                    val c = img.px[y1 * img.width + x0]; val d = img.px[y1 * img.width + x1]
                    val i = y * w + x
                    for (ch in 0..2) {
                        val sh8 = 16 - ch * 8
                        val top = ((a shr sh8) and 0xff) * (1 - tx) + ((b shr sh8) and 0xff) * tx
                        val bot = ((c shr sh8) and 0xff) * (1 - tx) + ((d shr sh8) and 0xff) * tx
                        put(ch, i, (top * (1 - ty) + bot * ty) / 255f)
                    }
                }
            }
        }

        /** Groups boxes into lines (overlapping vertically), left-to-right within a line. */
        private fun order(items: List<Pair<Box, String>>): String {
            val sorted = items.sortedBy { (it.first.y0 + it.first.y1) / 2 }
            val lines = ArrayList<MutableList<Pair<Box, String>>>()
            for (it in sorted) {
                val cy = (it.first.y0 + it.first.y1) / 2
                val line = lines.lastOrNull()
                val ref = line?.first()?.first
                if (ref != null && cy > ref.y0 && cy < ref.y1) line.add(it) else lines.add(mutableListOf(it))
            }
            return lines.joinToString("\n") { l -> l.sortedBy { it.first.x0 }.joinToString(" ") { it.second } }
        }
    }
}

/**
 * The colour of a mark drawn just left of a piece of text, such as the bar beside a speaker's name in a game's
 * dialogue log: the pixels in a narrow strip before the text that stand out from the strip's background.
 */
object AccentMarks {
    fun leftOf(img: Argb, x0: Float, y0: Float, x1: Float, y1: Float): Long? {
        val h = y1 - y0
        val sx0 = (x0 - h * 1.1f).toInt().coerceAtLeast(0); val sx1 = (x0 + h * 0.45f).toInt().coerceAtMost(img.width - 1)
        val sy0 = (y0 + h * 0.15f).toInt().coerceAtLeast(0); val sy1 = (y1 - h * 0.15f).toInt().coerceAtMost(img.height - 1)
        if (sx1 - sx0 < 3 || sy1 - sy0 < 3) return null
        fun lum(c: Int) = ((c shr 16) and 0xff) * 299 + ((c shr 8) and 0xff) * 587 + (c and 0xff) * 114
        val bg = img.px[((sy0 + sy1) / 2) * img.width + sx0]
        val picked = ArrayList<Int>(); var total = 0
        for (y in sy0..sy1) for (x in sx0 until sx1) {
            total++
            val c = img.px[y * img.width + x]
            if (kotlin.math.abs(lum(c) - lum(bg)) > 70_000 || chroma(c) > 90 && kotlin.math.abs(chroma(c) - chroma(bg)) > 60) picked += c
        }
        if (total == 0 || picked.size < total * 0.04f || picked.size > total * 0.6f) return null
        // The most saturated, brightest of the picked pixels: the bar's own colour rather than its anti-aliased edge.
        val top = picked.sortedByDescending { chroma(it) * 2 + lum(it) / 1000 }.take(maxOf(1, picked.size / 3))
        val r = top.sumOf { (it shr 16) and 0xff } / top.size; val g = top.sumOf { (it shr 8) and 0xff } / top.size; val b = top.sumOf { it and 0xff } / top.size
        return 0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    }

    private fun chroma(c: Int): Int { val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff; return maxOf(r, g, b) - minOf(r, g, b) }
}

/** Renders ink strokes black-on-white for text recognition (no colours, no paper lines to confuse the reader). */
object InkRaster {
    fun render(strokes: List<app.write.core.model.Stroke>, width: Int, height: Int, maxSide: Int = 1600): Argb? {
        val pts = strokes.filter { it.tool != app.write.core.model.InkTool.HIGHLIGHTER }.map { it to app.write.core.model.StrokeCodec.decode(it.points) }
        val all = pts.flatMap { it.second }
        if (all.isEmpty()) return null
        // Crop to the writing plus a margin, so a few words on a big page are still read at a useful size.
        val pad = 24f
        val x0 = (all.minOf { it.x } - pad).coerceAtLeast(0f); val y0 = (all.minOf { it.y } - pad).coerceAtLeast(0f)
        val x1 = (all.maxOf { it.x } + pad).coerceAtMost(width.toFloat()); val y1 = (all.maxOf { it.y } + pad).coerceAtMost(height.toFloat())
        val cw = (x1 - x0).coerceAtLeast(8f); val ch = (y1 - y0).coerceAtLeast(8f)
        val s = minOf(1f, maxSide / maxOf(cw, ch))
        val w = maxOf(8, (cw * s).toInt()); val h = maxOf(8, (ch * s).toInt())
        val px = IntArray(w * h) { -1 }
        fun dot(cx: Float, cy: Float, r: Float) {
            val ri = kotlin.math.ceil(r).toInt()
            val ix = cx.toInt(); val iy = cy.toInt()
            for (yy in maxOf(0, iy - ri)..minOf(h - 1, iy + ri)) for (xx in maxOf(0, ix - ri)..minOf(w - 1, ix + ri)) {
                val dx = xx - cx; val dy = yy - cy
                if (dx * dx + dy * dy <= r * r) px[yy * w + xx] = 0xFF000000.toInt()
            }
        }
        for ((st, p) in pts) {
            val r = maxOf(1.2f, st.width * s / 2f)
            for (i in p.indices) {
                val a = p[i]; val b = if (i + 1 < p.size) p[i + 1] else a
                val ax = (a.x - x0) * s; val ay = (a.y - y0) * s; val bx = (b.x - x0) * s; val by = (b.y - y0) * s
                val n = maxOf(1, (kotlin.math.hypot(bx - ax, by - ay) / (r * 0.5f)).toInt())
                for (k in 0..n) dot(ax + (bx - ax) * k / n, ay + (by - ay) * k / n, r)
            }
        }
        return Argb(w, h, px)
    }
}
