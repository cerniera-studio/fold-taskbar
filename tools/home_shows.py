"""Whether the screen shows the home wallpaper: SCREEN WALLPAPER (24 Dec 2026, for .github/launch.sh).

Both shrunk to a few pixels, so grain, icons and the bar don't count, only the large light and dark."""
import sys
from PIL import Image

def small(f):
    im = Image.open(f).convert("L"); w, h = im.size
    # The middle of the screen, clear of the status bar, the date and the icons along the foot
    return im.crop((w // 10, h // 4, w * 9 // 10, h * 3 // 4)).resize((16, 10), Image.BOX)

try:
    a, b = small(sys.argv[1]), small(sys.argv[2])
except Exception as e:
    print("home: unreadable", e); sys.exit(1)
pa, pb = list(a.tobytes()), list(b.tobytes())
ma, mb = sum(pa) / len(pa), sum(pb) / len(pb)
va = sum((x - ma) ** 2 for x in pa) ** .5; vb = sum((y - mb) ** 2 for y in pb) ** .5
like = sum((x - ma) * (y - mb) for x, y in zip(pa, pb)) / (va * vb) if va > 1 and vb > 1 else 0
print(f"home: alike {like:.2f}")
sys.exit(0 if like > .8 else 1)
