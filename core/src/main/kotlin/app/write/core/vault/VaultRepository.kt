package app.write.core.vault

import app.write.core.crypto.Aead
import app.write.core.crypto.Rng
import app.write.core.crypto.SecretBytes
import app.write.core.store.EncryptedStore
import app.write.core.store.Tombstones
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import java.util.Base64

/**
 * The password vault. Items are sealed with the vault key (AES-256-GCM, bound to the item's ID) before the store
 * seals them again with the notes key, so a vault item is never readable with the notes key alone.
 */
class VaultRepository internal constructor(
    private val store: EncryptedStore,
    private val vaultKey: SecretBytes,
    private val keyringId: String,
    private val clock: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val b64 = Base64.getEncoder()
    private val b64d = Base64.getDecoder()
    private val _items = MutableStateFlow<Map<String, VaultItem>>(emptyMap())
    val items: StateFlow<Map<String, VaultItem>> = _items.asStateFlow()
    val tombstones = Tombstones(store, COLLECTION, clock)
    val skipped = mutableListOf<String>()

    init {
        _items.value = store.all(COLLECTION).mapNotNull { (id, body) ->
            try { decode(id, body) } catch (_: Exception) { skipped += id; null }
        }.associateBy { it.id }
    }

    fun active(): List<VaultItem> = _items.value.values.filter { !it.isTrashed }
        .sortedWith(compareByDescending<VaultItem> { it.favorite }.thenBy { it.title.lowercase() })

    fun trash(): List<VaultItem> = _items.value.values.filter { it.isTrashed }.sortedByDescending { it.trashedAt }

    fun get(id: String): VaultItem? = _items.value[id]

    fun search(q: String): List<VaultItem> {
        val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return active()
        return active().filter { item -> val t = item.searchText().lowercase(); words.all { it in t } }
    }

    fun create(item: VaultItem): VaultItem {
        val now = clock()
        val n = item.copy(id = Rng.id(), createdAt = now, updatedAt = now, trashedAt = null)
        save(n)
        return n
    }

    /** Saves an edit. A changed password or PIN goes into the item's history (last 10 kept). */
    fun update(item: VaultItem): VaultItem {
        val old = _items.value[item.id] ?: throw NoSuchElementException("item not found")
        var n = item.copy(createdAt = old.createdAt, updatedAt = old.updatedAt)
        if (n == old) return old
        val now = maxOf(clock(), old.updatedAt + 1)
        if (old.secret.isNotEmpty() && old.secret != n.secret) n = n.copy(history = (listOf(PastSecret(old.secret, now)) + n.history).take(10))
        n = n.copy(updatedAt = now)
        save(n)
        return n
    }

    fun moveToTrash(id: String) { get(id)?.takeIf { !it.isTrashed }?.let { save(it.copy(trashedAt = clock(), updatedAt = maxOf(clock(), it.updatedAt + 1))) } }

    fun restore(id: String) { get(id)?.takeIf { it.isTrashed }?.let { save(it.copy(trashedAt = null, updatedAt = maxOf(clock(), it.updatedAt + 1))) } }

    fun purge(id: String) {
        val it = get(id) ?: return
        require(it.isTrashed) { "only items in the trash can be deleted permanently" }
        store.delete(COLLECTION, id)
        _items.update { it - id }
        tombstones.add(id)
    }

    fun purgeExpired(maxAgeMillis: Long = 30L * 24 * 60 * 60 * 1000) {
        val cutoff = clock() - maxAgeMillis
        trash().filter { (it.trashedAt ?: Long.MAX_VALUE) < cutoff }.forEach { purge(it.id) }
    }

    /** Adds many items at once (imports). Exact duplicates of existing logins are skipped. Returns how many were added. */
    fun importAll(incoming: List<VaultItem>): Int {
        val existing = active().map { key(it) }.toHashSet()
        var added = 0
        for (i in incoming) {
            val k = key(i)
            if (k in existing) continue
            existing += k
            create(i); added++
        }
        return added
    }

    private fun key(i: VaultItem) = listOf(i.kind, i.title.trim().lowercase(), i.username, i.password, i.ssid, i.cardNumber.filter(Char::isDigit), i.pin, i.notes).joinToString("\u0000")

    /** Checks: weak, reused and known-common secrets. Nothing leaves the device. */
    fun health(blocklist: Set<String>): VaultHealth {
        val withSecret = active().filter { it.secret.isNotEmpty() }
        val reused = withSecret.groupBy { it.secret }.filterValues { it.size > 1 }.values.flatten().map { it.id }.toSet()
        val weak = withSecret.filter { it.kind != VaultKind.PIN && Strength.estimate(it.secret, blocklist).score < 2 }.map { it.id }.toSet()
        val common = withSecret.filter { it.secret.lowercase() in blocklist }.map { it.id }.toSet()
        return VaultHealth(weak, reused, common)
    }

    // ---- sync support ----

    internal fun exportForSync(id: String): VaultItem? = _items.value[id]

    internal fun applyFromSync(item: VaultItem) {
        save(item)
        tombstones.remove(item.id)
    }

    internal fun deleteFromSync(id: String, at: Long) {
        if (id in _items.value) { store.delete(COLLECTION, id); _items.update { it - id } }
        tombstones.add(id, at)
    }

    private fun save(i: VaultItem) {
        val plain = json.encodeToString(VaultItem.serializer(), i).toByteArray(Charsets.UTF_8)
        val sealed = Aead.seal(vaultKey, plain, aad(i.id))
        plain.fill(0)
        store.put(COLLECTION, i.id, b64.encodeToString(sealed))
        _items.update { it + (i.id to i) }
    }

    private fun decode(id: String, body: String): VaultItem {
        val plain = Aead.open(vaultKey, b64d.decode(body), aad(id))
        try {
            val item = json.decodeFromString(VaultItem.serializer(), plain.toString(Charsets.UTF_8))
            require(item.id == id) { "id mismatch" }
            return item
        } finally { plain.fill(0) }
    }

    private fun aad(id: String) = "write/vault/v1|$keyringId|$id".toByteArray(Charsets.UTF_8)

    companion object { const val COLLECTION = "vault" }
}

data class VaultHealth(val weak: Set<String>, val reused: Set<String>, val common: Set<String>) {
    val total get() = (weak + reused + common).size
}
