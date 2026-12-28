package app.write.ui

import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.core.animateFloat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.write.core.Library
import app.write.core.devices.CodeNames
import app.write.core.devices.Peer
import app.write.core.sync.PairingCode
import app.write.core.sync.SyncStatus
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(state: AppState, session: Library.Session, compact: Boolean, onBack: (() -> Unit)?) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val me by session.devices.me.collectAsState()
    val peers by session.devices.peers.collectAsState()
    val sync = state.sync
    val status by (sync?.status ?: remember { kotlinx.coroutines.flow.MutableStateFlow(SyncStatus()) }).collectAsState()
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var name by remember(me.name) { mutableStateOf(me.name) }
    var showPair by remember { mutableStateOf(false) }
    var enterCode by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var unpair by remember { mutableStateOf<Peer?>(null) }
    var rename by remember { mutableStateOf<Peer?>(null) }
    LaunchedEffect(notice) { if (notice != null) { delay(5000); notice = null } }
    platform.BackHandler(enabled = onBack != null) { onBack?.invoke() }

    fun pair(text: String) {
        val c = PairingCode.decode(text)
        if (c == null) { notice = "That isn't a Write pairing code."; return }
        val svc = state.sync ?: run { notice = "Turn on syncing first."; return }
        busy = true
        scope.launch {
            try { val (peer, _) = svc.pairWith(c); notice = "Paired with ${peer.name}."; enterCode = false; code = "" }
            catch (e: Exception) { notice = e.message ?: "Pairing didn't work." }
            finally { busy = false }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (compact) 18.dp else 40.dp, vertical = 20.dp)) {
            Column(Modifier.widthIn(max = 600.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Header("Devices", onBack = onBack) {
                    Tag(when { !state.securePrefs.syncEnabled -> "Sync off"; status.syncing != null -> "Syncing…"; else -> "${status.nearby.size} nearby" },
                        icon = Icons.wifi, color = if (state.securePrefs.syncEnabled) p.ok else p.muted)
                }
                Radar(me.name, me.color, peers.values.toList(), status.nearby.keys, state.securePrefs.syncEnabled)
                Explain("Syncs over your own Wi-Fi. No cloud, no account.", "Your devices sync directly with each other; no server is involved. Everything is encrypted end to end with keys made when you pair.")

                SectionTitle("This device")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Badge(me.name, me.color, 40)
                    Column(Modifier.weight(1f)) {
                        Field(name, { name = it.take(40) }, "Code name", modifier = Modifier.testTag("device-name"))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Save name", on = true, enabled = name.isNotBlank() && name.trim() != me.name) { session.devices.rename(name); notice = "Paired devices see the new name after the next sync." }
                    Pill("Shuffle") { name = session.devices.shuffle() }
                    CodeNames.colors.forEach { c ->
                        Box(Modifier.size(26.dp).clip(RoundedCornerShape(99.dp)).background(parseColor(c))
                            .then(if (c == me.color) Modifier.border(2.dp, p.fg, RoundedCornerShape(99.dp)) else Modifier).clickable { session.devices.setColor(c) })
                    }
                }
                Text("The name is only ever sent inside the encrypted link, so only your paired devices see it.", style = Type.small, color = p.muted)

                SectionTitle("Syncing")
                SettingRow("Sync with paired devices", detail = "Only on your own network, only with devices you paired.") {
                    Switch(state.securePrefs.syncEnabled) { v -> state.updateSecure { it.copy(syncEnabled = v) } }
                }
                Text(when {
                    !state.securePrefs.syncEnabled -> "Off: Write makes no network connections at all."
                    status.syncing != null -> "Syncing with ${status.syncing}…"
                    status.connecting != null -> "Trying to reach ${status.connecting}…"
                    else -> "Looking for your paired devices on this network while Write is open and unlocked."
                }, style = Type.small, color = p.muted)
                status.lastResult?.let { Text(it, style = Type.small, color = p.fg) }
                status.lastError?.let { Text(it, style = Type.small, color = p.warn) }

                SectionTitle("Pair a device")
                if (!state.securePrefs.syncEnabled) Text("Turn syncing on to pair.", style = Type.small, color = p.muted) else {
                    FlowRow(Modifier.tourTarget("pair-code"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill(if (showPair) "Hide my code" else "Show my pairing code", on = showPair) {
                            showPair = !showPair
                            if (showPair) sync?.startPairing() else sync?.cancelPairing()
                        }
                        if (platform.canScanQr) Pill("Scan a code") { scanning = true }
                        Pill(if (enterCode) "Cancel" else "Enter a code") { enterCode = !enterCode }
                    }
                    status.pairing?.takeIf { showPair }?.let { pc -> PairingPanel(pc, onCopy = { platform.copyText(pc.encode()); notice = "Code copied. It works once, for 5 minutes." }) }
                    if (enterCode) {
                        Field(code, { code = it.trim() }, "Paste the code from your other device (starts with WRITE1:)", modifier = Modifier.testTag("pair-code"))
                        Pill(if (busy) "Pairing…" else "Pair", on = true, enabled = code.isNotEmpty() && !busy) { pair(code) }
                    }
                    status.paired?.let { (who, safety) ->
                        Column(Modifier.fillMaxWidth().border(1.dp, p.accent, RoundedCornerShape(8.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Paired with $who", style = Type.label, color = p.fg)
                            Text("Safety code ${safety.chunked(3).joinToString(" ")}. Both screens should show the same six digits.", style = Type.small, color = p.muted)
                        }
                    }
                }

                SectionTitle("Paired devices")
                if (peers.isEmpty()) Text("None yet.", style = Type.small, color = p.muted)
                peers.values.sortedBy { it.displayName.lowercase() }.forEach { peer ->
                    PeerRow(peer, status.nearby.containsKey(peer.id), status.failures[peer.id],
                        busy = status.syncing == peer.displayName || status.connecting == peer.displayName,
                        onSync = {
                            val svc = state.sync ?: run { notice = "Syncing is off."; return@PeerRow }
                            scope.launch { notice = try { "Synced: " + svc.syncNow(peer.id).describe() } catch (e: Exception) { e.message ?: "Couldn't sync." } }
                        },
                        onVault = { session.devices.savePeer(peer.copy(includeVault = !peer.includeVault)) },
                        onRename = { rename = peer }, onUnpair = { unpair = peer })
                }

                SectionTitle("Where Devices lives")
                // The same setting as Settings › Appearance › Bottom bar: the bar holds up to four tabs.
                val bar = state.securePrefs.bar()
                fun setBar(tabs: List<Tab>) = state.updateSecure { it.copy(barTabs = tabs.map { t -> t.name.lowercase() }, devicesInBar = Tab.DEVICES in tabs) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("In Settings", on = Tab.DEVICES !in bar) { setBar(bar - Tab.DEVICES) }
                    Pill(if (compact) "In the bottom bar" else "In the sidebar", on = Tab.DEVICES in bar, enabled = Tab.DEVICES in bar || bar.size < 4) { setBar(bar + Tab.DEVICES) }
                }
                if (Tab.DEVICES !in bar && bar.size >= 4) Text(if (compact) "The bottom bar is full (four tabs). Take one out in Settings › Appearance › Bottom bar to make room."
                    else "This follows the phone's bottom bar, which is full (four tabs). Take one out in Settings › Appearance › Bottom bar to make room.",
                    style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                LaraSettings(state, session)
            }
        }
        if (scanning) Box(Modifier.fillMaxSize().background(Color.Black)) {
            platform.QrScanner(onResult = { scanning = false; pair(it) }, onCancel = { scanning = false })
        }
        unpair?.let { peer ->
            ModalCard(onDismiss = { unpair = null }) {
                Text("Unpair ${peer.displayName}?", style = Type.h2, color = p.fg)
                Text("Its pairing key is deleted from this device, so it can't sync with this one again unless you pair afresh. Notes already on it stay there.", style = Type.body, color = p.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Cancel") { unpair = null }
                    Pill("Unpair", danger = true) { session.devices.removePeer(peer.id); unpair = null }
                }
            }
        }
        rename?.let { peer ->
            var nick by remember(peer.id) { mutableStateOf(peer.nickname) }
            ModalCard(onDismiss = { rename = null }) {
                Text("Nickname for ${peer.name}", style = Type.h2, color = p.fg)
                Text("Only shown on this device.", style = Type.small, color = p.muted)
                Field(nick, { nick = it.take(40) }, peer.name)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Cancel") { rename = null }
                    Pill("Save", on = true) { session.devices.savePeer(peer.copy(nickname = nick.trim())); rename = null }
                }
            }
        }
        notice?.let { Toast(it, Modifier.align(Alignment.BottomCenter)) }
    }
}

/**
 * The concept's radar: this device in the middle, paired devices around it, lit when they're on the same
 * network right now. Positions are steady per device. Purely a picture of what discovery already knows.
 */
@Composable
private fun Radar(myName: String, myColor: String, peers: List<Peer>, nearby: Set<String>, on: Boolean) {
    val p = LocalPalette.current
    val sweep = androidx.compose.animation.core.rememberInfiniteTransition(label = "radar")
    val angle by sweep.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(4200, easing = androidx.compose.animation.core.LinearEasing)), label = "sweep")
    Box(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(18.dp)).then(if (p.material) Modifier.background(p.s1) else Modifier.border(1.dp, p.line, RoundedCornerShape(18.dp))),
        contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val c = center; val r = size.minDimension * 0.44f
            for (k in 1..3) drawCircle(p.line, r * k / 3f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            if (on) rotate(angle, c) {
                drawArc(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Color.Transparent, p.accent.copy(alpha = 0.28f)), c), 270f, 60f, true,
                    topLeft = androidx.compose.ui.geometry.Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2))
            }
            peers.forEach { peer ->
                val h = (peer.id.hashCode() and 0x7fffffff)
                val a = Math.toRadians((h % 360).toDouble())
                val d = r * (0.55f + (h / 360 % 40) / 100f)
                val pos = androidx.compose.ui.geometry.Offset(c.x + (kotlin.math.cos(a) * d).toFloat(), c.y + (kotlin.math.sin(a) * d).toFloat())
                val lit = peer.id in nearby
                drawCircle(parseColor(peer.color).copy(alpha = if (lit) 1f else 0.3f), 9.dp.toPx(), pos)
                if (lit) drawCircle(parseColor(peer.color).copy(alpha = 0.35f), 15.dp.toPx(), pos, style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Badge(myName, myColor, 34)
            Text(myName, style = Type.small, color = p.fg, modifier = Modifier.padding(top = 4.dp))
        }
        Text(if (peers.isEmpty()) "No paired devices yet" else "${peers.count { it.id in nearby }} of ${peers.size} on this network",
            style = Type.small, color = p.muted, modifier = Modifier.align(Alignment.BottomStart).padding(12.dp))
    }
}

@Composable
private fun SectionTitle(t: String) {
    Spacer(Modifier.height(8.dp))
    Text(t.uppercase(), style = Type.label, color = LocalPalette.current.muted)
}

@Composable
fun Badge(name: String, color: String, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).clip(RoundedCornerShape(99.dp)).background(parseColor(color)), contentAlignment = Alignment.Center) {
        Text(name.split(' ').mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""), style = Type.label, color = Color.White)
    }
}

@Composable
private fun PairingPanel(code: PairingCode, onCopy: () -> Unit) {
    val p = LocalPalette.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(code) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    Column(Modifier.fillMaxWidth().border(1.dp, p.line, RoundedCornerShape(10.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("On your other device, open Write › Devices › Scan a code (or Enter a code).", style = Type.small, color = p.muted)
        Box(Modifier.background(Color.White).padding(10.dp)) { Qr(code.encode(), 220) }
        Text("${code.name} · works once, for 5 minutes", style = Type.small, color = p.muted)
        Pill("Copy code as text", onClick = onCopy)
    }
}

/** Draws a QR code (error correction M) as plain squares; nothing leaves the device. */
@Composable
fun Qr(text: String, sizeDp: Int) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 1))
    }
    Canvas(Modifier.size(sizeDp.dp).testTag("qr")) {
        val cell = size.width / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix.get(x, y))
            drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeerRow(peer: Peer, nearby: Boolean, failure: String?, busy: Boolean, onSync: () -> Unit, onVault: () -> Unit, onRename: () -> Unit, onUnpair: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().border(1.dp, p.line, RoundedCornerShape(10.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Badge(peer.name, peer.color, 34)
            Column(Modifier.weight(1f)) {
                Text(peer.displayName, style = Type.label.copy(fontSize = Type.body.fontSize), color = p.fg)
                Text(listOfNotNull(
                    peer.name.takeIf { peer.nickname.isNotBlank() },
                    peer.platform.takeIf { it.isNotBlank() },
                    if (nearby) "seen on this Wi-Fi" else null,
                    if (peer.lastSyncAt > 0) "synced ${shortTime(peer.lastSyncAt)}" else "not synced yet",
                ).joinToString(" · "), style = Type.small, color = if (nearby) p.accent else p.muted)
                // The last sync's result says when it was, so an old "up to date" isn't read as now.
                if (peer.lastSummary.isNotBlank() && peer.lastSyncAt > 0) Text("Last sync, ${shortTime(peer.lastSyncAt)}: ${peer.lastSummary.replaceFirstChar { it.lowercase() }}", style = Type.small, color = p.muted)
                if (failure != null) Text(failure, style = Type.small, color = p.warn, modifier = Modifier.testTag("peer-failure"))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(if (busy) "Syncing…" else "Sync now", on = true, enabled = !busy, onClick = onSync)
            Pill(if (peer.includeVault) "Vault: included" else "Vault: not shared", onClick = onVault)
            Pill("Nickname", onClick = onRename)
            Pill("Unpair", danger = true, onClick = onUnpair)
        }
    }
}
