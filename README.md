# Write

A private, open-source notes app for Android and Windows: notes, a password vault, OCR, handwriting, and sync
between your own devices with no cloud server in between.

<a href="https://github.com/H0pelessR0mant1c/Write_Public/releases"><img src="docs/buttons/download-github.svg" alt="Download on GitHub" width="260"></a> <a href="https://huggingface.co/H0pelessR0mant1c/write-releases"><img src="docs/buttons/download-hugging-face.svg" alt="Download on Hugging Face" width="260"></a>

## Download 1.7.1

- **Android:** [signed APKs](https://huggingface.co/H0pelessR0mant1c/write-releases/tree/main/android/1.7.1) (`arm64-v8a` for
  recent phones and tablets, `universal` for older ones), with `SHA256SUMS.txt`.
- **Windows:** [installer and portable zip](https://huggingface.co/H0pelessR0mant1c/write-releases/tree/main/windows/1.7.1),
  built by this repository's GitHub Actions.
- **Or all of them on GitHub:** [Releases](https://github.com/H0pelessR0mant1c/Write_Public/releases), the
  same files, checked against Hugging Face's checksums before they're attached.

To check a download, compare its SHA-256 with the folder's `SHA256SUMS.txt` (on Windows:
`certutil -hashfile <file> SHA256`). Every Android release is signed with the same key, whose certificate SHA-256 is
`57f45f4adbcd0ef9f7aefedf385da0a88240b7e154871c73138e0a5a354cd158`.

This repository holds each released version of Write's source; every commit is a release. Issues and feedback are
welcome here.

<img src="docs/slides/01-intro.png" alt="Private notes, kept on your devices. No account, no cloud, no tracking. Everything is encrypted on the device. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/02-lock.png" alt="Opens with your fingerprint or Windows Hello. AES-256 encryption; the key is held by the phone's security chip or the PC's TPM. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/03-books.png" alt="Notebooks you read like books. Turn the pages of a notebook, with its own paper, type and cover. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/04-look.png" alt="Paper, covers and colours you choose. Leather, cloth, art and abstract pours; named colours that stay readable. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/05-vault.png" alt="A password vault behind a second lock. Logins, Wi-Fi, cards and PINs, with health checks, all on the device. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/06-scan.png" alt="Scan text, read on the device. Pages found and straightened, text read without any server; events become reminders, QR codes stay sharp. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/07-sync.png" alt="Sync between your own devices only. Over your own Wi-Fi, end-to-end encrypted. No server in between. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/08a-planner-day.png" alt="Each day is a page. To-dos, events and a note for the day, in a Planner notebook that syncs and searches like any other. Write or draw on it too. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/08b-planner-add.png" alt="Add it in one line. “lunch with Ana 1pm” becomes an event and a reminder; anything else, a to-do. Scan a receipt and it lands in Spending. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/08c-planner-track.png" alt="Keep track of what matters to you. Mood, water, sleep, spending, medication or your own, with goals and limits you set. Private ones stay out of anything you share. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/08d-planner-month.png" alt="See how it's going. Rings for to-dos done, a dot for each day's mood, habits with streaks, and the year as a square a day. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/08e-planner-work.png" alt="Work and personal, apart if you like. Each side has its own planner, trackers and reminders, and work reminders can wait for work hours. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/09-details.png" alt="The small things, done properly. Screen edges: The bottom bar and buttons keep clear of your phone's rounded corners; adjust them if it under-reports. OLED care: No large bright areas; fixed parts drift a pixel or two and dim when idle. Readable colours: Named colours and accents are adjusted to stay readable on every paper and theme. Careful clipboard: Copied passwords are kept out of clipboard history and cleared after 30 seconds. Out of screenshots: The vault and lock screen never appear in screenshots, recordings or screen sharing. Private notifications: The lock screen only says “Write reminder”; titles appear once unlocked, or never. No photo location: Pictures are re-encoded when added, dropping location and camera details. Left-handed: Flip the bottom bar so the tabs sit under your thumb. Calm motion: Animations step back when the system asks for reduced motion. Checked backups: Automatic encrypted backups, and a check that every part of one opens." width="100%">

<img src="docs/slides/09b-details-1.6.7.png" alt="New, and small. Text on its rules: On ruled paper every line of text sits on a rule, as if written there, in notes, books and shared pages. An open book: Pages meet at the fold and darken into it; covers swing round the spine as stiff boards. Your pour, everywhere: An ink-pour notebook marks its notes with the most involved part of its own pour. Sharper reading: Newer on-device text models read half of handwritten words, up from under a third, and screens with glare far better. Backups you can find: One tap keeps a weekly encrypted backup in Documents › Write backups; no account. Notebooks that fold: Drag the notes list narrow and it folds under its notebooks, which open like drop-downs. Back goes where you want: In a book on a phone, one tap makes back go to the list instead. A tour that points true: The first-run tour lands on what it explains, on tall and wide phones alike." width="100%">

<img src="docs/slides/09c-details-1.7.0.png" alt="New, and small. Your colours, as picked: Turn off Keep colours readable and accents, notebook colours and tinted pills use the colour exactly as you chose it. Square icons: A full-bleed square icon for launchers that shrink app icons onto a white tile. A wallpaper icon: On Android 12 and later, an icon in your wallpaper&#x27;s colours, whatever style Write uses. A centred W: The icon picker centres the copperplate W on its ink, swash and all. A pill that slides: Choose Slide and the tab pill glides to its tab and settles with a small notch. Sections that unfold: Fold-out sections open downward from their heading, never in from the side." width="100%">

<img src="docs/slides/10-beta.png" alt="Beta Write is still in beta. Keep a backup of your library; feedback is welcome. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/11a-simple.png" alt="A kayak, not a yacht. Simple mode is for writing things down without tuning anything: notes and to-dos. Write asks which way you&#x27;d like it the first time; nothing is picked for you. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/11b-simple-note.png" alt="Tap +, and write. One bar for a list, a picture, a drawing, scanned text or a reminder. Later today, tomorrow morning or Monday, in one tap. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/11c-simple-same.png" alt="Simpler, not less private. The same encryption, sync, history and backups. Add the planner or the vault when you want them; switching back to everything loses nothing. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/12-share.png" alt="Share a note as a page. An image, an A4 PDF or plain text, on Write&#x27;s papers with the text on its rules, pictures and tables included. Saved, or sent to an app; never uploaded. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/13-pour-mix.png" alt="Pour your own. Pick four colours and Write pours them together, folding and veining like ink in water. Pour again for a new one; no two covers are alike. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/14-history.png" alt="Every version, on every device. Earlier versions of each note sync with it, so a version kept on your laptop can be brought back on your phone. Nothing is dropped when two devices meet. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

<img src="docs/slides/15-reminder-days.png" alt="On the days you choose. A weekly reminder can ring on any days of the week: gym on Mondays and Thursdays, bins on Tuesdays. It starts on the next of them, and syncs to your other devices. A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes." width="100%">

**Status: 1.7.1, beta.**

1.7.1: **Reminders on the days you choose:** Repeat › Every week, then pick the days (Mon and Thu, say); it starts on
the next chosen day and syncs between copies of 1.7.0 and later.

1.7.0: **Keep colours readable is optional** (off: colours exactly as picked). **Square and wallpaper app icons**,
and a centred W in the picker. **Tab pill: Ink drop or Slide.** Fold-out sections open downward. **The link to
Lara**, a private assistant app on the same phone: off by default, she can only add notes, to-dos and reminders
(they wait in From Lara to keep or undo), take back what she added until you change it, and hear how things stand.
Reminders can ring on chosen days underneath (set by Lara for now).

1.6.9: **Note history on every device.** Earlier versions sync with each note, both devices' versions kept when they
meet and nothing dropped, pictures included; History says which device kept each one. Clearing history, or deleting a
note for good, holds on every device. Each device keeps history by its own setting. Both devices need 1.6.9; with an
older copy, history stays on each device as before.

1.6.8: **Pour your own:** abstract covers get "Your mix", four colours you pick, poured together dark to light,
with a live cover while you choose; it syncs with the notebook and marks its notes like any pour. **A cleaner way
back:** leaving a book for the list, it slides away as one solid sheet instead of fading as a see-through page over
the list.

1.6.7: **Simple mode, "a kayak, not a yacht".** For writing things down without tuning anything: on a phone's first
run Write asks Simple or Everything (nothing picked for you). Simple is Notes and To-dos: one list of every note, one
big +, one bar in a note (list, picture, drawing, scan, reminder), one-tap reminders and one page of settings, with the
Planner (Today and Week, mood and water) and Vault as optional tabs. Same encryption, sync, history and backups;
switching never moves or deletes anything. Windows still opens in Everything. **Share a note** as an image, an A4 PDF
or text, from the note menu or a right-click in the list. **Text on its rules** on ruled paper, in notes, books and
shared pages. **An open book:** a sewn notebook's pages meet at the fold with shading into it, covers swing as stiff
boards, and a button in a book on a phone makes Back go to the list. **Your pour everywhere:** ink-pour notebooks mark
their notes with the most involved part of their pour. **Sharper reading** with PaddleOCR PP-OCRv6 small models (half
of handwritten words on the private test set, up from under a third; screens with glare 96% to 99%). **Backups you can
find** in Documents › Write backups. **Notebooks that fold:** drag the notes list narrow on Windows and it folds under
its notebooks, which open as drop-downs. **Fixes:** the Windows "Symbol cannot be cast to PickedFile" crash in file
pickers; the first-run tour now lands on its target on phones with a status bar.

1.6.6: **a real page turn.** Notebooks read as books now turn like paper on every platform: the page curls under your
finger or mouse from wherever you take it, shows its back (on a spread, the real next page) with a shadow beneath,
and lands exactly on the next spread; a flick turns it, a short drag falls back. Books are laid out like printed ones
(the inside of the cover beside page 1), the cover turns like a stiff board, and ink-pour covers are drawn sharp at
the size they're shown. Tuned for mid-range phones; Android 8 and 9 fade instead. **Note history:** each note keeps
earlier versions (one every few minutes, and always one before a lot is removed at once or a sync replaces it);
note menu › History brings one back, and a restore can be undone. You choose how many days are kept, counted back
from the note's last change, or keep everything. Kept on each device for now. **A first-run tour** for each part of
Write, shown once. **Planner:** water that sloshes as you add it, goals and limits for any tracker, budgets with
what's left, doses with times, arrange the day's sections, the add field tucked away until swiped up, and a scrolling
Android widget with work and personal apart. **Fixes:** tracker text boxes open over the screen; Sync now no longer
says "Already syncing" when nothing is (and retries once when the other device was busy); the scan camera waits for
focus before taking the photo; backups never say "saved" when they weren't.

1.6.5: **the planner, finished.** Star up to three to-dos as the day's **top three**. The planner's **scan** button
reads a receipt into Spending (shop, amount, category, date, and its currency), a bill into a to-do on its due date
with reminders two days before and on the day, and a list (-, •, ☐, 1.) into to-dos, underlining words the reader
wasn't sure of; anything else goes into the day's notes. It's read on the device and the photo isn't kept. **Share a
page** as an image, a PDF or plain text, on Write's papers and in its fonts, saved to your device or (Android) sent to
an app you pick; private trackers stay out unless you include them, and the PDF carries no author, app or date
details. An Android **home-screen widget** shows today's events, to-dos and water while Write is unlocked, and only
"Write is locked" otherwise (it resets itself after the auto-lock time even if Android closed Write). Work reminders
that repeat now also wait for work hours. Handwriting is still read by the printed-text reader; training on your own
writing comes later.

1.6.4: **a planner.** Day, week, month and year, with weeks starting on Monday. Each day is a page in a Planner
notebook, so it syncs, searches and backs up like any note, and opens in the editor to write or draw on. The field at
the bottom adds to the day you're looking at: "lunch with Ana 1pm" becomes an event (and a reminder, so it alerts),
anything else a to-do, or pick Note. To-dos tick off or move to tomorrow; the schedule shows that day's reminders and
events. **Trackers** you choose from a catalogue (mood, water drunk from a glass, bottle, tumbler or mug, sleep,
steps, spending, medication, cycle, habits with streaks and more) or make yourself; private ones are marked. Month
shows rings for to-dos done, a dot for the day's mood and habit grids; year shows a square per day in its mood's
colour. **Work and personal apart**, if you like (Settings › Planner): each side gets its own planner, trackers,
to-dos and reminders, notebooks too if you choose, and work reminders can wait for your work hours. **Pick your
bottom bar**: up to four tabs in your order. Reminders have **icons** (a pill, a glass of water that gently moves, a
phone, a cart…) guessed from the words; times can be picked on a **wheel**; and a **Big cards** view where a tap on a
phone pops the note out to read, swiping sideways to the next. Scanning turns pages photographed sideways and rejoins
words split by a hyphen. Update every paired device to 1.6.4 or later:
older copies show day pages as ordinary notes and would drop the trackers' values if you edited a page there.

1.6.3: **reminders always notify.** Android sets each one as an alarm clock, which arrives on time even in battery
saving (the small alarm icon shows while one is waiting); Windows is handed every reminder as soon as it's set, so a
crash or restart can't lose it. Write warns, with a button to fix it, when notifications, alarms or battery saving
would stop a reminder, and both have Test now / Test with Write closed. The Reminders tab has a search bar that only
searches and a **to-do bar** at the bottom: Enter adds at once ("call Sam fri 9am" becomes a reminder, "buy stamps" a
to-do with no time and no alert); swipe it up for the details card, which takes the colour of its notebook or kind and
has a clock dial for the time. **Vault entries show
logos**: the website's, from 3,472 logos that come with Write (Simple Icons; nothing is fetched), or a picture you
choose. The release page has new wide slides, including the small things we took care over.

1.6.2: **reminders have a sheet of their own** (notebook, event / personal / work, date, time, repeat, several alerts,
priority, a linked note whose handwriting or scanned text can supply the date, a description and a picture);
reminders made in the Reminders tab stay out of the notes, and tapping one opens its sheet, not a note. Windows:
reminders show while Write is open and are handed to Windows when it closes (test buttons in Settings › Reminders);
Write's own frame now resizes from every edge; the notes list steps aside whenever the note would be cramped.

1.6.1: text in photos is read along each line's own slant and at twice the detail (on 22 test photos, 90% of words read instead of 72%), and Scan no longer calls a band at the edge of the picture (a laptop's keyboard) a page. Everything stays on your devices. Write is still in beta: keep a backup of anything you
can't lose (Settings › Backup can save one automatically).

1.6.0: **Scan reads layouts, not just words** (game dialogue logs become `Name: line` transcripts with each speaker's
colour, posts keep names and handles, repeated text is folded), a **review step** (tick the pages to keep, alike pages
grouped, tap or drag over the photo to choose text, text and/or picture per page), **"Add the picture too?"** for
memes, art and signs, **QR codes** kept as a sharp crop, **event reminders** two days and two hours before an invite's
date, and **passwords from screenshots** straight into the vault. Pages are found by their edges now. Auto-filing was
rewritten (it never worked well on small notebooks). Named colours, "Colour on" for pills, small accent touches,
**abstract covers** and **logos on covers**, OLED care, a book that opens from the middle with its cover swinging and
closes at the back, long notes flowing over more pages, exits that animate. Android: alternative app icons (applied
at the next start) and a screen-edges setting. Windows: **resize from any edge** of Write's own frame, columns that
follow the pointer, a layout that adapts to the window, the notes list in the sidebar, Ctrl+\, right-click on notes,
Windows Hello brought to the front, and **reminders with Write closed**.

1.5.5 (Windows): **important if you're on 1.5.2 or earlier.** Those versions kept the library inside the program
folder, and their uninstaller deletes that whole folder. Don't remove them from Settings › Apps: run the 1.5.5
installer, which first moves your library to `%LOCALAPPDATA%\Write Library` and only then removes the old version
(1.5.4's installer didn't, and could delete the library). Make a backup first either way.

1.5.4 (Windows): a new installer in Write's own design. It recognises an installed Write and offers to **update**
it ("Update Write 1.5.3 → 1.5.4", your notes stay), asks you to close Write first, installs for you only with no
administrator prompt, and replaces the older MSI installer cleanly.

1.5.3 (Windows): the library has its own folder (`%LOCALAPPDATA%\Write Library`, moved there automatically from the
program's folder), and the installer no longer asks for a folder, so a new version installs straight over the old one.

1.5.1 (Windows): Ctrl+V pastes screenshots, copied pictures and files from File Explorer into a note; adding a file
that can't be read now says why; Windows Hello is called Windows Hello throughout.

1.5.0 adds Write's own camera to Scan (the page is found, straightened and read, several pages per note, nothing goes
to the gallery), Backspace that removes empty table rows, columns and tables, text that stays readable on every paper,
a security chip test with an optional StrongBox switch, and on Windows: full screen, an optional slim title bar, a
remembered window, zoom, focus mode, fit-to-page, notes in their own windows, an always-on-top Quick jot window and
resizable columns.

1.4.0 makes the phone lock the everyday way in (fingerprint, strong face unlock or the phone's PIN), makes the
passphrase optional, adds a recovery code, makes backups checkable, mergeable and automatic, and adds the ink-drop
navigation pill, smoother transitions, a split write-and-draw view for tablets, new paper textures, shapes, note
sorting, "On this day", web-page export, ticked items sinking, launcher shortcuts and a Quick Settings tile.

- **Notes:** notebooks, checklists, bulleted and numbered lists, bold/italic/underline/strike/highlight/code,
  tables, pictures (compressed, location data removed), attached files, undo and redo, search, recently deleted,
  reminders, Markdown and web-page export, sorting, "On this day", encrypted backups, auto-lock. Notes are written on ruled paper with text on the lines.
- **Notebooks as books:** read a notebook page by page as a pocket diary, a spiral pad or full screen; wide windows
  show a two-page spread with a stitched or ring binding. The notebook studio designs the cover (leather, cloth or
  art finishes, colour, stitching, band, foil title, ribbon), the paper (19 kinds, from lined and Cornell to kraft,
  blueprint, linen, watercolour, washi, recycled and slate), the page size and the typeface (13 bundled fonts, including copperplate and Chinese kaishu).
- **Filing:** when you leave a new note, Write can suggest its notebook. It learns only from your own notebooks,
  on the device, and says why it chose.
- **Reminders tab:** type “call Sam fri 9am” or “bins every monday 7pm” and it understands the time and repeat.
- **Drawing and handwriting:** nine pens (fountain, ballpoint, pencil, broad nib, pointed nib, Chinese brush, quill,
  marker, highlighter) with pressure; straight lines, boxes and ovals; 米字格 / 田字格 and copperplate practice sheets with a faded model to trace; palm rejection
  for styluses such as the M-Pencil; plain, lined, grid or dotted paper; handwriting can be read into searchable
  text (beta).
- **Text in pictures (OCR):** runs on the device with bundled PaddleOCR models (PP-OCRv6); nothing is uploaded.
  Tested on English print and handwriting; the reader also knows Chinese and other languages, not yet tested. On
  Android, Write's own camera photographs pages: the page edges are found (and can be adjusted), the page is
  straightened, and photos never reach the gallery.
- **Password vault:** logins, cards, PINs, Wi-Fi, notes, identities and more. It has its own key and asks for the
  passphrase again, plus a generator, two-factor (TOTP) codes, a health check, and imports from Chrome, Edge,
  Firefox, Bitwarden and KeePass. It also finds passwords sitting in your notes.
- **Sync between your own devices** over your own Wi-Fi: no cloud, no account, no server. Pair with a QR code,
  then the link is end-to-end encrypted with post-quantum hybrid keys (X25519 + ML-KEM-768).
- **Import** from Honor/Huawei Notes exports and anything else: Word, HTML, TXT, Markdown, or a ZIP of them.
  Honor's shared `.hdoc` files are encrypted by Honor Notes so no other app can open them; Write recognises them and
  explains how to export as Word or text instead.
- **Reminders** fire as system notifications on Android, which Huawei/Honor watches mirror. On Windows they show
  while Write is running.
- **Autofill on Android:** Write fills passwords in other apps and browsers, after your passphrase or fingerprint,
  and only offers a login on the site or app it was saved for. It can also save new logins.
- **Phone lock first:** Write opens the way your phone does — fingerprint, a strong (class 3) face unlock, or the
  phone's own PIN if those fail (Android 11+; the key stays in the security chip and is released only after the
  check, every time). **Windows Hello** on Windows. The passphrase is optional; a 32-character **recovery code**
  (shown once at setup) always opens your notes and backups if the device is lost or reset. A **security chip test**
  shows which of the phone's security chips accept the check; StrongBox can be turned on where it passes.
- **Backups:** save an encrypted backup, **check** that one opens (every note, picture and vault item is read),
  **restore** into an existing library without overwriting anything, or let Write save **automatic backups** to a
  folder you pick (USB drive, SD card, a folder your PC syncs), keeping the last few.
- **Tablets and wide windows:** a split view with the note on the left and its drawing on the right, a Quick jot
  button (Ctrl+J on Windows) that starts a note straight in it, and columns you resize by dragging (the sidebar folds
  to icons).
- **Windows:** full screen (F11), focus mode (Ctrl+Shift+F), zoom (Ctrl +/−/0), "Fit window to page", notes in
  windows of their own, an always-on-top Quick jot window (Ctrl+Shift+J), an optional slim title bar, and the window
  opens where you left it. Every window is kept out of screenshots and screen sharing.
- **Appearance:** text that stays readable on every paper in every theme; Black, Dim, Paper or System themes; Flat or Material You style; six accent colours or your
  wallpaper's (Android 12+); compact, comfortable or card notes list; left-handed navigation.
- **Screen capture blocked** (Android `FLAG_SECURE`, Windows capture exclusion); copied passwords are cleared
  after 30 seconds and kept out of clipboard history.

What isn't in yet is listed in [`docs/security/COMPLIANCE.md`](docs/security/COMPLIANCE.md#not-yet-built).


## Build and run

Needs JDK 21.

```bash
./gradlew test                      # all tests (core + desktop UI)
./gradlew :desktopApp:run           # run the desktop app
./gradlew :desktopApp:createDistributable   # Windows app folder; CI wraps it with desktopApp/installer/Write.iss (Inno Setup)
./gradlew :androidApp:assembleRelease  # Android APK (needs the Android SDK, platform 37.2)
```

Android APKs: `androidApp-arm64-v8a-release.apk` (smaller; all recent phones and tablets) or
`androidApp-universal-release.apk` (also older 32-bit phones). Release APKs are signed with a key passed in through `WRITE_KEYSTORE`, `WRITE_KEYSTORE_PASSWORD`,
`WRITE_KEY_ALIAS` and `WRITE_KEY_PASSWORD`. The key is never kept in the repository. Without them,
`assembleRelease` produces an unsigned APK.

**Downloads:** signed Android APKs and the Windows installers are published at
[huggingface.co/H0pelessR0mant1c/write-releases](https://huggingface.co/H0pelessR0mant1c/write-releases), each folder
with a `SHA256SUMS.txt`. Each release's source is also copied to the public repository
[H0pelessR0mant1c/Write_Public](https://github.com/H0pelessR0mant1c/Write_Public) by `scripts/publish_public.py`;
its GitHub Actions (`.github/workflows/ci.yml`) build the Windows installer and upload it to Hugging Face with an
`HF_TOKEN` secret.

Security design: [`docs/security/`](docs/security/): threat model, cryptographic design, and a standards
checklist that marks what's done and what isn't.

## Credits

- **Hopeless Romantic:** Ideation & Product Direction · Design · QA & Real-World Testing
- **Claude (Anthropic):** Development · Security Design & Review · Test Tooling · OCR Model Evaluation

Open-source projects inside Write (also listed in Settings › About): Kotlin and kotlinx (Apache-2.0), Jetpack
Compose and AndroidX (Apache-2.0), Compose Multiplatform (Apache-2.0), Bouncy Castle (MIT-style), PaddleOCR models
(Apache-2.0), ONNX Runtime (MIT), ZXing (Apache-2.0), JNA (Apache-2.0) and twelve fonts under the SIL Open Font
Licence.

## Licence

Write is free software under the [GNU General Public License v3.0 or later](LICENSE)
(`SPDX-License-Identifier: GPL-3.0-or-later`). Fonts loaded by the concept page are under the SIL Open Font Licence.
The bundled OCR models are PaddleOCR's, under Apache-2.0 (see [`ocr/README.md`](ocr/README.md)); ONNX Runtime is MIT.

Honor, Huawei, HarmonyOS and Material You are trademarks of their respective owners. They are named only to
describe compatibility; Write is not affiliated with or endorsed by them.
