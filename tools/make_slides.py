"""Store-style slides for the release page, from screens Write's own test harness renders with made-up notes.

    WRITE_STORE_SHOTS=1 ./gradlew :desktopApp:test --tests '*StoreShotsTest*'   # screens -> desktopApp/build/store-shots
    python3 tools/make_slides.py                                                # slides  -> build/slides/devices

Each slide is 2400 x 1350 (16:9): a headline and one sentence in Write's type (Young Serif, Figtree) on the left,
and on the right a laptop showing Write on Windows with a phone in front of it showing the same screen on Android.
The devices are frames saved in tools/frames (made by tools/make_frames.py: a generic laptop and a wide 10:16 phone),
so a new release only drops fresh screens into them; no maker's artwork is used.
Everything is drawn at twice the size and scaled down, for smooth edges. Alt text goes to build/slides/alt.json.
"""
import json, os
from PIL import Image, ImageDraw, ImageFilter, ImageFont

SHOTS = "desktopApp/build/store-shots"
OUT = "build/slides"
SERIF = "fonts/fonts/young_serif_400.ttf"
SANS = "fonts/fonts/figtree_400.ttf"
SANS_SEMI = "fonts/fonts/figtree_600.ttf"
FG = (242, 242, 242); MUTED = (150, 150, 158); ACCENT = (157, 184, 242)
W, H = 2400, 1350
K = 2  # drawn at twice the size

# (file, headline, sentence, phone screen, windows screen)
SLIDES = [
    ("01-intro", "Private notes, kept on your devices.", "No account, no cloud, no tracking. Everything is encrypted on the device.", "02-notes", "02-notes"),
    ("02-lock", "Opens with your fingerprint or Windows Hello.", "AES-256 encryption; the key is held by the phone's security chip or the PC's TPM.", "07-locked", "07-locked"),
    ("03-books", "Notebooks you read like books.", "Turn the pages of a notebook, with its own paper, type and cover.", "04-book", "04-book"),
    ("04-look", "Paper, covers and colours you choose.", "Leather, cloth, art and abstract pours; named colours that stay readable.", "06-appearance", "06-appearance"),
    ("05-vault", "A password vault behind a second lock.", "Logins, Wi-Fi, cards and PINs, with health checks, all on the device.", "05-vault", "05-vault"),
    ("06-scan", "Scan text, read on the device.", "Pages found and straightened, text read without any server; events become reminders, QR codes stay sharp.", "08-scan", "08-scan"),
    ("08a-planner-day", "Each day is a page.", "To-dos, events and a note for the day, in a Planner notebook that syncs and searches like any other. Write or draw on it too.", "10-planner", "10-planner"),
    ("08b-planner-add", "Add it in one line.", "\u201clunch with Ana 1pm\u201d becomes an event and a reminder; anything else, a to-do. Scan a receipt and it lands in Spending.", "11-planner-add", "11-planner-add"),
    ("08c-planner-track", "Keep track of what matters to you.", "Mood, water, sleep, spending, medication or your own, with goals and limits you set. Private ones stay out of anything you share.", "12-planner-trackers", "12-planner-trackers"),
    ("08d-planner-month", "See how it's going.", "Rings for to-dos done, a dot for each day's mood, habits with streaks, and the year as a square a day.", "13-planner-month", "13-planner-month"),
    ("08e-planner-work", "Work and personal, apart if you like.", "Each side has its own planner, trackers and reminders, and work reminders can wait for work hours.", "14-planner-work", "14-planner-work"),
    ("11a-simple", "A kayak, not a yacht.", "Simple mode is for writing things down without tuning anything: notes and to-dos. Write asks which way you'd like it the first time; nothing is picked for you.", "20-simple-choose", "21-simple-notes"),
    ("11b-simple-note", "Tap +, and write.", "One bar for a list, a picture, a drawing, scanned text or a reminder. Later today, tomorrow morning or Monday, in one tap.", "22-simple-note", "22-simple-note"),
    ("11c-simple-same", "Simpler, not less private.", "The same encryption, sync, history and backups. Add the planner or the vault when you want them; switching back to everything loses nothing.", "23-simple-settings", "23-simple-settings"),
    ("13-pour-mix", "Pour your own.", "Pick four colours and Write pours them together, folding and veining like ink in water. Pour again for a new one; no two covers are alike.", "16-pour-mix", "16-pour-mix"),
    ("14-history", "Every version, on every device.", "Earlier versions of each note sync with it, so a version kept on your laptop can be brought back on your phone. Nothing is dropped when two devices meet.", "17-history", "17-history"),
    ("15-reminder-days", "On the days you choose.", "A weekly reminder can ring on any days of the week: gym on Mondays and Thursdays, bins on Tuesdays. It starts on the next of them, and syncs to your other devices.", "18-reminder-days", "18-reminder-days"),
    ("12-share", "Share a note as a page.", "An image, an A4 PDF or plain text, on Write's papers with the text on its rules, pictures and tables included. Saved, or sent to an app; never uploaded.", "15-share", "15-share"),
    ("07-sync", "Sync between your own devices only.", "Over your own Wi-Fi, end-to-end encrypted. No server in between.", "09-devices", "09-devices"),
    ("10-beta", "Beta", "Write is still in beta. Keep a backup of your library; feedback is welcome.", "02-notes", "02-notes"),
]


def font(path, size):
    return ImageFont.truetype(path, size * K)


def wrap(draw, text, f, width):
    words, lines, cur = text.split(), [], ""
    for w in words:
        t = (cur + " " + w).strip()
        if draw.textlength(t, font=f) <= width:
            cur = t
        else:
            lines.append(cur); cur = w
    if cur:
        lines.append(cur)
    return lines


FRAMES = "tools/frames"
META = json.load(open(f"{FRAMES}/frames.json"))


def vgrad(size, top, bottom):
    w, h = size
    g = Image.new("RGBA", (1, h))
    for y in range(h):
        t = y / max(1, h - 1)
        g.putpixel((0, y), tuple(int(top[i] + (bottom[i] - top[i]) * t) for i in range(4)))
    return g.resize((w, h))


def device(canvas, name, screen, x, y):
    """Puts a screen into a saved frame (tools/frames) and the frame on the canvas at (x, y), in canvas pixels."""
    m = META[name]; fx, fy, fw, fh = m["screen"]
    frame = Image.open(f"{FRAMES}/{name}.png").convert("RGBA")
    layer = Image.new("RGBA", frame.size, (0, 0, 0, 0))
    scr = Image.open(screen).convert("RGBA").resize((fw, fh), Image.LANCZOS)
    mask = Image.new("L", (fw, fh), 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, fw - 1, fh - 1], radius=m["radius"], fill=255)
    layer.paste(scr, (fx, fy), mask)
    layer.alpha_composite(frame)
    canvas.alpha_composite(layer, (x, y))


def backdrop():
    im = vgrad((W * K, H * K), (14, 14, 17, 255), (0, 0, 0, 255))
    # a soft glow of Write's blue behind the devices, and a floor line
    glow = Image.new("L", (W * K, H * K), 0)
    ImageDraw.Draw(glow).ellipse([1150 * K, 180 * K, 2350 * K, 1250 * K], fill=46)
    glow = glow.filter(ImageFilter.GaussianBlur(160 * K))
    tint = Image.new("RGBA", (W * K, H * K), ACCENT + (255,)); tint.putalpha(glow)
    im.alpha_composite(tint)
    return im


def text_block(im, head, sentence, x, width, center=False):
    d = ImageDraw.Draw(im)
    hf = font(SERIF, 84); sf = font(SANS, 38); wf = font(SERIF, 40); nf = font(SANS, 24)
    hl = wrap(d, head, hf, width * K); sl = wrap(d, sentence, sf, width * K)
    lh, sl_h = 98 * K, 54 * K
    block = len(hl) * lh + 36 * K + len(sl) * sl_h
    y = (H * K - block) // 2
    for l in hl:
        tx = (W * K - d.textlength(l, font=hf)) // 2 if center else x * K
        d.text((tx, y), l, font=hf, fill=FG); y += lh
    y += 36 * K
    for l in sl:
        tx = (W * K - d.textlength(l, font=sf)) // 2 if center else x * K
        d.text((tx, y), l, font=sf, fill=MUTED); y += sl_h
    rx = (W * K - 72 * K) // 2 if center else x * K
    d.rounded_rectangle([rx, y + 34 * K, rx + 72 * K, y + 39 * K], radius=3 * K, fill=ACCENT)
    # wordmark, top left: "Write" with the accent i, as in the app
    wx, wy = 120 * K, 92 * K
    for part, col in (("Wr", FG), ("i", ACCENT), ("te", FG)):
        d.text((wx, wy), part, font=wf, fill=col); wx += d.textlength(part, font=wf)
    d.text((120 * K, (H - 92) * K), "Screens from Write with made-up sample notes.", font=nf, fill=(96, 96, 104))


def slide(head, sentence, phone_shot, win_shot):
    im = backdrop()
    text_block(im, head, sentence, 120, 700)
    if win_shot and os.path.exists(win_shot):
        device(im, "laptop", win_shot, 960 * K, 130 * K)
    if phone_shot and os.path.exists(phone_shot):
        device(im, "phone", phone_shot, 1800 * K, 420 * K)
    return im.resize((W, H), Image.LANCZOS).convert("RGB")


# The small things, each one built and in the app (checked against the code before listing).
DETAILS = [
    ("Screen edges", "The bottom bar and buttons keep clear of your phone's rounded corners; adjust them if it under-reports."),
    ("OLED care", "No large bright areas; fixed parts drift a pixel or two and dim when idle."),
    ("Readable colours", "Named colours and accents are adjusted to stay readable on every paper and theme."),
    ("Careful clipboard", "Copied passwords are kept out of clipboard history and cleared after 30 seconds."),
    ("Out of screenshots", "The vault and lock screen never appear in screenshots, recordings or screen sharing."),
    ("Private notifications", "The lock screen only says “Write reminder”; titles appear once unlocked, or never."),
    ("No photo location", "Pictures are re-encoded when added, dropping location and camera details."),
    ("Left-handed", "Flip the bottom bar so the tabs sit under your thumb."),
    ("Calm motion", "Animations step back when the system asks for reduced motion."),
    ("Checked backups", "Automatic encrypted backups, and a check that every part of one opens."),
]


# New in 1.6.7: the smaller things, each built and checked in this release.
DETAILS_NEW = [
    ("Text on its rules", "On ruled paper every line of text sits on a rule, as if written there, in notes, books and shared pages."),
    ("An open book", "Pages meet at the fold and darken into it; covers swing round the spine as stiff boards."),
    ("Your pour, everywhere", "An ink-pour notebook marks its notes with the most involved part of its own pour."),
    ("Sharper reading", "Newer on-device text models read half of handwritten words, up from under a third, and screens with glare far better."),
    ("Backups you can find", "One tap keeps a weekly encrypted backup in Documents › Write backups; no account."),
    ("Notebooks that fold", "Drag the notes list narrow and it folds under its notebooks, which open like drop-downs."),
    ("Back goes where you want", "In a book on a phone, one tap makes back go to the list instead."),
    ("A tour that points true", "The first-run tour lands on what it explains, on tall and wide phones alike."),
]


DETAILS_170 = [
    ("Your colours, as picked", "Turn off Keep colours readable and accents, notebook colours and tinted pills use the colour exactly as you chose it."),
    ("Square icons", "A full-bleed square icon for launchers that shrink app icons onto a white tile."),
    ("A wallpaper icon", "On Android 12 and later, an icon in your wallpaper's colours, whatever style Write uses."),
    ("A centred W", "The icon picker centres the copperplate W on its ink, swash and all."),
    ("A pill that slides", "Choose Slide and the tab pill glides to its tab and settles with a small notch."),
    ("Sections that unfold", "Fold-out sections open downward from their heading, never in from the side."),
]


def details_slide(items=None, title="The small things, done properly.", note="All built into Write today."):
    items = items or DETAILS
    im = backdrop()
    d = ImageDraw.Draw(im)
    hf = font(SERIF, 72); tf = font(SANS_SEMI, 36); bf = font(SANS, 30); wf = font(SERIF, 40); nf = font(SANS, 24)
    wx, wy = 120 * K, 92 * K
    for part, col in (("Wr", FG), ("i", ACCENT), ("te", FG)):
        d.text((wx, wy), part, font=wf, fill=col); wx += d.textlength(part, font=wf)
    d.text((120 * K, 210 * K), title, font=hf, fill=FG)
    d.rounded_rectangle([120 * K, 318 * K, 192 * K, 323 * K], radius=3 * K, fill=ACCENT)
    col_w = 1000
    for i, (t, body) in enumerate(items):
        cx = 120 + (i % 2) * (col_w + 120)
        cy = 390 + (i // 2) * 176
        d.ellipse([cx * K, (cy + 14) * K, (cx + 14) * K, (cy + 28) * K], fill=ACCENT)
        d.text(((cx + 32) * K, cy * K), t, font=tf, fill=FG)
        y = cy + 52
        for line in wrap(d, body, bf, (col_w - 40) * K):
            d.text(((cx + 32) * K, y * K), line, font=bf, fill=MUTED); y += 42
    d.text((120 * K, (H - 92) * K), note, font=nf, fill=(96, 96, 104))
    return im.resize((W, H), Image.LANCZOS).convert("RGB")


def main():
    os.makedirs(f"{OUT}/devices", exist_ok=True)
    alt = {}
    for name, head, sentence, p, w in SLIDES:
        ps = f"{SHOTS}/phone/{p}.png" if p else None
        ws = f"{SHOTS}/windows/{w}.png" if w else None
        slide(head, sentence, ps, ws).save(f"{OUT}/devices/{name}.png", optimize=True)
        alt[name] = f"{head} {sentence} A laptop running Write on Windows and a phone running Write on Android, with made-up sample notes."
        print(name)
    details_slide().save(f"{OUT}/devices/09-details.png", optimize=True)
    alt["09-details"] = "The small things, done properly. " + " ".join(f"{t}: {b}" for t, b in DETAILS)
    details_slide(DETAILS_NEW, "New, and small.", "New in Write 1.6.7.").save(f"{OUT}/devices/09b-details-1.6.7.png", optimize=True)
    alt["09b-details-1.6.7"] = "New, and small. " + " ".join(f"{t}: {b}" for t, b in DETAILS_NEW)
    details_slide(DETAILS_170, "New, and small.", "New in Write 1.7.0.").save(f"{OUT}/devices/09c-details-1.7.0.png", optimize=True)
    alt["09c-details-1.7.0"] = "New, and small. " + " ".join(f"{t}: {b}" for t, b in DETAILS_170)
    with open(f"{OUT}/alt.json", "w") as f:
        json.dump(alt, f, indent=1)


if __name__ == "__main__":
    main()
