package app.write.core.keys

import app.write.core.crypto.Aead
import app.write.core.crypto.Argon2Params
import app.write.core.crypto.CryptoException
import app.write.core.crypto.Kdf
import app.write.core.crypto.Rng
import app.write.core.crypto.SecretBytes
import app.write.core.crypto.wipe
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Base64

/**
 * The keyring file. It contains no secret in the clear: only the root key wrapped by each unlock method.
 *
 * ```
 *  passphrase (optional) ──Argon2id──▶ KEK ──AES-256-GCM──▶ root key (random 256-bit)
 *  recovery code (160-bit random) ──Argon2id──▶ KEK ──────▶ root key
 *  phone lock (Keystore / Windows Hello key) ─────────────▶ root key
 *  root key ──HKDF──▶ notes key, blob key, manifest key, vault-wrap key, …
 * ```
 *
 * Format 2 (Write 1.4): the passphrase is optional; a recovery code is always set for new libraries, so losing the
 * phone's key (factory reset, screen lock removed) never means losing the notes. Format 1 files (passphrase only)
 * still open, and become format 2 the first time they're changed.
 *
 * Changing any unlock method re-wraps the root key; nothing else has to be re-encrypted.
 */
@Serializable
data class KeyringFile(
    val format: Int = 2,
    val id: String,
    val passphrase: PassphraseWrap? = null,
    /** The recovery code's wrap. Same construction as the passphrase, but the secret is a random code. */
    val recovery: PassphraseWrap? = null,
    val device: DeviceWrap? = null,
    /** Vault key, wrapped under a subkey of the root key. Only unwrapped while the vault is open. */
    val vault: String,
)

@Serializable
data class PassphraseWrap(val kdf: String = "argon2id-v13", val params: Argon2Params, val salt: String, val wrapped: String)

@Serializable
data class DeviceWrap(val provider: String, val wrapped: String)

/** Rules from NIST SP 800-63B: length over composition rules, no forced rotation, blocklist check. */
object PassphrasePolicy {
    const val MIN_LENGTH = 12
    const val MAX_LENGTH = 1024

    sealed interface Result {
        data object Ok : Result
        data class TooShort(val min: Int) : Result
        data object TooLong : Result
        data object Common : Result
        data object Repetitive : Result
    }

    /** [blocklist] holds lower-case common/breached passwords (a bundled offline list; nothing is looked up online). */
    fun check(passphrase: CharArray, blocklist: Set<String> = emptySet()): Result {
        val cps = String(passphrase).codePointCount(0, passphrase.size)
        if (cps < MIN_LENGTH) return Result.TooShort(MIN_LENGTH)
        if (cps > MAX_LENGTH) return Result.TooLong
        val distinct = String(passphrase).codePoints().distinct().count()
        if (distinct <= 2) return Result.Repetitive
        if (blocklist.isNotEmpty() && String(passphrase).lowercase() in blocklist) return Result.Common
        return Result.Ok
    }
}

class WrongPassphraseException : Exception("wrong passphrase")

/**
 * Recovery codes: 32 characters of Crockford base32 (160 random bits), shown as eight groups of four. Typing is
 * forgiving: case, spaces, dashes and the look-alikes O/0, I/L/1 are normalised before use.
 */
object RecoveryCode {
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val LENGTH = 32

    fun generate(): CharArray {
        val bytes = Rng.bytes(20)
        val out = CharArray(LENGTH)
        var buffer = 0; var bits = 0; var i = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff); bits += 8
            while (bits >= 5) { bits -= 5; out[i++] = ALPHABET[(buffer shr bits) and 31] }
        }
        bytes.fill(0)
        return out
    }

    /** Canonical form, or null if it can't be a recovery code. */
    fun normalise(input: CharArray): CharArray? {
        val out = CharArray(LENGTH); var n = 0
        for (c0 in input) {
            val c = when (val u = c0.uppercaseChar()) { 'O' -> '0'; 'I', 'L' -> '1'; else -> u }
            if (c == ' ' || c == '-' || c == '\n' || c == '\t') continue
            if (c !in ALPHABET || n >= LENGTH) { out.fill('\u0000'); return null }
            out[n++] = c
        }
        if (n != LENGTH) { out.fill('\u0000'); return null }
        return out
    }

    /** "ABCD-EFGH-…" for showing and printing. */
    fun format(code: CharArray): String = code.toList().chunked(4).joinToString("-") { it.joinToString("") }
}

/** The unlocked key set. Close it to wipe every key (on lock, on panic). */
class UnlockedKeys internal constructor(private val root: SecretBytes, val keyringId: String) : AutoCloseable {
    val notes: SecretBytes = Kdf.subkey(root, "notes/v1")
    val blobs: SecretBytes = Kdf.subkey(root, "blobs/v1")
    val manifest: SecretBytes = Kdf.subkey(root, "manifest/v1")
    val blobIds: SecretBytes = Kdf.subkey(root, "blob-ids/v1")
    internal val vaultWrap: SecretBytes = Kdf.subkey(root, "vault-wrap/v1")
    internal fun rootCopy(): SecretBytes = root.copy()

    val isClosed get() = root.isClosed

    override fun close() {
        listOf(root, notes, blobs, manifest, blobIds, vaultWrap).forEach { it.close() }
    }
}

object Keyring {
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    private val b64 = Base64.getEncoder()
    private val b64d = Base64.getDecoder()

    fun encode(file: KeyringFile): ByteArray = json.encodeToString(KeyringFile.serializer(), file).toByteArray(Charsets.UTF_8)

    fun decode(bytes: ByteArray): KeyringFile {
        val f = try {
            json.decodeFromString(KeyringFile.serializer(), bytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw CryptoException("keyring file is damaged")
        }
        if (f.format != 1 && f.format != 2) throw CryptoException("keyring format not supported")
        if (f.passphrase == null && f.recovery == null) throw CryptoException("keyring has no way to unlock")
        return f
    }

    /** First run (1.0–1.3 style): passphrase only, no recovery code. Kept for tests and old callers. */
    fun create(passphrase: CharArray, params: Argon2Params = Argon2Params.DEFAULT): Pair<KeyringFile, UnlockedKeys> {
        val (file, keys) = createBare(params)
        return keys.rootCopy().use { r -> file.copy(passphrase = passphraseWrap(file.id, r, passphrase, params, PASSPHRASE)) } to keys
    }

    /**
     * First run (1.4): a fresh root key protected by [recoveryCode] and, if given, a passphrase. The phone lock is
     * added straight after with [enableDeviceUnlock].
     */
    fun create(passphrase: CharArray?, recoveryCode: CharArray, params: Argon2Params = Argon2Params.DEFAULT): Pair<KeyringFile, UnlockedKeys> {
        val (bare, keys) = createBare(params)
        val file = keys.rootCopy().use { r ->
            bare.copy(
                passphrase = passphrase?.let { passphraseWrap(bare.id, r, it, params, PASSPHRASE) },
                recovery = passphraseWrap(bare.id, r, recoveryCode, params, RECOVERY),
            )
        }
        return file to keys
    }

    private fun createBare(params: Argon2Params): Pair<KeyringFile, UnlockedKeys> {
        val id = Rng.id()
        val root = SecretBytes.random(32)
        val keys = UnlockedKeys(root, id)
        val vaultKey = SecretBytes.random(32)
        try {
            val vault = vaultKey.withBytes { Aead.seal(keys.vaultWrap, it, aad(id, "vault")) }
            return KeyringFile(id = id, vault = b64.encodeToString(vault)) to keys
        } finally {
            vaultKey.close()
        }
    }

    fun unlock(file: KeyringFile, passphrase: CharArray): UnlockedKeys =
        open(file, file.passphrase ?: throw WrongPassphraseException(), passphrase, PASSPHRASE)

    /** Opens with the recovery code (any spacing, dashes or case). */
    fun unlockWithRecovery(file: KeyringFile, code: CharArray): UnlockedKeys {
        val w = file.recovery ?: throw WrongPassphraseException()
        val norm = RecoveryCode.normalise(code) ?: throw WrongPassphraseException()
        try { return open(file, w, norm, RECOVERY) } finally { norm.fill('\u0000') }
    }

    private fun open(file: KeyringFile, w: PassphraseWrap, secret: CharArray, slot: String): UnlockedKeys {
        if (w.kdf != "argon2id-v13") throw CryptoException("unknown KDF")
        if (!w.params.meetsFloor()) throw CryptoException("keyring KDF settings below the security floor")
        val kek = Kdf.argon2id(secret, b64d.decode(w.salt), w.params)
        val root = try {
            Aead.open(kek, b64d.decode(w.wrapped), slotAad(file.id, w.params, slot))
        } catch (_: CryptoException) {
            throw WrongPassphraseException()
        } finally {
            kek.close()
        }
        return UnlockedKeys(SecretBytes.adopt(root), file.id)
    }

    /** Adds or replaces the passphrase (the caller has re-authenticated). Null removes it, if a recovery code exists. */
    fun setPassphrase(file: KeyringFile, keys: UnlockedKeys, passphrase: CharArray?, params: Argon2Params): KeyringFile {
        if (passphrase == null) {
            check(file.recovery != null) { "can't remove the passphrase without a recovery code" }
            return file.copy(format = 2, passphrase = null)
        }
        return keys.rootCopy().use { r -> file.copy(format = 2, passphrase = passphraseWrap(file.id, r, passphrase, params, PASSPHRASE)) }
    }

    /** A new recovery code; the old one stops working. */
    fun setRecovery(file: KeyringFile, keys: UnlockedKeys, code: CharArray, params: Argon2Params): KeyringFile =
        keys.rootCopy().use { r -> file.copy(format = 2, recovery = passphraseWrap(file.id, r, code, params, RECOVERY)) }

    fun unlockWithDevice(file: KeyringFile, protector: DeviceKeyProtector): UnlockedKeys {
        val d = file.device ?: throw IllegalStateException("quick unlock is not set up")
        if (d.provider != protector.provider) throw CryptoException("quick unlock was set up on a different device")
        val root = protector.unwrap(b64d.decode(d.wrapped), aad(file.id, "device"))
        if (root.size != 32) { root.wipe(); throw CryptoException() }
        return UnlockedKeys(SecretBytes.adopt(root), file.id)
    }

    fun enableDeviceUnlock(file: KeyringFile, keys: UnlockedKeys, protector: DeviceKeyProtector): KeyringFile {
        val wrapped = keys.rootCopy().use { r -> r.withBytes { protector.wrap(it, aad(file.id, "device")) } }
        return file.copy(format = 2.coerceAtLeast(file.format), device = DeviceWrap(protector.provider, b64.encodeToString(wrapped)))
    }

    fun disableDeviceUnlock(file: KeyringFile, protector: DeviceKeyProtector?): KeyringFile {
        protector?.destroy()
        return file.copy(device = null)
    }

    /** Needs the current keys (i.e. the app is unlocked) plus a fresh passphrase prompt done by the caller. */
    fun changePassphrase(file: KeyringFile, keys: UnlockedKeys, newPassphrase: CharArray, params: Argon2Params = (file.passphrase ?: file.recovery)!!.params): KeyringFile =
        keys.rootCopy().use { root -> file.copy(passphrase = passphraseWrap(file.id, root, newPassphrase, params, PASSPHRASE)) }

    /** The vault key, for as long as the vault is open. Close it when the vault locks. */
    fun openVault(file: KeyringFile, keys: UnlockedKeys): SecretBytes =
        SecretBytes.adopt(Aead.open(keys.vaultWrap, b64d.decode(file.vault), aad(file.id, "vault")))

    private const val PASSPHRASE = "passphrase"
    private const val RECOVERY = "recovery"

    private fun passphraseWrap(id: String, root: SecretBytes, passphrase: CharArray, params: Argon2Params, slot: String): PassphraseWrap {
        val salt = Rng.bytes(32)
        val kek = Kdf.argon2id(passphrase, salt, params)
        try {
            val wrapped = root.withBytes { Aead.seal(kek, it, slotAad(id, params, slot)) }
            return PassphraseWrap(params = params, salt = b64.encodeToString(salt), wrapped = b64.encodeToString(wrapped))
        } finally {
            kek.close()
        }
    }

    // KDF settings are authenticated, so editing them in the file makes unlocking fail instead of weakening it.
    // The slot name is bound too, so a recovery wrap can't be passed off as a passphrase wrap or the other way round.
    private fun slotAad(id: String, p: Argon2Params, slot: String) = aad(id, "$slot|argon2id-v13|${p.memoryKiB}|${p.iterations}|${p.parallelism}")
    private fun aad(id: String, slot: String) = "write/keyring/v1|$id|$slot".toByteArray(Charsets.UTF_8)
}
