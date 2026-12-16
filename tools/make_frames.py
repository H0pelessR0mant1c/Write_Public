"""Device frames for the release slides, drawn once and kept in tools/frames, so new slides only drop screens into them.

    python3 tools/make_frames.py     # -> tools/frames/{laptop,phone}.png and frames.json

laptop.png: an open laptop seen from the front and a little above (lid, keyboard deck, touchpad), graphite.
phone.png:  a wide phone with a 10:16 screen and a punch-hole camera, like the wide foldables.
Both are generic and drawn here; no maker's artwork. Each has a transparent hole where the screen goes;
frames.json gives the hole as [x, y, w, h] plus its corner radius, in the PNG's pixels.
"""
import json, os
from PIL import Image, ImageDraw, ImageFilter, ImageFont

OUT = "tools/frames"
K = 2   # drawn at twice the size the slides use
SANS = "fonts/fonts/figtree_500.ttf"


def lerp(a, b, t): return a + (b - a) * t


def vgrad(size, top, bottom):
    w, h = size
    g = Image.new("RGBA", (1, h))
    for y in range(h):
        t = y / max(1, h - 1)
        g.putpixel((0, y), tuple(int(lerp(top[i], bottom[i], t)) for i in range(4)))
    return g.resize((w, h))


def soft_shadow(size, box, r, blur, alpha):
    m = Image.new("L", size, 0)
    ImageDraw.Draw(m).rounded_rectangle(box, radius=r, fill=alpha)
    m = m.filter(ImageFilter.GaussianBlur(blur))
    s = Image.new("RGBA", size, (0, 0, 0, 0)); s.putalpha(m)
    return s


def laptop(sw=960):
    """Screen sw x sw*9/16 (at 1x)."""
    sh = sw * 9 // 16
    side, top, chin = 14, 22, 26
    lw, lh = sw + side * 2, sh + top + chin
    hinge = 9
    deck_h = int(sw * 0.36)
    deck_top_w, deck_bot_w = lw - 16, lw + 190
    pad = 70
    W = deck_bot_w + pad * 2
    H = lh + hinge + deck_h + 18 + pad * 2
    cx = W / 2
    s = lambda v: int(round(v * K))
    im = Image.new("RGBA", (s(W), s(H)), (0, 0, 0, 0))
    # shadow under the whole machine
    im.alpha_composite(soft_shadow(im.size, [s(cx - deck_bot_w / 2 + 30), s(pad + lh + hinge + deck_h - 30), s(cx + deck_bot_w / 2 - 30), s(pad + lh + hinge + deck_h + 30)], s(40), s(26), 210))
    d = ImageDraw.Draw(im)

    # ---- deck (a trapezoid seen in perspective) ----
    y0 = pad + lh + hinge
    y1 = y0 + deck_h
    tl, tr = (cx - deck_top_w / 2, y0), (cx + deck_top_w / 2, y0)
    bl, br = (cx - deck_bot_w / 2, y1), (cx + deck_bot_w / 2, y1)

    def P(u, v):
        xl, xr = lerp(tl[0], bl[0], v), lerp(tr[0], br[0], v)
        return (s(lerp(xl, xr, u)), s(lerp(y0, y1, v)))

    def quad(u0, v0, u1, v1):
        return [P(u0, v0), P(u1, v0), P(u1, v1), P(u0, v1)]

    deck = Image.new("RGBA", im.size, (0, 0, 0, 0))
    m = Image.new("L", im.size, 0); ImageDraw.Draw(m).polygon(quad(0, 0, 1, 1), fill=255)
    g = vgrad(im.size, (86, 88, 95, 255), (52, 54, 60, 255))
    deck.paste(g, (0, 0), m)
    im.alpha_composite(deck)
    d = ImageDraw.Draw(im)
    # front lip: a lighter band with rounded ends
    lip = 16
    d.rounded_rectangle([s(bl[0] + 2), s(y1 - 2), s(br[0] - 2), s(y1 + lip)], radius=s(lip), fill=(70, 72, 78, 255))
    d.line([s(bl[0] + 16), s(y1), s(br[0] - 16), s(y1)], fill=(150, 152, 160, 255), width=s(1.5))
    d.rounded_rectangle([s(cx - 80), s(y1 + 2), s(cx + 80), s(y1 + 9)], radius=s(4), fill=(46, 47, 52, 255))   # thumb notch

    # keyboard well and keys
    kv0, kv1, ku0, ku1 = 0.07, 0.50, 0.095, 0.905
    d.polygon(quad(ku0 - 0.008, kv0 - 0.012, ku1 + 0.008, kv1 + 0.014), fill=(36, 37, 41, 255))
    rows = [
        (0.55, [("esc", 1)] + [("", 1)] * 12 + [("del", 1)]),
        (1, [("`", 1)] + [(c, 1) for c in "1234567890"] + [("-", 1), ("=", 1), ("backspace", 2)]),
        (1, [("tab", 1.5)] + [(c, 1) for c in "QWERTYUIOP"] + [("[", 1), ("]", 1), ("\\", 1.5)]),
        (1, [("caps", 1.8)] + [(c, 1) for c in "ASDFGHJKL"] + [(";", 1), ("'", 1), ("enter", 2.2)]),
        (1, [("shift", 2.35)] + [(c, 1) for c in "ZXCVBNM"] + [(",", 1), (".", 1), ("/", 1), ("shift", 2.65)]),
        (1, [("ctrl", 1.3), ("fn", 1), ("", 1), ("alt", 1.3), ("", 5.6), ("alt", 1.3), ("ctrl", 1.3), ("‹", 1), ("›", 1.2)]),
    ]
    total_h = sum(r[0] for r in rows)
    gap_v = 0.10
    v = kv0
    dv = (kv1 - kv0) / (total_h + gap_v * (len(rows) - 1))
    for hgt, keys in rows:
        units = sum(k[1] for k in keys)
        gap_u = 0.12
        du = (ku1 - ku0) / (units + gap_u * (len(keys) - 1))
        u = ku0
        for label, wdt in keys:
            q = quad(u, v, u + wdt * du, v + hgt * dv)
            d.polygon(q, fill=(24, 25, 28, 255))
            d.line([q[0], q[1]], fill=(58, 60, 66, 255), width=s(0.8))
            if label:
                fs = 8.5 if len(label) == 1 else 6.5
                f = ImageFont.truetype(SANS, s(fs * (0.75 + 0.35 * v)))
                kx, ky = (q[0][0] + q[2][0]) / 2, (q[0][1] + q[2][1]) / 2
                if len(label) > 1:
                    kx = q[0][0] + s(4); anchor = "lm"
                else:
                    anchor = "mm"
                d.text((kx, ky), label, font=f, fill=(150, 152, 160, 255), anchor=anchor)
            u += (wdt + gap_u) * du
        v += (hgt + gap_v) * dv
    # touchpad
    tq = quad(0.28, 0.585, 0.72, 0.935)
    d.polygon(tq, fill=(74, 76, 83, 255), outline=(104, 106, 114, 255))
    # speaker grilles beside the keyboard
    for side_u in ((0.03, 0.075), (0.925, 0.97)):
        for i in range(9):
            vv = kv0 + (kv1 - kv0) * (i + 0.5) / 9
            for j in range(3):
                uu = lerp(side_u[0], side_u[1], (j + 0.5) / 3)
                x, y = P(uu, vv); d.ellipse([x - s(1.1), y - s(1.1), x + s(1.1), y + s(1.1)], fill=(40, 41, 45, 255))

    # ---- hinge and lid ----
    lx, ly = cx - lw / 2, pad
    d.rectangle([s(lx + 30), s(ly + lh - 2), s(lx + lw - 30), s(ly + lh + hinge)], fill=(30, 31, 35, 255))
    lid = vgrad((s(lw), s(lh)), (70, 72, 78, 255), (48, 50, 55, 255))
    lm = Image.new("L", lid.size, 0); ImageDraw.Draw(lm).rounded_rectangle([0, 0, lid.width - 1, lid.height - 1], radius=s(22), fill=255)
    im.paste(lid, (s(lx), s(ly)), lm)
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([s(lx + 2.5), s(ly + 2.5), s(lx + lw - 2.5), s(ly + lh - 1)], radius=s(20), fill=(6, 6, 8, 255))
    cam = (s(cx), s(ly + top / 2 + 1))
    d.ellipse([cam[0] - s(3.6), cam[1] - s(3.6), cam[0] + s(3.6), cam[1] + s(3.6)], fill=(24, 26, 32, 255))
    d.ellipse([cam[0] - s(1.6), cam[1] - s(1.6), cam[0] + s(1.6), cam[1] + s(1.6)], fill=(50, 62, 92, 255))
    hole = [s(lx + side), s(ly + top), s(sw), s(sh)]
    # punch the screen hole
    a = im.getchannel("A")
    hm = Image.new("L", im.size, 0); ImageDraw.Draw(hm).rounded_rectangle([hole[0], hole[1], hole[0] + hole[2] - 1, hole[1] + hole[3] - 1], radius=s(3), fill=255)
    a.paste(0, (0, 0), hm); im.putalpha(a)
    # a faint reflection across the glass
    sheen = Image.new("RGBA", im.size, (0, 0, 0, 0))
    ImageDraw.Draw(sheen).polygon([(hole[0], hole[1]), (hole[0] + hole[2] * 0.36, hole[1]), (hole[0] + hole[2] * 0.14, hole[1] + hole[3]), (hole[0], hole[1] + hole[3])], fill=(255, 255, 255, 7))
    sm = Image.new("L", im.size, 0); sm.paste(sheen.getchannel("A"), (0, 0), hm); sheen.putalpha(sm)
    im.alpha_composite(sheen)
    return im, {"screen": hole, "radius": s(3)}


def phone(screen_h=640, ratio=(10, 16)):
    """A wide phone: screen screen_h tall at 10:16 (at 1x)."""
    s = lambda v: int(round(v * K))
    sh = screen_h; sw = sh * ratio[0] // ratio[1]
    bez = 10
    pw, ph = sw + bez * 2, sh + bez * 2
    pad = 60
    im = Image.new("RGBA", (s(pw + pad * 2), s(ph + pad * 2)), (0, 0, 0, 0))
    x, y = pad, pad
    im.alpha_composite(soft_shadow(im.size, [s(x + 10), s(y + 26), s(x + pw + 8), s(y + ph + 14)], s(56), s(30), 210))
    d = ImageDraw.Draw(im)
    # buttons on the right edge
    d.rounded_rectangle([s(x + pw - 2), s(y + ph * 0.20), s(x + pw + 3.5), s(y + ph * 0.27)], radius=s(2), fill=(78, 80, 88, 255))
    d.rounded_rectangle([s(x + pw - 2), s(y + ph * 0.31), s(x + pw + 3.5), s(y + ph * 0.43)], radius=s(2), fill=(78, 80, 88, 255))
    rim = vgrad((s(pw), s(ph)), (150, 152, 160, 255), (74, 76, 84, 255))
    rm = Image.new("L", rim.size, 0); ImageDraw.Draw(rm).rounded_rectangle([0, 0, rim.width - 1, rim.height - 1], radius=s(52), fill=255)
    im.paste(rim, (s(x), s(y)), rm)
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([s(x + 2.6), s(y + 2.6), s(x + pw - 2.6), s(y + ph - 2.6)], radius=s(49.5), fill=(6, 6, 8, 255))
    hole = [s(x + bez), s(y + bez), s(sw), s(sh)]
    a = im.getchannel("A")
    hm = Image.new("L", im.size, 0); ImageDraw.Draw(hm).rounded_rectangle([hole[0], hole[1], hole[0] + hole[2] - 1, hole[1] + hole[3] - 1], radius=s(42), fill=255)
    a.paste(0, (0, 0), hm); im.putalpha(a)
    d = ImageDraw.Draw(im)
    cx, cy, r = s(x + pw / 2), s(y + bez + 18), s(8)
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(4, 4, 6, 255))
    d.ellipse([cx - s(3), cy - s(3), cx + s(1), cy + s(1)], fill=(40, 48, 70, 255))
    sheen = Image.new("RGBA", im.size, (0, 0, 0, 0))
    ImageDraw.Draw(sheen).polygon([(hole[0] + hole[2] * 0.55, hole[1]), (hole[0] + hole[2], hole[1]), (hole[0] + hole[2], hole[1] + hole[3] * 0.32)], fill=(255, 255, 255, 5))
    sm = Image.new("L", im.size, 0); sm.paste(sheen.getchannel("A"), (0, 0), hm); sheen.putalpha(sm)
    im.alpha_composite(sheen)
    return im, {"screen": hole, "radius": s(42)}


def main():
    os.makedirs(OUT, exist_ok=True)
    meta = {}
    for name, fn in (("laptop", laptop), ("phone", phone)):
        im, m = fn()
        im.save(f"{OUT}/{name}.png", optimize=True)
        m["size"] = list(im.size)
        meta[name] = m
        print(name, im.size)
    with open(f"{OUT}/frames.json", "w") as f:
        json.dump(meta, f, indent=1)


if __name__ == "__main__":
    main()
