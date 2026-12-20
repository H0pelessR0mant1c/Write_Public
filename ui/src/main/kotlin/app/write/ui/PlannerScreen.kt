package app.write.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.write.core.Library
import app.write.core.crypto.Rng
import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.PlannerSetup
import app.write.core.model.Reminder
import app.write.core.model.Tracker
import app.write.core.model.TrackerCatalogue
import app.write.core.model.TrackerKind
import app.write.core.notes.Planner
import app.write.core.notes.QuickReminder
import app.write.core.notes.Sides
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

enum class PlanView(val label: String) { DAY("Day"), WEEK("Week"), MONTH("Month"), YEAR("Year") }

/** Moods, 1 (awful) to 5 (great), with their colours (also the year view's squares). */
val Moods = listOf("Awful" to Color(0xFFC2564B), "Low" to Color(0xFFD98A4E), "Okay" to Color(0xFFD9B77E), "Good" to Color(0xFF7DB86B), "Great" to Color(0xFF3FA37C))

private fun moodOf(n: Note?): Int? = n?.day?.values?.get("mood")?.toIntOrNull()?.takeIf { it in 1..5 }

/** Water containers: name, millilitres, and the outline drawn on a 24 × 35 grid. */
private val Vessels = mapOf(
    "glass" to Triple("Glass", 250, "M4 4 L20 4 L18.2 31 Q18 33 16 33 L8 33 Q6 33 5.8 31 Z"),
    "bottle" to Triple("Bottle", 500, "M8.5 7 h7 v2.2 q4.5 1.8 4.5 6.3 v15.5 q0 2 -2 2 h-12 q-2 0 -2 -2 v-15.5 q0 -4.5 4.5 -6.3 Z"),
    "tumbler" to Triple("Tumbler", 1200, "M4.5 9 L17.5 9 L16 32 Q15.9 33.4 14.5 33.4 L7.5 33.4 Q6.1 33.4 6 32 Z"),
    "mug" to Triple("Mug", 350, "M3 9 h15 v19 q0 5 -5 5 h-5 q-5 0 -5 -5 Z"),
)

/**
 * The planner (1.6.4): day, week, month and year. Each day is a page in the Planner notebook; the field at the bottom
 * adds a to-do, an event (also a reminder, so it alerts) or a note to the day you're looking at.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlannerScreen(state: AppState, session: Library.Session, compact: Boolean, onOpenNote: (String) -> Unit) {
    val p = LocalPalette.current
    val repo = session.notes
    val all by repo.notes.collectAsState()
    val books by repo.notebooks.collectAsState()
    val planner = remember(session) { Planner(repo) }
    val prefs = state.securePrefs
    val simple = LocalSimple.current
    // Simple mode: one planner (no work/personal split), Today and Week, mood and water.
    val side = if (simple) "" else prefs.currentSide
    val book = remember(books, side) { planner.book(side) }
    // The planner notebook is made the first time the planner opens (one per side when work and personal are apart),
    // and two pages made for one day on two devices are merged.
    LaunchedEffect(book?.id, side) { if (book == null) planner.ensureBook(side) else planner.pages(book.id) }
    if (book == null) return
    val setup = book.planner ?: PlannerSetup()
    val pages = remember(all, book.id) { Planner.pagesOf(all.values, book.id) }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    var view by remember { mutableStateOf(PlanView.DAY) }
    var date by remember { mutableStateOf(today) }
    var catalogue by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var editingTracker by remember { mutableStateOf<Tracker?>(null) }
    var settingsFor by remember { mutableStateOf<String?>(null) }
    var arranging by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<ReminderTarget?>(null) }

    fun open(d: LocalDate) { date = d; view = PlanView.DAY }

    androidx.compose.runtime.CompositionLocalProvider(LocalTrackerEdit provides { t: Tracker -> editingTracker = t }, LocalTrackerSettings provides { t: Tracker -> settingsFor = t.id }) {
    Column(Modifier.fillMaxSize().testTag("planner")) {
        Header("Planner", Modifier.padding(horizontal = 16.dp), note = when (view) {
            PlanView.DAY -> null
            PlanView.WEEK, PlanView.MONTH -> date.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK))
            PlanView.YEAR -> date.year.toString()
        }) {
            if (!simple) IconButton(Icons.scan, "Scan a receipt, bill or list", modifier = Modifier.testTag("plan-scan-open").tourTarget("plan-scan-open")) { scanning = true }
            IconButton(Icons.share, "Share this page", modifier = Modifier.testTag("plan-share")) { view = PlanView.DAY; sharing = true }
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            if (prefs.split && !simple) SideSwitch(state)
            Segmented((if (simple) listOf(PlanView.DAY, PlanView.WEEK) else PlanView.entries).map { it to if (simple && it == PlanView.DAY) "Today" else it.label }, view, Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("plan-views").tourTarget("plan-views"), fill = true) { view = it }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                when (view) {
                    PlanView.DAY -> DayView(state, planner, book.id, setup, pages, all.values, books, date, today, side,
                        onDate = { date = it }, onTrackers = { catalogue = true }, onEvent = { sheet = ReminderTarget.Edit(it) }, onOpenNote = onOpenNote,
                        onMonth = { view = PlanView.MONTH }, onArrange = { arranging = true })
                    PlanView.WEEK -> WeekView(pages, all.values, books, date, today, side, setup, onDate = { date = it }, onOpen = ::open)
                    PlanView.MONTH -> MonthView(pages, setup, date, today, onDate = { date = it }, onOpen = ::open)
                    PlanView.YEAR -> YearView(pages, date, today, onDate = { date = it }, onOpen = ::open)
                }
            }
        }
        AddBar(state, repo, planner, book.id, if (view == PlanView.DAY) date else today, side)
    }
    }
    editingTracker?.let { t ->
        val d = if (view == PlanView.DAY) date else today
        ValueDialog(t, pages[d]?.day?.values?.get(t.id).orEmpty(), setup.currency, onDismiss = { editingTracker = null }) { text, amount ->
            editingTracker = null
            if (t.kind == TrackerKind.MONEY) { if (amount != null) planner.addMoney(book.id, d, t.id, text, amount) }
            else planner.setValue(book.id, d, t.id, text.trim().ifEmpty { null })
        }
    }
    if (arranging) ArrangeSheet(setup, onSave = { planner.saveSetup(book.id, it) }, onClose = { arranging = false })
    settingsFor?.let { id -> setup.trackers.firstOrNull { it.id == id }?.let { t ->
        TrackerSettingsSheet(t, setup, onSave = { planner.saveSetup(book.id, it) }, onClose = { settingsFor = null })
    } }
    if (catalogue) TrackerCatalogueSheet(setup, side, onSave = { planner.saveSetup(book.id, it) }, onClose = { catalogue = false })
    if (scanning) PlannerScanSheet(state, planner, book.id, if (view == PlanView.DAY) date else today, setup, if (prefs.split) prefs.side else "", onClose = { scanning = false })
    if (sharing) ShareSheet("Share ${date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK))}", "Write planner $date",
        build = { withPrivate -> dayLines(pages[date], pages, scheduleOn(all.values, books, date, side), date, setup, withPrivate, side) },
        hasPrivate = setup.trackers.any { it.private }, onClose = { sharing = false }, startPaper = sharePaperFor(book))
    sheet?.let { t -> ReminderSheet(state, repo, t, onClose = { r -> sheet = null; if (r != null && r.startsWith("open:")) onOpenNote(r.removePrefix("open:")) }) }
}

/** Work and personal, when kept apart: which side you're looking at. */
@Composable
fun SideSwitch(state: AppState, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val prefs = state.securePrefs
    Row(modifier.padding(bottom = 8.dp).testTag("side-switch"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Sides.PERSONAL to "Personal", Sides.WORK to "Work").forEach { (k, label) ->
            Chip(label, on = prefs.side == k, color = KindColours[k]) { state.updateSecure { it.copy(side = k) } }
        }
        if (prefs.side == Sides.WORK && prefs.quietWork) Text("Quiet outside " + prefs.workHours.label(), style = Type.small, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun dayRange(d: LocalDate, zone: ZoneId) = d.atStartOfDay(zone).toInstant().toEpochMilli() until d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

/** Reminders and events due on [d], on the side you're on. */
internal fun scheduleOn(notes: Collection<Note>, books: Map<String, app.write.core.model.Notebook>, d: LocalDate, side: String): List<Note> {
    val r = dayRange(d, ZoneId.systemDefault())
    return notes.filter { n -> !n.isTrashed && n.reminder?.let { !it.untimed && it.dueAt in r } == true && (side.isEmpty() || Sides.shows(Sides.of(n, books), side)) }
        .sortedBy { it.reminder!!.dueAt }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.s1).padding(horizontal = 14.dp, vertical = 10.dp), content = content)
}

@Composable
private fun Arrows(title: String, onPrev: () -> Unit, onNext: () -> Unit, what: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.chevronLeft, "Previous $what", size = 34.dp, onClick = onPrev)
        Text(title, style = Type.h2, color = p.fg, modifier = Modifier.weight(1f).testTag("plan-title"), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        IconButton(Icons.chevronRight, "Next $what", size = 34.dp, onClick = onNext)
    }
}

// ---------------------------------------------------------------- day

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayView(state: AppState, planner: Planner, bookId: String, setup: PlannerSetup, pages: Map<LocalDate, Note>, notes: Collection<Note>,
                    books: Map<String, app.write.core.model.Notebook>, date: LocalDate, today: LocalDate, side: String,
                    onDate: (LocalDate) -> Unit, onTrackers: () -> Unit, onEvent: (String) -> Unit, onOpenNote: (String) -> Unit, onMonth: () -> Unit,
                    onArrange: () -> Unit = {}) {
    val p = LocalPalette.current
    val page = pages[date]
    Arrows(date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)), { onDate(date.minusDays(1)) }, { onDate(date.plusDays(1)) }, "day")
    Text(when { date == today -> "Today"; date.isBefore(today) -> "Looking back"; else -> "Coming up" } + (if (date != today) "  ·  " else ""),
        style = Type.small, color = p.muted, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (date != today) Text("Back to today", style = Type.small, color = p.accent, modifier = Modifier.fillMaxWidth().clickable { onDate(today) }.padding(bottom = 2.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center)

    val allTodos = page?.blocks?.filterIsInstance<Block.Check>().orEmpty()
    val simple = LocalSimple.current
    val top = if (simple) emptyList() else Planner.topOf(page)
    // Simple mode: two fixed trackers, mood and water (the ones you have, or new ones; values keep their ids).
    val shownTrackers = if (!simple) setup.trackers else listOf(TrackerKind.MOOD, TrackerKind.WATER).mapNotNull { k ->
        setup.trackers.firstOrNull { it.kind == k } ?: TrackerCatalogue.groups.flatMap { it.second }.firstOrNull { it.kind == k }
    }
    // A change made here (the water container, say) is merged into the full list, so no other tracker is lost.
    val saveSetup: (PlannerSetup) -> Unit = { upd ->
        planner.saveSetup(bookId, upd.copy(trackers = setup.trackers.map { t -> upd.trackers.firstOrNull { it.id == t.id } ?: t } +
            upd.trackers.filter { u -> setup.trackers.none { it.id == u.id } }))
    }
    // The sections in the order you chose, without the ones you've hidden (Arrange, below); Simple mode's are fixed.
    for (section in if (simple) listOf("schedule", "todos", "notes", "trackers") else setup.shownSections()) when (section) {
        "schedule" -> {
        SectionLabel("Schedule · reminders and events")
        val sched = scheduleOn(notes, books, date, side)
        Card(Modifier.testTag("schedule")) {
            if (sched.isEmpty()) Text("Nothing planned. Add an event below, like “lunch with Ana 1pm”.", style = Type.small, color = p.muted, modifier = Modifier.padding(vertical = 4.dp))
            sched.forEach { n ->
                val r = n.reminder!!
                // The colour of the notebook it's attached to, or else the accent colour.
                val colour = books[n.notebookId]?.let { bookAccent(it) } ?: p.accent
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onEvent(n.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (r.allDay) "All day" else Instant.ofEpochMilli(r.dueAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")),
                        style = Type.small, color = p.muted, modifier = Modifier.width(52.dp))
                    val nb = books[n.notebookId]
                    // An abstract (ink pour) notebook shows a strip of its own pour, not just one colour.
                    if (nb?.cover == "abstract") Canvas(Modifier.size(width = 4.dp, height = 30.dp).clip(RoundedCornerShape(2.dp)).testTag("schedule-pour")) { pourSlice(nb) }
                    else Box(Modifier.size(width = 3.dp, height = 30.dp).clip(RoundedCornerShape(2.dp)).background(PaperStyles.readable(colour, p.s1, 3f)))
                    Spacer(Modifier.width(10.dp))
                    if (r.icon.isNotEmpty()) { ReminderIcon(r.icon, p.muted, 18.dp); Spacer(Modifier.width(8.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text(n.title.ifBlank { "Untitled" }, style = Type.body, color = if (r.done) p.muted else p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textDecoration = if (r.done) TextDecoration.LineThrough else null)
                        Text(listOfNotNull(r.kind.takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase() } ?: "Reminder",
                            r.alerts.filter { it > 0 }.minOrNull()?.let { "alert ${alertShort(it)} before" }).joinToString(" · "), style = Type.small, color = p.muted)
                    }
                }
            }
        }
        }
        "top" -> {
        if (top.isNotEmpty()) {
            SectionLabel("Top three")
            Card(Modifier.testTag("top-three")) {
                top.mapNotNull { id -> allTodos.firstOrNull { it.id == id } }.forEach { t -> TodoRow(planner, bookId, page!!, t, date, today, starred = true) }
            }
        }
        }
        "todos" -> {
        SectionLabel("To-dos")
        val todos = allTodos.filter { it.id !in top }
        Card(Modifier.testTag("day-todos")) {
            if (todos.isEmpty()) Text(if (top.isEmpty()) "No to-dos yet." else "Nothing else.", style = Type.small, color = p.muted, modifier = Modifier.padding(vertical = 4.dp))
            todos.forEach { t -> TodoRow(planner, bookId, page!!, t, date, today, starred = false) }
            if (top.isEmpty() && todos.size > 1) Text("Tap ☆ to make one of today's top three.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 2.dp))
        }
        }
        "notes" -> {
        val written = page?.blocks?.filter { it !is Block.Check }.orEmpty()
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Notes", Modifier.weight(1f))
            Text(if (page == null) "Write on this page" else "Open the page", style = Type.small, color = p.accent,
                modifier = Modifier.padding(top = 10.dp).clip(RoundedCornerShape(99.dp)).clickable { onOpenNote(page?.id ?: planner.ensurePage(bookId, date).id) }
                    .padding(horizontal = 8.dp, vertical = 4.dp).testTag("open-day-page"))
        }
        Card {
            val text = written.joinToString("\n") { b -> when (b) { is Block.Paragraph -> b.text; is Block.Drawing -> b.text.ifBlank { "(Handwriting)" }; is Block.Image -> b.caption.ifBlank { "(Picture)" }; else -> "" } }.trim()
            Text(text.ifEmpty { "Nothing written. Add a note below, or open the page to write or draw on it." }, style = if (text.isEmpty()) Type.small else Type.body,
                color = if (text.isEmpty()) p.muted else p.fg, modifier = Modifier.padding(vertical = 4.dp))
        }
        }
        "trackers" -> {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Trackers", Modifier.weight(1f))
            if (!simple) Text("Edit trackers", style = Type.small, color = p.accent, modifier = Modifier.padding(top = 10.dp).clip(RoundedCornerShape(99.dp)).clickable(onClick = onTrackers)
                .padding(horizontal = 8.dp, vertical = 4.dp).testTag("edit-trackers").tourTarget("edit-trackers"))
        }
        if (shownTrackers.isEmpty()) Text("No trackers. Pick some with Edit trackers: mood, water, sleep, spending and more.", style = Type.small, color = p.muted)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val full = maxWidth
            val cols = if (full > 560.dp) 3 else 2
            val w = (full - 10.dp * (cols - 1)) / cols
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                shownTrackers.forEach { t ->
                    val wide = t.kind == TrackerKind.TEXT || t.kind == TrackerKind.MONEY || t.kind == TrackerKind.WATER
                    Box(Modifier.width(if (wide) full else w)) { TrackerTile(planner, bookId, setup.copy(trackers = shownTrackers), pages, t, date, onSetup = saveSetup) }
                }
            }
        }
        }
    }
    if (!simple) Text("Arrange this page", style = Type.small, color = p.accent, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
        .clickable(onClick = onArrange).padding(vertical = 6.dp).testTag("arrange"), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

@Composable
private fun TodoRow(planner: Planner, bookId: String, page: Note, t: Block.Check, date: LocalDate, today: LocalDate, starred: Boolean) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { planner.toggle(page.id, t.id) }.padding(vertical = 4.dp).testTag("day-todo"),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(t.done, t.text) { planner.toggle(page.id, t.id) }
        Spacer(Modifier.width(10.dp))
        Text(t.text, style = Type.body, color = if (t.done) p.muted else p.fg, modifier = Modifier.weight(1f),
            textDecoration = when { t.done -> TextDecoration.LineThrough; t.spans.any { it.style == app.write.core.model.SpanStyle.UNDERLINE } -> TextDecoration.Underline; else -> null })
        if (!t.done && !date.isAfter(today)) Text("→ tomorrow", style = Type.small, color = p.muted,
            modifier = Modifier.clip(RoundedCornerShape(99.dp)).clickable { planner.moveToNextDay(bookId, date, t.id) }.padding(horizontal = 8.dp, vertical = 4.dp).testTag("to-tomorrow"))
        Text(if (starred) "★" else "☆", style = Type.body, color = if (starred) p.accent else p.muted,
            modifier = Modifier.clip(RoundedCornerShape(99.dp)).clickable { planner.toggleTop(bookId, date, t.id) }.padding(horizontal = 8.dp, vertical = 2.dp).testTag("star"))
    }
}

private fun alertShort(min: Int) = when { min % 1440 == 0 -> "${min / 1440} d"; min % 60 == 0 -> "${min / 60} h"; else -> "$min min" }

// ---------------------------------------------------------------- trackers

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackerTile(planner: Planner, bookId: String, setup: PlannerSetup, pages: Map<LocalDate, Note>, t: Tracker, date: LocalDate, onSetup: (PlannerSetup) -> Unit) {
    val p = LocalPalette.current
    val day = pages[date]?.day
    val v = day?.values?.get(t.id).orEmpty()
    val edit = LocalTrackerEdit.current
    val settings = LocalTrackerSettings.current
    fun set(x: String?) = planner.setValue(bookId, date, t.id, x)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.s1).padding(12.dp).testTag("tracker-${t.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t.name, style = Type.label, color = p.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (t.kind in setOf(TrackerKind.WATER, TrackerKind.MONEY, TrackerKind.CHECKS, TrackerKind.NUMBER, TrackerKind.HOURS, TrackerKind.MINUTES))
                if (!LocalSimple.current) IconButton(Icons.gear, "${t.name}: limits", size = 26.dp, modifier = Modifier.testTag("tracker-settings-${t.id}")) { settings(t) }
            if (t.private) Text("Private", style = Type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = p.accent,
                modifier = Modifier.background(p.accent.copy(alpha = 0.14f), RoundedCornerShape(99.dp)).padding(horizontal = 7.dp, vertical = 1.dp))
        }
        Spacer(Modifier.height(6.dp))
        fun num() = v.toDoubleOrNull() ?: 0.0
        fun fmt(x: Double) = if (x == Math.floor(x)) x.toLong().toString() else "%.2f".format(x).trimEnd('0').trimEnd('.')
        when (t.kind) {
            TrackerKind.MOOD -> {
                val m = v.toIntOrNull()
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Moods.forEachIndexed { i, (name, c) ->
                        Box(Modifier.size(24.dp).clip(CircleShape).background(c.copy(alpha = if (m == i + 1) 1f else 0.35f))
                            .then(if (m == i + 1) Modifier.border(2.dp, p.fg, CircleShape) else Modifier)
                            .clickable { set(if (m == i + 1) null else "${i + 1}") }.semantics { contentDescription = name }.testTag("mood-${i + 1}"))
                    }
                }
                Text(m?.let { Moods[it - 1].first } ?: "How was it?", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
            }
            TrackerKind.WATER -> {
                val ml = v.toIntOrNull() ?: 0
                val (vname, size, _) = Vessels[setup.vessel] ?: Vessels.getValue("glass")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmt(ml / 1000.0), style = Type.h2, color = p.fg)
                    Text(" of ${fmt(setup.waterGoal / 1000.0)} L", style = Type.small, color = p.muted, modifier = Modifier.weight(1f))
                    Text("$vname ▾", style = Type.small, color = p.fg, modifier = Modifier.clip(RoundedCornerShape(99.dp)).border(1.dp, p.line, RoundedCornerShape(99.dp))
                        .clickable { val k = Vessels.keys.toList(); onSetup(setup.copy(vessel = k[(k.indexOf(setup.vessel) + 1) % k.size])) }.padding(horizontal = 8.dp, vertical = 2.dp).testTag("vessel"))
                }
                val count = ((setup.waterGoal + size - 1) / size).coerceIn(1, 12)
                Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in 0 until count) {
                        val frac = ((ml - i * size).toFloat() / size).coerceIn(0f, 1f)
                        Vessel(setup.vessel, frac, Modifier.size(width = 26.dp, height = 38.dp).clip(RoundedCornerShape(4.dp)).clickable {
                            val full = minOf(maxOf(setup.waterGoal, count * size), (i + 1) * size)
                            set((if (ml >= full) i * size else full).takeIf { it > 0 }?.toString())
                        }.semantics { contentDescription = "$vname ${i + 1}" }.testTag("water-$i"))
                    }
                }
            }
            TrackerKind.NUMBER, TrackerKind.HOURS, TrackerKind.MINUTES, TrackerKind.SCALE -> {
                val step = when (t.kind) { TrackerKind.HOURS -> 0.25; TrackerKind.MINUTES -> 5.0; TrackerKind.SCALE -> 1.0; else -> if (t.unit == "steps") 500.0 else if (t.unit == "kg") 0.1 else 1.0 }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(when {
                        v.isEmpty() -> "–"
                        t.kind == TrackerKind.HOURS -> "${num().toInt()} h ${"%02d".format(Math.round((num() % 1) * 60))}"
                        else -> fmt(num())
                    }, style = Type.h2, color = p.fg, modifier = Modifier.clickable { edit(t) })
                    val unit = when (t.kind) { TrackerKind.MINUTES -> " min"; TrackerKind.SCALE -> " / 5"; TrackerKind.NUMBER -> if (t.unit.isNotEmpty()) " ${t.unit}" else ""; else -> "" }
                    Text(unit, style = Type.small, color = p.muted, modifier = Modifier.padding(bottom = 3.dp))
                }
                // A goal to reach, a limit to keep under: over the limit shows in the warning colour.
                if (t.goal > 0 || t.limit > 0) Text(listOfNotNull(t.goal.takeIf { it > 0 }?.let { "goal ${fmt(it)}" }, t.limit.takeIf { it > 0 }?.let { "limit ${fmt(it)}" }).joinToString(" · "),
                    style = Type.small, color = if (t.limit > 0 && num() > t.limit) p.warn else if (t.goal > 0 && num() >= t.goal) p.ok else p.muted)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(Icons.minus, "Less", size = 30.dp, filled = true) { val x = (num() - step).coerceAtLeast(0.0); set(if (x == 0.0) null else fmt(x)) }
                    IconButton(Icons.plus, "More", size = 30.dp, filled = true) { val x = num() + step; set(fmt(if (t.kind == TrackerKind.SCALE) x.coerceAtMost(5.0) else x)) }
                }
            }
            TrackerKind.YESNO -> {
                val on = v == "1"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(on, t.name) { set(if (it) "1" else null) }
                    Spacer(Modifier.width(8.dp))
                    Text(if (on) "Yes" else "Not yet", style = Type.body, color = p.fg)
                }
                val streak = Planner.streak(pages, t.id, date)
                if (streak > 0) Text("$streak ${if (streak == 1) "day" else "days"} in a row", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 4.dp))
            }
            TrackerKind.TEXT -> Text(v.ifEmpty { "Tap to write" }, style = if (v.isEmpty()) Type.small else Type.body, color = if (v.isEmpty()) p.muted else p.fg,
                modifier = Modifier.fillMaxWidth().clickable { edit(t) }.padding(vertical = 2.dp))
            TrackerKind.MONEY -> {
                val entries = day?.money?.filter { it.tracker == t.id }.orEmpty()
                Text(Planner.money(entries.sumOf { it.cents }, setup.currency), style = Type.h2, color = p.fg)
                if (t.limit > 0) {
                    // What's left of the budget for the day, week (from Monday) or month so far.
                    val period = t.unit.ifEmpty { "month" }
                    val from = when (period) { "day" -> date; "week" -> Planner.weekStart(date); else -> date.withDayOfMonth(1) }
                    var spent = 0L; var d = from
                    while (!d.isAfter(date)) { spent += Planner.moneyTotal(pages[d], t.id); d = d.plusDays(1) }
                    val left = Math.round(t.limit * 100) - spent
                    val word = when (period) { "day" -> "today"; "week" -> "this week"; else -> "this month" }
                    Text(if (left >= 0) "${Planner.money(left, setup.currency)} left $word" else "${Planner.money(-left, setup.currency)} over $word",
                        style = Type.small, color = if (left >= 0) p.muted else p.warn, modifier = Modifier.testTag("budget-left"))
                }
                entries.forEach { e ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.what.ifBlank { "Amount" } + (if (e.category.isNotEmpty()) " · ${e.category}" else "") + (if (e.scanned) " (scanned)" else ""), style = Type.small, color = p.fg, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Planner.money(e.cents, setup.currency), style = Type.small, color = p.muted)
                        IconButton(Icons.close, "Remove ${e.what}", size = 26.dp) { planner.removeMoney(bookId, date, e.id) }
                    }
                }
                Text("+ Add an amount", style = Type.small, color = p.accent, modifier = Modifier.padding(top = 4.dp).clickable { edit(t) }.testTag("add-money"))
            }
            TrackerKind.CHECKS -> {
                val done = v.split(',').mapNotNull { it.toIntOrNull() }.toSet()
                t.options.forEachIndexed { i, o ->
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(i in done, o) { on -> set((if (on) done + i else done - i).sorted().joinToString(",").ifEmpty { null }) }
                        Spacer(Modifier.width(8.dp)); Text(o, style = Type.small, color = p.fg, modifier = Modifier.weight(1f, fill = false))
                        t.times.getOrNull(i)?.takeIf { it.isNotBlank() }?.let { Text("  $it", style = Type.small, color = p.muted) }
                    }
                }
            }
            TrackerKind.CHIPS -> FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                t.options.forEach { o -> Text(o, style = Type.small, color = if (v == o) p.onPill else p.fg,
                    modifier = Modifier.clip(RoundedCornerShape(99.dp)).then(if (v == o) Modifier.background(p.pill) else Modifier.border(1.dp, p.line, RoundedCornerShape(99.dp)))
                        .clickable { set(if (v == o) null else o) }.padding(horizontal = 8.dp, vertical = 3.dp)) }
            }
            TrackerKind.CYCLE -> {
                val n = Planner.cycleDay(pages, t.id, date)
                Text(n?.let { "Day $it" } ?: "Not recorded", style = Type.h2, color = p.fg)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Checkbox(v == "1", "Period today") { set(if (it) "1" else null) }
                    Spacer(Modifier.width(8.dp)); Text("Period today", style = Type.small, color = p.fg)
                }
            }
        }
    }
}

/** Opens a tracker's own limits (goal, limit, budget, doses). */
private val LocalTrackerSettings = androidx.compose.runtime.staticCompositionLocalOf<(Tracker) -> Unit> { {} }

/** Opens the box for typing a tracker's value, over the whole screen (not inside the scrolling list). */
private val LocalTrackerEdit = androidx.compose.runtime.staticCompositionLocalOf<(Tracker) -> Unit> { {} }

/** Typing a tracker's value: a number, a line of text, or an amount with what it was for. */
@Composable
private fun ValueDialog(t: Tracker, current: String, currency: String, onDismiss: () -> Unit, onSet: (String, Long?) -> Unit) {
    val p = LocalPalette.current
    var text by remember { mutableStateOf(if (t.kind == TrackerKind.MONEY) "" else current) }
    var amount by remember { mutableStateOf("") }
    ModalCard(onDismiss) {
        Text(t.name, style = Type.h2, color = p.fg)
        if (t.kind == TrackerKind.MONEY) {
            Field(text, { text = it.take(80) }, "What for (e.g. Groceries)", modifier = Modifier.testTag("money-what"))
            Field(amount, { amount = it.take(12) }, "Amount ($currency)", modifier = Modifier.testTag("money-amount"))
            val cents = Planner.parseMoney(amount)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Add", enabled = cents != null, modifier = Modifier.testTag("money-add")) { onSet(text, cents) }
                SecondaryButton("Cancel", onClick = onDismiss)
            }
        } else {
            val number = t.kind != TrackerKind.TEXT
            Field(text, { text = if (number) it.filter { c -> c.isDigit() || c == '.' || c == ',' }.replace(',', '.').take(12) else it.take(2000) },
                if (number) "Number" else "Write it down", singleLine = number, modifier = Modifier.testTag("tracker-value"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Save", modifier = Modifier.testTag("tracker-save")) { onSet(text, null) }
                SecondaryButton("Cancel", onClick = onDismiss)
            }
        }
    }
}

/** A water container, filled to [frac]. */
@Composable
private fun Vessel(kind: String, frac: Float, modifier: Modifier) {
    val p = LocalPalette.current
    val body = remember(kind) { PathParser().parsePathString((Vessels[kind] ?: Vessels.getValue("glass")).third).toPath() }
    val top = if (kind == "glass") 4f else 9f
    // The water rises to its new level and sloshes as it settles (still, with reduced motion).
    val level = remember { androidx.compose.animation.core.Animatable(frac) }
    val slosh = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(frac) {
        if (Motion.reduced) { level.snapTo(frac); return@LaunchedEffect }
        if (level.value == frac) return@LaunchedEffect
        val rising = frac > level.value
        kotlinx.coroutines.coroutineScope {
            launch { level.animateTo(frac, androidx.compose.animation.core.tween(520, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
            launch {
                slosh.snapTo(if (rising) 1f else -0.6f)
                slosh.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.18f, stiffness = 140f))
            }
        }
    }
    Canvas(modifier) {
        val s = minOf(size.width / 24f, size.height / 35f)
        withTransform({ translate((size.width - 24f * s) / 2f, (size.height - 35f * s) / 2f); scale(s, s, Offset.Zero) }) {
            when (kind) {
                "tumbler" -> {
                    drawLine(p.muted, Offset(13f, 7f), Offset(15.5f, 0.8f), 1.6f, StrokeCap.Round)
                    drawRoundRect(p.muted, Offset(3.4f, 5.8f), Size(15.2f, 3.4f), androidx.compose.ui.geometry.CornerRadius(1.4f))
                    drawPath(PathParser().parsePathString("M17.3 12 h3 q2.2 0 2.2 2.2 v7.6 q0 2.2 -2.2 2.2 h-3.9").toPath(), p.muted, style = Stroke(1.8f))
                }
                "mug" -> drawPath(PathParser().parsePathString("M18 13 h1.8 q3 0 3 3 v3.5 q0 3 -3 3 h-2").toPath(), p.muted, style = Stroke(1.8f))
                "bottle" -> drawRoundRect(p.muted, Offset(9.2f, 2.5f), Size(5.6f, 4.5f), androidx.compose.ui.geometry.CornerRadius(1f))
            }
            clipPath(body) {
                drawRect(p.s2, Offset.Zero, Size(24f, 35f))
                val f = level.value
                if (f > 0.001f) {
                    val y = top + (33.4f - top) * (1f - f)
                    // The surface tilts and ripples while it settles.
                    val tilt = slosh.value * 2.6f
                    val surface = androidx.compose.ui.graphics.Path().apply {
                        moveTo(0f, y + tilt)
                        var x = 0f
                        while (x <= 24f) { lineTo(x, y + tilt * (1f - x / 12f) + kotlin.math.sin(x / 24f * 6.283f * 1.5f) * slosh.value * 0.9f); x += 2f }
                        lineTo(24f, 35f); lineTo(0f, 35f); close()
                    }
                    drawPath(surface, Brush.verticalGradient(listOf(Color(0xFF7CC4F0), Color(0xFF2F80C4)), y - 3f, 35f))
                    drawLine(Color.White.copy(alpha = 0.55f), Offset(0f, y + tilt), Offset(24f, y - tilt), 1.1f)
                }
            }
            drawPath(body, p.fg.copy(alpha = 0.7f), style = Stroke(1.3f))
        }
    }
}

/** "Edit trackers": the catalogue by group, private ones marked; tap to add or remove; or make your own. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackerCatalogueSheet(setup: PlannerSetup, side: String, onSave: (PlannerSetup) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(TrackerKind.NUMBER) }
    var priv by remember { mutableStateOf(false) }
    val ids = setup.trackers.map { it.id }.toSet()
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(indication = null, interactionSource = null, onClick = onClose), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(16.dp).widthIn(max = 520.dp).heightIn(max = 760.dp).clip(RoundedCornerShape(16.dp)).background(p.bg).border(1.dp, p.line, RoundedCornerShape(16.dp))
            .clickable(indication = null, interactionSource = null) {}.padding(18.dp).testTag("tracker-catalogue")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Trackers", style = Type.h2, color = p.fg, modifier = Modifier.weight(1f))
                Pill("Done", on = true, onClick = onClose)
            }
            Text("Private ones stay out of sharing, widgets and the lock screen. Everything stays on your devices.", style = Type.small, color = p.muted)
            Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Money in", style = Type.small, color = p.muted)
                listOf("£", "$", "€", "AED ", "₹", "SAR ").forEach { c -> Chip(c.trim(), setup.currency == c) { onSave(setup.copy(currency = c)) } }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                TrackerCatalogue.groups.forEach { (group, list) ->
                    SectionLabel(group)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        list.forEach { t ->
                            Chip(t.name + if (t.private) " · private" else "", on = t.id in ids) {
                                onSave(setup.copy(trackers = if (t.id in ids) setup.trackers.filter { it.id != t.id } else setup.trackers + t))
                            }
                        }
                    }
                }
                val own = setup.trackers.filter { it.id !in TrackerCatalogue.all }
                SectionLabel("Your own")
                if (own.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    own.forEach { t -> Chip(t.name + " ×", on = true) { onSave(setup.copy(trackers = setup.trackers.filter { it.id != t.id })) } }
                }
                Field(name, { name = it.take(40) }, "Name, e.g. Guitar practice", modifier = Modifier.padding(top = 8.dp).testTag("own-tracker-name"))
                Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(TrackerKind.NUMBER to "A number", TrackerKind.YESNO to "Yes / no", TrackerKind.SCALE to "A scale", TrackerKind.TEXT to "Text").forEach { (k, l) -> Chip(l, kind == k) { kind = k } }
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(priv, "Private") { priv = it }; Spacer(Modifier.width(8.dp)); Text("Private", style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
                    PrimaryButton("Add", enabled = name.isNotBlank(), modifier = Modifier.testTag("own-tracker-add")) {
                        onSave(setup.copy(trackers = setup.trackers + Tracker("c-" + Rng.id().take(10), name.trim(), kind, private = priv))); name = ""; priv = false
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- week, month, year

@Composable
private fun WeekView(pages: Map<LocalDate, Note>, notes: Collection<Note>, books: Map<String, app.write.core.model.Notebook>, date: LocalDate, today: LocalDate, side: String,
                     setup: PlannerSetup, onDate: (LocalDate) -> Unit, onOpen: (LocalDate) -> Unit) {
    val p = LocalPalette.current
    val start = Planner.weekStart(date)
    val end = start.plusDays(6)
    Arrows(if (start.month == end.month) "${start.dayOfMonth}–${end.dayOfMonth} ${end.format(DateTimeFormatter.ofPattern("MMMM", Locale.UK))}"
        else "${start.format(DateTimeFormatter.ofPattern("d MMM", Locale.UK))} – ${end.format(DateTimeFormatter.ofPattern("d MMM", Locale.UK))}",
        { onDate(date.minusWeeks(1)) }, { onDate(date.plusWeeks(1)) }, "week")
    var done = 0; var total = 0; var water = 0
    Card(Modifier.testTag("week")) {
        for (i in 0..6) {
            val d = start.plusDays(i.toLong())
            val page = pages[d]
            val prog = page?.checklistProgress()
            prog?.let { done += it.first; total += it.second }
            val ml = page?.day?.values?.get("water")?.toIntOrNull() ?: 0
            water += ml
            val events = scheduleOn(notes, books, d, side)
            val first = page?.blocks?.filterIsInstance<Block.Check>()?.firstOrNull { !it.done }?.text ?: events.firstOrNull()?.title ?: page?.blocks?.filterIsInstance<Block.Check>()?.firstOrNull()?.text ?: ""
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onOpen(d) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(54.dp)) {
                    Text(d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK), style = Type.label, color = if (d == today) p.accent else p.fg)
                    Text("${d.dayOfMonth} ${d.format(DateTimeFormatter.ofPattern("MMM", Locale.UK))}", style = Type.small, color = p.muted)
                }
                Column(Modifier.weight(1f)) {
                    Text(first.ifEmpty { if (d.isAfter(today)) "Nothing planned yet" else "–" }, style = Type.body, color = if (first.isEmpty()) p.muted else p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(
                        prog?.let { "${it.first}/${it.second} done" },
                        events.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "event" else "events"}" },
                        ml.takeIf { it > 0 }?.let { "%.1f L water".format(it / 1000.0) },
                    ).joinToString(" · "), style = Type.small, color = p.muted, maxLines = 1)
                }
                moodOf(page)?.let { Box(Modifier.size(10.dp).clip(CircleShape).background(Moods[it - 1].second)) }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Card {
        val spent = (0..6).sumOf { Planner.moneyTotal(pages[start.plusDays(it.toLong())], "spend") }
        Text(listOfNotNull("This week", "$done of $total to-dos done".takeIf { total > 0 }, "%.1f L water".format(water / 1000.0).takeIf { water > 0 },
            ("spent " + Planner.money(spent, setup.currency)).takeIf { spent > 0 && setup.trackers.any { it.id == "spend" } }).joinToString(" · "), style = Type.small, color = p.fg)
    }
}

@Composable
private fun MonthView(pages: Map<LocalDate, Note>, setup: PlannerSetup, date: LocalDate, today: LocalDate, onDate: (LocalDate) -> Unit, onOpen: (LocalDate) -> Unit) {
    val p = LocalPalette.current
    val ym = YearMonth.from(date)
    Arrows(ym.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)), { onDate(date.minusMonths(1).withDayOfMonth(1)) }, { onDate(date.plusMonths(1).withDayOfMonth(1)) }, "month")
    val first = ym.atDay(1)
    val lead = first.dayOfWeek.value - 1
    val cells = lead + ym.lengthOfMonth()
    // On a wide window the calendar keeps a sensible size rather than stretching its days into big circles.
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { Column(Modifier.widthIn(max = 460.dp)) {
    Row(Modifier.fillMaxWidth()) { listOf("M", "T", "W", "T", "F", "S", "S").forEach { Text(it, style = Type.small, color = p.muted, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
    Column(Modifier.testTag("month")) {
        for (row in 0 until (cells + 6) / 7) Row(Modifier.fillMaxWidth()) {
            for (col in 0..6) {
                val i = row * 7 + col - lead
                Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                    if (i in 0 until ym.lengthOfMonth()) {
                        val d = first.plusDays(i.toLong())
                        val page = pages[d]
                        val prog = page?.checklistProgress()
                        Box(Modifier.fillMaxSize().clip(CircleShape).then(if (d == date && d != today) Modifier.background(p.s1) else Modifier).clickable { onOpen(d) }.testTag("month-day"),
                            contentAlignment = Alignment.Center) {
                            Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                                val sw = 2.dp.toPx()
                                drawCircle(if (d == today) p.accent else p.s2, radius = size.minDimension / 2 - sw / 2, style = Stroke(sw))
                                if (prog != null && prog.first > 0 && !d.isAfter(today))
                                    drawArc(p.ok, -90f, 360f * prog.first / prog.second, false, style = Stroke(sw, cap = StrokeCap.Round),
                                        topLeft = Offset(sw / 2, sw / 2), size = Size(size.width - sw, size.height - sw))
                            }
                            Text("${d.dayOfMonth}", style = Type.small, color = if (d.isAfter(today)) p.muted else p.fg)
                            moodOf(page)?.let { Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(6.dp).clip(CircleShape).background(Moods[it - 1].second)) }
                        }
                    }
                }
            }
        }
    }
    } }
    MoodLegend()
    val habits = setup.trackers.filter { it.kind == TrackerKind.YESNO }
    if (habits.isNotEmpty()) {
        SectionLabel("Habits · streaks")
        habits.forEach { h ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(h.name, style = Type.small, color = p.fg, modifier = Modifier.width(96.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (i in 0 until ym.lengthOfMonth()) {
                        val d = first.plusDays(i.toLong())
                        val yes = pages[d]?.day?.values?.get(h.id) == "1"
                        Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(2.dp)).background(when { yes -> p.ok; d.isAfter(today) -> p.s1; else -> p.s2 }))
                    }
                }
                val s = Planner.streak(pages, h.id, today)
                Text(" $s d", style = Type.small, color = p.muted, modifier = Modifier.width(36.dp))
            }
        }
    }
    var done = 0; var total = 0
    for (i in 0 until ym.lengthOfMonth()) pages[first.plusDays(i.toLong())]?.checklistProgress()?.let { done += it.first; total += it.second }
    val moods = (0 until ym.lengthOfMonth()).mapNotNull { moodOf(pages[first.plusDays(it.toLong())]) }
    Spacer(Modifier.height(10.dp))
    Card {
        Text(listOfNotNull("So far", "$done of $total to-dos done".takeIf { total > 0 },
            moods.takeIf { it.isNotEmpty() }?.groupingBy { it }?.eachCount()?.maxBy { it.value }?.key?.let { "most days felt ${Moods[it - 1].first.lowercase()}" }).joinToString(" · "),
            style = Type.small, color = p.fg)
    }
}

@Composable
private fun MoodLegend() {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        Moods.forEach { (n, c) -> Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(8.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(4.dp)); Text(n, style = Type.small, color = p.muted) } }
    }
}

@Composable
private fun YearView(pages: Map<LocalDate, Note>, date: LocalDate, today: LocalDate, onDate: (LocalDate) -> Unit, onOpen: (LocalDate) -> Unit) {
    val p = LocalPalette.current
    Arrows("${date.year} in moods", { onDate(date.minusYears(1)) }, { onDate(date.plusYears(1)) }, "year")
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("year")) {
        val cols = if (maxWidth > 560.dp) 4 else 3
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            (1..12).chunked(cols).forEach { months ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    months.forEach { m ->
                        val ym = YearMonth.of(date.year, m)
                        Column(Modifier.weight(1f)) {
                            Text(ym.month.getDisplayName(TextStyle.SHORT, Locale.UK), style = Type.label, color = p.fg)
                            val lead = ym.atDay(1).dayOfWeek.value - 1
                            for (row in 0 until (lead + ym.lengthOfMonth() + 6) / 7) Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                for (col in 0..6) {
                                    val i = row * 7 + col - lead
                                    Box(Modifier.weight(1f).aspectRatio(1f)) {
                                        if (i in 0 until ym.lengthOfMonth()) {
                                            val d = ym.atDay(i + 1)
                                            val mood = moodOf(pages[d])
                                            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(2.dp)).background(mood?.let { Moods[it - 1].second } ?: if (d.isAfter(today)) p.s1.copy(alpha = 0.5f) else p.s2)
                                                .clickable { onOpen(d) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    repeat(cols - months.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    MoodLegend()
    Text("Tap a square for that day.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 8.dp))
}

// ---------------------------------------------------------------- adding

/**
 * The field under the planner: adds to the day you're looking at (or today). A time makes it an event, which is also a
 * reminder so it alerts you; anything else is a to-do, unless Note is picked.
 */
@Composable
private fun AddBar(state: AppState, repo: app.write.core.notes.NoteRepository, planner: Planner, bookId: String, target: LocalDate, side: String) {
    val p = LocalPalette.current
    var input by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("auto") }
    val zone = ZoneId.systemDefault()
    val now = ZonedDateTime.now(zone)
    val base = if (target == now.toLocalDate()) now else target.atStartOfDay(zone)
    val parsed = remember(input, target) { if (input.isBlank()) null else QuickReminder.parse(input, base) }
    val chosen = when { kind != "auto" -> kind; parsed?.timed == true -> "event"; else -> "todo" }
    val day = parsed?.at?.toLocalDate() ?: target
    fun dayName(d: LocalDate) = d.format(DateTimeFormatter.ofPattern("EEE d", Locale.UK))
    fun add() {
        val r = parsed ?: return
        val text = if (chosen == "note") input.trim() else r.title
        if (text.isBlank()) return
        when (chosen) {
            "event" -> {
                val due = (r.at ?: target.atTime(9, 0).atZone(zone)).toInstant().toEpochMilli()
                val n = repo.create(title = r.title)
                repo.update(n.copy(reminder = Reminder.of(due, listOf(0), r.repeat, kind = "event").copy(icon = ReminderIcons.guess(r.title)), reminderOnly = true,
                    side = if (state.securePrefs.split) side else ""))
                state.refreshReminders()
            }
            "note" -> planner.addNote(bookId, target, text)
            else -> planner.addTodo(bookId, day, r.title)
        }
        input = ""
    }
    // Out of the way until you want it: a handle at the bottom; swipe it up (or tap) to add. Settings › Planner can keep
    // it always showing instead.
    val always = state.securePrefs.planAddAlways
    var open by remember { mutableStateOf(false) }
    var pulled by remember { mutableStateOf(0f) }
    if (!always && !open && input.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp)
            .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (pulled < -24f) open = true; pulled = 0f }, onDragCancel = { pulled = 0f }) { _, dy -> pulled += dy } }
            .clickable { open = true }.testTag("plan-add-handle").tourTarget("plan-add-handle"), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(p.line))
                Text("Swipe up to add", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 4.dp))
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().imePadding().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp)
        .pointerInput(always) { if (!always) detectVerticalDragGestures(onDragEnd = { if (pulled > 40f && input.isEmpty()) open = false; pulled = 0f }, onDragCancel = { pulled = 0f }) { _, dy -> pulled += dy } }) {
        if (!always) Box(Modifier.fillMaxWidth().clickable { if (input.isEmpty()) open = false }.padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(p.line))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("auto" to "Auto", "todo" to "To-do", "event" to "Event", "note" to "Note").forEach { (k, l) -> Chip(l, kind == k) { kind = k } }
            if (parsed != null && parsed.title.isNotBlank()) Text(when (chosen) {
                "event" -> "Event" + (parsed.at?.let { " at " + it.format(DateTimeFormatter.ofPattern("HH:mm")) } ?: "") + " on ${dayName(parsed.at?.toLocalDate() ?: target)} · also a reminder"
                "note" -> "Note on ${dayName(target)}"
                else -> "To-do on ${dayName(day)}"
            }, style = Type.small, color = p.accent, modifier = Modifier.testTag("add-hint"))
        }
        Field(input, { input = it.take(300) }, "Add to ${dayName(target)}: to-do, event or note", round = true, onDone = { add() },
            modifier = Modifier.fillMaxWidth().testTag("plan-add").onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Enter) { add(); true } else false })
    }
}
