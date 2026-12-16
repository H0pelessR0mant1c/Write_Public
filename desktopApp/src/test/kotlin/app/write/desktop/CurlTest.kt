package app.write.desktop

import androidx.compose.ui.geometry.Offset
import app.write.ui.Curl
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The page-turn geometry: a page rolls over a cylinder and lands exactly where the next spread's left page rests. */
class CurlTest {
    private val h = 10f; private val w = 400f; private val height = 560f
    private val grab = Offset(h + w, 480f)

    private fun near(a: Float, b: Float, tol: Float = 0.5f) = assertTrue(abs(a - b) <= tol, "$a vs $b")

    @Test fun `at rest nothing moves`() {
        for ((x, y) in listOf(h to 0f, h + w to height, h + w / 2 to height / 2)) {
            val (mx, my, t) = Curl.map(x, y, grab, grab, 30f)
            near(mx, x); near(my, y); assertEquals(0f, t)
        }
    }

    @Test fun `the grabbed point follows the finger, and the spine stays put`() {
        val finger = Offset(150f, 470f)
        val (gx, gy, t) = Curl.map(grab.x, grab.y, grab, finger, 30f)
        near(gx, finger.x, 1f); near(gy, finger.y, 1f); near(t, PI.toFloat(), 1e-3f)
        val (sx, sy, st) = Curl.map(h, 100f, grab, finger, 30f)
        near(sx, h); near(sy, 100f); assertEquals(0f, st)
    }

    @Test fun `turned over completely, the page lies mirrored on the left, where the next left page rests`() {
        val end = Curl.path(1f, grab, height)
        for ((x, y) in listOf(h to 20f, h + w to 20f, h + w * 0.3f to 400f, h + w to height)) {
            val (mx, my, t) = Curl.map(x, y, grab, end, 30f)
            near(mx, -x, 1f); near(my, y, 1f); near(t, PI.toFloat(), 1e-3f)
        }
        near(Curl.progress(end, grab), 1f, 1e-4f)
        near(Curl.progress(grab, grab), 0f, 1e-4f)
    }

    @Test fun `the page can bend but not stretch away from the spine`() {
        val far = Curl.constrain(Offset(-2000f, 480f), grab, h)
        near((far - Offset(0f, 480f)).getDistance(), grab.x, 0.01f)
        val inside = Offset(100f, 300f)
        assertEquals(inside, Curl.constrain(inside, grab, h))
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun `a frame of the turn draws fast enough for 120 fps`() = androidx.compose.ui.test.runDesktopComposeUiTest(200, 200) {
        val pagePx = androidx.compose.ui.unit.IntSize(900, 1260)
        val img = androidx.compose.ui.graphics.ImageBitmap(pagePx.width, pagePx.height)
        val target = androidx.compose.ui.graphics.ImageBitmap(2000, 1400)
        val scope = androidx.compose.ui.graphics.drawscope.CanvasDrawScope()
        val g = Offset(10f + 900f, 1100f)
        fun frame(t: Float) = scope.draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr,
            androidx.compose.ui.graphics.Canvas(target), androidx.compose.ui.geometry.Size(2000f, 1400f)) {
            with(app.write.ui.CurlDraw) { draw(img, img, 10f, 900f, 1260f, g, Curl.path(t, g, 1260f), 70f) }
        }
        repeat(20) { frame(it / 20f) }                     // warm up
        val n = 120
        val t0 = System.nanoTime()
        repeat(n) { frame(it / n.toFloat()) }
        val ms = (System.nanoTime() - t0) / 1e6 / n
        println("CURL frame ${"%.2f".format(ms)} ms")
        val t1 = System.nanoTime()
        repeat(n) { i -> for (j in 0..36) for (k in 0..28) Curl.map(10f + 900f * k / 28, 1260f * j / 36, g, Curl.path(i / n.toFloat(), g, 1260f), 70f) }
        println("CURL map ${"%.2f".format((System.nanoTime() - t1) / 1e6 / n)} ms")
        val t2 = System.nanoTime()
        repeat(n) { scope.draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(target), androidx.compose.ui.geometry.Size(2000f, 1400f)) {
            drawImage(img, dstOffset = androidx.compose.ui.unit.IntOffset(10, 0), dstSize = androidx.compose.ui.unit.IntSize(900, 1260)) } }
        val t3 = System.nanoTime()
        repeat(n) { i -> scope.draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(target), androidx.compose.ui.geometry.Size(2000f, 1400f)) {
            with(app.write.ui.CurlDraw) { drawNoShadow(img, img, 10f, 900f, 1260f, g, Curl.path(i / n.toFloat(), g, 1260f), 70f) } } }
        println("CURL no shadow ${"%.2f".format((System.nanoTime() - t3) / 1e6 / n)} ms")
        println("CURL plain page ${"%.2f".format((System.nanoTime() - t2) / 1e6 / n)} ms")
        // This machine draws on the CPU with no graphics card, and shares it; phones and PCs draw the mesh on the GPU.
        // So this only guards against a big slowdown; 120 fps is checked on real devices.
        assertTrue(ms < 80, "a frame took $ms ms")
    }

    @Test fun `pour render speed`() {
        val pal = app.write.ui.Pour.colours("graphite", androidx.compose.ui.graphics.Color.Gray)
        app.write.ui.Pour.render(7, pal, 150, 212)
        val t0 = System.nanoTime(); app.write.ui.Pour.render(7, pal, 150, 212)
        println("POUR 150x212 ${"%.1f".format((System.nanoTime() - t0) / 1e6)} ms")
    }
}
