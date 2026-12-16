package app.write.desktop

import app.write.core.Library
import app.write.core.crypto.Kdf
import app.write.core.keys.DeviceKeyProtector
import app.write.ui.QuickUnlock
import app.write.ui.QuickUnlockException
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.ByteByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Windows Hello quick unlock.
 *
 * Windows Hello keeps an RSA key for Write in the PC's TPM (or Windows' software key store where there's no TPM).
 * The key is used only after a Hello check (face, fingerprint or PIN), every time. Write asks it to sign a fixed
 * message; the signature (PKCS#1 v1.5, so the same every time) is turned into a 256-bit key with HKDF, and that key
 * wraps the library's root key with AES-256-GCM. Without a fresh Hello check nobody, including other programs
 * running as you, can get the signature, so the wrapped key in the keyring is useless on its own.
 *
 * The Windows Runtime API (KeyCredentialManager) is called directly through its COM interfaces with JNA.
 */
object WindowsHello {
    private val isWindows = System.getProperty("os.name").lowercase().contains("win")

    // One thread, joined to the multithreaded COM apartment, makes every Windows Runtime call.
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "write-hello").apply { isDaemon = true } }
    @Volatile private var initialised = false

    private fun <T> onThread(f: () -> T): T = thread.submit(Callable {
        if (!initialised) {
            val hr = Combase.INSTANCE.RoInitialize(1)   // RO_INIT_MULTITHREADED
            check(hr >= 0 || hr == RPC_E_CHANGED_MODE) { "RoInitialize failed" }
            initialised = true
        }
        f()
    }).get()

    /** True if Windows Hello is set up on this PC. */
    fun isSupported(): Boolean = isWindows && try { supportedOrThrow() } catch (_: Throwable) { false }

    internal fun supportedOrThrow(): Boolean =
        onThread {
            statics(KEY_MANAGER, IID_KEY_MANAGER_STATICS).use { km ->
                val op = PointerByReference()
                hr(km.call(6, op))                                             // IsSupportedAsync
                Com(op.value).use { o ->
                    await(o)
                    val b = ByteByReference()
                    hr(o.call(8, b))                                           // GetResults
                    b.value.toInt() != 0
                }
            }
        }

    /** Creates (or replaces) Write's Hello key. Shows the Hello prompt. */
    fun create(name: String): Boolean = onThread {
        statics(KEY_MANAGER, IID_KEY_MANAGER_STATICS).use { km ->
            HString(name).use { h ->
                val op = PointerByReference()
                hr(km.call(8, h.ptr, 0 /* ReplaceExisting */, op))           // RequestCreateAsync
                bringPromptForward()
                retrievalStatus(op.value) { true } ?: false
            }
        }
    }

    /** Signs [data] with Write's Hello key after a Hello check, or null if cancelled / not found. */
    fun sign(name: String, data: ByteArray): ByteArray? = onThread {
        statics(KEY_MANAGER, IID_KEY_MANAGER_STATICS).use { km ->
            HString(name).use { h ->
                val op = PointerByReference()
                hr(km.call(9, h.ptr, op))                                      // OpenAsync
                retrievalStatus(op.value) { cred ->
                    buffer(data).use { buf ->
                        val sop = PointerByReference()
                        hr(cred.call(9, buf.p, sop))                           // IKeyCredential.RequestSignAsync
                        Com(sop.value).use { s ->
                            bringPromptForward()
                            await(s)
                            val res = PointerByReference()
                            hr(s.call(8, res))                                 // GetResults → IKeyCredentialOperationResult
                            Com(res.value).use { r ->
                                val st = IntByReference(); hr(r.call(7, st))   // get_Status
                                if (st.value != 0) status(st.value) else {
                                    val out = PointerByReference(); hr(r.call(6, out))   // get_Result → IBuffer
                                    Com(out.value).use { bytes(it) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun delete(name: String) {
        if (!isWindows) return
        runCatching {
            onThread {
                statics(KEY_MANAGER, IID_KEY_MANAGER_STATICS).use { km ->
                    HString(name).use { h ->
                        val op = PointerByReference()
                        hr(km.call(10, h.ptr, op))                             // DeleteAsync
                        Com(op.value).use { await(it) }
                    }
                }
            }
        }
    }

    /** Round trip through a Windows Runtime buffer: lets tests check the COM plumbing without a Hello prompt. */
    internal fun bufferRoundTrip(data: ByteArray): ByteArray = onThread { buffer(data).use { bytes(it) } }

    // ---- KeyCredentialRetrievalResult handling ----

    /** KeyCredentialStatus: 3 UserCanceled and 4 UserPrefersPassword are a cancel (null); others are errors. */
    private fun <T> status(st: Int): T? = if (st == 3 || st == 4) null else throw HelloStatusException(st)

    private fun <T> retrievalStatus(opPtr: Pointer, use: (Com) -> T?): T? = Com(opPtr).use { o ->
        bringPromptForward()
        await(o)
        val res = PointerByReference()
        hr(o.call(8, res))                                                     // GetResults → IKeyCredentialRetrievalResult
        Com(res.value).use { r ->
            val st = IntByReference(); hr(r.call(7, st))                       // get_Status
            if (st.value != 0) status(st.value) else {
                val c = PointerByReference(); hr(r.call(6, c))                 // get_Credential
                Com(c.value).use(use)
            }
        }
    }

    // ---- COM / WinRT plumbing ----

    private class Com(val p: Pointer) : AutoCloseable {
        fun call(index: Int, vararg args: Any?): Int {
            val vtbl = p.getPointer(0)
            val fn = Function.getFunction(vtbl.getPointer(index.toLong() * Native.POINTER_SIZE))
            return fn.invokeInt(arrayOf(p, *args))
        }
        fun query(iid: Memory): Com { val out = PointerByReference(); hr(call(0, iid, out)); return Com(out.value) }
        override fun close() { runCatching { call(2) } }                       // Release
    }

    private class HString(s: String) : AutoCloseable {
        val ptr: Pointer
        init { val r = PointerByReference(); hr(Combase.INSTANCE.WindowsCreateString(WString(s), s.length, r)); ptr = r.value }
        override fun close() { Combase.INSTANCE.WindowsDeleteString(ptr) }
    }

    private fun statics(cls: String, iid: Memory): Com = HString(cls).use { h ->
        val out = PointerByReference()
        hr(Combase.INSTANCE.RoGetActivationFactory(h.ptr, iid, out))
        Com(out.value)
    }

    /** Waits for an IAsyncOperation/IAsyncAction by polling IAsyncInfo.Status (no message loop needed). */
    private fun await(op: Com, timeoutMs: Long = 180_000) {
        op.query(IID_ASYNC_INFO).use { info ->
            val st = IntByReference()
            val end = System.currentTimeMillis() + timeoutMs
            while (true) {
                hr(info.call(7, st))                                           // get_Status
                when (st.value) {
                    1 -> return                                                // Completed
                    2 -> throw IllegalStateException("cancelled")
                    3 -> throw IllegalStateException("failed")
                }
                if (System.currentTimeMillis() > end) { info.call(9); throw IllegalStateException("timed out") }
                Thread.sleep(40)
            }
        }
    }

    private fun buffer(data: ByteArray): Com = statics(CRYPTO_BUFFER, IID_CRYPTO_BUFFER_STATICS).use { cb ->
        val mem = Memory(maxOf(1, data.size).toLong()).also { it.write(0, data, 0, data.size) }
        val out = PointerByReference()
        hr(cb.call(9, data.size, mem, out))                                    // CreateFromByteArray
        mem.clear()
        Com(out.value)
    }

    private fun bytes(buf: Com): ByteArray = statics(CRYPTO_BUFFER, IID_CRYPTO_BUFFER_STATICS).use { cb ->
        val len = IntByReference(); val arr = PointerByReference()
        hr(cb.call(10, buf.p, len, arr))                                       // CopyToByteArray
        val p = arr.value ?: return ByteArray(0)
        val b = p.getByteArray(0, len.value)
        p.setMemory(0, len.value.toLong(), 0)
        Ole32.INSTANCE.CoTaskMemFree(p)
        b
    }

    /** Desktop apps' Hello prompts can open behind the window; bring it to the front once it appears. */
    /**
     * The Hello prompt is a window of another program (the credential broker), so Windows' focus rules often keep it
     * behind Write, flashing in the taskbar. Write first allows other programs to take the foreground (it holds the
     * foreground itself, since the person just clicked), then finds the prompt and raises it, borrowing the current
     * foreground window's input queue for a moment, which is what Windows asks for before it lets a window come forward.
     */
    private fun bringPromptForward() {
        runCatching { User32.INSTANCE.AllowSetForegroundWindow(-1) }  // ASFW_ANY
        Thread({ repeat(60) { if (raisePrompt()) return@Thread; Thread.sleep(100) } }, "write-hello-focus").apply { isDaemon = true }.start()
    }

    /** Finds the Hello prompt and brings it to the front. True if it was there. */
    fun raisePrompt(): Boolean {
        if (!isWindows) return false
        val w = PROMPT_CLASSES.firstNotNullOfOrNull { c -> runCatching { User32.INSTANCE.FindWindowW(WString(c), null) }.getOrNull() } ?: return false
        runCatching {
            val u = User32.INSTANCE
            val fg = u.GetForegroundWindow()
            val me = Kernel32.INSTANCE.GetCurrentThreadId()
            val theirs = if (fg != null) u.GetWindowThreadProcessId(fg, null) else 0
            val attached = theirs != 0 && theirs != me && u.AttachThreadInput(me, theirs, true)
            try {
                u.ShowWindow(w, 5)            // SW_SHOW
                u.BringWindowToTop(w)
                u.SetForegroundWindow(w)
            } finally { if (attached) u.AttachThreadInput(me, theirs, false) }
        }
        return true
    }

    private val PROMPT_CLASSES = listOf("Credential Dialog Xaml Host", "Windows.UI.Core.CoreWindow")

    private fun hr(v: Int) { if (v < 0) throw IllegalStateException("HRESULT 0x%08x".format(v)) }

    private fun guid(s: String): Memory {
        val h = s.replace("-", "")
        val m = Memory(16)
        m.setInt(0, java.lang.Long.parseLong(h.substring(0, 8), 16).toInt())
        m.setShort(4, Integer.parseInt(h.substring(8, 12), 16).toShort())
        m.setShort(6, Integer.parseInt(h.substring(12, 16), 16).toShort())
        for (i in 0 until 8) m.setByte(8L + i, Integer.parseInt(h.substring(16 + i * 2, 18 + i * 2), 16).toByte())
        return m
    }

    private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
    private const val KEY_MANAGER = "Windows.Security.Credentials.KeyCredentialManager"
    private const val CRYPTO_BUFFER = "Windows.Security.Cryptography.CryptographicBuffer"
    private val IID_KEY_MANAGER_STATICS = guid("6AAC468B-0EF1-4CE0-8290-4106DA6A63B5")
    private val IID_CRYPTO_BUFFER_STATICS = guid("320B7E22-3CB0-4CDF-8663-1D28910065EB")
    private val IID_ASYNC_INFO = guid("00000036-0000-0000-C000-000000000046")

    @Suppress("FunctionName")
    private interface Combase : com.sun.jna.Library {
        fun RoInitialize(type: Int): Int
        fun RoGetActivationFactory(cls: Pointer, iid: Memory, out: PointerByReference): Int
        fun WindowsCreateString(s: WString, len: Int, out: PointerByReference): Int
        fun WindowsDeleteString(h: Pointer): Int
        companion object { val INSTANCE: Combase by lazy { Native.load("combase", Combase::class.java) } }
    }

    @Suppress("FunctionName")
    private interface Ole32 : com.sun.jna.Library {
        fun CoTaskMemFree(p: Pointer)
        companion object { val INSTANCE: Ole32 by lazy { Native.load("ole32", Ole32::class.java) } }
    }

    @Suppress("FunctionName")
    private interface Kernel32 : com.sun.jna.Library {
        fun GetCurrentThreadId(): Int
        companion object { val INSTANCE: Kernel32 by lazy { Native.load("kernel32", Kernel32::class.java) } }
    }

    @Suppress("FunctionName")
    private interface User32 : com.sun.jna.Library {
        fun FindWindowW(cls: WString?, title: WString?): Pointer?
        fun SetForegroundWindow(w: Pointer): Boolean
        fun AllowSetForegroundWindow(pid: Int): Boolean
        fun GetForegroundWindow(): Pointer?
        fun GetWindowThreadProcessId(w: Pointer, pid: IntByReference?): Int
        fun AttachThreadInput(from: Int, to: Int, attach: Boolean): Boolean
        fun ShowWindow(w: Pointer, cmd: Int): Boolean
        fun BringWindowToTop(w: Pointer): Boolean
        companion object { val INSTANCE: User32 by lazy { Native.load("user32", User32::class.java) } }
    }
}

/** [DeviceKeyProtector] backed by Windows Hello (see [WindowsHello]). */
/** A Windows Hello failure other than a cancel (KeyCredentialStatus [status]). */
class HelloStatusException(val status: Int) : Exception("Windows Hello status $status")

internal class HelloCancelled : Exception("cancelled")

private fun helloMessage(e: Throwable): QuickUnlockException = when ((e as? HelloStatusException)?.status ?: (e.cause as? HelloStatusException)?.status) {
    2 -> QuickUnlockException("Windows Hello no longer has Write's key (Hello was reset or the PC changed). Unlock with your passphrase " +
        "or recovery code, then turn Windows Hello on again in Settings › Security.", keyLost = true)
    6 -> QuickUnlockException("The PC's security chip is locked after too many tries. Wait a while, or use your passphrase.")
    else -> QuickUnlockException("Windows Hello didn't work: ${e.message ?: e.javaClass.simpleName}. Use your passphrase or recovery code.")
}

class HelloProtector : DeviceKeyProtector {
    override val provider = "windows-hello"

    private fun key(context: ByteArray): ByteArray {
        val sig = WindowsHello.sign(NAME, "write/hello/v1".toByteArray() + context) ?: throw HelloCancelled()
        if (sig.size < 128) throw SecurityException("unexpected signature")
        return Kdf.hkdf(sig, null, "write/hello-wrap/v1".toByteArray()).also { sig.fill(0) }
    }

    override fun wrap(secret: ByteArray, context: ByteArray): ByteArray {
        if (!WindowsHello.create(NAME)) throw HelloCancelled()
        val k = key(context)
        // Check the signature is repeatable before relying on it (it must be, for PKCS#1 v1.5).
        val again = key(context)
        val same = java.security.MessageDigest.isEqual(k, again); again.fill(0)
        if (!same) { k.fill(0); throw SecurityException("Windows Hello key isn't usable for unlocking") }
        try {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, iv)); updateAAD(context) }
            return iv + c.doFinal(secret)
        } finally { k.fill(0) }
    }

    override fun unwrap(wrapped: ByteArray, context: ByteArray): ByteArray {
        require(wrapped.size > 12 + 16)
        val k = key(context)
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, wrapped, 0, 12)); updateAAD(context) }
            return c.doFinal(wrapped, 12, wrapped.size - 12)
        } finally { k.fill(0) }
    }

    override fun destroy() = WindowsHello.delete(NAME)

    companion object { const val NAME = "Write quick unlock" }
}

class WindowsHelloUnlock : QuickUnlock {
    private val protector = HelloProtector()
    override fun showPrompt(): Boolean = runCatching { WindowsHello.raisePrompt() }.getOrDefault(false)
    override val label = "Use Windows Hello"
    override val name = "Windows Hello"
    override val description = "Open Write with your face, fingerprint or Windows Hello PIN. The key is held by Windows Hello " +
        "(in the PC's TPM where it has one) and is used only after a Hello check, each time. Your passphrase and recovery code " +
        "always work too, and are needed if Windows Hello is reset."

    private val supported by lazy { WindowsHello.isSupported() }
    override fun available(): Boolean = supported

    override fun unavailableReason(): String? = if (supported) null else "Set up Windows Hello (face, fingerprint or PIN) in Windows Settings first."

    override suspend fun enable(session: Library.Session): Boolean = withContext(Dispatchers.IO) {
        try { session.enableDeviceUnlock(protector); true }
        catch (_: HelloCancelled) { false }
        catch (e: Exception) { throw helloMessage(e) }
    }

    override suspend fun unlock(library: Library): Library.Session? = withContext(Dispatchers.IO) {
        try { library.unlockWithDevice(protector) }
        catch (_: HelloCancelled) { null }
        catch (e: app.write.core.store.StoreLockedException) { throw e }
        catch (e: javax.crypto.AEADBadTagException) { throw QuickUnlockException("Windows Hello's key has changed. Unlock with your passphrase or recovery code, then turn it on again.", keyLost = true) }
        catch (e: Exception) { throw helloMessage(e) }
    }

    override suspend fun verify(library: Library): Boolean = withContext(Dispatchers.IO) {
        try { library.checkDevice(protector); true }
        catch (_: HelloCancelled) { false }
        catch (e: Exception) { throw helloMessage(e) }
    }

    override fun disable(session: Library.Session) = session.disableDeviceUnlock(protector)
}
