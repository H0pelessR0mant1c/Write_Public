package app.write.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.write.ui.Compressed
import app.write.ui.PickKind
import app.write.ui.PickedFile
import app.write.ui.Platform
import app.write.ui.Argb
import app.write.ui.Ocr
import app.write.ui.QuickUnlock
import app.write.ui.OnnxOcr
import app.write.ui.Pictures
import app.write.ui.Reminders
import app.write.ui.ScheduledReminder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import javax.imageio.ImageIO
import java.awt.FileDialog
import java.awt.Frame
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption

class DesktopPlatform : Platform {
    /** The app window, set once it exists (for capture protection). */
    @Volatile var window: java.awt.Window? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val name: String = System.getProperty("os.name").let { if (it.lowercase().contains("win")) "Windows" else it }

    private fun dialog(kind: PickKind, multi: Boolean): FileDialog {
        val d = FileDialog(null as Frame?, when (kind) {
            PickKind.IMAGE -> "Add a picture"; PickKind.ANY -> "Attach a file"; PickKind.BACKUP -> "Choose a Write backup"
            PickKind.IMPORT -> "Choose notes or password exports to import"
        }, FileDialog.LOAD)
        d.isMultipleMode = multi
        if (kind == PickKind.IMAGE) d.setFilenameFilter { _, n -> n.lowercase().substringAfterLast('.') in setOf("jpg", "jpeg", "png", "gif", "bmp", "webp") }
        if (kind == PickKind.BACKUP) d.setFilenameFilter { _, n -> n.lowercase().endsWith(".writebackup") }
        return d
    }

    /**
     * A file from a dialog or the clipboard. Nothing is read yet; a file Windows won't describe (locked by another
     * app, a OneDrive file that's only online) still comes back, and reading it later says why it failed.
     */
    private fun picked(path: Path): PickedFile? {
        if (runCatching { Files.isDirectory(path) }.getOrDefault(false)) return null
        return PickedFile(path.fileName?.toString() ?: "file", runCatching { Files.probeContentType(path) }.getOrNull(), runCatching { Files.size(path) }.getOrNull(),
            delete = { runCatching { Files.deleteIfExists(path) }.getOrDefault(false) }) { Files.newInputStream(path) }
    }

    /**
     * Shows a modal dialog without blocking the coroutine that asked for it. A modal dialog runs its own event loop;
     * opened straight from a coroutine, that loop ran other screen work (the vault's lock countdown, for one) in the
     * middle of the asking coroutine, which then failed ("Symbol cannot be cast to PickedFile"). So the coroutine
     * suspends first, the dialog opens in an event of its own, and its answer resumes the coroutine afterwards.
     */
    private suspend fun <T> modal(show: () -> T): T = suspendCancellableCoroutine { c ->
        java.awt.EventQueue.invokeLater { val r = runCatching(show); if (c.isActive) c.resumeWith(r) }
    }

    override suspend fun pick(kind: PickKind): PickedFile? {
        val d = dialog(kind, false)
        val f = modal { d.isVisible = true; d.file } ?: return null
        return picked(Paths.get(d.directory ?: "", f))
    }

    override fun clipboardFiles(): List<PickedFile>? = runCatching {
        val t = Toolkit.getDefaultToolkit().systemClipboard.getContents(null) ?: return null
        val df = java.awt.datatransfer.DataFlavor.javaFileListFlavor
        if (t.isDataFlavorSupported(df)) {
            @Suppress("UNCHECKED_CAST")
            val files = (t.getTransferData(df) as? List<java.io.File>).orEmpty()
            return files.mapNotNull { runCatching { picked(it.toPath()) }.getOrNull() }.takeIf { it.isNotEmpty() }
        }
        // Text on the clipboard is pasted as text, even if a picture of it came along (Word, for one, adds one).
        val text = if (t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.stringFlavor)) t.getTransferData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String else null
        if (!text.isNullOrBlank()) return null
        if (!t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.imageFlavor)) return null
        val img = t.getTransferData(java.awt.datatransfer.DataFlavor.imageFlavor) as? java.awt.Image ?: return null
        val bytes = ClipboardImage.png(img) ?: return null
        listOf(PickedFile("Pasted picture.png", "image/png", bytes.size.toLong()) { java.io.ByteArrayInputStream(bytes) })
    }.getOrNull()

    override suspend fun pickMany(kind: PickKind): List<PickedFile> {
        val d = dialog(kind, true)
        val files = modal { d.isVisible = true; d.files.orEmpty() }
        return files.mapNotNull { picked(it.toPath()) }
    }

    // ---- Clipboard: kept out of Windows clipboard history and cloud clipboard, cleared after 30 seconds ----

    private var clearJob: Job? = null

    override fun copySecret(text: String) = copy(text, secret = true)
    override fun copyText(text: String) = copy(text, secret = false)

    private fun copy(text: String, secret: Boolean) {
        val cb = runCatching { Toolkit.getDefaultToolkit().systemClipboard }.getOrNull() ?: return
        val t = if (secret) SecretTransferable(text) else StringSelection(text)
        runCatching { cb.setContents(t, null) }
        if (!secret) return
        clearJob?.cancel()
        clearJob = scope.launch {
            delay(30_000)
            withContext(Dispatchers.Swing) {
                runCatching {
                    val now = cb.getData(DataFlavor.stringFlavor) as? String
                    if (now == text) cb.setContents(StringSelection(""), null)
                }
            }
        }
    }

    override fun bundled(name: String): ByteArray? = javaClass.getResourceAsStream("/$name")?.use { it.readBytes() }

    override fun thumbnail(bytes: ByteArray, px: Int): ByteArray? = runCatching {
        val src = javax.imageio.ImageIO.read(bytes.inputStream()) ?: return null
        app.write.ui.Pictures.checkDimensions(src.width, src.height)
        val side = minOf(src.width, src.height)
        val sq = src.getSubimage((src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = java.awt.image.BufferedImage(px, px, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY)
            drawImage(sq, 0, 0, px, px, null); dispose()
        }
        java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(out, "png", it) }.toByteArray()
    }.getOrNull()

    // ---- Reminders ----

    private var reminderJob: Job? = null
    private var handJob: Job? = null
    private var tray: TrayIcon? = null

    /** The reminders still to come. */
    @Volatile private var upcoming: List<ScheduledReminder> = emptyList()
    /** True while Windows' own scheduler holds every upcoming reminder (then Write doesn't show them itself too). */
    @Volatile private var windowsHolds = false
    /** Why Windows last refused the reminders, if it did. */
    @Volatile private var scheduleError: String? = null

    /**
     * Windows: every change is handed straight to Windows' own notification scheduler, so reminders appear whether
     * Write is open, closed, crashed or the PC restarted. Only if Windows refuses does Write show them itself while
     * it's open (a Windows notification, or a tray balloon). Elsewhere Write shows them while it's open.
     */
    override fun scheduleReminders(list: List<ScheduledReminder>) {
        upcoming = list.toList()
        if (name == "Windows") {
            handJob?.cancel()
            handJob = scope.launch(Dispatchers.IO) {
                delay(800)   // edits come in bursts; hand over the settled list
                val err = WindowsToasts.scheduleChecked(upcoming + listOfNotNull(pendingTest?.takeIf { it.at > System.currentTimeMillis() }))
                scheduleError = err; windowsHolds = err == null
            }
        }
        reminderJob?.cancel()
        if (list.isEmpty()) return
        reminderJob = scope.launch {
            val pending = list.sortedBy { it.at }.toMutableList()
            while (pending.isNotEmpty()) {
                val r = pending.first()
                val wait = r.at - System.currentTimeMillis()
                if (wait > 0) delay(minOf(wait, 60_000)) else {
                    pending.removeAt(0)
                    // Not ones long missed while asleep, and not ones Windows is showing already.
                    if (System.currentTimeMillis() - r.at < 10 * 60_000 && !windowsHolds) notify(r)
                    Reminders.next(app.write.core.model.Reminder(r.at, r.repeat), System.currentTimeMillis())?.let { n ->
                        pending += r.copy(at = n.at); pending.sortBy { it.at }
                    }
                }
            }
        }
    }

    /** At start: nothing to take back any more (Windows keeps the schedule); kept for Main's call. */
    fun takeBackReminders() {}

    /** When Write closes: make sure Windows has the latest list (it normally does already). */
    fun handOverReminders() {
        if (name != "Windows") return
        val test = pendingTest?.takeIf { it.at > System.currentTimeMillis() }
        runCatching { WindowsToasts.scheduleChecked(upcoming + listOfNotNull(test)) }
    }

    /** A "Test with Write closed" reminder, kept until its minute is up so a later change doesn't drop it. */
    @Volatile private var pendingTest: ScheduledReminder? = null

    override fun testReminder(inAMinute: Boolean): String? {
        val now = System.currentTimeMillis()
        val r = ScheduledReminder("test", now + if (inAMinute) 60_000 else 0, "Test reminder from Write", app.write.core.model.Repeat.NONE, key = "test")
        if (name != "Windows") { if (inAMinute) return "Here Write can only remind you while it's open."; notify(r); return null }
        if (inAMinute) pendingTest = r
        return if (inAMinute) WindowsToasts.scheduleChecked(upcoming + r) else WindowsToasts.showNow(WindowsToasts.items(listOf(r.copy(at = now + 2_000)), now).first())
    }

    @Volatile private var settingAt = 0L
    @Volatile private var setting: String? = null

    override suspend fun notificationIssues(): List<app.write.ui.NotifyIssue> = withContext(Dispatchers.IO) {
        if (name != "Windows") return@withContext listOf(app.write.ui.NotifyIssue("On this system Write can only remind you while it's open.", serious = false))
        if (System.currentTimeMillis() - settingAt > 60_000) { setting = WindowsToasts.setting(); settingAt = System.currentTimeMillis() }
        buildList {
            when (setting) {
                null, "Enabled" -> {}
                "DisabledByGroupPolicy" -> add(app.write.ui.NotifyIssue("Notifications are turned off on this PC by its administrator, so reminders can't appear."))
                else -> add(app.write.ui.NotifyIssue("Windows notifications are turned off for Write, so reminders can't appear.", "settings", "Open settings"))
            }
            scheduleError?.let { add(app.write.ui.NotifyIssue("Windows didn't take Write's reminders ($it). Write will show them itself, but only while it's open.", serious = false)) }
        }
    }

    override suspend fun fixNotifications(fix: String) {
        if (fix == "settings") runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI("ms-settings:notifications")) }
        settingAt = 0
    }

    private fun notify(r: ScheduledReminder) {
        // Windows' own notification first (with Snooze and Done); the tray balloon if that isn't possible.
        if (name == "Windows") {
            val item = WindowsToasts.items(listOf(r.copy(at = System.currentTimeMillis() + 2_000))).firstOrNull()
            if (item != null && WindowsToasts.showNow(item) == null) return
        }
        if (!SystemTray.isSupported()) return
        runCatching {
            val icon = tray ?: TrayIcon(Toolkit.getDefaultToolkit().getImage(javaClass.getResource("/icon.png")), "Write").also {
                it.isImageAutoSize = true
                it.addActionListener { _ -> window?.let { w -> w.isVisible = true; w.toFront() } }
                SystemTray.getSystemTray().add(it); tray = it
            }
            icon.displayMessage("Write reminder", r.title.ifBlank { "You have a reminder." }, TrayIcon.MessageType.INFO)
        }
    }

    // ---- Capture protection: SetWindowDisplayAffinity(WDA_EXCLUDEFROMCAPTURE) on Windows 10 2004+ ----

    /** Every window showing Write (the main one and any note windows): all are kept out of captures alike. */
    private val windows = java.util.concurrent.CopyOnWriteArraySet<java.awt.Window>()
    @Volatile private var captureOn = false

    fun register(w: java.awt.Window) { windows += w; protect(w, captureOn) }
    fun unregister(w: java.awt.Window) { windows -= w }

    override fun setCaptureProtection(on: Boolean) {
        captureOn = on
        window?.let { windows += it }
        windows.forEach { protect(it, on) }
    }

    private fun protect(w: java.awt.Window, on: Boolean) {
        if (!name.equals("Windows", true)) return
        javax.swing.SwingUtilities.invokeLater {
            runCatching {
                val hwnd = com.sun.jna.Native.getWindowPointer(w) ?: return@runCatching
                User32.INSTANCE.SetWindowDisplayAffinity(hwnd, if (on) WDA_EXCLUDEFROMCAPTURE else WDA_NONE)
            }
        }
    }

    // ---- The window: full screen, fitting it to a page, the divider pointer ----

    /** The main window's state, set by main(). */
    var windowState: androidx.compose.ui.window.WindowState? = null
    private var beforeFullScreen = androidx.compose.ui.window.WindowPlacement.Floating

    override val hasWindows: Boolean get() = true
    override val supportsBorderless: Boolean get() = name == "Windows"
    override val isFullScreen: Boolean get() = windowState?.placement == androidx.compose.ui.window.WindowPlacement.Fullscreen

    override fun toggleFullScreen() {
        val ws = windowState ?: return
        if (ws.placement == androidx.compose.ui.window.WindowPlacement.Fullscreen) ws.placement = beforeFullScreen
        else { beforeFullScreen = ws.placement; ws.placement = androidx.compose.ui.window.WindowPlacement.Fullscreen }
    }

    override fun fitWindow(aspect: Float, extraWidthDp: Float) {
        val ws = windowState ?: return
        if (ws.placement != androidx.compose.ui.window.WindowPlacement.Floating) ws.placement = androidx.compose.ui.window.WindowPlacement.Floating
        val screen = window?.graphicsConfiguration?.bounds ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val (w, h) = WindowFit.size(aspect, extraWidthDp, ws.size.height.value, screen.width.toFloat(), screen.height.toFloat())
        ws.size = androidx.compose.ui.unit.DpSize(w.dp, h.dp)
        val pos = ws.position
        if (pos is androidx.compose.ui.window.WindowPosition.Absolute) {
            // Keep it on the screen it's on.
            val x = pos.x.value.coerceIn(screen.x.toFloat(), (screen.x + screen.width - w).coerceAtLeast(screen.x.toFloat()))
            val y = pos.y.value.coerceIn(screen.y.toFloat(), (screen.y + screen.height - h).coerceAtLeast(screen.y.toFloat()))
            ws.position = androidx.compose.ui.window.WindowPosition(x.dp, y.dp)
        }
    }

    override val resizePointer: androidx.compose.ui.input.pointer.PointerIcon =
        androidx.compose.ui.input.pointer.PointerIcon(java.awt.Cursor(java.awt.Cursor.E_RESIZE_CURSOR))

    @Suppress("FunctionName")
    private interface User32 : com.sun.jna.Library {
        fun SetWindowDisplayAffinity(hwnd: com.sun.jna.Pointer, affinity: Int): Boolean
        fun SystemParametersInfoW(action: Int, param: Int, out: IntArray, winIni: Int): Boolean
        companion object { val INSTANCE: User32 by lazy { com.sun.jna.Native.load("user32", User32::class.java) } }
    }

    override val quickUnlock: QuickUnlock? = if (name == "Windows") WindowsHelloUnlock() else null

    /** Windows: Settings › Accessibility › Visual effects › Animation effects (SPI_GETCLIENTAREAANIMATION). */
    override fun reduceMotion(): Boolean {
        if (name != "Windows") return false
        val out = IntArray(1) { 1 }
        return runCatching { User32.INSTANCE.SystemParametersInfoW(0x1042, 0, out, 0) && out[0] == 0 }.getOrDefault(false)
    }

    // ---- OCR ----

    override val ocr: Ocr by lazy {
        OnnxOcr(load = { n -> javaClass.getResourceAsStream("/$n")?.use { it.readBytes() } }, decode = ::argb)
    }

    override fun pixels(bytes: ByteArray): Argb? = argb(bytes)

    override fun encodeJpeg(image: Argb, quality: Int): ByteArray? = runCatching {
        val img = java.awt.image.BufferedImage(image.width, image.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        img.setRGB(0, 0, image.width, image.height, image.px, 0, image.width)
        val out = java.io.ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val param = writer.defaultWriteParam.apply { compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality / 100f }
        ImageIO.createImageOutputStream(out).use { ios -> writer.output = ios; writer.write(null, javax.imageio.IIOImage(img, null, null), param) }
        writer.dispose()
        out.toByteArray()
    }.getOrNull()

    override fun encodePng(image: Argb): ByteArray? = runCatching {
        val img = java.awt.image.BufferedImage(image.width, image.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        img.setRGB(0, 0, image.width, image.height, image.px, 0, image.width)
        java.io.ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }.getOrNull()

    private fun argb(bytes: ByteArray): Argb? = runCatching {
        val img = ImageIO.read(java.io.ByteArrayInputStream(bytes)) ?: return null
        Pictures.checkDimensions(img.width, img.height)
        val px = IntArray(img.width * img.height)
        img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
        Argb(img.width, img.height, px)
    }.getOrNull()

    override suspend fun save(suggestedName: String, mime: String, write: (OutputStream) -> Unit): Boolean {
        val d = FileDialog(null as Frame?, "Save", FileDialog.SAVE)
        d.file = safeName(suggestedName)
        val f = modal { d.isVisible = true; d.file } ?: return false
        val target = Paths.get(d.directory, f)
        // Write next to the target, then rename, so a failed save never leaves half a file behind.
        val tmp = target.resolveSibling(".${target.fileName}.part")
        try {
            Files.newOutputStream(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE).use(write)
            Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(tmp) }
        return true
    }

    override val canPickFolder = true

    override suspend fun pickFolder(): String? = modal {
        val c = javax.swing.JFileChooser().apply {
            dialogTitle = "Folder for automatic backups"
            fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
        }
        if (c.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) c.selectedFile?.toPath()?.toAbsolutePath()?.toString() else null
    }

    override fun folderLabel(token: String): String = token

    override fun defaultBackupFolder(): String? = runCatching {
        // ("write.documents" stands in for Documents in tests, so they never write into a real home folder.)
        val docs = System.getProperty("write.documents")?.let { Paths.get(it) }
            ?: Paths.get(System.getProperty("user.home"), "Documents").takeIf { Files.isDirectory(it) } ?: Paths.get(System.getProperty("user.home"))
        Files.createDirectories(docs.resolve("Write backups")).toAbsolutePath().toString()
    }.getOrNull()

    private fun inFolder(token: String, name: String): java.nio.file.Path? {
        val dir = runCatching { Paths.get(token) }.getOrNull() ?: return null
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.startsWith(".")) return null
        return dir.resolve(name).takeIf { it.parent == dir }
    }

    override fun writeInFolder(token: String, name: String, write: (OutputStream) -> Unit): Boolean {
        val target = inFolder(token, name) ?: return false
        if (!Files.isDirectory(target.parent)) return false
        val tmp = target.resolveSibling(".${target.fileName}.part")
        try {
            Files.newOutputStream(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE).use(write)
            Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            return true
        } finally { Files.deleteIfExists(tmp) }
    }

    override fun listFolder(token: String): List<String> = runCatching {
        Files.list(Paths.get(token)).use { s -> s.map { it.fileName.toString() }.toList() }
    }.getOrDefault(emptyList())

    override fun deleteInFolder(token: String, name: String) { inFolder(token, name)?.let { runCatching { Files.deleteIfExists(it) } } }

    override fun compressImage(bytes: ByteArray): Compressed = DesktopImages.compress(bytes)

    override fun decodeImage(bytes: ByteArray): ImageBitmap? =
        runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {}

    override val shortcutHint = "Ctrl+L locks right away; closing the window locks too. "

    companion object {
        const val WDA_NONE = 0
        const val WDA_EXCLUDEFROMCAPTURE = 0x11

        fun safeName(s: String) = s.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").take(150).ifBlank { "file" }

        /** %LOCALAPPDATA%\Write Library on Windows (never the roaming profile; see [DataDirs]), the XDG data folder elsewhere. */
        fun dataDir(): Path {
            System.getenv("WRITE_DATA_DIR")?.takeIf { it.isNotBlank() }?.let { return Paths.get(it) }
            val os = System.getProperty("os.name").lowercase()
            return when {
                os.contains("win") -> DataDirs.windows(Paths.get(System.getenv("LOCALAPPDATA") ?: (System.getProperty("user.home") + "\\AppData\\Local")))
                os.contains("mac") -> Paths.get(System.getProperty("user.home"), "Library", "Application Support", "Write")
                else -> Paths.get(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/.local/share"), "write")
            }
        }
    }
}

/**
 * Text on the clipboard plus the Windows formats that keep it out of clipboard history (Win+V), cloud clipboard and
 * clipboard monitors. Elsewhere the extra formats are simply ignored.
 */
private class SecretTransferable(private val text: String) : java.awt.datatransfer.Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.stringFlavor) + EXTRA.map { it.second }
    override fun isDataFlavorSupported(f: DataFlavor) = getTransferDataFlavors().any { it == f }
    override fun getTransferData(f: DataFlavor): Any = when {
        f == DataFlavor.stringFlavor -> text
        EXTRA.any { it.second == f } -> java.io.ByteArrayInputStream(ByteArray(4))   // DWORD 0
        else -> throw java.awt.datatransfer.UnsupportedFlavorException(f)
    }

    companion object {
        val EXTRA: List<Pair<String, DataFlavor>> = run {
            val map = java.awt.datatransfer.SystemFlavorMap.getDefaultFlavorMap() as? java.awt.datatransfer.SystemFlavorMap
            listOf("ExcludeClipboardContentFromMonitorProcessing", "CanIncludeInClipboardHistory", "CanUploadToCloudClipboard").mapNotNull { native ->
                runCatching {
                    val f = DataFlavor("application/x-write-${native.lowercase()};class=java.io.InputStream", native)
                    map?.addUnencodedNativeForFlavor(f, native); map?.addFlavorForUnencodedNative(native, f)
                    native to f
                }.getOrNull()
            }
        }
    }
}

/** Window sizes for "Fit window to page", kept free of window calls so they can be tested. */
object WindowFit {
    /** Room above and below the page (title bar, note toolbar, margins) and beside it, in dp. */
    const val CHROME_HEIGHT = 170f
    const val PAGE_MARGIN = 96f

    /** (width, height) in dp: the page at [aspect] at the current [heightDp], plus [extraWidthDp], within the screen. */
    fun size(aspect: Float, extraWidthDp: Float, heightDp: Float, screenW: Float, screenH: Float): Pair<Float, Float> {
        val h = heightDp.coerceIn(480f, screenH)
        val page = (h - CHROME_HEIGHT).coerceAtLeast(240f) * aspect.coerceIn(0.3f, 4f)
        var w = page + PAGE_MARGIN + extraWidthDp
        var hh = h
        if (w > screenW) {
            // Too wide for the screen: shrink both so the page keeps its shape.
            val scale = (screenW - PAGE_MARGIN - extraWidthDp).coerceAtLeast(200f) / page
            w = screenW; hh = ((h - CHROME_HEIGHT) * scale + CHROME_HEIGHT).coerceAtLeast(480f)
        }
        return w.coerceAtLeast(420f) to hh
    }
}

/** Where a window may open again: only somewhere it can be seen and grabbed. */
object WindowPlaces {
    /** True if [p] overlaps one of [screens] by at least 160×80 (enough to see and drag the title bar). */
    fun visible(p: app.write.ui.WindowPlace, screens: List<java.awt.Rectangle>): Boolean {
        if (p.width < 300 || p.height < 200) return false
        val r = java.awt.Rectangle(p.x, p.y, p.width, p.height)
        return screens.any { s -> val i = s.intersection(r); !i.isEmpty && i.width >= 160 && i.height >= 80 }
    }

    fun screens(): List<java.awt.Rectangle> = runCatching {
        java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
    }.getOrDefault(emptyList())
}

/** A picture from the clipboard as PNG bytes (opaque, as screenshots are). */
object ClipboardImage {
    fun png(img: java.awt.Image): ByteArray? {
        val w = img.getWidth(null); val h = img.getHeight(null)
        if (w <= 0 || h <= 0) return null
        app.write.ui.Pictures.checkDimensions(w, h)
        val rgb = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = rgb.createGraphics()
        try { g.color = java.awt.Color.WHITE; g.fillRect(0, 0, w, h); g.drawImage(img, 0, 0, null) } finally { g.dispose() }
        return java.io.ByteArrayOutputStream().also { ImageIO.write(rgb, "png", it) }.toByteArray()
    }
}

/**
 * Where Write keeps its library on Windows. Up to 1.5.2 it shared %LOCALAPPDATA%\Write with the installed program,
 * which made the installer ask whether to install into a folder that "already exists". From 1.5.3 the library has a
 * folder of its own, and an existing one is moved there once. Nothing is copied or deleted: the folder is renamed
 * in place (same drive), and if that isn't possible (another copy of Write has it open), the old place keeps working.
 */
object DataDirs {
    const val NEW = "Write Library"
    const val OLD = "Write"
    /** What a library folder holds; the installed program's own files (app, runtime, Write.exe) are never touched. */
    private val OURS = listOf("library", "ui.json")

    fun windows(localAppData: Path): Path {
        val fresh = localAppData.resolve(NEW)
        val old = localAppData.resolve(OLD)
        if (Files.exists(fresh.resolve("library").resolve("keyring.json"))) return fresh
        if (!Files.exists(old.resolve("library").resolve("keyring.json"))) return fresh
        return try {
            Files.createDirectories(fresh)
            for (name in OURS) {
                val from = old.resolve(name)
                if (Files.exists(from) && !Files.exists(fresh.resolve(name))) Files.move(from, fresh.resolve(name), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            }
            if (Files.exists(fresh.resolve("library").resolve("keyring.json"))) fresh else old
        } catch (_: Exception) {
            // Put back anything that did move, so the library is whole in one place.
            for (name in OURS) runCatching {
                if (Files.exists(fresh.resolve(name)) && !Files.exists(old.resolve(name))) Files.move(fresh.resolve(name), old.resolve(name), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            }
            old
        }
    }
}
