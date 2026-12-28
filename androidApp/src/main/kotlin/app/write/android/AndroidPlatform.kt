package app.write.android

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.TextureView
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.write.ui.Argb
import app.write.ui.LocalPalette
import app.write.ui.Black
import app.write.ui.Paper
import app.write.ui.Ocr
import app.write.ui.OnnxOcr
import app.write.ui.Palette
import app.write.ui.Pictures
import app.write.ui.QuickUnlock
import app.write.ui.ScheduledReminder
import app.write.ui.Type
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.write.ui.Compressed
import app.write.ui.PickKind
import app.write.ui.PickedFile
import app.write.ui.Platform
import kotlinx.coroutines.CompletableDeferred
import java.io.OutputStream

/**
 * File access goes only through the system picker (Storage Access Framework): Write asks for no storage permission
 * and can read only the one file the user chose.
 */
class AndroidPlatform(private val activity: ComponentActivity) : Platform {
    private var pending: CompletableDeferred<Uri?>? = null
    private val resolver: ContentResolver get() = activity.contentResolver

    private val openLauncher: ActivityResultLauncher<Array<String>> =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { pending?.complete(it); pending = null }
    private var pendingMany: CompletableDeferred<List<Uri>>? = null
    private val openManyLauncher: ActivityResultLauncher<Array<String>> =
        activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { pendingMany?.complete(it); pendingMany = null }
    private var pendingPermission: CompletableDeferred<Boolean>? = null
    private val permissionLauncher: ActivityResultLauncher<String> =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { pendingPermission?.complete(it); pendingPermission = null }

    private suspend fun permission(name: String): Boolean {
        if (activity.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) return true
        pendingPermission?.complete(false)
        val d = CompletableDeferred<Boolean>(); pendingPermission = d
        try { permissionLauncher.launch(name) } catch (_: Exception) { pendingPermission = null; return false }
        return d.await()
    }
    private val createLaunchers = HashMap<String, ActivityResultLauncher<String>>()

    init {
        for (mime in listOf("application/octet-stream", "image/jpeg", "image/png", "application/pdf", "text/plain", "*/*")) {
            createLaunchers[mime] = activity.registerForActivityResult(ActivityResultContracts.CreateDocument(mime)) { pending?.complete(it); pending = null }
        }
    }

    private suspend fun await(start: () -> Unit): Uri? {
        pending?.complete(null)
        val d = CompletableDeferred<Uri?>()
        pending = d
        try { start() } catch (e: Exception) { pending = null; return null }
        return d.await()
    }

    override suspend fun pick(kind: PickKind): PickedFile? {
        val types = when (kind) { PickKind.IMAGE -> arrayOf("image/*"); else -> arrayOf("*/*") }
        val uri = await { openLauncher.launch(types) } ?: return null
        return picked(uri)
    }

    override suspend fun pickMany(kind: PickKind): List<PickedFile> {
        pendingMany?.complete(emptyList())
        val d = CompletableDeferred<List<Uri>>(); pendingMany = d
        try { openManyLauncher.launch(if (kind == PickKind.IMAGE) arrayOf("image/*") else arrayOf("*/*")) } catch (_: Exception) { pendingMany = null; return emptyList() }
        return d.await().take(500).map { picked(it) }
    }

    private fun picked(uri: Uri): PickedFile {
        var name = "file"; var size: Long? = null
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        return PickedFile(name, resolver.getType(uri), size,
            delete = { runCatching { android.provider.DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false) }) {
            resolver.openInputStream(uri) ?: throw java.io.IOException("can't open")
        }
    }

    // ---- automatic backups: one folder the person chose, reached through the Storage Access Framework ----

    private val treeLauncher: ActivityResultLauncher<Uri?> =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { pending?.complete(it); pending = null }

    override val canPickFolder = true

    override suspend fun pickFolder(): String? {
        val uri = await { treeLauncher.launch(null) } ?: return null
        return try {
            resolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            uri.toString()
        } catch (_: Exception) { null }
    }

    private fun tree(token: String): Pair<Uri, String>? = runCatching {
        val t = Uri.parse(token)
        t to android.provider.DocumentsContract.getTreeDocumentId(t)
    }.getOrNull()

    // ---- The default backup folder: Documents/Write backups, through Android's shared storage (Android 10+). Write
    // can add, list and delete its own files there without any storage permission. Token: "documents:".
    private val docsToken = "documents:"
    private val docsPath = android.os.Environment.DIRECTORY_DOCUMENTS + "/Write backups/"
    private val docsUri get() = android.provider.MediaStore.Files.getContentUri("external")

    override fun defaultBackupFolder(): String? = if (android.os.Build.VERSION.SDK_INT >= 29) docsToken else null

    /** Write's own files in Documents/Write backups: name to id. */
    private fun docsChildren(): List<Pair<String, Long>> {
        if (android.os.Build.VERSION.SDK_INT < 29) return emptyList()
        val out = ArrayList<Pair<String, Long>>()
        runCatching {
            resolver.query(docsUri, arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, android.provider.MediaStore.MediaColumns._ID),
                "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(docsPath), null)?.use { c ->
                while (c.moveToNext()) { val n = c.getString(0); if (n != null) out += n to c.getLong(1) }
            }
        }
        return out
    }

    override fun folderLabel(token: String): String {
        if (token == docsToken) return "Documents › Write backups"
        val (t, id) = tree(token) ?: return "folder"
        return runCatching {
            resolver.query(android.provider.DocumentsContract.buildDocumentUriUsingTree(t, id),
                arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: "folder"
    }

    private fun children(token: String): List<Pair<String, String>> {
        val (t, id) = tree(token) ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        runCatching {
            resolver.query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(t, id),
                arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null, null, null)?.use { c -> while (c.moveToNext()) { val n = c.getString(0); val d = c.getString(1); if (n != null && d != null) out += n to d } }
        }
        return out
    }

    override fun listFolder(token: String): List<String> = if (token == docsToken) docsChildren().map { it.first } else children(token).map { it.first }

    override fun writeInFolder(token: String, name: String, write: (OutputStream) -> Unit): Boolean {
        if (token == docsToken) {
            if (android.os.Build.VERSION.SDK_INT < 29) return false
            // Written as "pending" (hidden) first, shown only once complete, so a half-written backup never appears.
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, docsPath)
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(docsUri, values) ?: return false
            try {
                (resolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("can't write")).use(write)
                resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return true
        }
        val (t, id) = tree(token) ?: return false
        val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(t, id)
        val doc = try { android.provider.DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name) } catch (_: Exception) { null } ?: return false
        try {
            (resolver.openOutputStream(doc, "wt") ?: throw java.io.IOException("can't write")).use(write)
        } catch (e: Exception) {
            runCatching { android.provider.DocumentsContract.deleteDocument(resolver, doc) }
            throw e
        }
        return true
    }

    override fun deleteInFolder(token: String, name: String) {
        if (token == docsToken) {
            docsChildren().filter { it.first == name }.forEach { (_, id) -> runCatching { resolver.delete(android.content.ContentUris.withAppendedId(docsUri, id), null, null) } }
            return
        }
        val (t, _) = tree(token) ?: return
        children(token).filter { it.first == name }.forEach { (_, d) ->
            runCatching { android.provider.DocumentsContract.deleteDocument(resolver, android.provider.DocumentsContract.buildDocumentUriUsingTree(t, d)) }
        }
    }

    override suspend fun save(suggestedName: String, mime: String, write: (OutputStream) -> Unit): Boolean {
        val launcher = createLaunchers[mime] ?: createLaunchers["*/*"]!!
        val uri = await { launcher.launch(suggestedName) } ?: return false
        try {
            (resolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("can't write")).use(write)
        } catch (e: Exception) {
            // Don't leave a half-written file behind.
            runCatching { android.provider.DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
        return true
    }

    override fun compressImage(bytes: ByteArray): Compressed = AndroidImages.compress(bytes)

    override fun decodeImage(bytes: ByteArray): ImageBitmap? = runCatching {
        // Pictures were stored at most 2560 px, so decoding them directly is safe.
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()

    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) =
        androidx.activity.compose.BackHandler(enabled, onBack)

    override val shortcutHint = ""

    override val name = "Android"

    // ---- Clipboard: marked sensitive (hidden from previews and keyboards' clipboard history) and cleared after 30 s ----

    private val main = Handler(Looper.getMainLooper())
    private var clear: Runnable? = null

    override fun copySecret(text: String) = copy(text, true)
    override fun copyText(text: String) = copy(text, false)

    override val canShareFiles: Boolean get() = true

    // Drawing a page through a mesh (the page curl) needs Android 10 or later with hardware drawing.
    override val canCurlPages: Boolean get() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q

    override fun shareFile(name: String, mime: String, bytes: ByteArray): Boolean = runCatching {
        val dir = java.io.File(activity.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val f = java.io.File(dir, name.replace(Regex("[^\\w .()-]"), "_")).apply { writeBytes(bytes) }
        val uri = androidx.core.content.FileProvider.getUriForFile(activity, activity.packageName + ".share", f)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime).putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(android.content.Intent.createChooser(send, "Send to").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
        true
    }.getOrDefault(false)

    override fun updateWidget(day: app.write.ui.WidgetDay?) { runCatching { PlannerWidget.push(activity.applicationContext, day) } }

    private fun copy(text: String, secret: Boolean) {
        val cm = activity.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(if (secret) "Write (hidden)" else "Write", text)
        if (secret) clip.description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
        }
        runCatching { cm.setPrimaryClip(clip) }
        if (!secret) return
        val stamp = runCatching { cm.primaryClipDescription?.timestamp }.getOrNull()
        clear?.let { main.removeCallbacks(it) }
        clear = Runnable {
            // Only clear if the clipboard still holds what Write put there.
            val d = runCatching { cm.primaryClipDescription }.getOrNull()
            if (d != null && d.label == "Write (hidden)" && (stamp == null || d.timestamp == stamp)) {
                if (Build.VERSION.SDK_INT >= 28) runCatching { cm.clearPrimaryClip() } else runCatching { cm.setPrimaryClip(ClipData.newPlainText("", "")) }
            }
        }.also { main.postDelayed(it, 30_000) }
    }

    // ---- Reminders ----

    override fun scheduleReminders(list: List<ScheduledReminder>) = AndroidReminders.schedule(activity.applicationContext, list)
    override fun testReminder(inAMinute: Boolean): String? = AndroidReminders.test(activity.applicationContext, inAMinute)
    override suspend fun notificationIssues(): List<app.write.ui.NotifyIssue> = AndroidReminders.issues(activity.applicationContext)
    override suspend fun fixNotifications(fix: String) {
        // Once refused twice, Android stops asking: then the app's notification settings are the way.
        if (fix == "allow") { if (!allowNotifications()) AndroidReminders.fix(activity, "app") } else AndroidReminders.fix(activity, fix)
    }

    override suspend fun allowNotifications(): Boolean {
        AndroidReminders.ensureChannel(activity)
        if (Build.VERSION.SDK_INT >= 33 && !permission(Manifest.permission.POST_NOTIFICATIONS)) return false
        return activity.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
    }

    // ---- Screen capture: FLAG_SECURE blocks screenshots, recording, casting and the app-switcher thumbnail ----

    override fun setCaptureProtection(on: Boolean) {
        activity.runOnUiThread {
            if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override val quickUnlock: QuickUnlock = AndroidQuickUnlock(activity)

    override fun bundled(name: String): ByteArray? = runCatching { activity.assets.open(name).use { it.readBytes() } }.getOrNull()

    override fun thumbnail(bytes: ByteArray, px: Int): ByteArray? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        Pictures.checkDimensions(o.outWidth, o.outHeight)
        var sample = 1; while (minOf(o.outWidth, o.outHeight) / (sample * 2) >= px) sample *= 2
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = minOf(src.width, src.height)
        val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = Bitmap.createScaledBitmap(sq, px, px, true)
        java.io.ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }.getOrNull()

    override val ocr: Ocr by lazy {
        OnnxOcr(load = { n -> runCatching { activity.assets.open(n).use { it.readBytes() } }.getOrNull() }, decode = ::argb)
    }

    private fun argb(bytes: ByteArray): Argb? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        Pictures.checkDimensions(o.outWidth, o.outHeight)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }) ?: return null
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        Argb(bmp.width, bmp.height, px).also { bmp.recycle() }
    }.getOrNull()

    override fun laraInstalled(): Boolean = LaraLink.installed(activity)

    override fun dynamicPalette(): Palette? {
        if (Build.VERSION.SDK_INT < 31) return null
        val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val c = if (dark) dynamicDarkColorScheme(activity) else dynamicLightColorScheme(activity)
        // Only the wallpaper's accent is used; brightness comes from the chosen theme (see palette()).
        return (if (dark) Black else Paper).copy(accent = c.primary, onAccent = c.onPrimary, material = true)
    }

    // ---- QR pairing codes ----

    override val canScanQr: Boolean get() = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    @Composable override fun QrScanner(onResult: (String) -> Unit, onCancel: () -> Unit) {
        var allowed by remember { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(Unit) { allowed = permission(Manifest.permission.CAMERA) }
        val p = LocalPalette.current
        when (allowed) {
            null -> {}
            false -> Text("Write needs the camera only to read the pairing code. You can paste the code instead.", style = Type.small, color = p.warn)
            true -> {
                var failed by remember { mutableStateOf(false) }
                if (failed) Text("The camera couldn't start. Paste the code instead.", style = Type.small, color = p.warn)
                else Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))) {
                    var cam by remember { mutableStateOf<QrCamera?>(null) }
                    AndroidView(factory = { ctx ->
                        TextureView(ctx).also { tv -> cam = QrCamera(ctx, tv, onResult = onResult, onError = { failed = true }).also { it.start() } }
                    }, modifier = Modifier.fillMaxSize())
                    DisposableEffect(Unit) { onDispose { cam?.stop() } }
                }
            }
        }
    }

    // ---- Document camera ----

    override val canScanDocuments: Boolean get() = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    @Composable override fun DocumentCamera(autoCapture: Boolean, onAutoCapture: (Boolean) -> Unit, onPhoto: (ByteArray) -> Unit, onCancel: () -> Unit) {
        var allowed by remember { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(Unit) { allowed = permission(Manifest.permission.CAMERA) }
        BackHandler(true, onCancel)
        DocCameraScreen(allowed, autoCapture, onAutoCapture, onPhoto, onCancel)
    }

    override fun pixels(bytes: ByteArray): Argb? = argb(bytes)

    override fun encodeJpeg(image: Argb, quality: Int): ByteArray? = runCatching {
        val bmp = Bitmap.createBitmap(image.px, image.width, image.height, Bitmap.Config.ARGB_8888)
        java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it); bmp.recycle() }.toByteArray()
    }.getOrNull()

    override fun encodePng(image: Argb): ByteArray? = runCatching {
        val bmp = Bitmap.createBitmap(image.px, image.width, image.height, Bitmap.Config.ARGB_8888)
        java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); bmp.recycle() }.toByteArray()
    }.getOrNull()

    override fun screenCornerDp(): Float = runCatching {
        if (android.os.Build.VERSION.SDK_INT < 31) return 0f
        val insets = activity.window.decorView.rootWindowInsets ?: return 0f
        val r = listOf(android.view.RoundedCorner.POSITION_BOTTOM_LEFT, android.view.RoundedCorner.POSITION_BOTTOM_RIGHT)
            .mapNotNull { insets.getRoundedCorner(it)?.radius }.maxOrNull() ?: 0
        r / activity.resources.displayMetrics.density
    }.getOrDefault(0f)

    /** "Remove animations" in accessibility settings sets the animator scale to 0. */
    override fun reduceMotion(): Boolean = runCatching {
        android.provider.Settings.Global.getFloat(activity.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    // ---- Autofill ----

    override val canAutofill: Boolean get() = true
    override fun autofillIsWrite(): Boolean =
        runCatching { activity.getSystemService(android.view.autofill.AutofillManager::class.java)?.hasEnabledAutofillServices() == true }.getOrDefault(false)
    override fun openAutofillSettings() {
        val i = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).setData(android.net.Uri.parse("package:" + activity.packageName))
        runCatching { activity.startActivity(i) }.onFailure {
            runCatching { activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) }
        }
    }

    // ---- Sync: let discovery broadcasts through Wi-Fi power saving while sync runs ----

    private var multicast: WifiManager.MulticastLock? = null

    override fun syncActive(on: Boolean) {
        runCatching {
            if (on) {
                val wm = activity.applicationContext.getSystemService(WifiManager::class.java) ?: return
                if (multicast == null) multicast = wm.createMulticastLock("write-sync").apply { setReferenceCounted(false) }
                multicast?.acquire()
            } else multicast?.release()
        }
    }
}
