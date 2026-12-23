"""Builds the launcher icons and the in-app logo from YOUR Forthing logo uploaded in tools/."""
import glob, os, sys
from PIL import Image, ImageDraw

RES = "forthing-app/src/main/res"
cands = [p for p in glob.glob("tools/*") if p.lower().endswith((".png", ".jpg", ".jpeg", ".webp")) and "logo" in p.lower()]
if not cands:
    print("::warning::No logo found in tools/ (expected e.g. 'tools/forthing logo.jpeg') - built-in shield kept")
    sys.exit(0)
src = sorted(cands, key=lambda p: ("forthing" not in p.lower(), p))[0]
print("Using logo:", src)

img = Image.open(src).convert("RGB")
w, h = img.size
for corner in [(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1)]:
    r, g, b = img.getpixel(corner)
    if r > 200 and g > 200 and b > 200:
        ImageDraw.floodfill(img, corner, (255, 0, 255), thresh=38)
rgba = img.convert("RGBA")
px = rgba.load()
for y in range(h):
    for x in range(w):
        r, g, b, a = px[x, y]
        if r == 255 and g == 0 and b == 255:
            px[x, y] = (0, 0, 0, 0)
logo = rgba.crop(rgba.getbbox() or (0, 0, w, h))

def fit(im, size):
    im = im.copy()
    im.thumbnail((size, size), Image.LANCZOS)
    return im

os.makedirs(f"{RES}/drawable-nodpi", exist_ok=True)
canvas = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
l = fit(logo, 500)
canvas.paste(l, ((512 - l.width) // 2, (512 - l.height) // 2), l)
canvas.save(f"{RES}/drawable-nodpi/forthing_logo.png")

for folder, size in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    d = f"{RES}/mipmap-{folder}"
    os.makedirs(d, exist_ok=True)
    S = size * 4
    for name, round_ in (("ic_launcher", False), ("ic_launcher_round", True)):
        base = Image.new("RGBA", (S, S), (0, 0, 0, 0))
        dr = ImageDraw.Draw(base)
        if round_:
            dr.ellipse((0, 0, S - 1, S - 1), fill=(10, 10, 12, 255), outline=(225, 6, 0, 255), width=S // 40)
        else:
            dr.rounded_rectangle((0, 0, S - 1, S - 1), radius=S // 5, fill=(10, 10, 12, 255), outline=(225, 6, 0, 255), width=S // 40)
        l = fit(logo, int(S * (0.68 if round_ else 0.76)))
        base.paste(l, ((S - l.width) // 2, (S - l.height) // 2), l)
        base.resize((size, size), Image.LANCZOS).save(f"{d}/{name}.png")
print("Forthing logo restored for launcher icon, header, splash and settings")
