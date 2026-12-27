package app.write.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.write.core.notes.NoteRepository
import app.write.core.notes.NoteVersion
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** When a version was put aside, in words: "Today 14:05", "Yesterday 09:12", "Mon 3 Dec 18:40". */
private fun versionTime(at: Long): String {
    val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val days = java.time.temporal.ChronoUnit.DAYS.between(t.toLocalDate(), java.time.LocalDate.now())
    val hm = t.format(DateTimeFormatter.ofPattern("HH:mm"))
    return when (days) { 0L -> "Today $hm"; 1L -> "Yesterday $hm"; else -> t.format(DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.UK)) + " $hm" }
}

/**
 * A note's history: its earlier versions, newest first, each with a preview; open one to read it in full and restore
 * it. Restoring keeps what the note is now as a version too, so a restore can be undone the same way.
 */
@Composable
fun NoteHistorySheet(repo: NoteRepository, noteId: String, onRestore: (Long) -> Unit, onClose: () -> Unit, deviceName: (String) -> String? = { null }) {
    val p = LocalPalette.current
    val notes by repo.notes.collectAsState()
    val versions = remember(notes[noteId]?.updatedAt) { repo.history.versions(noteId) }
    var open by remember { mutableStateOf<NoteVersion?>(null) }
    var confirm by remember { mutableStateOf(false) }
    LocalPlatform.current.BackHandler(true) { if (open != null) { open = null; confirm = false } else onClose() }
    Popup(onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(indication = null, interactionSource = null, onClick = onClose), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(16.dp).widthIn(max = 520.dp).heightIn(max = 780.dp).clip(RoundedCornerShape(16.dp)).background(p.bg).border(1.dp, p.line, RoundedCornerShape(16.dp))
                .clickable(indication = null, interactionSource = null) {}.padding(18.dp).testTag("note-history")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (open != null) IconButton(Icons.back, "All versions", size = 34.dp) { open = null; confirm = false }
                    Text(if (open == null) "History" else versionTime(open!!.at), style = Type.h2, color = p.fg, modifier = Modifier.weight(1f).padding(start = if (open != null) 6.dp else 0.dp))
                    IconButton(Icons.close, "Close", size = 34.dp, onClick = onClose)
                }
                val v = open
                if (v == null) {
                    Text("Earlier versions of this note, from all your devices. Restoring one keeps what's here now as a version too.",
                        style = Type.small, color = p.muted, modifier = Modifier.padding(bottom = 8.dp))
                    if (versions.isEmpty()) Text("No earlier versions yet. One is kept every few minutes while you write, and always before a lot is removed at once.",
                        style = Type.body, color = p.muted, modifier = Modifier.padding(vertical = 12.dp))
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        versions.forEach { ver ->
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.s1).clickable { open = ver }.padding(12.dp).testTag("history-version")) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    // Kept on another of your devices: say which (by its name here, nickname first).
                                    val from = ver.device.takeIf { it.isNotEmpty() }?.let(deviceName)
                                    Text(versionTime(ver.at) + (from?.let { " · on $it" } ?: ""), style = Type.label, color = p.fg, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${ver.note.plainText().split(Regex("\\s+")).count { it.isNotBlank() }} words", style = Type.small, color = p.muted)
                                }
                                if (ver.why.isNotEmpty()) Text(ver.why, style = Type.small, color = p.accent)
                                Text(listOf(ver.note.title, ver.note.plainText()).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "(Empty)" },
                                    style = Type.small, color = p.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                } else {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                        if (v.note.title.isNotBlank()) Text(v.note.title, style = Type.title, color = p.fg)
                        Text(v.note.plainText().ifBlank { "(No text: pictures or drawings only)" }, style = Type.body, color = p.fg, modifier = Modifier.padding(top = 6.dp))
                    }
                    if (!confirm) PrimaryButton("Restore this version", modifier = Modifier.fillMaxWidth().testTag("history-restore")) { confirm = true }
                    else {
                        Text("The note goes back to this. What it is now stays in History, so you can change your mind.", style = Type.small, color = p.muted, modifier = Modifier.padding(bottom = 8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton("Restore", modifier = Modifier.testTag("history-restore-confirm")) { onRestore(v.at); onClose() }
                            SecondaryButton("Cancel") { confirm = false }
                        }
                    }
                }
            }
        }
    }
}
