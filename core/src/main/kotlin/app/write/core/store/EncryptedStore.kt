package app.write.core.store

import app.write.core.crypto.Aead
import app.write.core.crypto.CryptoException
import app.write.core.crypto.Padding
import app.write.core.crypto.toHex
import app.write.core.keys.UnlockedKeys
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Something on disk didn't match what Write last wrote. Shown to the user; never silently ignored. */
sealed interface IntegrityWarning {
    val collection: String
    val id: String
    data class Missing(override val collection: String, override val id: String) : IntegrityWarning
    data class RolledBack(override val collection: String, override val id: String) : IntegrityWarning
    data class Unreadable(override val collection: String, override val id: String) : IntegrityWarning
    data class Resurrected(override val collection: String, override val id: String) : IntegrityWarning
    data class Unknown(override val collection: String, override val id: String) : IntegrityWarning
}

class StoreLockedException : Exception("Write is already open in another window")

/**
 * Encrypted record store. Layout:
 * ```
 * rec/<collection>/<random id>.wr   one encrypted, padded record each
 * blob/<ab>/<keyed hash>.wb         attachments, content-addressed
 * manifest.wr                       encrypted list of every record's version + tombstones
 * ```
 * Each record is sealed with AAD `collection|id`, so files can't be swapped between slots, and carries a version
 * number inside the encryption. The manifest (also encrypted and authenticated) records the latest version of
 * every record, so a deleted, older or resurrected file is detected on open.
 */
class EncryptedStore private constructor(
    private val root: Path,
    private val keys: UnlockedKeys,
    private val lock: FileLock,
    private val lockChannel: FileChannel,
) : AutoCloseable {

    @Serializable
    private data class Envelope(val v: Long, val body: String)

    @Serializable
    private data class Manifest(val generation: Long = 0, val live: Map<String, Long> = emptyMap(), val dead: Map<String, Long> = emptyMap())

    private val json = Json { ignoreUnknownKeys = false }
    private var manifest = Manifest()
    private val versions = HashMap<String, Long>()          // "collection/id" → version
    private val bodies = HashMap<String, HashMap<String, String>>()
    private val _warnings = mutableListOf<IntegrityWarning>()

    val warnings: List<IntegrityWarning> get() = _warnings.toList()

    @Synchronized fun all(collection: String): Map<String, String> {
        checkName(collection); checkOpen()
        return bodies[collection]?.toMap() ?: emptyMap()
    }

    /** One record's body, or null. */
    @Synchronized fun get(collection: String, id: String): String? {
        checkName(collection); checkOpen()
        return bodies[collection]?.get(id)
    }

    @Synchronized fun put(collection: String, id: String, body: String) {
        checkName(collection); checkName(id); checkOpen()
        val key = "$collection/$id"
        val v = maxOf(versions[key] ?: 0L, manifest.live[key] ?: 0L, manifest.dead[key] ?: 0L) + 1
        val sealed = Aead.seal(keys.notes, Padding.pad(json.encodeToString(Envelope.serializer(), Envelope(v, body)).toByteArray(Charsets.UTF_8)), recAad(collection, id))
        SafeFiles.writeAtomic(recPath(collection, id), sealed)
        versions[key] = v
        bodies.getOrPut(collection) { HashMap() }[id] = body
        manifest = manifest.copy(generation = manifest.generation + 1, live = manifest.live + (key to v), dead = manifest.dead - key)
        writeManifest()
    }

    /** Permanent removal. A tombstone stays in the manifest so a restored copy of the file is refused. */
    @Synchronized fun delete(collection: String, id: String) {
        checkName(collection); checkName(id); checkOpen()
        val key = "$collection/$id"
        val v = versions.remove(key) ?: return
        bodies[collection]?.remove(id)
        manifest = manifest.copy(generation = manifest.generation + 1, live = manifest.live - key, dead = manifest.dead + (key to v))
        writeManifest()
        Files.deleteIfExists(recPath(collection, id))
    }

    /** Stores an attachment once, however many notes use it. Returns its ID (a keyed hash of the content). */
    @Synchronized fun putBlob(bytes: ByteArray): String {
        checkOpen()
        val id = blobId(bytes)
        val p = blobPath(id)
        if (!Files.exists(p)) SafeFiles.writeAtomic(p, Aead.seal(keys.blobs, bytes, blobAad(id)))
        return id
    }

    @Synchronized fun getBlob(id: String): ByteArray? {
        checkName(id); checkOpen()
        val sealed = SafeFiles.readOrNull(blobPath(id)) ?: return null
        val bytes = Aead.open(keys.blobs, sealed, blobAad(id))
        if (blobId(bytes) != id) throw CryptoException()
        return bytes
    }

    @Synchronized fun deleteBlob(id: String) { checkName(id); checkOpen(); Files.deleteIfExists(blobPath(id)) }

    @Synchronized fun blobIds(): Set<String> {
        val dir = root.resolve("blob")
        if (!Files.isDirectory(dir)) return emptySet()
        Files.walk(dir).use { s ->
            return s.filter { it.fileName.toString().endsWith(".wb") }.map { it.fileName.toString().removeSuffix(".wb") }.collect(java.util.stream.Collectors.toSet())
        }
    }

    /** Runs [block] with all writes held off, so a backup sees one consistent state. */
    @Synchronized fun <T> exclusive(block: () -> T): T { checkOpen(); return block() }

    private var closed = false

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        bodies.clear(); versions.clear()
        try { lock.release() } catch (_: Exception) { }
        try { lockChannel.close() } catch (_: Exception) { }
    }

    private fun checkOpen() = check(!closed && !keys.isClosed) { "store is locked" }

    private fun load() {
        SafeFiles.removeTempFiles(root)
        val mBytes = SafeFiles.readOrNull(root.resolve(MANIFEST))
        val hasRecords = Files.isDirectory(root.resolve("rec"))
        if (mBytes != null) {
            manifest = try {
                json.decodeFromString(Manifest.serializer(), Aead.open(keys.manifest, mBytes, manifestAad()).toString(Charsets.UTF_8))
            } catch (e: CryptoException) {
                throw CryptoException("the manifest is damaged or doesn't belong to this library")
            }
        } else if (hasRecords && Files.walk(root.resolve("rec")).use { s -> s.anyMatch { it.toString().endsWith(".wr") } }) {
            _warnings += IntegrityWarning.Missing("manifest", "manifest")
        }

        val seen = HashSet<String>()
        val recDir = root.resolve("rec")
        if (Files.isDirectory(recDir)) Files.list(recDir).use { cols -> cols.collect(java.util.stream.Collectors.toList()) }.forEach { colDir ->
            val collection = colDir.fileName.toString()
            if (!isValidName(collection) || !Files.isDirectory(colDir)) return@forEach
            SafeFiles.removeTempFiles(colDir)
            Files.list(colDir).use { s -> s.collect(java.util.stream.Collectors.toList()) }.filter { it.fileName.toString().endsWith(".wr") }.forEach { file ->
                val id = file.fileName.toString().removeSuffix(".wr")
                if (!isValidName(id)) return@forEach
                val key = "$collection/$id"
                seen += key
                val env = try {
                    json.decodeFromString(Envelope.serializer(), Padding.unpad(Aead.open(keys.notes, Files.readAllBytes(file), recAad(collection, id))).toString(Charsets.UTF_8))
                } catch (e: Exception) {
                    _warnings += IntegrityWarning.Unreadable(collection, id); return@forEach
                }
                val expected = manifest.live[key]
                val dead = manifest.dead[key]
                when {
                    dead != null && env.v <= dead -> { _warnings += IntegrityWarning.Resurrected(collection, id); return@forEach }
                    expected != null && env.v < expected -> { _warnings += IntegrityWarning.RolledBack(collection, id) }
                    expected == null && dead == null && env.v > 1 && mBytes != null -> { _warnings += IntegrityWarning.Unknown(collection, id) }
                }
                versions[key] = env.v
                bodies.getOrPut(collection) { HashMap() }[id] = env.body
            }
        }
        for (key in manifest.live.keys) if (key !in seen) {
            val (c, i) = key.split('/', limit = 2)
            _warnings += IntegrityWarning.Missing(c, i)
        }
        // Bring the manifest in line with what was actually loaded (e.g. after a crash between record and manifest write).
        val live = versions.toMap()
        if (live != manifest.live) {
            manifest = manifest.copy(generation = manifest.generation + 1, live = live)
            writeManifest()
        }
    }

    private fun writeManifest() {
        SafeFiles.writeAtomic(root.resolve(MANIFEST), Aead.seal(keys.manifest, json.encodeToString(Manifest.serializer(), manifest).toByteArray(Charsets.UTF_8), manifestAad()))
    }

    private fun blobId(bytes: ByteArray): String = keys.blobIds.withBytes { k ->
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); doFinal(bytes) }.toHex()
    }

    private fun recPath(collection: String, id: String) = root.resolve("rec").resolve(collection).resolve("$id.wr")
    private fun blobPath(id: String) = root.resolve("blob").resolve(id.take(2)).resolve("$id.wb")
    private fun recAad(c: String, id: String) = "write/rec/v1|${keys.keyringId}|$c|$id".toByteArray(Charsets.UTF_8)
    private fun blobAad(id: String) = "write/blob/v1|${keys.keyringId}|$id".toByteArray(Charsets.UTF_8)
    private fun manifestAad() = "write/manifest/v1|${keys.keyringId}".toByteArray(Charsets.UTF_8)

    companion object {
        private const val MANIFEST = "manifest.wr"
        private val NAME = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
        fun isValidName(s: String) = NAME.matches(s)
        /** Names become file paths, so only a strict alphabet is allowed: no separators, dots or traversal. */
        internal fun checkName(s: String) = require(isValidName(s)) { "invalid name" }

        fun open(root: Path, keys: UnlockedKeys): EncryptedStore {
            Files.createDirectories(root)
            val ch = FileChannel.open(root.resolve("store.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val lock = try { ch.tryLock() } catch (e: java.nio.channels.OverlappingFileLockException) { null }
            if (lock == null) { ch.close(); throw StoreLockedException() }
            val store = EncryptedStore(root, keys, lock, ch)
            try { store.load() } catch (e: Throwable) { store.close(); throw e }
            return store
        }
    }
}

