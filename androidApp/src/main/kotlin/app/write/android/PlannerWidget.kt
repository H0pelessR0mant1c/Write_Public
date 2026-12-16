package app.write.android

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import app.write.ui.WidgetDay

/**
 * The planner widget: a scrolling list of today's events and to-dos (headed Work and Personal when they're kept apart),
 * each with a bar in its notebook's or side's colour. What it shows is held only in this process's memory while Write
 * is unlocked; locking, the process starting afresh, or the auto-lock time passing puts it back to "Write is locked".
 * Private trackers are never handed to it.
 */
class PlannerWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = render(ctx, manager, ids, current)

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == LOCK) push(ctx, null) else super.onReceive(ctx, intent)
    }

    companion object {
        @Volatile internal var current: WidgetDay? = null
        private const val LOCK = "app.write.WIDGET_LOCK"

        fun push(ctx: Context, day: WidgetDay?) {
            current = day
            // A timer that puts the widget back to "locked" once the auto-lock time has passed, even if Write's
            // process is gone by then; each refresh while unlocked moves it on.
            runCatching {
                val am = ctx.getSystemService(android.app.AlarmManager::class.java)
                val pi = PendingIntent.getBroadcast(ctx, 8, Intent(ctx, PlannerWidget::class.java).setAction(LOCK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                if (day != null && day.until > 0) am.set(android.app.AlarmManager.RTC, day.until, pi) else am.cancel(pi)
            }
            val manager = AppWidgetManager.getInstance(ctx) ?: return
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(ctx, PlannerWidget::class.java)) }.getOrNull() ?: return
            if (ids.isNotEmpty()) { render(ctx, manager, ids, day); @Suppress("DEPRECATION") manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list) }
        }

        private fun render(ctx: Context, manager: AppWidgetManager, ids: IntArray, day: WidgetDay?) {
            val open = PendingIntent.getActivity(ctx, 7, Intent(ctx, WriteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            for (id in ids) {
                val v = RemoteViews(ctx.packageName, R.layout.widget_planner)
                v.setTextViewText(R.id.widget_title, day?.title ?: "Write")
                v.setTextViewText(R.id.widget_empty, if (day == null) "Write is locked. Open it to see today." else "Nothing planned.")
                @Suppress("DEPRECATION")
                v.setRemoteAdapter(R.id.widget_list, Intent(ctx, PlannerWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .also { it.data = android.net.Uri.parse(it.toUri(Intent.URI_INTENT_SCHEME)) })
                v.setEmptyView(R.id.widget_list, R.id.widget_empty)
                v.setOnClickPendingIntent(R.id.widget_root, open)
                v.setPendingIntentTemplate(R.id.widget_list, open)
                manager.updateAppWidget(id, v)
            }
        }
    }
}

/** The widget's list, read from memory (nothing is written anywhere). */
class PlannerWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = object : RemoteViewsFactory {
        private var rows = emptyList<app.write.ui.WidgetRow>()
        override fun onCreate() {}
        override fun onDataSetChanged() { rows = PlannerWidget.current?.rows.orEmpty() }
        override fun onDestroy() { rows = emptyList() }
        override fun getCount() = rows.size
        override fun getViewAt(position: Int): RemoteViews {
            val r = rows.getOrNull(position) ?: return RemoteViews(packageName, R.layout.widget_row)
            return if (r.heading) RemoteViews(packageName, R.layout.widget_heading).apply {
                setTextViewText(R.id.heading_text, r.text.uppercase()); setTextColor(R.id.heading_text, r.color)
            } else RemoteViews(packageName, R.layout.widget_row).apply {
                setInt(R.id.row_bar, "setBackgroundColor", r.color)
                setTextViewText(R.id.row_time, if (r.todo) "☐" else r.time)
                setTextViewText(R.id.row_text, r.text)
                setOnClickFillInIntent(R.id.row_text, Intent())
            }
        }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 2
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
    }
}
