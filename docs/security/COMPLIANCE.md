# Write: standards checklist

Honest status of each requirement. ✅ built and tested · 🟡 partly done · ⏳ not built yet · — not applicable.
No certification is claimed: these standards are met in design and code, and are open to independent review.
"Tested" means automated tests in this repository exercise it (`./gradlew test`). Android-only features (fingerprint,
alarms, camera, autofill) compile, pass Android lint and are built into the signed APK, but have **not yet been run on a real
phone** by the project; they're marked "device test pending".

## Cryptography (NIST, FIPS)

| Requirement | Status | Where |
|---|---|---|
| AES-256 (FIPS 197) in GCM mode (SP 800-38D) for all data at rest and in transit | ✅ | `core/crypto/Aead.kt`, `sync/SecureChannel.kt`, `CryptoTest`, `SyncTest` |
| No nonce reuse; per-key invocation limits respected | ✅ per-message HKDF key at rest; counter nonces per direction in transit | `Aead.kt`, `SecureChannel.kt` |
| Approved RNG (SP 800-90A) for keys, salts, nonces | ✅ platform `SecureRandom` | `crypto/Rng.kt` |
| Key hierarchy, KEK wrapping, re-key without re-encrypt (SP 800-57) | ✅ | `keys/Keyring.kt`, `KeyringTest` |
| Memory-hard password KDF (OWASP: Argon2id) with enforced floor | ✅ | `crypto/Kdf.kt` (RFC 9106 vector) |
| Keys zeroised on lock | 🟡 Write's own copies wiped; JVM limits documented | `SecretBytes`, CRYPTO.md |
| Post-quantum hybrid key exchange for sync (FIPS 203 ML-KEM-768 + X25519) | ✅ | `SecureChannel.kt`, `SyncTest` |
| Separate key for the password vault, unwrapped only while the vault is open | ✅ | `Library.kt`, `VaultTest` |

## NIST SP 800-63B (passphrases)

| Requirement | Status | Where |
|---|---|---|
| Minimum length (12), long maximum (1024), all Unicode allowed | ✅ | `PassphrasePolicy`, `KeyringTest` |
| Unicode normalisation (NFKC) | ✅ | `Kdf.argon2id`, `CryptoTest` |
| No composition rules, no forced rotation | ✅ | |
| Blocklist of common/breached passwords, checked offline | 🟡 small built-in list; full list ⏳ | `ui/CommonPasswords.kt` |
| Throttling of failed attempts | ✅ growing delay after 3 failures | `Library.unlock`, `LibraryTest` |
| Re-authentication for sensitive actions | ✅ phone lock, passphrase or recovery code again to open the vault and to make a new recovery code; the current passphrase to change or remove it | `Security.kt` `Reauth`, `Session.verifyPassphrase`, `Session.verifyRecovery` |
| Account recovery without a weaker secret (NIST SP 800-63B §6.1.2.4 style) | ✅ a 160-bit recovery code, shown once, wrapped like the passphrase; no security questions, no email reset | `RecoveryCode`, `RecoveryAndBackupTest` |
| Biometric as a second way in, bound to a hardware key (SP 800-63B §5.2.3) | ✅ Android (device test pending) · ✅ Windows Hello (Windows Runtime calls tested on Windows CI; the Hello prompt itself needs a PC with Hello set up) | `QuickUnlockAndroid.kt`, `WindowsHello.kt` |

## OWASP MASVS 2.x (Android) / ASVS (Windows)

| Control | Status | Notes |
|---|---|---|
| MASVS-STORAGE-1: sensitive data stored securely | ✅ | Everything encrypted; Android data lives in app-private `noBackupFilesDir`. The reminder schedule (times and, unless hidden, titles) is encrypted with an Android Keystore key so it survives restarts |
| MASVS-STORAGE-2: no leaks to logs, backups, keyboards, clipboard | ✅ | No logging (release builds strip `Log`); password fields disable autocorrect; no cloud backup or device transfer. Copied passwords are marked sensitive (Android 13+ hides them from previews; Windows keeps them out of clipboard history and cloud clipboard) and cleared after 30 s |
| MASVS-CRYPTO-1/2 | ✅ | See above |
| MASVS-AUTH-1/2/3: local auth, biometrics bound to keys | ✅ | Phone lock: AES-256-GCM key in the Keystore TEE (checked with `KeyInfo`; refused if only software is available) bound to user authentication for every use (`CryptoObject`), class 3 biometric or the device credential on Android 11+ (a 10-second key where the phone doesn't pass per-use approval to the chip). Not marked "unlocked device required": Honor MagicOS tracks the lock state wrongly and rejects valid checks; the per-use check is the stronger rule anyway. Optional passphrase; recovery code. Windows Hello: the unwrapping key comes from a signature that the Hello key (TPM where present) makes only after a Hello check. Prompt errors (lockout, reset key, no screen lock) are reported precisely (device test on the owner's phone) |
| MASVS-NETWORK-1: secure data in transit | ✅ | Own channel: mutual authentication from a 256-bit pairing key, hybrid post-quantum key exchange, AES-256-GCM frames, key confirmation, safety code. Connects only to private (LAN) addresses; `usesCleartextTraffic=false` |
| MASVS-NETWORK-2: identity pinning | ✅ | Each peer's key is fixed at pairing (stronger than certificate pinning: no CA involved) |
| MASVS-PLATFORM-1/2/3: IPC, WebViews, UI | ✅ | No WebView. Exported: launcher activity, a boot receiver that only reschedules reminders, and the autofill service (only Android can bind to it: `BIND_AUTOFILL_SERVICE`). The autofill service never handles a password itself; the non-exported picker does, after unlock. Web addresses are trusted only from known browsers; other apps are matched by their package name, so a fake app can't claim to be your bank's site (`AutofillMatch`, `AutofillMatchTest`). Files come through the system picker (no storage permission). Screen capture is blocked: `FLAG_SECURE` on Android from the first frame, Windows `WDA_EXCLUDEFROMCAPTURE` (Windows 10 2004+). It can be turned off for notes in Settings, but the lock screen and vault are always protected |
| MASVS-CODE-1..4: up-to-date, input validation, safe parsing | ✅ | Image size/pixel checks; path-safe names; importers use their own XML tokenizer (no external entities), ZIP-bomb limits, and are fuzz-tested (`ImporterTest`); sync frames are length-capped and authenticated before parsing |
| MASVS-RESILIENCE (R) | ⏳ | Root/tamper warnings (informational) |
| MASVS-PRIVACY-1..4 | ✅ | No tracking, no identifiers, no analytics, no update checks. EXIF stripped from pictures. Discovery beacons carry no name or fixed ID. OCR runs on the device. Permissions and their single uses are listed in `AndroidManifest.xml` |

### Android permissions (1.1.0)

| Permission | Used only for |
|---|---|
| `INTERNET`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` | Sync with your own paired devices on the same network; private addresses only |
| `CAMERA` | Scanning a pairing QR code, asked at that moment |
| `POST_NOTIFICATIONS`, `USE_EXACT_ALARM` / `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED` | Reminders |
| `USE_BIOMETRIC` | Phone lock (fingerprint, face or PIN prompt), if turned on |

## Integrity and reliability

| Requirement | Status | Where |
|---|---|---|
| Detect deleted, rolled-back, swapped, resurrected and altered files | ✅ | `EncryptedStore`, `StoreTest` |
| Crash-safe writes (atomic rename + fsync) | ✅ | `store/Files.kt`, `StoreTest` |
| Single writer (no corruption from two windows) | ✅ | `StoreTest` |
| Path traversal impossible via record names | ✅ | `StoreTest` |
| Sync never loses an edit: both-sides edits keep a conflict copy; deletions travel as tombstones | ✅ | `SyncEngine`, `SyncTest` |

## Supply chain

| Requirement | Status | Where |
|---|---|---|
| Pinned dependency checksums (Gradle dependency verification, SHA-256) | ✅ | `gradle/verification-metadata.xml` |
| Bundled ML models pinned by SHA-256, refused if changed | ✅ | `ocr/README.md`, `OcrEngine.kt` |
| Fonts bundled in the app (SIL OFL 1.1), never downloaded; checksums recorded | ✅ | `fonts/fonts/README.md`, `fonts/fonts/SHA256SUMS` |
| Notebook suggestions (auto-filing) and quick-reminder parsing run on the device; no model is downloaded | ✅ | `AutoFile.kt`, `QuickReminder.kt`, `QuickReminderTest` |
| Minimal dependencies | ✅ core needs only Bouncy Castle + kotlinx. The QR scanner uses Camera2 directly rather than CameraX, and the phone lock uses the framework `BiometricPrompt`, to keep third-party code out | |
| Trimmed runtime (only needed JDK modules) | ✅ | `desktopApp/build.gradle.kts` |
| CI on Linux and Windows | ✅ | `.github/workflows/ci.yml` |
| Reproducible builds, SBOM, SLSA provenance | ⏳ | |
| CodeQL / secret scanning / OpenSSF Scorecard | ⏳ | |

## Not yet built

- **Windows reminders while Write is closed**: they show only while it's running, from the tray.
- **Huawei/Honor encrypted files:** shared `.hdoc` notes and Phone Clone / HiSuite backups are encrypted by Honor and
  Huawei with keys only their apps hold. Write recognises them and explains how to export as Word, text or picture.
- **Handwriting recognition** uses the printed-text model, so it's labelled beta; cursive is often misread.
- **OCR in other languages** (English only for now).
- **Autofill on Windows** (needs a browser extension), **Bluetooth** sync, the **mini-PC "blind peer"**.
- Android autofill inline suggestions in the keyboard bar (Write's suggestion appears in the normal autofill list).
- Live drag-to-reorder of blocks; voice notes (transcription is out of scope by design).
- Reproducible builds and an independent audit.
- Concept items not in 1.5.0: alternative app icons; a rotate button in Scan (photos are turned upright from their
  orientation data, and the page is found and straightened); text colour, size, alignment, dividers and links; due dates on single checklist
  items; lasso select, ruler and nib-angle control; watercolour and dry-brush pens; stroke-order practice; a seal
  designer; photo covers; tags, locking single notes and version history; PDF and Word export (Markdown and web page
  are in); home-screen widgets (launcher shortcuts and a Quick Settings tile are in); washi tape and stickers; the
  wet-ink sheen; a customisable bar order; a "performance level" setting; Fast/Accurate OCR modes.
- **Face unlock** works with phone lock only where the phone maker registers it as class 3 (strong). Most Android face
  unlock is registered as class 2, including Honor's 3D face unlock, so Android doesn't let it release a security-chip
  key: a face match is followed by the phone's PIN screen. Fingerprint works in one step.
- **Windows borderless frame:** dragging, double-click, snapping to screen edges, Win+arrow keys and resizing work;
  the Windows 11 snap-layouts menu that appears when hovering the maximise button doesn't.
- **Agent access** for a self-hosted assistant is a concept only (`CONCEPT.md` section 9a).
