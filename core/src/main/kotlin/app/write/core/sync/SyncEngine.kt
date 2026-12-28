package app.write.core.sync

import app.write.core.Library
import app.write.core.devices.Peer
import app.write.core.devices.ThisDevice
import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.Notebook
import app.write.core.notes.BlobIndex
import app.write.core.notes.NoteRepository
import app.write.core.notes.NoteVersion
import kotlinx.serialization.builtins.ListSerializer
import app.write.core.vault.VaultItem
import app.write.core.vault.VaultRepository
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * 1: notes, notebooks, the vault. 2 (1.6.9): note history too. 3 (1.6.10): reminders' chosen days and ticked days
 * ([app.write.core.notes.ReminderExtras]). A device is never sent records its version would ignore, so an older
 * copy of Write isn't sent them again on every sync.
 */
const val SYNC_PROTOCOL = 3

@Serializable
internal sealed interface SyncMsg {
    @Serializable @SerialName("hello")
    data class Hello(val device: ThisDevice, val vault: Boolean, val protocol: Int = 1) : SyncMsg

    @Serializable @SerialName("summary")
    data class Summary(val records: Map<String, Long>, val tombs: Map<String, Long>, val blobs: Set<String>) : SyncMsg

    @Serializable @SerialName("push")
    data class Push(val records: List<WireRecord>, val tombs: Map<String, Long>, val blobs: Int) : SyncMsg

    @Serializable @SerialName("done")
    data class Done(val ok: Boolean = true) : SyncMsg
}

@Serializable
internal data class WireRecord(val key: String, val updatedAt: Long, val body: String)

data class SyncResult(val peerName: String, val received: Int, val sent: Int, val conflicts: Int, val deleted: Int, val blobsIn: Int, val blobsOut: Int) {
    fun describe(): String = buildString {
        if (received == 0 && sent == 0 && deleted == 0) append("Already up to date") else {
            append("$received in, $sent out")
            if (deleted > 0) append(", $deleted removed")
            if (blobsIn + blobsOut > 0) append(", ${blobsIn + blobsOut} attachments")
        }
        if (conflicts > 0) append(" · $conflicts edited on both: kept both copies")
    }
}

/**
 * Two-way merge between this library and a paired device over a [SecureChannel].
 *
 * Every record (note, notebook, vault item) carries its last-change time. Newer wins; a deletion wins over older
 * edits. If the same record was changed on both devices since they last synced, the losing version is kept as a
 * separate "conflict" copy, so no edit is ever lost. Attachments travel only if the other side lacks them
 * (compared by SHA-256 inside the encrypted channel).
 */
class SyncEngine(private val session: Library.Session, private val isBusy: (String) -> Boolean = { false }, private val protocol: Int = SYNC_PROTOCOL) {
    /** Set once both devices say they sync note history (protocol 2). */
    private var withHistory = false
    /** Set once both devices say they sync reminders' extra days (protocol 3). */
    private var withExtras = false
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; classDiscriminator = "t" }
    private val notes: NoteRepository get() = session.notes
    private val vault: VaultRepository get() = session.vault
    private val blobs: BlobIndex get() = session.notes.blobIndex

    fun run(ch: SecureChannel, peer: Peer, initiator: Boolean): SyncResult {
        val me = session.devices.me.value
        val myVault = peer.includeVault
        // 1. hello
        val theirHello: SyncMsg.Hello = exchange(ch, initiator, SyncMsg.Hello(me, myVault, protocol))
        if (theirHello.device.id != peer.id) throw IOException("unexpected device")
        val shareVault = myVault && theirHello.vault
        withHistory = protocol >= 2 && theirHello.protocol >= 2
        withExtras = protocol >= 3 && theirHello.protocol >= 3
        // 2. summaries
        blobs.complete(notes.notes.value.values.flatMapTo(HashSet()) { it.blobRefs() } + notes.notebooks.value.values.flatMap { it.blobRefs() })
        val mine = summary(shareVault)
        val theirs: SyncMsg.Summary = exchange(ch, initiator, mine)
        // 3. pushes, initiator first
        var stats = Stats()
        if (initiator) { stats += push(ch, theirs, shareVault); stats += receive(ch, peer) }
        else { stats += receive(ch, peer); stats += push(ch, theirs, shareVault) }
        // 4. remember what both now hold, so the next sync can spot edits made on both sides
        val now = summary(shareVault)
        session.devices.savePeer((session.devices.peer(peer.id) ?: peer).copy(
            name = theirHello.device.name, color = theirHello.device.color, platform = theirHello.device.platform,
            seen = now.records, lastSyncAt = System.currentTimeMillis(),
        ))
        exchange<SyncMsg.Done>(ch, initiator, SyncMsg.Done())
        val result = SyncResult(theirHello.device.name, stats.received, stats.sent, stats.conflicts, stats.deleted, stats.blobsIn, stats.blobsOut)
        session.devices.peer(peer.id)?.let { session.devices.savePeer(it.copy(lastSummary = result.describe())) }
        return result
    }

    private data class Stats(val received: Int = 0, val sent: Int = 0, val conflicts: Int = 0, val deleted: Int = 0, val blobsIn: Int = 0, val blobsOut: Int = 0) {
        operator fun plus(o: Stats) = Stats(received + o.received, sent + o.sent, conflicts + o.conflicts, deleted + o.deleted, blobsIn + o.blobsIn, blobsOut + o.blobsOut)
    }

    internal fun summary(includeVault: Boolean): SyncMsg.Summary {
        val r = HashMap<String, Long>()
        notes.notes.value.values.forEach { r["notes/${it.id}"] = it.updatedAt }
        notes.notebooks.value.values.forEach { r["notebooks/${it.id}"] = it.updatedAt }
        if (includeVault) vault.items.value.values.forEach { r["vault/${it.id}"] = it.updatedAt }
        val t = HashMap<String, Long>()
        notes.tombstones.all().forEach { (id, at) -> t["notes/$id"] = at }
        notes.bookTombstones.all().forEach { (id, at) -> t["notebooks/$id"] = at }
        if (includeVault) vault.tombstones.all().forEach { (id, at) -> t["vault/$id"] = at }
        if (withHistory) {
            // Each note's history as one record, stamped with a fingerprint of its versions rather than a time:
            // two devices' histories are merged, never replaced, so "different" is what matters, not "newer".
            for (id in notes.history.noteIds()) historyWire(id)?.let { r["$HISTORY/$id"] = it.first }
            notes.history.clearedAt().takeIf { it > 0 }?.let { t[CLEARED] = it }
        }
        if (withExtras) notes.reminderExtras.all().forEach { (id, e) -> r["$EXTRAS/$id"] = e.updatedAt }
        return SyncMsg.Summary(r, t, blobs.all().values.toSet())
    }

    private fun push(ch: SecureChannel, theirs: SyncMsg.Summary, includeVault: Boolean): Stats {
        val mine = summary(includeVault)
        val send = mine.records.filter { (k, u) ->
            val theirTomb = theirs.tombs[k]
            val theirU = theirs.records[k]
            if (k.startsWith("$HISTORY/")) theirU != u && theirs.tombs["notes/${k.removePrefix("$HISTORY/")}"] == null
            else if (k.startsWith("$EXTRAS/")) (theirU == null || u > theirU) && theirs.tombs["notes/${k.removePrefix("$EXTRAS/")}"] == null
            else (theirTomb == null || theirTomb < u) && (theirU == null || u > theirU)
        }.keys
        val tombs = mine.tombs.filter { (k, at) -> theirs.records[k]?.let { at >= it } ?: false } +
            listOfNotNull(mine.tombs[CLEARED]?.takeIf { it > (theirs.tombs[CLEARED] ?: 0L) }?.let { CLEARED to it })
        val records = send.mapNotNull { k -> encode(k)?.let { WireRecord(k, mine.records.getValue(k), it) } }
        // Attachments the other side lacks, for the notes being sent.
        val needed = LinkedHashSet<String>()
        for (r in records) {
            val refs = if (r.key.startsWith("notes/")) notes.get(r.key.removePrefix("notes/"))?.blobRefs()
                else if (r.key.startsWith("notebooks/")) notes.notebooks.value[r.key.removePrefix("notebooks/")]?.blobRefs()
                else if (r.key.startsWith("$HISTORY/")) notes.history.exportVersions(r.key.removePrefix("$HISTORY/")).flatMap { it.note.blobRefs() }
                else null
            refs?.forEach { id -> blobs.shaOf(id)?.takeIf { it !in theirs.blobs }?.let { needed += it } }
        }
        val blobIds = needed.mapNotNull { sha -> blobs.localOf(sha)?.let { sha to it } }
        sendMsg(ch, SyncMsg.Push(records, tombs, blobIds.size))
        var out = 0
        for ((sha, id) in blobIds) {
            val bytes = notes.getBlob(id) ?: ByteArray(0)
            sendBlob(ch, sha, bytes); out++
        }
        return Stats(sent = records.count { !it.key.startsWith("$HISTORY/") && !it.key.startsWith("$EXTRAS/") } + tombs.keys.count { it != CLEARED }, blobsOut = out)
    }

    private fun receive(ch: SecureChannel, peer: Peer): Stats {
        val push: SyncMsg.Push = recvMsg(ch)
        if (push.blobs !in 0..1_000_000 || push.records.size > 2_000_000) throw IOException("bad push")
        var blobsIn = 0
        repeat(push.blobs) { if (receiveBlob(ch)) blobsIn++ }
        var received = 0; var conflicts = 0; var deleted = 0
        val seen = peer.seen
        // Notebooks first, so notes can point at them.
        // Notebooks first, so notes can point at them; history last, after the notes it belongs to.
        val ordered = push.records.sortedBy { if (it.key.startsWith("notebooks/")) 0 else if (it.key.startsWith("$HISTORY/") || it.key.startsWith("$EXTRAS/")) 2 else 1 }
        for (r in ordered) {
            val (col, id) = r.key.split('/', limit = 2).let { if (it.size == 2) it[0] to it[1] else return@let null } ?: continue
            if (!app.write.core.store.EncryptedStore.isValidName(id)) continue
            try {
                when (col) {
                    "notes" -> {
                        if (isBusy(id)) continue
                        val incoming = decodeNote(r.body) ?: continue
                        if (incoming.id != id) continue
                        val local = notes.get(id)
                        if (local != null && local.updatedAt >= incoming.updatedAt) continue
                        if (local != null && local.updatedAt > (seen[r.key] ?: 0) && local.copy(updatedAt = 0) != incoming.copy(updatedAt = 0)) {
                            notes.saveConflictCopy(local, session.devices.me.value.name); conflicts++
                        }
                        notes.applyFromSync(incoming); received++
                    }
                    "notebooks" -> {
                        val b = json.decodeFromString(Notebook.serializer(), r.body).let { b -> if (b.logo.startsWith("sha256:")) b.copy(logo = blobs.localOf(b.logo.removePrefix("sha256:")) ?: "") else b }
                        if (b.id != id) continue
                        val local = notes.notebooks.value[id]
                        if (local != null && local.updatedAt >= b.updatedAt) continue
                        notes.applyBookFromSync(b); received++
                    }
                    HISTORY -> {
                        if (!withHistory) continue
                        // A note deleted for good here: its history isn't wanted back.
                        if (notes.get(id) == null && notes.tombstones.all().containsKey(id)) continue
                        val versions = json.decodeFromString(ListSerializer(NoteVersion.serializer()), r.body)
                            .filter { it.note.id == id }
                            .map { v -> v.copy(note = v.note.copy(blocks = v.note.blocks.map { b -> mapBlob(b) { ref -> if (ref.startsWith("sha256:")) blobs.localOf(ref.removePrefix("sha256:")) ?: ref else ref } })) }
                        notes.history.merge(id, versions, notes.get(id)?.updatedAt)   // not counted: notes are what "in" means
                    }
                    EXTRAS -> {
                        if (!withExtras) continue
                        if (notes.get(id) == null && notes.tombstones.all().containsKey(id)) continue
                        notes.reminderExtras.applyFromSync(id, json.decodeFromString(app.write.core.notes.ReminderExtra.serializer(), r.body))
                    }
                    "vault" -> {
                        if (!peer.includeVault) continue
                        val v = json.decodeFromString(VaultItem.serializer(), r.body)
                        if (v.id != id) continue
                        val local = vault.get(id)
                        if (local != null && local.updatedAt >= v.updatedAt) continue
                        if (local != null && local.updatedAt > (seen[r.key] ?: 0) && local.copy(updatedAt = 0) != v.copy(updatedAt = 0)) {
                            vault.create(local.copy(title = "${local.title} (conflict: ${session.devices.me.value.name})")); conflicts++
                        }
                        vault.applyFromSync(v); received++
                    }
                }
            } catch (_: Exception) { /* one malformed record never stops the rest */ }
        }
        push.tombs[CLEARED]?.let { if (withHistory) notes.history.clearedElsewhere(it) }
        for ((k, at) in push.tombs) {
            if (k == CLEARED) continue
            val (col, id) = k.split('/', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: continue
            if (!app.write.core.store.EncryptedStore.isValidName(id)) continue
            when (col) {
                "notes" -> { val l = notes.get(id); if (l != null && l.updatedAt <= at && !isBusy(id)) { notes.deleteFromSync(id, at); deleted++ } else if (l == null) notes.tombstones.add(id, at) }
                "notebooks" -> { val l = notes.notebooks.value[id]; if (l != null && l.updatedAt <= at) { notes.deleteBookFromSync(id, at); deleted++ } else if (l == null) notes.bookTombstones.add(id, at) }
                "vault" -> if (peer.includeVault) { val l = vault.get(id); if (l != null && l.updatedAt <= at) { vault.deleteFromSync(id, at); deleted++ } else if (l == null) vault.tombstones.add(id, at) }
            }
        }
        return Stats(received = received, conflicts = conflicts, deleted = deleted, blobsIn = blobsIn)
    }

    // ---- records on the wire ----

    private fun encode(key: String): String? {
        val (col, id) = key.split('/', limit = 2)
        return when (col) {
            "notes" -> notes.get(id)?.let { n -> json.encodeToString(Note.serializer(), n.copy(blocks = n.blocks.map { b -> mapBlob(b) { local -> blobs.shaOf(local)?.let { "sha256:$it" } ?: local } })) }
            "notebooks" -> notes.notebooks.value[id]?.let { b -> json.encodeToString(Notebook.serializer(), if (b.logo.isEmpty()) b else b.copy(logo = blobs.shaOf(b.logo)?.let { "sha256:$it" } ?: b.logo)) }
            "vault" -> vault.exportForSync(id)?.let { json.encodeToString(VaultItem.serializer(), it) }
            HISTORY -> historyWire(id)?.second
            EXTRAS -> notes.reminderExtras.get(id)?.let { json.encodeToString(app.write.core.notes.ReminderExtra.serializer(), it) }
            else -> null
        }
    }

    /**
     * A note's history as sent: its versions with pictures named by SHA-256 (as notes are), and a fingerprint of when
     * each was kept and what it held. The fingerprint leaves out details that may differ between devices for the
     * same version (local picture names), so two devices holding the same versions agree.
     */
    private fun historyWire(id: String): Pair<Long, String>? {
        val vs = notes.history.exportVersions(id).takeIf { it.isNotEmpty() } ?: return null
        val wire = vs.map { v -> v.copy(note = v.note.copy(blocks = v.note.blocks.map { b -> mapBlob(b) { local -> blobs.shaOf(local)?.let { "sha256:$it" } ?: local } })) }
        val md = java.security.MessageDigest.getInstance("SHA-256")
        for (v in wire.sortedBy { it.at }) {
            md.update(v.at.toString().toByteArray()); md.update(0)
            md.update(json.encodeToString(Note.serializer(), Note(id = id, title = v.note.title, blocks = v.note.blocks, createdAt = 0, updatedAt = 0)).toByteArray()); md.update(1)
        }
        val d = md.digest()
        var fp = 0L; for (i in 0 until 8) fp = (fp shl 8) or (d[i].toLong() and 0xff)
        return fp to json.encodeToString(ListSerializer(NoteVersion.serializer()), wire)
    }

    private fun decodeNote(body: String): Note? {
        val n = try { json.decodeFromString(Note.serializer(), body) } catch (_: Exception) { return null }
        return n.copy(blocks = n.blocks.map { b -> mapBlob(b) { ref -> if (ref.startsWith("sha256:")) blobs.localOf(ref.removePrefix("sha256:")) ?: ref else ref } })
    }

    private fun mapBlob(b: Block, f: (String) -> String): Block = when (b) {
        is Block.Image -> b.copy(blob = f(b.blob))
        is Block.Attachment -> b.copy(blob = f(b.blob))
        else -> b
    }

    // ---- framing ----

    private inline fun <reified T : SyncMsg> exchange(ch: SecureChannel, initiator: Boolean, msg: SyncMsg): T {
        if (initiator) { sendMsg(ch, msg); return recvMsg(ch) }
        val r: T = recvMsg(ch); sendMsg(ch, msg); return r
    }

    private inline fun <reified T : SyncMsg> recvMsg(ch: SecureChannel): T = recvAny(ch) as? T ?: throw IOException("unexpected message")

    private fun recvAny(ch: SecureChannel): SyncMsg {
        val body = ByteArrayOutputStream()
        while (true) {
            val frame = ch.receive()
            if (frame.isEmpty()) throw IOException("unexpected frame")
            when (frame[0]) {
                'C'.code.toByte() -> body.write(frame, 1, frame.size - 1)
                'J'.code.toByte() -> { body.write(frame, 1, frame.size - 1); break }
                else -> throw IOException("unexpected frame")
            }
            if (body.size() > MAX_MESSAGE) throw IOException("message too large")
        }
        return json.decodeFromString(SyncMsg.serializer(), body.toString(Charsets.UTF_8))
    }

    private fun sendMsg(ch: SecureChannel, msg: SyncMsg) {
        val body = json.encodeToString(SyncMsg.serializer(), msg).toByteArray(Charsets.UTF_8)
        if (body.size + 1 <= SecureChannel.MAX_FRAME) { ch.send(byteArrayOf('J'.code.toByte()) + body); return }
        // Large messages go in continuation frames.
        var off = 0
        while (off < body.size) {
            val n = minOf(SecureChannel.MAX_FRAME - 1, body.size - off)
            val last = off + n >= body.size
            ch.send(byteArrayOf((if (last) 'J' else 'C').code.toByte()) + body.copyOfRange(off, off + n))
            off += n
        }
    }

    private fun sendBlob(ch: SecureChannel, sha: String, bytes: ByteArray) {
        val head = sha.toByteArray(Charsets.US_ASCII)
        var off = 0
        do {
            val n = minOf(SecureChannel.MAX_FRAME - 80, bytes.size - off)
            val last = off + n >= bytes.size
            ch.send(byteArrayOf('B'.code.toByte(), if (last) 1 else 0) + head + bytes.copyOfRange(off, off + n))
            off += n
        } while (!last)
    }

    /** Returns true if a new attachment was stored. Content is checked against its SHA-256 before it is kept. */
    private fun receiveBlob(ch: SecureChannel): Boolean {
        val buf = ByteArrayOutputStream()
        var sha: String? = null
        while (true) {
            val f = ch.receive()
            if (f.size < 66 || f[0] != 'B'.code.toByte()) throw IOException("unexpected frame")
            val s = String(f, 2, 64, Charsets.US_ASCII)
            if (sha == null) sha = s else if (s != sha) throw IOException("interleaved attachment")
            buf.write(f, 66, f.size - 66)
            if (buf.size() > MAX_BLOB) throw IOException("attachment too large")
            if (f[1].toInt() == 1) break
        }
        val bytes = buf.toByteArray()
        if (BlobIndex.sha256(bytes) != sha) return false
        if (blobs.localOf(sha) != null) return false
        notes.putBlob(bytes)
        return true
    }

    companion object {
        const val MAX_BLOB = 200L * 1024 * 1024; const val MAX_MESSAGE = 512 * 1024 * 1024
        private const val HISTORY = "history"
        private const val EXTRAS = "reminder-extras"
        /** When history was last cleared, passed on so the other device clears what's older too. */
        private const val CLEARED = "history-cleared/all"
    }
}
