package app.write.android

import android.app.ActivityManager
import android.app.Application
import app.write.core.crypto.Argon2Params
import app.write.ui.AppState

/** Holds the app state for the whole process, so rotating or resizing the window never loses an open library. */
class WriteApp : Application() {
    lateinit var state: AppState
        private set

    override fun onCreate() {
        super.onCreate()
        // Bundled typefaces (SIL OFL), read from the APK's assets: no downloadable fonts, no Google Play services.
        app.write.ui.Fonts.install { file, weight -> androidx.compose.ui.text.font.Font("fonts/$file", assets, weight) }
        // noBackupFilesDir is private to Write and never included in any Android backup.
        state = AppState(noBackupFilesDir.toPath(), argon2 = argon2ForThisDevice(), platformName = "Android")
        // The link to Lara: her requests are answered (queued while locked) by the private LaraLinkService.
        state.lara = LaraLink.inbox(this)
        // A fresh process holds no unlocked library: the widget goes back to "locked" (it never keeps anything on disk).
        runCatching { PlannerWidget.push(this, null) }
        // Files handed to other apps last time are gone.
        runCatching { java.io.File(cacheDir, "share").deleteRecursively() }
    }

    /** Full Argon2id cost on phones with enough memory; the lighter (still above OWASP's floor) setting otherwise. */
    private fun argon2ForThisDevice(): Argon2Params {
        val am = getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val gb = mem.totalMem / (1024.0 * 1024 * 1024)
        return if (!am.isLowRamDevice && gb >= 5.5 && am.largeMemoryClass >= 256) Argon2Params.DEFAULT else Argon2Params.LIGHT
    }
}
