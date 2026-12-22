"""Build and audit the rigid cliff outpost. Run with python -B cliff.py."""
import json
import math
from collections import deque
from pathlib import Path

import nbt

ROOT = Path(__file__).resolve().parents[3]
TARGET = ROOT / 'src/main/resources/resourcepacks/outposts/data/jeg/structure/outpost/v2/cliff/yard_cliff.nbt'
QA = ROOT / 'build/qa-regional-cliff'
AIR, WALL, RIB = 'air', 'polished_andesite', 'deepslate_bricks'
DECK, DARK, LIGHT = 'gray_concrete', 'polished_deepslate', 'sea_lantern'
WHITE, AMBER, RED = 'white_concrete', 'yellow_concrete', 'red_concrete'
SHAFTS = [(6, 12, 31, 26), (65, 4, 87, 30)]
cells = {}


def put(x, y, z, name, tag=None, **props):
    cells[x, y, z] = name, props, tag


def box(x, y, z, u, v, w, name, **props):
    assert 0 <= x <= u < 96 and 0 <= y <= v < 56 and 0 <= z <= w < 72
    block = name, props, None
    for j in range(y, v + 1):
        for k in range(z, w + 1):
            for i in range(x, u + 1):
                cells[i, j, k] = block


def pad(x, z, radius):
    for i in range(-radius, radius + 1):
        for k in range(-radius, radius + 1):
            r = math.hypot(i, k)
            if r <= radius + .5:
                color = AMBER if r > radius - .5 else DARK
                if (abs(i) == 2 and abs(k) <= 2) or (k == 0 and abs(i) < 2):
                    color = WHITE
                if abs(i) + abs(k) == radius and i * k == 0:
                    color = LIGHT
                put(x+i, 0, z+k, color)


def apron():
    box(0, 0, 48, 95, 0, 71, WALL)
    box(0, 1, 48, 95, 55, 71, AIR)
    for x in (7, 88):
        pad(x, 65, 3)
    box(0, 0, 50, 95, 0, 62, 'black_concrete')
    for x in range(96):
        for z in (50, 62):
            put(x, 0, z, LIGHT if x % 8 == 3 else WHITE)
        if x % 8 in range(2, 6):
            put(x, 0, 56, WHITE)
        if x in (2, 3, 4, 91, 92, 93):
            for z in (52, 54, 58, 60):
                put(x, 0, z, WHITE)
    for a, b in ((20, 42), (53, 75)):
        box(a, 1, 71, b, 1, 71, RIB)
        for x in (a, b):
            box(x, 2, 71, x, 2, 71, AMBER)
            put(x, 3, 71, LIGHT)
    for x in (42, 53):
        box(x, 1, 70, x, 6, 70, RIB)
    box(42, 7, 70, 53, 7, 70, DARK)
    box(45, 7, 70, 50, 7, 70, AMBER)
    put(43, 1, 70, 'bell', {'id': 'minecraft:bell'}, attachment='floor', facing='south')
    put(53, 5, 70, 'redstone_lamp', lit='false')
    put(53, 5, 69, 'lever', face='wall', facing='north', powered='false')


def hangar():
    box(32, 0, 5, 64, 11, 36, WALL)
    box(33, 1, 6, 63, 10, 35, AIR)
    box(33, 0, 6, 63, 0, 35, DECK)
    box(35, 0, 36, 60, 12, 38, RIB)
    box(36, 1, 37, 59, 55, 38, AIR)
    box(36, 1, 36, 59, 9, 36, AIR)
    box(35, 0, 39, 60, 0, 47, DECK)
    box(36, 0, 36, 59, 0, 38, DECK)
    for x in (35, 60):
        box(x, 1, 39, x, 22, 47, AIR)
    box(36, 1, 39, 59, 55, 47, AIR)
    for x in (35, 60):
        box(x, 1, 38, x, 9, 38, DARK)
        for y in range(1, 10, 2):
            put(x, y, 38, AMBER)
    for z in (7, 14, 23, 31, 35, 36):
        y = 10 if z == 36 else 11
        box(36, y, z, 59, y, z, DARK)
        for x in (37, 44, 51, 58):
            put(x, y, z, LIGHT)
    for x in range(37, 59):
        put(x, 11, 36, AMBER if x % 4 else LIGHT)
    for x in (33, 40, 46, 52, 61):
        box(x, 0, 15, x, 0, 23, AMBER)
    for x in (39, 49, 56):
        for z in (27, 34, 41):
            for i in range(-2, 3):
                put(x+i, 0, z-abs(i), WHITE)
    for x in range(34, 64, 7):
        for z in (9, 17, 24, 32):
            put(x, 0, z, LIGHT)
    for x in range(34, 64, 4):
        box(x, 1, 5, x+1, 1, 5, 'cut_copper')
        put(x, 2, 5, 'crafting_table')
        put(x, 4, 5, LIGHT)
    for a, b, c, d in SHAFTS:
        box(a-1, 0, b-1, c+1, 0, d+1, DARK)
        for x in (a-1, c+1):
            box(x, 1, b-1, x, 10, d+1, RIB)
            for z in range(b, d, 5):
                put(x, 4, z, LIGHT)
        box(a, 1, b, c, 55, d, AIR)
        for z in (b-1, d+1):
            box(a, 1, z, c, 10, z, WALL)
            for x in range(a+1, c, 4):
                for y in (2, 8):
                    put(x, y, z, LIGHT)
    for x, z, r in ((12, 20, 5), (25, 20, 5), (76, 19, 8)):
        pad(x, z, r)
    for x in (32, 64):
        for z in (15, 24):
            box(x, 1, z, x, 4, z+2, AIR)
            box(x, 5, z, x, 5, z+2, LIGHT)


def battery(east):
    gun, flak, direction = (82, 91, 1) if east else (14, 4, -1)
    lo, hi = (61, 95) if east else (0, 34)
    # Twin covered exits below the guns. Solid piers carry the blast slab.
    box(lo, 0, 37, hi, 0, 47, WALL)
    box(lo, 1, 37, hi, 22, 47, AIR)
    box(gun-7, 0, 29, gun+7, 18, 39, RIB)
    box(gun-6, 13, 30, gun+6, 17, 39, AIR)
    box(gun-7, 0, 40, gun+7, 12, 44, WALL)
    box(gun-4, 1, 36, gun+4, 6, 44, AIR)
    box(gun-5, 0, 35, gun+5, 0, 44, DECK)
    # The Mi-28 rotor disk passes above the north edge of the eastern magazine.
    if east:
        box(75, 1, 29, 87, 55, 30, AIR)
        box(75, 1, 31, 87, 12, 31, RIB)
        box(76, 13, 31, 87, 17, 31, WALL)
    box(gun-7, 18, 40, gun+7, 19, 44, DARK)
    for x in (gun-7, gun+7):
        box(x, 13, 39, x, 17, 41, RIB)
        box(x, 13, 40, x, 17, 40, RED)
    for x in (gun-6, gun+6):
        box(x, 1, 44, x, 11, 44, 'polished_basalt')
        box(x, 18, 44, x, 19, 44, RIB)
    for x in (gun-5, gun+5):
        box(x, 1, 44, x, 11, 44, DARK)
        for y in (3, 6, 9):
            put(x, y, 44, LIGHT)
        for z in (33, 38, 43):
            put(x, 18, z, LIGHT)
    for i in range(-3, 4):
        put(gun+i, 8, 44, AMBER)
        put(gun+i, 10, 44, WHITE if east else RED)
    for x in (gun-3, gun+3):
        put(x, 13, 32, 'iron_block')
        put(x, 14, 32, 'crafting_table')
        put(x, 7, 41, LIGHT)
    start = 64 if east else 32
    facing = 'east' if east else 'west'
    for i in range(12):
        x = start + direction*i
        box(x, 0, 31, x, 18, 35, RIB)
        box(x, i+1, 32, x, i+6, 34, AIR)
        box(x, i+1, 32, x, i+1, 34, 'andesite_stairs', facing=facing)
        if i % 4 == 1:
            for z in (31, 35):
                put(x, i+3, z, LIGHT)
    if east:
        box(61, 0, 36, 82, 5, 39, RIB)
        box(61, 1, 36, 63, 4, 38, AIR)
        box(61, 1, 37, 82, 4, 38, AIR)
        box(79, 1, 39, 82, 4, 39, AIR)
        for x in range(62, 83, 4):
            put(x, 5, 37, LIGHT)
    else:
        box(11, 0, 27, 32, 5, 30, RIB)
        box(12, 1, 28, 32, 4, 29, AIR)
        box(12, 1, 30, 15, 4, 36, AIR)
        for x in range(13, 33, 4):
            put(x, 5, 28, LIGHT)
        put(14, 5, 33, LIGHT)
    box(flak-3, 0, 36, flak+3, 14, 42, DARK)
    for x in (flak-2, flak+2):
        box(x, 2, 42, x, 12, 42, RIB)
        for y in (4, 8, 12):
            put(x, y, 42, LIGHT)
    box(flak-3, 15, 36, flak+3, 55, 43, AIR)
    for x in (flak-3, flak+3):
        box(x, 15, 37, x, 15, 42, WALL)
    box(flak-2, 15, 36, flak+2, 16, 36, RIB)
    if east:
        box(88, 13, 37, 88, 16, 38, AIR)
    for i in range(2):
        x = gun + direction*(7+i)
        box(x, 13+i, 37, x, 16, 37, AIR)
        box(x, 13+i, 37, x, 13+i, 37, 'andesite_stairs', facing=facing)


def tower():
    box(26, 1, 37, 34, 55, 45, AIR)
    for y in range(24):
        for x in range(26, 35):
            front = min(45, 43+x-26)
            if y in (0, 6, 12, 18, 23):
                box(x, y, 37, x, y, front, DARK)
            else:
                trim = 'cyan_terracotta' if y % 6 == 1 else WALL
                put(x, y, 37, trim)
                put(x, y, front, trim)
                if x in (26, 34):
                    box(x, y, 37, x, y, front, RIB)
                if y in (20, 21) and 27 <= x <= 33:
                    put(x, y, front, 'light_blue_stained_glass')
        if y in (5, 11, 17, 22):
            put(30, y, 45, LIGHT)
    box(29, 1, 45, 31, 3, 45, AIR)
    for i in range(3):
        x = 28 if i % 2 == 0 else 31
        for j in range(6):
            z = 44-j if i % 2 == 0 else 39+j
            y = 6*i+j+1
            box(x, y, z, x+1, y+4, z, AIR)
            box(x, y, z, x+1, y, z, 'andesite_stairs', facing='north' if i % 2 == 0 else 'south')
        put(30, 6*i+5, 37, LIGHT)
    box(33, 19, 38, 33, 23, 38, 'ladder', facing='west')
    box(29, 19, 44, 33, 19, 44, 'cut_copper')
    put(32, 20, 44, 'stone_button', face='floor', facing='south')
    put(31, 19, 41, 'chest', {'id': 'minecraft:chest', 'LootTable': 'minecraft:chests/pillager_outpost'},
        facing='south')
    for x in (26, 34):
        box(x, 24, 37, x, 24, 43, RIB)
        put(x, 25, 37, LIGHT)


def service_gallery():
    for x in range(33, 64):
        for z in range(6, 36):
            if x in (33, 63) or z == 6:
                put(x, 0, z, DARK if (x+z) % 4 < 2 else AMBER)
        if x % 5 == 0:
            box(x, 1, 5, x, 10, 5, DARK)
            put(x, 3, 5, LIGHT)
        else:
            put(x, 1, 5, 'waxed_cut_copper')
            put(x, 2, 5, WALL)
            if x % 5 == 2:
                put(x, 1, 5, ('smithing_table', 'crafting_table', 'cauldron')[x % 3])
                box(x, 2, 5, x, 3, 5, 'cyan_stained_glass')
    for x in (32, 64):
        for z in (9, 13, 19, 22, 27):
            box(x, 1, z, x, 10, z, DARK)
            put(x, 3, z, AMBER)
            put(x, 8, z, LIGHT)
    for x in (35, 60):
        box(x, 1, 39, x, 12, 39, DARK)
        for y in range(1, 13):
            put(x, y, 39, AMBER if y % 4 in (1, 2) else DARK)
        for z in range(40, 44):
            box(x, 1, z, x, 44-z, z, WALL)
            put(x, 45-z, z, 'polished_andesite_stairs', facing='north')
        for y in (4, 8, 12):
            put(x, y, 38, LIGHT)
    for x in range(36, 60):
        box(x, 13, 36, x, 15, 36, DARK)
        put(x, 14, 36, 'iron_bars', east='true', west='true')
        put(x, 12, 36, WALL if x % 6 else LIGHT)
        for z in (37, 46):
            put(x, 0, z, AMBER if x % 4 < 2 else DARK)


def revetments():
    for gun in (14, 82):
        for d in (-1, 1):
            x = gun+5*d
            for z in range(36, 44):
                if cells.get((x, 1, z), (AIR,))[0] == AIR:
                    continue
                put(x, 2, z, 'cyan_terracotta')
                if z in (40, 43):
                    put(x, 3, z, LIGHT)
            x = gun+6*d
            for z, h in ((45, 10), (46, 5)):
                box(x, 1, z, x, h, z, DARK)
                put(x, h+1, z, 'polished_deepslate_stairs', facing='north')
                put(x, 2, z, AMBER)
            for z in (38, 41, 43):
                put(gun+4*d, 7, z, LIGHT)
            for y in (1, 2, 3, 4, 5, 6):
                put(gun+5*d, y, 44, AMBER if y % 4 < 2 else DARK)
        for x in range(gun-4, gun+5):
            put(x, 7, 44, DARK)
            put(x, 11, 44, 'chiseled_deepslate')
            put(x, 12, 44, DARK)
            put(x, 9, 45, 'polished_andesite_stairs', facing='north', half='top')
            for z in (45, 46, 47, 48, 49):
                put(x, 0, z, AMBER if abs(x-gun) == 4 else DECK)
        for dx, station in ((-3, 'smithing_table'), (-2, 'crafting_table'),
                            (2, 'cauldron'), (3, 'stonecutter')):
            put(gun+dx, 1, 42, station)
        for dx in (-3, 3):
            put(gun+dx, 13, 32, 'waxed_cut_copper')
            put(gun+dx, 14, 32, 'grindstone', face='floor', facing='south')
    for x in (4, 91):
        for y in range(2, 14):
            for u in (-1, 0, 1):
                put(x+u, y, 42, WALL if y in (3, 10) else 'deepslate_tiles')
            if y in (5, 6, 7, 8):
                put(x, y, 42, AMBER)
        box(x-3, 12, 43, x+3, 12, 43, WALL)


def control():
    for y in (8, 9, 14, 15, 20, 21):
        for x in range(28, 34):
            put(x, y, 45, DARK if x == 30 else 'cyan_stained_glass')
        for z in range(39, 43):
            put(26, y, z, 'cyan_stained_glass')
    for x in (28, 33):
        box(x, 1, 46, x, 11, 46, DARK)
        for y in (2, 8):
            put(x, y, 46, WHITE)
    for y in (5, 11, 18, 23):
        box(28, y, 46, 33, y, 46, DARK)
        put(30, y, 46, LIGHT)
    for y in (6, 12, 18):
        put(30, y, 41, LIGHT if y != 18 else DARK)
    put(33, 1, 41, 'crafting_table')
    put(33, 7, 41, 'cartography_table')
    put(33, 13, 41, 'smithing_table')
    for x in range(20, 76):
        for z in range(63, 71):
            if 44 <= x <= 51:
                put(x, 0, z, WHITE if x in (44, 51) else DECK)
            elif z == 68:
                put(x, 0, z, AMBER if x % 5 else LIGHT)
        if 42 < x < 53:
            put(x, 7, 70, AMBER if x % 4 < 2 else DARK)
            continue
        put(x, 1, 71, DARK)
        if x in (20, 42, 53, 75) or x % 6 == 0:
            put(x, 2, 71, WALL)
        else:
            put(x, 2, 71, 'iron_bars', east='true', west='true')
    for x in (42, 53):
        for y in (2, 3, 6):
            put(x, y, 70, AMBER)
        box(x, 7, 69, x, 7, 71, DARK)
        put(x, 7, 71, LIGHT)



def build():
    apron()
    hangar()
    battery(False)
    battery(True)
    tower()
    service_gallery()
    revetments()
    control()
    palette = []
    states = {}
    blocks = []
    for pos in sorted(cells, key=lambda p: (p[1], p[2], p[0])):
        name, props, tag = cells[pos]
        key = name, tuple(props.items())
        if key not in states:
            states[key] = len(palette)
            state = {'Name': 'minecraft:' + name}
            if props:
                state['Properties'] = props
            palette.append(state)
        row = {'pos': list(pos), 'state': states[key]}
        if tag:
            row['nbt'] = tag
        blocks.append(row)
    return dict(size=[96, 56, 72], blocks=blocks, palette=palette, entities=[], DataVersion=4790)


def rotate(x, z, turns):
    for _ in range(turns):
        x, z = -z, x
    return x, z


def verify(data):
    assert data['size'] == [96, 56, 72] and not data['entities']
    names = [s['Name'].split(':')[1] for s in data['palette']]
    for r in range(4):
        world = {}
        for block in data['blocks']:
            x, y, z = block['pos']
            assert 0 <= x < 96 and 0 <= y < 56 and 0 <= z < 72
            u, v = rotate(x, z, r)
            world[u, y, v] = names[block['state']]
        assert len(world) == len(cells)

        def at(x, y, z):
            u, v = rotate(x, z, r)
            return world.get((u, y, v))

        def clear(x, y, z, u, v, w):
            for i in range(x, u+1):
                for k in range(z, w+1):
                    for j in range(y, v+1):
                        assert at(i, j, k) == AIR, (i, j, k, at(i, j, k))

        for a, b, c, d in SHAFTS + [(0, 50, 95, 62), (36, 37, 59, 47)]:
            clear(a, 1, b, c, 55, d)
            assert all(at(x, 0, z) not in (AIR, None) for x in range(a, c+1) for z in range(b, d+1))
        clear(33, 1, 6, 63, 10, 35)
        clear(36, 1, 36, 59, 9, 38)
        for x in (7, 88):
            clear(x-6, 1, 59, x+6, 55, 71)
        for x in (12, 44, 76):
            clear(x, 1, 70, x+7, 6, 71)
        for x, y in ((4, 15), (91, 15), (30, 24)):
            clear(x-2, y, 38, x+2, 55, 42)
        assert at(43, 1, 70) == 'bell' and at(53, 5, 70) == 'redstone_lamp' and at(53, 5, 69) == 'lever'
        assert at(31, 19, 41) == 'chest' and at(31, 20, 41) == AIR
        # Full block extent nearest the centreline and far face toward the apron.
        for gun in (14, 82):
            clear(gun-2, 13, 39, gun+2, 17, 43)
            for x in range(96):
                near = max(0, abs(x-gun)-.5)
                for z in range(41, 72):
                    if near <= (z-40.5)*math.tan(math.radians(70)):
                        clear(x, 13, z, x, 16, z)
        for start, direction in ((32, -1), (64, 1)):
            for i in range(-1, 13):
                x = start + direction*i
                floor = min(i+1, 12)
                clear(x, floor+1, 32, x, floor+5, 34)
                if 0 <= i < 12:
                    assert all(at(x, floor, z) == 'andesite_stairs' for z in (32, 33, 34))
                    if i % 4 == 1:
                        assert all(at(x, i+3, z) == LIGHT for z in (31, 35))
        for (x, y, z), (name, _, _) in cells.items():
            if name == 'andesite_stairs':
                clear(x, y+1, z, x, y+4, z)
        routes(at)
        vehicles(at)
        print('rotation', 90*r, 'checked')


def routes(at):
    # Walkable feet cells, with stair steps and a ladder to roof level.
    def free(x, y, z):
        return at(x, y, z) in (AIR, 'ladder')

    def stand(x, y, z):
        return (free(x, y, z) and free(x, y+1, z)
                and (at(x, y, z) == 'ladder' or at(x, y-1, z) not in (None, AIR)))

    start = (48, 1, 36)
    queue, seen = deque([start]), {start}
    while queue:
        x, y, z = queue.popleft()
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1), (0, 0)):
            if dx == dz == 0 and at(x, y, z) != 'ladder':
                continue
            for dy in (-1, 0, 1):
                p = x+dx, y+dy, z+dz
                if p not in seen and stand(*p):
                    seen.add(p)
                    queue.append(p)
    for p in [(30, 1, 48), (66, 1, 48), (40, 1, 30), (56, 1, 30),
              (14, 13, 33), (82, 13, 33), (30, 19, 41), (30, 1, 45),
              (14, 13, 41), (82, 13, 41), (4, 15, 40), (91, 15, 40), (30, 24, 41),
              (12, 1, 20), (25, 1, 20), (76, 1, 19), (14, 1, 41), (82, 1, 41), (37, 1, 6), (33, 7, 40), (33, 13, 40)]:
        assert p in seen, (p, at(*p), max(y for _, y, _ in seen))


def vehicles(at):
    def boxes(vehicle):
        return json.loads((ROOT / f'src/main/resources/data/jeg/vehicles/{vehicle}.json').read_text())['obb']

    for kind, x, z in [('ah6', 12, 20), ('ah6', 25, 20), ('mi28', 76, 19)]:
        model = ROOT / f'src/main/resources/assets/jeg/geckolib/models/entity/vehicle/{kind}.geo.json'
        bones = json.loads(model.read_text())['minecraft:geometry'][0]['bones']
        wing = next(b for b in bones if b['name'] == 'wing2')
        hub = wing['pivot']
        radius = max(math.hypot(c['origin'][0]+dx-hub[0], c['origin'][2]+dz-hub[2])
                     for c in wing['cubes'] for dx in (0, c['size'][0]) for dz in (0, c['size'][2])) / 16
        a, b, c, d = SHAFTS[kind == 'mi28']
        assert x-radius >= a-.5 and x+radius <= c+.5
        assert z-hub[2]/16-radius >= b-.5 and z-hub[2]/16+radius <= d+.5
        for part in boxes(kind):
            assert a-.5 <= x+part['x']-part['half_width'] <= x+part['x']+part['half_width'] <= c+.5
            assert b-.5 <= z+part['z']-part['half_depth'] <= z+part['z']+part['half_depth'] <= d+.5
        print(kind, 'blade radius', round(radius, 3))

    # Smooth lane change over six blocks. Enclose each rotated OBB by its world bounds.
    for kind in ('pickup', 'pickup_hmg', 'pickup_rocket', 'pickup_tow', 'truck'):
        parts = boxes(kind)
        for step in range(10 if kind == 'truck' else 20, 49):
            for sub in range(10):
                z = step + sub/10
                t = min(1, max(0, (z-20)/6))
                x = 49 if kind == 'truck' else 36+3*t*t*(3-2*t)
                yaw = 0 if kind == 'truck' else math.atan(3*t*(1-t))
                s, c = math.sin(yaw), math.cos(yaw)
                for p in parts:
                    cx, cz = x+c*p['x']+s*p['z'], z+c*p['z']-s*p['x']
                    w = c*p['half_width']+s*p['half_depth']
                    d = s*p['half_width']+c*p['half_depth']
                    for i in range(math.floor(cx-w+.5), math.ceil(cx+w+.5)):
                        for k in range(math.floor(cz-d+.5), math.ceil(cz+d+.5)):
                            assert not (33 <= i <= 35 and 29 <= k <= 31), (kind, z, i, k)
                            assert all(at(i, j, k) == AIR for j in range(1, 5)), (kind, z, i, k)


def sections():
    from PIL import Image, ImageDraw, ImageFont
    colors = {AIR: '#182633', None: '#4e4841', RIB: '#617182', WALL: '#9da9aa',
              DARK: '#425568', DECK: '#556169', LIGHT: '#bafffb', WHITE: 'white', RED: '#eb5949',
              AMBER: '#fcca53', 'black_concrete': '#0b101c', 'light_blue_stained_glass': '#50cfe2',
              'andesite_stairs': '#f99946'}
    img = Image.new('RGB', (1200, 1720), '#101920')
    draw = ImageDraw.Draw(img)
    font = ImageFont.truetype('arial.ttf', 24)
    for top, title, height, sample in [
            (60, '01    Deck and crew passages    /    y 1', 72,
             lambda x, z: (x, 0 if cells.get((x, 1, z), [None])[0] == AIR else 1, z)),
            (920, '02    Flight line and casemates    /    looking north', 27,
             lambda x, i: next(((x, 26-i, z) for z in range(47, 35, -1)
                                if cells.get((x, 26-i, z), [None])[0] not in (AIR, None)), (x, 26-i, 47))),
            (1280, '03    Heavy lift shaft and eastern battery    /    x 76', 32,
             lambda z, i: (76, 31-i, z))]:
        draw.text((70, top-39), title, fill='white', font=font)
        for row in range(height):
            for col in range(72 if top == 1280 else 96):
                block = cells.get(sample(col, row), [None])[0]
                u, v = 70+11*col, top+11*row
                draw.rectangle((u, v, u+10, v+10), fill=colors.get(block, '#d98942'))
    draw.text((70, 1650), 'Brown preserves terrain    /    Navy is cut air    /    Sections omit vehicles and natural terrain', fill='white', font=font)
    QA.mkdir(parents=True, exist_ok=True)
    rows = {}
    for z in range(72):
        spans = []
        for x in range(96):
            if (x, 0, z) in cells:
                if spans and spans[-1][1] == x-1:
                    spans[-1][1] = x
                else:
                    spans.append([x, x])
        rows[z] = spans
    (QA / 'bearing.json').write_text(json.dumps(rows, indent=2))
    img.save(QA / 'sections.png')



if __name__ == '__main__':
    template = build()
    verify(template)
    sections()
    TARGET.parent.mkdir(parents=True, exist_ok=True)
    nbt.write(TARGET, template)
    assert nbt.read(TARGET) == template
    print('COMPLETE', len(cells))
