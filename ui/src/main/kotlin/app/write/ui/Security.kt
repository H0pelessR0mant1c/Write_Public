package app.write.ui

import androidx.compose.foundation.layout.Box

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.write.core.Library
import app.write.core.TooManyAttemptsException
import app.write.core.keys.PassphrasePolicy
import app.write.core.keys.RecoveryCode
import app.write.core.keys.WrongPassphraseException
import app.write.core.store.StoreLockedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Session meta key: "1" once the person confirmed they saved the recovery code. */
internal const val RECOVERY_SAVED = "recovery-saved"

private fun Modifier.onEnter(f: () -> Unit) = onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Enter) { f(); true } else false }

/** Hint text for a new passphrase, or null when it's fine. */
internal fun passphraseHint(pass: String, confirm: String): Pair<String, Boolean> {
    val policy = PassphrasePolicy.check(pass.toCharArray(), CommonPasswords.set)
    return when {
        pass.isEmpty() -> "At least ${PassphrasePolicy.MIN_LENGTH} characters. A few unrelated words work well." to false
        policy is PassphrasePolicy.Result.TooShort -> "${pass.codePointCount(0, pass.length)} of ${policy.min} characters" to false
        policy == PassphrasePolicy.Result.Common -> "That's on the list of commonly used passwords. Pick something else." to true
        policy == PassphrasePolicy.Result.Repetitive -> "Too repetitive. Try a few different words." to true
        policy == PassphrasePolicy.Result.TooLong -> "That's too long." to true
        confirm.isNotEmpty() && confirm != pass -> "The two don't match yet." to true
        confirm.isEmpty() -> "Good. Type it again below." to false
        else -> "Good." to false
    }
}

internal fun passphraseOk(pass: String, confirm: String) =
    PassphrasePolicy.check(pass.toCharArray(), CommonPasswords.set) == PassphrasePolicy.Result.Ok && pass == confirm

/**
 * First launch. The phone lock (or Windows Hello) is the everyday way in; a passphrase is optional; a recovery code
 * is always made and shown once. Without phone lock on this device a passphrase is required.
 */
@Composable
fun SetupScreen(state: AppState) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val qu = platform.quickUnlock
    val canPhone = remember { qu?.available() == true }
    var usePassphrase by remember { mutableStateOf(!canPhone) }
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // After creating: the open session, waiting for phone lock and the recovery code to be dealt with.
    var created by remember { mutableStateOf<Library.Session?>(null) }
    var code by remember { mutableStateOf<CharArray?>(null) }
    var needsWayIn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val ready = !busy && (!usePassphrase || passphraseOk(pass, confirm)) && (usePassphrase || canPhone)

    fun turnOnPhoneLock(s: Library.Session) {
        val q = qu ?: return
        busy = true; error = null
        scope.launch {
            try {
                if (q.enable(s)) needsWayIn = false
                else if (!s.hasPassphrase) { needsWayIn = true; error = "${q.name.replaceFirstChar { it.uppercase() }} wasn't turned on." }
            } catch (e: QuickUnlockException) {
                if (!s.hasPassphrase) needsWayIn = true
                error = e.message
            } finally { busy = false }
        }
    }

    fun submit() {
        if (!ready) return
        busy = true; error = null
        val chars = if (usePassphrase) pass.toCharArray() else null
        scope.launch {
            try {
                val (s, c) = withContext(Dispatchers.Default) { state.library.createWithRecovery(chars, state.argon2) }
                pass = ""; confirm = ""
                created = s; code = c
                if (canPhone && qu != null) {
                    try {
                        if (!qu.enable(s) && chars == null) { needsWayIn = true; error = "${qu.name.replaceFirstChar { it.uppercase() }} wasn't turned on." }
                    } catch (e: QuickUnlockException) {
                        if (chars == null) needsWayIn = true
                        error = e.message
                    }
                }
            } catch (e: Exception) {
                error = "Couldn't create the library: ${e.message ?: "unknown error"}"
            } finally {
                chars?.fill('\u0000'); busy = false
            }
        }
    }

    LockFrame {
        val s = created
        val c = code
        when {
            s != null && needsWayIn -> {
                // Phone lock failed and there's no passphrase: don't leave the person with only the recovery code.
                Text("One more step", style = Type.title, color = p.fg)
                Text("Write needs an everyday way to open your notes. Try ${LocalPlatform.current.unlockName()} again, or set a passphrase instead.",
                    style = Type.body, color = p.muted, textAlign = TextAlign.Center)
                if (qu != null) PrimaryButton(if (busy) "Waiting…" else "Try ${qu.name} again", Modifier.fillMaxWidth(), enabled = !busy, icon = Icons.finger) { turnOnPhoneLock(s) }
                Field(pass, { pass = it }, "Passphrase", secret = true, modifier = Modifier.testTag("setup-pass"))
                Field(confirm, { confirm = it }, "Type it again", secret = true, modifier = Modifier.testTag("setup-confirm"))
                val (h, bad) = passphraseHint(pass, confirm)
                Text(h, style = Type.small, color = if (bad) p.warn else p.muted)
                Pill("Use this passphrase", on = true, enabled = !busy && passphraseOk(pass, confirm)) {
                    val n = pass.toCharArray(); busy = true; error = null
                    scope.launch {
                        try { withContext(Dispatchers.Default) { s.addPassphrase(n) }; pass = ""; confirm = ""; needsWayIn = false }
                        catch (e: Exception) { error = "Couldn't set it: ${e.message ?: "unknown error"}" }
                        finally { n.fill('\u0000'); busy = false }
                    }
                }
                error?.let { Text(it, style = Type.small, color = p.danger, textAlign = TextAlign.Center) }
            }
            s != null && c != null -> {
                RecoveryCodeCard(c, onSaved = {
                    runCatching { s.putMeta(RECOVERY_SAVED, "1") }
                    c.fill('\u0000'); code = null; created = null
                    state.attach(s)
                })
                error?.let { Text(it, style = Type.small, color = p.warn, textAlign = TextAlign.Center) }
            }
            else -> {
                Text(if (canPhone) "Write opens with ${qu!!.name}, like your other private apps. Everything it stores is encrypted, on this device only."
                    else "Set a passphrase to protect your notes. Everything Write stores is encrypted with it, on this device only.",
                    style = Type.body, color = p.muted, textAlign = TextAlign.Center)
                if (canPhone) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { usePassphrase = !usePassphrase }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        CheckBox(usePassphrase)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Also set a passphrase", style = Type.body, color = p.fg)
                            Explain("Optional, as a second way in.", "Useful if ${LocalPlatform.current.unlockName()} ever stops working, and needed to open a backup on another device (the recovery code works too).")
                        }
                    }
                }
                AnimatedVisibility(usePassphrase) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Field(pass, { pass = it }, "Passphrase", secret = true, modifier = Modifier.testTag("setup-pass"))
                        Field(confirm, { confirm = it }, "Type it again", secret = true, modifier = Modifier.testTag("setup-confirm").onEnter { submit() })
                        val (h, bad) = passphraseHint(pass, confirm)
                        Text(h, style = Type.small, color = if (bad) p.warn else p.muted)
                    }
                }
                Text("Next you'll get a recovery code: the one way back in if you lose this device's lock${if (canPhone) "" else " and forget the passphrase"}.",
                    style = Type.small, color = p.muted, textAlign = TextAlign.Center)
                PrimaryButton(if (busy) "Creating…" else if (canPhone && !usePassphrase) "Set up with ${qu!!.name}" else "Create library",
                    Modifier.fillMaxWidth().testTag("setup-create"), enabled = ready, icon = if (canPhone && !usePassphrase) Icons.finger else null) { submit() }
                error?.let { Text(it, style = Type.small, color = p.danger, textAlign = TextAlign.Center) }
                Spacer(Modifier.height(10.dp))
                Text("Moving from another device?", style = Type.small, color = p.muted)
                Pill("Restore from a backup", enabled = !busy) {
                    scope.launch {
                        val f = platform.pick(PickKind.BACKUP) ?: return@launch
                        busy = true; error = null
                        try {
                            withContext(Dispatchers.IO) { f.open().use { state.library.restoreBackup(it) } }
                            state.refresh()
                        } catch (e: app.write.core.BackupException) {
                            error = e.message
                        } catch (e: Exception) {
                            error = "Couldn't restore: ${e.message ?: "unknown error"}"
                        } finally { busy = false }
                    }
                }
            }
        }
    }
}

/** Shows a new recovery code once, with copy / save, and waits for the person to confirm they've kept it. */
@Composable
internal fun RecoveryCodeCard(code: CharArray, onSaved: () -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    var kept by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val shown = remember(code) { RecoveryCode.format(code) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Your recovery code", style = Type.title, color = p.fg)
        Text("If you lose this device, reset it or forget your passphrase, this code opens your notes and your backups. " +
            "Write shows it only now and can't show it again. Write it down or save it somewhere only you can reach.",
            style = Type.small, color = p.muted, textAlign = TextAlign.Center)
        Column(Modifier.fillMaxWidth().background(p.s1, RoundedCornerShape(12.dp)).border(1.dp, p.line, RoundedCornerShape(12.dp)).padding(16.dp).testTag("recovery-code"),
            horizontalAlignment = Alignment.CenterHorizontally) {
            shown.split('-').chunked(4).forEach { row ->
                Text(row.joinToString("  "), style = Type.body.copy(fontFamily = FontFamily.Monospace, fontSize = 17.sp, letterSpacing = 1.sp), color = p.fg)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("Copy", icon = Icons.copy) { platform.copySecret(shown); note = "Copied. It's cleared from the clipboard in 30 seconds." }
            Pill("Save as file…", icon = Icons.download) {
                scope.launch {
                    val ok = runCatching {
                        platform.save("Write recovery code.txt", "text/plain") { out ->
                            out.write(("Write recovery code\n\n$shown\n\nKeep this private. It opens your Write notes and backups.\n").toByteArray(Charsets.UTF_8))
                        }
                    }.getOrDefault(false)
                    if (ok) note = "Saved. Keep that file somewhere private, not next to your backups."
                }
            }
        }
        note?.let { Text(it, style = Type.small, color = p.muted, textAlign = TextAlign.Center) }
        Row(Modifier.fillMaxWidth().clickable { kept = !kept }.padding(vertical = 4.dp).testTag("recovery-kept"), verticalAlignment = Alignment.CenterVertically) {
            CheckBox(kept)
            Spacer(Modifier.width(10.dp))
            Text("I've kept my recovery code somewhere safe.", style = Type.small, color = p.fg)
        }
        PrimaryButton("Done", Modifier.fillMaxWidth().testTag("recovery-done"), enabled = kept) { onSaved() }
    }
}

/** Reads the recovery code typed into a field (spaces, dashes and lower case are fine). */
private fun looksLikeRecoveryCode(s: String) = RecoveryCode.normalise(s.toCharArray())?.also { it.fill('\u0000') } != null

@Composable
fun UnlockScreen(state: AppState) {
    val p = LocalPalette.current
    val qu = LocalPlatform.current.quickUnlock
    val lib = state.library
    val hasPass = remember(state.generation) { runCatching { lib.hasPassphrase }.getOrDefault(true) }
    val hasRecovery = remember(state.generation) { runCatching { lib.hasRecoveryCode }.getOrDefault(false) }
    val phone = remember(state.generation) { qu != null && runCatching { lib.hasDeviceUnlock }.getOrDefault(false) && qu.available() }
    var mode by remember { mutableStateOf(if (phone) "phone" else if (hasPass) "pass" else "code") }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var keyLost by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    fun phoneUnlock() {
        val q = qu ?: return
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                val s = q.unlock(lib)
                if (s != null) state.attach(s)
            } catch (e: QuickUnlockException) {
                error = e.message; keyLost = e.keyLost
                if (e.keyLost) mode = if (hasPass) "pass" else "code"
            } catch (e: StoreLockedException) {
                error = "Write is already open in another window."
            } finally { busy = false }
        }
    }

    fun submit() {
        if (text.isEmpty() || busy) return
        busy = true; error = null
        val chars = text.toCharArray()
        val recovery = mode == "code"
        scope.launch {
            try {
                val s = withContext(Dispatchers.Default) { if (recovery) lib.unlockWithRecovery(chars) else lib.unlock(chars) }
                text = ""
                // The phone-lock key was lost: point at Settings so it gets set up again.
                if (keyLost || (qu != null && !phone && qu.available())) state.pendingNotice = "Turn on ${state.platform?.unlockName() ?: "phone lock"} again in Settings › Security."
                state.attach(s)
            } catch (e: WrongPassphraseException) {
                error = if (recovery) "That recovery code isn't right. Check each group of four." else "That passphrase isn't right."
            } catch (e: TooManyAttemptsException) {
                error = "Too many tries. Wait ${(e.retryAfterMillis + 999) / 1000} s and try again."
            } catch (e: StoreLockedException) {
                error = "Write is already open in another window."
            } catch (e: Exception) {
                error = "Couldn't open the library: ${e.message ?: "unknown error"}"
            } finally {
                chars.fill('\u0000'); busy = false
            }
        }
    }

    // Phone lock first: ask straight away, like other private apps do.
    LaunchedEffect(Unit) { if (phone) phoneUnlock() }
    LaunchedEffect(mode) { text = ""; if (mode != "phone") runCatching { focus.requestFocus() } }

    LockFrame {
        when (mode) {
            "phone" -> {
                PrimaryButton(if (busy) "Waiting for ${qu!!.name}…" else qu!!.label, Modifier.fillMaxWidth().testTag("unlock-phone"), enabled = !busy, icon = Icons.finger) { phoneUnlock() }
                // Windows: the Hello prompt is another program's window and can open behind Write; this brings it forward.
                if (busy && LocalPlatform.current.hasWindows) TextButtonLike("Can't see it? Show it") { qu.showPrompt() }
                if (hasPass) SecondaryButton("Use passphrase", Modifier.fillMaxWidth()) { mode = "pass"; error = null }
            }
            "pass" -> {
                Field(text, { text = it }, "Passphrase", secret = true, leading = Icons.lock, round = true,
                    modifier = Modifier.testTag("unlock-pass").focusRequester(focus).onEnter { submit() })
                PrimaryButton(if (busy) "Unlocking…" else "Unlock", Modifier.fillMaxWidth(), enabled = text.isNotEmpty() && !busy) { submit() }
                if (phone) SecondaryButton(qu!!.label, Modifier.fillMaxWidth(), icon = Icons.finger) { mode = "phone"; phoneUnlock() }
            }
            else -> {
                Text("Type the 32-character recovery code you saved when you set up Write. Spaces and dashes don't matter.",
                    style = Type.small, color = p.muted, textAlign = TextAlign.Center)
                Field(text, { text = it.uppercase().take(48) }, "XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX", leading = Icons.key, round = true,
                    style = Type.body.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.testTag("unlock-code").focusRequester(focus).onEnter { submit() })
                PrimaryButton(if (busy) "Unlocking…" else "Unlock with recovery code", Modifier.fillMaxWidth(), enabled = looksLikeRecoveryCode(text) && !busy) { submit() }
                if (phone) SecondaryButton(qu!!.label, Modifier.fillMaxWidth(), icon = Icons.finger) { mode = "phone"; phoneUnlock() }
                else if (hasPass) SecondaryButton("Use passphrase", Modifier.fillMaxWidth()) { mode = "pass"; error = null }
            }
        }
        error?.let { Text(it, style = Type.small, color = p.danger, textAlign = TextAlign.Center, modifier = Modifier.testTag("unlock-error")) }
        if (mode != "code" && hasRecovery) Text("Use recovery code", style = Type.small, color = p.accent,
            modifier = Modifier.clickable { mode = "code"; error = null }.padding(6.dp).testTag("use-recovery"))
    }
}

/**
 * "Prove it's you again" for the vault and sensitive settings: phone lock first, then passphrase, then recovery code.
 */
@Composable
internal fun Reauth(session: Library.Session, reason: String, onOk: () -> Unit, onCancel: (() -> Unit)? = null, testTag: String = "reauth", action: String = "Continue") {
    val p = LocalPalette.current
    val qu = LocalPlatform.current.quickUnlock
    val phone = remember { qu != null && session.hasDeviceUnlock && qu.available() }
    var mode by remember { mutableStateOf(if (phone) "phone" else if (session.hasPassphrase) "pass" else "code") }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    fun phoneCheck() {
        val q = qu ?: return
        busy = true; error = null
        scope.launch {
            try { if (q.verify(session.library)) onOk() }
            catch (e: QuickUnlockException) { error = e.message; if (e.keyLost) mode = if (session.hasPassphrase) "pass" else "code" }
            finally { busy = false }
        }
    }
    fun check() {
        if (text.isEmpty() || busy) return
        if (tries >= 5) { error = "Too many tries. Lock Write and unlock it again."; return }
        busy = true; error = null
        val c = text.toCharArray()
        val recovery = mode == "code"
        scope.launch {
            val ok = withContext(Dispatchers.Default) { if (recovery) session.verifyRecovery(c) else session.verifyPassphrase(c) }
            c.fill('\u0000'); busy = false
            if (ok) { text = ""; onOk() } else { tries++; error = if (recovery) "That recovery code isn't right." else "That passphrase isn't right." }
        }
    }
    LaunchedEffect(Unit) { if (phone) phoneCheck() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag(testTag)) {
        Text(reason, style = Type.small, color = p.muted)
        when (mode) {
            "phone" -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill(if (busy) "Waiting…" else qu!!.label, on = true, enabled = !busy, icon = Icons.finger) { phoneCheck() }
                if (session.hasPassphrase) Pill("Passphrase") { mode = "pass"; error = null }
                onCancel?.let { Pill("Cancel") { it() } }
            }
            else -> {
                if (mode == "code") Field(text, { text = it.uppercase().take(48) }, "Recovery code", style = Type.body.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.testTag("$testTag-code").onEnter { check() })
                else Field(text, { text = it }, "Passphrase", secret = true, modifier = Modifier.testTag("$testTag-pass").onEnter { check() })
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(if (busy) "Checking…" else action, on = true, enabled = text.isNotEmpty() && !busy) { check() }
                    if (phone) Pill(qu!!.label, icon = Icons.finger) { mode = "phone"; phoneCheck() }
                    if (mode == "pass" && session.hasRecoveryCode) Pill("Recovery code") { mode = "code"; text = ""; error = null }
                    if (mode == "code" && session.hasPassphrase) Pill("Passphrase") { mode = "pass"; text = ""; error = null }
                    onCancel?.let { Pill("Cancel") { it() } }
                }
            }
        }
        error?.let { Text(it, style = Type.small, color = p.danger) }
    }
}

/** Settings › Security: phone lock, passphrase and recovery code, with the rule that there's always a way back in. */
@Composable
internal fun SecuritySettings(state: AppState, session: Library.Session) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val qu = platform.quickUnlock
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }   // bumped after each change to re-read the keyring
    @Suppress("UNUSED_EXPRESSION") version
    val hasPhone = session.hasDeviceUnlock
    val hasPass = session.hasPassphrase
    val hasCode = session.hasRecoveryCode
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }

    // ---- phone lock ----
    if (qu != null) {
        SectionLabel(qu.name.replaceFirstChar { it.uppercase() })
        val reason = remember { qu.unavailableReason() }
        Explain(qu.description.substringBefore(". ").let { if (it.endsWith(".")) it else "$it." }, qu.description.substringAfter(". ", ""))
        Spacer(Modifier.height(8.dp))
        val current = remember(version) { qu.isCurrent(session.library) }
        Group {
            SettingRow("Use ${qu.name}", detail = when {
                reason != null -> reason
                hasPhone && !current -> "Set up by an older version (fingerprint only, reset whenever fingerprints change). Switch to keep it working."
                hasPhone -> "On"
                else -> "Off"
            }) {
                Switch(hasPhone, enabled = !busy && (reason == null || hasPhone)) { v ->
                    if (v) {
                        busy = true; msg = null
                        scope.launch {
                            try { msg = if (qu.enable(session)) "${qu.name.replaceFirstChar { it.uppercase() }} is on." to false else "Not turned on." to false }
                            catch (e: QuickUnlockException) { msg = (e.message ?: "Couldn't turn it on.") to true }
                            finally { busy = false; version++ }
                        }
                    } else if (!hasPass) {
                        msg = "Add a passphrase first, so there's an everyday way in besides the recovery code." to true
                    } else { qu.disable(session); version++; msg = "Off. The key in the security chip was deleted." to false }
                }
            }
        }
        if (hasPhone && !current && reason == null) {
            Spacer(Modifier.height(8.dp))
            Pill(if (busy) "Waiting…" else "Switch to ${qu.name}", on = true, enabled = !busy) {
                busy = true; msg = null
                scope.launch {
                    try { msg = if (qu.enable(session)) "Switched. ${qu.name.replaceFirstChar { it.uppercase() }} now opens Write." to false else "Not switched." to false }
                    catch (e: QuickUnlockException) { msg = (e.message ?: "Couldn't switch.") to true }
                    finally { busy = false; version++ }
                }
            }
        }
    }

    if (qu != null && hasPhone) {
        val notice = remember(version) { qu.notice(session.library) }
        if (notice != null) {
            Spacer(Modifier.height(8.dp))
            Text(notice, style = Type.small, color = p.warn)
            Spacer(Modifier.height(6.dp))
            Pill(if (busy) "Waiting…" else "Move to the main security chip", on = true, enabled = !busy) {
                busy = true; msg = null
                scope.launch {
                    try { qu.setStrongBox(session, false)?.let { msg = it to false } }
                    catch (e: QuickUnlockException) { msg = (e.message ?: "Couldn't move it.") to true }
                    finally { busy = false; version++ }
                }
            }
        }
    }
    if (qu != null && qu.canTestChip) ChipSection(qu, session, hasPhone, busy, version, onBusy = { busy = it }, onMsg = { msg = it }, onChanged = { version++ })

    // ---- recovery code ----
    SectionLabel("Recovery code")
    val saved = remember(version) { runCatching { session.getMeta(RECOVERY_SAVED) == "1" }.getOrDefault(false) }
    Text(when {
        !hasCode -> "You don't have a recovery code yet. Make one: it's the way back in if this device is lost or reset${if (hasPass) " and you forget your passphrase" else ""}."
        !saved -> "A recovery code was made but not confirmed as saved. If you're not sure you have it, make a new one."
        else -> "Opens your notes and backups if you lose this device's lock. Making a new one stops the old one working."
    }, style = Type.small, color = if (!hasCode || !saved) p.warn else p.muted)
    Spacer(Modifier.height(8.dp))
    var newCode by remember { mutableStateOf<CharArray?>(null) }
    var askCode by remember { mutableStateOf(false) }
    val nc = newCode
    when {
        nc != null -> RecoveryCodeCard(nc) { runCatching { session.putMeta(RECOVERY_SAVED, "1") }; nc.fill('\u0000'); newCode = null; version++; msg = "New recovery code saved. The old one no longer works." to false }
        askCode -> Reauth(session, "Confirm it's you to make a new recovery code.", onCancel = { askCode = false }, onOk = {
            askCode = false; busy = true
            scope.launch {
                try { newCode = withContext(Dispatchers.Default) { session.newRecoveryCode() }; runCatching { session.putMeta(RECOVERY_SAVED, "0") } }
                catch (e: Exception) { msg = "Couldn't make one: ${e.message ?: "unknown error"}" to true }
                finally { busy = false }
            }
        }, testTag = "reauth-code")
        else -> Pill(if (hasCode) "Make a new recovery code" else "Make a recovery code", on = !hasCode || !saved, enabled = !busy) { askCode = true; msg = null }
    }

    // ---- passphrase ----
    SectionLabel("Passphrase")
    if (hasPass) {
        Text(if (hasPhone) "Optional while ${LocalPlatform.current.unlockName()} is on. Needed if it stops working, and opens your backups on another device."
            else "Your everyday way in on this device. It also opens your backups on another device.",
            style = Type.small, color = p.muted)
        Spacer(Modifier.height(8.dp))
        ChangePassphraseForm(session) { version++ }
        Spacer(Modifier.height(10.dp))
        RemovePassphrase(session, canRemove = hasPhone && hasCode) { version++; msg = "Passphrase removed. Use ${platform.unlockName()} or your recovery code to open Write." to false }
    } else {
        Text("No passphrase: Write opens with ${LocalPlatform.current.unlockName()}, or the recovery code. Adding one gives you a second everyday way in.",
            style = Type.small, color = p.muted)
        Spacer(Modifier.height(8.dp))
        AddPassphrase(session) { version++; msg = "Passphrase added." to false }
    }
    msg?.let { (t, bad) -> Spacer(Modifier.height(8.dp)); Text(t, style = Type.small, color = if (bad) p.danger else p.muted, modifier = Modifier.testTag("security-msg")) }
}

@Composable
private fun AddPassphrase(session: Library.Session, done: () -> Unit) {
    val p = LocalPalette.current
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(next, { next = it }, "New passphrase", secret = true, modifier = Modifier.testTag("add-pass"))
        Field(confirm, { confirm = it }, "Type it again", secret = true, modifier = Modifier.testTag("add-pass-confirm"))
        val (h, bad) = passphraseHint(next, confirm)
        Text(h, style = Type.small, color = if (bad) p.warn else p.muted)
        Pill(if (busy) "Adding…" else "Add passphrase", on = true, enabled = !busy && passphraseOk(next, confirm)) {
            busy = true; error = null
            val n = next.toCharArray()
            scope.launch {
                try { withContext(Dispatchers.Default) { session.addPassphrase(n) }; next = ""; confirm = ""; done() }
                catch (e: Exception) { error = "Couldn't add it: ${e.message ?: "unknown error"}" }
                finally { n.fill('\u0000'); busy = false }
            }
        }
        error?.let { Text(it, style = Type.small, color = p.danger) }
    }
}

@Composable
private fun RemovePassphrase(session: Library.Session, canRemove: Boolean, done: () -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    if (!canRemove) {
        Text("To go passphrase-free, turn on ${LocalPlatform.current.unlockName()} and make a recovery code first.", style = Type.small, color = p.muted)
        return
    }
    if (!open) { Pill("Remove passphrase", danger = true) { open = true }; return }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Type your current passphrase to remove it. Afterwards Write opens with ${LocalPlatform.current.unlockName()}, or with your recovery code.",
            style = Type.small, color = p.muted)
        Field(current, { current = it }, "Current passphrase", secret = true, modifier = Modifier.testTag("remove-pass"))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(if (busy) "Removing…" else "Remove", danger = true, enabled = current.isNotEmpty() && !busy) {
                busy = true; error = null
                val c = current.toCharArray()
                scope.launch {
                    try { withContext(Dispatchers.Default) { session.removePassphrase(c) }; current = ""; open = false; done() }
                    catch (e: WrongPassphraseException) { error = "That passphrase isn't right." }
                    catch (e: Exception) { error = "Couldn't remove it: ${e.message ?: "unknown error"}" }
                    finally { c.fill('\u0000'); busy = false }
                }
            }
            Pill("Cancel") { open = false; current = ""; error = null }
        }
        error?.let { Text(it, style = Type.small, color = p.danger) }
    }
}

@Composable
private fun ChangePassphraseForm(session: Library.Session, done: () -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val scope = rememberCoroutineScope()
    if (!open) {
        Pill("Change passphrase") { open = true; msg = null }
        msg?.let { (t, bad) -> Text(t, style = Type.small, color = if (bad) p.danger else p.muted) }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(current, { current = it }, "Current passphrase", secret = true, modifier = Modifier.testTag("change-current"))
        Field(next, { next = it }, "New passphrase", secret = true, modifier = Modifier.testTag("change-new"))
        Field(confirm, { confirm = it }, "New passphrase again", secret = true, modifier = Modifier.testTag("change-confirm"))
        val (h, bad) = passphraseHint(next, confirm)
        if (next.isNotEmpty()) Text(h, style = Type.small, color = if (bad) p.warn else p.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(if (busy) "Changing…" else "Change passphrase", on = true, enabled = current.isNotEmpty() && passphraseOk(next, confirm) && next != current && !busy) {
                busy = true; msg = null
                val c = current.toCharArray(); val n = next.toCharArray()
                scope.launch {
                    try {
                        withContext(Dispatchers.Default) { session.changePassphrase(c, n) }
                        current = ""; next = ""; confirm = ""; open = false
                        msg = "Passphrase changed. Use the new one next time." to false; done()
                    } catch (e: WrongPassphraseException) {
                        msg = "The current passphrase isn't right." to true
                    } catch (e: Exception) {
                        msg = "Couldn't change it: ${e.message ?: "unknown error"}" to true
                    } finally { c.fill('\u0000'); n.fill('\u0000'); busy = false }
                }
            }
            Pill("Cancel") { open = false; current = ""; next = ""; confirm = "" }
        }
        msg?.let { (t, bad) -> Text(t, style = Type.small, color = if (bad) p.danger else p.muted) }
    }
}

/**
 * The security chip: an optional StrongBox switch (off by default) and a test that tries throwaway keys in each chip,
 * so a phone whose StrongBox refuses valid checks can be told apart from one where it works.
 */
@Composable
private fun ChipSection(qu: QuickUnlock, session: Library.Session, hasPhone: Boolean, busy: Boolean, version: Int,
                        onBusy: (Boolean) -> Unit, onMsg: (Pair<String, Boolean>?) -> Unit, onChanged: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<Map<ChipMethod, List<ChipCheck>>>(emptyMap()) }
    var testing by remember { mutableStateOf(false) }
    val sbOn = remember(version, busy) { qu.strongBoxOn && session.library.deviceProvider?.endsWith("-strongbox") == true }
    fun move(on: Boolean) {
        onBusy(true); onMsg(null)
        scope.launch {
            try { qu.setStrongBox(session, on)?.let { m -> onMsg(m to m.contains("refused")) } }
            catch (e: QuickUnlockException) { onMsg((e.message ?: "Couldn't move the key.") to true) }
            finally { onBusy(false); onChanged() }
        }
    }
    SectionLabel("Security chip")
    Text(if (qu.hasStrongBox) "This phone has a StrongBox: a separate security chip built to resist physical attacks. Write keeps phone lock " +
        "in the main security chip unless you turn StrongBox on, because on some phones StrongBox refuses correct checks."
        else "Phone lock keeps its key in this phone's main security chip. This phone has no StrongBox.", style = Type.small, color = p.muted)
    Spacer(Modifier.height(8.dp))
    if (qu.hasStrongBox) Group {
        SettingRow("Use StrongBox", detail = when {
            !hasPhone -> "Turn phone lock on first."
            sbOn -> "On: the key is in StrongBox."
            else -> "Off: the key is in the main security chip."
        }) { Switch(sbOn, enabled = hasPhone && !busy && !testing) { v -> move(v) } }
    }
    Spacer(Modifier.height(8.dp))
    Explain("Tests which keys this phone's chip accepts.", "Write makes throwaway keys, asks for a few checks and shows which keys the chip accepts. " +
        "Your notes aren't touched and the test keys are deleted afterwards.")
    Spacer(Modifier.height(6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (m in ChipMethod.entries) Pill(if (testing) "Testing…" else "Test with ${m.lower}", icon = if (m == ChipMethod.FINGERPRINT) Icons.finger else Icons.key,
            enabled = !testing && !busy) {
            testing = true; onMsg(null)
            scope.launch {
                try { val r = qu.testChip(m); if (r.isNotEmpty()) results = results + (m to r) }
                catch (e: QuickUnlockException) { onMsg((e.message ?: "The test stopped.") to true) }
                finally { testing = false }
            }
        }
    }
    val all = results.values.flatten()
    if (all.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.s1).padding(12.dp).testTag("chip-results"),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in all) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (c.ok) Icons.check else Icons.close, if (c.ok) p.ok else p.danger, 16.dp)
                Column(Modifier.weight(1f)) {
                    Text("${c.chip} · ${c.mode} · ${c.method.lower}", style = Type.label, color = p.fg)
                    if (!c.ok || c.detail != "worked") Text(c.detail, style = Type.small, color = p.muted)
                }
            }
        }
        val (verdict, suggest) = ChipVerdict.of(qu.hasStrongBox, all)
        Spacer(Modifier.height(8.dp))
        Text(verdict, style = Type.small, color = if (suggest) p.ok else p.muted)
        if (suggest && !sbOn && hasPhone) {
            Spacer(Modifier.height(6.dp))
            Pill(if (busy) "Waiting…" else "Turn on StrongBox", on = true, enabled = !busy) { move(true) }
        }
    }
}

/** A quiet text-only button. */
@Composable
internal fun TextButtonLike(text: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp).testTag("show-prompt")) {
        Text(text, style = Type.label, color = p.accent)
    }
}
