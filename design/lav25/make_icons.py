"""The LAV-25's two cannon icons for the weapon list: the BMP-2's "30 AP" and "30 HE" icons (bullets and pixel lettering) with
the "30" redrawn as "25". The 2 is the one in the 20 mm icon's lettering; the 5 is drawn here in the strokes of the 3 and 0.
python -I design/lav25/make_icons.py"""
import pathlib

import numpy as np
from PIL import Image

ICONS = pathlib.Path(__file__).resolve().parents[2] / "src/main/resources/assets/jeg/textures/overlay/vehicle/weapon/icons"
FIVE = [
    ".#########",
    ".#########",
    ".####.....",
    ".####.....",
    ".#######..",
    ".#########",
    ".......###",
    "........##",
    "........##",
    "........##",
    "..#.....##",
    ".####..###",
    ".#########",
    "..#######.",
]
TEXT_X, TEXT_Y0, TEXT_Y1 = 126, 46, 59  # the "30" is x 128..148, its rows 47..59 (the 2 below is a row taller)


def paste(img, glyph_rows, x, y):
    for dy, row in enumerate(glyph_rows):
        for dx, ch in enumerate(row):
            if ch == "#":
                img.putpixel((x + dx, y + dy), (255, 255, 255, 255))


def main():
    two = np.asarray(Image.open(ICONS / "cannon_20mm.png").convert("RGBA"))[46:60, 127:137, 3] > 0
    two_rows = ["".join("#" if v else "." for v in row) for row in two]
    for kind in ("ap", "he"):
        img = Image.open(ICONS / f"cannon_30mm_{kind}.png").convert("RGBA")
        for x in range(TEXT_X, 150):
            for y in range(TEXT_Y0, TEXT_Y1 + 1):
                img.putpixel((x, y), (0, 0, 0, 0))
        paste(img, two_rows, 128, 46)
        paste(img, FIVE, 139, 46)
        img.save(ICONS / f"cannon_25mm_{kind}.png", optimize=True)
        print("wrote", f"cannon_25mm_{kind}.png")


if __name__ == "__main__":
    main()
