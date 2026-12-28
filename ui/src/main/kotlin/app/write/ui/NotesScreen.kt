package app.write.ui

import androidx.compose.ui.input.pointer.isSecondaryPressed

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.write.core.Library
import app.write.core.crypto.Rng
import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.Notebook
import app.write.core.notes.AutoFile
import app.write.core.notes.NoteRepository
import app.write.core.vault.SecretScanner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

val LocalRepo = staticCompositionLocalOf<NoteRepository> { error("no repository") }

sealed interface Filter {
    data object All : Filter
    data object Unsorted : Filter
    data object Trash : Filter
    data class Book(val id: String) : Filter
}

/** Which full screen the notes tab shows, with what it needs to keep drawing while it animates out. */
private data class Screen(val kind: String, val reading: String?, val studio: StudioTarget?)

sealed interface StudioTarget {
    data object New : StudioTarget
    data class Edit(val book: Notebook) : StudioTarget
}

/** Where you are in Notes: the filter, the open note, a notebook being read, the studio. Shared with the sidebar. */
class NotesNav {
    var filter by mutableStateOf<Filter>(Filter.All)
    var query by mutableStateOf("")
    var searching by mutableStateOf(false)
    var selected by mutableStateOf<String?>(null)
    /** Phone: the editor covers the list. */
    var editorOpen by mutableStateOf(false)
    /** A notebook (or "all") open as a book, and the note it opened at. */
    var reading by mutableStateOf<String?>(null)
    var readAt by mutableStateOf<String?>(null)
    var studio by mutableStateOf<StudioTarget?>(null)
    var shelf by mutableStateOf(false)
    var scanning by mutableStateOf(false)
    /** The scan screen opens straight into the camera (launcher shortcut, Quick Settings tile). */
    var scanCamera = false
    var inking by mutableStateOf(false)
    /** A drawing to open as soon as its new note is on screen. */
    var pendingInk by mutableStateOf<String?>(null)
    /** Open [pendingInk] in the split view (Quick jot). */
    var pendingSplit = false
    var compact = true
    /** Notes made here this session that haven't been filed: when you leave one, Write may file it (see [AutoFile]). */
    val fresh = HashSet<String>()
    /** The note being edited when the notes screen was last on screen, so leaving by any route can be noticed. */
    var lastEditing: String? = null
    /** Asks the notes screen for a new note (the sidebar's button when the list lives there). */
    var newRequest by mutableStateOf(0)
    /** Narrow windows: the notes list brought back over the note (it steps aside while a note is open). */
    var listOver by mutableStateOf(false)
    /** What auto-filing did while the notes screen was away (another tab); shown when it comes back. */
    var pendingFiled: FiledSnack? = null

    val fullScreen get() = editorOpen || reading != null || studio != null || scanning || inking

    fun show(f: Filter) { filter = f; query = ""; searching = false; reading = null; studio = null; shelf = false; scanning = false; if (compact) editorOpen = false }
    /** Big cards on a phone: the note popped out to read (the list's floating buttons step aside meanwhile). */
    var peek by mutableStateOf<String?>(null)
    fun open(id: String) { selected = id; editorOpen = true; reading = null; shelf = false; listOver = false }
    fun readBook(book: String, at: String?) { reading = book; readAt = at; editorOpen = false }
}

const val ALL_BOOKS = "*"

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DATE = DateTimeFormatter.ofPattern("d MMM")
private val DATE_Y = DateTimeFormatter.ofPattern("d MMM yyyy")
fun shortTime(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    return when {
        t.toLocalDate() == today -> TIME.format(t)
        t.toLocalDate() == today.minusDays(1) -> "Yesterday"
        t.toLocalDate().isAfter(today.minusDays(7)) -> t.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
        t.year == today.year -> DATE.format(t)
        else -> DATE_Y.format(t)
    }
}

fun parseColor(hex: String): Color = hexColor(hex) ?: Color(0xFF8A3329)

/** List groups, as in the concept: Pinned, Today, Yesterday, This week, then by month. */
private fun groupOf(n: Note, today: LocalDate): String {
    if (n.pinned) return "Pinned"
    val d = Instant.ofEpochMilli(n.trashedAt ?: n.updatedAt).atZone(ZoneId.systemDefault()).toLocalDate()
    return when {
        d == today -> "Today"
        d == today.minusDays(1) -> "Yesterday"
        !d.isBefore(today.with(DayOfWeek.MONDAY)) -> "This week"
        d.year == today.year && d.month == today.month -> "Earlier this month"
        d.year == today.year -> d.month.getDisplayName(TextStyle.FULL, Locale.getDefault())
        else -> d.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + d.year
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotesScreen(state: AppState, session: Library.Session, compact: Boolean, nav: NotesNav, onOpenVault: () -> Unit = {}, onSettings: () -> Unit = {}) {
    val p = LocalPalette.current
    val simple = LocalSimple.current
    // Simple mode: one list of every note (no notebooks, no book view); Recently deleted is still there.
    LaunchedEffect(simple) { if (simple) { if (nav.filter != Filter.Trash) nav.filter = Filter.All; nav.reading = null; nav.shelf = false; nav.studio = null } }
    val platform = LocalPlatform.current
    val repo = session.notes
    val all by repo.notes.collectAsState()
    val books by repo.notebooks.collectAsState()
    nav.compact = compact
    var dialog by remember { mutableStateOf<NotesDialog?>(null) }
    var sharing by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    /** What "Undo" on the current notice does, if anything. */
    var undo by remember { mutableStateOf<(() -> Unit)?>(null) }
    var filed by remember { mutableStateOf(nav.pendingFiled.also { nav.pendingFiled = null }) }
    var reminderFor by remember { mutableStateOf<EditorState?>(null) }
    val scope = rememberCoroutineScope()
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(notice) { if (notice != null) { delay(if (undo != null) 7000 else 4500); notice = null; undo = null } }
    LaunchedEffect(filed) { if (filed != null) { delay(9000); filed = null } }

    val filter = nav.filter
    val query = nav.query
    // Simple mode: newest first, pinned on top, always.
    val sortBy = if (simple) "edited" else state.securePrefs.sortBy
    val books0 by repo.notebooks.collectAsState()
    val split = state.securePrefs.let { Triple(it.split, it.splitNotebooks, it.side) }
    val list: List<Note> = remember(all, books0, filter, query, sortBy, split) {
        when {
            filter == Filter.Trash -> repo.trash()
            query.isNotBlank() -> repo.search(query).map { it.note }
            else -> repo.pages().sortedWith(compareByDescending<Note> { it.pinned }.then(when (sortBy) {
                "created" -> compareByDescending { it.createdAt }
                "title" -> compareBy<Note, String>(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { it.plainText().take(60) }.trim() }
                else -> compareByDescending { it.updatedAt }
            }))
        }.filter {
            when (filter) {
                // Planner day pages live in their notebook (and the planner), not among all notes.
                Filter.All -> it.day == null || query.isNotBlank()
                Filter.Trash -> true
                Filter.Unsorted -> it.notebookId == null
                is Filter.Book -> it.notebookId == filter.id
            }
        }.filter { state.showsNote(it, books0) }
    }
    // Keep a sensible selection as notes come and go.
    LaunchedEffect(list) {
        val sel = nav.selected
        if (sel == null || list.none { it.id == sel }) {
            if (compact && nav.editorOpen && sel != null && all[sel]?.isTrashed == false) return@LaunchedEffect
            nav.selected = if (compact) null else list.firstOrNull()?.id
            if (compact) nav.editorOpen = false
        }
    }
    val editor = remember(nav.selected, filter == Filter.Trash) {
        nav.selected?.let { id -> repo.get(id)?.takeIf { !it.isTrashed }?.let { EditorState(repo, it) } }
    }
    LaunchedEffect(editor?.inking) { nav.inking = editor?.inking != null }

    // Leaving a new note: offer to file it (or spot a password in it).
    val editing = editor?.id?.takeIf { !compact || nav.editorOpen }
    fun leave(left: String?, now: String?): FiledSnack? {
        if (left == null || left == now || left !in nav.fresh) return null
        nav.fresh -= left
        return afterLeaving(state, repo, left)?.also { if (it.filedTo != null) repo.get(left)?.let { n -> repo.update(n.copy(notebookId = it.filedTo)) } }
    }
    LaunchedEffect(editing) {
        val left = nav.lastEditing
        nav.lastEditing = editing
        leave(left, editing)?.let { filed = it }
    }
    // Leaving by another route also counts: switching tab (the screen goes away) or locking / closing the window.
    val currentEditor by rememberUpdatedState(editor)
    DisposableEffect(repo) {
        val onLock = {
            val left = nav.lastEditing
            nav.lastEditing = null
            currentEditor?.flush()
            leave(left, null)
            Unit
        }
        state.beforeLock += onLock
        onDispose {
            state.beforeLock -= onLock
            if (state.session != null) {
                val left = nav.lastEditing
                nav.lastEditing = null
                runCatching { currentEditor?.flush(); leave(left, null) }.getOrNull()?.let { nav.pendingFiled = it }
            }
        }
    }

    fun newNote(kind: String = "text") {
        val book = (filter as? Filter.Book)?.id
        if (filter == Filter.Trash) nav.filter = Filter.All
        nav.query = ""; nav.searching = false
        editor?.flush()
        val blocks = when (kind) {
            "ink" -> listOf(Block.Drawing(Rng.id(), height = 1400, paper = PaperStyles.legacy(PaperStyles.of(books[book]).key)))
            "jot" -> listOf(Block.Paragraph(Rng.id(), ""), Block.Drawing(Rng.id(), height = 1400, paper = PaperStyles.legacy(PaperStyles.of(books[book]).key)))
            else -> emptyList()
        }
        val n = repo.create(notebookId = book, blocks = blocks).let { if (state.securePrefs.split) repo.update(it.copy(side = state.securePrefs.side)) else it }
        if (book == null) nav.fresh += n.id
        nav.open(n.id)
        if (kind == "ink" || kind == "jot") { nav.pendingSplit = kind == "jot"; nav.pendingInk = blocks.filterIsInstance<Block.Drawing>().first().id }
    }
    LaunchedEffect(nav.newRequest) { if (nav.newRequest > 0) newNote() }

    // Launcher shortcuts / Quick Settings tile.
    LaunchedEffect(state.pendingAction) {
        val a = state.pendingAction
        when {
            a == "new" -> newNote()
            a == "jot" -> newNote("jot")
            a == "scan" -> { nav.scanCamera = true; nav.scanning = true }
            // From a reminder on Windows: open the note, or mark its reminder done.
            a != null && a.startsWith("open:") -> a.removePrefix("open:").let { id -> if (repo.get(id)?.isTrashed == false) { nav.show(Filter.All); nav.open(id) } }
            a != null && a.startsWith("done:") -> a.removePrefix("done:").let { id ->
                repo.get(id)?.let { n -> n.reminder?.let { r -> repo.update(n.copy(reminder = r.copy(done = true))); state.refreshReminders(); notice = "Reminder done." } }
            }
            else -> return@LaunchedEffect
        }
        state.pendingAction = null
    }

    val back: () -> Unit = {
        editor?.flush()
        val n = editor?.note
        if (compact && !simple && state.securePrefs.backToBook && n?.notebookId != null && books[n.notebookId] != null && n.blocks.isNotEmpty()) nav.readBook(n.notebookId!!, n.id)
        else nav.editorOpen = false
    }
    platform.BackHandler(enabled = compact && nav.editorOpen && editor?.inking == null) { back() }
    platform.BackHandler(enabled = !nav.fullScreen && (nav.query.isNotEmpty() || nav.searching || filter != Filter.All || nav.shelf)) {
        if (nav.shelf) nav.shelf = false else { nav.query = ""; nav.searching = false; nav.filter = Filter.All }
    }

    CompositionLocalProvider(LocalRepo provides repo) {
        // A note moved to a window of its own closes here, so it's never edited in two places at once.
        LaunchedEffect(state.noteWindows.toList(), state.jotWindow) {
            val open = nav.selected
            if (open != null && (open in state.noteWindows || open == state.jotWindow)) { editor?.flush(); nav.selected = null; nav.editorOpen = false }
        }
        val layoutMode = LocalLayoutMode.current
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (it.key == Key.Escape && state.focusMode) { state.focusMode = false; return@onPreviewKeyEvent true }
            if (it.key == Key.Escape && it.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && !compact && nav.selected != null && !nav.listOver && layoutMode.narrow) { nav.listOver = true; return@onPreviewKeyEvent true }
            if (!it.isCtrlPressed) return@onPreviewKeyEvent false
            when (it.key) {
                Key.N -> { newNote(); true }
                Key.J -> { if (it.isShiftPressed && platform.hasWindows) openJotWindow(state, session, nav) else newNote("jot"); true }
                Key.F -> { if (it.isShiftPressed) { if (!compact) state.focusMode = !state.focusMode } else { nav.searching = true; runCatching { searchFocus.requestFocus() } }; true }
                Key.Z -> { editor?.undo(); true }
                Key.Y -> { editor?.redo(); true }
                else -> false
            }
        }) {
            val reading = nav.reading
            val studio = nav.studio
            val kind = when { studio != null -> "studio"; reading != null -> "book"; nav.scanning -> "scan"; compact && nav.shelf && !nav.editorOpen -> "shelf"; else -> "notes" }
            // Screens come and go with the same motion; the one leaving stays drawn (with what it showed) until its
            // exit has played, so a closed book animates away instead of vanishing.
            androidx.compose.animation.AnimatedContent(Screen(kind, reading, studio), Modifier.fillMaxSize(), contentKey = { it.kind },
                transitionSpec = { Motion.screens(targetState.kind != "notes", initialState.kind != "notes") }, label = "screen") { sc ->
            // Each screen is solid (the theme's ground behind it), so one never shows through another in a transition.
            // Full screens carry a soft shadow at their edges, seen only while one moves over the notes.
            Box(Modifier.fillMaxSize().then(if (sc.kind != "notes") Modifier.shadow(14.dp) else Modifier).background(LocalPalette.current.bg)) { when (sc.kind) {
                "studio" -> NotebookStudio(state, repo, sc.studio ?: StudioTarget.New, onClose = { nav.studio = null }, onCreated = { b -> nav.studio = null; nav.show(Filter.Book(b.id)) },
                    onDeleted = { nav.studio = null; nav.show(Filter.All); notice = "Notebook deleted. Its notes are in Unsorted." })
                "book" -> BookReader(state, repo, sc.reading ?: ALL_BOOKS, nav.readAt, compact,
                    onClose = { nav.reading = null },
                    onOpen = { id -> nav.reading = null; nav.open(id) },
                    onEdit = { b -> nav.studio = StudioTarget.Edit(b) })
                "scan" -> ScanScreen(state, repo, (filter as? Filter.Book)?.id, onClose = { nav.scanning = false; nav.scanCamera = false },
                    onNote = { id -> nav.scanning = false; nav.scanCamera = false; nav.fresh += id; nav.open(id) }, startWithCamera = nav.scanCamera,
                    saveLogin = { item -> session.vault.create(item); notice = "Saved in the vault." })
                "shelf" -> Shelf(repo, all, shows = state::showsBook, onPick = { nav.show(it) }, onRead = { nav.readBook(it, null) },
                    onNew = { nav.studio = StudioTarget.New }, onEdit = { nav.studio = StudioTarget.Edit(it) }, onBack = { nav.shelf = false })
                else -> Row(Modifier.fillMaxSize()) {
                    val cols = LocalColumns.current
                    val focus = state.focusMode && !compact && nav.selected != null
                    val mode = LocalLayoutMode.current
                    // Narrow windows: with a note open, the list steps aside (a button or Esc brings it back over the note).
                    val aside = !compact && mode.narrow && nav.selected != null
                    val inSidebar = !compact && mode.listInSidebar
                    val showList = (!compact || !nav.editorOpen) && !(editor?.split == true && LocalCanSplit.current) && !focus && !inSidebar && (!aside || nav.listOver)
                    val showEditor = !compact || nav.editorOpen
                    val listHidden = !compact && !showList
                    val switcher = if (listHidden && editor != null) NoteSwitcher(list, open = { id -> editor.flush(); nav.open(id) },
                        showList = if (aside && !inSidebar && !focus) ({ nav.listOver = true }) else null) else null
                    CompositionLocalProvider(LocalNoteSwitcher provides switcher) {
                    if (showList) Box((if (compact) Modifier.fillMaxWidth().arrive(nav.editorOpen, Arrive.FROM_LEFT, 8.dp) else Modifier.width((cols?.list ?: Columns.LIST).dp).arrive(nav.listOver, Arrive.FROM_LEFT, 8.dp)).fillMaxHeight()) {
                        NotesList(state, session, list, books, compact, nav, searchFocus, editor, onAction = { n, a ->
                            when (a) {
                                NoteAction.Delete -> { if (editor?.id == n.id) editor.flush(); repo.moveToTrash(n.id); notice = "Moved to Recently deleted."; undo = { repo.restore(n.id); notice = "Restored." } }
                                NoteAction.Pin -> repo.get(n.id)?.let { repo.update(it.copy(pinned = !it.pinned)) }
                                NoteAction.Window -> { editor?.flush(); state.openInWindow(n.id) }
                                NoteAction.Share -> { if (editor?.id == n.id) editor.flush(); sharing = n.id }
                                is NoteAction.Move -> { if (editor?.id == n.id) editor.flush(); repo.get(n.id)?.let { repo.update(it.copy(notebookId = a.book)) }; undo = null; notice = if (a.book == null) "Moved to Unsorted." else "Moved to ${books[a.book]?.name}." }
                            }
                        }, onOpen = { id ->
                            if (id in state.noteWindows || id == state.jotWindow) state.windowToFront = id else { editor?.flush(); nav.open(id) }
                        },
                            onEmptyTrash = { dialog = NotesDialog.EmptyTrash }, onSettings = onSettings)
                        // The floating pill: draw, new note, scan (the concept's `.fpill`).
                        if (filter != Filter.Trash && nav.peek == null) FabPill(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                            // Simple mode: one big +; drawing and scanning are in the note's own bar.
                            onDraw = if (simple) null else ({ newNote("ink") }), onNew = { newNote() }, onScan = if (simple) null else ({ nav.scanning = true }),
                            onJot = if (LocalCanSplit.current && !simple) ({ newNote("jot") }) else null)
                        filed?.let { f -> FiledBar(f, books, Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 76.dp),
                            onMove = { book -> repo.get(f.noteId)?.let { repo.update(it.copy(notebookId = book)) }; filed = null; notice = if (book == null) "Left in Unsorted." else "Moved to ${books[book]?.name}." },
                            onVault = { filed = null; onOpenVault() }, onDismiss = { filed = null }) }
                    }
                    if (!compact && showList) {
                        if (cols != null) ColumnDivider("divider-list", onDrag = cols.onNotesListDrag, onDone = cols.onDone, onReset = cols.onListReset)
                        else Box(Modifier.width(1.dp).fillMaxHeight().background(p.line))
                    }
                    if (showEditor) Column(Modifier.weight(1f).fillMaxHeight().arrive(nav.selected, if (compact) Arrive.GROW else Arrive.RISE, if (compact) 28.dp else 8.dp)) {
                        val sel = nav.selected?.let { all[it] }
                        when {
                            sel == null -> Empty(if (filter == Filter.Trash) "Nothing here. Deleted notes stay for 30 days." else "No note open.\nPress + to start one" + (if (compact) "." else ", or Ctrl+N."))
                            sel.isTrashed -> TrashPreview(sel, if (compact) ({ nav.editorOpen = false }) else null,
                                onRestore = { repo.restore(sel.id); notice = "Restored." }, onPurge = { dialog = NotesDialog.Purge(sel) })
                            editor != null && editor.split && editor.inking != null && LocalCanSplit.current -> androidx.compose.runtime.key(editor.id) {
                                SplitView(editor) {
                                    EditorPane(state, editor, books, compact, onBack = if (compact) ({ editor.closeSplit(); back() }) else null, onNotice = { notice = it },
                                        onTrash = { editor.closeSplit(); editor.flush(); repo.moveToTrash(editor.id); notice = "Moved to Recently deleted. It stays there for 30 days."; if (compact) nav.editorOpen = false },
                                        onReminder = { editor.flush(); reminderFor = editor },
                                        onRead = { editor.closeSplit(); editor.note.notebookId?.let { nav.readBook(it, editor.id) } ?: nav.readBook(ALL_BOOKS, editor.id) },
                                        onScan = { nav.scanning = true })
                                }
                            }
                            editor != null -> androidx.compose.runtime.key(editor.id) {
                                EditorPane(state, editor, books, compact, onBack = if (compact) back else null, onNotice = { notice = it },
                                    onTrash = {
                                        editor.flush(); repo.moveToTrash(editor.id); notice = "Moved to Recently deleted. It stays there for 30 days."
                                        if (compact) nav.editorOpen = false
                                    },
                                    onReminder = { editor.flush(); reminderFor = editor },
                                    onRead = { editor.flush(); editor.note.notebookId?.let { nav.readBook(it, editor.id) } ?: nav.readBook(ALL_BOOKS, editor.id) },
                                    onScan = { nav.scanning = true })
                            }
                        }
                    }
                    }
                }
            }
            }
            }
            editor?.inking?.takeIf { !(editor.split && LocalCanSplit.current) }?.let { inkId ->
                val block = editor.blocks.firstOrNull { it.id == inkId } as? Block.Drawing
                if (block == null) editor.inking = null else Box(Modifier.fillMaxSize().background(p.bg)) {
                    platform.BackHandler(enabled = true) { editor.inking = null }
                    InkEditor(block, onDone = { d ->
                        val i = editor.index(d.id); if (i >= 0) editor.replace(i, d)
                        editor.inking = null; editor.flush()
                    }, onRemove = { editor.inking = null; editor.remove(inkId); editor.flush() })
                }
            }
            LaunchedEffect(editor, nav.pendingInk) { nav.pendingInk?.let { id -> if (editor?.blocks?.any { it.id == id } == true) { editor.inking = id; editor.split = nav.pendingSplit; nav.pendingInk = null; nav.pendingSplit = false } } }
            reminderFor?.let { ed ->
                ed.flush()
                ReminderSheet(state, repo, ReminderTarget.Edit(ed.id), onClose = { reminderFor = null }, onNoteReminder = { r ->
                    reminderFor = null
                    ed.setReminder(r)
                    state.refreshReminders()
                    if (r != null) scope.launch {
                        val allowed = platform.allowNotifications()
                        notice = if (allowed) "Reminder set for ${fullTime(r.dueAt)}." else "Reminder saved, but notifications are blocked for Write in system settings."
                    } else notice = "Reminder removed."
                })
            }
            notice?.let { Toast(it, Modifier.align(Alignment.BottomCenter).padding(bottom = if (compact && !nav.fullScreen) 70.dp else 0.dp),
                action = undo?.let { u -> "Undo" to { u(); undo = null } }) }
            dialog?.let { d -> DialogHost(d, repo, close = { dialog = null }, onDone = { msg -> dialog = null; msg?.let { notice = it } }) }
            sharing?.let { id -> repo.get(id)?.let { n -> NoteShareSheet(repo, n, n.notebookId?.let { books[it] }, onClose = { sharing = null }) } }
        }
    }
}

/** What to say after leaving a new note: filed somewhere, a question, or a password spotted. */
class FiledSnack(val noteId: String, val filedTo: String?, val because: List<String>, val choices: List<String>, val password: Boolean)

private fun afterLeaving(state: AppState, repo: NoteRepository, id: String): FiledSnack? {
    val n = repo.get(id)?.takeIf { !it.isTrashed && it.notebookId == null && (it.title.isNotBlank() || it.blocks.isNotEmpty()) } ?: return null
    if (SecretScanner.scan(n).isNotEmpty()) return FiledSnack(id, null, emptyList(), emptyList(), password = true)
    // Simple mode has no notebooks to file into; a password spotted in a note is still pointed out.
    val mode = if (state.simple) "never" else state.securePrefs.autoFile
    if (mode == "never") return null
    val g = AutoFile.train(repo.pages(), repo.notebookList().associate { it.id to it.name })?.guess(n) ?: return null
    val sure = g.sure && mode != "always"
    return FiledSnack(id, if (sure) g.notebookId else null, g.because, listOf(g.notebookId) + g.runnersUp, password = false)
}

@Composable
private fun FiledBar(f: FiledSnack, books: Map<String, Notebook>, modifier: Modifier, onMove: (String?) -> Unit, onVault: () -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    var choosing by remember(f) { mutableStateOf(f.filedTo == null && !f.password) }
    Floating(modifier.widthIn(max = 520.dp).fillMaxWidth(), inverted = true) {
        Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    when {
                        f.password -> {
                            Text("This note looks like it holds a password", style = Type.label, color = p.onPill)
                            Text("Passwords are safer in the vault, behind a second lock.", style = Type.small, color = p.onPill.copy(alpha = 0.65f))
                        }
                        f.filedTo != null && !choosing -> {
                            Text(buildAnnotatedString { append("Filed under "); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(books[f.filedTo]?.name ?: "") } }, style = Type.body, color = p.onPill)
                            if (f.because.isNotEmpty()) Text("Guessed on this device from " + f.because.joinToString(", ") { "“$it”" }, style = Type.small, color = p.onPill.copy(alpha = 0.65f))
                        }
                        else -> Text("File this note?", style = Type.label, color = p.onPill)
                    }
                }
                val action = if (f.password) "Open vault" else if (choosing) "Leave" else "Change"
                Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { if (f.password) onVault() else if (choosing) onDismiss() else choosing = true }.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(action, style = Type.label, color = if (p.dark) lerpColor(p.accent, Color.Black, 0.35f) else lerpColor(p.accent, Color.White, 0.25f))
                }
            }
            if (choosing && !f.password) Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (f.choices + books.keys.filter { it !in f.choices }).distinct().take(6).forEach { id ->
                    val b = books[id] ?: return@forEach
                    Row(Modifier.height(32.dp).clip(RoundedCornerShape(99.dp)).background(p.onPill.copy(alpha = 0.12f)).clickable { onMove(id) }.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        BookMark(b, Modifier.size(width = 3.dp, height = 13.dp)); Spacer(Modifier.width(7.dp))
                        Text(b.name, style = Type.label, color = p.onPill, maxLines = 1)
                    }
                }
                if (f.filedTo != null) Row(Modifier.height(32.dp).clip(RoundedCornerShape(99.dp)).background(p.onPill.copy(alpha = 0.12f)).clickable { onMove(null) }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) { Text("Unsorted", style = Type.label, color = p.onPill) }
            }
        }
    }
}

fun lerpColor(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

@Composable
private fun NotesList(state: AppState, session: Library.Session, list: List<Note>, books: Map<String, Notebook>, compact: Boolean, nav: NotesNav,
                      searchFocus: FocusRequester, editor: EditorState?, onOpen: (String) -> Unit, onEmptyTrash: () -> Unit,
                      onAction: (Note, NoteAction) -> Unit = { _, _ -> }, onSettings: () -> Unit = {}) {
    val p = LocalPalette.current
    val repo = session.notes
    val filter = nav.filter
    val simple = LocalSimple.current
    // Simple mode: a list (title, first line, when) or cards, switched from the header and remembered.
    val density = if (simple) (if (state.securePrefs.simpleCards) ListDensity.CARDS else ListDensity.COMFORTABLE) else state.uiPrefs.density
    val status = state.sync?.status?.collectAsState()?.value
    val peers by session.devices.peers.collectAsState()
    // Big cards on a phone: a tap pops the note out to read, and you swipe sideways through the others.
    var peek by nav::peek
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        if (session.integrityEvents.isNotEmpty()) IntegrityBanner(session)
        val title = when (filter) {
            Filter.All -> if (simple) "Notes" else "All notes"; Filter.Unsorted -> "Unsorted"; Filter.Trash -> "Recently deleted"
            is Filter.Book -> books[filter.id]?.name ?: "Notebook"
        }
        val count = list.size
        val syncNote = when {
            filter == Filter.Trash -> "kept 30 days"
            status?.syncing != null -> "syncing"
            peers.isNotEmpty() -> "synced"
            else -> "on this device"
        }
        // On a narrow column the notebook's name comes first: "Read through" shrinks to its icon and the count moves under the name.
        val narrow = !compact && (LocalColumns.current?.list ?: Columns.LIST) < 400f
        if (simple) Header(title, Modifier.padding(top = 6.dp), note = if (nav.query.isBlank()) "$count · $syncNote" else "$count found", noteBelow = narrow,
            onBack = if (filter == Filter.Trash) ({ nav.show(Filter.All) }) else null) {
            if (filter == Filter.Trash && list.isNotEmpty()) Pill("Empty", danger = true, onClick = onEmptyTrash)
            if (compact && filter != Filter.Trash) IconButton(Icons.search, "Search", modifier = Modifier.tourTarget("notes-search"), on = nav.searching, size = 38.dp) { nav.searching = !nav.searching; if (!nav.searching) nav.query = "" }
            if (filter != Filter.Trash) IconButton(if (state.securePrefs.simpleCards) Icons.list else Icons.grid, if (state.securePrefs.simpleCards) "Show as a list" else "Show as cards",
                size = 38.dp, modifier = Modifier.testTag("simple-view").tourTarget("simple-view")) { state.updateSecure { it.copy(simpleCards = !it.simpleCards) } }
            if (compact) IconButton(Icons.gear, "Settings", size = 38.dp, modifier = Modifier.testTag("simple-settings").tourTarget("simple-settings"), onClick = onSettings)
            if (compact) IconButton(Icons.lock, "Lock now", size = 38.dp) { state.lock() }
        } else Header(title, Modifier.padding(top = 6.dp), note = if (nav.query.isBlank()) "$count · $syncNote" else "$count found", noteBelow = narrow) {
            if (filter is Filter.Book) books[filter.id]?.let { b ->
                if (narrow) IconButton(Icons.bookOpen, "Read through", size = 38.dp) { nav.readBook(b.id, null) }
                else { Tag("Read through", icon = Icons.bookOpen, onClick = { nav.readBook(b.id, null) }); Spacer(Modifier.width(2.dp)) }
            }
            if (compact) IconButton(Icons.search, "Search", modifier = Modifier.tourTarget("notes-search"), on = nav.searching, size = 38.dp) { nav.searching = !nav.searching; if (!nav.searching) nav.query = "" }
            if (compact) IconButton(Icons.folder, "Notebooks", size = 38.dp) { nav.shelf = true }
            if (filter is Filter.Book) books[filter.id]?.let { b -> IconButton(Icons.more, "Notebook settings", size = 38.dp) { nav.studio = StudioTarget.Edit(b) } }
            if (filter == Filter.Trash && list.isNotEmpty()) Pill("Empty", danger = true, onClick = onEmptyTrash)
            if (filter != Filter.Trash) Box {
                var sortMenu by remember { mutableStateOf(false) }
                IconButton(Icons.filter, "Sort notes", size = 38.dp, on = sortMenu) { sortMenu = true }
                androidx.compose.material3.DropdownMenu(sortMenu, { sortMenu = false }, containerColor = p.s1) {
                    listOf("edited" to "Last edited", "created" to "Date created", "title" to "Title A–Z").forEach { (k, label) ->
                        androidx.compose.material3.DropdownMenuItem(text = { Text(label, style = Type.body, color = p.fg) },
                            leadingIcon = { if (state.securePrefs.sortBy == k) Icon(Icons.check, p.accent, 16.dp) else Spacer(Modifier.width(16.dp)) },
                            onClick = { sortMenu = false; state.updateSecure { it.copy(sortBy = k) } })
                    }
                }
            }
            if (compact) IconButton(Icons.lock, "Lock now", size = 38.dp) { state.lock() }
        }
        if (!compact || nav.searching || nav.query.isNotEmpty()) {
            Field(nav.query, { nav.query = it }, "Search notes and scans", leading = Icons.search, round = true,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp).testTag("search").tourTarget("notes-search").focusRequester(searchFocus))
            LaunchedEffect(nav.searching) { if (nav.searching && compact) runCatching { searchFocus.requestFocus() } }
        }
        if (simple && filter == Filter.All && nav.query.isBlank()) SimpleBackupAsk(state)
        if (filter == Filter.All && nav.query.isBlank()) LaraBanner(state, session)
        // Notebook chips (the concept's `.fchips`). Simple mode has no notebooks.
        if (filter != Filter.Trash && !simple) Row(Modifier.fillMaxWidth().tourTarget("notebook-chips").horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("All", filter == Filter.All) { nav.show(Filter.All) }
            repo.notebookList().filter(state::showsBook).forEach { b -> Chip(b.name, filter == Filter.Book(b.id), color = bookAccent(b)) { nav.show(Filter.Book(b.id)) } }
            Chip("Unsorted", filter == Filter.Unsorted, color = p.muted) { nav.show(Filter.Unsorted) }
            if (compact) Chip("Deleted", false) { nav.show(Filter.Trash) }
        }
        val today = remember { LocalDate.now() }
        // On this day: notes started on today's date in an earlier year.
        if (filter == Filter.All && nav.query.isBlank() && !simple) {
            val past = remember(list, today) {
                repo.pages().filter {
                    val d = Instant.ofEpochMilli(it.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
                    d.year < today.year && d.monthValue == today.monthValue && d.dayOfMonth == today.dayOfMonth
                }.sortedByDescending { it.createdAt }
            }
            past.firstOrNull()?.let { n ->
                val years = today.year - Instant.ofEpochMilli(n.createdAt).atZone(ZoneId.systemDefault()).year
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(p.s1).clickable { editor?.flush(); nav.open(n.id) }
                    .padding(horizontal = 12.dp, vertical = 10.dp).testTag("on-this-day"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.calendar, p.accent, 18.dp); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("On this day, $years year${if (years == 1) "" else "s"} ago", style = Type.small, color = p.muted)
                        Text(n.title.ifBlank { n.plainText().lineSequence().firstOrNull()?.take(60) ?: "Untitled" }.ifBlank { "Untitled" }, style = Type.body, color = p.fg, maxLines = 1)
                    }
                    if (past.size > 1) Text("+${past.size - 1}", style = Type.small, color = p.muted)
                }
            }
        }
        val sortBy = state.securePrefs.sortBy
        val grouped = remember(list, sortBy) { list.groupBy { if (filter == Filter.Trash || nav.query.isNotBlank()) "" else if (sortBy != "edited") (if (it.pinned) "Pinned" else "") else groupOf(it, today) } }
        if (list.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(when {
                nav.query.isNotBlank() -> "Nothing matches “${nav.query}”."
                filter == Filter.Trash -> "Nothing here. Deleted notes stay for 30 days."
                else -> "No notes yet. Tap + to write one."
            }, style = Type.body, color = p.muted)
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 120.dp)) {
            grouped.forEach { (g, notes) ->
                if (g.isNotEmpty()) item(key = "g-$g") { Text(g, style = Type.label.copy(fontSize = Type.small.fontSize), color = p.muted, modifier = Modifier.padding(start = 2.dp, top = 12.dp, bottom = 4.dp)) }
                if (density == ListDensity.BIG) items(notes, key = { it.id }) { n ->
                    NoteMenuArea(n, books, n.isTrashed, onAction) { BigNoteCard(n, if (simple) null else books[n.notebookId], !compact && n.id == nav.selected) { if (compact && !n.isTrashed) peek = n.id else onOpen(n.id) } }
                } else if (density == ListDensity.CARDS) items(notes, key = { it.id }) { n ->
                    NoteMenuArea(n, books, n.isTrashed, onAction) { NoteCard(n, if (simple) null else books[n.notebookId], !compact && n.id == nav.selected) { onOpen(n.id) } }
                } else {
                    item(key = "c-$g") {
                        Group {
                            notes.forEachIndexed { i, n ->
                                androidx.compose.runtime.key(n.id) {
                                    NoteMenuArea(n, books, n.isTrashed, onAction) { NoteRow(n, if (simple) null else books[n.notebookId], !compact && n.id == nav.selected, density == ListDensity.COMFORTABLE) { onOpen(n.id) } }
                                    if (i < notes.size - 1) Hairline()
                                }
                            }
                        }
                    }
                }
            }
            // Simple mode: Recently deleted, quietly at the end of the list.
            if (simple && filter == Filter.All && nav.query.isBlank()) item(key = "simple-trash") {
                Row(Modifier.fillMaxWidth().padding(top = 18.dp).clip(RoundedCornerShape(10.dp)).clickable { nav.show(Filter.Trash) }.padding(horizontal = 8.dp, vertical = 10.dp).testTag("trash"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.trash, p.muted, 16.dp); Spacer(Modifier.width(8.dp)); Text("Recently deleted", style = Type.small, color = p.muted)
                }
            }
        }
    }
    peek?.let { id ->
        val start = list.indexOfFirst { it.id == id }.coerceAtLeast(0)
        NotePeek(list.filter { !it.isTrashed }, start, books, onEdit = { nid -> peek = null; onOpen(nid) }, onClose = { peek = null })
    }
    }
}

/** Short description of what's in a note, for the list ("Checklist 3/5", "Handwritten", "Table · 3 columns"). */
fun describe(n: Note): String {
    val kinds = ArrayList<String>()
    n.checklistProgress()?.let { (d, t) -> kinds += "Checklist $d/$t" }
    n.blocks.filterIsInstance<Block.Drawing>().firstOrNull()?.let { kinds += "Handwritten" }
    n.blocks.filterIsInstance<Block.Table>().firstOrNull()?.let { t -> kinds += "Table · ${t.rows.maxOfOrNull { it.size } ?: 0} columns" }
    n.blocks.filterIsInstance<Block.Image>().let { if (it.isNotEmpty()) kinds += if (it.any { i -> i.text.isNotEmpty() }) "Scanned" else if (it.size == 1) "Photo" else "${it.size} photos" }
    n.blocks.filterIsInstance<Block.Attachment>().let { if (it.isNotEmpty()) kinds += if (it.size == 1) it[0].name else "${it.size} files" }
    return kinds.joinToString(" · ")
}

private fun preview(n: Note): Pair<String, String> {
    // File names are already in the summary ("quote.pdf"), so they aren't repeated in the text.
    val files = n.blocks.filterIsInstance<Block.Attachment>().map { it.name }.toSet()
    val lines = n.plainText().lineSequence().map { it.trim() }.filter { it.isNotEmpty() && it !in files }.toList()
    val title = n.title.ifBlank { lines.firstOrNull()?.take(80) ?: describe(n).ifBlank { "Untitled" } }
    val rest = (if (n.title.isBlank()) lines.drop(1) else lines).joinToString(" · ").take(200)
    return title to rest
}

@Composable
private fun TrailingIcon(n: Note) {
    val p = LocalPalette.current
    val icon = when {
        n.reminder?.done == false -> Icons.bell
        n.blocks.any { it is Block.Drawing } -> Icons.pen
        n.blocks.any { it is Block.Image && it.text.isNotEmpty() } -> Icons.scan
        n.blocks.any { it is Block.Table } -> Icons.table
        n.blocks.any { it is Block.Attachment } -> Icons.attach
        n.pinned -> Icons.pin
        else -> null
    }
    if (icon != null) { Spacer(Modifier.width(8.dp)); Icon(icon, if (icon == Icons.bell && p.touches) p.accent else p.muted, 17.dp) }
}

@Composable
private fun NoteRow(n: Note, book: Notebook?, selected: Boolean, comfortable: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val (title, rest) = remember(n) { preview(n) }
    val kind = remember(n) { describe(n) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).then(if (selected) Modifier.background(if (p.material) p.s2 else p.s1) else Modifier)
        .clickable(onClick = onClick).padding(horizontal = if (selected || p.material) 6.dp else 0.dp, vertical = if (comfortable) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BookMark(book, Modifier.width(3.dp).height(if (comfortable) 52.dp else 36.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.rowTitle, color = p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = p.fg.copy(alpha = 0.78f))) { append(shortTime(n.trashedAt ?: n.updatedAt)) }
                append("  ")
                append(listOf(kind, rest).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "No text" })
            }, style = Type.small, color = p.muted, maxLines = if (comfortable) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
        TrailingIcon(n)
    }
}

/** Big cards (a friend's suggestion): larger, with the title standing out and more of the note showing. */
@Composable
private fun BigNoteCard(n: Note, book: Notebook?, selected: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val (title, rest) = remember(n) { preview(n) }
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.padding(vertical = 5.dp).fillMaxWidth().clip(shape).background(if (selected) p.s2 else p.s1)
        .then(if (!p.material) Modifier.border(1.dp, p.line, shape) else Modifier).clickable(onClick = onClick).padding(16.dp).testTag("big-card")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BookMark(book, Modifier.size(width = 22.dp, height = 4.dp))
            Spacer(Modifier.width(8.dp))
            Text(listOfNotNull(shortTime(n.updatedAt), book?.name, describe(n).takeIf { it.isNotEmpty() }).joinToString(" · "), style = Type.small, color = p.muted, maxLines = 1, modifier = Modifier.weight(1f))
            TrailingIcon(n)
        }
        Text(title, style = Type.title, color = p.fg, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        if (rest.isNotEmpty()) Text(rest, style = Type.body, color = p.fg.copy(alpha = 0.78f), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
    }
}

/** A note popped out to read in full; swipe sideways for the notes beside it, Edit to write in it. */
@Composable
private fun NotePeek(notes: List<Note>, start: Int, books: Map<String, Notebook>, onEdit: (String) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    if (notes.isEmpty()) { onClose(); return }
    LocalPlatform.current.BackHandler(true) { onClose() }
    val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = start.coerceIn(0, notes.size - 1)) { notes.size }
    Box(Modifier.fillMaxSize().background(p.bg.copy(alpha = 0.82f)).clickable(indication = null, interactionSource = null, onClick = onClose).testTag("note-peek")) {
        androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 40.dp), pageSpacing = 10.dp) { i ->
            val n = notes[i]
            val book = books[n.notebookId]
            val shape = RoundedCornerShape(22.dp)
            Column(Modifier.fillMaxSize().clip(shape).background(p.bg).border(1.dp, p.line, shape).clickable(indication = null, interactionSource = null) {}.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BookMark(book, Modifier.size(width = 22.dp, height = 4.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(listOfNotNull(shortTime(n.updatedAt), book?.name).joinToString(" · "), style = Type.small, color = p.muted, modifier = Modifier.weight(1f))
                    Text("${i + 1} of ${notes.size}", style = Type.small, color = p.muted)
                }
                Text(n.title.ifBlank { "Untitled" }, style = Type.title, color = p.fg, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(n.plainText().ifBlank { describe(n).ifBlank { "No text" } }, style = Type.body, color = p.fg)
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Close", onClick = onClose)
                    Spacer(Modifier.weight(1f))
                    Pill("Edit", on = true, icon = Icons.pen) { onEdit(n.id) }
                }
            }
        }
    }
}

/** Cards view: a little page beside each note (the concept's `.nc` with `.thumb`). */
@Composable
private fun NoteCard(n: Note, book: Notebook?, selected: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val (title, rest) = remember(n) { preview(n) }
    val paper = PaperStyles.of(book)
    Row(Modifier.padding(vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (selected) p.s2 else p.s1).clickable(onClick = onClick).padding(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(width = 44.dp, height = 54.dp).clip(RoundedCornerShape(5.dp))) {
            drawSheet(paper, pitch = 7.dp.toPx(), marginX = 9.dp.toPx())
            val ink = PaperStyles.ink(paper, null).copy(alpha = 0.55f)
            for (i in 0 until 4) drawRect(ink, androidx.compose.ui.geometry.Offset(12.dp.toPx(), (10 + i * 8).dp.toPx()), androidx.compose.ui.geometry.Size(size.width * (if (i == 3) 0.35f else 0.6f), 1.6.dp.toPx()))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.rowTitle, color = p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(shortTime(n.updatedAt), book?.name, describe(n).takeIf { it.isNotEmpty() }).joinToString(" · "), style = Type.small, color = p.muted, maxLines = 1)
            if (rest.isNotEmpty()) Text(rest, style = Type.small, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TrailingIcon(n)
    }
}

@Composable
private fun FabPill(modifier: Modifier, onDraw: (() -> Unit)?, onNew: () -> Unit, onScan: (() -> Unit)?, onJot: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(99.dp)
    Row(modifier.shadow(14.dp, shape).clip(shape).background(if (p.material) p.s2 else p.bg)
        .then(if (!p.material) Modifier.border(1.dp, p.line, shape) else Modifier).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (onDraw != null) IconButton(Icons.pen, "New drawing", size = 46.dp, onClick = onDraw)
        Box(Modifier.size(52.dp).tourTarget("new-note").clip(CircleShape).background(if (p.material) p.accent else p.pill).clickable(onClick = onNew)
            .semantics { contentDescription = "New note" }, contentAlignment = Alignment.Center) {
            Icon(Icons.plus, if (p.material) p.onAccent else p.onPill, 26.dp)
        }
        if (onScan != null) IconButton(Icons.scan, "Scan text", size = 46.dp, onClick = onScan)
        if (onJot != null) IconButton(Icons.columns, "Quick jot: write and draw side by side", size = 46.dp, onClick = onJot)
    }
}

/**
 * Tablets and wide windows: the note on the left, its drawing on the right, for jotting things down fast. The divider
 * can be dragged (30–70 %); a pen draws on the right while fingers type and scroll on the left.
 */
@Composable
private fun SplitView(editor: EditorState, left: @Composable () -> Unit) {
    val p = LocalPalette.current
    var frac by remember { mutableStateOf(0.5f) }
    val inkId = editor.inking ?: return
    val block = editor.blocks.firstOrNull { it.id == inkId } as? Block.Drawing
    if (block == null) { LaunchedEffect(Unit) { editor.closeSplit() }; return }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val total = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(frac).fillMaxHeight()) { left() }
            Box(Modifier.width(14.dp).fillMaxHeight().background(p.bg)
                .pointerInput(Unit) { detectHorizontalDragGestures { ch, dx -> ch.consume(); frac = (frac + dx / total).coerceIn(0.3f, 0.7f) } }
                .semantics { contentDescription = "Drag to resize" }, contentAlignment = Alignment.Center) {
                Box(Modifier.width(4.dp).height(44.dp).clip(RoundedCornerShape(2.dp)).background(p.line))
            }
            Box(Modifier.weight(1f - frac).fillMaxHeight()) {
                androidx.compose.runtime.key(inkId) {
                    InkEditor(block, title = "Drawing", onChange = { d -> val i = editor.index(d.id); if (i >= 0) editor.replace(i, d); editor.flush() },
                        onDone = { d -> val i = editor.index(d.id); if (i >= 0) editor.replace(i, d); editor.closeSplit() },
                        onRemove = { editor.split = false; editor.inking = null; editor.remove(inkId); editor.flush() })
                }
            }
        }
    }
}

@Composable
private fun Shelf(repo: NoteRepository, all: Map<String, Note>, onPick: (Filter) -> Unit, onRead: (String) -> Unit, onNew: () -> Unit, onEdit: (Notebook) -> Unit, onBack: () -> Unit,
                  shows: (Notebook) -> Boolean = { true }) {
    val p = LocalPalette.current
    val books = repo.notebookList().filter(shows)
    val counts = remember(all) { all.values.filter { !it.isTrashed && !it.reminderOnly }.groupingBy { it.notebookId }.eachCount() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
        Header("Notebooks", note = "${books.size}", onBack = onBack) { IconButton(Icons.plus, "New notebook", onClick = onNew) }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            books.forEach { b ->
                Column(Modifier.width(100.dp)) {
                    CoverArt(b, Modifier.size(width = 100.dp, height = 134.dp).clickable { onPick(Filter.Book(b.id)) })
                    Spacer(Modifier.height(6.dp))
                    Text(b.name, style = Type.label, color = p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${counts[b.id] ?: 0} notes", style = Type.small, color = p.muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(Icons.bookOpen, "Read ${b.name}", size = 32.dp) { onRead(b.id) }
                        IconButton(Icons.palette, "Edit ${b.name}", size = 32.dp) { onEdit(b) }
                    }
                }
            }
            Column(Modifier.width(100.dp).clickable(onClick = onNew)) {
                Box(Modifier.size(width = 100.dp, height = 134.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, p.line, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.plus, p.muted, 26.dp)
                }
                Spacer(Modifier.height(6.dp)); Text("New notebook", style = Type.label, color = p.muted)
            }
        }
        SectionLabel("More")
        Group {
            SettingRow("Unsorted", detail = "${counts[null] ?: 0} notes not in a notebook", onClick = { onPick(Filter.Unsorted) }) { Icon(Icons.chevronRight, p.muted) }
            Hairline()
            SettingRow("Recently deleted", detail = "Kept for 30 days, then removed", onClick = { onPick(Filter.Trash) }) { Icon(Icons.chevronRight, p.muted) }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun TrashPreview(n: Note, onBack: (() -> Unit)?, onRestore: () -> Unit, onPurge: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            onBack?.let { IconButton(Icons.back, "Back", onClick = it) }
            Spacer(Modifier.weight(1f))
            Pill("Restore", on = true, onClick = onRestore)
            Pill("Delete forever", danger = true, onClick = onPurge)
        }
        Spacer(Modifier.height(16.dp))
        Text(n.title.ifBlank { "Untitled" }, style = Type.title, color = p.muted)
        Text("Deleted ${fullTime(n.trashedAt ?: 0)} · removed for good after 30 days", style = Type.small, color = p.muted)
        Spacer(Modifier.height(12.dp))
        Text(n.plainText().take(4000), style = Type.body, color = p.muted)
    }
}

@Composable
private fun Empty(text: String) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, style = Type.body, color = p.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

@Composable
fun Toast(text: String, modifier: Modifier = Modifier, action: Pair<String, () -> Unit>? = null) {
    val p = LocalPalette.current
    Row(modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp).widthIn(max = 560.dp).shadow(12.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
        .background(p.pill).padding(start = 18.dp, end = if (action != null) 8.dp else 18.dp, top = if (action != null) 6.dp else 12.dp, bottom = if (action != null) 6.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Type.label, color = p.onPill)
        action?.let { (label, f) ->
            Spacer(Modifier.width(12.dp))
            Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = f).padding(horizontal = 10.dp, vertical = 6.dp)) { Text(label, style = Type.label, color = p.accentOnPill) }
        }
    }
}

/** What the right-click menu on a note can do. */
sealed interface NoteAction {
    data object Delete : NoteAction
    data object Pin : NoteAction
    data object Window : NoteAction
    data object Share : NoteAction
    data class Move(val book: String?) : NoteAction
}

/**
 * Right-click (or a mouse's secondary button on a tablet) on a note in the list: Delete (to Recently deleted, with
 * Undo), Pin, Move to a notebook, Share, Open in its own window.
 */
@Composable
private fun NoteMenuArea(n: Note, books: Map<String, Notebook>, trashed: Boolean, onAction: (Note, NoteAction) -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    var open by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(androidx.compose.ui.unit.DpOffset.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box(Modifier.pointerInput(n.id, trashed) {
        if (trashed) return@pointerInput
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Press && e.buttons.isSecondaryPressed) {
                    val pos = e.changes.first().position
                    at = with(density) { androidx.compose.ui.unit.DpOffset(pos.x.toDp(), pos.y.toDp() - size.height.toDp()) }
                    e.changes.forEach { it.consume() }
                    moving = false; open = true
                }
            }
        }
    }.testTag("note-menu-area")) {
        content()
        androidx.compose.material3.DropdownMenu(open, { open = false }, offset = at, containerColor = p.s1) {
            if (!moving) {
                androidx.compose.material3.DropdownMenuItem(text = { Text(if (n.pinned) "Unpin" else "Pin", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.pin, p.muted, 18.dp) },
                    onClick = { open = false; onAction(n, NoteAction.Pin) })
                if (!LocalSimple.current) androidx.compose.material3.DropdownMenuItem(text = { Text("Move to notebook…", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.book, p.muted, 18.dp) },
                    onClick = { moving = true })
                androidx.compose.material3.DropdownMenuItem(text = { Text("Share…", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.share, p.muted, 18.dp) },
                    onClick = { open = false; onAction(n, NoteAction.Share) }, modifier = Modifier.testTag("note-menu-share"))
                if (platform.hasWindows) androidx.compose.material3.DropdownMenuItem(text = { Text("Open in its own window", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.layout, p.muted, 18.dp) },
                    onClick = { open = false; onAction(n, NoteAction.Window) })
                androidx.compose.material3.DropdownMenuItem(text = { Text("Delete", color = p.danger, style = Type.body) }, leadingIcon = { Icon(Icons.trash, p.danger, 18.dp) },
                    onClick = { open = false; onAction(n, NoteAction.Delete) })
            } else {
                (listOf<Notebook?>(null) + books.values.sortedBy { it.order }).forEach { b ->
                    androidx.compose.material3.DropdownMenuItem(text = { Text(b?.name ?: "Unsorted", color = if (b?.id == n.notebookId) p.accent else p.fg, style = Type.body) },
                        leadingIcon = { BookMark(b, Modifier.size(width = 3.dp, height = 14.dp)) },
                        onClick = { open = false; onAction(n, NoteAction.Move(b?.id)) })
                }
            }
        }
    }
}

@Composable
private fun IntegrityBanner(session: Library.Session) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val ev = session.integrityEvents
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp).border(1.dp, p.warn, RoundedCornerShape(10.dp)).padding(12.dp)) {
        Text("Some of Write's files were changed outside the app", style = Type.label, color = p.warn)
        Text("${ev.size} problem" + (if (ev.size == 1) "" else "s") + " found when unlocking. Your other notes are fine.", style = Type.small, color = p.fg)
        if (open) ev.take(20).forEach { e ->
            Text("· " + when (e.kind) {
                "Missing" -> "A ${e.collection.trimEnd('s')} file is missing"
                "RolledBack" -> "A ${e.collection.trimEnd('s')} was replaced with an older copy"
                "Unreadable" -> "A file couldn't be decrypted (damaged or not from this library)"
                "Resurrected" -> "A deleted ${e.collection.trimEnd('s')} was put back; it was ignored"
                else -> "An unexpected file was found"
            } + " · ${fullTime(e.at)}", style = Type.small, color = p.muted)
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(if (open) "Hide details" else "Details") { open = !open }
            Pill("Dismiss") { session.dismissIntegrityEvents() }
        }
    }
}

private sealed interface NotesDialog {
    data class Purge(val note: Note) : NotesDialog
    data object EmptyTrash : NotesDialog
}

@Composable
private fun DialogHost(d: NotesDialog, repo: NoteRepository, close: () -> Unit, onDone: (String?) -> Unit) {
    val p = LocalPalette.current
    ModalCard(onDismiss = close) {
        when (d) {
            is NotesDialog.Purge -> {
                Text("Delete forever?", style = Type.h2, color = p.fg)
                Text("“${d.note.title.ifBlank { "Untitled" }}” will be permanently deleted from this device. This can't be undone.", style = Type.body, color = p.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Cancel", onClick = close)
                    Pill("Delete forever", danger = true) { repo.purge(d.note.id); onDone("Deleted.") }
                }
            }
            NotesDialog.EmptyTrash -> {
                val n = repo.trash().size
                Text("Empty Recently deleted?", style = Type.h2, color = p.fg)
                Text("$n note" + (if (n == 1) "" else "s") + " will be permanently deleted. This can't be undone.", style = Type.body, color = p.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Cancel", onClick = close)
                    Pill("Delete all", danger = true) { repo.trash().forEach { repo.purge(it.id) }; onDone("Deleted.") }
                }
            }
        }
    }
}
