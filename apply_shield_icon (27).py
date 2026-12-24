from pathlib import Path
from PIL import Image
import xml.etree.ElementTree as ET
root=Path('forthing-app/src/main/res')
source=Path('tools/forthing_shield_transparent.png')
assert source.is_file(), 'Missing transparent shield'
im=Image.open(source).convert('RGBA')
# Reduce shield size to leave more launcher safe-area padding.
canvas=Image.new('RGBA', im.size, (0,0,0,0))
small=im.resize((int(im.width*0.82), int(im.height*0.82)), Image.Resampling.LANCZOS)
canvas.alpha_composite(small, ((im.width-small.width)//2, (im.height-small.height)//2))
im=canvas
assert im.getpixel((0,0))[3] == 0, 'Shield background is not transparent'
for folder,size in [('mipmap-mdpi',48),('mipmap-hdpi',72),('mipmap-xhdpi',96),('mipmap-xxhdpi',144),('mipmap-xxxhdpi',192)]:
    p=root/folder; p.mkdir(parents=True,exist_ok=True)
    for name in ('ic_launcher.png','ic_launcher_round.png'):
        im.resize((size,size),Image.Resampling.LANCZOS).save(p/name)
# Adaptive icon foreground, transparent outside shield.
p=root/'drawable-nodpi'; p.mkdir(parents=True,exist_ok=True)
im.save(p/'forthing_shield_foreground.png')
for d in ('mipmap-anydpi-v26',):
    p=root/d; p.mkdir(parents=True,exist_ok=True)
    for name in ('ic_launcher.xml','ic_launcher_round.xml'):
        (p/name).write_text("""<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@android:color/transparent" />
    <foreground android:drawable="@drawable/forthing_shield_foreground" />
</adaptive-icon>
""")
print('Transparent shield icon resources installed')
