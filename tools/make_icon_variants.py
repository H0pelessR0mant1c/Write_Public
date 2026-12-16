"""Makes Write's alternative app icons from the standard one: same copperplate W, other paper and ink.

Run from the repository root:  python3 tools/make_icon_variants.py
Writes Android adaptive-icon layers (mipmap-xxxhdpi), legacy launcher PNGs and desktop window icons.
"""
from PIL import Image, ImageDraw, ImageFilter
import os

RES = "androidApp/src/main/res"
FG = Image.open(f"{RES}/mipmap-xxxhdpi/ic_launcher_foreground.png").convert("RGBA")
VARIANTS = {
    # name: (background top-left, background bottom-right, ink)
    "midnight": ((0x22, 0x22, 0x27), (0x0B, 0x0B, 0x0D), (0xED, 0xE6, 0xD6)),
    "gold": ((0xE8, 0xCE, 0x9A), (0xC4, 0x9E, 0x62), (0x2A, 0x1A, 0x0C)),
    "burgundy": ((0x7A, 0x24, 0x34), (0x4A, 0x12, 0x1C), (0xF2, 0xE3, 0xC8)),
    "ink": ((0xFF, 0xFF, 0xFF), (0xEC, 0xEA, 0xE4), (0x11, 0x11, 0x11)),
}

def gradient(size, a, b):
    w, h = size
    im = Image.new("RGBA", size)
    px = im.load()
    for y in range(h):
        for x in range(w):
            t = (x + y) / (w + h - 2)
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3)) + (255,)
    return im

def tinted(fg, ink):
    alpha = fg.split()[3]
    solid = Image.new("RGBA", fg.size, ink + (255,))
    solid.putalpha(alpha)
    return solid

def rounded(im, radius_frac=0.22):
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, im.width - 1, im.height - 1], radius=int(im.width * radius_frac), fill=255)
    out = im.copy(); out.putalpha(mask)
    return out

for name, (a, b, ink) in VARIANTS.items():
    bg = gradient(FG.size, a, b)
    fg = tinted(FG, ink)
    bg.save(f"{RES}/mipmap-xxxhdpi/ic_launcher_{name}_background.png")
    fg.save(f"{RES}/mipmap-xxxhdpi/ic_launcher_{name}_foreground.png")
    # Legacy (pre-adaptive) launcher icon and the desktop window icon: the middle 66% of the layers, rounded.
    full = bg.copy(); full.alpha_composite(fg)
    c = int(full.width * 0.17)
    legacy = rounded(full.crop((c, c, full.width - c, full.height - c)).resize((192, 192), Image.LANCZOS))
    legacy.save(f"{RES}/mipmap-xxxhdpi/ic_launcher_{name}.png")
    rounded(full.crop((c, c, full.width - c, full.height - c)).resize((256, 256), Image.LANCZOS)).save(f"desktopApp/src/main/resources/icon-{name}.png")
    with open(f"{RES}/mipmap-anydpi/ic_launcher_{name}.xml", "w") as f:
        f.write(f'''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/ic_launcher_{name}_background" />
    <foreground android:drawable="@mipmap/ic_launcher_{name}_foreground" />
    <monochrome android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
''')
print("ok")
