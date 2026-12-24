"""V9 launcher icon: the Forthing shield, smaller and centred inside Android's safe zone."""
from pathlib import Path
from PIL import Image, ImageDraw
root = Path('forthing-app/src/main/res')
src = Image.open('tools/forthing_shield_transparent.png').convert('RGBA')
src = src.crop(src.getbbox() or (0, 0, src.width, src.height))

def placed(canvas_px, frac, bg=None, round_=False):
    S = canvas_px * 4
    base = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    if bg:
        d = ImageDraw.Draw(base)
        if round_:
            d.ellipse((0, 0, S - 1, S - 1), fill=bg)
        else:
            d.rounded_rectangle((0, 0, S - 1, S - 1), radius=S // 5, fill=bg)
    im = src.copy(); im.thumbnail((int(S * frac), int(S * frac)), Image.LANCZOS)
    base.paste(im, ((S - im.width) // 2, (S - im.height) // 2), im)
    return base.resize((canvas_px, canvas_px), Image.LANCZOS)

BG = (12, 12, 15, 255)
for folder, size in [('mipmap-mdpi', 48), ('mipmap-hdpi', 72), ('mipmap-xhdpi', 96), ('mipmap-xxhdpi', 144), ('mipmap-xxxhdpi', 192)]:
    p = root / folder; p.mkdir(parents=True, exist_ok=True)
    placed(size, 0.62, BG).save(p / 'ic_launcher.png')
    placed(size, 0.56, BG, round_=True).save(p / 'ic_launcher_round.png')
p = root / 'drawable-nodpi'; p.mkdir(parents=True, exist_ok=True)
# Adaptive foreground is 108dp; the visible safe zone is the central 66dp. 0.50 keeps the whole shield well inside it.
placed(432, 0.50).save(p / 'forthing_shield_foreground.png')
(root / 'values' / 'ic_launcher_background.xml').write_text(
    '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">#0C0C0F</color>\n</resources>\n')
d = root / 'mipmap-anydpi-v26'; d.mkdir(parents=True, exist_ok=True)
for name in ('ic_launcher.xml', 'ic_launcher_round.xml'):
    (d / name).write_text('''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/forthing_shield_foreground" />
</adaptive-icon>
''')
print('V9 shield launcher icon installed (smaller, centred)')
