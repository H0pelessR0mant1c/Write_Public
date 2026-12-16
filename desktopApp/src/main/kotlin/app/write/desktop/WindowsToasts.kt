package app.write.desktop

import app.write.ui.ScheduledReminder
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit

/**
 * Windows: reminders that appear with Write closed. Each reminder is handed to Windows' own notification scheduler
 * (ScheduledToastNotification), so it shows at its time like on the phone. Write's Start menu shortcut carries the
 * app ID Windows needs (set by the installer), and Write's process uses the same ID.
 *
 * Only what's needed goes to Windows: the time, the note's title when "Show note titles in notifications" is on (else
 * "You have a reminder"), and the note's random id for the click. Clicking opens Write at the note (after unlocking);
 * the toast also has Snooze (Windows' own) and Done. Nothing leaves the PC.
 *
 * The scheduling is done by Windows PowerShell, which ships with Windows, reading the list as JSON on its input, so no
 * title ever appears on a command line.
 */
object WindowsToasts {
    const val APP_ID = "Write.Notes"
    private val isWindows = System.getProperty("os.name").lowercase().contains("win")

    @Serializable
    data class Item(val tag: String, val at: Long, val title: String, val noteId: String)

    private val json = Json { encodeDefaults = true }

    /** The items handed to Windows: future reminders only, at most 400 (Windows' own limit is far higher). */
    fun items(list: List<ScheduledReminder>, now: Long = System.currentTimeMillis()): List<Item> =
        list.filter { it.at > now + 1_000 }.sortedBy { it.at }.take(400)
            .map { Item(tag = it.key.hashCode().toUInt().toString(16).take(16), at = it.at, title = it.title.take(120), noteId = it.noteId) }

    /** The toast's XML for one reminder; every piece of text escaped. */
    fun xml(i: Item): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
        val title = i.title.ifBlank { "You have a reminder" }
        val id = esc(i.noteId)
        return """<toast launch="write:open?note=$id" activationType="protocol" scenario="reminder">""" +
            """<visual><binding template="ToastGeneric"><text>${esc(title)}</text><text>Write reminder</text></binding></visual>""" +
            """<actions><action activationType="system" arguments="snooze" content=""/>""" +
            """<action activationType="protocol" arguments="write:done?note=$id" content="Done"/></actions></toast>"""
    }

    /**
     * Registers Write's app ID with Windows for the current user (no admin needed), so toasts show even if the Start
     * menu shortcut is missing (a portable copy, or a shortcut someone removed).
     */
    private val REGISTER = """
        ${'$'}k = 'HKCU:\Software\Classes\AppUserModelId\$APP_ID'
        if (-not (Test-Path ${'$'}k)) { New-Item -Path ${'$'}k -Force | Out-Null }
        New-ItemProperty -Path ${'$'}k -Name DisplayName -Value 'Write' -PropertyType String -Force | Out-Null
    """.trimIndent()

    private val SCRIPT = """
        ${'$'}ErrorActionPreference = 'Stop'
        $REGISTER
        [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
        [Windows.UI.Notifications.ScheduledToastNotification, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
        [Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null
        ${'$'}items = [Console]::In.ReadToEnd() | ConvertFrom-Json
        ${'$'}n = [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('$APP_ID')
        foreach (${'$'}s in ${'$'}n.GetScheduledToastNotifications()) { if (${'$'}s.Group -eq 'write') { ${'$'}n.RemoveFromSchedule(${'$'}s) } }
        foreach (${'$'}i in ${'$'}items) {
          ${'$'}x = New-Object Windows.Data.Xml.Dom.XmlDocument
          ${'$'}x.LoadXml(${'$'}i.xml)
          ${'$'}t = New-Object Windows.UI.Notifications.ScheduledToastNotification(${'$'}x, [DateTimeOffset]::FromUnixTimeMilliseconds([long]${'$'}i.at))
          ${'$'}t.Group = 'write'; ${'$'}t.Tag = ${'$'}i.tag
          ${'$'}n.AddToSchedule(${'$'}t)
        }
    """.trimIndent()

    @Serializable private data class Wire(val tag: String, val at: Long, val xml: String)

    /** Replaces Write's scheduled reminders with [list]; null if Windows took them, else what went wrong. */
    fun scheduleChecked(list: List<ScheduledReminder>): String? {
        if (!isWindows) return "not Windows"
        val wire = items(list).map { Wire(it.tag, it.at, xml(it)) }
        return run("\$data = @'\n" + json.encodeToString(ListSerializer(Wire.serializer()), wire) + "\n'@\n" + SCRIPT.replace("[Console]::In.ReadToEnd()", "\$data"))
    }

    /** Replaces Write's scheduled reminders with [list]. Returns false where it couldn't be done (e.g. not installed). */
    fun schedule(list: List<ScheduledReminder>): Boolean {
        if (!isWindows) return false
        return runCatching {
            val wire = items(list).map { Wire(it.tag, it.at, xml(it)) }
            val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", "-")
                .redirectErrorStream(true).start()
            // The script is read from standard input, then the data after a marker line.
            p.outputStream.bufferedWriter().use { w ->
                w.write("\$data = @'\n" + json.encodeToString(ListSerializer(Wire.serializer()), wire) + "\n'@\n")
                w.write(SCRIPT.replace("[Console]::In.ReadToEnd()", "\$data"))
                w.write("\n")
            }
            p.inputStream.readBytes()
            p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0
        }.getOrDefault(false)
    }

    /** Shows a reminder now (while Write is open). Returns null if Windows took it, or what went wrong. */
    fun showNow(i: Item): String? {
        if (!isWindows) return "not Windows"
        val script = "\$data = @'\n" + json.encodeToString(ListSerializer(Wire.serializer()), listOf(Wire(i.tag, i.at, xml(i)))) + "\n'@\n" + """
            ${'$'}ErrorActionPreference = 'Stop'
            $REGISTER
            [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
            [Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null
            ${'$'}i = (${'$'}data | ConvertFrom-Json)[0]
            ${'$'}x = New-Object Windows.Data.Xml.Dom.XmlDocument
            ${'$'}x.LoadXml(${'$'}i.xml)
            [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('$APP_ID').Show((New-Object Windows.UI.Notifications.ToastNotification(${'$'}x)))
        """.trimIndent()
        return run(script)
    }

    /**
     * Whether Windows lets Write show notifications: "Enabled", or why not ("DisabledForApplication",
     * "DisabledForUser", "DisabledByGroupPolicy", "DisabledByManifest"); null if it couldn't be asked.
     */
    fun setting(): String? {
        if (!isWindows) return null
        return runCatching {
            val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", "-").redirectErrorStream(true).start()
            p.outputStream.bufferedWriter().use {
                it.write("\$ErrorActionPreference = 'Stop'\n" + REGISTER + "\n")
                it.write("[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null\n")
                it.write("[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('$APP_ID').Setting.ToString()\n")
            }
            val out = p.inputStream.readBytes().toString(Charsets.UTF_8).trim().lines().lastOrNull()?.trim()
            if (p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0) out?.takeIf { it.matches(Regex("[A-Za-z]{3,40}")) } else null
        }.getOrNull()
    }

    /** Runs a PowerShell script given on its input; null if it worked, else its message (no note text is in it). */
    private fun run(script: String): String? = runCatching {
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", "-").redirectErrorStream(true).start()
        p.outputStream.bufferedWriter().use { it.write(script); it.write("\n") }
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        if (!p.waitFor(30, TimeUnit.SECONDS)) "PowerShell didn't finish" else if (p.exitValue() != 0) out.lines().firstOrNull { it.isNotBlank() }?.take(200) ?: "exit ${p.exitValue()}" else null
    }.getOrElse { it.message ?: "couldn't start PowerShell" }

    // ---- write: links and one Write at a time ----

    /** What a write: link asks for, as a pending action ("open:<id>", "done:<id>"), or null. */
    fun action(arg: String?): String? {
        val m = Regex("^write:(open|done)\\?note=([A-Za-z0-9_-]{4,64})$").find(arg?.trim().orEmpty()) ?: return null
        return "${m.groupValues[1]}:${m.groupValues[2]}"
    }

    private var lock: java.nio.channels.FileLock? = null

    /**
     * True if this is the only Write running for [dataDir]. If another one is, [action] is handed to it through a small
     * file in the data folder (it picks it up within a second) and false is returned, so this one can quit.
     */
    fun claim(dataDir: Path, action: String?): Boolean {
        Files.createDirectories(dataDir)
        val ch = java.nio.channels.FileChannel.open(dataDir.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val l = runCatching { ch.tryLock() }.getOrNull()
        if (l != null) { lock = l; return true }
        ch.close()
        val tmp = dataDir.resolve("request.tmp")
        Files.writeString(tmp, action ?: "front")
        Files.move(tmp, dataDir.resolve("request"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return false
    }

    /** A request from a second launch, if one is waiting (taken, so it's handled once). */
    fun takeRequest(dataDir: Path): String? = runCatching {
        val f = dataDir.resolve("request")
        if (!Files.exists(f)) return null
        val s = Files.readString(f).trim().take(100)
        Files.deleteIfExists(f)
        s
    }.getOrNull()

    /** Gives Write's windows the same app ID as its shortcut, so toasts and the taskbar group under Write. */
    fun setProcessAppId() {
        if (!isWindows) return
        runCatching { Shell32.INSTANCE.SetCurrentProcessExplicitAppUserModelID(com.sun.jna.WString(APP_ID)) }
    }

    @Suppress("FunctionName")
    private interface Shell32 : com.sun.jna.Library {
        fun SetCurrentProcessExplicitAppUserModelID(id: com.sun.jna.WString): Int
        companion object { val INSTANCE: Shell32 by lazy { com.sun.jna.Native.load("shell32", Shell32::class.java) } }
    }
}
