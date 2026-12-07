"""The LAV-AD's two weapon-list icons: the GAU-8's rotary-cannon icon lettered "25MM" (the GAU-12/U), and the Igla's
missile icon lettered "FIM-92" (the Stinger). The lettering is Inter SemiBold (design/hud), at the old lettering's place and
cap height (13 px).
python -I design/lavad/make_icons.py"""
import pathlib

from PIL import Image, ImageDraw, ImageFont

ROOT = pathlib.Path(__file__).resolve().parents[2]
ICONS = ROOT / "src/main/resources/assets/jeg/textures/overlay/vehicle/weapon/icons"
FONT = ImageFont.truetype(str(ROOT / "design/hud/Inter-SemiBold.ttf"), 18)
TEXT_X, TEXT_TOP = 128, 46  # where the old lettering starts; its rows are 46..59


def relabel(source, target, text, clear_from_row):
    img = Image.open(ICONS / source).convert("RGBA")
    px = img.load()
    for x in range(120, img.width):
        for y in range(clear_from_row, img.height):
            px[x, y] = (0, 0, 0, 0)
    draw = ImageDraw.Draw(img)
    left, top, _, _ = draw.textbbox((0, 0), text, font=FONT)
    draw.text((TEXT_X - left, TEXT_TOP - top), text, font=FONT, fill=(255, 255, 255, 255))
    img.save(ICONS / target, optimize=True)
    print("wrote", target)


def main():
    relabel("cannon_30mm.png", "cannon_25mm_gau12.png", "25MM", 45)
    # The missile's fins reach row 46: clear the lettering from row 47 down, then letter from row 47.
    global TEXT_TOP
    TEXT_TOP = 47
    relabel("ru_9m336.png", "fim_92.png", "FIM-92", 47)


if __name__ == "__main__":
    main()
