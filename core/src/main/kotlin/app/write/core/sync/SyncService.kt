package app.write.core.sync

import app.write.core.Library
import app.write.core.crypto.Kdf
import app.write.core.crypto.Rng
import app.write.core.devices.Peer
import app.write.core.devices.ThisDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64

/** What a pairing QR code (or the same text, typed or pasted) carries. The secret is single-use and expires. */
@Serializable
data class PairingCode(val v: Int = 1, val id: String, val name: String, val color: String, val platform: String = "", val addrs: List<String>, val port: Int, val secret: String) {
    fun encode(): String = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(Json.encodeToString(serializer(), this).toByteArray())

    companion object {
        const val PREFIX = "WRITE1:"
        fun decode(text: String): PairingCode? {
            val t = text.trim()
            if (!t.startsWith(PREFIX, ignoreCase = true) || t.length > 4096) return null
            return try {
                Json.decodeFromString(serializer(), Base64.getUrlDecoder().decode(t.substring(PREFIX.length)).toString(Charsets.UTF_8))
                    .takeIf { it.v == 1 && Base64.getDecoder().decode(it.secret).size == 32 && it.port in 1..65535 && it.addrs.size in 1..16 }
            } catch (_: Exception) { null }
        }
    }
}

data class Nearby(val address: InetAddress, val port: Int, val seenAt: Long)

data class SyncStatus(
    val running: Boolean = false,
    val port: Int = 0,
    val nearby: Map<String, Nearby> = emptyMap(),
    val syncing: String? = null,
    val pairing: PairingCode? = null,
    val lastResult: String? = null,
    val lastError: String? = null,
    /** Set when a pairing finished: who, and the six-digit code both screens show. */
    val paired: Pair<String, String>? = null,
    /** Who Write is trying to reach right now (connecting, before syncing starts), or null. */
    val connecting: String? = null,
    /** Paired device id → why the last try to reach it failed, until one succeeds. */
    val failures: Map<String, String> = emptyMap(),
)

/**
 * Finds paired devices on the local network and syncs with them. Write only ever talks to private-network
 * addresses (home/office Wi-Fi, hotspot, VPN ranges); it never connects to the internet.
 */
class SyncService(
    private val session: Library.Session,
    private val scope: CoroutineScope,
    private val isBusy: (String) -> Boolean = { false },
    private val tcpPort: Int = DEFAULT_PORT,
    private val udpPort: Int = BEACON_PORT,
    private val autoSyncMillis: Long = 60_000,
    private val onChanged: () -> Unit = {},
) {
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()
    private val mutex = Mutex()
    private var server: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private val jobs = mutableListOf<Job>()
    /** Automatic tries back off after failing: device id → (failures in a row, no automatic try before). */
    private val backoff = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()
    /** Devices with an automatic try already on its way, so beacons every few seconds don't queue more. */
    private val autoPending = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var pairingSecret: ByteArray? = null
    private var pairingExpires = 0L

    fun start() {
        if (_status.value.running) return
        val ss = try { ServerSocket(tcpPort) } catch (_: IOException) { ServerSocket(0) }
        server = ss
        udp = try { DatagramSocket(null).apply { reuseAddress = true; broadcast = true; soTimeout = 1000; bind(InetSocketAddress(udpPort)) } } catch (_: IOException) { null }
        _status.update { it.copy(running = true, port = ss.localPort, lastError = null) }
        jobs += scope.launch(Dispatchers.IO) { acceptLoop(ss) }
        jobs += scope.launch(Dispatchers.IO) { beaconSend() }
        jobs += scope.launch(Dispatchers.IO) { beaconListen() }
    }

    fun stop() {
        jobs.forEach { it.cancel() }; jobs.clear()
        try { server?.close() } catch (_: IOException) { }
        try { udp?.close() } catch (_: Exception) { }
        server = null; udp = null
        cancelPairing()
        _status.update { SyncStatus() }
    }

    // ---- pairing ----

    /** Shows this device as pairable for [validMillis]. Returns the code to show as a QR code or text. */
    fun startPairing(validMillis: Long = 5 * 60_000): PairingCode {
        if (!_status.value.running) start()
        val secret = Rng.bytes(32)
        pairingSecret = secret; pairingExpires = System.currentTimeMillis() + validMillis
        val me = session.devices.me.value
        val code = PairingCode(id = me.id, name = me.name, color = me.color, platform = me.platform, addrs = localAddresses().map { it.hostAddress }, port = _status.value.port, secret = Base64.getEncoder().encodeToString(secret))
        _status.update { it.copy(pairing = code, paired = null) }
        return code
    }

    fun cancelPairing() {
        pairingSecret?.fill(0); pairingSecret = null
        _status.update { it.copy(pairing = null) }
    }

    /** The other side of pairing: uses a scanned or pasted code. Returns the new peer and the safety code. */
    suspend fun pairWith(code: PairingCode): Pair<Peer, String> = withContext(Dispatchers.IO) {
        if (code.id == session.devices.me.value.id) throw IOException("That's this device's own code.")
        val secret = Base64.getDecoder().decode(code.secret)
        var lastErr: Exception? = null
        for (a in code.addrs) {
            val addr = try { InetAddress.getByName(a) } catch (_: Exception) { continue }
            if (!isPrivate(addr)) continue
            try {
                mutex.lock()
                try {
                    Socket().use { s ->
                        s.connect(InetSocketAddress(addr, code.port), 5000); s.soTimeout = 60_000
                        val ch = SecureChannel.connect(s.getInputStream(), s.getOutputStream(), SecureChannel.MODE_PAIR, secret)
                        val peer = completePairing(ch, client = true, addr, code.port)
                        _status.update { it.copy(syncing = peer.name) }
                        val r = try { SyncEngine(session, isBusy).run(ch, peer, initiator = true) } finally { _status.update { it.copy(syncing = null) } }
                        _status.update { it.copy(lastResult = "Paired with ${peer.name}. ${r.describe()}", paired = peer.name to ch.safetyCode) }
                        onChanged()
                        return@withContext peer to ch.safetyCode
                    }
                } finally { mutex.unlock() }
            } catch (e: Exception) { lastErr = e }
        }
        throw IOException("Couldn't reach ${code.name}. Are both devices on the same Wi-Fi, with Write open?", lastErr)
    }

    private fun completePairing(ch: SecureChannel, client: Boolean, addr: InetAddress, port: Int): Peer {
        val json = Json { ignoreUnknownKeys = true }
        val me = session.devices.me.value
        val mine = json.encodeToString(ThisDevice.serializer(), me).toByteArray()
        val other = if (client) { ch.send(mine); ch.receive() } else { val r = ch.receive(); ch.send(mine); r }
        val them = json.decodeFromString(ThisDevice.serializer(), other.toString(Charsets.UTF_8))
        require(app.write.core.store.EncryptedStore.isValidName(them.id) && them.id != me.id) { "bad device id" }
        val key = Kdf.hkdf(ch.exporter, null, "write/pair-key/v1".toByteArray())
        val existing = session.devices.peer(them.id)
        val peer = Peer(
            id = them.id, name = them.name.take(40), color = them.color, platform = them.platform, key = Base64.getEncoder().encodeToString(key),
            pairedAt = System.currentTimeMillis(), lastAddress = addr.hostAddress ?: "", lastPort = port,
            nickname = existing?.nickname ?: "", includeVault = existing?.includeVault ?: true,
        )
        key.fill(0)
        session.devices.savePeer(peer)
        return peer
    }

    // ---- syncing ----

    /**
     * Syncs with one paired device now, if it can be reached. [manual]: you pressed Sync now, so it waits for a sync
     * that's finishing (rather than refusing), ignores any back-off, and says plainly why it couldn't connect.
     */
    suspend fun syncNow(peerId: String, manual: Boolean = true): SyncResult = try { attempt(peerId, manual) } catch (e: IOException) {
        // The other device was busy finishing its own sync and dropped the call: wait a moment and try once more.
        if (manual && droppedWhileBusy(e)) { delay(1_500); attempt(peerId, manual) } else throw e
    }

    private fun droppedWhileBusy(e: Throwable?): Boolean {
        var c = e
        while (c != null) {
            if (c is java.io.EOFException || (c is java.net.SocketException && c.message?.contains("reset", ignoreCase = true) == true)) return true
            c = c.cause
        }
        return false
    }

    private suspend fun attempt(peerId: String, manual: Boolean): SyncResult = withContext(Dispatchers.IO) {
        val peer = session.devices.peer(peerId) ?: throw IOException("Not paired with that device.")
        val near = _status.value.nearby[peerId]
        val targets = listOfNotNull(near?.let { it.address to it.port }, peer.lastAddress.takeIf { it.isNotEmpty() }?.let { a -> (try { InetAddress.getByName(a) } catch (_: Exception) { null })?.let { it to (peer.lastPort.takeIf { p -> p > 0 } ?: DEFAULT_PORT) } })
        if (targets.isEmpty()) throw IOException("${peer.displayName} isn't nearby. Open Write on it, on the same Wi-Fi.")
        if (manual) {
            // Another sync (or an automatic try) is finishing: wait for it rather than turn you away.
            if (kotlinx.coroutines.withTimeoutOrNull(25_000) { mutex.lock() } == null) {
                val who = _status.value.syncing ?: _status.value.connecting
                throw IOException(if (who != null) "Still busy with $who. Try again in a moment." else "Write is busy with another sync. Try again in a moment.")
            }
        } else if (!mutex.tryLock()) throw IOException("busy")
        _status.update { it.copy(connecting = peer.displayName) }
        try {
            var lastErr: Exception? = null
            for ((addr, port) in targets.distinct()) {
                if (!isPrivate(addr)) continue
                try {
                    Socket().use { s ->
                        s.connect(InetSocketAddress(addr, port), 4000); s.soTimeout = 60_000
                        val key = Base64.getDecoder().decode(peer.key)
                        val ch = SecureChannel.connect(s.getInputStream(), s.getOutputStream(), SecureChannel.MODE_SYNC, key)
                        key.fill(0)
                        _status.update { it.copy(syncing = peer.displayName, connecting = null, lastError = null) }
                        val r = try { SyncEngine(session, isBusy).run(ch, peer, initiator = true) } finally { _status.update { it.copy(syncing = null) } }
                        backoff.remove(peer.id)
                        _status.update { it.copy(failures = it.failures - peer.id) }
                        session.devices.peer(peer.id)?.let { if (it.lastAddress != addr.hostAddress || it.lastPort != port) session.devices.savePeer(it.copy(lastAddress = addr.hostAddress ?: "", lastPort = port)) }
                        _status.update { it.copy(lastResult = "Synced with ${peer.displayName}: ${r.describe()}") }
                        onChanged()
                        return@withContext r
                    }
                } catch (e: Exception) { lastErr = e }
            }
            val why = reason(peer.displayName, lastErr, near != null)
            val (n, _) = backoff[peer.id] ?: (0 to 0L)
            // Automatic tries wait longer after each failure: 30 s, 1, 2, 4… up to 15 minutes.
            backoff[peer.id] = (n + 1) to (System.currentTimeMillis() + minOf(15 * 60_000L, 30_000L shl minOf(n, 5)))
            _status.update { it.copy(lastError = if (manual) why else it.lastError, failures = it.failures + (peer.id to why)) }
            throw IOException(why, lastErr)
        } finally { _status.update { it.copy(connecting = null) }; mutex.unlock() }
    }

    /** Why a device couldn't be reached, in words that say what to do. */
    private fun reason(name: String, e: Exception?, seen: Boolean): String {
        var c: Throwable? = e
        while (c != null) {
            when (c) {
                is java.net.ConnectException -> return if (seen) "$name is on this Wi-Fi but didn't accept the connection. On Windows, allow Write through the firewall on private networks."
                    else "$name didn't accept the connection. Open Write on it, on the same Wi-Fi."
                is SocketTimeoutException -> return if (seen) "$name is on this Wi-Fi but didn't answer in time. Its firewall may be blocking Write, or the network keeps devices apart (guest Wi-Fi often does)."
                    else "$name didn't answer. Open Write on it, on the same Wi-Fi."
                is java.net.NoRouteToHostException -> return "No way to reach $name from this network. Are both on the same Wi-Fi?"
                is java.io.EOFException -> return "$name was busy with another sync. Try again in a moment."
                is java.net.SocketException -> if (c.message?.contains("reset", ignoreCase = true) == true) return "$name was busy with another sync. Try again in a moment."
            }
            if (c is IOException && c.message?.contains("auth", ignoreCase = true) == true) return "$name didn't recognise this device's key. Unpair it on both, then pair again."
            c = c.cause
        }
        return "Couldn't sync with $name" + (e?.message?.let { ": $it" } ?: ".")
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val s = try { ss.accept() } catch (_: IOException) { break }
            scope.launch(Dispatchers.IO) { s.use { handle(it) } }
        }
    }

    private suspend fun handle(s: Socket) {
        if (!isPrivate(s.inetAddress)) return
        // The handshake comes first, with a short time limit, so a connection that isn't one of your devices can't
        // hold up syncing; only a device that proved it's paired (or has the pairing code) waits for the lock.
        s.soTimeout = 10_000
        var matched: Peer? = null
        var pairing = false
        val ch = try {
            SecureChannel.accept(s.getInputStream(), s.getOutputStream()) { mode, matches ->
                when (mode) {
                    SecureChannel.MODE_PAIR -> pairingSecret?.takeIf { System.currentTimeMillis() < pairingExpires && matches(it) }?.also { pairing = true }
                    else -> session.devices.peers.value.values.firstNotNullOfOrNull { p -> Base64.getDecoder().decode(p.key).takeIf(matches)?.also { matched = p } }
                }
            }
        } catch (_: IOException) { return }
        if (!pairing && matched == null) return
        s.soTimeout = 60_000
        // Another sync is finishing (e.g. both devices synced at once): wait a little rather than drop the caller.
        if (kotlinx.coroutines.withTimeoutOrNull(8_000) { mutex.lock() } == null) return
        try {
            val peer = if (pairing) {
                cancelPairing()
                completePairing(ch, client = false, s.inetAddress, 0)
            } else matched ?: return
            _status.update { it.copy(syncing = peer.displayName) }
            try {
                val r = SyncEngine(session, isBusy).run(ch, peer, initiator = false)
                val msg = if (pairing) "Paired with ${peer.name}. ${r.describe()}" else "Synced with ${peer.displayName}: ${r.describe()}"
                backoff.remove(peer.id)
                _status.update { it.copy(lastResult = msg, lastError = null, failures = it.failures - peer.id, paired = if (pairing) peer.name to ch.safetyCode else it.paired) }
                onChanged()
            } catch (_: Exception) {
                _status.update { it.copy(lastError = "Sync with ${peer.displayName} was interrupted") }
            } finally { _status.update { it.copy(syncing = null) } }
        } finally { mutex.unlock() }
    }

    // ---- discovery ----

    /**
     * Beacons carry only a random nonce, a port and one 8-byte tag per paired device (an HMAC of the nonce under
     * that pairing key). Strangers see random bytes that change every time; no name, model or fixed ID is sent.
     */
    private suspend fun beaconSend() {
        while (scope.isActive && _status.value.running) {
            val peers = session.devices.peers.value.values.toList()
            val sock = udp
            if (peers.isNotEmpty() && sock != null) {
                val nonce = Rng.bytes(16)
                val buf = ByteBuffer.allocate(4 + 16 + 2 + 1 + 8 * minOf(peers.size, 32))
                buf.put("WRB1".toByteArray()).put(nonce).putShort(_status.value.port.toShort()).put(minOf(peers.size, 32).toByte())
                peers.take(32).forEach { p -> buf.put(beaconTag(Base64.getDecoder().decode(p.key), nonce)) }
                val data = buf.array()
                val targets = broadcastAddresses() + peers.mapNotNull { p -> p.lastAddress.takeIf { it.isNotEmpty() }?.let { a -> try { InetAddress.getByName(a) } catch (_: Exception) { null } } }.filter(::isPrivate)
                for (t in targets.distinct()) try { sock.send(DatagramPacket(data, data.size, t, udpPort)) } catch (_: Exception) { }
            }
            delay(5_000)
        }
    }

    private suspend fun beaconListen() {
        val sock = udp ?: return
        val buf = ByteArray(512)
        while (scope.isActive && _status.value.running) {
            val pkt = DatagramPacket(buf, buf.size)
            try { sock.receive(pkt) } catch (_: SocketTimeoutException) { continue } catch (_: Exception) { if (sock.isClosed) return else continue }
            if (pkt.length < 23 || !isPrivate(pkt.address) || String(buf, 0, 4) != "WRB1") continue
            val b = ByteBuffer.wrap(buf, 0, pkt.length)
            (b as java.nio.Buffer).position(4)   // via Buffer: the ByteBuffer-returning overload is missing on older Android
            val nonce = ByteArray(16).also { b.get(it) }
            val port = b.short.toInt() and 0xffff
            val n = b.get().toInt() and 0xff
            if (pkt.length < 23 + 8 * n) continue
            val tags = List(n) { ByteArray(8).also { b.get(it) } }
            val now = System.currentTimeMillis()
            for (p in session.devices.peers.value.values) {
                val want = beaconTag(Base64.getDecoder().decode(p.key), nonce)
                if (tags.any { MessageDigest.isEqual(it, want) }) {
                    _status.update { it.copy(nearby = it.nearby + (p.id to Nearby(pkt.address, port, now))) }
                    val fresh = session.devices.peer(p.id) ?: continue
                    // The device with the smaller ID starts automatic syncs, so two devices don't call each other at the
                    // same moment; the other one steps in only if that hasn't happened for a while.
                    val wait = if (session.devices.me.value.id < p.id) autoSyncMillis else autoSyncMillis * 3
                    val notBefore = backoff[p.id]?.second ?: 0L
                    if (now - fresh.lastSyncAt > wait && now >= notBefore && !mutex.isLocked && autoPending.add(p.id)) {
                        scope.launch {
                            try { delay((Math.random() * 3000).toLong()); syncNow(p.id, manual = false) } catch (_: Exception) { } finally { autoPending.remove(p.id) }
                        }
                    }
                }
            }
            // Forget devices not heard from for a minute.
            _status.update { s -> s.copy(nearby = s.nearby.filterValues { now - it.seenAt < 60_000 }) }
        }
    }

    private fun beaconTag(key: ByteArray, nonce: ByteArray): ByteArray = SecureChannel.hmac(key, "beacon".toByteArray() + nonce).copyOf(8).also { key.fill(0) }

    companion object {
        const val DEFAULT_PORT = 47820
        const val BEACON_PORT = 47821

        /** Private, link-local, loopback and carrier-grade NAT/VPN ranges only. */
        fun isPrivate(a: InetAddress): Boolean {
            if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
            val b = a.address
            if (a is Inet4Address) return (b[0].toInt() and 0xff) == 100 && (b[1].toInt() and 0xc0) == 64
            if (a is Inet6Address) return (b[0].toInt() and 0xfe) == 0xfc
            return false
        }

        fun localAddresses(): List<InetAddress> = try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }.filter { it is Inet4Address && isPrivate(it) }
                .ifEmpty { listOf(InetAddress.getLoopbackAddress()) }
        } catch (_: Exception) { listOf(InetAddress.getLoopbackAddress()) }

        private fun broadcastAddresses(): List<InetAddress> = try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }.filter(::isPrivate) + listOfNotNull(try { InetAddress.getByName("255.255.255.255") } catch (_: Exception) { null })
        } catch (_: Exception) { emptyList() }
    }
}
