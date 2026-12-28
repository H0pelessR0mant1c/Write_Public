package app.write.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import java.io.InputStream
import java.io.OutputStream

/** A file the user picked. Opened lazily so big files are streamed rather than loaded up front. */
class PickedFile(val name: String, val mime: String?, val size: Long?, val delete: (() -> Boolean)? = null, val open: () -> InputStream)

enum class PickKind { IMAGE, ANY, BACKUP, IMPORT }

/** A reminder as the system scheduler sees it. [title] is empty when titles are hidden from notifications. */
/** One alert to schedule. [key] tells a note's alerts apart (a note can have an early alert as well as its main one). */
/** Something that would stop reminders from appearing, and how to fix it ([fix] is passed back to [Platform.fixNotifications]). */
data class NotifyIssue(val text: String, val fix: String? = null, val fixLabel: String = "Fix", val serious: Boolean = true)

data class ScheduledReminder(val noteId: String, val at: Long, val title: String, val repeat: app.write.core.model.Repeat, val key: String = noteId)

/**
 * Something went wrong with the phone lock / Windows Hello that the user should hear about in plain words.
 * [keyLost]: the security chip's key is gone for good (screen lock removed, phone reset), so it must be set up again.
 */
class QuickUnlockException(message: String, val keyLost: Boolean = false) : Exception(message)

/**
 * Phone lock (fingerprint or the phone's own PIN) / Windows Hello, backed by the device's security hardware.
 * Calls return null / false when the person cancelled, and throw [QuickUnlockException] with a message to show otherwise.
 */
interface QuickUnlock {
    /** Button text, e.g. "Use phone lock". */
    val label: String
    /** e.g. "phone lock", "Windows Hello". */
    val name: String get() = label
    /** Shown in Settings. */
    val description: String get() = ""
    fun available(): Boolean
    /** Why it can't be used on this device right now, or null. */
    fun unavailableReason(): String? = null
    suspend fun enable(session: app.write.core.Library.Session): Boolean
    suspend fun unlock(library: app.write.core.Library): app.write.core.Library.Session?
    /** Re-authentication while unlocked (e.g. opening the vault). */
    suspend fun verify(library: app.write.core.Library): Boolean
    fun disable(session: app.write.core.Library.Session)
    /** False if the library's device slot was made by an older, weaker setup that should be turned on again. */
    fun isCurrent(library: app.write.core.Library): Boolean = true

    /** Something about the phone lock set-up the person should act on (shown in Settings with a fix button), or null. */
    fun notice(library: app.write.core.Library): String? = null

    /** Brings a system prompt that opened behind Write (Windows Hello) to the front; false where that isn't a thing. */
    fun showPrompt(): Boolean = false

    /** True if this device can run [testChip]. */
    val canTestChip: Boolean get() = false
    /** True if the device has a StrongBox, a separate security chip. */
    val hasStrongBox: Boolean get() = false
    /** Whether new phone lock keys go in StrongBox. Off by default. */
    val strongBoxOn: Boolean get() = false

    /**
     * Tries throwaway keys in each security chip after one kind of check ([ChipMethod]) and reports which work. Shows
     * several prompts; touches no notes and deletes the test keys afterwards. Empty if cancelled.
     */
    suspend fun testChip(method: ChipMethod): List<ChipCheck> = emptyList()

    /**
     * Moves the phone lock key into StrongBox ([on]) or back to the main security chip, asking for the check again.
     * Returns a message to show, or null if the person cancelled. Throws [QuickUnlockException] if it failed.
     */
    suspend fun setStrongBox(session: app.write.core.Library.Session, on: Boolean): String? = null
}

enum class ChipMethod(val label: String, val lower: String) { FINGERPRINT("Fingerprint", "fingerprint"), PIN("Phone PIN", "phone PIN") }

/** One line of the security chip test: a key in [chip] ("TEE" or "StrongBox"), used [mode], after [method]. */
data class ChipCheck(val chip: String, val mode: String, val method: ChipMethod, val ok: Boolean, val detail: String)

object ChipVerdict {
    /** What the test results mean, in a sentence, and whether StrongBox can be suggested. */
    fun of(hasStrongBox: Boolean, checks: List<ChipCheck>): Pair<String, Boolean> {
        if (checks.isEmpty()) return "No results yet." to false
        val tee = checks.filter { it.chip == "TEE" }; val sb = checks.filter { it.chip == "StrongBox" }
        val methods = checks.map { it.method }.toSet()
        val teeOk = tee.isNotEmpty() && tee.any { it.ok }
        val sbAll = sb.isNotEmpty() && sb.all { it.ok }
        val bothMethods = methods.size == ChipMethod.entries.size
        return when {
            !teeOk -> "The main security chip refused every test key. Phone lock may not work on this phone; your passphrase and recovery code always do." to false
            !hasStrongBox -> "The main security chip works. This phone has no StrongBox, so there's nothing more to turn on." to false
            sb.none { it.ok } -> "The main security chip works, but StrongBox refused the test keys even after a correct check, so Write keeps phone lock in the main chip." to false
            !sbAll -> "StrongBox worked only some of the time. Write keeps phone lock in the main chip, which is reliable here." to false
            !bothMethods -> "StrongBox passed with your ${methods.single().lower}. Run the test with the other check too before turning it on." to false
            else -> "StrongBox passed every test, with your fingerprint and your PIN. You can turn it on; if it ever refuses, Write moves the key back to the main chip." to true
        }
    }
}

/** On-device text recognition. */
interface Ocr {
    /** Recognised text, top-to-bottom, or empty. Runs entirely on this device. */
    suspend fun recognise(image: ByteArray): String
    /** Same, for pixels already in memory (handwriting rendered from a drawing). */
    suspend fun recognise(image: Argb): String = ""
    /** Each piece of text with where it is, how sure the reader is and any accent colour beside it (for layout). */
    suspend fun readLines(image: Argb): List<app.write.core.scan.TextLine> = emptyList()
}

/** The few things that differ between Windows and Android. Everything else in the UI is shared. */
interface Platform {
    /** System file picker. Null if cancelled. */
    suspend fun pick(kind: PickKind): PickedFile?

    /** System "save as" dialog; [write] streams the content. False if cancelled. */
    suspend fun save(suggestedName: String, mime: String, write: (OutputStream) -> Unit): Boolean

    /** Scales and re-encodes a picture (dropping metadata). Throws [ImageRejected]. */
    fun compressImage(bytes: ByteArray): Compressed

    fun decodeImage(bytes: ByteArray): ImageBitmap?

    /** A file that comes with Write (from the app's own package), or null. */
    fun bundled(name: String): ByteArray? = null

    /** A small square PNG of a picture ([px] wide, centre-cropped), for vault logos; null if it can't be read. */
    fun thumbnail(bytes: ByteArray, px: Int): ByteArray? = null

    /** The Android back gesture; nothing on desktop. */
    @Composable fun BackHandler(enabled: Boolean, onBack: () -> Unit)

    /** Shortcut hint text, e.g. "Ctrl+L locks right away." Empty on phones. */
    val shortcutHint: String

    /** "Android" or "Windows" (shown as the device type to paired devices). */
    val name: String get() = ""

    suspend fun pickMany(kind: PickKind): List<PickedFile> = listOfNotNull(pick(kind))

    /**
     * Pictures (a screenshot, a copied image) or files copied in File Explorer, if that's what the clipboard holds;
     * null when it holds text, so ordinary pasting goes on.
     */
    fun clipboardFiles(): List<PickedFile>? = null

    /** Copies a password or code: marked sensitive (kept out of clipboard history) and cleared after 30 seconds. */
    fun copySecret(text: String) {}
    fun copyText(text: String) { copySecret(text) }

    /** Hands reminders to the system so they fire (and reach a paired watch) even when Write is closed. */
    fun scheduleReminders(list: List<ScheduledReminder>) {}
    /** Shows a test reminder now, or sets one for a minute from now (to try with Write closed). Null if it worked, else why not. */
    fun testReminder(inAMinute: Boolean): String? = "Not available here."
    /** Asks for permission to show notifications if the system needs it. */
    suspend fun allowNotifications(): Boolean = true
    /** What would stop reminders from appearing (notifications off, alarms not allowed...); empty when they will. */
    suspend fun notificationIssues(): List<NotifyIssue> = emptyList()
    /** Opens the system setting (or asks) to fix a [NotifyIssue.fix]. */
    suspend fun fixNotifications(fix: String) {}

    /** Hides Write's window from screenshots, screen recording and screen sharing. */
    fun setCaptureProtection(on: Boolean) {}

    val quickUnlock: QuickUnlock? get() = null
    val ocr: Ocr? get() = null

    /** Material You colours from the wallpaper (Android 12+), or null. */
    fun dynamicPalette(): Palette? = null

    /** 1.7.0: whether Lara's app is on this device (Settings offers the link only then). Android only. */
    fun laraInstalled(): Boolean = false

    /** True if [QrScanner] can use a camera. */
    val canScanQr: Boolean get() = false
    @Composable fun QrScanner(onResult: (String) -> Unit, onCancel: () -> Unit) {}

    /** Pixels of a picture (to find and straighten a page), or null if it can't be read. */
    fun pixels(bytes: ByteArray): Argb? = null
    /** Encodes pixels as a JPEG with no metadata, or null. */
    fun encodeJpeg(image: Argb, quality: Int = 88): ByteArray? = null
    /** PNG keeps transparency (cover logos with their background removed). */
    fun encodePng(image: Argb): ByteArray? = null

    /** Android: hand a file to an app the person picks (the share sheet). The file lives only in a cleared cache. */
    val canShareFiles: Boolean get() = false
    fun shareFile(name: String, mime: String, bytes: ByteArray): Boolean = false

    /**
     * The home-screen widget (Android): today's events, to-dos and water while Write is unlocked; null shows only
     * "Write is locked". Private trackers are never sent to it.
     */
    fun updateWidget(day: WidgetDay?) {}

    /** Pages can curl as they turn (needs mesh drawing; Android 10 and later, Windows). Otherwise they fade. */
    val canCurlPages: Boolean get() = true

    /** True if [DocumentCamera] can use a camera. */
    val canScanDocuments: Boolean get() = false
    /**
     * Write's own camera for photographing pages. The photo is handed over as JPEG bytes in memory: it is never
     * saved to the gallery or to storage. [autoCapture]: take the photo once a page has been held steady.
     */
    @Composable fun DocumentCamera(autoCapture: Boolean, onAutoCapture: (Boolean) -> Unit, onPhoto: (ByteArray) -> Unit, onCancel: () -> Unit) {}

    /** Whether this platform can fill passwords into other apps (Android autofill), and if Write is the one chosen. */
    val canAutofill: Boolean get() = false
    fun autofillIsWrite(): Boolean = false
    /** Opens the system screen where Write can be chosen as the autofill service. */
    fun openAutofillSettings() {}

    /** Automatic backups: a folder the person picks once (e.g. a USB drive or synced folder), kept across restarts. */
    val canPickFolder: Boolean get() = false
    /** Asks for a folder; returns a token to reach it later, or null if cancelled. */
    suspend fun pickFolder(): String? = null
    /** A readable name for the folder behind [token]. */
    fun folderLabel(token: String): String = token
    /**
     * The ordinary folder backups go to unless you choose another: "Write backups" in this device's Documents, easy to
     * find in a file manager or File Explorer, no account involved. Null where there isn't one Write can use.
     */
    fun defaultBackupFolder(): String? = null
    /** Writes [name] into the folder (to a temporary name first). False if the folder is gone or not writable. */
    fun writeInFolder(token: String, name: String, write: (OutputStream) -> Unit): Boolean = false
    /** File names in the folder. */
    fun listFolder(token: String): List<String> = emptyList()
    fun deleteInFolder(token: String, name: String) {}

    /** Windows: the window can be resized and put full screen, and notes can open in windows of their own. */
    val hasWindows: Boolean get() = false
    /** The radius of the screen's own rounded corners in dp, as the phone reports it (Android 12+), or 0. */
    fun screenCornerDp(): Float = 0f
    /** The system asks for less motion (Android: animations off; Windows: animation effects off). */
    fun reduceMotion(): Boolean = false
    /** Windows only: Write can draw its own title bar (Settings › Appearance). */
    val supportsBorderless: Boolean get() = false
    val isFullScreen: Boolean get() = false
    fun toggleFullScreen() {}
    /**
     * Resizes the window so the page area has [aspect] (width ÷ height) at the current height, plus [extraWidthDp]
     * for whatever is beside the page; kept on the screen.
     */
    fun fitWindow(aspect: Float, extraWidthDp: Float) {}
    /** The mouse pointer shown over a column divider (a left-right arrow on Windows). */
    val resizePointer: androidx.compose.ui.input.pointer.PointerIcon? get() = null

    /** Network sync is starting/stopping (Android uses this to let broadcast discovery through Wi-Fi power saving). */
    fun syncActive(on: Boolean) {}
}

val LocalPlatform = staticCompositionLocalOf<Platform> { error("no platform") }

/** Result of adding a picture: the stored bytes and what compression did (shown as a notice). */
class Compressed(val bytes: ByteArray, val width: Int, val height: Int, val mime: String, val before: Long, val after: Long)

class ImageRejected(message: String) : Exception(message)

class TooLarge : Exception("too large")

object Pictures {
    const val MAX_FILE = 60L * 1024 * 1024
    const val MAX_PIXELS = 120_000_000L
    const val LONG_SIDE = 2560
    const val MAX_ATTACHMENT = 100L * 1024 * 1024

    fun human(bytes: Long): String = when {
        bytes >= 1024 * 1024 -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes B"
    }

    /** Target size: at most [LONG_SIDE] on the long side, never upscaled. */
    fun target(w: Int, h: Int): Pair<Int, Int> {
        val scale = minOf(1.0, LONG_SIDE.toDouble() / maxOf(w, h))
        return maxOf(1, (w * scale).toInt()) to maxOf(1, (h * scale).toInt())
    }

    fun checkDimensions(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || w.toLong() * h > MAX_PIXELS) throw ImageRejected("That picture is too large to open safely.")
    }

    /** Reads at most [max] bytes; throws [TooLarge] beyond that, so a huge file can't exhaust memory. */
    fun readLimited(input: InputStream, max: Long): ByteArray = input.use { s ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = s.read(buf); if (n < 0) break
            total += n; if (total > max) throw TooLarge()
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }
}

/**
 * EXIF orientation (1–8) of a JPEG, so photos taken sideways are turned upright before the metadata is dropped.
 * Parses only what it needs, with every offset bounds-checked; anything unexpected means "1" (as shot).
 */
object ExifOrientation {
    fun read(b: ByteArray): Int = try { parse(b) } catch (_: Exception) { 1 }

    private fun parse(b: ByteArray): Int {
        if (b.size < 4 || (b[0].toInt() and 0xff) != 0xFF || (b[1].toInt() and 0xff) != 0xD8) return 1
        var i = 2
        while (i + 4 <= b.size) {
            if ((b[i].toInt() and 0xff) != 0xFF) return 1
            val marker = b[i + 1].toInt() and 0xff
            if (marker == 0xDA || marker == 0xD9) return 1               // start of image data: no EXIF before it
            val len = ((b[i + 2].toInt() and 0xff) shl 8) or (b[i + 3].toInt() and 0xff)
            if (len < 2 || i + 2 + len > b.size) return 1
            if (marker == 0xE1 && len >= 16 && String(b, i + 4, 6, Charsets.ISO_8859_1) == "Exif\u0000\u0000") {
                return tiff(b, i + 10, i + 2 + len)
            }
            i += 2 + len
        }
        return 1
    }

    private fun tiff(b: ByteArray, start: Int, end: Int): Int {
        fun u16(p: Int, le: Boolean): Int {
            require(p >= start && p + 2 <= end)
            val x = b[p].toInt() and 0xff; val y = b[p + 1].toInt() and 0xff
            return if (le) x or (y shl 8) else (x shl 8) or y
        }
        fun u32(p: Int, le: Boolean): Long {
            require(p >= start && p + 4 <= end)
            val a = (0..3).map { (b[p + it].toLong() and 0xff) }
            return if (le) a[0] or (a[1] shl 8) or (a[2] shl 16) or (a[3] shl 24) else (a[0] shl 24) or (a[1] shl 16) or (a[2] shl 8) or a[3]
        }
        val le = when (String(b, start, 2, Charsets.ISO_8859_1)) { "II" -> true; "MM" -> false; else -> return 1 }
        if (u16(start + 2, le) != 42) return 1
        val ifd = u32(start + 4, le)
        if (ifd < 8 || ifd > end - start) return 1
        val p = start + ifd.toInt()
        val count = u16(p, le)
        for (k in 0 until minOf(count, 512)) {
            val e = p + 2 + k * 12
            if (e + 12 > end) return 1
            if (u16(e, le) == 0x0112) {
                val v = u16(e + 8, le)
                return if (v in 1..8) v else 1
            }
        }
        return 1
    }
}

/** What this device's own unlock is called: "phone lock" on Android, "Windows Hello" on Windows. */
fun Platform.unlockName(): String = quickUnlock?.name ?: if (name == "Android") "phone lock" else "device unlock"
