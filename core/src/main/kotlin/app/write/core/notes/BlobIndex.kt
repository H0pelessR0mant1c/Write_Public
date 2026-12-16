package app.write.core.notes

import app.write.core.crypto.toHex
import app.write.core.store.EncryptedStore
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Maps this library's attachment IDs (keyed hashes, different on every device) to plain SHA-256 content hashes,
 * which paired devices use to tell whether they already hold a picture or file. Stored encrypted.
 */
class BlobIndex internal constructor(private val store: EncryptedStore) {
    private val ser = MapSerializer(String.serializer(), String.serializer())
    private var map: Map<String, String> = store.all(COLLECTION)[KEY]?.let { try { Json.decodeFromString(ser, it) } catch (_: Exception) { null } } ?: emptyMap()

    @Synchronized fun shaOf(localId: String): String? = map[localId]
    @Synchronized fun localOf(sha: String): String? = map.entries.firstOrNull { it.value == sha }?.key
    @Synchronized fun all(): Map<String, String> = map

    @Synchronized fun record(localId: String, bytes: ByteArray) {
        if (map[localId] != null) return
        map = map + (localId to sha256(bytes)); save()
    }

    @Synchronized fun forget(localId: String) { if (localId in map) { map = map - localId; save() } }

    /** Fills in attachments stored before the index existed (decrypts each once). */
    @Synchronized fun complete(ids: Set<String>) {
        val missing = ids.filter { it !in map }
        if (missing.isEmpty()) return
        val add = missing.mapNotNull { id -> try { store.getBlob(id)?.let { id to sha256(it) } } catch (_: Exception) { null } }
        map = map + add; save()
    }

    private fun save() = store.put(COLLECTION, KEY, Json.encodeToString(ser, map))

    companion object {
        const val COLLECTION = "tomb"
        const val KEY = "blob-index"
        fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).toHex()
    }
}
