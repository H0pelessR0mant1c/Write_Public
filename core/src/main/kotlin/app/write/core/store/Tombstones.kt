package app.write.core.store

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Remembers when records were permanently deleted, so sync can tell "deleted here" from "never seen here" and a
 * deleted note doesn't come back from another device. Kept (encrypted) for [KEEP_MILLIS], then forgotten.
 */
class Tombstones(private val store: EncryptedStore, private val collection: String, private val clock: () -> Long) {
    private val ser = MapSerializer(String.serializer(), Long.serializer())
    private val json = Json

    private var map: Map<String, Long> = store.all(COLLECTION)[collection]?.let {
        try { json.decodeFromString(ser, it) } catch (_: Exception) { null }
    } ?: emptyMap()

    fun all(): Map<String, Long> = map

    fun add(id: String, at: Long = clock()) {
        val cutoff = clock() - KEEP_MILLIS
        map = (map + (id to at)).filterValues { it >= cutoff }
        store.put(COLLECTION, collection, json.encodeToString(ser, map))
    }

    fun remove(id: String) {
        if (id !in map) return
        map = map - id
        store.put(COLLECTION, collection, json.encodeToString(ser, map))
    }

    companion object {
        const val COLLECTION = "tomb"
        const val KEEP_MILLIS = 180L * 24 * 60 * 60 * 1000
    }
}
