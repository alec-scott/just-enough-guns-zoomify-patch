"""Regional NBT QA and comparison plates. Uses the shipped client blockstate models."""
import json
from math import tan, radians
from functools import lru_cache
from io import BytesIO

from PIL import Image, ImageDraw, ImageFont
import build_decor as decor
import verify_yard_v1 as v

SCENES = []
AIR = 'minecraft:air'


def clear_decks(w):
    for center in (14, 33):
        for x in range(center-2, center+3):
            for z in range(37, 41):
                assert w[x, 8, z]['Name'] != AIR
                assert all(w[x, y, z]['Name'] == AIR for y in range(9, 17))
    for mx, ladder, landing in ((7, 2, 3), (40, 45, 44)):
        assert all(w[ladder, y, 39]['Name'] == 'minecraft:ladder' for y in range(1, 9))
        assert all(w[ladder, y, 38]['Name'] == AIR for y in (1, 2))
        assert all(w[ladder, y, 39]['Name'] == AIR for y in (9, 10))
        for x in range(48):
            for z in range(37, 48):
                pad = max(abs(x-mx), abs(z-41)) <= 3 or (x == landing and z == 39)
                if pad:
                    assert w[x, 8, z]['Name'] != AIR
                if pad or abs(x-mx) <= (z-41)*tan(radians(70)):
                    for y in range(9, 25):
                        assert w.get((x, y, z), {'Name': AIR})['Name'] == AIR, (x, y, z)


def validate(name, path, layout, source, jar):
    root, world, chests, _ = v.load(path)
    assert root['size'] == layout['size'] and not root['entities']
    assert len(world) == len(root['blocks'])
    assert all(all(0 <= a < b for a, b in zip(p, root['size'])) for p in world)
    v.validate_states(name, [v.rot_state(s, t) for s in root['palette'] for t in range(4)], jar)
    if source is None:
        assert all(world[x, 11, z]['Name'] == AIR for x in range(11) for z in range(9, 21))
        assert all(world[x, 10, z]['Name'] != AIR for x in range(11) for z in range(13, 21))
        for side in (1, 9):
            for x in range(1, 10):
                for y in (5, 6):
                    assert world[x, y, 5]['Name'] == AIR
            for z in range(6, 14):
                h = min(10, z-2)
                assert world[side, h, z]['Name'] != AIR
                if 7 <= z <= 12:
                    assert world[side, h, z]['Properties']['facing'] == 'south'
                for y in range(h+1, min(h+4, 12)):
                    assert world[side, y, z]['Name'] == AIR
        assert all(world[5, y, z]['Name'] == AIR for y in (5, 6) for z in range(6))
    else:
        assert len(chests) == 1
        w = v.core_frame(world) if name == 'airfield' else world
        if name == 'airfield':
            v.check_airfield(w, json.loads(json.dumps(layout)), jar)
        clear_decks(w)
        for region in decor.REGIONS:
            cells, _, _ = decor.build_combo(region, source, w, v.failures)
            for p, _, _, _ in cells:
                assert w[p]['Name'] == AIR, (name, region, p)
                assert p[1] < 9
        for turn in range(4):
            v.check_world(name, v.rotate(w, turn), 25, turn, True, [])
    if v.failures:
        raise AssertionError(v.failures[:10])
    SCENES.append((name, {p: s['Name'][10:] for p, s in world.items() if s['Name'] != AIR}, root['size'][0]))


def finish(folder, jar):
    @lru_cache(None)
    def color(block):
        for suffix in ('', '_side', '_top'):
            file = 'assets/minecraft/textures/block/'+block+suffix+'.png'
            try:
                with Image.open(BytesIO(jar.read(file))) as tex:
                    return tex.convert('RGB').resize((1, 1)).getpixel((0, 0))
            except KeyError:
                pass
        if 'spruce' in block or 'oak' in block:
            return color('spruce_planks')
        if 'deepslate' in block:
            return color('deepslate_tiles')
        return (104, 104, 100)

    for page in range(2):
        plate = Image.new('RGB', (1680, 1370), '#17212c')
        draw = ImageDraw.Draw(plate)
        for i, (name, scene, size) in enumerate(SCENES[page*4:page*4+4]):
            left, top = i%2*840, i//2*685
            scale = min(18, 395/size)
            def project(x, y, z):
                return (round(left+420+(x-z)*scale),
                        round(top+240+(x+z-size)*scale*.50+(size*.5-y)*scale*1.03))
            for x, y, z in sorted(scene, key=lambda p: (sum(p), p)):
                rgb = color(scene[x, y, z])
                for d, corners, shade in (
                    ((0, 0, 1), ((0,0,1),(1,0,1),(1,1,1),(0,1,1)), .91),
                    ((1, 0, 0), ((1,0,0),(1,0,1),(1,1,1),(1,1,0)), .68),
                    ((0, 1, 0), ((0,1,0),(1,1,0),(1,1,1),(0,1,1)), 1.16)):
                    if (x+d[0], y+d[1], z+d[2]) not in scene:
                        draw.polygon([project(x+a, y+b, z+c) for a,b,c in corners],
                                     tuple(min(255, int(c*shade)) for c in rgb))
            draw.text((left+36, top+30), name.upper(), fill='#eedab5', font=ImageFont.truetype('arialbd.ttf', 24))
        plate.save(folder / f'plate-{page+1}.png')
        plate.resize((840, 685)).save(folder / f'small-{page+1}.png')
