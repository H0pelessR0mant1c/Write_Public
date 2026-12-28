package app.write.ui

import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.imePadding
import app.write.core.model.Reminder
import app.write.core.model.Repeat
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag

object Reminders {
    /** The next time a repeating reminder fires after [now], or null for one-time reminders. */
    /** The event's own time and its earlier alerts move along with it. [days]: a weekly one's chosen days (1.6.10). */
    fun next(r: Reminder, now: Long, zone: ZoneId = ZoneId.systemDefault(), days: Set<DayOfWeek> = emptySet()): Reminder? =
        app.write.core.notes.RepeatRule.next(r, now, zone, days)

    fun step(t: ZonedDateTime, repeat: Repeat, days: Set<DayOfWeek> = emptySet()): ZonedDateTime = app.write.core.notes.RepeatRule.step(t, repeat, days)

    /** "every week", or "every Mon, Thu" with chosen days. */
    fun repeatText(r: Reminder, days: Set<DayOfWeek>): String = if (r.repeat == Repeat.WEEKLY && days.isNotEmpty()) "every " + daysLabel(days) else label(r.repeat).lowercase()

    /** "Mon, Thu" for chosen days, in week order. */
    fun daysLabel(days: Set<DayOfWeek>): String = days.sorted().joinToString(", ") { it.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) }

    /**
     * The next [count] times a repeating reminder rings, starting at [at], each moved into work [hours] (one that
     * falls in the evening rings the next working morning), without repeats.
     */
    fun workTimes(at: Long, repeat: Repeat, hours: app.write.core.notes.WorkHours?, count: Int = 21, zone: ZoneId = ZoneId.systemDefault(), days: Set<DayOfWeek> = emptySet()): List<Long> {
        var t = Instant.ofEpochMilli(at).atZone(zone)
        val out = LinkedHashSet<Long>()
        repeat(count) { val ms = t.toInstant().toEpochMilli(); out += hours?.defer(ms, zone) ?: ms; t = step(t, repeat, days) }
        return out.toList()
    }

    fun label(r: Repeat) = when (r) {
        Repeat.NONE -> "Once"; Repeat.DAILY -> "Every day"; Repeat.WEEKDAYS -> "Weekdays"
        Repeat.WEEKLY -> "Every week"; Repeat.MONTHLY -> "Every month"; Repeat.YEARLY -> "Every year"
    }
}

private val PICK = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** Quick times, a typed date/time, and a repeat. Works the same with mouse, touch and keyboard. */
@androidx.compose.foundation.layout.ExperimentalLayoutApi
@androidx.compose.runtime.Composable
private fun ReminderBody(current: Reminder?, onDismiss: () -> Unit, onSet: (Reminder?) -> Unit) {
    val p = LocalPalette.current
    val zone = ZoneId.systemDefault()
    val now = remember { ZonedDateTime.now(zone) }
    val start = current?.takeIf { !it.done }?.at?.let { Instant.ofEpochMilli(it).atZone(zone) }
        ?: now.plusHours(1).withMinute(0).withSecond(0).withNano(0)
    var text by remember { mutableStateOf(PICK.format(start)) }
    var repeat by remember { mutableStateOf(current?.repeat ?: Repeat.NONE) }
    val parsed = remember(text) {
        try { java.time.LocalDateTime.parse(text.trim(), PICK).atZone(zone) } catch (_: Exception) { null }
    }
    Text("Reminder", style = Type.title, color = p.fg)
    Text(if (LocalPlatform.current.name == "Android") "Write shows a notification at this time. Watches paired with the phone (Huawei, Honor and others) get it too."
        else "Write shows a notification at this time while it's open. Synced to your phone, the reminder also fires there, and on a paired watch.", style = Type.small, color = p.muted)
    val tomorrow9 = now.plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0)
    val tonight = now.withHour(20).withMinute(0).withSecond(0).withNano(0).let { if (it.isAfter(now)) it else it.plusDays(1) }
    var nextMon = now.plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0)
    while (nextMon.dayOfWeek != DayOfWeek.MONDAY) nextMon = nextMon.plusDays(1)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        Pill("In 1 hour") { text = PICK.format(now.plusHours(1).withSecond(0).withNano(0)) }
        Pill("Tonight 20:00") { text = PICK.format(tonight) }
        Pill("Tomorrow 9:00") { text = PICK.format(tomorrow9) }
        Pill("Monday 9:00") { text = PICK.format(nextMon) }
    }
    Field(text, { text = it.take(16) }, "yyyy-MM-dd HH:mm")
    if (parsed == null) Text("Type the date and time like 2026-12-24 18:30.", style = Type.small, color = p.warn)
    else if (!parsed.isAfter(ZonedDateTime.now(zone)) && repeat == Repeat.NONE) Text("That time has already passed.", style = Type.small, color = p.warn)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        Repeat.entries.forEach { r -> Pill(Reminders.label(r), on = repeat == r) { repeat = r } }
    }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        val ok = parsed != null && (parsed.isAfter(ZonedDateTime.now(zone)) || repeat != Repeat.NONE)
        Pill("Set", on = true, enabled = ok) {
            val base = Reminder(parsed!!.toInstant().toEpochMilli(), repeat)
            onSet(if (base.at > System.currentTimeMillis()) base else Reminders.next(base, System.currentTimeMillis()) ?: base)
        }
        if (current != null) Pill("Remove", danger = true) { onSet(null) }
        Pill("Cancel") { onDismiss() }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@androidx.compose.runtime.Composable
fun ReminderDialog(current: Reminder?, onDismiss: () -> Unit, onSet: (Reminder?) -> Unit) {
    ModalCard(onDismiss) { ReminderBody(current, onDismiss, onSet) }
}

/** Reminders that are due by the end of today and not done. */
fun Reminders.dueToday(notes: Collection<app.write.core.model.Note>, now: Long = System.currentTimeMillis()): List<app.write.core.model.Note> {
    val end = java.time.LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return notes.filter { n -> !n.isTrashed && n.reminder?.let { !it.done && it.at < end } == true }.sortedBy { it.reminder!!.at }
}

private enum class RFilter(val label: String) { TODAY("Today"), UPCOMING("Upcoming"), ALL("All"), DONE("Done") }

/**
 * The Reminders tab, as in the concept: a quick-add line that understands "call Sam fri 9am", filters, and a list
 * with round completion circles. A reminder is a note with a time, so it syncs, searches and reaches watches like any note.
 */
@androidx.compose.runtime.Composable
fun RemindersScreen(state: AppState, session: app.write.core.Library.Session, compact: Boolean, onSettings: () -> Unit = {}, onOpen: (String) -> Unit) {
    val p = LocalPalette.current
    val repo = session.notes
    val all by repo.notes.collectAsState()
    val books by repo.notebooks.collectAsState()
    var input by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(RFilter.TODAY) }
    /** The reminder sheet: a new reminder, or one being changed. */
    var sheet by remember { mutableStateOf<ReminderTarget?>(null) }
    var sheetRepeat by remember { mutableStateOf<Repeat?>(null) }
    var fromBar by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val zone = ZoneId.systemDefault()
    val now = System.currentTimeMillis()
    val endToday = java.time.LocalDate.now().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val side = state.securePrefs.currentSide
    val withReminder = all.values.filter { !it.isTrashed && it.reminder != null && (side.isEmpty() || app.write.core.notes.Sides.shows(app.write.core.notes.Sides.of(it, books), side)) }
    // To-dos without a time first, then by time.
    val open = withReminder.filter { !it.reminder!!.done }.sortedWith(compareBy<app.write.core.model.Note> { !it.reminder!!.untimed }.thenBy { it.reminder!!.at })
    val shown = when (filter) {
        RFilter.TODAY -> open.filter { it.reminder!!.at < endToday || it.reminder!!.untimed }
        RFilter.UPCOMING -> open.filter { it.reminder!!.at >= endToday && !it.reminder!!.untimed }
        RFilter.ALL -> open
        RFilter.DONE -> withReminder.filter { it.reminder!!.done }.sortedByDescending { it.updatedAt }
    }.let { list ->
        val q = search.trim().lowercase()
        if (q.isEmpty()) list else list.filter { it.title.lowercase().contains(q) || it.plainText().lowercase().contains(q) }
    }
    val parsed = remember(input) { if (input.isBlank()) null else app.write.core.notes.QuickReminder.parse(input, ZonedDateTime.now(zone)) }

    /** Enter in the to-do bar: added at once. Words naming a time make it a reminder; without one it's a to-do. */
    fun add() {
        val r = parsed ?: return
        if (r.title.isBlank()) return
        val rem = (r.at?.let { Reminder.of(it.toInstant().toEpochMilli(), listOf(0), r.repeat) } ?: Reminder.todo()).copy(icon = ReminderIcons.guess(r.title))
        val n = repo.create(title = r.title)
        repo.update(n.copy(reminder = rem, reminderOnly = true, side = side))
        state.refreshReminders()
        if (rem.untimed || rem.at < endToday) { if (filter == RFilter.UPCOMING || filter == RFilter.DONE) filter = RFilter.TODAY } else if (filter == RFilter.TODAY) filter = RFilter.ALL
        input = ""
    }
    /** Swiping the bar up (or the handle, or Ctrl+Enter): the card for the details, with what's typed filled in. */
    fun details() {
        val r = parsed
        sheetRepeat = r?.repeat?.takeIf { it != Repeat.NONE }
        sheet = ReminderTarget.New(title = r?.title.orEmpty(), at = r?.at)
        fromBar = true
    }
    fun complete(n: app.write.core.model.Note) {
        val r = n.reminder ?: return
        // A repeating one ticked off: today is remembered as done (for today's counts) before it moves on.
        if (!r.done && r.repeat != Repeat.NONE) repo.reminderExtras.markDone(n.id, java.time.LocalDate.now())
        val next = if (!r.done) Reminders.next(r, maxOf(System.currentTimeMillis(), r.at), days = repo.reminderExtras.daysFor(n)) else null
        repo.update(n.copy(reminder = next ?: r.copy(done = !r.done)))
        state.refreshReminders()
    }

    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize()) {
        val simple = LocalSimple.current
        Header(if (simple) "To-dos" else "Reminders", androidx.compose.ui.Modifier.padding(horizontal = 16.dp), note = when (val c = open.count { it.reminder!!.at < endToday }) { 0 -> "Nothing due today"; 1 -> "1 due today"; else -> "$c due today" }) {
            // Simple mode keeps Settings and the lock in the header.
            if (simple && compact) {
                IconButton(Icons.gear, "Settings", size = 38.dp, onClick = onSettings)
                IconButton(Icons.lock, "Lock now", size = 38.dp) { state.lock() }
            }
        }
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(horizontal = 16.dp)) {
            NotifyIssues(androidx.compose.ui.Modifier.padding(bottom = 8.dp))
            if (state.securePrefs.split) SideSwitch(state)
            Field(search, { search = it.take(200) }, "Search reminders", leading = Icons.search, round = true,
                modifier = androidx.compose.ui.Modifier.fillMaxWidth().testTag("reminder-search"))
            androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.padding(vertical = 12.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                RFilter.entries.forEach { f ->
                    val count = when (f) { RFilter.TODAY -> open.count { it.reminder!!.at < endToday || it.reminder!!.untimed }; RFilter.UPCOMING -> open.count { it.reminder!!.at >= endToday && !it.reminder!!.untimed }; RFilter.ALL -> open.size; RFilter.DONE -> null }
                    Chip(f.label, on = filter == f, count = count?.takeIf { it > 0 }) { filter = f }
                }
            }
        }
        if (shown.isEmpty()) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
            androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                Icon(Icons.bell, p.muted, 34.dp)
                Text(when (filter) { RFilter.TODAY -> "Nothing due today."; RFilter.UPCOMING -> "Nothing coming up."; RFilter.ALL -> "No reminders yet."; RFilter.DONE -> "Nothing done yet." },
                    style = Type.body, color = p.muted, modifier = androidx.compose.ui.Modifier.padding(top = 10.dp))
                Text("Type one below, or set one from a note's bell.", style = Type.small, color = p.muted)
            }
        } else androidx.compose.foundation.lazy.LazyColumn(androidx.compose.ui.Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            var last: String? = null
            shown.forEach { n ->
                val r = n.reminder!!
                val day = if (r.untimed) "To-do" else dayLabel(r.at, zone)
                if (filter != RFilter.DONE && day != last) { last = day; item(key = "h$day") { SectionLabel(day, androidx.compose.ui.Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp)) } }
                item(key = n.id) {
                    val overdue = !r.done && r.at < now && !r.untimed
                    val tint = (books[n.notebookId]?.color?.let { parseColor(it) } ?: KindColours[r.kind])?.let { PaperStyles.readable(it, p.bg, 3f) }
                    androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.fillMaxWidth().clickable { sheet = ReminderTarget.Edit(n.id) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("reminder-row"),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(26.dp).clip(androidx.compose.foundation.shape.CircleShape)
                            .border(1.6.dp, if (r.done) p.ok else if (overdue) p.danger else tint ?: p.muted, androidx.compose.foundation.shape.CircleShape)
                            .background(if (r.done) p.ok else androidx.compose.ui.graphics.Color.Transparent).clickable { complete(n) }.testTag("complete"),
                            contentAlignment = androidx.compose.ui.Alignment.Center) { if (r.done) Icon(Icons.check, p.bg, 16.dp, description = "Done") }
                        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(12.dp))
                        if (r.icon.isNotEmpty()) { ReminderIcon(r.icon, tint ?: p.muted, 20.dp); androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(10.dp)) }
                        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.weight(1f)) {
                            Text(n.title.ifBlank { n.plainText().lineSequence().firstOrNull()?.take(80)?.ifBlank { null } ?: "Untitled" }, style = Type.rowTitle,
                                color = if (r.done) p.muted else p.fg, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                textDecoration = if (r.done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                if (!r.untimed) Text(chipTime(r.dueAt) + (if (r.repeat != Repeat.NONE) " · " + Reminders.repeatText(r, repo.reminderExtras.daysFor(n)) else ""),
                                    style = Type.small, color = if (overdue) p.danger else p.muted)
                                if (r.kind.isNotEmpty()) Text((if (r.untimed) "" else "  ·  ") + r.kind.replaceFirstChar { it.uppercase() }, style = Type.small, color = p.muted)
                                if (r.priority == 2) Text("  ·  High", style = Type.small, color = p.warn)
                                books[n.notebookId]?.let { b ->
                                    Text("  ·  ", style = Type.small, color = p.muted)
                                    BookMark(b, androidx.compose.ui.Modifier.size(width = 3.dp, height = 11.dp), androidx.compose.ui.graphics.RectangleShape)
                                    Text(" " + b.name, style = Type.small, color = p.muted, maxLines = 1)
                                }
                            }
                        }
                        if (!n.reminderOnly) IconButton(Icons.file, "Open the note", size = 34.dp) { onOpen(n.id) }
                    }
                }
            }
        }
        // The to-do bar: Enter adds at once; swipe it up (or tap the handle, or Ctrl+Enter) for the details card.
        parsed?.takeIf { it.title.isNotBlank() && it.at != null }?.let { r ->
            Text("Reminds you " + chipTime(r.at!!.toInstant().toEpochMilli()).replaceFirstChar { it.lowercase() } + (if (r.repeat != Repeat.NONE) " · " + Reminders.label(r.repeat).lowercase() else ""),
                style = Type.small, color = p.accent, modifier = androidx.compose.ui.Modifier.padding(start = 16.dp, bottom = 4.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(99.dp)).background(p.s1).padding(horizontal = 10.dp, vertical = 4.dp).testTag("todo-hint"))
        }
        var pulled by remember { mutableStateOf(0f) }
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxWidth().imePadding().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
            .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (pulled < -40f) details(); pulled = 0f }, onDragCancel = { pulled = 0f }) { _, dy -> pulled += dy } }) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxWidth().height(18.dp).clickable { details() }.testTag("todo-handle").tourTarget("todo-handle"),
                contentAlignment = androidx.compose.ui.Alignment.Center) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(width = 34.dp, height = 4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).background(p.line))
            }
            Field(input, { input = it.take(300) }, "New to-do", round = true, onDone = { add() },
                modifier = androidx.compose.ui.Modifier.fillMaxWidth().testTag("quick-reminder").tourTarget("quick-reminder").onPreviewKeyEvent {
                    if (it.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && it.key == androidx.compose.ui.input.key.Key.Enter) { if (it.isCtrlPressed) details() else add(); true } else false
                })
        }
    }
    sheet?.let { t ->
        ReminderSheet(state, repo, t, typedRepeat = sheetRepeat, grow = fromBar, onClose = { result ->
            sheet = null; sheetRepeat = null; fromBar = false
            // Saved from the bar: the typed words are used up. Put away: they stay in the bar.
            if (result != null && !result.startsWith("open:")) input = ""
            if (result != null && result.startsWith("open:")) onOpen(result.removePrefix("open:"))
        })
    }
}

private fun dayLabel(at: Long, zone: ZoneId): String {
    val d = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = java.time.LocalDate.now(zone)
    return when {
        d.isBefore(today) -> "Overdue"
        d == today -> "Today"
        d == today.plusDays(1) -> "Tomorrow"
        d.isBefore(today.plusDays(7)) -> d.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
        else -> java.time.format.DateTimeFormatter.ofPattern("d MMMM").format(d)
    }
}
