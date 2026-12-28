package app.write.android

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.write.core.model.Repeat
import app.write.ui.Reminders
import app.write.ui.ScheduledReminder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Reminders go to Android's alarm service so they fire while Write is closed or locked, and after a restart.
 * Notifications reach a paired watch (Huawei Health, Honor Health and others mirror phone notifications).
 *
 * The list of upcoming reminders (times, and titles unless hidden in Settings) is kept in a small file encrypted
 * with a key from the phone's security chip, so it can be rescheduled after a restart without the passphrase.
 * Notes themselves are never read here.
 */
object AndroidReminders {
    private const val CHANNEL = "reminders"
    private const val FILE = "reminders.bin"
    private const val ALIAS = "write-reminders"
    private const val ACTION = "app.write.REMINDER"

    @Serializable
    data class Entry(val id: Int, val at: Long, val title: String, val repeat: Repeat)

    private val json = Json { ignoreUnknownKeys = true }

    fun schedule(ctx: Context, list: List<ScheduledReminder>) {
        val old = load(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java)
        old.forEach { am.cancel(pending(ctx, it.id)) }
        // Reminders Lara set while Write was locked and that aren't filed yet keep their alarms (normally none: they're
        // filed the moment Write unlocks, before this runs).
        val lara = runCatching { LaraLink.inbox(ctx).let { i -> i.lockedAlarms().map { lockedEntry(it, i.titlesAllowed) } } }.getOrDefault(emptyList())
        val entries = (list.map { Entry(it.key.hashCode() and 0x7fffffff, it.at, it.title, it.repeat) } + lara).distinctBy { it.id }
        save(ctx, entries)
        entries.forEach { set(ctx, am, it) }
    }

    /**
     * A reminder Lara set while Write was locked: its alarm is set now, so it rings even before Write is opened
     * (its title only if titles are allowed in Settings). A repeating one rings its first time; once Write opens, the
     * reminder is filed and its full schedule takes over.
     */
    fun addLocked(ctx: Context, a: app.write.core.link.LockedAlarm, titles: Boolean) {
        val e = lockedEntry(a, titles)
        val entries = load(ctx).filter { it.id != e.id } + e
        save(ctx, entries)
        set(ctx, ctx.getSystemService(AlarmManager::class.java), e)
    }

    private fun lockedEntry(a: app.write.core.link.LockedAlarm, titles: Boolean) =
        Entry(a.key.hashCode() and 0x7fffffff, a.at, if (titles) a.title else "", if (a.days.isEmpty()) a.repeat else Repeat.NONE)

    /** After a restart or update: put the saved reminders back. */
    fun restore(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        val entries = load(ctx).mapNotNull { e ->
            if (e.at > now) e
            else {
                // Missed while the phone was off: show it now, then move a repeating one on.
                notify(ctx, e)
                Reminders.next(app.write.core.model.Reminder(e.at, e.repeat), now)?.let { e.copy(at = it.at) }
            }
        }
        save(ctx, entries)
        entries.forEach { set(ctx, am, it) }
    }

    internal fun fire(ctx: Context, id: Int) {
        val entries = load(ctx).toMutableList()
        val i = entries.indexOfFirst { it.id == id }
        if (i < 0) return
        val e = entries[i]
        notify(ctx, e)
        val next = Reminders.next(app.write.core.model.Reminder(e.at, e.repeat), System.currentTimeMillis())
        if (next != null) { entries[i] = e.copy(at = next.at); set(ctx, ctx.getSystemService(AlarmManager::class.java), entries[i]) }
        else entries.removeAt(i)
        save(ctx, entries)
    }

    /**
     * Each reminder is set as an alarm clock: the one kind of alarm Android (and Honor's and Huawei's battery savers)
     * always delivers on time, even in deep sleep. Android shows the small alarm icon while one is pending. If exact
     * alarms aren't allowed, it falls back to an inexact one, which can be a few minutes late.
     */
    private fun set(ctx: Context, am: AlarmManager, e: Entry, pi: PendingIntent = pending(ctx, e.id)) {
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exact) am.setAlarmClock(AlarmManager.AlarmClockInfo(e.at, openWrite(ctx)), pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, e.at, pi)
        } catch (_: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, e.at, pi) }
    }

    private fun openWrite(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 0,
        Intent(ctx, WriteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    private const val TEST_ID = 0x7ffffff0

    /** Settings › Reminders › Test: a notification now, or an alarm a minute from now (to try with Write closed). Null if it worked. */
    fun test(ctx: Context, inAMinute: Boolean): String? {
        val e = Entry(TEST_ID, System.currentTimeMillis() + if (inAMinute) 60_000 else 0, "Test reminder from Write", Repeat.NONE)
        issues(ctx).firstOrNull { it.serious }?.let { return it.text }
        if (!inAMinute) return if (notify(ctx, e)) null else "Android didn't show it."
        val pi = PendingIntent.getBroadcast(ctx, TEST_ID, Intent(ctx, ReminderReceiver::class.java).setAction(ACTION).putExtra("id", TEST_ID).putExtra("test", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        set(ctx, ctx.getSystemService(AlarmManager::class.java), e, pi)
        return null
    }

    internal fun fireTest(ctx: Context) { notify(ctx, Entry(TEST_ID, System.currentTimeMillis(), "Test reminder from Write", Repeat.NONE)) }

    /** What would stop reminders from appearing on time; empty when nothing would. */
    fun issues(ctx: Context): List<app.write.ui.NotifyIssue> = buildList {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            add(app.write.ui.NotifyIssue("Write isn't allowed to show notifications, so reminders can't appear.", "allow", "Allow"))
        else if (!nm.areNotificationsEnabled())
            add(app.write.ui.NotifyIssue("Notifications for Write are turned off, so reminders can't appear.", "app", "Turn on"))
        else if (nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)
            add(app.write.ui.NotifyIssue("The Reminders notification category is turned off.", "channel", "Turn on"))
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
            add(app.write.ui.NotifyIssue("“Alarms & reminders” is off for Write, so reminders can arrive late.", "exact", "Turn on"))
        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(ctx.packageName))
            add(app.write.ui.NotifyIssue("Battery saving may hold reminders back. Let Write run in the background. On Honor and Huawei phones, also set Write to " +
                "“Manage manually” under Settings › Battery › App launch.", "battery", "Allow", serious = false))
    }

    /** Opens the system screen that fixes [fix] (see [issues]). */
    fun fix(ctx: Context, fix: String) {
        val pkg = ctx.packageName
        val i = when (fix) {
            "app" -> Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, pkg)
            "channel" -> Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, pkg).putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL)
            "exact" -> if (Build.VERSION.SDK_INT >= 31) Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:$pkg")) else null
            "battery" -> Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$pkg"))
            else -> null
        } ?: return
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    private fun pending(ctx: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(ctx, id, Intent(ctx, ReminderReceiver::class.java).setAction(ACTION).putExtra("id", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders you set on notes"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                enableVibration(true)
            })
        }
    }

    private fun notify(ctx: Context, e: Entry): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        ensureChannel(ctx)
        val open = openWrite(ctx)
        // On the lock screen only "Write reminder" shows; the title appears once the phone is unlocked.
        val public = Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_write).setContentTitle("Write reminder").build()
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_write)
            .setContentTitle(e.title.ifBlank { "Write reminder" })
            .setContentText(if (e.title.isBlank()) "Open Write to see the note." else "Reminder")
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        return runCatching { ctx.getSystemService(NotificationManager::class.java).notify(e.id, n) }.isSuccess
    }

    // ---- encrypted index ----

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return gen.generateKey()
    }

    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, FILE)

    private fun save(ctx: Context, entries: List<Entry>) {
        val f = file(ctx)
        if (entries.isEmpty()) { f.delete(); return }
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            c.updateAAD(ALIAS.toByteArray())
            val body = c.doFinal(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Entry.serializer()), entries).toByteArray())
            val tmp = File(f.parentFile, "$FILE.tmp")
            tmp.writeBytes(byteArrayOf(c.iv.size.toByte()) + c.iv + body)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Exception) { }
    }

    private fun load(ctx: Context): List<Entry> = try {
        val b = file(ctx).takeIf { it.exists() }?.readBytes() ?: ByteArray(0)
        if (b.size < 30) emptyList() else {
            val n = b[0].toInt()
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 1, n)) }
            c.updateAAD(ALIAS.toByteArray())
            json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Entry.serializer()), String(c.doFinal(b, 1 + n, b.size - 1 - n)))
        }
    } catch (_: Exception) { emptyList() }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        if (intent.getBooleanExtra("test", false)) AndroidReminders.fireTest(ctx.applicationContext)
        else if (id >= 0) AndroidReminders.fire(ctx.applicationContext, id)
    }
}

/** Puts reminders back after the phone restarts, the clock changes, or Write is updated. */
class ReminderRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, "android.intent.action.TIME_SET", Intent.ACTION_TIMEZONE_CHANGED -> AndroidReminders.restore(ctx.applicationContext)
        }
    }
}
