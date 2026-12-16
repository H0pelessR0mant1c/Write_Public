package app.write.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.write.core.Library
import app.write.core.crypto.Rng
import app.write.core.importer.ImportPart
import app.write.core.importer.ImportedNote
import app.write.core.importer.Importer
import app.write.core.model.Block
import app.write.core.vault.SecretScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class ImportOutcome(val notes: Int, val pictures: Int, val skipped: List<String>, val warnings: List<String>, val secrets: Int, val notebook: String)

/** Stores imported notes in a new notebook, compressing pictures the same way as adding them by hand. */
object NoteImport {
    fun store(session: Library.Session, platform: Platform, notes: List<ImportedNote>, skipped: List<String>, warnings: List<String>): ImportOutcome {
        val repo = session.notes
        val bookName = "Imported " + DateTimeFormatter.ofPattern("d MMM").format(LocalDate.now())
        val book = repo.notebookList().firstOrNull { it.name == bookName } ?: repo.createNotebook(bookName, "#3F4650")
        var pics = 0
        val warn = warnings.toMutableList()
        val created = notes.map { n ->
            val blocks = n.parts.mapNotNull { part ->
                when (part) {
                    is ImportPart.B -> part.block
                    is ImportPart.Picture -> try {
                        val c = platform.compressImage(part.bytes)
                        pics++
                        Block.Image(Rng.id(), repo.putBlob(c.bytes), c.width, c.height, part.caption.take(300))
                    } catch (_: Exception) {
                        // Not a picture Write can show: keep it as an attached file instead of losing it.
                        Block.Attachment(Rng.id(), repo.putBlob(part.bytes), part.name.ifBlank { "picture" }, "application/octet-stream", part.bytes.size.toLong())
                    }
                    is ImportPart.File -> Block.Attachment(Rng.id(), repo.putBlob(part.bytes), part.name, part.mime, part.bytes.size.toLong())
                }
            }
            repo.create(n.title, blocks, book.id)
        }
        val secrets = SecretScanner.scan(created).size
        return ImportOutcome(created.size, pics, skipped, warn, secrets, bookName)
    }
}

@Composable
fun ImportSection(state: AppState, session: Library.Session) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ImportOutcome?>(null) }
    Text("Bring notes in from Honor Notes, Huawei Notes or anywhere else: Word (.docx), HTML, TXT, Markdown, Honor .hdoc files, or a ZIP of them. " +
        "Pictures are compressed and checklists become real checklists. Everything is read on this device.", style = Type.small, color = p.muted)
    Spacer(Modifier.height(8.dp))
    Pill(busy ?: "Import notes…", enabled = busy == null) {
        scope.launch {
            val files = platform.pickMany(PickKind.IMPORT)
            if (files.isEmpty()) return@launch
            busy = "Importing…"; result = null
            try {
                result = withContext(Dispatchers.Default) {
                    val all = ArrayList<ImportedNote>(); val skipped = ArrayList<String>(); val warnings = ArrayList<String>()
                    for (f in files) {
                        try {
                            val bytes = Pictures.readLimited(f.open(), Importer.MAX_FILE)
                            val r = Importer.read(f.name, bytes)
                            all += r.notes; skipped += r.skipped; warnings += r.warnings
                        } catch (_: TooLarge) { warnings += "${f.name} is too large" } catch (_: Exception) { warnings += "${f.name} couldn't be read" }
                    }
                    NoteImport.store(session, platform, all, skipped, warnings)
                }
            } finally { busy = null }
        }
    }
    result?.let { r ->
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Imported ${r.notes} note" + (if (r.notes == 1) "" else "s") + (if (r.pictures > 0) " and ${r.pictures} picture" + (if (r.pictures == 1) "" else "s") else "") + " into “${r.notebook}”.", style = Type.body, color = p.fg)
            if (r.skipped.isNotEmpty()) Text("Skipped: " + r.skipped.take(10).joinToString(", ") + if (r.skipped.size > 10) " and ${r.skipped.size - 10} more" else "", style = Type.small, color = p.muted)
            r.warnings.take(10).forEach { Text("· $it", style = Type.small, color = p.warn) }
            if (r.secrets > 0) Text("${r.secrets} line" + (if (r.secrets == 1) "" else "s") + " in these notes look like passwords or PINs. Vault › Find in notes lets you move them, one at a time.", style = Type.small, color = p.accent)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Pill("OK") { result = null } }
        }
    }
}
