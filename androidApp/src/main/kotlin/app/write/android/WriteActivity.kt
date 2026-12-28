package app.write.android

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import app.write.ui.App

/**
 * Write's one screen. Its launcher entries are aliases (see AndroidManifest.xml and [AppIcons]): ".MainActivity" is the
 * standard icon and keeps the name earlier versions used, so an existing home-screen icon keeps working.
 */
class WriteActivity : ComponentActivity() {
    private val state get() = (application as WriteApp).state
    private lateinit var platform: AndroidPlatform

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A new app icon chosen in Settings takes effect here, before the window appears, once per start.
        AppIcons.apply(this, AppIcons.key(state.uiPrefs.appIcon, state.uiPrefs.iconShape))
        platform = AndroidPlatform(this)
        enableEdgeToEdge()
        // The app switcher never shows a picture of your notes.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        // Screenshots, recording and casting are blocked from the first frame; Settings › Privacy can allow them
        // while unlocked. The lock and passphrase screens are always protected.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        state.platform = platform
        handle(intent)
        setContent { App(state, platform, Modifier.safeDrawingPadding()) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Launcher shortcuts and the Quick Settings tile: the action waits until Write is unlocked. */
    private fun handle(i: android.content.Intent?) {
        state.pendingAction = when (i?.action) {
            ACTION_NEW_NOTE -> "new"
            ACTION_QUICK_JOT -> "jot"
            ACTION_SCAN -> "scan"
            else -> return
        }
        i.action = null
    }

    override fun onStart() {
        super.onStart()
        visible = true
        // Sync runs only while Write is on screen and unlocked; no background network use.
        state.startSync()
    }

    override fun onStop() {
        super.onStop()
        visible = false
        // Android may end a background app at any time: save open edits now.
        state.saveNow()
        state.stopSync()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        state.touch()
    }

    companion object {
        const val ACTION_NEW_NOTE = "app.write.action.NEW_NOTE"
        const val ACTION_QUICK_JOT = "app.write.action.QUICK_JOT"
        const val ACTION_SCAN = "app.write.action.SCAN"

        /** True while Write's main screen is visible (sync runs only then). */
        @Volatile var visible = false
    }
}
