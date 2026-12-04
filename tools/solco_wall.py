#!/usr/bin/env python3
"""Emulator showcase only: turns Solco's picture of Orbita in the system picker (solco-wall.png) into a clean
main-screen wallpaper (wall.png), since the live picker cannot be driven reliably on the emulator."""
# Orbita's rings share one centre, so a pixel hidden by the picker's bar or panel is refilled from the same
# radius at a turned angle: the curves carry on and the random grain hides the join. Full size, no zoom.
import numpy as np
from PIL import Image
im = np.asarray(Image.open('solco-wall.png').convert('RGB'))
h, w, _ = im.shape
cx, cy = w / 2, h * 0.4975                      # the rings' centre
top, bottom = round(h * 0.085), round(h * 0.81) # below the picker's bar, above its panel
ys, xs = np.mgrid[0:h, 0:w]
bad = (ys < top) | (ys >= bottom)
out = im.copy()
todo = bad.copy()
for turn in (np.pi / 2, -np.pi / 2, np.pi, np.pi / 3, -np.pi / 3, 2 * np.pi / 3, -2 * np.pi / 3, np.pi / 6, -np.pi / 6):
    dx, dy = xs - cx, ys - cy
    sx = np.rint(cx + dx * np.cos(turn) - dy * np.sin(turn)).astype(int)
    sy = np.rint(cy + dx * np.sin(turn) + dy * np.cos(turn)).astype(int)
    ok = todo & (sx >= 0) & (sx < w) & (sy >= top) & (sy < bottom)
    out[ok] = im[sy[ok], sx[ok]]
    todo &= ~ok
out[todo] = im[h // 2, 4]                       # anything left (far corners): the plain ground
Image.fromarray(out).save('wall.png')
print('left over', int(todo.sum()))
# The far corners have no source at their radius: zoom in a little so they fall off the screen
z = 1.12
big = Image.open('wall.png').resize((round(w * z), round(h * z)), Image.LANCZOS)
x, y = (big.width - w) // 2, (big.height - h) // 2
big.crop((x, y, x + w, y + h)).save('wall.png')
