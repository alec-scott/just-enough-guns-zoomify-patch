"""Run with Python + Pillow. Default verifies shipped textures; --write regenerates."""
from hashlib import sha256
from pathlib import Path
from random import Random
import sys

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[3]
ASSETS = ROOT / 'src/main/resources/assets/jeg/textures/entity/outpost/uniform'
REVIEW = ROOT / 'build/pillager-uniforms'
FAMILIES = 'field depot highland airfield polar kasbah stockade cliff'.split()
PALETTES = {
    'snow': 'dce6e6 a2b7c7 fffcf1',
    'desert': 'd3af76 97704d f6dc9f',
    'badlands': 'b16944 683e35 e6ab68',
    'savanna': 'bda454 78723a e8c781',
    'taiga': '52746a 283e40 92a899',
    'cherry': '9c787c 584455 d8a79b',
    'meadow': '90a260 536845 d2cd84',
    'mountain': '8395a9 455065 c3ccd0',
    'forest': '69784a 343f2f a0a466',
    'jungle': '447343 1e4131 94b654',
    'plains': 'a4976c 62673e d6c08a',
    'other': '707e85 394953 a8b6b1',
}
INK, BOOT, BRASS, STEEL, WOOL = '#1c2026', '#392e2b', '#e0ab55', '#bac8c9', '#fff0cd'
ORANGE, RED, WEB = '#f57629', '#a33329', '#735131'


def tone(color, delta):
    return '#' + ''.join(f'{max(0, min(255, int(color[i:i+2], 16)+delta)):02x}' for i in (1, 3, 5))


def blank():
    return Image.new('RGBA', (128, 128))


def garment(kind, region):
    atlas = blank()
    rng = Random(kind + region)
    base, dark, light = ['#' + c for c in PALETTES[region].split()]
    k = FAMILIES.index(kind)
    belt = [BOOT, INK, BOOT, '#32393a', '#415164', WEB, '#492f24', INK][k]
    trim = [dark, BRASS, RED, STEEL, WOOL, '#932e23', WEB, ORANGE][k]

    def panel(part, w, h, face):
        im = Image.new('RGBA', (w, h))
        pen = ImageDraw.Draw(im)
        line = pen.line

        def box(x, y, width, height, color):
            pen.rectangle((x, y, x+width-1, y+height-1), color)

        def pouch(x, y, width, height, color):
            box(x, y, width, height, INK)
            box(x, y, width-1, height-1, color)
            box(x, y, width-1, 2, tone(color, 28))
            box(x+width//2-1, y+1, 1, 1, BRASS)

        def strap(x, y, end, low, color, width=3):
            line((x, y, end, low), INK, width+2)
            line((x, y, end, low), color, width)
            line((x, y, end, low), tone(color, 24))

        front = face == 1
        back = face == 3
        main = front or back
        cloth = base
        if part == 'leg':
            cloth = tone(base, -24) if k in (0, 3, 4, 7) else dark
        elif k == 2 and part != 'arm':
            cloth = tone(base, -56)
        elif k == 4:
            cloth = tone(base, 28)
        elif k == 6 and part != 'arm':
            cloth = dark
        box(0, 0, w, h, cloth)
        if k in (0, 4, 6):
            for _ in range(w*h//(14 if k == 0 else 34)):
                x, y = rng.randrange(-2, w), rng.randrange(h)
                c = rng.choice([dark, light, tone(base, -26)])
                box(x, y, 4, 2, c)
                box(x+2, y-1, 3, 2, c)
        if part == 'arm':
            box(0, 0, w, 2, trim)
            if k == 1:
                box(0, 4, w, 4, '#283748')
                box(0, 5, w, 1, WOOL)
            if k == 2:
                box(0, 10, w, 5, dark)
            if k == 3 and face == 0:
                pouch(1, 9, 6, 6, dark)
            if k == 4:
                for y in (6, 11, 16):
                    box(0, y, w, 1, tone(cloth, -35))
            if k == 5:
                for y in (10, 13, 16):
                    line((0, y, 7, y-2), light, 2)
            if k == 6:
                box(0, 10, w, 4, WEB)
                box(0, 10, w, 1, BRASS)
            if k == 7:
                box(0, 0, w, 10, ORANGE)
                box(0, 10, w, 2, WOOL)
            box(0, 16, w, 4, belt)
            box(0, 17, w, 2, trim)
        elif part == 'leg':
            top = [15, 17, 12, 16, 13, 16, 14, 15][k]
            leather = [BOOT, INK, '#462c26', INK, '#394859', WEB, BOOT, '#303338'][k]
            box(0, top, w, 24-top, leather)
            box(0, top, w, 2, trim)
            if front:
                for y in range(top+3, 21, 2):
                    box(2, y, 4, 1, tone(leather, 43))
                box(0, 21, w, 2, tone(leather, 16))
            if face == 0:
                pouch(1, 5, 6, 6, dark)
            box(0, 23, w, 1, INK)
        elif part == 'coat':
            box(0, 0, w, 5, belt)
            box(0, 0, w, 1, tone(belt, 38))
            if front:
                box(6, 1, 4, 3, STEEL if k in (1, 3, 4, 7) else BRASS)
                box(7, 2, 2, 1, belt)
                for x in (0, 12):
                    pouch(x, 2, 4, 5, tone(belt, 18))
            elif back:
                pouch(4, 1, 8, 5, tone(belt, 12))
            else:
                pouch(2, 2, 8, 8, dark if k != 2 else WEB)
            if k in (2, 4, 5, 7):
                box(0, 12, w, 2, trim)
            if k == 5:
                box(0, 7, w, 3, trim)
                box(0, 8, w, 1, BRASS)
            if front:
                for x in range(16):
                    y = 16 - max(0, 6-2*abs(7.5-x))
                    box(x, int(y), 1, 6, (0, 0, 0, 0))
            elif not back:
                box(8 if face == 0 else 0, 14, 4, 2, (0, 0, 0, 0))
        elif part == 'body':
            box(0, 0, w, 2, trim)
            if main:
                box(7, 0, 2, 22, dark if front else cloth)
                if k == 0:
                    for x in (2, 11):
                        strap(x, 0, x, 19, WEB)
                    for x in (0, 5, 10):
                        pouch(x, 11, 6, 7, tone(dark, -15))
                        box(x+1, 14, 3, 1, tone(base, 20))
                elif k == 1:
                    box(0, 6, w, 18, '#304353')
                    box(0, 5, w, 2, BRASS)
                    for x in (2, 11):
                        box(x, 0, 3, 10, '#304353')
                        box(x, 7, 2, 2, STEEL)
                    pouch(3, 11, 10, 6, '#435a69')
                    if front:
                        box(10, 9, 1, 5, RED)
                elif k == 2:
                    box(0, 0, w, 4, base)
                    if front:
                        box(7, 0, 1, 18, trim)
                        for y in (5, 9, 13, 17):
                            for x in (4, 10):
                                box(x, y, 2, 2, BRASS)
                    else:
                        strap(1, 0, 14, 18, WEB)
                elif k == 3:
                    for x in (1, 14):
                        strap(x, 0, 15-x, 19, '#b49c69')
                    box(5, 7, 6, 6, INK)
                    box(6, 8, 4, 4, STEEL)
                    box(7, 9, 2, 2, INK)
                elif k == 4:
                    for y in (7, 11, 15):
                        box(0, y, w, 1, tone(cloth, -42))
                    if front:
                        box(7, 0, 2, 19, '#425162')
                        for x in (1, 10):
                            pouch(x, 12, 5, 5, base)
                    for x in range(16):
                        box(x, 0, 1, 3+int(min(x, 15-x)*0.7), WOOL)
                    if front:
                        pen.polygon([(4, 0), (11, 0), (7, 5)], dark)
                elif k == 5:
                    for y in (0, 4, 8):
                        line((0, y+5, 15, y), light, 4)
                        line((0, y+7, 15, y+2), dark)
                    strap(0, 1, 16, 16, trim, 4)
                    line((0, 1, 16, 16), BRASS)
                elif k == 6:
                    pen.polygon([(2, 0), (13, 0), (7, 11)], base)
                    strap(14, 0, 0, 17, WEB)
                    for i in range(5):
                        box(12-i*2, 3+i*2, 2, 4, BRASS)
                    pouch(9, 11, 7, 7, base)
                else:
                    box(0, 0, w, 7, ORANGE)
                    box(0, 7, w, 2, WOOL)
                    for x in (1, 14):
                        strap(x, 0, x, 20, '#35373c')
                        box(x-1, 12, 3, 3, STEEL)
                    if front:
                        box(7, 1, 2, 16, INK)
                        box(7, 9, 2, 3, BRASS)
        for y in range(h):
            for x in range(w):
                r, g, b, a = im.getpixel((x, y))
                if a:
                    shade = rng.randrange(-6, 7) - (10 if x in (0, w-1) else 0)
                    im.putpixel((x, y), tuple(max(0, min(255, c+shade)) for c in (r, g, b)) + (255,))
        return im

    for part, u, v, width, depth, height in (
        ('body', 16, 20, 8, 6, 12), ('leg', 0, 22, 4, 4, 12),
        ('arm', 40, 46, 4, 4, 10), ('coat', 0, 38, 8, 6, 8),
    ):
        x = 2*u
        y = 2*(v+depth)
        if part == 'coat':
            y += 18
        else:
            atlas.paste(base, (x+2*depth, 2*v, x+2*(depth+width), y))
            if part != 'arm':
                atlas.paste(INK, (x+2*(depth+width), 2*v, x+2*(depth+2*width), y))
        for face, size in enumerate((depth, width, depth, width)):
            piece = panel(part, 2*size, 2*height, face)
            atlas.paste(piece, (x, y))
            if part == 'arm':
                atlas.paste(piece.crop((0, 0, 8, 16)), (x+8, 52))
            x += 2*size
    atlas.paste(trim, (96, 44, 104, 52))
    return atlas


def badge(coast, unit):
    atlas = blank()
    patch = Image.new('RGBA', (8, 9), '#182838' if coast else INK)
    pen = ImageDraw.Draw(patch)
    color = ['#f2b641', '#e35941', '#62c8c0', '#bd9aed'][unit]
    pen.rectangle((0, 0, 7, 1), color)
    if coast:
        pen.line((3, 2, 3, 7), WOOL, 2)
        pen.line((1, 3, 6, 3), WOOL)
        pen.line([(1, 5), (1, 6), (3, 8), (4, 8), (6, 6), (6, 5)], WOOL)
    elif unit == 0:
        pen.polygon([(1, 7), (3, 3), (4, 3), (6, 7)], WOOL)
    elif unit == 1:
        pen.polygon([(1, 4), (4, 2), (6, 5), (3, 8)], WOOL)
        pen.rectangle((3, 4, 4, 5), INK)
    elif unit == 2:
        for x in (1, 5):
            pen.rectangle((x, 3, x+1, 7), WOOL)
    else:
        for x in (1, 6):
            pen.line((x, 3, 7-x, 7), WOOL, 2)
    for x, y in ((80, 103), (88, 55), (76, 56)):
        atlas.paste(patch, (x, y))
    atlas.paste(INK, (76, 65, 84, 68))
    for i in range(unit+1):
        atlas.paste(color, (79-unit+2*i, 65, 80-unit+2*i, 67))
    return atlas


def preview(assets):
    sheet = Image.new('RGB', (1200, 8*176), '#222931')
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.load_default(size=15)
    for i, family in enumerate(FAMILIES):
        for j, region in enumerate(('forest', 'snow', 'desert', 'mountain', 'badlands')):
            style = ('coast' if j in (1, 3) else 'inland') + f'_{i%4}'
            tex = Image.alpha_composite(assets[f'{family}/{region}'], assets[f'insignia/{style}'])
            x, y = j*240, i*176
            if (i+j)%2:
                draw.rectangle((x, y, x+239, y+175), '#29333d')
            draw.text((x+10, y+7), f'{family.upper()}   {region}   {style}', '#e3edf5', font)
            for back in (False, True):
                cx = x+54+100*back
                top = y+32

                def face(u, v, w, h, dx, dy, width, height, flip=False):
                    tile = tex.crop((2*u, 2*v, 2*(u+w), 2*(v+h)))
                    if flip:
                        tile = tile.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
                    tile = tile.resize((width, height), Image.Resampling.NEAREST)
                    sheet.paste(tile, (cx+dx, top+dy), tile)

                for side in (-1, 1):
                    mirror = (side == 1) != back
                    face(12 if back else 4, 26, 4, 12, -20 if side < 0 else 0, 60, 20, 60, mirror)
                    face(52 if back else 44, 50, 4, 10, -40 if side < 0 else 20, 0, 20, 50, mirror)
                face(36 if back else 22, 26, 8, 12, -20, 0, 40, 60)
                face(20 if back else 6, 53, 8, 8, -22, 45, 45, 42)
            side = tex.crop((80, 100, 88, 120)).resize((16, 40), Image.Resampling.NEAREST)
            sheet.paste(side, (x+209, y+32))
    sheet.save(REVIEW / 'front-back.png')


def main():
    REVIEW.mkdir(parents=True, exist_ok=True)
    assets = {f'{kind}/{region}': garment(kind, region) for kind in FAMILIES for region in PALETTES}
    for coast in (False, True):
        for n in range(4):
            assets[f'insignia/{"coast" if coast else "inland"}_{n}'] = badge(coast, n)
    assert len(assets) == len({a.tobytes() for a in assets.values()}) == 104
    mask = Image.new('L', (128, 128))
    for rect in [(22, 20, 38, 26), (16, 26, 44, 38), (4, 22, 12, 26), (0, 26, 16, 38),
                 (44, 46, 48, 50), (40, 50, 56, 60), (48, 22, 52, 26), (44, 26, 60, 34),
                 (0, 53, 28, 61)]:
        mask.paste(255, tuple(2*i for i in rect))
    manifest = []
    for name, image in sorted(assets.items()):
        alpha = image.getchannel('A')
        assert set(alpha.tobytes()) == {0, 255}
        if name.startswith('insignia/'):
            assert all(a <= b for a, b in zip(alpha.tobytes(), mask.tobytes()))
        else:
            assert all(a == b or (106 <= i//128 < 122 and i%128 < 56)
                       for i, (a, b) in enumerate(zip(alpha.tobytes(), mask.tobytes())))
            assert alpha.crop((0, 106, 56, 116)).getextrema() == (255, 255)
            for row, gaps in enumerate((((9, 11),), ((7, 13),), ((4, 16),))):
                for x in range(56):
                    if not any(a*2 <= x < b*2 for a, b in gaps):
                        assert alpha.crop((x, 116+row*2, x+1, 118+row*2)).getextrema() == (255, 255)
        path = ASSETS / (name + '.png')
        if '--write' in sys.argv:
            path.parent.mkdir(parents=True, exist_ok=True)
            image.save(path)
        with Image.open(path) as actual:
            assert actual.format == 'PNG' and actual.mode == 'RGBA' and actual.size == image.size
            assert actual.tobytes() == image.tobytes(), name
        manifest.append(f'{sha256(path.read_bytes()).hexdigest()}  {name}.png\n')
    assert len(list(ASSETS.rglob('*.png'))) == 104
    data = ''.join(manifest).encode()
    (REVIEW / 'sha256.txt').write_bytes(data)
    preview(assets)
    print('104 verified, SHA256 of manifest', sha256(data).hexdigest())


if __name__ == '__main__':
    main()
