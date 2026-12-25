#!/usr/bin/env python3
"""Generate launcher icons: gold gong (concentric rings + center boss)
on a dark background. Our own drawing, not copied from any app."""
import os

from PIL import Image, ImageDraw

SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
BG = (24, 22, 32, 255)        # dark indigo-charcoal
GOLD = (212, 175, 55, 255)
GOLD_DARK = (150, 118, 32, 255)
GOLD_LIGHT = (240, 214, 130, 255)


def draw_master(size=1024):
    img = Image.new("RGBA", (size, size), BG)
    d = ImageDraw.Draw(img)
    c = size / 2
    # Gong disc
    r = size * 0.40
    d.ellipse([c - r, c - r, c + r, c + r], fill=GOLD_DARK)
    r2 = size * 0.375
    d.ellipse([c - r2, c - r2, c + r2, c + r2], fill=GOLD)
    # Concentric rings
    for frac, width in [(0.30, 0.012), (0.235, 0.010), (0.175, 0.010)]:
        rr = size * frac
        w = max(2, int(size * width))
        d.ellipse([c - rr, c - rr, c + rr, c + rr], outline=GOLD_DARK, width=w)
    # Center boss (raised knob) with highlight
    rb = size * 0.105
    d.ellipse([c - rb, c - rb, c + rb, c + rb], fill=GOLD_DARK)
    rb2 = size * 0.088
    d.ellipse([c - rb2, c - rb2, c + rb2, c + rb2], fill=GOLD_LIGHT)
    rh = size * 0.035
    hx, hy = c - size * 0.03, c - size * 0.03
    d.ellipse([hx - rh, hy - rh, hx + rh, hy + rh], fill=(255, 246, 214, 255))
    return img


def main():
    base = os.path.join(os.path.dirname(__file__), "..", "res")
    master = draw_master()
    for density, px in SIZES.items():
        out_dir = os.path.join(base, f"mipmap-{density}")
        os.makedirs(out_dir, exist_ok=True)
        out = os.path.join(out_dir, "ic_launcher.png")
        master.resize((px, px), Image.LANCZOS).save(out)
        print(f"wrote {out} ({px}x{px})")


if __name__ == "__main__":
    main()
