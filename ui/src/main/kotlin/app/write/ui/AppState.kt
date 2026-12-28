package app.write.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import app.write.core.Library
import app.write.core.crypto.Argon2Params
import app.write.core.sync.SyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

/** Settings that must be readable before unlocking (the lock screen's look). Nothing sensitive goes here. */
@Serializable
data class UiPrefs(
    val theme: ThemeName = ThemeName.BLACK,
    val style: UiStyle = UiStyle.FLAT,
    /** An accent key from [Accents], "wallpaper" (Material You on Android 12+) or "#RRGGBB". */
    val accent: String = "blue",
    val density: ListDensity = ListDensity.COMPACT,
    /** How a reminder's time is picked: "dial" (clock dial and buttons) or "wheel" (scrolling hours and minutes). */
    val timePicker: String = "dial",
    /** Left-handed puts Settings on the left of the bottom bar and the tabs on the right. */
    val leftHanded: Boolean = false,
    /** Windows: everything drawn this much larger or smaller (Ctrl +, Ctrl -, Ctrl 0). */
    val zoom: Float = 1f,
    /** Column widths in dp (sidebar, notes list), per window-width bucket from [Columns.bucket]. */
    val columns: Map<String, List<Float>> = emptyMap(),
    /** Windows: Write draws its own slim title bar instead of the standard Windows frame. */
    val borderless: Boolean = false,
    /** Windows: where the window was, so it opens there again. */
    val window: WindowPlace? = null,
    /** Where the chosen colour shows: small touches (default), the selected pills, or both. */
    val colourOn: ColourOn = ColourOn.TOUCHES,
    /** Colours picked with "Custom…", newest first, offered again in "Your colours". */
    val yourColours: List<String> = emptyList(),
    /** OLED care in the dark themes: off-white pills, drifting and dimming static parts. On by default. */
    val oledCare: Boolean = true,
    /**
     * 1.6.10: accents and notebook colours moved just enough to stand out on each theme (on by default). Off: shown
     * exactly as picked, even where they're hard to see (a tester: "I don't care about readability when I want accent
     * colours"). Text drawn on the accent still picks black or white, so labels stay legible either way.
     */
    val readableAccents: Boolean = true,
    /** 1.6.10: how the highlight pill moves, "ink" (draws in and swells) or "slide" (glides, settles with a notch). */
    val pillMotion: String = "ink",
    /**
     * 1.7.0: whether Lara's app may add to Write (off until turned on in Settings). Kept here, outside the library,
     * because Write must be able to refuse her while it's locked too; it holds no secret.
     */
    val laraAllowed: Boolean = false,
    /** Wide screens: the sidebar "open", folded to "icons", or "hidden" (button at its top, Ctrl+\). */
    val sidebar: String = "open",
    /** Where the notes list goes: its own "column", "sidebar" (under each notebook), or "auto" (sidebar when narrow). */
    val notesList: String = "column",
    /** The app icon ("parchment", "midnight", "gold", "burgundy", "ink"); changes the next time Write starts. */
    val appIcon: String = "parchment",
    /** 1.6.10: "adaptive" (the launcher shapes it) or "square" (a plain full-bleed picture). */
    val iconShape: String = "adaptive",
    /** Screen edges: the screen's corner radius in dp (-1: what the phone reports) and an extra side margin in dp. */
    val screenCorner: Float = -1f,
    val screenMargin: Float = 0f,
) {
    /** Theme and style after mapping the 1.0–1.2 "Material You" theme onto Black + Material style. */
    fun effective(): Pair<ThemeName, UiStyle> = if (theme == ThemeName.MATERIAL) ThemeName.BLACK to UiStyle.MATERIAL else theme to style
}

/** A window's last position and size in screen pixels. */
@Serializable
data class WindowPlace(val x: Int, val y: Int, val width: Int, val height: Int, val maximized: Boolean = false)

/** Resizable columns on wide screens: defaults, limits and the width bucket widths are remembered for. */
object Columns {
    /** Below this window width the sidebar folds to icons by itself (and an automatic notes list moves into it). */
    const val MEDIUM = 1100f
    /** Below this, with a note open, the notes list steps aside so the note has the room. */
    const val NARROW = 900f
    /** The room a note needs to be comfortable; less, and the sidebar folds, then the notes list steps aside. */
    const val NOTE_COMFORT = 560f
    const val SIDEBAR = 236f
    const val LIST = 360f
    const val SIDEBAR_MIN = 180f
    const val SIDEBAR_MAX = 480f
    /** Dragging the sidebar narrower than this folds it to icons. */
    const val SIDEBAR_FOLD = 140f
    const val SIDEBAR_FOLDED = 64f
    const val LIST_MIN = 220f
    /** Dragging the notes list this much narrower than its least width folds it into the sidebar, under the notebooks. */
    const val LIST_FOLD = 150f
    /** No fixed upper limit: the list can take everything but the note's own room. */
    const val LIST_MAX = 4000f
    /** The note always keeps at least this much room. */
    const val EDITOR_MIN = 360f

    /** Widths are remembered separately for small, medium and large windows, so a laptop and a big monitor don't fight. */
    fun bucket(windowWidthDp: Float): String = when { windowWidthDp < 1100 -> "s"; windowWidthDp < 1600 -> "m"; else -> "l" }

    /** Sidebar and list widths that fit in [windowWidthDp], keeping room for the note. */
    fun fit(sidebar: Float, list: Float, windowWidthDp: Float): Pair<Float, Float> {
        val sb = if (sidebar < SIDEBAR_FOLD) SIDEBAR_FOLDED else sidebar.coerceIn(SIDEBAR_MIN, SIDEBAR_MAX)
        val room = (windowWidthDp - sb - 14f - EDITOR_MIN).coerceAtLeast(LIST_MIN)
        return sb to list.coerceIn(LIST_MIN, minOf(LIST_MAX, room))
    }
}

/** How tightly the notes list is packed: about nine notes on a phone screen (compact), six, or cards. */
enum class ListDensity(val label: String) { COMPACT("Compact"), COMFORTABLE("Comfortable"), CARDS("Cards"), BIG("Big cards") }

/** Settings that affect security live inside the encrypted library, so they can't be changed from outside. */
@Serializable
data class SecurePrefs(
    val autoLockMinutes: Int = 5,
    /** Hide Write from screenshots, recordings and screen sharing (the vault is always hidden). */
    val captureProtection: Boolean = true,
    /** Show note titles in reminder notifications (needed for them to be useful on a watch). */
    val reminderTitles: Boolean = true,
    /** Devices lives in Settings unless moved to the main bar. */
    val devicesInBar: Boolean = false,
    /** Minutes the vault stays open after the passphrase is re-entered. */
    val vaultMinutes: Int = 5,
    /** Look for paired devices on the local network while Write is open. */
    val syncEnabled: Boolean = true,
    /** Filing new notes into notebooks: "unsure" (ask only when unsure), "always" (always ask) or "never". */
    val autoFile: String = "unsure",
    /** Phone: going back from a note opens its notebook at that page; back again returns to the list. */
    val backToBook: Boolean = true,
    /** Reading: a page-turn animation (off: pages slide). */
    val pageCurl: Boolean = true,
    /** Ticked checklist items move to the end of their list. */
    val sinkTicked: Boolean = true,
    /** Notes list order: "edited", "created" or "title". */
    val sortBy: String = "edited",
    /** Automatic backups: the folder token from [Platform.pickFolder], or null when off. */
    val autoBackupFolder: String? = null,
    /** Days between automatic backups (1 = daily, 7 = weekly). */
    val autoBackupDays: Int = 7,
    /** How many automatic backups to keep in the folder; older ones are deleted. */
    val autoBackupKeep: Int = 5,
    val lastAutoBackup: Long = 0,
    /** Set when the last automatic backup failed, shown in Settings. */
    val autoBackupError: String? = null,
    /** Scan camera: take the photo by itself once a page is held steady. */
    val scanAutoCapture: Boolean = false,
    /** Scan: when a picture names an upcoming event, offer reminders two days and two hours before it. */
    val scanEvents: Boolean = true,
    // ---- 1.6.4 ----
    /** The phone's bottom bar: up to four of "notes", "reminders", "planner", "vault", "devices", in order. Null: the default. */
    val barTabs: List<String>? = null,
    /** Work and personal kept apart: each has its own planner, to-dos, reminders and trackers. */
    val split: Boolean = false,
    /** Kept apart, notebooks too: a notebook marked for one side shows only there. */
    val splitNotebooks: Boolean = true,
    /** The side you're on: "personal" or "work". */
    val side: String = "personal",
    /** Work reminders that would ring outside work hours wait until they start. */
    val quietWork: Boolean = false,
    val workHours: app.write.core.notes.WorkHours = app.write.core.notes.WorkHours(),
    /** The home-screen widget shows today (never private trackers) while Write is unlocked. */
    val widget: Boolean = true,
    /** The planner's add field: always showing (true), or tucked away until swiped up (false, the default). */
    val planAddAlways: Boolean = false,
    /** Note history: days of earlier versions kept, counted back from each note's last change; or everything. */
    val historyDays: Int = 7,
    val historyAll: Boolean = false,
    /** Parts of Write whose first-run tour has been seen (or skipped): "notes", "reminders", "planner", "vault", "devices". */
    val toursSeen: Set<String> = emptySet(),
    // ---- 1.6.7: Simple mode ----
    /** How Write looks: "simple" or "everything"; empty until the person picks one (asked once, no default). */
    val mode: String = "",
    /** Simple mode's optional tabs, off at first. */
    val simpleVault: Boolean = false,
    val simplePlanner: Boolean = false,
    /** Simple mode's notes: as cards (true) or as a list (false, the everyday one). */
    val simpleCards: Boolean = false,
    /** Simple mode asked once about automatic backups (picked a folder or said later; Settings has it either way). */
    val simpleBackupAsked: Boolean = false,
) {
    /** Simple mode: notes and to-dos, nothing to tune. Switching back and forth never deletes or moves anything. */
    val simple: Boolean get() = mode == "simple"

    /** Simple mode's bar: Notes and To-dos, then the planner and the vault if they've been turned on (four at most). */
    fun simpleBar(): List<Tab> = listOfNotNull(Tab.NOTES, Tab.REMINDERS, Tab.PLANNER.takeIf { simplePlanner }, Tab.VAULT.takeIf { simpleVault })

    /** The bottom bar's tabs, in order (Settings is added at the end, or the start when left-handed). */
    fun bar(): List<Tab> {
        val keys = barTabs ?: (listOf("notes", "reminders", "planner", "vault") + if (devicesInBar) listOf("devices") else emptyList()).let { if (it.size > 4) it - "planner" else it }
        return keys.mapNotNull { k -> Tab.entries.firstOrNull { it.name.lowercase() == k && it != Tab.SETTINGS } }.distinct().take(4).ifEmpty { listOf(Tab.NOTES) }
    }

    /** The side shown right now: "" when work and personal aren't kept apart. */
    val currentSide: String get() = if (split) side else ""
}

class AppState(
    dataDir: Path,
    private val clock: () -> Long = System::currentTimeMillis,
    val argon2: Argon2Params = Argon2Params.DEFAULT,
    platformName: String = "",
    /** Tests switch network sync off. */
    private val networkSync: Boolean = true,
    /** First-run tours (tests switch them off with sync, unless a test is about the tour). */
    val showTours: Boolean = networkSync,
    /** Ask Simple or Everything the first time (tests skip it with sync and get Everything, unless they're about it). */
    val askMode: Boolean = networkSync,
    /** Windows opens in Everything without asking, for now; tests of the question set this to ask there too. */
    val askModeOnWindows: Boolean = false,
) {
    val library = Library(dataDir.resolve("library"), clock, platformName)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Set by [App] once the window exists. */
    var platform: Platform? = null
        internal set(v) { field = v; applyCaptureProtection() }
    private val prefsPath = dataDir.resolve("ui.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    var session by mutableStateOf<Library.Session?>(null)
        private set

    /** 1.7.0: the link to Lara (Android sets it; null elsewhere), and a tick each time something of hers changes. */
    @Volatile var lara: app.write.core.link.LaraInbox? = null
    var laraTick by mutableIntStateOf(0)

    /** Lara added or took back something while Write was open: lists and alarms catch up. */
    fun laraChanged() { refreshReminders(); laraTick++ }

    var uiPrefs by mutableStateOf(loadUi())
        private set
    var securePrefs by mutableStateOf(SecurePrefs())
        private set
    var lastActivity = clock()

    fun touch() { lastActivity = clock() }

    /** Wide screens: just the note, without the sidebar and notes list. */
    var focusMode by mutableStateOf(false)
    /** Windows: notes open in windows of their own, and the always-on-top Quick jot window's note. */
    val noteWindows = androidx.compose.runtime.mutableStateListOf<String>()
    var jotWindow by mutableStateOf<String?>(null)

    fun openInWindow(id: String) { if (id !in noteWindows && id != jotWindow) noteWindows += id else windowToFront = id }
    /** A note window to bring to the front (its note was clicked in the main window). */
    var windowToFront by mutableStateOf<String?>(null)

    /** "new", "jot" or "scan" from a launcher shortcut or the Quick Settings tile, done once unlocked. */
    var pendingAction by mutableStateOf<String?>(null)

    /** A one-off message shown once the main screen is up (e.g. after unlocking with the recovery code). */
    var pendingNotice by mutableStateOf<String?>(null)

    /** Bumped when the library on disk changes underneath the UI (e.g. a restored backup), to re-read its state. */
    var generation by mutableIntStateOf(0)
        private set
    fun refresh() { generation++ }

    fun attach(s: Library.Session) {
        session = s
        securePrefs = readSecurePrefs(s)
        s.notes.history.policy = app.write.core.notes.HistoryPolicy(securePrefs.historyDays, securePrefs.historyAll)
        s.notes.purgeExpired()
        s.vault.purgeExpired()
        vaultOpenUntil = 0
        touch()
        // What Lara added while Write was locked goes in now, before the reminders are set from the library.
        lara?.let { l -> runCatching { if (l.fileQueued(s) > 0) laraTick++ } }
        refreshReminders()
        applyCaptureProtection()
        startSync()
        autoBackupJob?.cancel()
        autoBackupJob = scope.launch { while (true) { runCatching { autoBackupIfDue() }; kotlinx.coroutines.delay(60 * 60_000L) } }
    }

    // ---- automatic backups ----

    private var autoBackupJob: kotlinx.coroutines.Job? = null
    var autoBackupRunning by mutableStateOf(false)
        private set

    /** Runs an automatic backup if one is due (or [force]). Returns an error message, or null. */
    suspend fun autoBackupIfDue(force: Boolean = false): String? {
        // Asked for one now (force): every reason it can't be made is said, so nothing reports "saved" when it wasn't.
        val s = session ?: return if (force) "Unlock Write first." else null
        val prefs = securePrefs
        val folder = prefs.autoBackupFolder ?: return if (force) "Choose a folder for automatic backups first." else null
        val pf = platform ?: return if (force) "Couldn't reach the folder just now. Try again." else null
        if (!force && clock() - prefs.lastAutoBackup < prefs.autoBackupDays * 24L * 60 * 60_000 - 30 * 60_000) return null
        if (autoBackupRunning) return if (force) "A backup is being saved right now. It'll be in the folder in a moment." else null
        autoBackupRunning = true
        try {
            saveNow()
            val stamp = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(clock()), java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm"))
            val name = "${AutoBackups.PREFIX}$stamp.${app.write.core.Backup.EXTENSION}"
            val ok = try {
                kotlinx.coroutines.withContext(Dispatchers.IO) { pf.writeInFolder(folder, name) { out -> s.exportBackup(out) } }
            } catch (e: Exception) { false }
            if (session !== s) return if (force) "Write locked before the backup finished. It wasn't saved." else null
            if (!ok) {
                val msg = "The last automatic backup couldn't be saved. Check that the folder still exists (and the drive is plugged in)."
                updateSecure { it.copy(autoBackupError = msg) }
                return msg
            }
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                AutoBackups.toDelete(pf.listFolder(folder), prefs.autoBackupKeep).forEach { pf.deleteInFolder(folder, it) }
            }
            updateSecure { it.copy(lastAutoBackup = clock(), autoBackupError = null) }
            return null
        } finally { autoBackupRunning = false }
    }

    // ---- vault re-authentication ----

    /** The vault needs the passphrase again (or fingerprint) once this time has passed. */
    var vaultOpenUntil by mutableLongStateOf(0L)
        private set
    val vaultOpen: Boolean get() = clock() < vaultOpenUntil
    fun openVault() { vaultOpenUntil = clock() + securePrefs.vaultMinutes * 60_000L }
    fun closeVault() { vaultOpenUntil = 0 }

    // ---- sync ----

    var sync by mutableStateOf<SyncService?>(null)
        private set
    /** Note IDs open in an editor right now: sync leaves them alone until they're closed. */
    val openNotes = java.util.Collections.synchronizedSet(HashSet<String>())

    fun startSync() {
        val s = session ?: return
        if (!networkSync || !securePrefs.syncEnabled || sync != null) return
        val svc = SyncService(s, scope, isBusy = { it in openNotes }, onChanged = { refreshReminders() })
        try { svc.start(); sync = svc; platform?.syncActive(true) } catch (_: Exception) { }
    }

    fun stopSync() {
        sync?.stop(); sync = null
        platform?.syncActive(false)
    }

    // ---- reminders ----

    /**
     * Past one-time reminders are marked done and repeating ones move to their next time; then the system
     * scheduler gets the current list.
     */
    private var askedNotify = false

    fun refreshReminders() {
        val s = session ?: return
        val now = clock()
        for (n in s.notes.active()) {
            val r = n.reminder ?: continue
            if (r.done || r.at > now) continue
            val next = Reminders.next(r, now, days = s.notes.reminderExtras.daysFor(n))
            try { s.notes.update(n.copy(reminder = next ?: r.copy(done = true))) } catch (_: Exception) { }
        }
        // The first time there's a reminder to show, ask for permission to notify (Android 13+ asks once; elsewhere it's a no-op).
        if (!askedNotify && s.notes.active().any { n -> n.reminder?.let { !it.done && it.at > now && !it.untimed } == true }) {
            askedNotify = true
            platform?.let { pf -> scope.launch(Dispatchers.Main) { runCatching { pf.allowNotifications() } } }
        }
        // Work and personal kept apart: work reminders that would ring outside work hours wait until they start.
        val books = s.notes.notebooks.value
        val quiet = securePrefs.split && securePrefs.quietWork
        platform?.scheduleReminders(s.notes.active().flatMap { n ->
            val r = n.reminder?.takeIf { !it.done && it.at > now && !it.untimed } ?: return@flatMap emptyList()
            val title = if (securePrefs.reminderTitles) n.title.ifBlank { n.plainText().lineSequence().firstOrNull()?.take(60) ?: "" }.ifBlank { "Untitled note" } else ""
            val wait = quiet && app.write.core.notes.Sides.of(n, books) == app.write.core.notes.Sides.WORK
            fun at(t: Long) = if (wait) securePrefs.workHours.defer(t) else t
            // A repeating work reminder: its next few weeks, each moved into work hours, set one by one (renewed every
            // time Write refreshes its reminders), since the system's own repeat can't skip evenings and weekends.
            // Weekly on chosen days (1.6.10): each of the next eight weeks' times set one by one too, since the
            // system's own repeat knows only "every week".
            val days = s.notes.reminderExtras.daysFor(n)
            val main = if ((wait && r.repeat != app.write.core.model.Repeat.NONE) || days.isNotEmpty())
                Reminders.workTimes(r.at, r.repeat, if (wait) securePrefs.workHours else null, count = if (days.isNotEmpty()) days.size * 8 else 21, days = days)
                    .mapIndexed { i, t -> ScheduledReminder(n.id, t, title, app.write.core.model.Repeat.NONE, key = if (i == 0) n.id else "${n.id}#w$i") }
            else listOf(ScheduledReminder(n.id, at(r.at), title, r.repeat))
            main + r.also.filter { it > now }.mapIndexed { i, t -> ScheduledReminder(n.id, at(t), title, app.write.core.model.Repeat.NONE, key = "${n.id}#$i") }
        })
    }

    /** Work and personal kept apart, notebooks too: whether this notebook shows on the side you're on. */
    fun showsBook(b: app.write.core.model.Notebook): Boolean {
        val pr = securePrefs
        return !pr.split || !pr.splitNotebooks || app.write.core.notes.Sides.bookShows(b, pr.side)
    }

    /** Whether a note shows on the side you're on (always, unless work and personal are kept apart with notebooks too). */
    fun showsNote(n: app.write.core.model.Note, books: Map<String, app.write.core.model.Notebook>): Boolean {
        val pr = securePrefs
        if (!pr.split || !pr.splitNotebooks) return true
        books[n.notebookId]?.let { return app.write.core.notes.Sides.bookShows(it, pr.side) }
        return app.write.core.notes.Sides.shows(app.write.core.notes.Sides.of(n, books), pr.side)
    }

    fun applyCaptureProtection() {
        platform?.setCaptureProtection(session == null || securePrefs.captureProtection)
    }

    /** Locks: the session wipes every key. Called by the lock button, Ctrl+L, auto-lock and window close. */
    fun lock() {
        val s = session ?: return
        autoBackupJob?.cancel(); autoBackupJob = null
        // Save open edits first; a failure here must never stop the lock.
        for (hook in beforeLock.toList()) try { hook() } catch (_: Exception) { }
        // Windows showing a note close with the lock; nothing decrypted stays on screen.
        noteWindows.clear(); jotWindow = null; focusMode = false
        platform?.updateWidget(null)
        stopSync()
        // For Lara while locked: today's numbers, and whether reminder titles may show on the lock screen.
        lara?.let { l -> runCatching { l.keepCountsAtLock(s, securePrefs.reminderTitles) } }
        session = null
        vaultOpenUntil = 0
        onLock.forEach { it() }
        s.close()
        applyCaptureProtection()
    }

    /** Saves open edits without locking, e.g. when Android sends the app to the background. */
    fun saveNow() { for (hook in beforeLock.toList()) try { hook() } catch (_: Exception) { } }

    /** Run just before the keys are wiped (the editor saves here). */
    val beforeLock = mutableListOf<() -> Unit>()
    /** Run after locking (caches of decrypted data are cleared here). */
    val onLock = mutableListOf<() -> Unit>()

    /** Decoded pictures; cleared on lock so nothing decrypted outlives the session. */
    val images = ImageCache().also { c -> onLock += { c.clear(); CoverLogos.clear() } }

    fun shouldAutoLock(): Boolean {
        val s = session ?: return false
        if (!s.isOpen) return true
        return clock() - lastActivity >= securePrefs.autoLockMinutes * 60_000L
    }

    fun setTheme(t: ThemeName) = setUi { it.copy(theme = t) }

    fun setUi(f: (UiPrefs) -> UiPrefs) {
        uiPrefs = f(uiPrefs).let { if (it.theme == ThemeName.MATERIAL) it.copy(theme = ThemeName.BLACK, style = UiStyle.MATERIAL) else it }
        runCatching {
            Files.createDirectories(prefsPath.parent)
            Files.write(prefsPath, json.encodeToString(UiPrefs.serializer(), uiPrefs).toByteArray(Charsets.UTF_8))
        }
    }

    fun setAutoLock(minutes: Int) = updateSecure { it.copy(autoLockMinutes = minutes.coerceIn(1, 60)) }

    /** Simple mode is on (see [SecurePrefs.simple]). */
    val simple: Boolean get() = securePrefs.simple

    /** Simple or Everything hasn't been picked yet, and this copy of Write asks (it does, outside tests). */
    val choosingMode: Boolean get() = askMode && securePrefs.mode.isEmpty()

    fun updateSecure(f: (SecurePrefs) -> SecurePrefs) {
        val s = session ?: return
        val old = securePrefs
        securePrefs = f(old)
        s.putMeta("prefs", json.encodeToString(SecurePrefs.serializer(), securePrefs))
        if (old.captureProtection != securePrefs.captureProtection) applyCaptureProtection()
        if (old.reminderTitles != securePrefs.reminderTitles) refreshReminders()
        if (old.syncEnabled != securePrefs.syncEnabled) { if (securePrefs.syncEnabled) startSync() else stopSync() }
        if (old.historyDays != securePrefs.historyDays || old.historyAll != securePrefs.historyAll) {
            s.notes.history.policy = app.write.core.notes.HistoryPolicy(securePrefs.historyDays, securePrefs.historyAll)
            try { s.notes.history.applyPolicy { id -> s.notes.get(id)?.updatedAt } } catch (_: Exception) { }
        }
    }

    private fun readSecurePrefs(s: Library.Session): SecurePrefs =
        s.getMeta("prefs")?.let { runCatching { json.decodeFromString(SecurePrefs.serializer(), it) }.getOrNull() } ?: SecurePrefs()

    private fun loadUi(): UiPrefs = runCatching {
        json.decodeFromString(UiPrefs.serializer(), String(Files.readAllBytes(prefsPath), Charsets.UTF_8))
    }.getOrDefault(UiPrefs())
}

/** Naming and pruning of automatic backups: only files Write made itself (by name) are ever deleted. */
object AutoBackups {
    const val PREFIX = "Write auto-backup "
    private val NAME = Regex("^" + Regex.escape(PREFIX) + "\\d{4}-\\d{2}-\\d{2} \\d{4}( \\(\\d+\\))?\\." + Regex.escape(app.write.core.Backup.EXTENSION) + "$")

    fun isAuto(name: String) = NAME.matches(name)

    /** The automatic backups beyond the newest [keep], oldest first. */
    fun toDelete(names: List<String>, keep: Int): List<String> = names.filter(::isAuto).sortedDescending().drop(keep.coerceAtLeast(1))
}
