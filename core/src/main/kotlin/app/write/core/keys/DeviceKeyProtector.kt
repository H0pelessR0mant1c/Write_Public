package app.write.core.keys

/**
 * A key held by the device's own security hardware: Android Keystore (StrongBox or TEE) or, on Windows, DPAPI
 * bound to the user account (TPM-backed with Windows Hello). Used for quick unlock (fingerprint / Hello) so the
 * passphrase isn't needed every time. The hardware key never leaves the chip; Write only ever sees wrapped bytes.
 */
interface DeviceKeyProtector {
    /** Short name stored in the keyring, e.g. "android-keystore". */
    val provider: String

    /** Encrypts [secret] with the hardware-held key. [context] is bound into the result. */
    fun wrap(secret: ByteArray, context: ByteArray): ByteArray

    /** Reverses [wrap]. Throws if the hardware key is gone (e.g. new fingerprint enrolled) or the data was changed. */
    fun unwrap(wrapped: ByteArray, context: ByteArray): ByteArray

    /** Removes the hardware key, e.g. when quick unlock is switched off. */
    fun destroy()
}
