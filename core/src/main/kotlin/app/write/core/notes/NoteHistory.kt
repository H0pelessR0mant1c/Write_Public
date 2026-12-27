package app.write.core.notes

import app.write.core.model.Note
import app.write.core.store.EncryptedStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One earlier version of a note: when it was put aside, and the note as it was. [device] is the id of the device that
 * kept it (1.6.9; empty for older versions), so History can say where a synced version came from.
 */
@Serializable
data class NoteVersion(val at: Long, val note: Note, val why: String = "", val device: String = "")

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
    /** This device's id, stamped on the versions it keeps. */
    @Volatile var deviceId: () -> String = { "" }

    @Synchronized fun versions(noteId: String): List<NoteVersion> = read(noteId).list.sortedByDescending { it.at }

    /** Called as [old] is replaced by [new]: keeps [old] if enough time has passed or a lot is being lost. */
    @Synchronized fun capture(old: Note, new: Note, fromSync: Boolean = false) {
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
        write(old.id, prune(list + NoteVersion(clock(), old, why, deviceId()), new.updatedAt.coerceAtLeast(old.updatedAt)))
        trimBySize()
    }

    /** Puts [current] aside, then gives back the version from [at] for the note to become (so a restore can be undone). */
    @Synchronized fun restore(current: Note, at: Long): Note? {
        val v = read(current.id).list.firstOrNull { it.at == at } ?: return null
        val list = read(current.id).list
        if (list.none { it.note.blocks == current.blocks && it.note.title == current.title })
            write(current.id, list + NoteVersion(clock(), current, "Before a restore", deviceId()))
        return current.copy(title = v.note.title, blocks = v.note.blocks)
    }

    @Synchronized fun forget(noteId: String) = store.delete(COLLECTION, noteId)

    /**
     * Deletes every version. The time is remembered and passed on when syncing (1.6.9), so your other devices clear
     * theirs too and nothing cleared comes back from them.
     */
    @Synchronized fun clear() {
        store.all(COLLECTION).keys.forEach { store.delete(COLLECTION, it) }
        store.put(META, CLEARED, clock().coerceAtLeast(clearedAt() + 1).toString())
    }

    /** When history was last cleared on any of your devices (0: never). Versions from before then are never kept. */
    @Synchronized fun clearedAt(): Long = store.get(META, CLEARED)?.toLongOrNull() ?: 0L

    /** Another device cleared its history at [at]: versions from before then go here too. */
    @Synchronized fun clearedElsewhere(at: Long) {
        if (at <= clearedAt()) return
        store.put(META, CLEARED, at.toString())
        for (id in store.all(COLLECTION).keys) {
            val kept = read(id).list.filter { it.at > at }
            if (kept.isEmpty()) store.delete(COLLECTION, id) else write(id, kept)
        }
    }

    // ---- syncing history between your devices (1.6.9) ----

    /** Notes that have any history. */
    @Synchronized fun noteIds(): Set<String> = store.all(COLLECTION).keys.toSet()

    /** Every version kept for [noteId], oldest first, for sending to another of your devices. */
    @Synchronized fun exportVersions(noteId: String): List<NoteVersion> = read(noteId).list.sortedBy { it.at }

    /**
     * Folds another device's versions of [noteId] into this one's. Nothing kept here is dropped by a merge: the result
     * is both lists together, the same content kept once (with its earliest time, so both devices end up alike), then
     * this device's own history settings applied, as for any version. [lastChange] is the note's last change here.
     * Returns how many versions were new.
     */
    @Synchronized fun merge(noteId: String, incoming: List<NoteVersion>, lastChange: Long?): Int {
        val cleared = clearedAt()
        val mine = read(noteId).list
        val all = (mine + incoming.filter { it.at > cleared })
        val byContent = LinkedHashMap<Pair<String, List<app.write.core.model.Block>>, NoteVersion>()
        for (v in all) {
            val k = v.note.title to v.note.blocks
            val have = byContent[k]
            if (have == null || v.at < have.at || (v.at == have.at && v.why.isNotEmpty() && have.why.isEmpty())) byContent[k] = v
        }
        val merged = byContent.values.sortedBy { it.at }
        val added = merged.count { v -> mine.none { it.note.title == v.note.title && it.note.blocks == v.note.blocks } }
        if (merged.map { it.at to it.note.blocks } == mine.sortedBy { it.at }.map { it.at to it.note.blocks }) return 0
        val kept = prune(merged, lastChange ?: merged.maxOfOrNull { it.at } ?: 0L)
        if (kept.isEmpty()) store.delete(COLLECTION, noteId) else write(noteId, kept)
        trimBySize()
        return added
    }

    /** Space history takes up, roughly (its records before encryption). */
    fun size(): Long = store.all(COLLECTION).values.sumOf { it.length.toLong() }

    /** Pictures and files earlier versions still use, so they aren't deleted while a version could bring them back. */
    fun blobRefs(): Set<String> = store.all(COLLECTION).values.flatMapTo(HashSet()) { body ->
        runCatching { json.decodeFromString(Versions.serializer(), body) }.getOrNull()?.list?.flatMap { it.note.blobRefs() }.orEmpty()
    }

    /** Applies the policy to every note's history (after the setting changes). */
    @Synchronized fun applyPolicy(lastChange: (String) -> Long?) {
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
        private const val META = "history-meta"
        private const val CLEARED = "cleared"
        /** A version at most every five minutes while you edit. */
        const val INTERVAL = 5 * 60_000L
        const val DAY = 24 * 60 * 60_000L
    }
}
