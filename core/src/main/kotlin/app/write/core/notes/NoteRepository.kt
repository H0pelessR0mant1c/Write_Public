package app.write.core.notes

import app.write.core.crypto.Rng
import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.Notebook
import app.write.core.search.Search
import app.write.core.search.SearchHit
import app.write.core.store.EncryptedStore
import app.write.core.store.Tombstones
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json

/** Notes and notebooks for one unlocked library. All reads come from memory; every change is written encrypted. */
class NoteRepository(private val store: EncryptedStore, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; classDiscriminator = "t" }

    private val _notes = MutableStateFlow<Map<String, Note>>(emptyMap())
    private val _notebooks = MutableStateFlow<Map<String, Notebook>>(emptyMap())
    val notes: StateFlow<Map<String, Note>> = _notes.asStateFlow()
    val notebooks: StateFlow<Map<String, Notebook>> = _notebooks.asStateFlow()

    val tombstones = Tombstones(store, NOTES, clock)
    /** Earlier versions of each note, for rolling one back. */
    val history = NoteHistory(store, clock)
    /** 1.6.10: days of the week and ticked days for repeating reminders, kept beside their notes. */
    val reminderExtras = ReminderExtras(store, clock)
    val bookTombstones = Tombstones(store, BOOKS, clock)

    /** Records that couldn't be parsed (e.g. written by a newer version). Kept on disk untouched. */
    val skipped = mutableListOf<String>()

    init {
        _notes.value = store.all(NOTES).mapNotNull { (id, body) -> parse(id) { json.decodeFromString(Note.serializer(), body) } }.associateBy { it.id }
        _notebooks.value = store.all(BOOKS).mapNotNull { (id, body) -> parse(id) { json.decodeFromString(Notebook.serializer(), body) } }.associateBy { it.id }
    }

    private inline fun <T : Any> parse(id: String, f: () -> T): T? = try { f() } catch (e: Exception) { skipped += id; null }

    // ---- notes ----

    fun active(): List<Note> = _notes.value.values.filter { !it.isTrashed }

    /** Notes as pages: everything active except reminders that stand on their own. */
    fun pages(): List<Note> = _notes.value.values.filter { !it.isTrashed && !it.reminderOnly }
        .sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.updatedAt })

    fun trash(): List<Note> = _notes.value.values.filter { it.isTrashed }.sortedByDescending { it.trashedAt }

    fun inNotebook(id: String?): List<Note> = active().filter { it.notebookId == id }

    fun get(id: String): Note? = _notes.value[id]

    fun create(title: String = "", blocks: List<Block> = emptyList(), notebookId: String? = null): Note {
        val now = clock()
        val n = Note(id = Rng.id(), title = title, blocks = blocks, notebookId = notebookId?.also { requireNotebook(it) }, createdAt = now, updatedAt = now)
        save(n)
        return n
    }

    /** Saves [note] as edited. Bumps updatedAt only if something actually changed. */
    fun update(note: Note): Note {
        val old = _notes.value[note.id] ?: throw NoSuchElementException("note not found")
        note.notebookId?.let { requireNotebook(it) }
        val candidate = note.copy(createdAt = old.createdAt, updatedAt = old.updatedAt)
        if (candidate == old) return old
        val n = candidate.copy(updatedAt = maxOf(clock(), old.updatedAt + 1))
        try { history.capture(old, n) } catch (_: Exception) { }   // history never stops a save
        save(n)
        return n
    }

    fun moveToTrash(id: String) { get(id)?.takeIf { !it.isTrashed }?.let { save(touch(it.copy(trashedAt = clock()))) } }

    fun restore(id: String) {
        val n = get(id)?.takeIf { it.isTrashed } ?: return
        save(touch(n.copy(trashedAt = null, notebookId = n.notebookId?.takeIf { it in _notebooks.value })))
    }

    /** Permanently deletes a trashed note and any attachments nothing else uses. */
    fun purge(id: String) {
        val n = get(id) ?: return
        require(n.isTrashed) { "only notes in the trash can be deleted permanently" }
        store.delete(NOTES, id)
        _notes.update { it - id }
        tombstones.add(id)
        history.forget(id)
        reminderExtras.forget(id)
        collectBlobs(n.blobRefs())
    }

    /** Trash keeps notes for 30 days, like Honor/Huawei Notes. */
    fun purgeExpired(maxAgeMillis: Long = 30L * 24 * 60 * 60 * 1000) {
        val cutoff = clock() - maxAgeMillis
        trash().filter { (it.trashedAt ?: Long.MAX_VALUE) < cutoff }.forEach { purge(it.id) }
    }

    fun search(q: String): List<SearchHit> = Search.query(pages(), q)

    /** Brings a note back to how it was at [at] (what it is now becomes a version too, so this can be undone). */
    fun restoreVersion(id: String, at: Long): Note? {
        val cur = get(id) ?: return null
        val back = history.restore(cur, at) ?: return null
        return update(back)
    }

    // ---- attachments ----

    val blobIndex = BlobIndex(store)

    fun putBlob(bytes: ByteArray): String = store.putBlob(bytes).also { blobIndex.record(it, bytes) }
    fun getBlob(id: String): ByteArray? = store.getBlob(id)

    private fun collectBlobs(candidates: Set<String>) {
        if (candidates.isEmpty()) return
        // Pictures an earlier version still uses stay, so rolling back brings them back too.
        val used = _notes.value.values.flatMapTo(HashSet()) { it.blobRefs() } + _notebooks.value.values.flatMap { it.blobRefs() } + history.blobRefs()
        candidates.filter { it !in used }.forEach { store.deleteBlob(it); blobIndex.forget(it) }
    }

    // ---- notebooks ----

    fun notebookList(): List<Notebook> = _notebooks.value.values.sortedWith(compareBy<Notebook> { it.order }.thenBy { it.createdAt })

    fun createNotebook(name: String, color: String = "#8A3329"): Notebook {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "name required" }
        val now = clock()
        val b = Notebook(id = Rng.id(), name = clean.take(80), color = color, order = (_notebooks.value.values.maxOfOrNull { it.order } ?: -1) + 1, createdAt = now, updatedAt = now)
        saveBook(b)
        return b
    }

    /** Creates a notebook from a design made in the notebook studio (its id, order and times are assigned here). */
    fun createNotebook(design: Notebook): Notebook {
        val clean = design.name.trim()
        require(clean.isNotEmpty()) { "name required" }
        val now = clock()
        val b = design.copy(id = Rng.id(), name = clean.take(80), order = (_notebooks.value.values.maxOfOrNull { it.order } ?: -1) + 1, createdAt = now, updatedAt = now)
        saveBook(b)
        return b
    }

    fun updateNotebook(b: Notebook) {
        val old = _notebooks.value[b.id] ?: throw IllegalArgumentException("notebook not found")
        require(b.name.isNotBlank()) { "name required" }
        val n = b.copy(name = b.name.trim().take(80), createdAt = old.createdAt, updatedAt = old.updatedAt)
        if (n == old) return
        saveBook(n.copy(updatedAt = maxOf(clock(), old.updatedAt + 1)))
    }

    /** Deleting a notebook never deletes notes: they move to Unsorted. */
    fun deleteNotebook(id: String) {
        if (id !in _notebooks.value) return
        _notes.value.values.filter { it.notebookId == id }.forEach { save(touch(it.copy(notebookId = null))) }
        store.delete(BOOKS, id)
        _notebooks.update { it - id }
        bookTombstones.add(id)
    }

    /** A change made by Write itself (trash, restore, move) still counts as a change for sync. */
    private fun touch(n: Note) = n.copy(updatedAt = maxOf(clock(), n.updatedAt + 1))

    private fun requireNotebook(id: String) = require(id in _notebooks.value) { "notebook not found" }

    private fun save(n: Note) {
        store.put(NOTES, n.id, json.encodeToString(Note.serializer(), n))
        _notes.update { it + (n.id to n) }
    }

    private fun saveBook(b: Notebook) {
        store.put(BOOKS, b.id, json.encodeToString(Notebook.serializer(), b))
        _notebooks.update { it + (b.id to b) }
    }

    // ---- sync support ----

    /** Writes a note that arrived from a paired device, as is (its own timestamps). */
    internal fun applyFromSync(n: Note) {
        val fixed = n.copy(notebookId = n.notebookId?.takeIf { it in _notebooks.value })
        _notes.value[n.id]?.let { old -> try { history.capture(old, fixed, fromSync = true) } catch (_: Exception) { } }
        save(fixed)
        tombstones.remove(n.id)
    }

    internal fun applyBookFromSync(b: Notebook) { saveBook(b); bookTombstones.remove(b.id) }

    internal fun deleteFromSync(id: String, at: Long) {
        val n = _notes.value[id]
        // Deleted for good on another device: its history goes too (as when a note is deleted for good here).
        history.forget(id)
        reminderExtras.forget(id)
        if (n != null) { store.delete(NOTES, id); _notes.update { it - id }; collectBlobs(n.blobRefs()) }
        tombstones.add(id, at)
    }

    internal fun deleteBookFromSync(id: String, at: Long) {
        if (id in _notebooks.value) {
            _notes.value.values.filter { it.notebookId == id }.forEach { save(touch(it.copy(notebookId = null))) }
            store.delete(BOOKS, id); _notebooks.update { it - id }
        }
        bookTombstones.add(id, at)
    }

    /** Saves a copy of [n] under a new ID (used when the same note was edited on two devices). */
    internal fun saveConflictCopy(n: Note, from: String): Note {
        val c = n.copy(id = Rng.id(), title = "${n.title.ifBlank { "Untitled" }} (conflict: $from)", updatedAt = maxOf(clock(), n.updatedAt + 1))
        save(c)
        return c
    }

    companion object {
        const val NOTES = "notes"
        const val BOOKS = "notebooks"
    }
}
