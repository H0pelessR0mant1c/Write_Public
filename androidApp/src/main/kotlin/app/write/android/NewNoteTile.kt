package app.write.android

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

/**
 * Quick Settings tile: opens Write straight into a new note. Write still asks for the phone lock (or passphrase)
 * first if it's locked; the tile itself reads nothing and shows nothing from your notes.
 */
class NewNoteTile : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, WriteActivity::class.java).setAction(WriteActivity.ACTION_NEW_NOTE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
