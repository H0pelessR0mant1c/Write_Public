package app.write.desktop

import com.sun.jna.Callback
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

/**
 * Windows: Write draws its own slim title bar, but the window stays a normal Windows window underneath, so dragging,
 * double-click to maximise, snapping to screen edges, Win+arrow keys and resizing from every edge all keep working.
 *
 * How: the window keeps its standard styles; its window procedure is wrapped so that WM_NCCALCSIZE gives the whole
 * window to Write (no system title bar or border drawn) and WM_NCHITTEST tells Windows which parts of Write's own
 * title bar act as the caption and which edges resize. Everything else goes to the original procedure. If anything
 * fails, the window is left exactly as it was (the standard frame).
 */
class Borderless private constructor(private val hwnd: Pointer) {
    /** Height of Write's title bar and the width of its caption buttons at the right, in physical pixels. */
    @Volatile var titleHeight = 36
    @Volatile var buttonsWidth = 138
    private var original: Pointer? = null
    // Held for as long as the window lives, so the callback is never garbage-collected while Windows calls it.
    private val proc = WndProc { h, msg, w, l -> handle(h, msg, w, l) }

    private fun install(): Boolean {
        val prev = U.INSTANCE.SetWindowLongPtrW(hwnd, GWLP_WNDPROC, proc)
        if (prev == 0L) return false
        original = Pointer(prev)
        frameChanged()
        return true
    }

    fun remove() {
        val o = original ?: return
        U.INSTANCE.SetWindowLongPtrW(hwnd, GWLP_WNDPROC, o)
        original = null
        frameChanged()
    }

    private fun frameChanged() {
        U.INSTANCE.SetWindowPos(hwnd, null, 0, 0, 0, 0, SWP_FRAMECHANGED or SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE)
    }

    private fun handle(h: Pointer, msg: Int, w: Long, l: Long): Long {
        val o = original ?: return 0
        try {
            when (msg) {
                WM_NCCALCSIZE -> if (w != 0L) {
                    // The whole window is client area. Maximised windows extend past the screen by the frame width,
                    // so pull the edges back in to keep content on screen.
                    if (U.INSTANCE.IsZoomed(h)) {
                        val params = Pointer(l)
                        val fx = frameX(); val fy = frameY()
                        params.setInt(0, params.getInt(0) + fx); params.setInt(4, params.getInt(4) + fy)
                        params.setInt(8, params.getInt(8) - fx); params.setInt(12, params.getInt(12) - fy)
                    }
                    return 0
                }
                WM_NCHITTEST -> {
                    val x = (l and 0xffff).toShort().toInt(); val y = ((l shr 16) and 0xffff).toShort().toInt()
                    return hitTest(h, x, y).toLong()
                }
            }
        } catch (_: Throwable) { }
        return U.INSTANCE.CallWindowProcW(o, h, msg, w, l)
    }

    /** Which part of the window the screen point (x, y) is over. */
    internal fun hitTest(h: Pointer, x: Int, y: Int): Int {
        val r = Rect(); U.INSTANCE.GetWindowRect(h, r)
        val zoomed = U.INSTANCE.IsZoomed(h)
        val top = if (zoomed) r.top + frameY() else r.top
        val right = if (zoomed) r.right - frameX() else r.right
        return Hit.at(x - r.left, y - top, r.right - r.left, r.bottom - r.top, right - r.left, zoomed, frameX(), titleHeight, buttonsWidth)
    }

    /**
     * Starts Windows' own resize from an edge or corner (see [Edge]): the strips Write draws along its edges call this
     * when pressed, because Compose draws into a child window that covers the frame and always answers "client" to
     * Windows' hit test. Posted to the window's own thread, which runs the sizing loop, so snapping works as usual.
     */
    fun startResize(edge: Edge) {
        if (U.INSTANCE.IsZoomed(hwnd)) return
        // With the pointer's screen position in lParam, Windows sizes by following the mouse while the button is held;
        // without it (lParam 0, as in 1.6.0) it starts keyboard sizing, which waits for arrow keys or a click.
        val pt = Point(); U.INSTANCE.GetCursorPos(pt)
        val l = ((pt.y.toLong() and 0xffff) shl 16) or (pt.x.toLong() and 0xffff)
        U.INSTANCE.PostMessageW(hwnd, WM_SYSCOMMAND, (SC_SIZE or edge.wmsz).toLong(), l)
    }

    /** The eight places a window can be resized from, with Windows' WMSZ_ codes. */
    enum class Edge(val wmsz: Int) { LEFT(1), RIGHT(2), TOP(3), TOPLEFT(4), TOPRIGHT(5), BOTTOM(6), BOTTOMLEFT(7), BOTTOMRIGHT(8) }

    private fun frameX() = U.INSTANCE.GetSystemMetrics(SM_CXFRAME) + U.INSTANCE.GetSystemMetrics(SM_CXPADDEDBORDER)
    private fun frameY() = U.INSTANCE.GetSystemMetrics(SM_CYFRAME) + U.INSTANCE.GetSystemMetrics(SM_CXPADDEDBORDER)

    /** The hit-test rules, kept free of Windows calls so they can be tested anywhere. */
    object Hit {
        /**
         * (x, y) relative to the window's top-left; [w]×[h] the window; [contentRight] where content ends at the right
         * (the screen edge when maximised); [border] the resize border.
         */
        fun at(x: Int, y: Int, w: Int, h: Int, contentRight: Int, zoomed: Boolean, border: Int, title: Int, buttons: Int): Int {
            if (!zoomed) {
                val left = x < border; val right = x >= w - border; val top = y < border; val bottom = y >= h - border
                when {
                    top && left -> return HTTOPLEFT; top && right -> return HTTOPRIGHT
                    bottom && left -> return HTBOTTOMLEFT; bottom && right -> return HTBOTTOMRIGHT
                    left -> return HTLEFT; right -> return HTRIGHT; top -> return HTTOP; bottom -> return HTBOTTOM
                }
            }
            if (y in 0 until title && x < contentRight - buttons) return HTCAPTION
            return HTCLIENT
        }
    }

    companion object {
        /** Wraps the window's procedure; null (and nothing changed) if that isn't possible here. */
        fun install(window: java.awt.Window): Borderless? = runCatching {
            if (!System.getProperty("os.name").lowercase().contains("win")) return null
            val hwnd = Native.getWindowPointer(window) ?: return null
            Borderless(hwnd).takeIf { it.install() }
        }.getOrNull()

        private const val WM_SYSCOMMAND = 0x0112; private const val SC_SIZE = 0xF000
        const val HTCLIENT = 1; const val HTCAPTION = 2
        const val HTLEFT = 10; const val HTRIGHT = 11; const val HTTOP = 12; const val HTTOPLEFT = 13; const val HTTOPRIGHT = 14
        const val HTBOTTOM = 15; const val HTBOTTOMLEFT = 16; const val HTBOTTOMRIGHT = 17
        private const val GWLP_WNDPROC = -4
        private const val WM_NCCALCSIZE = 0x0083
        const val WM_NCHITTEST = 0x0084
        private const val SM_CXFRAME = 32; private const val SM_CYFRAME = 33; private const val SM_CXPADDEDBORDER = 92
        private const val SWP_NOSIZE = 0x1; private const val SWP_NOMOVE = 0x2; private const val SWP_NOZORDER = 0x4
        private const val SWP_NOACTIVATE = 0x10; private const val SWP_FRAMECHANGED = 0x20
    }

    fun interface WndProc : Callback { fun callback(hwnd: Pointer, msg: Int, wParam: Long, lParam: Long): Long }

    @Structure.FieldOrder("x", "y")
    class Point : Structure() { @JvmField var x = 0; @JvmField var y = 0 }

    @Structure.FieldOrder("left", "top", "right", "bottom")
    class Rect : Structure() { @JvmField var left = 0; @JvmField var top = 0; @JvmField var right = 0; @JvmField var bottom = 0 }

    @Suppress("FunctionName")
    internal interface U : com.sun.jna.Library {
        fun SetWindowLongPtrW(hwnd: Pointer, index: Int, proc: WndProc): Long
        fun SetWindowLongPtrW(hwnd: Pointer, index: Int, proc: Pointer): Long
        fun CallWindowProcW(prev: Pointer, hwnd: Pointer, msg: Int, wParam: Long, lParam: Long): Long
        fun SetWindowPos(hwnd: Pointer, after: Pointer?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean
        fun GetWindowRect(hwnd: Pointer, rect: Rect): Boolean
        fun IsZoomed(hwnd: Pointer): Boolean
        fun GetSystemMetrics(index: Int): Int
        fun SendMessageW(hwnd: Pointer, msg: Int, wParam: Long, lParam: Long): Long
        fun PostMessageW(hwnd: Pointer, msg: Int, wParam: Long, lParam: Long): Boolean
        fun GetCursorPos(p: Point): Boolean
        companion object { val INSTANCE: U by lazy { Native.load("user32", U::class.java) } }
    }
}
