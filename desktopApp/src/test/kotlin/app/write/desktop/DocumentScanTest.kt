package app.write.desktop

import app.write.ui.Argb
import app.write.ui.DocumentScan
import app.write.ui.Quad
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertEquals

class DocumentScanTest {
    /** A dark desk with a light page whose corners are at the given pixel positions, and a few dark "text" lines. */
    private fun photo(w: Int, h: Int, corners: List<Pair<Float, Float>>): Argb {
        val px = IntArray(w * h) { 0xFF2A2622.toInt() }
        fun inside(x: Float, y: Float): Boolean {
            var s = 0
            for (i in 0..3) {
                val (ax, ay) = corners[i]; val (bx, by) = corners[(i + 1) % 4]
                val c = (bx - ax) * (y - ay) - (by - ay) * (x - ax)
                s += if (c >= 0) 1 else -1
            }
            return s == 4 || s == -4
        }
        for (y in 0 until h) for (x in 0 until w) if (inside(x + 0.5f, y + 0.5f)) px[y * w + x] = 0xFFF4F1EA.toInt()
        // Print: thin dark lines inside the page shouldn't stop it being found.
        for (line in 0 until 6) {
            val yy = (h * (0.35f + line * 0.06f)).toInt()
            for (x in (w * 0.35f).toInt() until (w * 0.65f).toInt()) if (inside(x + 0.5f, yy + 0.5f)) px[yy * w + x] = 0xFF222222.toInt()
        }
        return Argb(w, h, px)
    }

    @Test fun `finds a tilted page and its corners`() {
        val w = 800; val h = 1000
        val corners = listOf(160f to 120f, 650f to 180f, 700f to 900f, 90f to 840f)
        val q = assertNotNull(DocumentScan.detect(photo(w, h, corners)))
        val want = Quad(160f / w, 120f / h, 650f / w, 180f / h, 700f / w, 900f / h, 90f / w, 840f / h)
        assertTrue(q.distance(want) < 0.03f, "found $q, expected about $want")
    }

    @Test fun `no page, no outline`() {
        val flat = Argb(400, 300, IntArray(400 * 300) { 0xFF808080.toInt() })
        assertNull(DocumentScan.detect(flat))
        // A tiny bright speck isn't a page.
        assertNull(DocumentScan.detect(photo(400, 300, listOf(10f to 10f, 30f to 10f, 30f to 30f, 10f to 30f))))
    }

    @Test fun `flattening maps the page's corners to the output's corners`() {
        val w = 600; val h = 600
        val corners = listOf(100f to 80f, 500f to 120f, 520f to 520f, 60f to 480f)
        val src = photo(w, h, corners)
        // Mark each corner region with its own colour so we can check where it lands.
        val marks = intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0xFFFFFF00.toInt())
        for ((i, c) in corners.withIndex()) {
            val cx = (c.first + (300 - c.first) * 0.08f).toInt(); val cy = (c.second + (300 - c.second) * 0.08f).toInt()
            for (dy in -6..6) for (dx in -6..6) src.px[(cy + dy) * w + cx + dx] = marks[i]
        }
        val q = Quad(100f / w, 80f / h, 500f / w, 120f / h, 520f / w, 520f / h, 60f / w, 480f / h)
        val out = DocumentScan.warp(src, q)
        assertTrue(out.width in 400..480 && out.height in 380..460, "${out.width}x${out.height}")
        // Each corner's mark lands in the matching quarter of the flattened page.
        fun quarter(c: Int): Pair<Int, Int>? {
            var sx = 0L; var sy = 0L; var n = 0
            for (y in 0 until out.height) for (x in 0 until out.width) if (out.px[y * out.width + x] == c) { sx += x; sy += y; n++ }
            if (n == 0) return null
            return ((sx / n) * 2 / out.width).toInt() to ((sy / n) * 2 / out.height).toInt()
        }
        assertEquals(0 to 0, quarter(marks[0]), "top-left")
        assertEquals(1 to 0, quarter(marks[1]), "top-right")
        assertEquals(1 to 1, quarter(marks[2]), "bottom-right")
        assertEquals(0 to 1, quarter(marks[3]), "bottom-left")
        // The whole output is page, not desk.
        val desk = out.px.count { it == 0xFF2A2622.toInt() }
        assertTrue(desk < out.px.size / 50, "desk pixels: $desk")
    }

    @Test fun `long side is capped`() {
        val src = Argb(3000, 4000, IntArray(3000 * 4000) { -1 })
        val out = DocumentScan.warp(src, Quad(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), maxSide = 1000)
        assertEquals(1000, maxOf(out.width, out.height))
    }

    @Test fun `corner editing stays in the picture and checks the outline`() {
        val q = Quad.WHOLE.with(0, -0.5f, 2f)
        assertEquals(0f, q.tlx); assertEquals(1f, q.tly)
        assertTrue(Quad.WHOLE.isConvex())
        assertTrue(!Quad(0f, 0f, 1f, 1f, 1f, 0f, 0f, 1f).isConvex())   // crossed corners
    }

    @Test fun `camera brightness planes with padding are read correctly`() {
        val w = 320; val h = 240; val stride = 384
        val y = ByteArray(stride * h) { 40 }
        for (r in 40 until 200) for (c in 60 until 260) y[r * stride + c] = 230.toByte()
        val q = assertNotNull(DocumentScan.detectLuma(y, w, h, stride))
        assertTrue(q.distance(Quad(60f / w, 40f / h, 260f / w, 40f / h, 260f / w, 200f / h, 60f / w, 200f / h)) < 0.03f, "$q")
    }
}
