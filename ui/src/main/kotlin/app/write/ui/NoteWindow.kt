package app.write.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * A note in a window of its own (Windows): the same editor as the main window. Closes itself if the library locks or
 * the note is deleted; a [jot] note left empty is removed when its window closes.
 */
@Composable
fun NoteWindow(state: AppState, platform: Platform, noteId: String, jot: Boolean, onClose: () -> Unit) {
    val dynamic = remember(platform) { platform.dynamicPalette() }
    CompositionLocalProvider(LocalPlatform provides platform) {
        WriteTheme(state.uiPrefs, dynamic) { Zoomed(state.uiPrefs.zoom) {
            val p = LocalPalette.current
            val session = state.session
            if (session == null) { LaunchedEffect(Unit) { onClose() }; return@Zoomed }
            val repo = session.notes
            val notes by repo.notes.collectAsState()
            val books by repo.notebooks.collectAsState()
            val note = notes[noteId]
            if (note == null || note.isTrashed) { LaunchedEffect(Unit) { onClose() }; return@Zoomed }
            val ed = remember(noteId) { EditorState(repo, note) }
            var reminder by remember { mutableStateOf(false) }
            var notice by remember { mutableStateOf<String?>(null) }
            DisposableEffect(ed) {
                onDispose {
                    if (state.session?.isOpen == true) {
                        ed.flush()
                        // A Quick jot left empty isn't kept.
                        if (jot) repo.get(noteId)?.let { n -> if (n.title.isBlank() && n.blocks.all { b -> b is app.write.core.model.Block.Paragraph && b.text.isBlank() }) { repo.moveToTrash(n.id); repo.purge(n.id) } }
                    }
                }
            }
            CompositionLocalProvider(LocalRepo provides repo) {
                Box(Modifier.fillMaxSize().background(p.bg).pointerInput(Unit) {
                    awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); state.touch() } }
                }) {
                    EditorPane(state, ed, books, compact = jot, onBack = null, onNotice = { notice = it },
                        onTrash = { ed.flush(); repo.moveToTrash(noteId); onClose() },
                        onReminder = { ed.flush(); reminder = true },
                        onRead = { ed.reading = !ed.reading }, onScan = {}, inWindow = true)
                    if (reminder) ReminderDialog(ed.note.reminder, onDismiss = { reminder = false }, onSet = { r ->
                        reminder = false; ed.setReminder(r); state.refreshReminders(); notice = if (r != null) "Reminder set for ${fullTime(r.at)}." else "Reminder removed."
                    })
                    notice?.let { n ->
                        LaunchedEffect(n) { delay(4_000); notice = null }
                        Box(Modifier.align(Alignment.BottomCenter)) { Toast(n, Modifier) }
                    }
                }
            }
        } }
    }
}
