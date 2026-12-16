package app.write.core.notes

import app.write.core.model.Note
import app.write.core.store.EncryptedStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One earlier version of a note: when it was put aside, and the note as it was. */
@Serializable
data class NoteVersion(val at: Long, val note: Note, val why: String = "")

@Serializable
private data class Versions(val list: List<NoteVersion> = emptyList())

/**
 * How long earlier versions are kept: [days] counted back from the note's last change (not from today), or
 * everything ([keepAll]). With a number of days, history is also trimmed by size, oldest first, to [maxBytes].
 */
data class HistoryPolicy(val days: Int = 7, val keepAll: Boolean = false, val maxBytes: Long = 16L * 1024 * 1024)

/**
 * Rolling a note back (1.6.6): earlier versions of each note, encrypted in the library like the note itself. A version
 * is put aside at most every few minutes while you edit, and always just before a big loss (most of the text gone at
 * once, or a sync replacing the note), so a note wiped by accident can be brought back.
 */
class NoteHistory(private val store: EncryptedStore, private val clock: () -> Long) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; classDiscriminator = "t" }
    @Volatile var policy = HistoryPolicy()

    fun versions(noteId: String): List<NoteVersion> = read(noteId).list.sortedByDescending { it.at }

    /** Called as [old] is replaced by [new]: keeps [old] if enough time has passed or a lot is being lost. */
    fun capture(old: Note, new: Note, fromSync: Boolean = false) {
        if (old.blocks == new.blocks && old.title == new.title) return
        if (old.plainText().isBlank() && old.blocks.isEmpty() && old.title.isBlank()) return
        val list = read(old.id).list
        val last = list.maxOfOrNull { it.at } ?: 0L
        val why = when {
            fromSync -> "Before a sync replaced it"
            bigLoss(old, new) -> "Before most of it was removed"
            clock() - last >= INTERVAL -> ""
            else -> return
        }
        // The same content kept twice is pointless.
        if (list.any { it.note.blocks == old.blocks && it.note.title == old.title }) return
        write(old.id, prune(list + NoteVersion(clock(), old, why), new.updatedAt.coerceAtLeast(old.updatedAt)))
        trimBySize()
    }

    /** Puts [current] aside, then gives back the version from [at] for the note to become (so a restore can be undone). */
    fun restore(current: Note, at: Long): Note? {
        val v = read(current.id).list.firstOrNull { it.at == at } ?: return null
        val list = read(current.id).list
        if (list.none { it.note.blocks == current.blocks && it.note.title == current.title })
            write(current.id, list + NoteVersion(clock(), current, "Before a restore"))
        return current.copy(title = v.note.title, blocks = v.note.blocks)
    }

    fun forget(noteId: String) = store.delete(COLLECTION, noteId)

    fun clear() { store.all(COLLECTION).keys.forEach { store.delete(COLLECTION, it) } }

    /** Space history takes up, roughly (its records before encryption). */
    fun size(): Long = store.all(COLLECTION).values.sumOf { it.length.toLong() }

    /** Pictures and files earlier versions still use, so they aren't deleted while a version could bring them back. */
    fun blobRefs(): Set<String> = store.all(COLLECTION).values.flatMapTo(HashSet()) { body ->
        runCatching { json.decodeFromString(Versions.serializer(), body) }.getOrNull()?.list?.flatMap { it.note.blobRefs() }.orEmpty()
    }

    /** Applies the policy to every note's history (after the setting changes). */
    fun applyPolicy(lastChange: (String) -> Long?) {
        for (id in store.all(COLLECTION).keys) {
            val list = read(id).list
            val kept = prune(list, lastChange(id) ?: list.maxOfOrNull { it.at } ?: 0L)
            if (kept.size != list.size) { if (kept.isEmpty()) store.delete(COLLECTION, id) else write(id, kept) }
        }
        trimBySize()
    }

    private fun prune(list: List<NoteVersion>, lastChange: Long): List<NoteVersion> {
        val pol = policy
        if (pol.keepAll) return list
        val from = lastChange - pol.days.coerceAtLeast(1) * DAY
        return list.filter { it.at >= from }
    }

    private fun trimBySize() {
        val pol = policy
        if (pol.keepAll) return
        val all = store.all(COLLECTION)
        var total = all.values.sumOf { it.length.toLong() }
        if (total <= pol.maxBytes) return
        // Oldest versions first, across all notes, until history fits.
        val versions = all.keys.flatMap { id -> read(id).list.map { id to it } }.sortedBy { it.second.at }.toMutableList()
        val byNote = versions.groupBy({ it.first }, { it.second }).mapValues { it.value.toMutableList() }.toMutableMap()
        while (total > pol.maxBytes && versions.isNotEmpty()) {
            val (id, v) = versions.removeAt(0)
            byNote[id]?.remove(v)
            total -= json.encodeToString(NoteVersion.serializer(), v).length
        }
        for ((id, list) in byNote) if (list.isEmpty()) store.delete(COLLECTION, id) else write(id, list)
    }

    private fun bigLoss(old: Note, new: Note): Boolean {
        val a = old.plainText().length; val b = new.plainText().length
        val blocksGone = old.blocks.size >= 4 && new.blocks.size * 2 < old.blocks.size
        return (a >= 40 && b * 2 < a) || blocksGone || (old.blobRefs() - new.blobRefs()).isNotEmpty()
    }

    private fun read(id: String): Versions = store.get(COLLECTION, id)?.let { runCatching { json.decodeFromString(Versions.serializer(), it) }.getOrNull() } ?: Versions()

    private fun write(id: String, list: List<NoteVersion>) = store.put(COLLECTION, id, json.encodeToString(Versions.serializer(), Versions(list.sortedBy { it.at })))

    companion object {
        const val COLLECTION = "history"
        /** A version at most every five minutes while you edit. */
        const val INTERVAL = 5 * 60_000L
        const val DAY = 24 * 60 * 60_000L
    }
}
