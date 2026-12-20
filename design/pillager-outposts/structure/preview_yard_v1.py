"""Offline previews of yard_v1: a top-down plan and a south elevation, coloured by block family.

Run: python -I design/pillager-outposts/structure/preview_yard_v1.py  (needs Pillow)
Writes <template>_plan.png, <template>_south.png and <template>_east.png beside this script for yard_v1 and the
four Field Camp starts.
"""
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import nbt  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
TEMPLATE = os.path.join(ROOT, 'src', 'main', 'resources', 'resourcepacks', 'outposts', 'data', 'jeg', 'structure',
                        'outpost', 'yard_v1.nbt')
COLOURS = [   # first substring match wins, so specific names come before families
    ('orange_concrete', (232, 104, 25)), ('sea_lantern', (190, 250, 255)), ('ladder', (148, 107, 62)),
    ('mud_brick', (137, 103, 79)), ('black_wool', (22, 22, 26)), ('black_carpet', (22, 22, 26)), ('heavy_core', (80, 80, 85)),
    ('smoker', (90, 90, 90)),
    ('froglight', (250, 230, 160)), ('redstone_lamp', (200, 60, 40)), ('banner', (40, 170, 170)), ('chest', (255, 200, 0)),
    ('lantern', (255, 220, 120)), ('torch', (255, 210, 90)), ('end_rod', (240, 240, 230)), ('bell', (230, 190, 40)),
    ('green_terracotta', (76, 83, 42)), ('light_gray_terracotta', (135, 107, 98)), ('brown_terracotta', (77, 51, 35)),
    ('terracotta', (152, 94, 67)), ('green_concrete', (73, 91, 36)), ('green', (84, 109, 27)), ('brown', (110, 75, 45)),
    ('light_gray_concrete', (140, 140, 132)), ('gray_concrete', (60, 63, 67)), ('white_concrete', (215, 220, 220)),
    ('yellow_concrete', (241, 175, 21)), ('black_concrete', (12, 12, 16)), ('gray_wool', (63, 68, 72)),
    ('cyan_stained_glass', (76, 127, 153)), ('glass', (150, 175, 190)), ('deepslate', (62, 62, 66)),
    ('blackstone', (45, 40, 48)), ('smooth_stone', (165, 165, 165)), ('iron', (170, 170, 170)),
    ('lightning_rod', (200, 120, 80)), ('daylight_detector', (120, 110, 95)), ('spruce', (115, 85, 49)),
    ('dark_oak', (70, 48, 30)), ('tuff', (108, 109, 102)), ('coarse_dirt', (119, 85, 59)), ('packed_mud', (142, 106, 79)),
    ('dirt_path', (150, 122, 70)), ('dirt', (120, 85, 60)), ('andesite', (136, 136, 136)), ('stone_brick', (122, 122, 122)),
    ('cobble', (115, 115, 115)), ('stone', (125, 125, 125)), ('grass', (95, 150, 60)), ('azalea', (100, 130, 50)),
    ('barrel', (134, 100, 58)), ('hay', (200, 170, 50)), ('coal', (25, 25, 25)), ('log', (90, 65, 40)),
    ('cartography', (120, 95, 70)), ('note_block', (100, 65, 45)), ('wall', (100, 100, 100)),
]


def colour(name):
    for key, c in COLOURS:
        if key in name:
            return c
    return (200, 0, 200)


def render(name):
    root = nbt.read(os.path.join(os.path.dirname(TEMPLATE), name + '.nbt'))
    sx, sy, sz = root['size']
    palette = root['palette']
    solid = {}
    for b in root['blocks']:
        n = palette[b['state']]['Name']
        if n != 'minecraft:air':
            solid[tuple(b['pos'])] = n
    scale = 12
    plan = Image.new('RGB', (sx * scale, sz * scale))
    for x in range(sx):
        for z in range(sz):
            for y in range(sy - 1, -1, -1):
                if (x, y, z) in solid:
                    r, g, b = colour(solid[(x, y, z)])
                    shade = 0.6 + 0.4 * y / sy
                    for i in range(scale):
                        for j in range(scale):
                            plan.putpixel((x * scale + i, z * scale + j), (int(r * shade), int(g * shade), int(b * shade)))
                    break
    plan.save(os.path.join(HERE, name + '_plan.png'))
    south = Image.new('RGB', (sx * scale, sy * scale), (180, 205, 235))
    for x in range(sx):
        for y in range(sy):
            for z in range(sz - 1, -1, -1):
                if (x, y, z) in solid:
                    r, g, b = colour(solid[(x, y, z)])
                    shade = 0.55 + 0.45 * z / sz
                    for i in range(scale):
                        for j in range(scale):
                            south.putpixel((x * scale + i, (sy - 1 - y) * scale + j), (int(r * shade), int(g * shade), int(b * shade)))
                    break
    south.save(os.path.join(HERE, name + '_south.png'))
    east = Image.new('RGB', (sz * scale, sy * scale), (180, 205, 235))
    for z in range(sz):
        for y in range(sy):
            for x in range(sx - 1, -1, -1):
                if (x, y, z) in solid:
                    r, g, b = colour(solid[(x, y, z)])
                    shade = 0.55 + 0.45 * x / sx
                    for i in range(scale):
                        for j in range(scale):
                            east.putpixel(((sz - 1 - z) * scale + i, (sy - 1 - y) * scale + j),
                                          (int(r * shade), int(g * shade), int(b * shade)))
                    break
    east.save(os.path.join(HERE, name + '_east.png'))
    print(f'wrote {name}_plan.png, {name}_south.png and {name}_east.png')


def main():
    for name in ('yard_v1', 'yard_field', 'yard_depot', 'yard_highland', 'yard_airfield'):
        if name != 'yard_v1' or '--templates-only' not in sys.argv:
            render(name)


if __name__ == '__main__':
    main()
