package app.write.core.devices

import app.write.core.crypto.Rng
import app.write.core.store.EncryptedStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.SecureRandom

/** This device: a random ID (never derived from hardware) and a code name the user can change. */
@Serializable
data class ThisDevice(val id: String, val name: String, val color: String, val platform: String = "")

/**
 * A paired device. [key] is the 256-bit pairing key agreed during pairing (base64); it authenticates every sync
 * and never leaves this library. [nickname] is a local name that only shows on this device.
 */
@Serializable
data class Peer(
    val id: String,
    val name: String,
    val color: String = "#3F6E8C",
    val platform: String = "",
    val nickname: String = "",
    val key: String,
    val pairedAt: Long,
    val lastSyncAt: Long = 0,
    val lastAddress: String = "",
    val lastPort: Int = 0,
    val includeVault: Boolean = true,
    /** What this peer had of each record at the last sync ("collection/id" → updatedAt), to spot edits on both sides. */
    val seen: Map<String, Long> = emptyMap(),
    val lastSummary: String = "",
) {
    val displayName get() = nickname.ifBlank { name }
}

/** Offline, stationery-themed code names like "Midnight Nib" (LocalSend-style, but yours to change). */
object CodeNames {
    val adjectives = listOf(
        "Amber", "Midnight", "Copper", "Saffron", "Indigo", "Sepia", "Ivory", "Cobalt", "Crimson", "Umber",
        "Jade", "Slate", "Russet", "Ochre", "Sable", "Silver", "Teal", "Vermilion", "Walnut", "Plum",
    )
    val nouns = listOf(
        "Quill", "Nib", "Folio", "Ledger", "Inkwell", "Vellum", "Margin", "Codex", "Journal", "Satchel",
        "Stencil", "Blotter", "Parchment", "Scroll", "Bookmark", "Binder", "Sketch", "Carbon", "Fountain", "Letter",
    )
    val colors = listOf("#8A3329", "#3F6E8C", "#4F7A4A", "#9A6B1F", "#6B4C8A", "#2F6B6B", "#8C4A6B", "#5A5A5A")
    private val rng = SecureRandom()

    fun random(avoid: Set<String> = emptySet()): String {
        repeat(100) {
            val n = "${adjectives[rng.nextInt(adjectives.size)]} ${nouns[rng.nextInt(nouns.size)]}"
            if (n !in avoid) return n
        }
        return "${adjectives[rng.nextInt(adjectives.size)]} ${nouns[rng.nextInt(nouns.size)]} ${rng.nextInt(90) + 10}"
    }

    fun randomColor() = colors[rng.nextInt(colors.size)]
}

/** This device's identity and its paired devices, kept encrypted in the library (never synced as-is). */
class DeviceRegistry internal constructor(private val store: EncryptedStore, private val platform: String) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _peers = MutableStateFlow<Map<String, Peer>>(emptyMap())
    val peers: StateFlow<Map<String, Peer>> = _peers.asStateFlow()
    private val _me = MutableStateFlow(load())
    val me: StateFlow<ThisDevice> = _me.asStateFlow()

    init {
        _peers.value = store.all(PEERS).mapNotNull { (_, b) -> try { json.decodeFromString(Peer.serializer(), b) } catch (_: Exception) { null } }.associateBy { it.id }
    }

    private fun load(): ThisDevice {
        store.all(META)[KEY]?.let { b -> try { return json.decodeFromString(ThisDevice.serializer(), b).let { if (it.platform != platform && platform.isNotEmpty()) it.copy(platform = platform) else it } } catch (_: Exception) { } }
        val d = ThisDevice(id = Rng.id(), name = CodeNames.random(), color = CodeNames.randomColor(), platform = platform)
        store.put(META, KEY, json.encodeToString(ThisDevice.serializer(), d))
        return d
    }

    fun rename(name: String) {
        val clean = name.trim().replace(Regex("\\s+"), " ").take(40)
        require(clean.isNotEmpty()) { "name required" }
        setMe(_me.value.copy(name = clean))
    }

    fun shuffle(): String = CodeNames.random(_peers.value.values.map { it.name }.toSet() + _me.value.name).also { rename(it) }

    fun setColor(c: String) { require(Regex("^#[0-9A-Fa-f]{6}$").matches(c)); setMe(_me.value.copy(color = c)) }

    private fun setMe(d: ThisDevice) { store.put(META, KEY, json.encodeToString(ThisDevice.serializer(), d)); _me.value = d }

    fun peer(id: String): Peer? = _peers.value[id]

    fun savePeer(p: Peer) {
        store.put(PEERS, p.id, json.encodeToString(Peer.serializer(), p))
        _peers.value = _peers.value + (p.id to p)
    }

    /** Unpairing deletes the pairing key, so that device can never sync with this one again. */
    fun removePeer(id: String) {
        store.delete(PEERS, id)
        _peers.value = _peers.value - id
    }

    companion object {
        const val PEERS = "peers"
        const val META = "meta"
        const val KEY = "device"
    }
}
