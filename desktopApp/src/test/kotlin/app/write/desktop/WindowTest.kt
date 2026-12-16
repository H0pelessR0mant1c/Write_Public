package app.write.desktop

import androidx.compose.foundation.background

import androidx.compose.foundation.layout.fillMaxSize

import app.write.ui.Columns
import app.write.ui.WindowPlace
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WindowTest {
    @Test fun `borderless hit test gives edges, caption and buttons the right parts`() {
        fun at(x: Int, y: Int, zoomed: Boolean = false) = Borderless.Hit.at(x, y, 1000, 700, 1000, zoomed, border = 8, title = 34, buttons = 138)
        assertEquals(Borderless.HTTOPLEFT, at(2, 2))
        assertEquals(Borderless.HTTOPRIGHT, at(997, 3))
        assertEquals(Borderless.HTBOTTOMRIGHT, at(995, 695))
        assertEquals(Borderless.HTLEFT, at(3, 300))
        assertEquals(Borderless.HTBOTTOM, at(500, 696))
        assertEquals(Borderless.HTCAPTION, at(400, 20))            // the empty title bar drags the window
        assertEquals(Borderless.HTCLIENT, at(950, 20))             // the caption buttons are Write's own
        assertEquals(Borderless.HTCLIENT, at(400, 300))
        // Maximised: no resize edges, the top row is still the caption.
        assertEquals(Borderless.HTCAPTION, at(400, 2, zoomed = true))
        assertEquals(Borderless.HTCLIENT, at(3, 300, zoomed = true))
    }

    @Test fun `dragging an edge or corner gives the right bounds and keeps the minimum size`() {
        val r = java.awt.Rectangle(100, 100, 800, 600)
        assertEquals(java.awt.Rectangle(100, 100, 900, 600), Resize.bounds(r, Borderless.Edge.RIGHT, 100, 40, 320, 360))
        assertEquals(java.awt.Rectangle(50, 100, 850, 600), Resize.bounds(r, Borderless.Edge.LEFT, -50, 0, 320, 360))
        assertEquals(java.awt.Rectangle(100, 130, 800, 570), Resize.bounds(r, Borderless.Edge.TOP, 0, 30, 320, 360))
        assertEquals(java.awt.Rectangle(100, 100, 840, 660), Resize.bounds(r, Borderless.Edge.BOTTOMRIGHT, 40, 60, 320, 360))
        // Never smaller than the minimum; the opposite edge stays put.
        assertEquals(java.awt.Rectangle(580, 100, 320, 600), Resize.bounds(r, Borderless.Edge.LEFT, 2000, 0, 320, 360))
    }

    @Test fun `fitting the window keeps the page's shape and stays on the screen`() {
        val (w, h) = WindowFit.size(148f / 210f, 600f, 900f, 1920f, 1080f)
        assertEquals(900f, h)
        assertEquals((900f - WindowFit.CHROME_HEIGHT) * 148f / 210f + WindowFit.PAGE_MARGIN + 600f, w, 0.5f)
        // A wide spread on a small screen shrinks to fit.
        val (w2, h2) = WindowFit.size(2 * 210f / 148f, 0f, 1000f, 1366f, 768f)
        assertTrue(w2 <= 1366f && h2 <= 768f, "$w2 x $h2")
    }

    @Test fun `a window only reopens where it can be seen`() {
        val screens = listOf(java.awt.Rectangle(0, 0, 1920, 1080), java.awt.Rectangle(1920, 0, 1280, 1024))
        assertTrue(WindowPlaces.visible(WindowPlace(100, 100, 1180, 760), screens))
        assertTrue(WindowPlaces.visible(WindowPlace(2000, 50, 900, 700), screens))           // second monitor
        assertTrue(!WindowPlaces.visible(WindowPlace(3400, 50, 900, 700), screens))          // monitor unplugged
        assertTrue(!WindowPlaces.visible(WindowPlace(-1150, 100, 1180, 760), screens))       // only a sliver showing
        assertTrue(!WindowPlaces.visible(WindowPlace(100, 100, 10, 10), screens))
    }

    @Test fun `columns keep room for the note`() {
        assertEquals(Columns.SIDEBAR to Columns.LIST, Columns.fit(Columns.SIDEBAR, Columns.LIST, 1400f))
        assertEquals(Columns.SIDEBAR_FOLDED, Columns.fit(100f, 360f, 1400f).first)                  // dragged narrow: folds
        val (sb, list) = Columns.fit(300f, 560f, 1000f)
        assertTrue(sb + list + Columns.EDITOR_MIN <= 1000f + 0.5f, "$sb + $list")
        assertEquals("s", Columns.bucket(1000f)); assertEquals("l", Columns.bucket(2000f))
    }

    /** On a real Windows desktop (CI): the window keeps resizing and caption behaviour with Write's own title bar. */
    @EnabledOnOs(OS.WINDOWS)
    @Test fun `borderless frame on a real window`() {
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless())
        val frame = javax.swing.JFrame("Write test")
        try {
            javax.swing.SwingUtilities.invokeAndWait { frame.setBounds(200, 200, 900, 600); frame.isVisible = true }
            Thread.sleep(500)
            val before = frame.insets.top
            var b: Borderless? = null
            javax.swing.SwingUtilities.invokeAndWait { b = Borderless.install(frame) }
            val bl = assertNotNull(b, "the window procedure couldn't be wrapped")
            Thread.sleep(500)
            // The system title bar is gone: content starts at the top of the window.
            assertTrue(frame.insets.top < before, "insets ${frame.insets} (before: $before)")
            val hwnd = com.sun.jna.Native.getWindowPointer(frame)!!
            val r = Borderless.Rect(); Borderless.U.INSTANCE.GetWindowRect(hwnd, r)
            fun hit(x: Int, y: Int) = Borderless.U.INSTANCE.SendMessageW(hwnd, Borderless.WM_NCHITTEST, 0, ((y.toLong() and 0xffff) shl 16) or (x.toLong() and 0xffff)).toInt()
            val midX = (r.left + r.right) / 2
            assertEquals(Borderless.HTCAPTION, hit(midX, r.top + 12))
            assertEquals(Borderless.HTCLIENT, hit(midX, (r.top + r.bottom) / 2))
            assertEquals(Borderless.HTLEFT, hit(r.left + 2, (r.top + r.bottom) / 2))
            assertEquals(Borderless.HTBOTTOMRIGHT, hit(r.right - 2, r.bottom - 2))
            assertEquals(Borderless.HTCLIENT, hit(r.right - 40, r.top + 12))      // over the close button
            javax.swing.SwingUtilities.invokeAndWait { bl.remove() }
            Thread.sleep(300)
            assertEquals(before, frame.insets.top)
        } finally { javax.swing.SwingUtilities.invokeAndWait { frame.dispose() } }
    }

    /**
     * A real Compose window (with Compose's own child window over the frame, which is why edge resizing failed in
     * 1.5): dragging its right edge with the mouse must make it wider. Moving the window by its title bar is tried
     * first; if even that can't be done here (no interactive desktop), the test is skipped rather than passed.
     */
    @EnabledOnOs(OS.WINDOWS)
    @org.junit.jupiter.api.Tag("interactive")
    @Test fun `edges of Write's own frame resize a real Compose window`() {
        Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless())
        // Compose windows must be made on the Swing thread.
        lateinit var window: androidx.compose.ui.awt.ComposeWindow
        javax.swing.SwingUtilities.invokeAndWait { window = androidx.compose.ui.awt.ComposeWindow() }
        var frame: Borderless? = null
        try {
            javax.swing.SwingUtilities.invokeAndWait {
                window.setBounds(200, 200, 900, 600)
                window.setContent {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.DarkGray))
                        frame?.let { ResizeEdges(window) }
                    }
                }
                window.isVisible = true
            }
            Thread.sleep(800)
            javax.swing.SwingUtilities.invokeAndWait { frame = Borderless.install(window) }
            assertNotNull(frame, "the window procedure couldn't be wrapped")
            // Re-compose so the strips appear now that the frame exists.
            javax.swing.SwingUtilities.invokeAndWait {
                window.setContent {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.DarkGray))
                        ResizeEdges(window)
                    }
                }
            }
            Thread.sleep(800)
            val robot = runCatching { java.awt.Robot() }.getOrNull()
            Assumptions.assumeTrue(robot != null, "no robot here")
            fun drag(x0: Int, y0: Int, dx: Int, dy: Int) {
                robot!!.mouseMove(x0, y0); robot.delay(150)
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK); robot.delay(200)
                for (i in 1..10) { robot.mouseMove(x0 + dx * i / 10, y0 + dy * i / 10); robot.delay(30) }
                robot.delay(150); robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK); robot.delay(500)
            }
            val b0 = window.bounds
            // Baseline: the robot must really move the pointer here, or the drag below couldn't mean anything.
            robot!!.mouseMove(b0.x + 50, b0.y + 50); robot.delay(200)
            val at = java.awt.MouseInfo.getPointerInfo()?.location
            Assumptions.assumeTrue(at != null && kotlin.math.abs(at.x - (b0.x + 50)) <= 2, "the robot can't move the pointer here")
            drag(b0.x + b0.width - 3, b0.y + b0.height / 2, 120, 0)
            val b1 = window.bounds
            assertTrue(b1.width >= b0.width + 80, "dragging the right edge should widen the window: $b0 -> $b1")
        } finally { javax.swing.SwingUtilities.invokeAndWait { frame?.remove(); window.dispose() } }
    }
}
