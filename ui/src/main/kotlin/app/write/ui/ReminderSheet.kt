package app.write.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.drawText
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.write.core.crypto.Rng
import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.Reminder
import app.write.core.model.Repeat
import app.write.core.notes.NoteRepository
import app.write.core.scan.Events
import app.write.core.scan.TextLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Colours for the kinds of reminder (named colours: Jade, Cobalt, Sunrise gold); a chosen notebook's colour wins. */
val KindColours = mapOf("personal" to Color(0xFF3FA37C), "work" to Color(0xFF2F5FD0), "event" to Color(0xFFD9B77E))

/** What the reminder sheet is editing: a reminder of its own (new or existing), or the reminder on a note. */
sealed interface ReminderTarget {
    /**
     * A new reminder of its own, optionally started from a note (its title and a date found in it), or from a subject
     * typed in the Reminders tab ([title], and [at] when the words named a time, e.g. "call Sam fri 9am").
     */
    data class New(val from: Note? = null, val title: String = "", val at: ZonedDateTime? = null) : ReminderTarget
    /** A reminder of its own, or a note's reminder: either way, the note that holds it. */
    data class Edit(val noteId: String) : ReminderTarget
}

/** The alerts offered under "Add alert", in minutes before. */
private val AlertChoices = listOf(0, 10, 30, 60, 120, 1440, 2880, 10080)

private fun alertLabel(min: Int, allDay: Boolean, time: LocalTime): String {
    val at = if (allDay) " (09:00)" else ""
    return when (min) {
        0 -> if (allDay) "On the day$at" else "At the time (${time.format(HM)})"
        10 -> "10 minutes before"; 30 -> "30 minutes before"; 60 -> "1 hour before"; 120 -> "2 hours before"
        1440 -> "1 day before$at"; 2880 -> "2 days before$at"; 10080 -> "1 week before$at"
        else -> "$min minutes before"
    }
}

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM")

/**
 * The reminder sheet, laid out like the phone's own reminders but in Write's look: what it relates to (a notebook, not
 * chosen at first; an event when one is recognised; personal or work), the title, the date and time, repeat, alerts,
 * and under "More settings" the priority, a linked note (handwritten or scanned pages first, and their recognised
 * text can fill in the date), a description and a picture. Everything stays in the encrypted library.
 */
@Composable
fun ReminderSheet(state: AppState, repo: NoteRepository, target: ReminderTarget, onClose: (String?) -> Unit,
                  /** For a note open in the editor: its reminder goes through the editor, so the editor's copy stays current. */
                  onNoteReminder: ((Reminder?) -> Unit)? = null,
                  /** A repeat named in the typed subject ("every monday"). */
                  typedRepeat: Repeat? = null,
                  /** Opened by swiping up the to-do bar: the card grows up out of the bar. */
                  grow: Boolean = false) {
    val p0 = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    val books by androidx.compose.runtime.produceState(repo.notebookList()) { repo.notebooks.collect { value = repo.notebookList() } }
    val holder: Note? = (target as? ReminderTarget.Edit)?.let { repo.get(it.noteId) }
    val onNote = holder != null && !holder.reminderOnly          // a note's own reminder: title and notebook are the note's
    val from = (target as? ReminderTarget.New)?.from
    val r0 = holder?.reminder
    // A date in the linked note's text (including handwriting and pictures read on the device) can start the reminder.
    fun eventIn(n: Note?) = n?.let { Events.find(listOf(TextLine(0f, 0f, 1f, 0.05f, it.title, 1f, null)) + it.plainText().lines().filter { l -> l.isNotBlank() }
        .mapIndexed { i, l -> TextLine(0f, 0.06f + i * 0.03f, 1f, 0.08f + i * 0.03f, l) }, ZonedDateTime.now(zone)) }
    val found = remember(from) { eventIn(from) }
    val typed = target as? ReminderTarget.New
    val startDue = r0?.takeIf { !it.untimed }?.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: typed?.at ?: found?.start ?: ZonedDateTime.now(zone).plusHours(1).withMinute(0).withSecond(0).withNano(0)

    var title by remember { mutableStateOf(holder?.title ?: typed?.title?.takeIf { it.isNotBlank() } ?: found?.title ?: from?.title.orEmpty()) }
    var date by remember { mutableStateOf(startDue.toLocalDate()) }
    var time by remember { mutableStateOf(startDue.toLocalTime().withSecond(0).withNano(0)) }
    var allDay by remember { mutableStateOf(r0?.allDay ?: false) }
    var repeat by remember { mutableStateOf(r0?.repeat ?: typedRepeat ?: Repeat.NONE) }
    // 1.7.1: a weekly reminder on chosen days (kept beside the note, see ReminderExtras). Empty: its own day each week.
    val days = remember { mutableStateListOf<java.time.DayOfWeek>().apply { holder?.let { addAll(repo.reminderExtras.daysFor(it, zone)) } } }
    val alerts = remember { mutableStateListOf<Int>().apply { addAll(r0?.alerts?.ifEmpty { null } ?: if (found != null) listOf(120, 2880) else listOf(0)) } }
    var book by remember { mutableStateOf(if (onNote) holder?.notebookId else holder?.notebookId) }
    var kind by remember { mutableStateOf(r0?.kind ?: if (found != null) "event" else "") }
    // The icon: chosen, or (until one is chosen) what the title suggests.
    var iconPicked by remember { mutableStateOf(r0?.icon?.takeIf { it.isNotEmpty() }) }
    val icon = iconPicked ?: ReminderIcons.guess(title)
    // The card takes the colour of its notebook, or else of its kind: the outline in Flat, the whole card in Material You.
    val tint: Color? = (books.firstOrNull { it.id == book }?.color?.let { parseColor(it) } ?: KindColours[kind])?.let { PaperStyles.readable(it, p0.bg, 3f) }
    val k = tint ?: p0.accent
    val cardBg = if (p0.material) (if (tint != null) androidx.compose.ui.graphics.lerp(p0.s2, tint, if (p0.dark) 0.22f else 0.16f) else p0.s2) else p0.bg
    val p = p0.copy(accent = k, onAccent = if (k.luminance() > 0.45f) Color(0xFF08090C) else Color.White,
        s1 = if (p0.material && tint != null) androidx.compose.ui.graphics.lerp(p0.s1, tint, 0.20f) else p0.s1)
    var priority by remember { mutableStateOf(r0?.priority ?: 1) }
    var link by remember { mutableStateOf(r0?.link ?: from?.id) }
    var description by remember { mutableStateOf(if (holder?.reminderOnly == true) holder.blocks.filterIsInstance<Block.Paragraph>().joinToString("\n") { it.text } else "") }
    var picture by remember { mutableStateOf(holder?.takeIf { it.reminderOnly }?.blocks?.filterIsInstance<Block.Image>()?.firstOrNull()) }
    var more by remember { mutableStateOf(r0?.let { it.priority != 1 || it.link != null } ?: (from != null)) }
    var calendar by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val linked = link?.let { repo.get(it) }
    val eventKnown = kind == "event" || found != null || eventIn(linked) != null

    /** When it's due: the date and time picked, or for a weekly one on chosen days, the first of those days from then. */
    fun due(): ZonedDateTime = (if (allDay) date.atTime(9, 0) else date.atTime(time)).atZone(zone)
        .let { if (repeat == Repeat.WEEKLY && days.isNotEmpty()) app.write.core.notes.RepeatRule.firstOn(it, days.toSet()) else it }

    fun save() {
        if (title.isBlank() && !onNote) { error = "Give the reminder a title."; return }
        val d = due().toInstant().toEpochMilli()
        if (d <= System.currentTimeMillis() && repeat == Repeat.NONE && alerts.all { d - it * 60_000L <= System.currentTimeMillis() }) { error = "That time has already passed."; return }
        var r = Reminder.of(d, alerts.toList(), repeat, allDay, kind, priority, link).copy(icon = icon)
        // Alerts already past (e.g. "2 days before" for something tomorrow) are left out; the main one is the latest.
        val now = System.currentTimeMillis()
        val future = (listOf(r.at) + r.also).filter { it > now }.sorted()
        if (future.isNotEmpty()) r = r.copy(at = future.last(), also = future.dropLast(1))
        val id: String = when {
            onNote -> { if (onNoteReminder != null) onNoteReminder(r) else repo.update(holder!!.copy(reminder = r)); holder!!.id }
            holder != null -> {
                repo.update(holder.copy(title = title.trim(), notebookId = book, reminder = r, blocks = blocksFor(description, picture)))
                holder.id
            }
            else -> {
                val n = repo.create(title = title.trim(), blocks = blocksFor(description, picture), notebookId = book)
                repo.update(n.copy(reminder = r, reminderOnly = true, side = state.securePrefs.currentSide)); n.id
            }
        }
        // The chosen days go beside the reminder (or are cleared if it's no longer weekly on chosen days).
        val chosen = if (repeat == Repeat.WEEKLY) days.toSet() else emptySet()
        if (chosen.isNotEmpty() || repo.reminderExtras.get(id)?.days?.isNotEmpty() == true) repo.reminderExtras.setDays(id, chosen, r.dueAt, zone)
        state.refreshReminders()
        onClose(id)
    }

    // Grows up out of the to-do bar when swiped open; fades its contents in early so it reads straight away.
    val g = remember { androidx.compose.animation.core.Animatable(if (grow && !Motion.reduced) 0f else 1f) }
    androidx.compose.runtime.LaunchedEffect(Unit) { g.animateTo(1f, androidx.compose.animation.core.tween(240, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
    val shape = RoundedCornerShape(30.dp)
    var pulled by remember { mutableStateOf(0f) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f * g.value)).clickable(indication = null, interactionSource = null) { onClose(null) }, contentAlignment = Alignment.BottomCenter) {
        androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides p) {
        Column(Modifier.padding(8.dp).imePadding().widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 900.dp)
            .graphicsLayer { transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f); scaleY = 0.08f + 0.92f * g.value; scaleX = 0.94f + 0.06f * g.value; translationY = pulled.coerceAtLeast(0f) }
            .clip(shape).background(cardBg).border(1.dp, if (p0.material && tint == null) Color.Transparent else tint ?: p.line, shape)
            .clickable(indication = null, interactionSource = null) {}.testTag("reminder-sheet")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp).graphicsLayer { alpha = (g.value / 0.25f).coerceAtMost(1f) }
                // Swipe the card down to put it away.
                .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (pulled > 120f) onClose(null); pulled = 0f }, onDragCancel = { pulled = 0f }) { _, dy -> pulled += dy } },
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(Icons.close, "Close without saving") { onClose(null) }
                Text(if (holder != null) "Edit reminder" else "Add reminder", style = Type.h2, color = p.fg, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                IconButton(Icons.check, "Save", filled = true) { save() }
            }
            Column(Modifier.graphicsLayer { alpha = (g.value / 0.25f).coerceAtMost(1f) }.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // What it relates to: a notebook (none chosen at first), and an event, personal or work.
                if (!onNote) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            val b = books.firstOrNull { it.id == book }
                            Row(Modifier.clip(RoundedCornerShape(99.dp)).background(p.s1).clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("reminder-notebook"),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (b != null) { BookMark(b, Modifier.size(width = 3.dp, height = 14.dp)); Spacer(Modifier.width(7.dp)) }
                                else { Icon(Icons.book, p.muted, 16.dp); Spacer(Modifier.width(6.dp)) }
                                Text(b?.name ?: "Notebook", style = Type.label, color = if (b != null) p.fg else p.muted, maxLines = 1)
                                Icon(Icons.chevronDown, p.muted, 16.dp)
                            }
                            DropdownMenu(open, { open = false }, containerColor = p.s1) {
                                DropdownMenuItem(text = { Text("None", color = p.fg, style = Type.body) }, onClick = { open = false; book = null })
                                books.forEach { b -> DropdownMenuItem(text = { Text(b.name, color = p.fg, style = Type.body) }, onClick = { open = false; book = b.id },
                                    leadingIcon = { BookMark(b, Modifier.size(width = 3.dp, height = 14.dp)) }) }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (eventKnown) Chip("Event", on = kind == "event") { kind = if (kind == "event") "" else "event" }
                    Chip("Personal", on = kind == "personal") { kind = if (kind == "personal") "" else "personal" }
                    Chip("Work", on = kind == "work") { kind = if (kind == "work") "" else "work" }
                }
                // A note's own text (typed, handwriting and pictures read on the device) can hold the date: offer it.
                if (onNote && r0 == null) eventIn(holder)?.let { ev ->
                    Card {
                        Text("Found in this note: ${ev.title}, ${ev.start.format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm"))}" + (ev.place?.let { " · $it" } ?: ""),
                            style = Type.small, color = p.fg, modifier = Modifier.padding(vertical = 4.dp))
                        Pill("Use this date", icon = Icons.clock) {
                            date = ev.start.toLocalDate(); time = ev.start.toLocalTime(); allDay = false; kind = "event"
                            alerts.clear(); alerts.addAll(listOf(120, 2880))
                        }
                    }
                }
                Card { Field(title, { title = it.take(200); error = null }, if (onNote) holder!!.title.ifBlank { "Untitled note" } else "Reminder", modifier = Modifier.fillMaxWidth().testTag("reminder-title")) }
                // Icon: none, or one of the reminder icons (water moves gently).
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("reminder-icons"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(if (icon.isEmpty()) p.accent.copy(alpha = 0.25f) else p.s1).clickable { iconPicked = "" }, contentAlignment = Alignment.Center) {
                        Text("None", style = Type.small, color = p.muted)
                    }
                    ReminderIcons.all.forEach { k ->
                        val on = icon == k.key
                        Box(Modifier.size(40.dp).clip(CircleShape).background(if (on) p.accent.copy(alpha = 0.25f) else p.s1)
                            .then(if (on) Modifier.border(1.5.dp, p.accent, CircleShape) else Modifier).clickable { iconPicked = k.key }.testTag("icon-${k.key}"), contentAlignment = Alignment.Center) {
                            ReminderIcon(k.key, if (on) p.accent else p.fg, 20.dp)
                        }
                    }
                }
                Card {
                    SheetRow(date.format(DAY), detail = null, onClick = { calendar = !calendar }, testTag = "reminder-date")
                    if (calendar) MonthGrid(date) { date = it; calendar = false }
                    Hairline()
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("All day", style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
                        Switch(allDay) { allDay = it }
                    }
                    if (!allDay) {
                        val wheel = state.uiPrefs.timePicker == "wheel"
                        if (wheel) {
                            val mins = java.time.Duration.between(ZonedDateTime.now(zone), date.atTime(time).atZone(zone)).toMinutes()
                            Text(if (mins <= 0) "That time has passed." else "Rings in " + listOfNotNull((mins / 1440).takeIf { it > 0 }?.let { "$it day" + if (it == 1L) "" else "s" },
                                ((mins % 1440) / 60).takeIf { it > 0 }?.let { "$it hour" + if (it == 1L) "" else "s" }, (mins % 60).takeIf { it > 0 }?.let { "$it minute" + if (it == 1L) "" else "s" }).joinToString(" ") + ".",
                                style = Type.small, color = p.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("rings-in"))
                            TimeWheel(time) { time = it }
                        } else TimeRow(time) { time = it }
                    }
                    Hairline()
                    var repeatOpen by remember { mutableStateOf(false) }
                    Box {
                        SheetRow("Repeat", detail = if (repeat == Repeat.NONE) "Never" else if (repeat == Repeat.WEEKLY && days.isNotEmpty()) "Every " + Reminders.daysLabel(days.toSet()) else Reminders.label(repeat),
                            onClick = { repeatOpen = true }, testTag = "reminder-repeat")
                        DropdownMenu(repeatOpen, { repeatOpen = false }, containerColor = p.s1) {
                            Repeat.entries.forEach { r -> DropdownMenuItem(text = { Text(if (r == Repeat.NONE) "Never" else Reminders.label(r), color = p.fg, style = Type.body) },
                                onClick = { repeat = r; repeatOpen = false; if (r == Repeat.WEEKLY && days.isEmpty()) days.add(date.dayOfWeek) }) }
                        }
                    }
                    // Every week: on which days. The reminder's own day is picked to start with; at least one stays picked.
                    if (repeat == Repeat.WEEKLY) Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp).testTag("reminder-days"), horizontalArrangement = Arrangement.SpaceBetween) {
                        java.time.DayOfWeek.entries.forEach { d ->
                            val on = d in days
                            Box(Modifier.size(38.dp).clip(CircleShape).background(if (on) p.accent else Color.Transparent).border(1.dp, if (on) p.accent else p.line, CircleShape)
                                .clickable(onClickLabel = d.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())) { if (on) { if (days.size > 1) days.remove(d) } else days.add(d) }
                                .testTag("day-${app.write.core.notes.RepeatRule.DAY_CODES[d.value - 1]}"), contentAlignment = Alignment.Center) {
                                Text(d.getDisplayName(java.time.format.TextStyle.NARROW, java.util.Locale.getDefault()), style = Type.label, color = if (on) p.onAccent else p.fg)
                            }
                        }
                    }
                    // The date picked isn't one of the days: say when it really starts.
                    if (repeat == Repeat.WEEKLY && days.isNotEmpty() && date.dayOfWeek !in days)
                        Text("Starts " + due().format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM")), style = Type.small, color = p.muted,
                            modifier = Modifier.padding(bottom = 6.dp).testTag("reminder-starts"))
                }
                Card {
                    alerts.sorted().forEachIndexed { i, a ->
                        if (i > 0) Hairline()
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.bell, if (p.touches) p.accent else p.muted, 18.dp); Spacer(Modifier.width(10.dp))
                            Text(alertLabel(a, allDay, time), style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
                            if (alerts.size > 1) IconButton(Icons.close, "Remove this alert", size = 32.dp) { alerts.remove(a) }
                        }
                    }
                    var addOpen by remember { mutableStateOf(false) }
                    Box {
                        Text("Add alert", style = Type.label, color = p.accent, modifier = Modifier.padding(vertical = 8.dp).clickable { addOpen = true }.testTag("add-alert"))
                        DropdownMenu(addOpen, { addOpen = false }, containerColor = p.s1) {
                            AlertChoices.filter { it !in alerts }.forEach { a -> DropdownMenuItem(text = { Text(alertLabel(a, allDay, time), color = p.fg, style = Type.body) }, onClick = { alerts.add(a); addOpen = false }) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { more = !more }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("More settings", style = Type.label, color = p.fg, modifier = Modifier.weight(1f))
                    Icon(if (more) Icons.chevronUp else Icons.chevronDown, p.muted, 18.dp)
                }
                if (more) {
                    Card {
                        Text("Priority", style = Type.caps, color = p.muted, modifier = Modifier.padding(top = 4.dp))
                        Segmented(listOf(0 to "Low", 1 to "Medium", 2 to "High"), priority, fill = true) { priority = it }
                    }
                    if (!onNote) Card {
                        // The note this is about: handwritten and scanned pages (read on the device) first.
                        var noteOpen by remember { mutableStateOf(false) }
                        Box {
                            SheetRow("Note", detail = linked?.title?.ifBlank { "Untitled" } ?: "None", onClick = { noteOpen = true }, testTag = "reminder-note")
                            DropdownMenu(noteOpen, { noteOpen = false }, containerColor = p.s1) {
                                DropdownMenuItem(text = { Text("None", color = p.fg, style = Type.body) }, onClick = { link = null; noteOpen = false })
                                repo.pages().sortedWith(compareByDescending<Note> { n -> n.blocks.any { it is Block.Drawing && it.text.isNotBlank() || it is Block.Image && it.text.isNotBlank() } }
                                    .thenByDescending { it.updatedAt }).take(40).forEach { n ->
                                    val read = n.blocks.any { it is Block.Drawing && it.text.isNotBlank() } to n.blocks.any { it is Block.Image && it.text.isNotBlank() }
                                    DropdownMenuItem(text = { Text(n.title.ifBlank { n.plainText().take(40).ifBlank { "Untitled" } }, color = p.fg, style = Type.body, maxLines = 1) },
                                        leadingIcon = { Icon(if (read.first) Icons.pen else if (read.second) Icons.scan else Icons.file, p.muted, 16.dp) },
                                        onClick = { link = n.id; noteOpen = false })
                                }
                            }
                        }
                        linked?.let { n ->
                            eventIn(n)?.let { ev ->
                                Text("Found in it: ${ev.title}, ${ev.start.format(DateTimeFormatter.ofPattern("d MMM, HH:mm"))}", style = Type.small, color = p.muted)
                                Pill("Use this date", icon = Icons.clock) {
                                    date = ev.start.toLocalDate(); time = ev.start.toLocalTime(); allDay = false; kind = "event"
                                    if (title.isBlank()) title = ev.title
                                }
                            }
                        }
                    }
                    if (!onNote) Card {
                        Field(description, { description = it.take(4000) }, "Describe it", modifier = Modifier.fillMaxWidth())
                        Hairline()
                        if (picture != null) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Picture added", style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
                            Pill("Remove", danger = true) { picture = null }
                        } else Text("Add picture", style = Type.label, color = p.accent, modifier = Modifier.padding(vertical = 8.dp).clickable {
                            scope.launch {
                                val f = platform.pick(PickKind.IMAGE) ?: return@launch
                                try {
                                    val c = withContext(Dispatchers.Default) { platform.compressImage(Pictures.readLimited(f.open(), Pictures.MAX_FILE)) }
                                    picture = Block.Image(Rng.id(), repo.putBlob(c.bytes), c.width, c.height)
                                } catch (_: Exception) { error = "That picture couldn't be added." }
                            }
                        })
                    }
                }
                error?.let { Text(it, style = Type.small, color = p.warn) }
                if (holder != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!onNote && linked != null) Pill("Open the note", icon = Icons.file) { onClose("open:" + linked.id) }
                    Pill(if (onNote) "Remove reminder" else "Delete reminder", danger = true) {
                        if (onNote) { if (onNoteReminder != null) onNoteReminder(null) else repo.update(holder!!.copy(reminder = null)) } else repo.moveToTrash(holder!!.id)
                        state.refreshReminders(); onClose(null)
                    }
                }
            }
        }
        }
    }
}

private fun blocksFor(description: String, picture: Block.Image?): List<Block> =
    description.trim().split(Regex("\n{2,}")).filter { it.isNotBlank() }.map { Block.Paragraph(Rng.id(), it.trim()) } + listOfNotNull(picture)

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.s1).padding(horizontal = 14.dp, vertical = 8.dp), content = content)
}

@Composable
private fun SheetRow(label: String, detail: String?, onClick: () -> Unit, testTag: String = "") {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp).then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
        if (detail != null) Text(detail, style = Type.body, color = p.muted, maxLines = 1)
        Icon(Icons.chevronRight, p.muted, 16.dp)
    }
}

/** Hours and minutes, each with − and +, and a few usual times. */
@Composable
private fun TimeRow(time: LocalTime, onChange: (LocalTime) -> Unit) {
    val p = LocalPalette.current
    var dial by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconButton(Icons.minus, "An hour earlier", size = 32.dp) { onChange(time.minusHours(1)) }
        // Tap the time for a clock dial.
        Text(time.format(HM), style = Type.h1, color = if (dial) p.accent else p.fg, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { dial = !dial }.padding(horizontal = 4.dp).testTag("reminder-time"))
        IconButton(Icons.plus, "An hour later", size = 32.dp) { onChange(time.plusHours(1)) }
        Spacer(Modifier.width(4.dp))
        Text(":", style = Type.body, color = p.muted)
        IconButton(Icons.minus, "Five minutes earlier", size = 32.dp) { onChange(time.minusMinutes(5).let { it.withMinute(it.minute / 5 * 5) }) }
        IconButton(Icons.plus, "Five minutes later", size = 32.dp) { onChange(time.plusMinutes(5).let { it.withMinute(it.minute / 5 * 5) }) }
        Spacer(Modifier.weight(1f))
        IconButton(Icons.clock, if (dial) "Hide the clock" else "Show the clock", size = 32.dp) { dial = !dial }
    }
    if (dial) ClockDial(time, onChange) { dial = false }
    else Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
        listOf(LocalTime.of(9, 0), LocalTime.of(12, 0), LocalTime.of(18, 0), LocalTime.of(20, 0)).forEach { t -> Chip(t.format(HM), on = time == t) { onChange(t) } }
    }
}

/**
 * A 24-hour clock dial: hours first (1-12 outside, 13-00 inside), then minutes in fives. Drag or tap; it follows the
 * theme and the card's colour.
 */
@Composable
private fun ClockDial(time: LocalTime, onChange: (LocalTime) -> Unit, onDone: () -> Unit) {
    val p = LocalPalette.current
    var hours by remember { mutableStateOf(true) }
    val now by androidx.compose.runtime.rememberUpdatedState(time)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val face = if (p.material) androidx.compose.ui.graphics.lerp(p.s1, p.fg, 0.06f) else Color.Transparent
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("clock-dial"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            @Composable fun digit(v: Int, on: Boolean, click: () -> Unit) = Box(Modifier.clip(RoundedCornerShape(12.dp))
                .background(if (on) androidx.compose.ui.graphics.lerp(p.s1, p.accent, 0.40f) else if (p.material) p.s1 else Color.Transparent)
                .then(if (!p.material && !on) Modifier.border(1.dp, p.line, RoundedCornerShape(12.dp)) else Modifier)
                .clickable(onClick = click).padding(horizontal = 14.dp, vertical = 4.dp)) { Text("%02d".format(v), style = Type.title, color = p.fg) }
            digit(time.hour, hours) { hours = true }
            Text(":", style = Type.title, color = p.muted)
            digit(time.minute, !hours) { hours = false }
        }
        fun pick(x: Float, y: Float, w: Float) {
            val c = w / 2; val dx = x - c; val dy = y - c
            var a = Math.toDegrees(kotlin.math.atan2(dx.toDouble(), (-dy).toDouble())); if (a < 0) a += 360.0
            if (hours) {
                val h = (kotlin.math.round(a / 30).toInt()) % 12
                val inner = kotlin.math.hypot(dx, dy) < c * 0.66f
                onChange(now.withHour(if (inner) (if (h == 0) 0 else h + 12) else (if (h == 0) 12 else h)))
            } else onChange(now.withMinute((kotlin.math.round(a / 30).toInt() * 5) % 60))
        }
        Box(Modifier.size(232.dp).clip(CircleShape).background(face).then(if (!p.material) Modifier.border(1.dp, p.line, CircleShape) else Modifier)
            .pointerInput(hours) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pick(down.position.x, down.position.y, size.width.toFloat()); down.consume()
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull() ?: break
                        if (!ch.pressed) break
                        pick(ch.position.x, ch.position.y, size.width.toFloat()); ch.consume()
                    }
                    if (hours) hours = false
                }
            }.drawBehind {
                val c = size.width / 2
                fun at(deg: Double, r: Float) = androidx.compose.ui.geometry.Offset(c + r * kotlin.math.sin(Math.toRadians(deg)).toFloat(), c - r * kotlin.math.cos(Math.toRadians(deg)).toFloat())
                val selDeg: Double; val selR: Float
                if (hours) { val h = time.hour; selDeg = (h % 12) * 30.0; selR = if (h == 0 || h > 12) c * 0.52f else c * 0.80f }
                else { selDeg = (time.minute / 5) * 30.0; selR = c * 0.80f }
                val knob = at(selDeg, selR)
                drawLine(p.accent, androidx.compose.ui.geometry.Offset(c, c), knob, strokeWidth = 2.dp.toPx())
                drawCircle(p.accent, 4.dp.toPx(), androidx.compose.ui.geometry.Offset(c, c))
                drawCircle(p.accent, 18.dp.toPx(), knob)
                fun label(t: String, o: androidx.compose.ui.geometry.Offset, on: Boolean, small: Boolean) {
                    val r = measurer.measure(t, (if (small) Type.small else Type.body).copy(color = if (on) p.onAccent else if (small) p.muted else p.fg))
                    drawText(r, topLeft = androidx.compose.ui.geometry.Offset(o.x - r.size.width / 2f, o.y - r.size.height / 2f))
                }
                if (hours) for (h in 0..23) {
                    val inner = h == 0 || h > 12
                    label(if (inner) "%02d".format(h) else "$h", at((h % 12) * 30.0, if (inner) c * 0.52f else c * 0.80f), h == time.hour, inner)
                } else for (m in 0 until 60 step 5) label("%02d".format(m), at(m * 6.0, c * 0.80f), m == time.minute / 5 * 5, false)
            })
        Text("Done", style = Type.label, color = p.accent, modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(8.dp)).clickable(onClick = onDone).padding(8.dp))
    }
}

/**
 * Hours and minutes on two scrolling wheels; the middle row is the time, on a soft band (Settings › Reminders ›
 * Pick times with: Wheel). Each wheel goes round and round.
 */
@Composable
private fun TimeWheel(time: LocalTime, onChange: (LocalTime) -> Unit) {
    val p = LocalPalette.current
    val rowH = 44.dp
    Box(Modifier.fillMaxWidth().height(rowH * 5).testTag("time-wheel"), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(rowH).clip(RoundedCornerShape(22.dp)).background(p.s1))
        Row(Modifier.fillMaxWidth()) {
            Wheel(24, time.hour, Modifier.weight(1f), rowH) { onChange(time.withHour(it)) }
            Wheel(60, time.minute, Modifier.weight(1f), rowH) { onChange(time.withMinute(it)) }
        }
    }
}

@Composable
private fun Wheel(count: Int, value: Int, modifier: Modifier, rowH: androidx.compose.ui.unit.Dp, onPick: (Int) -> Unit) {
    val p = LocalPalette.current
    val laps = 200
    val start = count * (laps / 2) + value - 2
    val list = androidx.compose.foundation.lazy.rememberLazyListState(start)
    val fling = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(list)
    val centre by remember { androidx.compose.runtime.derivedStateOf { (list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset > 0) 3 else 2) % count } }
    androidx.compose.runtime.LaunchedEffect(list.isScrollInProgress) { if (!list.isScrollInProgress && centre != value) onPick(centre) }
    androidx.compose.foundation.lazy.LazyColumn(modifier.height(rowH * 5), state = list, flingBehavior = fling, horizontalAlignment = Alignment.CenterHorizontally) {
        items(count * laps) { i ->
            val v = i % count
            val dist = kotlin.math.abs(i - (list.firstVisibleItemIndex + 2))
            Box(Modifier.height(rowH).fillMaxWidth().clickable { onPick(v) }, contentAlignment = Alignment.Center) {
                Text("%02d".format(v), style = if (dist == 0) Type.title else Type.body, color = if (dist == 0) p.accent else p.fg.copy(alpha = if (dist == 1) 0.85f else 0.45f))
            }
        }
    }
}

/** A month to pick a day from, with arrows for the months before and after. */
@Composable
private fun MonthGrid(selected: LocalDate, onPick: (LocalDate) -> Unit) {
    val p = LocalPalette.current
    var month by remember { mutableStateOf(YearMonth.from(selected)) }
    val today = LocalDate.now()
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("month-grid")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.chevronLeft, "Previous month", size = 32.dp) { month = month.minusMonths(1) }
            Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), style = Type.label, color = p.fg, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            IconButton(Icons.chevronRight, "Next month", size = 32.dp) { month = month.plusMonths(1) }
        }
        Row(Modifier.fillMaxWidth()) { listOf("M", "T", "W", "T", "F", "S", "S").forEach { Text(it, style = Type.small, color = p.muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) } }
        val first = month.atDay(1)
        val lead = first.dayOfWeek.value - 1
        val days = month.lengthOfMonth()
        for (week in 0 until (lead + days + 6) / 7) Row(Modifier.fillMaxWidth()) {
            for (d in 0..6) {
                val n = week * 7 + d - lead + 1
                Box(Modifier.weight(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                    if (n in 1..days) {
                        val day = month.atDay(n)
                        val on = day == selected
                        Box(Modifier.size(34.dp).clip(CircleShape).background(if (on) p.accent else Color.Transparent)
                            .then(if (day == today && !on) Modifier.border(1.dp, p.accent, CircleShape) else Modifier)
                            .clickable { onPick(day) }, contentAlignment = Alignment.Center) {
                            Text("$n", style = Type.body, color = if (on) p.onAccent else if (day.isBefore(today)) p.muted else p.fg)
                        }
                    }
                }
            }
        }
    }
}
