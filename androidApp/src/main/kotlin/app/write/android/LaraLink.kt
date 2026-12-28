package app.write.android

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.write.core.link.LaraInbox
import app.write.core.link.LinkStore
import app.write.link.Answer
import app.write.link.Refusal
import app.write.link.WriteLink
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The phone side of the link to Lara (1.6.10 / 1.7.0): a private connection only Lara's app may use, on the same
 * phone, with no network. Write checks every caller: Lara's package, signed with Lara's certificate, and the link
 * turned on in Settings. Anything else gets a refusal and nothing more.
 *
 * The link's own state (requests queued while locked, Lara's items, request ids, today's kept numbers) is kept in a
 * small file sealed with a key from the phone's security chip that needs no unlocking, like the reminders' index:
 * that's how a reminder Lara sets while Write is locked still rings.
 */
object LaraLink {
    /** Lara's packages: the test builds and, later, the release. */
    val PACKAGES = setOf("app.lara", "app.lara.test")

    /** SHA-256 of Lara's test signing certificate (from her repo's SIGNING-NOTES). */
    const val TEST_CERT = "CF3B8A17D35281C8645A347356B54590DD39E43AC5831DBBB9CD4B7210CF76F7"

    /**
     * Lara's release certificate(s), once she has one. From then on the test certificate is no longer accepted
     * (decided 28 Dec 2026): add the release fingerprint here and the test key stops working in that build.
     */
    val RELEASE_CERTS: Set<String> = emptySet()

    val accepted: Set<String> get() = RELEASE_CERTS.ifEmpty { setOf(TEST_CERT) }

    @Volatile private var inbox: LaraInbox? = null

    fun inbox(ctx: Context): LaraInbox = inbox ?: synchronized(this) {
        inbox ?: LaraInbox(SealedStore(ctx.applicationContext)).also { i ->
            i.onLockedAlarm = { a -> runCatching { AndroidReminders.addLocked(ctx.applicationContext, a, i.titlesAllowed) } }
            inbox = i
        }
    }

    /** Whether Lara's app is on this phone (Settings shows the link only then). */
    fun installed(ctx: Context): Boolean = PACKAGES.any { p -> runCatching { ctx.packageManager.getPackageInfo(p, 0) }.isSuccess }

    /** Whether [uid] is Lara: her package, signed with an accepted certificate. */
    fun isLara(ctx: Context, uid: Int): Boolean {
        val pm = ctx.packageManager
        val pkgs = pm.getPackagesForUid(uid)?.toList().orEmpty()
        return pkgs.any { it in PACKAGES && certsOf(pm, it).any { c -> c in accepted } }
    }

    @Suppress("DEPRECATION")
    private fun certsOf(pm: PackageManager, pkg: String): List<String> = runCatching {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptyList()
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        } else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02X".format(it) } }
    }.getOrDefault(emptyList())

    /** The link's state, sealed with a security-chip key that needs no unlocking (AES-256-GCM). */
    private class SealedStore(private val ctx: Context) : LinkStore {
        private val file get() = File(ctx.noBackupFilesDir, "link.bin")
        private fun key(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            return gen.generateKey()
        }
        override fun read(): String? = try {
            val b = file.takeIf { it.exists() }?.readBytes() ?: ByteArray(0)
            if (b.size < 30) null else {
                val n = b[0].toInt()
                val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 1, n)) }
                c.updateAAD(ALIAS.toByteArray())
                String(c.doFinal(b, 1 + n, b.size - 1 - n))
            }
        } catch (_: Exception) { null }
        override fun write(text: String) {
            try {
                val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
                c.updateAAD(ALIAS.toByteArray())
                val body = c.doFinal(text.toByteArray())
                val tmp = File(file.parentFile, "link.bin.tmp")
                tmp.writeBytes(byteArrayOf(c.iv.size.toByte()) + c.iv + body)
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            } catch (_: Exception) { }
        }
        companion object { const val ALIAS = "write-link" }
    }
}

/**
 * The private connection itself. Lara's app binds to it (action [WriteLink.Android.ACTION], package "app.write") and
 * makes one call: [WriteLink.Android.CALL] with the request as JSON text; the answer comes back as JSON text.
 */
class LaraLinkService : Service() {
    private val main = Handler(Looper.getMainLooper())

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != WriteLink.Android.CALL) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(WriteLink.Android.DESCRIPTOR)
            val text = data.readString().orEmpty()
            val app = application as WriteApp
            val answer = when {
                !app.state.uiPrefs.laraAllowed -> WriteLink.answer(Answer.refused(Refusal.BAD_REQUEST, "The link to Lara is off in Write's Settings."))
                !LaraLink.isLara(this@LaraLinkService, Binder.getCallingUid()) -> WriteLink.answer(Answer.refused(Refusal.BAD_REQUEST, "Only Lara's app may use this."))
                text.length > 64_000 -> WriteLink.answer(Answer.refused(Refusal.BAD_REQUEST, "The request is too long."))
                else -> {
                    val s = app.state.session
                    val a = LaraLink.inbox(this@LaraLinkService).handle(text, s)
                    // Something filed while unlocked: Write's own lists and alarms catch up on the main thread.
                    if (s != null) main.post { runCatching { app.state.laraChanged() } }
                    a
                }
            }
            reply?.writeNoException()
            reply?.writeString(answer)
            return true
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
