package app.write.core

import app.write.core.crypto.Argon2Params
import app.write.core.keys.DeviceKeyProtector
import app.write.core.keys.Keyring
import app.write.core.keys.KeyringFile
import app.write.core.keys.UnlockedKeys
import app.write.core.keys.WrongPassphraseException
import app.write.core.notes.NoteRepository
import app.write.core.store.EncryptedStore
import app.write.core.store.IntegrityWarning
import app.write.core.store.SafeFilesAccess
import app.write.core.vault.VaultRepository
import app.write.core.devices.DeviceRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

@Serializable
data class IntegrityEvent(val at: Long, val kind: String, val collection: String, val id: String)

/** Too many wrong passphrases in a row: wait before trying again. */
/** What a backup holds, found by opening and reading all of it. [unreadable] > 0 means some parts are damaged. */
data class BackupReport(val createdAt: Long, val sameLibrary: Boolean, val notes: Int, val notebooks: Int, val vaultItems: Int, val files: Int, val unreadable: Int)

data class MergeResult(val notesAdded: Int, val notesCopied: Int, val notebooksAdded: Int, val vaultAdded: Int, val filesAdded: Int)

/** A backup of a different library needs that library's passphrase or recovery code. */
class BackupSecretNeededException(val wrong: Boolean) : Exception(if (wrong) "wrong passphrase or recovery code" else "passphrase or recovery code needed")

private class OpenBackup(val info: Backup.Info, val same: Boolean, val store: EncryptedStore, val notes: NoteRepository, val vault: VaultRepository)

class TooManyAttemptsException(val retryAfterMillis: Long) : Exception("too many attempts")

/**
 * One Write library on disk: the keyring plus the encrypted store. Create or unlock it to get a [Session];
 * closing the session wipes every key from memory.
 */
class Library(val dir: Path, private val clock: () -> Long = System::currentTimeMillis, private val platform: String = "") {
    private val keyringPath = dir.resolve("keyring.json")
    private var failures = 0
    private var lockedUntil = 0L

    val isSetUp: Boolean get() = Files.exists(keyringPath)

    fun create(passphrase: CharArray, params: Argon2Params = Argon2Params.DEFAULT): Session {
        check(!isSetUp) { "a library already exists here" }
        Files.createDirectories(dir)
        val (file, keys) = Keyring.create(passphrase, params)
        SafeFilesAccess.writeAtomic(keyringPath, Keyring.encode(file))
        return openSession(file, keys)
    }

    /**
     * 1.4 setup: the recovery code always, the passphrase only if [passphrase] isn't null. Returns the session and the
     * recovery code to show once (the caller wipes it after). Add the phone lock with [Session.enableDeviceUnlock].
     */
    fun createWithRecovery(passphrase: CharArray?, params: Argon2Params = Argon2Params.DEFAULT): Pair<Session, CharArray> {
        check(!isSetUp) { "a library already exists here" }
        Files.createDirectories(dir)
        val code = app.write.core.keys.RecoveryCode.generate()
        val (file, keys) = Keyring.create(passphrase, code, params)
        SafeFilesAccess.writeAtomic(keyringPath, Keyring.encode(file))
        return openSession(file, keys) to code
    }

    /** What the lock screen can offer, read without unlocking. */
    val hasPassphrase: Boolean get() = isSetUp && readKeyring().passphrase != null
    val hasRecoveryCode: Boolean get() = isSetUp && readKeyring().recovery != null

    /** Wrong passphrases add a growing delay (1 s, 2 s, 4 s … up to 5 min) on top of Argon2id's cost. */
    fun unlock(passphrase: CharArray): Session = guarded { Keyring.unlock(it, passphrase) }

    /** The recovery code, with the same growing delay as the passphrase. */
    fun unlockWithRecovery(code: CharArray): Session = guarded { Keyring.unlockWithRecovery(it, code) }

    private fun guarded(open: (KeyringFile) -> UnlockedKeys): Session {
        val now = clock()
        if (now < lockedUntil) throw TooManyAttemptsException(lockedUntil - now)
        val file = readKeyring()
        val keys = try {
            open(file)
        } catch (e: WrongPassphraseException) {
            failures++
            if (failures >= 3) lockedUntil = clock() + minOf(300_000L, 1000L shl minOf(failures - 3, 9))
            throw e
        }
        failures = 0; lockedUntil = 0
        return openSession(file, keys)
    }

    fun unlockWithDevice(protector: DeviceKeyProtector): Session {
        val file = readKeyring()
        return openSession(file, Keyring.unlockWithDevice(file, protector))
    }

    /** Restores an encrypted backup into this (empty) location. Unlock afterwards with the backup's passphrase. */
    fun restoreBackup(input: java.io.InputStream) {
        check(!isSetUp) { "a library already exists here" }
        Backup.restore(input, dir)
    }

    /** Checks the device key (fingerprint) without opening a second session. */
    fun verifyDevice(protector: DeviceKeyProtector): Boolean = try {
        Keyring.unlockWithDevice(readKeyring(), protector).close(); true
    } catch (_: Exception) { false }

    /** Like [verifyDevice] but lets the protector's own exception (with its reason) through. */
    fun checkDevice(protector: DeviceKeyProtector) { Keyring.unlockWithDevice(readKeyring(), protector).close() }

    val hasDeviceUnlock: Boolean get() = isSetUp && readKeyring().device != null

    /** Which device key holds the phone-lock slot (e.g. "android-phone-lock"), or null. */
    val deviceProvider: String? get() = if (isSetUp) readKeyring().device?.provider else null

    internal fun readKeyring(): KeyringFile = Keyring.decode(Files.readAllBytes(keyringPath))

    private fun openSession(file: KeyringFile, keys: UnlockedKeys): Session {
        val store = try { EncryptedStore.open(dir, keys) } catch (e: Throwable) { keys.close(); throw e }
        return Session(this, file, keys, store, clock)
    }

    inner class Session internal constructor(
        val library: Library,
        private var file: KeyringFile,
        private val keys: UnlockedKeys,
        private val store: EncryptedStore,
        private val clock: () -> Long,
    ) : AutoCloseable {
        val notes = NoteRepository(store, clock)
        private val vaultKey = Keyring.openVault(file, keys)
        /** The password vault. Its key is unwrapped from the root key; viewing secrets asks for re-authentication in the UI. */
        val vault = VaultRepository(store, vaultKey, keys.keyringId, clock)
        /** This device's code name and its paired devices. */
        val devices = DeviceRegistry(store, platform)
        init { notes.history.deviceId = { devices.me.value.id } }
        private val json = Json { ignoreUnknownKeys = true }

        /** Integrity problems found when opening, kept until the user dismisses them. */
        var integrityEvents: List<IntegrityEvent> = run {
            val old = store.all(META)["integrity"]?.let { runCatching { json.decodeFromString(ListSerializer(IntegrityEvent.serializer()), it) }.getOrNull() } ?: emptyList()
            val new = store.warnings.map { IntegrityEvent(clock(), it::class.simpleName ?: "Unknown", it.collection, it.id) }
            (old + new).also { if (new.isNotEmpty()) store.put(META, "integrity", json.encodeToString(ListSerializer(IntegrityEvent.serializer()), it)) }
        }
            private set

        val newWarnings: List<IntegrityWarning> = store.warnings

        fun dismissIntegrityEvents() { integrityEvents = emptyList(); store.delete(META, "integrity") }

        val isOpen get() = !keys.isClosed

        /** Small encrypted settings records (e.g. auto-lock time), so they can't be changed from outside the app. */
        fun getMeta(name: String): String? = store.all(META)[name]
        fun putMeta(name: String, value: String) { require(name != "integrity" && name != DeviceRegistry.KEY) { "reserved" }; store.put(META, name, value) }

        /** Re-authentication for sensitive actions (opening the vault, revealing a password): checks the passphrase. */
        fun verifyPassphrase(passphrase: CharArray): Boolean = try { Keyring.unlock(file, passphrase).close(); true } catch (_: WrongPassphraseException) { false }

        /** Re-authentication with the recovery code. */
        fun verifyRecovery(code: CharArray): Boolean = try { Keyring.unlockWithRecovery(file, code).close(); true } catch (_: WrongPassphraseException) { false }

        val hasPassphrase get() = file.passphrase != null
        val hasRecoveryCode get() = file.recovery != null
        val hasDeviceUnlock get() = file.device != null
        private val params get() = (file.passphrase ?: file.recovery)?.params ?: Argon2Params.DEFAULT

        /** Checks [current] again before changing anything (re-authentication for a sensitive action). */
        fun changePassphrase(current: CharArray, new: CharArray, params: Argon2Params = this.params) {
            Keyring.unlock(file, current).close()
            save(Keyring.changePassphrase(file, keys, new, params))
        }

        /**
         * Adds a passphrase to a library that has none. The caller re-authenticates first (phone lock or recovery code);
         * use [changePassphrase] when one exists.
         */
        fun addPassphrase(new: CharArray, params: Argon2Params = this.params) {
            check(file.passphrase == null) { "use changePassphrase" }
            save(Keyring.setPassphrase(file, keys, new, params))
        }

        /** Removes the passphrase, leaving the phone lock and the recovery code. Needs the current passphrase. */
        fun removePassphrase(current: CharArray) {
            check(file.recovery != null && file.device != null) { "keep the passphrase until the phone lock and a recovery code are set" }
            Keyring.unlock(file, current).close()
            save(Keyring.setPassphrase(file, keys, null, params))
        }

        /** A new recovery code (the old one stops working). Re-authenticate first. Returns it to show once. */
        fun newRecoveryCode(params: Argon2Params = this.params): CharArray {
            val code = app.write.core.keys.RecoveryCode.generate()
            save(Keyring.setRecovery(file, keys, code, params))
            return code
        }

        private fun save(updated: KeyringFile) { SafeFilesAccess.writeAtomic(keyringPath, Keyring.encode(updated)); file = updated }

        fun enableDeviceUnlock(protector: DeviceKeyProtector) = save(Keyring.enableDeviceUnlock(file, keys, protector))

        /** Turning the phone lock off needs another way in: a passphrase or a recovery code. */
        fun disableDeviceUnlock(protector: DeviceKeyProtector?) = save(Keyring.disableDeviceUnlock(file, protector))

        /** Writes an encrypted backup of the whole library (already-encrypted files, zipped). */
        fun exportBackup(out: java.io.OutputStream) = store.exclusive { Backup.write(dir, out, clock()) }

        /** Lock: closes the store and wipes all keys. The session can't be used afterwards. */
        /**
         * Opens a backup without touching this library and reads every note, notebook, vault item and file in it,
         * so the user knows it really works before they need it. A backup of another library needs its passphrase
         * or recovery code ([secret]); [BackupSecretNeededException] says when one is needed or was wrong.
         */
        fun checkBackup(input: java.io.InputStream, secret: CharArray? = null): BackupReport = withBackup(input, secret) { b ->
            var unreadable = b.store.warnings.size + b.notes.skipped.size
            var files = 0
            for (id in b.store.blobIds()) { if (runCatching { b.store.getBlob(id) }.getOrNull() == null) unreadable++ else files++ }
            BackupReport(b.info.createdAt, b.same, b.notes.notes.value.size, b.notes.notebooks.value.size, b.vault.active().size, files, unreadable)
        }

        /**
         * Copies everything from a backup into this library. Nothing here is overwritten or deleted: notes and notebooks
         * this library doesn't have are added (including ones deleted since), a note that changed in both places is
         * kept twice, vault items already here are skipped.
         */
        fun mergeBackup(input: java.io.InputStream, secret: CharArray? = null): MergeResult = withBackup(input, secret) { b ->
            val blobMap = HashMap<String, String>()
            var files = 0
            val had = store.blobIds()
            fun blob(id: String): String = blobMap.getOrPut(id) {
                val bytes = runCatching { b.store.getBlob(id) }.getOrNull() ?: return@getOrPut id
                notes.putBlob(bytes).also { if (it !in had) files++ }
            }
            var books = 0
            for (nb in b.notes.notebooks.value.values) if (notes.notebooks.value[nb.id] == null) { notes.applyBookFromSync(if (nb.logo.isEmpty()) nb else nb.copy(logo = blob(nb.logo))); books++ }
            var added = 0; var copies = 0
            for (raw in b.notes.notes.value.values) {
                val n = raw.copy(blocks = raw.blocks.map {
                    when (it) {
                        is app.write.core.model.Block.Image -> it.copy(blob = blob(it.blob))
                        is app.write.core.model.Block.Attachment -> it.copy(blob = blob(it.blob))
                        else -> it
                    }
                })
                val local = notes.get(n.id)
                when {
                    local == null -> { notes.applyFromSync(n); added++ }
                    local == n -> {}
                    local.blocks == n.blocks && local.title == n.title -> {}
                    n.updatedAt > local.updatedAt -> { notes.saveConflictCopy(n, "from backup"); copies++ }
                    else -> {}
                }
            }
            val vaultAdded = vault.importAll(b.vault.active())
            MergeResult(added, copies, books, vaultAdded, files)
        }

        private fun <T> withBackup(input: java.io.InputStream, secret: CharArray?, block: (OpenBackup) -> T): T {
            val staged = Backup.stage(input, dir.toAbsolutePath().parent ?: dir)
            try {
                val same = staged.keyring.id == keys.keyringId
                val k = when {
                    same -> UnlockedKeys(keys.rootCopy(), keys.keyringId)
                    secret == null -> throw BackupSecretNeededException(wrong = false)
                    else -> openForeign(staged.keyring, secret)
                }
                k.use { bk ->
                    val bs = EncryptedStore.open(staged.dir, bk)
                    bs.use {
                        val vk = Keyring.openVault(staged.keyring, bk)
                        try {
                            return block(OpenBackup(staged.info, same, bs, NoteRepository(bs, clock), VaultRepository(bs, vk, bk.keyringId, clock)))
                        } finally { vk.close() }
                    }
                }
            } finally {
                Backup.delete(staged.dir)
            }
        }

        private fun openForeign(f: KeyringFile, secret: CharArray): UnlockedKeys {
            if (f.passphrase != null) try { return Keyring.unlock(f, secret) } catch (_: WrongPassphraseException) { }
            if (f.recovery != null) try { return Keyring.unlockWithRecovery(f, secret) } catch (_: WrongPassphraseException) { }
            throw BackupSecretNeededException(wrong = true)
        }

        override fun close() {
            store.close()
            vaultKey.close()
            keys.close()
        }
    }

    companion object { const val META = "meta" }
}
