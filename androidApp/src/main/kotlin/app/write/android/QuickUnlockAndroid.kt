package app.write.android

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import app.write.core.Library
import app.write.core.keys.DeviceKeyProtector
import app.write.ui.QuickUnlock
import app.write.ui.QuickUnlockException
import app.write.ui.ChipCheck
import app.write.ui.ChipMethod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The person closed the prompt. Not an error: nothing is shown. */
internal class PromptCancelled : Exception("cancelled")

/** The prompt succeeded but the security chip says the user wasn't authenticated (an OEM quirk). */
internal class NotAuthorisedByPhone(cause: Throwable) : Exception("User not authenticated", cause)

/** The innermost cause's class and message, for the "details" line (class names survive minification as the platform's). */
internal fun rootCause(e: Throwable): String {
    var t = e; while (t.cause != null && t.cause !== t) t = t.cause!!
    return t.javaClass.name.substringAfterLast('.') + (t.message?.let { ": $it" } ?: "")
}

internal fun notAuthenticated(e: Throwable?): Boolean {
    var t = e
    while (t != null) {
        if (t is UserNotAuthenticatedException || t is NotAuthorisedByPhone) return true
        if (t.message?.contains("not authenticated", ignoreCase = true) == true) return true
        t = t.cause
    }
    return false
}

/**
 * The library key wrapped by an AES-256-GCM key that lives in the phone's security chip (Android Keystore,
 * held in the phone's trusted execution environment (TEE)). StrongBox is deliberately not used for these keys: on some
 * phones (seen on Honor) StrongBox rejects the authentication from a successful fingerprint or PIN check.
 * (Later found: the likelier cause on Honor was the "unlocked device required" check; see [newKey]. StrongBox stays off
 * by default until a built-in chip test can show it works on a given phone.) The chip releases it only after the person proves it's them, once per use:
 * a strong (class 3) fingerprint or face, or the phone's own PIN, pattern or password. The key never leaves the chip,
 * needs the check again for every use (or within 10 seconds of one), and is destroyed by the system if the screen lock is removed.
 *
 * [phoneLock] true (Android 11+): biometrics or the phone's PIN, and the key survives adding a fingerprint, so it keeps
 * working. false: the 1.0–1.3 setup (strong biometrics only, destroyed by any fingerprint change), kept only so
 * existing installs still open; Settings offers to switch.
 */
class KeystoreProtector(private val activity: ComponentActivity, private val phoneLock: Boolean, private val timed: Boolean = false,
                         private val strongBox: Boolean = false) : DeviceKeyProtector {
    override val provider = (if (timed) TIMED_PROVIDER else if (phoneLock) PROVIDER else LEGACY_PROVIDER) + if (strongBox) SB_SUFFIX else ""
    private val alias = (if (timed) TIMED_ALIAS else if (phoneLock) ALIAS else LEGACY_ALIAS) + if (strongBox) SB_SUFFIX else ""

    /** What happened during the last attempt, in plain words; shown with an error so a failure can be explained. */
    internal val steps = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun newKey(): SecretKey {
        val key = generate(alias, timed, strongBox)
        val where = whereIs(key)
        steps += "key in $where"
        if (where == "software") {
            runCatching { keyStore().deleteEntry(alias) }
            throw QuickUnlockException("This phone can't keep Write's key in its security hardware, so phone lock isn't offered. Your passphrase and recovery code still work.")
        }
        if (strongBox && where != "StrongBox" && where != "secure hardware") {
            runCatching { keyStore().deleteEntry(alias) }
            throw QuickUnlockException("The phone put the key in its main security chip instead of StrongBox, so StrongBox can't be used here.")
        }
        return key
    }

    /** Makes a key that needs the person's check: per use, or for [TIMED_SECONDS] after one ([timedKey]). */
    internal fun generate(alias: String, timedKey: Boolean, inStrongBox: Boolean): SecretKey {
        runCatching { keyStore().deleteEntry(alias) }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(false)
            .apply {
                // Per use (0): the prompt unlocks exactly this one operation. Timed: some phones (several Honor/Huawei
                // builds) don't hand the prompt's approval to the chip for a single operation, so there the key may be
                // used for [TIMED_SECONDS] seconds after the prompt succeeds, and Write uses it straight away.
                if (Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(if (timedKey) TIMED_SECONDS else 0,
                    if (phoneLock) KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL else KeyProperties.AUTH_BIOMETRIC_STRONG)
                // Deliberately no setUnlockedDeviceRequired(true): some builds (Honor MagicOS, Fairphone) track the lock
                // state wrongly and refuse the key with the same "user not authenticated" error right after a valid
                // fingerprint or PIN. The key already needs a fingerprint/PIN for every use (or within 10 seconds of one),
                // which is stricter than "the phone is unlocked".
                if (inStrongBox && Build.VERSION.SDK_INT >= 28) setIsStrongBoxBacked(true)
            }
            .build()
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(spec)
        return try { gen.generateKey() } catch (e: Exception) {
            if (inStrongBox) throw QuickUnlockException("This phone's StrongBox couldn't make the key (${rootCause(e)}).") else throw e
        }
    }

    internal fun deleteKey(alias: String) { runCatching { keyStore().deleteEntry(alias) } }

    /** "TEE", "StrongBox", "software" or "unknown": where the system says the key lives. */
    internal fun whereIs(key: SecretKey): String = try {
        val info = javax.crypto.SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore")
            .getKeySpec(key, android.security.keystore.KeyInfo::class.java) as android.security.keystore.KeyInfo
        if (Build.VERSION.SDK_INT >= 31) when (info.securityLevel) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox"
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE"
            KeyProperties.SECURITY_LEVEL_SOFTWARE -> "software"
            else -> "secure hardware"
        } else @Suppress("DEPRECATION") if (info.isInsideSecureHardware) "secure hardware" else "software"
    } catch (_: Exception) { "unknown" }

    /**
     * Shows the system prompt for [cipher] and waits for it. Called off the main thread. Throws [PromptCancelled]
     * if the person closed it and [QuickUnlockException] with a readable reason for anything else.
     */
    internal fun authenticate(cipher: Cipher?, title: String, pinOnly: Boolean = false): Cipher? {
        if (Build.VERSION.SDK_INT < 29) throw QuickUnlockException("Phone lock needs Android 10 or later.")
        if (activity.isFinishing || activity.isDestroyed || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) throw PromptCancelled()
        val latch = CountDownLatch(1)
        var result: Cipher? = null
        var error: Exception? = null
        var succeeded: () -> Boolean = { false }
        val cancel = CancellationSignal()
        activity.runOnUiThread {
            try {
                val b = BiometricPrompt.Builder(activity).setTitle(title)
                if (Build.VERSION.SDK_INT >= 30 && phoneLock && pinOnly) {
                    // Some phones (Honor/Huawei among them) offer their face unlock here even though it's a "weak"
                    // (class 2) method: the phone maker hasn't connected it to the security chip, whatever its hardware. After that happens, ask for the PIN itself.
                    b.setSubtitle("This phone's face unlock isn't connected to its security chip. Enter your phone's PIN, pattern or password.")
                    b.setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                } else if (Build.VERSION.SDK_INT >= 30 && phoneLock) {
                    b.setSubtitle("Fingerprint or your phone's PIN")
                    b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                } else {
                    if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    b.setNegativeButton("Cancel", activity.mainExecutor) { _, _ -> error = PromptCancelled(); latch.countDown() }
                }
                b.setConfirmationRequired(false)
                var ok = false
                val cb = object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                        steps += "prompt ok (" + (if (Build.VERSION.SDK_INT >= 30) when (r.authenticationType) {
                            BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL -> "PIN"
                            BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC -> "biometric"
                            else -> "unknown"
                        } else "biometric") + ")"
                        ok = true; result = r.cryptoObject?.cipher; latch.countDown()
                    }
                    override fun onAuthenticationError(code: Int, msg: CharSequence) { steps += "prompt error $code"; error = errorFor(code, msg); latch.countDown() }
                }
                if (cipher != null) b.build().authenticate(BiometricPrompt.CryptoObject(cipher), cancel, activity.mainExecutor, cb)
                else b.build().authenticate(cancel, activity.mainExecutor, cb)
                succeeded = { ok }
            } catch (e: Exception) {
                error = QuickUnlockException("The phone's unlock prompt couldn't open: ${e.message ?: e.javaClass.simpleName}"); latch.countDown()
            }
        }
        // Waits for the person, not forever: an abandoned prompt is cancelled after 5 minutes.
        if (!latch.await(5, TimeUnit.MINUTES)) { activity.runOnUiThread { cancel.cancel() }; throw PromptCancelled() }
        error?.let { throw it }
        if (cipher == null) { if (!succeeded()) throw QuickUnlockException("The phone didn't confirm it's you. Try again."); return null }
        return result ?: cipher
    }

    private fun errorFor(code: Int, msg: CharSequence): Exception = when (code) {
        BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED -> PromptCancelled()
        // The system (not the person) closed the prompt, e.g. because another one was still closing. Say so.
        BiometricPrompt.BIOMETRIC_ERROR_CANCELED ->
            if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) PromptCancelled()
            else QuickUnlockException("The phone closed the prompt before it finished. Try again.")
        BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT -> QuickUnlockException(
            if (phoneLock) "Too many tries with your fingerprint. Use your phone's PIN in the prompt, or wait 30 seconds." else "Too many tries. Wait 30 seconds, or use your passphrase.")
        BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT -> QuickUnlockException(
            "Fingerprint is locked until you unlock the phone with its PIN. Lock and unlock your phone, then try again.")
        BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS -> QuickUnlockException("No fingerprint is set up on this phone.")
        BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT, BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
            QuickUnlockException("The fingerprint sensor isn't available right now. Try again in a moment.")
        BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL -> QuickUnlockException("This phone has no screen lock. Set a PIN in the phone's settings first.", keyLost = true)
        BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> QuickUnlockException("The prompt timed out. Try again.")
        else -> QuickUnlockException(msg.toString().ifBlank { "The phone couldn't check it's you (error $code)." })
    }

    private fun lost(e: Exception): QuickUnlockException = QuickUnlockException(
        "Phone lock was reset by the phone (usually after the screen lock was removed or changed). Unlock with your passphrase " +
            "or recovery code, then turn phone lock on again in Settings › Security.", keyLost = true).also { it.initCause(e) }

    private fun cipher(mode: Int, key: SecretKey, iv: GCMParameterSpec? = null): Cipher = try {
        Cipher.getInstance("AES/GCM/NoPadding").apply { if (iv == null) init(mode, key) else init(mode, key, iv) }
    } catch (e: KeyPermanentlyInvalidatedException) { throw lost(e) }
      catch (e: UserNotAuthenticatedException) { throw NotAuthorisedByPhone(e) }

    /**
     * Prompts, then runs [op] with the unlocked cipher. If the prompt said yes but the chip refuses (the phone accepted a
     * weak face unlock), asks once more for the phone's PIN only, which the chip always accepts.
     */
    /** For the next operation only: go straight to the phone's PIN screen (the in-app prompt was just refused). */
    @Volatile internal var startWithPin = false

    private fun <T> withAuth(title: String, make: () -> Cipher, retry: Boolean = true, op: (Cipher) -> T): T {
        val pinFirst = startWithPin && timed && Build.VERSION.SDK_INT >= 30
        startWithPin = false
        fun attempt(pinOnly: Boolean): T {
            val c = if (timed) {
                // The phone's own PIN screen (the lock screen's, not the in-app prompt) always reaches the security
                // chip, on every make of phone, so the fallback uses it instead of a second in-app prompt.
                if (pinOnly) confirmWithPhonePin(title) else authenticate(null, title)
                make()
            } else {
                if (pinOnly) Thread.sleep(PROMPT_GAP_MS)
                authenticate(make(), title, pinOnly)!!
            }
            return run(c) { op(c) }.also { steps += "chip accepted" }
        }
        if (pinFirst) return attempt(true)
        return try { attempt(false) } catch (e: NotAuthorisedByPhone) {
            steps += "chip refused"
            if (Build.VERSION.SDK_INT < 30 || !phoneLock || !retry) throw e
            attempt(true)
        }
    }

    /**
     * Shows the phone's own PIN / pattern / password screen and waits for it. On success the security chip treats the
     * person as authenticated for [TIMED_SECONDS] seconds, which is what the timed key needs.
     */
    internal fun confirmWithPhonePin(title: String) {
        val km = activity.getSystemService(KeyguardManager::class.java)
        @Suppress("DEPRECATION")
        val afterBiometric = steps.any { it == "prompt ok (biometric)" }
        val intent = km?.createConfirmDeviceCredentialIntent(title,
            if (afterBiometric) "This phone's face unlock isn't connected to its security chip, so enter your PIN, pattern or password. " +
                "Using your fingerprint next time skips this step."
            else "Enter your phone's PIN, pattern or password.")
            ?: throw QuickUnlockException("This phone has no screen lock. Set a PIN in the phone's settings first.", keyLost = true)
        Thread.sleep(PROMPT_GAP_MS)  // let the previous prompt finish closing first; some phones cancel an overlapping one
        if (activity.isFinishing || activity.isDestroyed) throw PromptCancelled()
        val latch = CountDownLatch(1)
        var ok = false
        var error: Exception? = null
        var launcher: ActivityResultLauncher<android.content.Intent>? = null
        activity.runOnUiThread {
            try {
                launcher = activity.activityResultRegistry.register("write-phone-pin-${System.nanoTime()}",
                    ActivityResultContracts.StartActivityForResult()) { r -> ok = r.resultCode == Activity.RESULT_OK; latch.countDown() }
                launcher!!.launch(intent)
                steps += "PIN screen opened"
            } catch (e: Exception) {
                error = QuickUnlockException("The phone's PIN screen couldn't open: ${e.message ?: e.javaClass.simpleName}"); latch.countDown()
            }
        }
        val answered = latch.await(5, TimeUnit.MINUTES)
        activity.runOnUiThread { launcher?.unregister() }
        error?.let { throw it }
        if (!answered || !ok) { steps += "PIN screen closed"; throw PromptCancelled() }
        steps += "PIN ok"
    }

    override fun wrap(secret: ByteArray, context: ByteArray): ByteArray {
        steps.clear()
        val key = newKey()
        // Turning on: the one-off key isn't retried here; if the chip refuses it, Write switches to the timed key,
        // which then uses the phone's PIN screen.
        return withAuth("Turn on phone lock for Write", { cipher(Cipher.ENCRYPT_MODE, key) }, retry = timed) { ok ->
            ok.updateAAD(context)
            val iv = ok.iv
            byteArrayOf(iv.size.toByte()) + iv + ok.doFinal(secret)
        }
    }

    override fun unwrap(wrapped: ByteArray, context: ByteArray): ByteArray {
        val n = wrapped.firstOrNull()?.toInt() ?: throw QuickUnlockException("The phone lock data is damaged. Use your passphrase or recovery code.", keyLost = true)
        if (n !in 12..16 || wrapped.size <= 1 + n + 16) throw QuickUnlockException("The phone lock data is damaged. Use your passphrase or recovery code.", keyLost = true)
        steps.clear()
        val k = (keyStore().getKey(alias, null) as? SecretKey) ?: throw lost(IllegalStateException("key missing"))
        steps += "key in ${whereIs(k)}"
        val spec = GCMParameterSpec(128, wrapped, 1, n)
        return withAuth("Unlock Write", { cipher(Cipher.DECRYPT_MODE, k, spec) }) { ok ->
            ok.updateAAD(context)
            try { ok.doFinal(wrapped, 1 + n, wrapped.size - 1 - n) } catch (e: AEADBadTagException) {
                throw QuickUnlockException("The phone lock data doesn't match this phone's key. Use your passphrase or recovery code.", keyLost = true)
            }
        }
    }

    /** Runs the crypto step, turning the chip's "not authenticated" refusal into [NotAuthorisedByPhone]. */
    private inline fun <T> run(@Suppress("UNUSED_PARAMETER") c: Cipher, f: () -> T): T = try { f() } catch (e: Exception) {
        if (e is QuickUnlockException) throw e
        if (notAuthenticated(e)) throw NotAuthorisedByPhone(e) else throw e
    }

    override fun destroy() { runCatching { keyStore().deleteEntry(alias) } }

    companion object {
        const val TIMED_PROVIDER = "android-phone-lock-timed"
        const val TIMED_ALIAS = "write-phone-lock-timed"
        const val TIMED_SECONDS = 10
        const val PROMPT_GAP_MS = 600L
        const val PROVIDER = "android-phone-lock"
        const val ALIAS = "write-phone-lock"
        const val LEGACY_PROVIDER = "android-keystore"
        const val LEGACY_ALIAS = "write-quick-unlock"
        const val SB_SUFFIX = "-strongbox"
    }
}

class AndroidQuickUnlock(private val activity: ComponentActivity) : QuickUnlock {
    private val modern = Build.VERSION.SDK_INT >= 30
    private val current = KeystoreProtector(activity, phoneLock = modern)
    private val timed = KeystoreProtector(activity, phoneLock = true, timed = true)
    private val legacy = KeystoreProtector(activity, phoneLock = false)
    private val sbCurrent = KeystoreProtector(activity, phoneLock = true, strongBox = true)
    private val sbTimed = KeystoreProtector(activity, phoneLock = true, timed = true, strongBox = true)
    /** Device settings that aren't secret (whether StrongBox is wanted, and whether it refused). */
    private val prefs = activity.getSharedPreferences("write-device", Context.MODE_PRIVATE)
    override val label = if (modern) "Use phone lock" else "Use fingerprint"
    override val name = if (modern) "phone lock" else "fingerprint"
    override val description = if (modern)
        "Open Write the way you unlock your phone: fingerprint, or the phone's PIN if that fails. (On many phones, face unlock isn't " +
            "connected to the security chip; if yours offers it, Write then asks for the PIN.) The key is " +
            "kept in this phone's security chip and is only released after the check, each time. Anyone who knows your phone's PIN " +
            "can open Write, so keep it private. Your passphrase and recovery code always work too."
    else "Unlock with your fingerprint instead of typing the passphrase. The key is held by this phone's security chip. " +
        "If it fails, the passphrase still works."

    @androidx.annotation.RequiresApi(29)
    private fun manager() = activity.getSystemService(Context.BIOMETRIC_SERVICE) as? BiometricManager

    override fun available(): Boolean = unavailableReason() == null

    override fun unavailableReason(): String? {
        if (Build.VERSION.SDK_INT < 29) return "Needs Android 10 or later."
        val keyguard = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard?.isDeviceSecure != true) return "Set a screen lock (PIN, pattern or password) on this phone first."
        val bm = manager() ?: return "This phone doesn't offer a secure unlock prompt."
        @Suppress("DEPRECATION")
        val r = if (modern) bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL) else bm.canAuthenticate()
        return when (r) {
            BiometricManager.BIOMETRIC_SUCCESS -> null
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "Add a fingerprint in the phone's settings first."
            else -> "This phone's unlock prompt isn't available right now."
        }
    }

    private fun protectorFor(library: Library) = when (library.deviceProvider) {
        KeystoreProtector.LEGACY_PROVIDER -> legacy
        KeystoreProtector.TIMED_PROVIDER -> timed
        KeystoreProtector.PROVIDER + KeystoreProtector.SB_SUFFIX -> sbCurrent
        KeystoreProtector.TIMED_PROVIDER + KeystoreProtector.SB_SUFFIX -> sbTimed
        else -> current
    }

    private fun usesStrongBox(library: Library) = library.deviceProvider?.endsWith(KeystoreProtector.SB_SUFFIX) == true

    override fun isCurrent(library: Library): Boolean = library.deviceProvider != KeystoreProtector.LEGACY_PROVIDER || !modern

    // ---- StrongBox ----

    override val hasStrongBox: Boolean get() =
        modern && activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_STRONGBOX_KEYSTORE)
    override val strongBoxOn: Boolean get() = hasStrongBox && prefs.getBoolean(PREF_STRONGBOX, false)
    override val canTestChip: Boolean get() = modern && unavailableReason() == null

    override fun notice(library: Library): String? =
        if (usesStrongBox(library) && prefs.getBoolean(PREF_STRONGBOX_REFUSED, false))
            "StrongBox refused the key after a correct check. Move phone lock back to the main security chip to keep it working."
        else null

    override suspend fun setStrongBox(session: Library.Session, on: Boolean): String? = withContext(Dispatchers.IO) {
        if (on && !hasStrongBox) throw QuickUnlockException("This phone has no StrongBox.")
        val wasOn = prefs.getBoolean(PREF_STRONGBOX, false)
        prefs.edit().putBoolean(PREF_STRONGBOX, on).putBoolean(PREF_STRONGBOX_REFUSED, false).apply()
        try {
            if (!enableWith(session, if (on) sbCurrent else current, if (on) sbTimed else timed)) {
                prefs.edit().putBoolean(PREF_STRONGBOX, wasOn).apply(); null
            } else if (on) "Phone lock now keeps its key in StrongBox." else "Phone lock now keeps its key in the main security chip."
        } catch (e: Exception) {
            prefs.edit().putBoolean(PREF_STRONGBOX, if (on) false else wasOn).apply()
            if (on && notAuthenticated(e)) "StrongBox refused the key even after your check, so phone lock stays in the main security chip. Nothing else changed."
            else throw readable(e)
        }
    }

    override suspend fun enable(session: Library.Session): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!strongBoxOn) return@withContext enableWith(session, current, timed)
            try { enableWith(session, sbCurrent, sbTimed) } catch (e: Exception) {
                if (!notAuthenticated(e) && e !is QuickUnlockException) throw e
                // StrongBox refused it: turn StrongBox off and use the main chip, which works on every phone so far.
                prefs.edit().putBoolean(PREF_STRONGBOX, false).apply()
                enableWith(session, current, timed)
            }
        } catch (e: Exception) { throw readable(e) }
    }

    /** Every failure reaches the screen as a [QuickUnlockException] with a message. */
    private fun readable(e: Exception): QuickUnlockException =
        e as? QuickUnlockException ?: e.cause as? QuickUnlockException ?: QuickUnlockException("Couldn't turn on ${name}: ${rootCause(e)}")

    /** Turns phone lock on with a per-use key, or a [TIMED_SECONDS] key where the phone needs one. */
    private fun enableWith(session: Library.Session, perUse: KeystoreProtector, timedKey: KeystoreProtector): Boolean {
        val old = protectorFor(session.library).takeIf { session.library.hasDeviceUnlock }
        fun done(p: KeystoreProtector): Boolean { if (old != null && old !== p) old.destroy(); return true }
        return try {
            session.enableDeviceUnlock(perUse); done(perUse)
        } catch (_: PromptCancelled) { false }
        catch (e: QuickUnlockException) { throw e }
        catch (e: Exception) {
            if (!modern || !notAuthenticated(e)) throw QuickUnlockException("Couldn't turn on ${name}: ${e.message ?: e.javaClass.simpleName}")
            // This phone doesn't pass a one-off approval to its security chip: use a key that stays usable for a few
            // seconds after the prompt instead. One more prompt, then it works every time.
            if (perUse !== old) perUse.destroy()
            timedKey.startWithPin = true  // the in-app prompt was just refused by the chip; don't show it again
            try { session.enableDeviceUnlock(timedKey); done(timedKey) }
            catch (_: PromptCancelled) { false }
            catch (e2: QuickUnlockException) { throw e2 }
            catch (e2: Exception) {
                if (notAuthenticated(e2)) throw NotAuthorisedByPhone(QuickUnlockException("Couldn't turn on ${name}: the phone's security chip refused the key even after the check. " +
                    "Details for the developer: ${timedKey.steps.joinToString(" → ")} (${rootCause(e2)})."))
                throw QuickUnlockException("Couldn't turn on ${name}: ${rootCause(e2)}")
            }
        }
    }

    override suspend fun unlock(library: Library): Library.Session? = withContext(Dispatchers.IO) {
        try { library.unlockWithDevice(protectorFor(library)) }
        catch (_: PromptCancelled) { null }
        catch (e: QuickUnlockException) { throw e }
        catch (e: app.write.core.store.StoreLockedException) { throw e }
        catch (e: Exception) {
            if (notAuthenticated(e) && usesStrongBox(library)) {
                prefs.edit().putBoolean(PREF_STRONGBOX_REFUSED, true).apply()
                throw QuickUnlockException("StrongBox refused the key after your check. Open Write with your passphrase or recovery code; " +
                    "Settings › Security then moves phone lock to the main security chip.")
            }
            if (notAuthenticated(e)) throw QuickUnlockException("This phone didn't pass the check on to its security chip. Unlock with your passphrase or recovery code, " +
                "then switch phone lock off and on again in Settings › Security (Write then uses a mode that works on this phone). " +
                "Details: ${protectorFor(library).steps.joinToString(" → ")}")
            throw QuickUnlockException("Phone lock didn't work: ${e.message ?: e.javaClass.simpleName}. Use your passphrase or recovery code.")
        }
    }

    override suspend fun verify(library: Library): Boolean = withContext(Dispatchers.IO) {
        try { library.checkDevice(protectorFor(library)); true }
        catch (_: PromptCancelled) { false }
        catch (e: QuickUnlockException) { throw e }
        catch (e: Exception) { throw QuickUnlockException("Phone lock didn't work: ${e.message ?: e.javaClass.simpleName}") }
    }

    override fun disable(session: Library.Session) { session.disableDeviceUnlock(protectorFor(session.library)) }

    // ---- The security chip test ----

    override suspend fun testChip(method: ChipMethod): List<ChipCheck> = withContext(Dispatchers.IO) {
        val t = KeystoreProtector(activity, phoneLock = true)
        val chips = listOfNotNull("TEE", "StrongBox".takeIf { hasStrongBox })
        val out = ArrayList<ChipCheck>()
        val made = ArrayList<String>()
        fun alias(chip: String, timedKey: Boolean) = "write-chiptest-${chip.lowercase()}-${if (timedKey) "timed" else "each"}"
        fun key(chip: String, timedKey: Boolean): SecretKey? = try {
            val a = alias(chip, timedKey); made += a
            t.generate(a, timedKey, chip == "StrongBox").also { k ->
                if (chip == "StrongBox" && t.whereIs(k) == "TEE") throw IllegalStateException("put in the main chip instead")
            }
        } catch (e: Exception) { out += ChipCheck(chip, if (timedKey) "10 seconds" else "each use", method, false, "couldn't make the key: ${rootCause(e)}"); null }
        fun use(c: Cipher): String? = try { c.doFinal(ByteArray(32)); null } catch (e: Exception) { rootCause(e) }
        fun record(chip: String, timedKey: Boolean, problem: String?) {
            out += ChipCheck(chip, if (timedKey) "10 seconds" else "each use", method, problem == null, problem ?: "worked")
        }
        try {
            // Keys that stay usable for 10 seconds: one check, then every chip is tried straight away.
            val timedKeys = chips.associateWith { key(it, true) }
            val n = 1 + chips.size
            if (method == ChipMethod.PIN) t.confirmWithPhonePin("Security chip test (1 of $n)")
            else t.authenticate(null, "Security chip test (1 of $n): use your fingerprint")
            for ((chip, k) in timedKeys) if (k != null) record(chip, true, try {
                use(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) })
            } catch (e: Exception) { rootCause(e) })
            // Keys that need a check for every use: one prompt each.
            chips.forEachIndexed { i, chip ->
                val k = key(chip, false) ?: return@forEachIndexed
                Thread.sleep(KeystoreProtector.PROMPT_GAP_MS)
                val c = try { Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) } } catch (e: Exception) { record(chip, false, rootCause(e)); return@forEachIndexed }
                val title = "Security chip test (${i + 2} of $n)" + if (method == ChipMethod.FINGERPRINT) ": fingerprint again" else ""
                val ok = t.authenticate(c, title, pinOnly = method == ChipMethod.PIN) ?: c
                record(chip, false, use(ok))
            }
        } catch (_: PromptCancelled) {
        } catch (e: QuickUnlockException) {
            out += ChipCheck("—", "—", method, false, e.message ?: "the test stopped")
        } finally { made.forEach { t.deleteKey(it) } }
        // A fingerprint round answered with the PIN instead is labelled for what it was.
        if (method == ChipMethod.FINGERPRINT && t.steps.any { it == "prompt ok (PIN)" }) out.replaceAll { it.copy(detail = it.detail + " (the PIN was used)") }
        out
    }

    companion object {
        private const val PREF_STRONGBOX = "strongbox"
        private const val PREF_STRONGBOX_REFUSED = "strongbox-refused"
    }
}
