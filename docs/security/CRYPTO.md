# Write: cryptographic design

Status: implemented in `core/` (1.1). Every primitive below is covered by tests in `core/src/test`.

## Primitives

| Use | Primitive | Implementation |
|---|---|---|
| Encryption at rest | AES-256-GCM, 96-bit nonce, 128-bit tag (NIST SP 800-38D, FIPS 197) | Platform JCA provider (BoringSSL/Conscrypt on Android, SunJCE on Windows) |
| Per-message key | HKDF-SHA-256 (RFC 5869) | Bouncy Castle `HKDFBytesGenerator` |
| Passphrase → key | Argon2id v1.3 (RFC 9106) | Bouncy Castle `Argon2BytesGenerator` |
| Randomness | Platform CSPRNG (`SecureRandom`, NIST SP 800-90A DRBG) | JDK / Android |
| Attachment IDs | HMAC-SHA-256 with a library-specific key | JCA |
| Length hiding | Padmé padding (Nikitin et al., PETS 2019) | `crypto/Aead.kt` |
| Sync key exchange | X25519 (RFC 7748) + ML-KEM-768 (FIPS 203), hybrid | Bouncy Castle |
| Phone lock (Android) | AES-256-GCM key in Android Keystore (TEE by default; StrongBox optional, see below), user authentication per use (class 3 biometric or device credential, Android 11+) | Platform |
| Recovery code | 160 random bits as 32 Crockford base-32 characters → Argon2id → KEK, same as a passphrase | `RecoveryCode` in `keys/Keyring.kt` |
| Quick unlock (Windows) | Windows Hello RSA-2048 key (TPM where present) → PKCS#1 v1.5 signature → HKDF-SHA-256 → AES-256-GCM | Windows Runtime `KeyCredentialManager` |

No primitive is implemented by Write itself; Write only composes them.

Known-answer tests: HKDF against RFC 5869 test case 1, Argon2id against the RFC 9106 §5.3 test vector.

## Message format (`crypto/Aead.kt`)

```
0x01 | salt (32 B) | nonce (12 B) | ciphertext | GCM tag (16 B)
key_msg = HKDF-SHA256(ikm = key, salt = salt, info = "write/aead/v1")
AAD     = 0x01 || context
```

Every message is encrypted under its own derived key, so no AES key ever sees more than one nonce. This removes
the SP 800-38D limit of 2^32 random-nonce invocations per key (the same construction as Tink's AES-GCM-HKDF).
The version byte is authenticated. Decryption failures raise one generic error (no oracle about why).

`context` binds every ciphertext to its place:

| Object | Context |
|---|---|
| Note / notebook / setting record | `write/rec/v1 | <library id> | <collection> | <record id>` |
| Attachment | `write/blob/v1 | <library id> | <attachment id>` |
| Manifest | `write/manifest/v1 | <library id>` |
| Root key wrapped by passphrase | `write/keyring/v1 | <library id> | passphrase | argon2id-v13 | m | t | p` |
| Root key wrapped by recovery code | `write/keyring/v1 | <library id> | recovery | argon2id-v13 | m | t | p` |
| Root key wrapped by device key | `write/keyring/v1 | <library id> | device` |
| Vault key | `write/keyring/v1 | <library id> | vault` |

So a file can't be moved to another slot, another library, or have its KDF settings edited, without decryption
failing.

## Key hierarchy (`keys/Keyring.kt`)

```
passphrase ─NFKC─▶ Argon2id(salt 32 B, m, t, p) ─▶ KEK ─AES-GCM─▶ root key (256-bit random)   [optional since 1.4]
recovery code ────▶ Argon2id(own salt)           ─▶ KEK ─AES-GCM─▶ root key                    [keyring format 2]
device key (Android Keystore / Windows Hello) ──────────────────▶ root key        [phone lock, optional]
root key ─HKDF "write/key/notes/v1"────▶ record key
         ─HKDF "write/key/blobs/v1"────▶ attachment key
         ─HKDF "write/key/blob-ids/v1"─▶ attachment-ID MAC key
         ─HKDF "write/key/manifest/v1"─▶ manifest key
         ─HKDF "write/key/vault-wrap/v1"▶ wraps the vault key (256-bit random, only unwrapped while the vault is open)
```

- Changing the passphrase re-wraps the root key only (NIST SP 800-57 key-encrypting-key model).
- Each wrap is bound to its slot by the AAD, so a recovery-code wrap can't be moved into the passphrase slot (or the
  other way round) without failing authentication.
- A library always keeps at least one everyday way in besides the recovery code: the passphrase can be removed only
  while the phone lock and a recovery code are both set, and the phone lock can be turned off only while a
  passphrase is set.
- The recovery code has 160 bits of entropy, so Argon2id is defence in depth rather than what keeps it safe. It is
  typed with any case, spaces or dashes; O is read as 0 and I/L as 1.
- **Backups** never carry a usable phone-lock slot: it belongs to the security chip of the device that made the
  backup, so restoring drops it and the restored library opens with the passphrase or recovery code.
- **Phone-lock fallback (1.4.1):** some phones (seen on Honor/MagicOS) show the prompt but don't pass a one-off
  approval to the security chip, which then refuses the key ("user not authenticated"). On those phones Write
  switches to a Keystore key that may be used for 10 seconds after a successful prompt; it still lives in the chip,
  still needs the fingerprint/face/PIN check and an unlocked phone, and Write uses it immediately after its own prompt.
- Keyring format 1 (1.0–1.3) files open unchanged; adding a recovery code writes format 2.
- `keyring.json` contains only wrapped keys, salts and KDF settings; no secret appears in the clear.

## Argon2id parameters (`crypto/Kdf.kt`)

| Setting | Memory | Passes | Lanes | Used on |
|---|---|---|---|---|
| DEFAULT | 64 MiB | 3 | 4 | Windows, capable phones (RFC 9106 §4 second recommendation) |
| LIGHT | 46 MiB | 2 | 1 | Low-memory phones |
| Floor (refused below) | 46 MiB / 1 pass, or 19 MiB / 2 passes | | | OWASP Password Storage Cheat Sheet minimums |

Passphrases are NFKC-normalised before hashing (NIST SP 800-63B §5.1.1.2) so the same words always unlock,
whatever keyboard produced them.

**FIPS note:** Argon2id is not FIPS-approved. It's used because it resists GPU/ASIC cracking far better than the
approved PBKDF2. Everything else in the table above is FIPS-approved. This is a deliberate, documented choice.

## Store integrity (`store/EncryptedStore.kt`)

Each record carries a version number inside its encryption. An encrypted manifest lists the latest version of
every record, plus tombstones for permanently deleted ones. On unlock Write detects and reports:

| Change made to the files | Detected as |
|---|---|
| Record file deleted | Missing |
| Older copy of a record put back | RolledBack |
| Deleted record's file put back | Resurrected (ignored) |
| File swapped between notes, or copied from another library | Unreadable (authentication fails) |
| Any byte changed | Unreadable |

Warnings are stored (encrypted) until the user dismisses them. A crash between writing a record and the manifest
is recognised as such and doesn't raise an alarm. Writes are atomic (temp file, fsync, rename).

**Known limit:** restoring the *entire* library folder from an older backup (all files together) can't be detected
on one device, because there's no trusted clock or counter to compare against. Paired devices hold newer versions and
sync them back.

## Memory

Keys live in `SecretBytes`, which zeroes them on lock and never prints them. Locking closes the store, clears
decoded images, and wipes every key. On the JVM the garbage collector may leave copies of arrays it moved, and
text typed into a UI field is held as an immutable `String`; neither can be wiped reliably. This is a platform
limit shared by every JVM/Android app, and is why auto-lock defaults to 5 minutes.

## Device sync (`sync/`)

**Pairing.** One device shows a QR code (or text) holding its private addresses, a port and a fresh 256-bit
secret, valid for 5 minutes and for one use. The other device connects and runs the handshake below with that
secret. Both derive a long-term pairing key, `HKDF(exporter, info = "write/pair-key/v1")`, store it in their
encrypted library, and show a six-digit safety code taken from the handshake transcript.

**Handshake** (every connection):

```
C → S  "WRT1" | mode | X25519 ephemeral (32) | ML-KEM-768 encapsulation key (1184) | nonce (32) | who-tag (16)
S → C  "WRT1" | X25519 ephemeral (32) | ML-KEM-768 ciphertext (1088) | nonce (32)
keys = HKDF-SHA256(ikm = X25519 secret ‖ ML-KEM secret ‖ pairing key, salt = SHA-256(transcript), info = "write/sync/v1/keys")
then each side proves the keys with an HMAC over the transcript, inside the encrypted channel
```

- Hybrid: an attacker must break both X25519 and ML-KEM-768, and also know the pairing key.
- Forward secrecy: ephemeral keys every connection.
- The who-tag is `HMAC(pairing key, nonce)`, so the listener finds the right peer without any fixed identifier
  being sent in the clear.
- Frames: 4-byte length, then AES-256-GCM with a per-direction key and a counter nonce. Frames are capped at 4 MiB.
  Replay, reordering or truncation fails authentication and ends the connection.

**Discovery.** UDP broadcasts every few seconds carry a random nonce, the port, and an 8-byte HMAC tag per
paired device. To anyone else they are random bytes that change each time.

**Merging.** For each note, notebook and vault item the newer edit wins. If both sides edited since the last sync,
the other side's version is kept as a conflict copy. Deletions travel as tombstones (kept 180 days). Pictures and
files are sent once, matched by SHA-256 of their content. The vault only syncs to peers where it's switched on.

## OCR models

The detector and recogniser (PaddleOCR, Apache-2.0) are bundled with the app and checked against pinned SHA-256
values before ONNX Runtime loads them. A swapped model file is refused. Recognition runs entirely on the device.

## Phone lock on Android (`androidApp/QuickUnlockAndroid.kt`)

- The library key is wrapped with an AES-256-GCM Keystore key that requires user authentication. Write first uses a
  per-use key (`CryptoObject`); if the phone's security chip refuses that after a successful prompt, it uses a key
  valid for 10 seconds after authentication, and if the in-app prompt's result is refused (a face unlock the maker
  registers as class 2), it asks through the phone's own PIN screen (`createConfirmDeviceCredentialIntent`).
- Keys are not marked "unlocked device required": on Honor MagicOS (and reportedly Fairphone) the system's lock-state
  tracking is wrong and the key is refused with `UserNotAuthenticatedException` right after a valid check, the same
  error as a missing authentication. The fingerprint/PIN requirement per use (or within 10 seconds) is stricter.
- Keys are generated in the TEE, and Write checks the key's security level (`KeyInfo`) and refuses a software-only key.
- **StrongBox is off by default** for these keys (a "Use StrongBox" switch in Settings › Security turns it on, and a
  built-in security chip test shows whether the phone's StrongBox accepts correct checks first; if StrongBox later
  refuses, Write moves the key back to the TEE after the passphrase or recovery code). It was first switched off
  because phone lock failed on the developer's Honor Magic 8 Pro right after a correct check; the cause turned out
  to be the "unlocked device required" condition (above), not StrongBox. With that condition removed, the chip test
  passed every StrongBox and TEE check on that phone, with fingerprint and PIN, per-use and 10-second keys
  (8 December 2026), and StrongBox is in use there. It stays opt-in because StrongBox failures that come and go are
  reported on other devices. TEE keys are hardware-backed and meet MASVS L2; StrongBox adds resistance to physical
  attacks on the chip.

## Windows Hello (`desktopApp/WindowsHello.kt`)

Enabling creates a Hello key credential named "Write quick unlock". Unlocking asks Hello to sign
`"write/hello/v1" ‖ keyring context`; Hello shows its own prompt and the TPM signs only after a successful check.
RSA PKCS#1 v1.5 signatures are deterministic, so the same signature comes back every time; Write checks this when
enabling. The signature goes through HKDF (`info = "write/hello-wrap/v1"`) to a 256-bit key, which wraps the root key
with AES-256-GCM (the context is bound as AAD). The signature and derived key are wiped after use. Turning quick
unlock off deletes the Hello credential, which makes the wrapped key permanently useless.
