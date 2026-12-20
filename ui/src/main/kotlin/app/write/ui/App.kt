package app.write.ui

import androidx.compose.ui.input.key.type

import androidx.compose.ui.input.key.key

import androidx.compose.ui.input.key.isCtrlPressed

import androidx.compose.ui.input.key.onPreviewKeyEvent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.write.core.Library
import kotlinx.coroutines.delay

enum class Tab(val label: String) { NOTES("Notes"), REMINDERS("Reminders"), PLANNER("Planner"), VAULT("Vault"), DEVICES("Devices"), SETTINGS("Settings") }

/** Below this width the app uses the phone layout: one pane at a time, navigation at the bottom. */
val COMPACT_WIDTH = 720.dp

/** True when the window is wide enough (a tablet, a phone in landscape or Windows) to write and draw side by side. */
val LocalCanSplit = androidx.compose.runtime.compositionLocalOf { false }

@Composable
fun App(state: AppState, platform: Platform, modifier: Modifier = Modifier, titleBar: (@Composable () -> Unit)? = null) {
    androidx.compose.runtime.SideEffect { if (state.platform !== platform) state.platform = platform }
    val dynamic = remember(platform) { platform.dynamicPalette() }
    remember(platform) { runCatching { platform.reduceMotion() }.getOrDefault(false).also { Motion.reduced = it } }
    // Sharp ink-pour covers: pixels to an image, the platform's way.
    remember(platform) { Pour.make = { a -> platform.encodePng(a)?.let { platform.decodeImage(it) } }; 0 }
    CompositionLocalProvider(LocalPlatform provides platform) {
        WriteTheme(state.uiPrefs, dynamic) { Column(Modifier.fillMaxSize()) {
          titleBar?.invoke()
          Zoomed(state.uiPrefs.zoom) {
            val p = LocalPalette.current
            // Auto-lock: checked every few seconds against the last touch, click or key press.
            LaunchedEffect(Unit) { while (true) { delay(5_000); if (state.shouldAutoLock()) state.lock() } }
            Box(Modifier.fillMaxSize().background(p.bg).then(modifier).pointerInput(Unit) {
                awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); state.touch() } }
            }) {
                @Suppress("UNUSED_VARIABLE") val gen = state.generation   // re-check the disk after a restore
                val s = state.session
                Box(Modifier.fillMaxSize().arrive(s == null, Arrive.GROW)) {
                    when {
                        s == null && !state.library.isSetUp -> SetupScreen(state)
                        s == null -> UnlockScreen(state)
                        else -> Home(state, s)
                    }
                }
                val notice = state.pendingNotice
                if (s != null && notice != null) {
                    LaunchedEffect(notice) { delay(7_000); state.pendingNotice = null }
                    Floating(Modifier.align(Alignment.TopCenter).padding(top = 24.dp, start = 16.dp, end = 16.dp).widthIn(max = 460.dp).clickable { state.pendingNotice = null }) {
                        Text(notice, style = Type.small, color = p.fg, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    }
                }
            }
          }
        } }
    }
}

/** Everything drawn [zoom] times larger (Windows: Ctrl +, Ctrl -, Ctrl 0). */
@Composable
fun Zoomed(zoom: Float, content: @Composable () -> Unit) {
    val d = androidx.compose.ui.platform.LocalDensity.current
    val z = zoom.coerceIn(0.6f, 2f)
    if (z == 1f) content() else CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density * z, d.fontScale), content = content)
}

/**
 * Write's theme and platform around a screen that isn't the main app (e.g. the Android autofill picker).
 * Shows the unlock screen first if the library is locked.
 */
@Composable
fun WriteFrame(state: AppState, platform: Platform, content: @Composable (Library.Session) -> Unit) {
    val dynamic = remember(platform) { platform.dynamicPalette() }
    CompositionLocalProvider(LocalPlatform provides platform) {
        WriteTheme(state.uiPrefs, dynamic) {
            val p = LocalPalette.current
            Box(Modifier.fillMaxSize().background(p.bg).pointerInput(Unit) {
                awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); state.touch() } }
            }) {
                val s = state.session
                when {
                    s == null && !state.library.isSetUp -> Text("Open Write first to set it up.", color = p.fg, modifier = Modifier.align(Alignment.Center))
                    s == null -> UnlockScreen(state)
                    else -> content(s)
                }
            }
        }
    }
}

@Composable
private fun Home(state: AppState, session: Library.Session) {
    // The first time on a phone or tablet: Simple or Everything (asked once, nothing picked for you). Windows opens in
    // Everything for now; Simple is there to try from Settings.
    if (state.choosingMode && (LocalPlatform.current.name != "Windows" || state.askModeOnWindows)) { ModeChooser(state); return }
    CompositionLocalProvider(LocalSimple provides state.simple) { HomeTabs(state, session) }
}

@Composable
private fun HomeTabs(state: AppState, session: Library.Session) {
    val p = LocalPalette.current
    val simple = state.simple
    var tab by remember { mutableStateOf(Tab.NOTES) }
    val nav = remember(session) { NotesNav() }
    // Pours are kept only for notebooks that have them (and the studio's preview); the rest are dropped.
    val pourBooks by session.notes.notebooks.collectAsState()
    LaunchedEffect(pourBooks) { Pour.keepOnly(pourBooks.values.filter { it.cover == "abstract" }.map(Pour::keyOf).toSet()) }
    val platformForLogos = LocalPlatform.current
    androidx.compose.runtime.DisposableEffect(session) {
        CoverLogos.loader = { id -> runCatching { session.notes.getBlob(id)?.let { platformForLogos.decodeImage(it) } }.getOrNull() }
        onDispose { CoverLogos.loader = null; CoverLogos.clear() }
    }
    val bar = if (simple) state.securePrefs.simpleBar() else state.securePrefs.bar()
    val inBar = Tab.DEVICES in bar
    var settingsPage by remember { mutableStateOf<SettingsPage?>(null) }
    LocalPlatform.current.BackHandler(enabled = tab != Tab.NOTES && settingsPage == null) { tab = Tab.NOTES }
    // A tab turned off (Simple mode's vault or planner) while it's showing: back to the notes.
    LaunchedEffect(simple, bar) { if (simple && tab != Tab.SETTINGS && tab !in bar) tab = Tab.NOTES }
    fun go(t: Tab) { if (t == Tab.DEVICES && !inBar) { tab = Tab.SETTINGS; settingsPage = SettingsPage.DEVICES } else { tab = t; if (t != Tab.SETTINGS) settingsPage = null } }
    LaunchedEffect(state.pendingAction) { if (state.pendingAction != null) { tab = Tab.NOTES; settingsPage = null } }

    // The home-screen widget: today from the planner (no private trackers), while unlocked; "locked" otherwise.
    val widgetNotes by session.notes.notes.collectAsState()
    val widgetBooks by session.notes.notebooks.collectAsState()
    val accentArgb = LocalPalette.current.accent.toArgb()
    LaunchedEffect(widgetNotes, widgetBooks, state.securePrefs) {
        val pf = state.platform ?: return@LaunchedEffect
        if (!state.securePrefs.widget) { pf.updateWidget(null); return@LaunchedEffect }
        // Refreshed every minute while unlocked; if Write stops (locked, or closed by the system), the widget
        // returns to "locked" by itself once the auto-lock time has passed.
        while (true) {
            val planner = app.write.core.notes.Planner(session.notes)
            val today = java.time.LocalDate.now()
            // Work and personal kept apart: both sides, each under its own heading; otherwise the one planner.
            val sides = (if (state.securePrefs.split) listOf("personal" to "Personal", "work" to "Work") else listOf("" to null)).map { (side, name) ->
                val book = planner.book(side)
                WidgetSide(name, book?.let { app.write.core.notes.Planner.pagesOf(widgetNotes.values, it.id)[today] },
                    scheduleOn(widgetNotes.values, widgetBooks, today, side), book?.planner ?: app.write.core.model.PlannerSetup(), widgetBooks)
            }
            val until = System.currentTimeMillis() + state.securePrefs.autoLockMinutes * 60_000L
            runCatching { pf.updateWidget(widgetDay(sides, today, accentArgb, until)) }
            kotlinx.coroutines.delay(60_000)
        }
    }
    val oled = rememberOledCare(LocalPalette.current.oled)
    val pf = LocalPlatform.current
    val reported = remember(pf) { runCatching { pf.screenCornerDp() }.getOrDefault(0f) }
    val shape = ScreenShape(corner = state.uiPrefs.screenCorner.takeIf { it >= 0f } ?: reported, margin = state.uiPrefs.screenMargin)
    CompositionLocalProvider(LocalOled provides oled, LocalScreenShape provides shape) {
    BoxWithConstraints(Modifier.fillMaxSize().noticeInput(oled).onPreviewKeyEvent { e ->
        oled?.touched()
        // Ctrl+\: sidebar open → folded to icons → hidden → open.
        if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.isCtrlPressed && e.key == androidx.compose.ui.input.key.Key.Backslash) {
            state.setUi { it.copy(sidebar = when (it.sidebar) { "open" -> "icons"; "icons" -> "hidden"; else -> "open" }) }; true
        } else false
    }) {
        val compact = maxWidth < COMPACT_WIDTH
        val canSplit = maxWidth >= 600.dp
        @Composable fun content(m: Modifier) = androidx.compose.animation.AnimatedContent(tab, m, transitionSpec = { Motion.tabs() }, label = "tab") { shown -> Box(Modifier.fillMaxSize().arrive(shown, distance = 10.dp)) { CompositionLocalProvider(LocalCanSplit provides canSplit) {
            when (shown) {
                Tab.NOTES -> NotesScreen(state, session, compact, nav, onOpenVault = { go(Tab.VAULT) }, onSettings = { go(Tab.SETTINGS) })
                Tab.REMINDERS -> RemindersScreen(state, session, compact, onSettings = { go(Tab.SETTINGS) }) { id -> nav.open(id); tab = Tab.NOTES }
                Tab.PLANNER -> PlannerScreen(state, session, compact) { id -> nav.open(id); tab = Tab.NOTES }
                Tab.VAULT -> VaultScreen(state, session, compact)
                Tab.DEVICES -> DevicesScreen(state, session, compact, onBack = null)
                Tab.SETTINGS -> SettingsScreen(state, session, compact, settingsPage, onPage = { settingsPage = it }, onTab = ::go)
            }
        } } }
        val tourPart = when (tab) { Tab.NOTES -> if (nav.selected == null || !compact) (if (simple) "simple-notes" else "notes") else null; Tab.REMINDERS -> "reminders"
            Tab.PLANNER -> if (simple) "simple-planner" else "planner"
            Tab.VAULT -> "vault"; Tab.DEVICES -> "devices"; Tab.SETTINGS -> if (settingsPage == SettingsPage.DEVICES) "devices" else null }
        if (compact) Column(Modifier.fillMaxSize()) {
            content(Modifier.weight(1f).fillMaxWidth())
            // Hidden while writing, reading a book or using a full-screen tool, as in the concept.
            // Also hidden while the on-screen keyboard is up, so a field at the bottom (the to-do bar) sits right on it.
            val keyboard = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
            if ((!nav.fullScreen || tab != Tab.NOTES) && !keyboard && !(simple && tab == Tab.SETTINGS)) BottomBar(state, session, tab, bar, ::go)
        } else {
            // Resizable columns: widths remembered per window size; the sidebar folds to icons when dragged narrow.
            val bucket = Columns.bucket(maxWidth.value)
            val saved = state.uiPrefs.columns[bucket]
            var sideW by remember(bucket) { mutableFloatStateOf(saved?.getOrNull(0) ?: Columns.SIDEBAR) }
            var listW by remember(bucket) { mutableFloatStateOf(saved?.getOrNull(1) ?: Columns.LIST) }
            // Dragged narrow enough, the notes list folds into the sidebar, under its notebooks (remembered, like the
            // sidebar's own fold); "Notes list as a column" in the sidebar brings it back.
            val listFolded = listW < Columns.LIST_FOLD
            val (sb, lw) = Columns.fit(sideW, if (listFolded) Columns.LIST else listW, maxWidth.value)
            // "Open the sidebar" from its folded form brings back a usable width.
            LaunchedEffect(state.uiPrefs.sidebar, saved) {
                val want = saved?.getOrNull(0) ?: Columns.SIDEBAR
                if (state.uiPrefs.sidebar == "open" && sideW < Columns.SIDEBAR_FOLD && want >= Columns.SIDEBAR_FOLD) sideW = want
            }
            fun save() = state.setUi { it.copy(columns = it.columns + (bucket to listOf(sideW, listW))) }
            val focus = state.focusMode && tab == Tab.NOTES && nav.selected != null
            val ui = state.uiPrefs
            // Steps by how much room the note itself would get, not by fixed window widths: first the sidebar folds to
            // icons, then the notes list steps aside while a note is open, so the note never gets cramped.
            // (Counted with the list at most its usual width, so widening it by hand doesn't fold things away mid-drag.)
            val listForRoom = minOf(lw, Columns.LIST)
            val room = maxWidth.value - sb - listForRoom - 14f
            val medium = maxWidth.value < Columns.MEDIUM || room < Columns.NOTE_COMFORT
            val roomFolded = maxWidth.value - Columns.SIDEBAR_FOLDED - listForRoom - 14f
            val mode = LayoutMode(listInSidebar = ui.notesList == "sidebar" || listFolded || (ui.notesList == "auto" && medium),
                narrow = maxWidth.value < Columns.NARROW || roomFolded < Columns.NOTE_COMFORT)
            val showSide = !(tab == Tab.NOTES && nav.reading != null) && !focus && ui.sidebar != "hidden"
            // Medium windows fold the sidebar to icons by themselves, unless the notes list lives in it.
            val folded = ui.sidebar == "icons" || sb <= Columns.SIDEBAR_FOLDED || (medium && !mode.listInSidebar)
            val cols = ColumnsState(list = lw, besidePage = (if (showSide) (if (folded) Columns.SIDEBAR_FOLDED else sb) + 7f else 0f) + (if (focus || mode.listInSidebar) 0f else lw + 7f),
                onListDrag = { d -> listW = (Columns.fit(sideW, if (listFolded) Columns.LIST else listW, maxWidth.value).second + d).coerceIn(Columns.LIST_MIN, Columns.LIST_MAX) },
                // Past its least width the list resists a little (it stays put), then folds into the sidebar.
                onNotesListDrag = { d ->
                    val base = if (listW < Columns.LIST_MIN) listW else Columns.fit(sideW, listW, maxWidth.value).second
                    listW = (base + d).coerceIn(Columns.LIST_FOLD - 1f, Columns.LIST_MAX)
                },
                onDone = { if (listW >= Columns.LIST_FOLD && listW < Columns.LIST_MIN) listW = Columns.LIST_MIN; save() }, onListReset = { listW = Columns.LIST })
            val unfoldList: (() -> Unit)? = if (listFolded) ({ listW = Columns.LIST; save() }) else null
            Row(Modifier.fillMaxSize()) {
                if (showSide) {
                    // Simple mode folds the same way: the notes list moves into its sidebar on a narrower window,
                    // and the sidebar folds to icons (Ctrl+\ or dragged narrow).
                    if (simple) { if (folded) SimpleFoldedSidebar(state, tab, bar, ::go) else SimpleSidebar(state, session, tab, bar, ::go, nav, width = sb, listInSidebar = mode.listInSidebar, onUnfoldList = unfoldList) }
                    else if (folded) FoldedSidebar(state, session, tab, inBar, nav, ::go)
                    else Sidebar(state, session, tab, inBar, nav, ::go, width = sb, listInSidebar = mode.listInSidebar, onUnfoldList = unfoldList)
                    ColumnDivider("divider-sidebar", onDrag = { d -> sideW = (sideW + d).coerceIn(40f, Columns.SIDEBAR_MAX) }, onDone = { save() },
                        onReset = { sideW = Columns.SIDEBAR })
                }
                CompositionLocalProvider(LocalColumns provides cols, LocalLayoutMode provides mode) { content(Modifier.weight(1f).fillMaxHeight()) }
            }
        }
        // The first time each part is opened: its short tour, over everything.
        if (state.showTours) TourHost(state, tourPart)
    }
    }
}

/** The key for Unsorted among the notebooks shown open in the sidebar. */
private const val UNSORTED = "~unsorted"

/** Phone navigation (the concept's `.bnav`): Notes, Reminders, Vault (and Devices) in one track, Settings apart on the far side. */
@Composable
private fun BottomBar(state: AppState, session: Library.Session, tab: Tab, main: List<Tab>, go: (Tab) -> Unit) {
    val p = LocalPalette.current
    val notes by session.notes.notes.collectAsState()
    val dueToday = remember(notes) { Reminders.dueToday(notes.values).isNotEmpty() }
    val simple = LocalSimple.current
    // Simple mode keeps Settings in the header, so the bar holds only its two (to four) tabs.
    val tabs = if (simple) main else if (state.uiPrefs.leftHanded) listOf(Tab.SETTINGS) + main else main + Tab.SETTINGS
    // A tab that's not in the bar (opened from Settings) lights up Settings.
    val current = if (tab !in tabs) Tab.SETTINGS else tab
    // The bar keeps out of the screen's curve: its ends sit concentric with the screen's rounded corners.
    val shape = LocalScreenShape.current
    val side = shape.inset(46f, 10f).dp
    Box(Modifier.fillMaxWidth().background(p.bg).navigationBarsPadding().padding(start = side, end = side, top = 6.dp, bottom = shape.inset(46f, 10f).dp).oledChrome()) {
        PillTrack(tabs.map { tabLabel(it, simple) }, tabs.indexOf(current).coerceAtLeast(0), { go(tabs[it]) },
            tags = tabs.map { "tab-${it.name.lowercase()}" }, dots = tabs.map { it == Tab.REMINDERS && dueToday },
            itemPadding = PaddingValues(horizontal = 2.dp, vertical = 11.dp))
    }
}

/** Wide screens (Windows, tablets): the wordmark, tabs, notebooks with their covers, and sync status. */
@Composable
private fun Sidebar(state: AppState, session: Library.Session, tab: Tab, inBar: Boolean, nav: NotesNav, go: (Tab) -> Unit, width: Float = Columns.SIDEBAR,
                    listInSidebar: Boolean = false, onUnfoldList: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val books by session.notes.notebooks.collectAsState()
    val notes by session.notes.notes.collectAsState()
    val me by session.devices.me.collectAsState()
    val peers by session.devices.peers.collectAsState()
    val status = state.sync?.status?.collectAsState()?.value
    // Notebooks showing their notes beneath them (notes list in the sidebar); the current one opens by itself.
    val openBooks = remember(session) { androidx.compose.runtime.mutableStateListOf<String>() }
    LaunchedEffect(nav.filter) {
        val k = when (val f = nav.filter) { is Filter.Book -> f.id; Filter.Unsorted -> UNSORTED; else -> null }
        if (k != null && k !in openBooks) openBooks.add(k)
    }
    Column(Modifier.width(width.dp).fillMaxHeight().background(if (p.material) p.s1 else p.bg).padding(horizontal = 14.dp, vertical = 16.dp).oledChrome()) {
        val platform = LocalPlatform.current
        Row(verticalAlignment = Alignment.CenterVertically) {
            Wordmark(modifier = Modifier.weight(1f))
            IconButton(Icons.layout, "Fold the sidebar (Ctrl+\\)", size = 34.dp) { state.setUi { it.copy(sidebar = "icons") } }
            if (platform.hasWindows) IconButton(Icons.pen, "Quick jot window (Ctrl+Shift+J)", size = 34.dp) { openJotWindow(state, session, nav) }
            IconButton(Icons.lock, "Lock now", size = 34.dp) { state.lock() }
        }
        Spacer(Modifier.height(14.dp))
        Segmented(listOfNotNull(Tab.NOTES to "Notes", Tab.VAULT to "Vault", (Tab.DEVICES to "Devices").takeIf { inBar }),
            selected = if (tab == Tab.SETTINGS) Tab.SETTINGS else tab, fill = true) { go(it) }
        Spacer(Modifier.height(10.dp))
        // Reminders: a row with today's count (the tabs above are Notes · Vault · Devices, as in the concept).
        val due = remember(notes) { Reminders.dueToday(notes.values).size }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (tab == Tab.REMINDERS) Modifier.background(p.s2) else Modifier)
            .clickable { go(Tab.REMINDERS) }.testTag("tab-reminders").padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.bell, if (p.touches) p.accent else p.fg, 18.dp); Spacer(Modifier.width(10.dp))
            Text("Reminders", style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
            if (due > 0) Tag("$due today")
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (tab == Tab.PLANNER) Modifier.background(p.s2) else Modifier)
            .clickable { go(Tab.PLANNER) }.testTag("tab-planner").padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.planner, if (p.touches) p.accent else p.fg, 18.dp); Spacer(Modifier.width(10.dp))
            Text("Planner", style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        val list = remember(books, state.securePrefs) { session.notes.notebookList().filter(state::showsBook) }
        val counts = remember(notes) { notes.values.filter { !it.isTrashed && !it.reminderOnly }.groupingBy { it.notebookId }.eachCount() }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item { SideRow("All notes", "${notes.values.count { !it.isTrashed && !it.reminderOnly && it.day == null && state.showsNote(it, books) }} notes", on = tab == Tab.NOTES && nav.filter == Filter.All, swatch = { AllNotesSwatch() }) { go(Tab.NOTES); nav.show(Filter.All) } }
            if (listInSidebar) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Field(nav.query, { nav.query = it; nav.searching = it.isNotEmpty() }, if (onUnfoldList != null) "Search" else "Search notes", leading = Icons.search, round = true) }
                    Spacer(Modifier.width(6.dp))
                    IconButton(Icons.plus, "New note (Ctrl+N)", size = 38.dp, filled = true) { go(Tab.NOTES); nav.newRequest++ }
                    // Folded in by dragging the list narrow: put it back as its own column.
                    if (onUnfoldList != null) IconButton(Icons.columns, "Notes list as its own column", size = 38.dp, modifier = Modifier.testTag("unfold-list"), onClick = onUnfoldList)
                }
                Spacer(Modifier.height(4.dp))
            }
            if (listInSidebar && nav.query.isNotBlank()) {
                val q = nav.query.trim().lowercase()
                val hits = notes.values.filter { !it.isTrashed && !it.reminderOnly && (it.title.lowercase().contains(q) || it.plainText().lowercase().contains(q)) }.sortedByDescending { it.updatedAt }.take(100)
                items(hits, key = { "hit-" + it.id }) { n -> SideNote(n, nav.selected == n.id) { go(Tab.NOTES); nav.open(n.id) } }
            }
            // With the notes list in the sidebar, the notes sit under their notebooks: each notebook opens and closes
            // like a drop-down (several at once), and the one you're in opens by itself.
            fun toggle(key: String, f: Filter) {
                if (listInSidebar) { if (key in openBooks && nav.filter == f) openBooks.remove(key) else if (key !in openBooks) openBooks.add(key) }
                go(Tab.NOTES); nav.show(f)
            }
            @Composable fun notesOf(book: String?) = Column(Modifier.padding(start = 18.dp)) {
                notes.values.filter { !it.isTrashed && !it.reminderOnly && it.day == null && it.notebookId == book && state.showsNote(it, books) }
                    .sortedWith(compareByDescending<app.write.core.model.Note> { it.pinned }.thenByDescending { it.updatedAt }).take(200).forEach { n ->
                        SideNote(n, nav.selected == n.id) { go(Tab.NOTES); nav.open(n.id) }
                    }
            }
            items(list, key = { it.id }) { b ->
                val on = tab == Tab.NOTES && nav.filter == Filter.Book(b.id)
                SideRow(b.name, "${counts[b.id] ?: 0} notes · ${PaperStyles.label(b)}", on = on,
                    swatch = { CoverArt(b, Modifier.size(width = 22.dp, height = 28.dp), small = true) }, onRead = { go(Tab.NOTES); nav.readBook(b.id, null) },
                    expanded = if (listInSidebar) b.id in openBooks else null, tag = "side-book") { toggle(b.id, Filter.Book(b.id)) }
                if (listInSidebar && b.id in openBooks) notesOf(b.id)
            }
            if ((counts[null] ?: 0) > 0) item {
                SideRow("Unsorted", "${counts[null]} notes", on = tab == Tab.NOTES && nav.filter == Filter.Unsorted, swatch = { AllNotesSwatch(true) },
                    expanded = if (listInSidebar) UNSORTED in openBooks else null) { toggle(UNSORTED, Filter.Unsorted) }
                if (listInSidebar && UNSORTED in openBooks) notesOf(null)
            }
            item {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { go(Tab.NOTES); nav.studio = StudioTarget.New }.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.plus, p.muted, 18.dp); Spacer(Modifier.width(10.dp)); Text("New notebook", style = Type.body, color = p.muted)
                }
            }
            item {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (tab == Tab.NOTES && nav.filter == Filter.Trash) Modifier.background(p.s2) else Modifier)
                    .clickable { go(Tab.NOTES); nav.show(Filter.Trash) }.testTag("trash").padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.trash, p.muted, 18.dp); Spacer(Modifier.width(10.dp)); Text("Recently deleted", style = Type.body, color = p.muted)
                }
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (tab == Tab.SETTINGS) Modifier.background(p.s2) else Modifier)
            .clickable { go(Tab.SETTINGS) }.testTag("tab-settings").padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.gear, p.fg, 18.dp); Spacer(Modifier.width(10.dp)); Text("Settings", style = Type.body, color = p.fg)
        }
        Spacer(Modifier.height(8.dp))
        // Sync status, as in the concept ("Phone · MatePad synced").
        val names = peers.values.map { it.displayName }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)).then(if (p.material) Modifier.background(p.s2) else Modifier.background(p.bg))
            .clickable { go(Tab.DEVICES) }.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (status?.syncing != null) p.accent else if (names.isNotEmpty()) p.ok else p.muted))
            Spacer(Modifier.width(8.dp))
            Text(when {
                status?.syncing != null -> "Syncing…"
                names.isEmpty() -> "${me.name} · no paired devices"
                else -> names.take(2).joinToString(" · ") + if (names.size > 2) " +${names.size - 2}" else ""
            }, style = Type.small, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Simple mode on a wide screen: the wordmark and lock, its tabs, Settings. On a narrower window the notes list moves in
 * here, under Notes, with search and a new-note button, as Everything's does under the notebooks.
 */
@Composable
private fun SimpleSidebar(state: AppState, session: Library.Session, tab: Tab, tabs: List<Tab>, go: (Tab) -> Unit, nav: NotesNav,
                          width: Float = Columns.SIDEBAR, listInSidebar: Boolean = false, onUnfoldList: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val notes by session.notes.notes.collectAsState()
    val due = remember(notes) { Reminders.dueToday(notes.values).size }
    Column(Modifier.width(width.dp).fillMaxHeight().background(if (p.material) p.s1 else p.bg).padding(horizontal = 14.dp, vertical = 16.dp).oledChrome().testTag("simple-sidebar")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Wordmark(modifier = Modifier.weight(1f))
            IconButton(Icons.layout, "Fold the sidebar (Ctrl+\\)", size = 34.dp) { state.setUi { it.copy(sidebar = "icons") } }
            IconButton(Icons.lock, "Lock now", size = 34.dp) { state.lock() }
        }
        Spacer(Modifier.height(16.dp))
        @Composable fun tabRow(t: Tab) {
            val icon = when (t) { Tab.NOTES -> Icons.archive; Tab.REMINDERS -> Icons.bell; Tab.PLANNER -> Icons.planner; Tab.VAULT -> Icons.key; else -> Icons.gear }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (tab == t) Modifier.background(p.s2) else Modifier)
                .clickable { go(t) }.testTag("tab-${t.name.lowercase()}").padding(horizontal = 10.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, if (p.touches) p.accent else p.fg, 18.dp); Spacer(Modifier.width(10.dp))
                Text(tabLabel(t, true), style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
                if (t == Tab.REMINDERS && due > 0) Tag("$due today")
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item { tabRow(Tab.NOTES) }
            if (listInSidebar) {
                item {
                    Row(Modifier.padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Field(nav.query, { nav.query = it; nav.searching = it.isNotEmpty() }, if (onUnfoldList != null) "Search" else "Search notes", leading = Icons.search, round = true) }
                        Spacer(Modifier.width(6.dp))
                        IconButton(Icons.plus, "New note (Ctrl+N)", size = 38.dp, filled = true) { go(Tab.NOTES); nav.newRequest++ }
                        if (onUnfoldList != null) IconButton(Icons.columns, "Notes list as its own column", size = 38.dp, modifier = Modifier.testTag("unfold-list"), onClick = onUnfoldList)
                    }
                }
                val q = nav.query.trim().lowercase()
                val list = notes.values.filter { !it.isTrashed && !it.reminderOnly && it.day == null &&
                        (q.isEmpty() || it.title.lowercase().contains(q) || it.plainText().lowercase().contains(q)) }
                    .sortedWith(compareByDescending<app.write.core.model.Note> { it.pinned }.thenByDescending { it.updatedAt }).take(300)
                items(list, key = { "sn-" + it.id }) { n -> SideNote(n, tab == Tab.NOTES && nav.selected == n.id) { go(Tab.NOTES); nav.open(n.id) } }
                item {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { go(Tab.NOTES); nav.show(Filter.Trash) }.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.trash, p.muted, 16.dp); Spacer(Modifier.width(8.dp)); Text("Recently deleted", style = Type.small, color = p.muted)
                    }
                }
            }
            items(tabs.filter { it != Tab.NOTES }, key = { "t-" + it.name }) { t -> tabRow(t) }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (tab == Tab.SETTINGS) Modifier.background(p.s2) else Modifier)
            .clickable { go(Tab.SETTINGS) }.testTag("tab-settings").padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.gear, p.fg, 18.dp); Spacer(Modifier.width(10.dp)); Text("Settings", style = Type.body, color = p.fg)
        }
    }
}

/** Simple mode's sidebar folded to icons: open it again, lock, its tabs and Settings. */
@Composable
private fun SimpleFoldedSidebar(state: AppState, tab: Tab, tabs: List<Tab>, go: (Tab) -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.width(Columns.SIDEBAR_FOLDED.dp).fillMaxHeight().background(if (p.material) p.s1 else p.bg).padding(vertical = 14.dp).testTag("sidebar-folded"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("W", style = Type.wordmark, color = p.fg)
        IconButton(Icons.layout, "Open the sidebar (Ctrl+\\)", size = 38.dp) { state.setUi { it.copy(sidebar = "open", columns = it.columns.mapValues { (_, v) -> listOf(maxOf(v.getOrElse(0) { Columns.SIDEBAR }, Columns.SIDEBAR_MIN)) + v.drop(1) }) } }
        IconButton(Icons.lock, "Lock now", size = 38.dp) { state.lock() }
        for (t in tabs) {
            val icon = when (t) { Tab.NOTES -> Icons.archive; Tab.REMINDERS -> Icons.bell; Tab.PLANNER -> Icons.planner; Tab.VAULT -> Icons.key; else -> Icons.gear }
            IconButton(icon, tabLabel(t, true), size = 38.dp, on = tab == t) { go(t) }
        }
        Spacer(Modifier.weight(1f))
        IconButton(Icons.gear, "Settings", size = 38.dp, on = tab == Tab.SETTINGS) { go(Tab.SETTINGS) }
    }
}

@Composable
private fun SideRow(title: String, detail: String, on: Boolean, swatch: @Composable () -> Unit, onRead: (() -> Unit)? = null,
                    expanded: Boolean? = null, tag: String? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (on) Modifier.background(if (p.material) p.bg else p.s1) else Modifier)
        .clickable(onClick = onClick).then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        swatch()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.label.copy(fontSize = Type.body.fontSize), color = if (on) p.fg else p.fg.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = Type.small, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onRead != null && on) IconButton(Icons.bookOpen, "Read as a book", size = 30.dp, onClick = onRead)
        // With the notes list in the sidebar: whether this notebook's notes are showing beneath it.
        if (expanded != null) Icon(if (expanded) Icons.chevronDown else Icons.chevronRight, p.muted, 16.dp)
    }
}

/** A note under its notebook in the sidebar: title and date. */
@Composable
private fun SideNote(n: app.write.core.model.Note, on: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).then(if (on) Modifier.background(p.s2) else Modifier).clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 6.dp).testTag("side-note"), verticalAlignment = Alignment.CenterVertically) {
        Text(n.title.ifBlank { n.plainText().lineSequence().firstOrNull()?.take(60) ?: "Untitled" }.ifBlank { "Untitled" }, style = Type.body, color = if (on) p.fg else p.fg.copy(alpha = 0.85f),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(shortTime(n.updatedAt), style = Type.small, color = p.muted)
    }
}

@Composable
private fun AllNotesSwatch(unsorted: Boolean = false) {
    val p = LocalPalette.current
    Box(Modifier.size(width = 22.dp, height = 28.dp).clip(RoundedCornerShape(3.dp)).background(if (unsorted) p.s2 else p.s1), contentAlignment = Alignment.Center) {
        Icon(if (unsorted) Icons.file else Icons.archive, p.muted, 14.dp)
    }
}

/** Windows: a small always-on-top window with a new note, for jotting something down while working in another app. */
fun openJotWindow(state: AppState, session: Library.Session, nav: NotesNav) {
    state.jotWindow?.let { return }
    val book = (nav.filter as? Filter.Book)?.id
    val n = session.notes.create(blocks = listOf(app.write.core.model.Block.Paragraph(app.write.core.crypto.Rng.id(), "")), notebookId = book)
    state.jotWindow = n.id
}

/** The sidebar folded to icons (dragged narrow): the same places, one icon each. */
@Composable
private fun FoldedSidebar(state: AppState, session: Library.Session, tab: Tab, inBar: Boolean, nav: NotesNav, go: (Tab) -> Unit) {
    val p = LocalPalette.current
    val books by session.notes.notebooks.collectAsState()
    val notes by session.notes.notes.collectAsState()
    val list = remember(books, state.securePrefs) { session.notes.notebookList().filter(state::showsBook) }
    Column(Modifier.width(Columns.SIDEBAR_FOLDED.dp).fillMaxHeight().background(if (p.material) p.s1 else p.bg).padding(vertical = 14.dp).testTag("sidebar-folded"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("W", style = Type.wordmark, color = p.fg)
        IconButton(Icons.layout, "Open the sidebar (Ctrl+\\)", size = 38.dp) { state.setUi { it.copy(sidebar = "open", columns = it.columns.mapValues { (_, v) -> listOf(maxOf(v.getOrElse(0) { Columns.SIDEBAR }, Columns.SIDEBAR_MIN)) + v.drop(1) }) } }
        IconButton(Icons.lock, "Lock now", size = 38.dp) { state.lock() }
        IconButton(Icons.archive, "All notes", size = 38.dp, on = tab == Tab.NOTES && nav.filter == Filter.All) { go(Tab.NOTES); nav.show(Filter.All) }
        IconButton(Icons.bell, "Reminders", size = 38.dp, on = tab == Tab.REMINDERS) { go(Tab.REMINDERS) }
        IconButton(Icons.planner, "Planner", size = 38.dp, on = tab == Tab.PLANNER) { go(Tab.PLANNER) }
        IconButton(Icons.key, "Vault", size = 38.dp, on = tab == Tab.VAULT) { go(Tab.VAULT) }
        if (inBar) IconButton(Icons.laptop, "Devices", size = 38.dp, on = tab == Tab.DEVICES) { go(Tab.DEVICES) }
        Box(Modifier.width(28.dp).height(1.dp).background(p.line))
        LazyColumn(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { b ->
                val on = tab == Tab.NOTES && nav.filter == Filter.Book(b.id)
                // Folded to icons, a notebook's cover drops down its notes, to open one straight away.
                var menu by remember { mutableStateOf(false) }
                Box {
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).then(if (on || menu) Modifier.background(p.s2) else Modifier)
                        .clickable(role = Role.Button, onClickLabel = b.name) { menu = true }.testTag("folded-book"), contentAlignment = Alignment.Center) {
                        CoverArt(b, Modifier.size(width = 22.dp, height = 28.dp), small = true)
                    }
                    androidx.compose.material3.DropdownMenu(menu, { menu = false }, containerColor = p.s1, modifier = Modifier.testTag("folded-book-menu")) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            BookMark(b, Modifier.size(width = 3.dp, height = 14.dp)); Spacer(Modifier.width(8.dp))
                            Text(b.name, style = Type.caps, color = p.muted)
                        }
                        val its = notes.values.filter { !it.isTrashed && !it.reminderOnly && it.day == null && it.notebookId == b.id }
                            .sortedWith(compareByDescending<app.write.core.model.Note> { it.pinned }.thenByDescending { it.updatedAt })
                        if (its.isEmpty()) Text("No notes yet.", style = Type.small, color = p.muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        its.take(40).forEach { n ->
                            androidx.compose.material3.DropdownMenuItem(text = {
                                Column {
                                    Text(n.title.ifBlank { n.plainText().lineSequence().firstOrNull()?.take(60) ?: "Untitled" }.ifBlank { "Untitled" },
                                        color = if (n.id == nav.selected) p.accent else p.fg, style = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(shortTime(n.updatedAt), color = p.muted, style = Type.small)
                                }
                            }, onClick = { menu = false; go(Tab.NOTES); nav.filter = Filter.Book(b.id); nav.open(n.id) })
                        }
                        if (its.size > 40) Text("${its.size - 40} more in the list", style = Type.small, color = p.muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
                        Hairline(Modifier.padding(vertical = 4.dp))
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Show all in the list", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.list, p.muted, 18.dp) },
                            onClick = { menu = false; go(Tab.NOTES); nav.show(Filter.Book(b.id)) })
                        androidx.compose.material3.DropdownMenuItem(text = { Text("New note here", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.plus, p.muted, 18.dp) },
                            onClick = { menu = false; go(Tab.NOTES); nav.show(Filter.Book(b.id)); nav.newRequest++ })
                    }
                }
            }
            item { IconButton(Icons.plus, "New notebook", size = 38.dp) { go(Tab.NOTES); nav.studio = StudioTarget.New } }
            item { IconButton(Icons.trash, "Recently deleted", size = 38.dp, on = tab == Tab.NOTES && nav.filter == Filter.Trash) { go(Tab.NOTES); nav.show(Filter.Trash) } }
        }
        IconButton(Icons.gear, "Settings", size = 38.dp, on = tab == Tab.SETTINGS) { go(Tab.SETTINGS) }
    }
}
