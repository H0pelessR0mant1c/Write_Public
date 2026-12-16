package app.write.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.write.core.Library
import app.write.core.vault.ImportException
import app.write.core.vault.Luhn
import app.write.core.vault.PasswordGenerator
import app.write.core.vault.SecretFinding
import app.write.core.vault.SecretScanner
import app.write.core.vault.Strength
import app.write.core.vault.Totp
import app.write.core.vault.VaultImport
import app.write.core.vault.VaultItem
import app.write.core.vault.VaultKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface VaultView {
    data object List : VaultView
    data class Item(val id: String) : VaultView
    data class New(val kind: VaultKind) : VaultView
    /** A new login filled in from a screenshot, to check before saving; [note] says what to double-check. */
    data class FromScreenshot(val item: VaultItem, val note: String) : VaultView
    data object Health : VaultView
    data object Scan : VaultView
}

private val kindLabels = listOf(VaultKind.LOGIN to "Login", VaultKind.WIFI to "Wi-Fi", VaultKind.CARD to "Card", VaultKind.PIN to "PIN", VaultKind.NOTE to "Secure note", VaultKind.IDENTITY to "Identity")
fun kindLabel(k: VaultKind) = kindLabels.first { it.first == k }.second

@Composable
fun VaultScreen(state: AppState, session: Library.Session, compact: Boolean) {
    val platform = LocalPlatform.current
    // The vault is always hidden from screenshots and screen sharing, whatever the general setting.
    DisposableEffect(Unit) {
        platform.setCaptureProtection(true)
        onDispose { state.applyCaptureProtection() }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val open = now < state.vaultOpenUntil
    Box(Modifier.fillMaxSize().arrive(open, Arrive.GROW)) { if (!open) VaultGate(state, session) else VaultHome(state, session, compact) }
}

@Composable
fun VaultGate(state: AppState, session: Library.Session) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Vault", style = Type.title, color = p.fg)
            Reauth(session, "Passwords, PINs, cards and Wi-Fi keys. Confirm it's you to open it; it closes again after ${state.securePrefs.vaultMinutes} minutes.",
                onOk = { state.openVault() }, testTag = "vault", action = "Open vault")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultHome(state: AppState, session: Library.Session, compact: Boolean) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val vault = session.vault
    val items by vault.items.collectAsState()
    var view by remember { mutableStateOf<VaultView>(VaultView.List) }
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<VaultKind?>(null) }
    var trash by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var newMenu by remember { mutableStateOf(false) }
    var importPrompt by remember { mutableStateOf<Pair<PickedFile, app.write.core.vault.VaultImportResult>?>(null) }
    var deletePrompt by remember { mutableStateOf<PickedFile?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(notice) { if (notice != null) { delay(4500); notice = null } }
    platform.BackHandler(enabled = view != VaultView.List) { view = VaultView.List }

    val list = remember(items, query, kind, trash) {
        (if (trash) vault.trash() else vault.search(query)).filter { kind == null || it.kind == kind }
    }
    val health = remember(items) { vault.health(CommonPasswords.set) }

    /**
     * "From a screenshot": the picture is read on this device, login details are looked for, and a new entry opens
     * filled in for checking. The picture isn't kept, and its decoded pixels are dropped as soon as it's read.
     */
    fun fromScreenshot() = scope.launch {
        val f = platform.pick(PickKind.IMAGE) ?: return@launch
        val ocr = platform.ocr ?: run { notice = "Text recognition isn't available on this device."; return@launch }
        try {
            val bytes = withContext(Dispatchers.IO) { Pictures.readLimited(f.open(), Pictures.MAX_FILE) }
            val found = withContext(Dispatchers.Default) {
                val px = platform.pixels(bytes)
                bytes.fill(0)
                val lines = px?.let { ocr.readLines(it) }.orEmpty()
                px?.px?.fill(0)
                app.write.core.scan.Logins.find(lines)
            }
            if (found == null) { notice = "No password found in that picture."; return@launch }
            view = VaultView.FromScreenshot(found.toItem(), found.checkNote())
        } catch (e: TooLarge) { notice = "That file is too large." } catch (e: Exception) { notice = "That picture couldn't be read." }
    }

    fun importFile() = scope.launch {
        val f = platform.pick(PickKind.IMPORT) ?: return@launch
        try {
            val bytes = withContext(Dispatchers.IO) { Pictures.readLimited(f.open(), VaultImport.MAX_BYTES) }
            val r = withContext(Dispatchers.Default) { VaultImport.read(bytes, f.name) }
            bytes.fill(0)
            if (r.items.isEmpty()) notice = "No entries found in that file." else importPrompt = f to r
        } catch (e: ImportException) { notice = e.message } catch (e: TooLarge) { notice = "That file is too large." } catch (e: Exception) { notice = "That file couldn't be read." }
    }

    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            val showList = !compact || view == VaultView.List
            val cols = LocalColumns.current
            if (showList) Column((if (compact) Modifier.fillMaxWidth() else Modifier.width((cols?.list ?: 360f).dp)).fillMaxHeight().padding(start = 16.dp, end = if (compact) 16.dp else 8.dp)) {
                var left by remember { mutableLongStateOf(0L) }
                LaunchedEffect(Unit) { while (true) { left = (state.vaultOpenUntil - System.currentTimeMillis()).coerceAtLeast(0); delay(1000) } }
                Header("Vault") {
                    Tag("Locks in ${left / 60000}:${"%02d".format((left / 1000) % 60)}", icon = Icons.lock, color = p.ok, onClick = { state.closeVault() })
                    Box {
                        IconButton(Icons.plus, "New", modifier = Modifier.tourTarget("vault-new"), size = 38.dp, filled = true) { newMenu = true }
                        androidx.compose.material3.DropdownMenu(newMenu, { newMenu = false }, containerColor = p.s1) {
                            kindLabels.forEach { (k, l) ->
                                androidx.compose.material3.DropdownMenuItem(text = { Text(l, color = p.fg, style = Type.body) }, onClick = { newMenu = false; view = VaultView.New(k) })
                            }
                            androidx.compose.material3.DropdownMenuItem(text = { Text("From a screenshot…", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.scan, p.muted, 18.dp) },
                                onClick = { newMenu = false; fromScreenshot() })
                            androidx.compose.material3.DropdownMenuItem(text = { Text("Import from a browser or app…", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.download, p.muted, 18.dp) },
                                onClick = { newMenu = false; importFile() })
                        }
                    }
                }
                Field(query, { query = it }, "Search the vault", leading = Icons.search, round = true)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("All", on = kind == null && !trash) { kind = null; trash = false }
                    kindLabels.forEach { (k, l) -> if (items.values.any { it.kind == k && !it.isTrashed }) Chip(l, on = kind == k && !trash) { kind = k; trash = false } }
                    Chip("Trash", on = trash) { trash = true; kind = null }
                }
                // The concept's banner: passwords sitting in plain notes, found on this device.
                val notes by session.notes.notes.collectAsState()
                var found by remember { mutableStateOf(0) }
                LaunchedEffect(notes) { found = withContext(Dispatchers.Default) { SecretScanner.scan(session.notes.active()).size } }
                if (found > 0 && !trash) Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.warn.copy(alpha = 0.12f))
                    .border(1.dp, p.warn.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).clickable { view = VaultView.Scan }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.shield, p.warn, 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (found == 1) "1 password found in your notes" else "$found passwords found in your notes", style = Type.label, color = p.fg)
                        Text("Move them into the vault", style = Type.small, color = p.muted)
                    }
                    Icon(Icons.chevronRight, p.muted, 18.dp)
                }
                if (health.total > 0 && !trash) Row(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (p.material) Modifier.background(p.s1) else Modifier.border(1.dp, p.line, RoundedCornerShape(14.dp)))
                    .clickable { view = VaultView.Health }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.key, p.danger, 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Password health: ${health.total} to fix", style = Type.label, color = p.fg, modifier = Modifier.weight(1f))
                    Icon(Icons.chevronRight, p.muted, 18.dp)
                }
                Text(if (trash) "${list.size} in the trash · deleted after 30 days" else "${list.size} item" + if (list.size == 1) "" else "s",
                    style = Type.caps, color = p.muted, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.id }) { i -> VaultRow(i, (view as? VaultView.Item)?.id == i.id && !compact, health.total > 0 && i.id in (health.weak + health.reused + health.common)) { view = VaultView.Item(i.id) } }
                }
            }
            if (!compact) { if (cols != null) ColumnDivider("divider-vault", onDrag = cols.onListDrag, onDone = cols.onDone, onReset = cols.onListReset) else Box(Modifier.width(1.dp).fillMaxHeight().background(p.line)) }
            if (!compact || view != VaultView.List) Box(Modifier.weight(1f).fillMaxHeight()) {
                val back: (() -> Unit)? = if (compact) ({ view = VaultView.List }) else null
                when (val v = view) {
                    VaultView.List -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(if (items.isEmpty()) "Nothing in the vault yet. Press New, or import from your browser." else "Pick an item.", style = Type.body, color = p.muted)
                    }
                    is VaultView.Item -> items[v.id]?.let { ItemEditor(session, it, back, onNotice = { m -> notice = m }, onGone = { view = VaultView.List }) }
                    is VaultView.New -> ItemEditor(session, VaultItem(id = "", kind = v.kind, createdAt = 0, updatedAt = 0), back, onNotice = { m -> notice = m }, onGone = { view = VaultView.List }, onCreated = { view = VaultView.Item(it) })
                    is VaultView.FromScreenshot -> Column {
                        Text(v.note, style = Type.small, color = p.warn, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp))
                        ItemEditor(session, v.item, back, onNotice = { m -> notice = m }, onGone = { view = VaultView.List }, onCreated = { view = VaultView.Item(it) })
                    }
                    VaultView.Health -> HealthView(session, health, back) { view = VaultView.Item(it) }
                    VaultView.Scan -> ScanView(session, back) { notice = it }
                }
            }
        }
        importPrompt?.let { (f, r) ->
            ModalCard(onDismiss = { importPrompt = null }) {
                Text("Import ${r.items.size} item" + (if (r.items.size == 1) "" else "s") + " from ${r.source}?", style = Type.h2, color = p.fg)
                if (r.skipped > 0) Text("${r.skipped} empty or unknown rows will be skipped.", style = Type.small, color = p.muted)
                Text("Exact duplicates of items already in the vault are skipped.", style = Type.small, color = p.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Cancel") { importPrompt = null }
                    Pill("Import", on = true) {
                        val added = vault.importAll(r.items)
                        importPrompt = null
                        val canDelete = f.delete != null
                        notice = "Imported $added. " + if (canDelete) "" else "Delete the export file yourself: it isn't encrypted."
                        if (canDelete) deletePrompt = f
                    }
                }
            }
        }
        deletePrompt?.let { f ->
            ModalCard(onDismiss = { deletePrompt = null }) {
                Text("Delete the export file?", style = Type.h2, color = p.fg)
                Text("“${f.name}” holds your passwords unencrypted. Now that they're in the vault, it's safer to delete it.", style = Type.body, color = p.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Keep it") { deletePrompt = null }
                    Pill("Delete file", danger = true) {
                        val ok = try { f.delete?.invoke() == true } catch (_: Exception) { false }
                        deletePrompt = null
                        notice = if (ok) "Export file deleted." else "Couldn't delete it. Please delete it yourself."
                    }
                }
            }
        }
        notice?.let { Toast(it, Modifier.align(Alignment.BottomCenter)) }
    }
}


@Composable
fun ModalCard(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)).clickable(indication = null, interactionSource = null, onClick = onDismiss),
        contentAlignment = Alignment.Center) {
        Column(Modifier.padding(16.dp).widthIn(max = 420.dp).clip(RoundedCornerShape(12.dp)).background(p.bg).border(1.dp, p.line, RoundedCornerShape(12.dp))
            .clickable(indication = null, interactionSource = null) {}.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable
private fun VaultRow(i: VaultItem, selected: Boolean, flagged: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).then(if (selected) Modifier.background(p.s1) else Modifier)
        .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        VaultLogo(i, 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(i.title.ifBlank { "Untitled" }, style = Type.label.copy(fontSize = Type.body.fontSize), color = p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (i.favorite) Text(" ★", style = Type.small, color = p.accent)
                if (flagged) { Spacer(Modifier.width(6.dp)); Tag("Fix", color = p.warn) }
            }
            Text(listOf(kindLabel(i.kind), i.subtitle()).filter { it.isNotBlank() }.joinToString(" · "), style = Type.small, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The entry's logo: the website's (from the logos that come with Write), or one you choose from your pictures. Your own
 * is shrunk to a small square and kept inside the encrypted entry.
 */
@Composable
private fun LogoRow(d: VaultItem, onLogo: (String) -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        VaultLogo(d, 44.dp)
        Column(Modifier.weight(1f)) {
            Text(when {
                d.logo.isNotBlank() -> "Your own logo"
                d.kind == VaultKind.LOGIN && BrandIcons.match(d.urls) != null -> "Logo of " + BrandIcons.match(d.urls)!!.title + ", matched from the website"
                d.kind == VaultKind.LOGIN -> "Add the website to show its logo, or choose a picture"
                else -> "Choose a picture to show here"
            }, style = Type.small, color = p.muted)
            error?.let { Text(it, style = Type.small, color = p.warn) }
        }
        Pill("Choose picture") {
            scope.launch {
                val f = platform.pick(PickKind.IMAGE) ?: return@launch
                val png = runCatching { if ((f.size ?: 0) > 20_000_000) null else platform.thumbnail(f.open().use { it.readBytes() }, 128) }.getOrNull()
                if (png == null) error = "That picture couldn't be read." else { error = null; onLogo(java.util.Base64.getEncoder().encodeToString(png)) }
            }
        }
        if (d.logo.isNotBlank()) Pill("Remove") { onLogo("") }
    }
}

/** A steady colour per name, for monograms. */
fun monogramColor(name: String): androidx.compose.ui.graphics.Color {
    val hues = listOf(0xFF3B6FD8, 0xFF7B5BD6, 0xFF1E8F86, 0xFF4E8A2E, 0xFFB07A10, 0xFFC0436E, 0xFFB0473A, 0xFF4F5560)
    return androidx.compose.ui.graphics.Color(hues[(name.lowercase().hashCode() and 0x7fffffff) % hues.size])
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemEditor(session: Library.Session, item: VaultItem, onBack: (() -> Unit)?, onNotice: (String) -> Unit, onGone: () -> Unit, onCreated: (String) -> Unit = {}) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val vault = session.vault
    var d by remember(item.id, item.updatedAt) { mutableStateOf(item) }
    val isNew = item.id.isEmpty()
    val changed = d != item
    var confirmPurge by remember { mutableStateOf(false) }
    fun copy(v: String, what: String) { platform.copySecret(v); onNotice("$what copied. The clipboard clears in 30 seconds.") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            onBack?.let { IconButton(Icons.back, "Back to the vault", onClick = it) }
            if (item.isTrashed) {
                Pill("Restore", on = true) { vault.restore(item.id); onNotice("Restored.") }
                Pill("Delete forever", danger = true) { confirmPurge = true }
            } else {
                Pill(if (isNew) "Save" else "Save changes", on = true, enabled = (changed || isNew) && d.title.isNotBlank()) {
                    if (isNew) { val n = vault.create(d); onNotice("Saved in the vault."); onCreated(n.id) } else { vault.update(d); onNotice("Saved.") }
                }
                if (changed && !isNew) Pill("Undo") { d = item }
                if (!isNew) Pill(if (d.favorite) "★ Favourite" else "☆ Favourite") { d = d.copy(favorite = !d.favorite) }
                if (!isNew) Pill("Delete", danger = true) { vault.moveToTrash(item.id); onNotice("Moved to the vault's trash."); onGone() }
            }
        }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(kindLabel(d.kind), style = Type.label, color = p.muted)
            Labeled("Name") { Field(d.title, { d = d.copy(title = it.take(200)) }, "e.g. Bank, Home Wi-Fi", modifier = Modifier.testTag("vault-title")) }
            LogoRow(d) { d = d.copy(logo = it) }
            when (d.kind) {
                VaultKind.LOGIN -> {
                    Labeled("Username or email") { CopyField(d.username, { d = d.copy(username = it) }, "Username", secret = false) { copy(d.username, "Username") } }
                    PasswordField(d.password, { d = d.copy(password = it) }, "Password", ::copy)
                    Labeled("Websites (one per line)") { Field(d.urls.joinToString("\n"), { d = d.copy(urls = it.split('\n').map(String::trim).filter(String::isNotEmpty).take(20)) }, "https://…", singleLine = false) }
                    TotpField(d.totp, { d = d.copy(totp = it) }, ::copy)
                }
                VaultKind.WIFI -> {
                    Labeled("Network name (SSID)") { Field(d.ssid, { d = d.copy(ssid = it.take(64)) }, "Network name") }
                    PasswordField(d.password, { d = d.copy(password = it) }, "Password", ::copy)
                    Labeled("Security") { Segmented(listOf("WPA2" to "WPA2", "WPA3" to "WPA3", "WEP" to "WEP", "" to "Open"), d.wifiSecurity) { d = d.copy(wifiSecurity = it) } }
                }
                VaultKind.CARD -> {
                    Labeled("Name on card") { Field(d.cardholder, { d = d.copy(cardholder = it.take(100)) }, "Name") }
                    Labeled("Card number") { CopyField(d.cardNumber, { v -> d = d.copy(cardNumber = v.filter { it.isDigit() || it == ' ' }.take(23)) }, "Card number", secret = true) { copy(d.cardNumber.filter(Char::isDigit), "Card number") } }
                    if (d.cardNumber.count(Char::isDigit) >= 12 && !Luhn.valid(d.cardNumber)) Text("That card number doesn't check out; please look again.", style = Type.small, color = p.warn)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) { Labeled("Expiry (MM/YY)") { Field(d.expiry, { d = d.copy(expiry = it.take(7)) }, "MM/YY") } }
                        Box(Modifier.weight(1f)) { Labeled("Security code") { CopyField(d.cvv, { v -> d = d.copy(cvv = v.filter(Char::isDigit).take(4)) }, "CVV", secret = true) { copy(d.cvv, "Security code") } } }
                    }
                    Labeled("PIN") { CopyField(d.pin, { v -> d = d.copy(pin = v.filter(Char::isDigit).take(12)) }, "PIN", secret = true) { copy(d.pin, "PIN") } }
                }
                VaultKind.PIN -> {
                    Labeled("PIN") { CopyField(d.pin, { v -> d = d.copy(pin = v.filter(Char::isDigit).take(12)) }, "PIN", secret = true) { copy(d.pin, "PIN") } }
                    Pill("Generate a PIN") { d = d.copy(pin = PasswordGenerator.pin()) }
                }
                VaultKind.IDENTITY -> {
                    Labeled("Full name") { Field(d.fullName, { d = d.copy(fullName = it.take(200)) }, "Name") }
                    Labeled("Email") { Field(d.email, { d = d.copy(email = it.take(200)) }, "Email") }
                    Labeled("Phone") { Field(d.phone, { d = d.copy(phone = it.take(50)) }, "Phone") }
                    Labeled("Address") { Field(d.address, { d = d.copy(address = it.take(500)) }, "Address", singleLine = false) }
                }
                VaultKind.NOTE -> {}
            }
            Labeled(if (d.kind == VaultKind.NOTE) "Secure note" else "Notes") { Field(d.notes, { d = d.copy(notes = it.take(20_000)) }, "Anything else to keep with it", singleLine = false) }
            if (d.history.isNotEmpty()) {
                var showHist by remember(item.id) { mutableStateOf(false) }
                Pill(if (showHist) "Hide earlier passwords" else "Earlier passwords (${d.history.size})") { showHist = !showHist }
                if (showHist) d.history.forEach { h ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(h.value, style = Type.body.copy(fontFamily = FontFamily.Monospace), color = p.fg, modifier = Modifier.weight(1f))
                        Text("until ${shortTime(h.until)}", style = Type.small, color = p.muted)
                        Pill("Copy") { copy(h.value, "Password") }
                    }
                }
            }
            if (!isNew) Text("Created ${fullTime(item.createdAt)} · changed ${fullTime(item.updatedAt)}", style = Type.small, color = p.muted)
        }
    }
    if (confirmPurge) ModalCard(onDismiss = { confirmPurge = false }) {
        Text("Delete forever?", style = Type.h2, color = p.fg)
        Text("“${item.title}” will be permanently deleted. This can't be undone.", style = Type.body, color = p.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("Cancel") { confirmPurge = false }
            Pill("Delete forever", danger = true) { vault.purge(item.id); confirmPurge = false; onGone() }
        }
    }
}

@Composable
private fun Labeled(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = Type.small, color = LocalPalette.current.muted)
        content()
    }
}

@Composable
private fun CopyField(value: String, onChange: (String) -> Unit, placeholder: String, secret: Boolean, onCopy: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Field(value, onChange, placeholder, secret = secret && !show, modifier = Modifier.weight(1f))
        if (secret) Pill(if (show) "Hide" else "Show") { show = !show }
        Pill("Copy", enabled = value.isNotEmpty(), onClick = onCopy)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, copy: (String, String) -> Unit) {
    val p = LocalPalette.current
    var gen by remember { mutableStateOf(false) }
    var len by remember { mutableStateOf(20) }
    var symbols by remember { mutableStateOf(true) }
    Labeled(label) {
        CopyField(value, onChange, label, secret = true) { copy(value, label) }
        if (value.isNotEmpty()) {
            val s = Strength.estimate(value, CommonPasswords.set)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(4) { i -> Box(Modifier.size(width = 28.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(if (i < s.score) (if (s.score >= 3) p.accent else p.warn) else p.line)) }
                Spacer(Modifier.width(6.dp))
                Text(s.label, style = Type.small, color = if (s.score >= 3) p.muted else p.warn)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(if (gen) "Hide generator" else "Generate") { gen = !gen }
            if (gen) {
                listOf(14, 20, 32).forEach { n -> Pill("$n", on = len == n) { len = n } }
                Pill("Symbols", on = symbols) { symbols = !symbols }
                Pill("Use new password", on = true) { onChange(PasswordGenerator.generate(PasswordGenerator.Options(length = len, symbols = symbols))) }
            }
        }
    }
}

@Composable
private fun TotpField(secret: String, onChange: (String) -> Unit, copy: (String, String) -> Unit) {
    val p = LocalPalette.current
    Labeled("Two-factor (TOTP) key or otpauth:// link") {
        Field(secret, onChange, "Optional", secret = true)
        val t = remember(secret) { Totp.parse(secret) }
        if (secret.isNotBlank() && t == null) Text("That isn't a valid authenticator key.", style = Type.small, color = p.warn)
        if (t != null) {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(t) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
            val code = t.code(now)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(code.chunked(3).joinToString(" "), style = Type.h1.copy(fontFamily = Fonts.mono), color = p.fg)
                val secs = t.secondsLeft(now)
                Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                    val ring = if (secs <= 5) p.danger else p.accent
                    val track = p.line
                    androidx.compose.foundation.Canvas(Modifier.size(28.dp)) {
                        drawCircle(track, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                        drawArc(ring, -90f, 360f * secs / t.period.toFloat(), false, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    }
                    Text("$secs", style = Type.small, color = p.muted)
                }
                Pill("Copy code") { copy(code, "Code") }
            }
        }
    }
}

@Composable
private fun HealthView(session: Library.Session, h: app.write.core.vault.VaultHealth, onBack: (() -> Unit)?, open: (String) -> Unit) {
    val p = LocalPalette.current
    val items = session.vault.items.collectAsState().value
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        onBack?.let { IconButton(Icons.back, "Back to the vault", onClick = it) }
        Text("Password health", style = Type.h1, color = p.fg)
        Text("Checked on this device against a built-in list of common passwords. Nothing is sent anywhere.", style = Type.small, color = p.muted)
        if (h.total == 0) Text("No problems found.", style = Type.body, color = p.fg)
        @Composable fun group(title: String, why: String, ids: Set<String>) {
            if (ids.isEmpty()) return
            Spacer(Modifier.height(6.dp))
            Text("$title (${ids.size})", style = Type.h2, color = p.fg)
            Text(why, style = Type.small, color = p.muted)
            ids.mapNotNull { items[it] }.sortedBy { it.title.lowercase() }.forEach { i -> VaultRow(i, false, false) { open(i.id) } }
        }
        group("Common", "These are among the most-used passwords and get guessed first.", h.common)
        group("Reused", "The same password on several logins: one leak opens all of them.", h.reused)
        group("Weak", "Short or predictable. Use Generate for a strong one.", h.weak - h.common)
    }
}

@Composable
private fun ScanView(session: Library.Session, onBack: (() -> Unit)?, onNotice: (String) -> Unit) {
    val p = LocalPalette.current
    val notes by session.notes.notes.collectAsState()
    var ignored by remember { mutableStateOf(setOf<String>()) }
    val findings = remember(notes, ignored) { SecretScanner.scan(session.notes.active()).filter { key(it) !in ignored } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        onBack?.let { IconButton(Icons.back, "Back to the vault", onClick = it) }
        Text("Passwords in your notes", style = Type.h1, color = p.fg)
        Text("Lines in your notes that look like passwords, PINs or Wi-Fi keys. Move them one at a time: the line is taken out of the note and saved in the vault. Nothing moves unless you say so.",
            style = Type.small, color = p.muted)
        if (findings.isEmpty()) Text("Nothing found.", style = Type.body, color = p.fg)
        findings.forEach { f -> FindingRow(f, session, onMoved = { onNotice("Moved to the vault.") }, onIgnore = { ignored = ignored + key(f) }) }
    }
}

private fun key(f: SecretFinding) = f.noteId + "|" + f.blockId + "|" + f.matched

@Composable
private fun FindingRow(f: SecretFinding, session: Library.Session, onMoved: () -> Unit, onIgnore: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().border(1.dp, p.line, RoundedCornerShape(8.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(f.label, style = Type.label, color = p.fg)
        Text(listOfNotNull(f.ssid.takeIf { it.isNotEmpty() }, f.username.takeIf { it.isNotEmpty() }, "•".repeat(minOf(12, f.secret.length))).joinToString(" · "), style = Type.small, color = p.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("Move to vault", on = true) {
                val note = session.notes.get(f.noteId) ?: return@Pill
                session.vault.create(SecretScanner.toItem(f, note.title))
                session.notes.update(SecretScanner.removeFrom(note, f))
                onMoved()
            }
            Pill("Not a password", onClick = onIgnore)
        }
    }
}

/** A vault login from what was found in a screenshot. */
internal fun app.write.core.scan.FoundLogin.toItem() = VaultItem(
    id = "", kind = VaultKind.LOGIN, title = site.ifBlank { "Login" }.take(200), username = username, password = password,
    urls = listOfNotNull(site.takeIf { it.contains('.') && ' ' !in it }), createdAt = 0, updatedAt = 0,
)

/** What to double-check before saving: characters that are easy to misread, by position. */
internal fun app.write.core.scan.FoundLogin.checkNote(): String {
    val at = unsure.sorted().map { it + 1 }
    return if (at.isEmpty()) "Read from your screenshot on this device. Check it before saving; the picture isn't kept."
    else "Read from your screenshot on this device. Check the password's character" + (if (at.size == 1) " " else "s ") +
        at.take(8).joinToString(", ") + (if (at.size > 8) "…" else "") + ": they're easy to misread (0 and O, l and 1). The picture isn't kept."
}
