# Write: threat model

What Write protects, against whom, and what it doesn't claim. Scope: Write 1.2 (Windows, Android, core, sync, autofill).

## What's protected

Notes, notebooks, attachments, drawings, settings, vault entries and paired-device keys. Their **content, titles, and sizes** are
protected (sizes are padded). Not hidden: roughly how many notes and attachments there are, and when files changed.

## Who we defend against

| Attacker | Example | Outcome |
|---|---|---|
| Thief with a **powered-off or locked** device | stolen laptop, lost phone | Sees only ciphertext. Must guess the passphrase against Argon2id (64 MiB, 3 passes per guess). |
| Someone with a **copy of the files** | cloud backup of the folder, disk image, repair shop | Same as above. |
| Someone who **edits or deletes files** | malware, a careless sync tool | Changes are detected and reported on unlock; nothing is silently accepted. |
| Someone **guessing at the unlock screen** | person at your desk | Growing delay after 3 wrong attempts, on top of Argon2id's cost. |
| **Network** attacker | same café Wi-Fi, a hostile router | Write only talks to devices you paired, on private addresses. Without the pairing key nobody can complete the handshake; traffic is AES-256-GCM under fresh X25519 + ML-KEM-768 keys, so recorded traffic stays safe even against a future quantum computer. Beacons reveal only that *some* Write device is on the network, not whose. |
| Someone who **sees the pairing QR code** | over your shoulder | The code is single-use and expires after 5 minutes. Both screens show a six-digit safety code; if they differ, unpair. |
| Someone who **knows your phone's PIN** | partner, family, someone who watched you type it | With phone lock on (Android 11+), the PIN opens Write, exactly as it unlocks the phone and its other private apps. This is the trade-off for a lock that never stops working: if that isn't acceptable, turn phone lock off and use a passphrase only. Adding a fingerprint needs the PIN too, so it gives no extra access. |
| Someone who **finds your recovery code** | a note left in a drawer | It opens your notes and backups like a passphrase. Keep it away from the device and the backups; make a new one in Settings › Security if it may have been seen (the old one stops working). |
| A **fake app or look-alike site** | phishing page `bank.com.evil.io`, an app pretending to be your bank | Autofill offers a login only for the exact site (or its subdomains) or the exact app it was saved for. Web addresses are believed only from known browsers. Picking any other login takes a deliberate search, with a warning. |
| **Screen capture** | screenshots, screen sharing, a malicious accessibility recording | Blocked on Android (`FLAG_SECURE`) and on Windows 10 2004+ (capture exclusion). Always on for the lock screen and vault. |
| **Developer / project** | us | No server, no account, no telemetry. There is nothing to subpoena or breach. |

## Out of scope (stated plainly)

- **Malware running as you while Write is unlocked.** It can read the screen, keystrokes and process memory. No
  app can prevent this; auto-lock limits the window.
- **A compromised operating system** or firmware.
- **Forgetting the passphrase.** There's no recovery by design (no back door means no back door for anyone).
- **Rolling back the whole library folder** to an older backup, on a single device (see CRYPTO.md).
- **Memory forensics** of a running, unlocked JVM (see CRYPTO.md, Memory).

## Platform protections

| Protection | Windows | Android |
|---|---|---|
| Data folder | `%LOCALAPPDATA%\Write` (not the roaming profile, so not copied to other PCs by Windows) | App-private storage, excluded from cloud backup and device transfer |
| Phone lock | Windows Hello: key in the TPM (or Windows' key store), Hello check for every use | Keystore in the TEE (StrongBox off by default); a class 3 biometric or the device PIN/pattern/password for every use, or within 10 seconds on phones that need the timed key (Android 11+); destroyed by the system if the screen lock is removed |
| Screenshots | Excluded from capture (`SetWindowDisplayAffinity`) | `FLAG_SECURE`, recents thumbnail off |
| Clipboard | Copied passwords kept out of history and cloud clipboard, cleared after 30 s | Marked sensitive, cleared after 30 s |
| Reminders | Tray notifications while running | Alarms; the schedule is encrypted with a Keystore key; lock screen shows only "Write reminder" |
| Single writer | Lock file; a second window is refused | Same |

## Attack surface

- **Files Write opens on purpose:** pictures (size and pixel-count checked before decoding, re-encoded so EXIF and
  location data are dropped) and attachments (stored as opaque encrypted bytes, never opened by Write).
- **Its own files:** every one is authenticated before parsing.
- **Imported files** (Word, HTML, ZIP, password exports): parsed with Write's own minimal XML reader (no DTDs or
  external entities), size and ZIP-ratio limits, fuzz-tested. Password exports are offered for deletion afterwards.
- **Network:** one TCP port (47820) and one UDP port (47821), open only while Write is unlocked (on Android, also
  only while it's on screen) and sync is on. Connections from public addresses are dropped. Only the fixed-size
  handshake is read before authentication.
- **The link to Lara (Android, 1.7.0):** one bound service other apps can reach, answering a single call. Every call
  is refused unless the link is on in Settings (off by default) and the caller is Lara's package signed with her
  certificate (checked by SHA-256 on each call, through the system's own record of the calling app). Requests are size
  limited, adds are rate limited (60 an hour), and the tools can only add notes, to-dos and reminders, take back what
  Lara added while it's unchanged, and report states and two numbers; nothing can be read, changed or deleted beyond
  that. While Write is locked her requests wait in a file sealed with a Keystore key that needs no unlocking (as the
  reminders' schedule does), which is what lets her reminders ring before Write opens. No network is involved.
- **OCR models:** bundled, SHA-256 checked before loading.
- **No WebView, no scripting, no plug-ins.**

## Review

This document, CRYPTO.md and COMPLIANCE.md are meant to be read and challenged. The intended route to independent
assurance is a free audit for open-source privacy tools (e.g. OTF's Security Lab) now that sync is built.
