package app.write.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.write.core.Library
import app.write.core.link.InboxItem
import app.write.link.Delivery
import app.write.link.ItemState

/** Tests only: show the Lara settings in the desktop harness, to take their picture. */
@Volatile var showLaraSettings = false

/** "2 from Lara": at the top of the notes when something she added is waiting to be kept or undone. */
@Composable
fun LaraBanner(state: AppState, session: Library.Session) {
    val lara = state.lara ?: return
    @Suppress("UNUSED_VARIABLE") val tick = state.laraTick
    val waiting = remember(state.laraTick, session.notes.notes.value) { lara.waiting(session) }
    var open by remember { mutableStateOf(false) }
    val p = LocalPalette.current
    if (waiting > 0) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(p.s1).clickable { open = true }
        .padding(horizontal = 14.dp, vertical = 10.dp).testTag("lara-banner"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (waiting == 1) "1 from Lara" else "$waiting from Lara", style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = p.fg)
            Text("Keep or undo what she added.", style = Type.small, color = p.muted)
        }
        Pill("Review", on = true) { open = true }
    }
    if (open) LaraInboxSheet(state, session) { open = false }
}

/**
 * From Lara: everything Lara added, newest first, with where it stands. New ones can be kept (they're Boss's from
 * then on, and Lara can't take them back) or undone (taken out, and Lara is told).
 */
@Composable
fun LaraInboxSheet(state: AppState, session: Library.Session, onClose: () -> Unit) {
    val lara = state.lara ?: return
    val p = LocalPalette.current
    var tick by remember { mutableIntStateOf(0) }
    val items = remember(tick, state.laraTick) { lara.items(session) }
    Popup(onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(indication = null, interactionSource = null, onClick = onClose), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(16.dp).widthIn(max = 520.dp).heightIn(max = 760.dp).clip(RoundedCornerShape(16.dp)).background(p.bg).border(1.dp, p.line, RoundedCornerShape(16.dp))
                .clickable(indication = null, interactionSource = null) {}.padding(18.dp).testTag("lara-inbox")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("From Lara", style = Type.h2, color = p.fg, modifier = Modifier.weight(1f))
                    IconButton(Icons.close, "Close", size = 34.dp, onClick = onClose)
                }
                Text("What Lara added. Keep it and it's yours (she can't take it back); undo it and it's taken out, and she's told.",
                    style = Type.small, color = p.muted, modifier = Modifier.padding(bottom = 8.dp))
                if (items.isEmpty()) Text("Nothing from Lara yet.", style = Type.body, color = p.muted, modifier = Modifier.padding(vertical = 12.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { item -> LaraRow(item, onKeep = { lara.keep(item.id); state.laraTick++; tick++ }, onUndo = { lara.undoByBoss(item.id, session); state.laraChanged(); tick++ }) }
                }
            }
        }
    }
}

@Composable
private fun LaraRow(item: InboxItem, onKeep: () -> Unit, onUndo: () -> Unit) {
    val p = LocalPalette.current
    val gone = item.state == ItemState.UNDONE || item.state == ItemState.DELETED
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.s1).padding(12.dp).testTag("lara-item"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).heightIn(min = 34.dp).clip(RoundedCornerShape(2.dp)).background(if (gone) p.line else p.accent))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("by Lara · " + stateLabel(item), style = Type.small, color = if (gone) p.muted else p.accent)
            Text(item.title.ifBlank { "Untitled" }, style = Type.label, color = if (gone) p.muted else p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textDecoration = if (gone) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
            Text(item.detail, style = Type.small, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (item.state == ItemState.NEW) {
            Spacer(Modifier.width(6.dp))
            Box(Modifier.testTag("lara-keep")) { Pill("Keep") { onKeep() } }
        }
        if (!gone) {
            Spacer(Modifier.width(6.dp))
            Box(Modifier.testTag("lara-undo")) { Pill("Undo") { onUndo() } }
        }
    }
}

private fun stateLabel(item: InboxItem): String = when {
    item.delivery == Delivery.QUEUED && item.state == ItemState.NEW -> "waiting for Write to open"
    else -> when (item.state) {
        ItemState.NEW -> "new"; ItemState.KEPT -> "kept"; ItemState.EDITED -> "you changed it"; ItemState.MOVED -> "you moved it"
        ItemState.DONE -> "done"; ItemState.UNDONE -> "undone"; ItemState.DELETED -> "you deleted it"
    }
}

/**
 * Settings › Devices › Lara: shown only when Lara's app is on this phone. Off until turned on; while off, Write
 * refuses everything she asks.
 */
@Composable
fun LaraSettings(state: AppState, session: Library.Session) {
    val platform = LocalPlatform.current
    val installed = remember { platform.laraInstalled() } || showLaraSettings
    if (!installed || state.lara == null) return
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val ui = state.uiPrefs
    Spacer(Modifier.padding(top = 8.dp))
    Text("LARA", style = Type.label, color = p.muted)
    Group {
        SettingRow("Let Lara add to Write", detail = if (ui.laraAllowed) "She can add notes, to-dos and reminders, take back what she added until you change it, and hear how they stand. She can't read, change or delete anything else."
            else "Off: Write refuses everything Lara's app asks. Turn it on to let her add notes, to-dos and reminders.") {
            Box(Modifier.testTag("lara-allow")) { Switch(ui.laraAllowed) { v -> state.setUi { it.copy(laraAllowed = v) } } }
        }
        SettingRow("From Lara", detail = "What she added, to keep or undo.") {
            Box(Modifier.testTag("lara-open")) { Pill("Open") { open = true } }
        }
    }
    Text("Only Lara's own app, signed with her key, can reach Write, on this phone and nowhere else: no network, no server. While Write is locked her requests wait, sealed, and go in when you open it; her reminders still ring.",
        style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
    if (open) LaraInboxSheet(state, session) { open = false }
}
