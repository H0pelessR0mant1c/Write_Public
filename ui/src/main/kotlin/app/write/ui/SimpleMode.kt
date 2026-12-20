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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Simple mode: "a kayak, not a yacht". The same Write, quieter: notes and to-dos (with the planner and the vault as
 * optional tabs), nothing to tune. It's a view, not a copy: the same screens leave out what Simple doesn't need, so
 * everything else (sharing, note history, pictures, scanning, sync, the encryption) is the same in both, and switching
 * never deletes or moves anything. Designed once and kept steady: new features arrive in Everything.
 */
val LocalSimple = androidx.compose.runtime.compositionLocalOf { false }

/** A tab's name: in Simple mode the reminders tab is "To-dos" (checklists and reminders together). */
fun tabLabel(t: Tab, simple: Boolean) = if (simple && t == Tab.REMINDERS) "To-dos" else t.label

/**
 * The first run: Simple or Everything, shown side by side as two small phones. Nothing is picked for you and
 * nothing is "recommended"; Continue waits until one is chosen. The same choice is in Settings at any time.
 */
@Composable
fun ModeChooser(state: AppState) {
    val p = LocalPalette.current
    var pick by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(p.bg).testTag("mode-chooser"), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("How would you like Write?", style = Type.h1, color = p.fg, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text("Pick one. You can change it any time in Settings; nothing is lost.", style = Type.body, color = p.muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ModeCard("simple", "Simple", "Notes and to-dos. Just write.", pick == "simple", Modifier.weight(1f)) { pick = "simple" }
                ModeCard("everything", "Everything", "Notebooks, planner, vault and every setting.", pick == "everything", Modifier.weight(1f)) { pick = "everything" }
            }
            Spacer(Modifier.height(22.dp))
            PrimaryButton("Continue", Modifier.fillMaxWidth().testTag("mode-continue"), enabled = pick != null) {
                val m = pick ?: return@PrimaryButton
                state.updateSecure { it.copy(mode = m) }
            }
        }
    }
}

@Composable
private fun ModeCard(key: String, title: String, line: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(modifier.clip(RoundedCornerShape(18.dp)).border(if (on) 2.dp else 1.dp, if (on) p.accent else p.line, RoundedCornerShape(18.dp))
        .clickable(role = Role.RadioButton, onClick = onClick).semantics { selected = on; contentDescription = "$title: $line" }
        .padding(12.dp).testTag("mode-$key"), horizontalAlignment = Alignment.CenterHorizontally) {
        MiniPhone(simple = key == "simple", on = on)
        Spacer(Modifier.height(10.dp))
        Text(title, style = Type.h2, color = p.fg)
        Text(line, style = Type.small, color = p.muted, textAlign = TextAlign.Center)
    }
}

/** A small drawing of each way: Simple, a quiet list and two tabs; Everything, a fuller screen and five tabs. */
@Composable
private fun MiniPhone(simple: Boolean, on: Boolean) {
    val p = LocalPalette.current
    val ink = if (on) p.accent else p.muted
    Column(Modifier.width(112.dp).height(196.dp).clip(RoundedCornerShape(16.dp)).background(p.s1).border(1.dp, p.line, RoundedCornerShape(16.dp)).padding(9.dp)) {
        Box(Modifier.width(44.dp).height(7.dp).clip(RoundedCornerShape(4.dp)).background(p.fg.copy(alpha = 0.75f)))
        Spacer(Modifier.height(9.dp))
        if (simple) {
            repeat(5) {
                Box(Modifier.fillMaxWidth(0.85f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.fg.copy(alpha = 0.35f)))
                Spacer(Modifier.height(3.dp))
                Box(Modifier.fillMaxWidth(0.55f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(p.fg.copy(alpha = 0.18f)))
                Spacer(Modifier.height(8.dp))
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { repeat(3) { Box(Modifier.width(26.dp).height(7.dp).clip(RoundedCornerShape(4.dp)).background(p.fg.copy(alpha = 0.2f))) } }
            Spacer(Modifier.height(7.dp))
            repeat(3) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    repeat(2) { Box(Modifier.width(42.dp).height(30.dp).clip(RoundedCornerShape(5.dp)).background(p.fg.copy(alpha = 0.16f))) }
                }
                Spacer(Modifier.height(5.dp))
            }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)).background(p.bg).padding(3.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            val n = if (simple) 2 else 5
            repeat(n) { i -> Box(Modifier.width(if (simple) 36.dp else 13.dp).height(7.dp).clip(RoundedCornerShape(4.dp)).background(if (i == 0) ink else p.fg.copy(alpha = 0.2f))) }
        }
    }
}

/**
 * Simple mode: backups on from the start. Until they're on (or "Later"), the notes list asks once. "Turn on" uses the
 * ordinary folder, Documents › Write backups on this device, found in any file manager or File Explorer, no account
 * involved; another folder (a USB drive, an SD card) can be chosen instead. Each backup is encrypted, and a backup on
 * the same device doesn't help if the device is lost, so it says so.
 */
@Composable
fun SimpleBackupAsk(state: AppState) {
    val p = LocalPalette.current
    val prefs = state.securePrefs
    val platform = LocalPlatform.current
    val docs = remember { platform.defaultBackupFolder() }
    if (prefs.autoBackupFolder != null || prefs.simpleBackupAsked || (docs == null && !platform.canPickFolder)) return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun use(token: String) {
        state.updateSecure { it.copy(autoBackupFolder = token, lastAutoBackup = 0, autoBackupError = null, simpleBackupAsked = true) }
        scope.launch { state.autoBackupIfDue(force = true) }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(p.s1).padding(14.dp).testTag("simple-backup-ask")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.archive, p.accent, 18.dp); Spacer(Modifier.width(8.dp))
            Text("Keep a backup", style = Type.label, color = p.fg)
        }
        Text(if (docs != null) "Write saves an encrypted copy of your notes every week in Documents › Write backups on this device. Only you can open it. " +
                "To have one if this device is lost, copy that folder to your computer or a USB drive now and then."
            else "Write saves an encrypted copy of your notes every week to a folder you pick, like a USB drive or an SD card. Only you can open it.",
            style = Type.small, color = p.muted, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (docs != null) PrimaryButton("Turn on", Modifier.testTag("simple-backup-on")) { use(docs) }
            if (platform.canPickFolder) SecondaryButton(if (docs != null) "Another folder…" else "Pick a folder", Modifier.testTag("simple-backup-pick")) {
                scope.launch { platform.pickFolder()?.let { use(it) } }
            }
            SecondaryButton("Later", Modifier.testTag("simple-backup-later")) { state.updateSecure { it.copy(simpleBackupAsked = true) } }
        }
    }
}
