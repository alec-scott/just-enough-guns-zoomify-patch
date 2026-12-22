"""Flight line, service compound and sea battery in final template coordinates."""
from camps import Kit

PALE = 'light_gray_concrete'
WHITE = 'white_concrete'
STEEL = 'polished_andesite'
BEAM = 'polished_deepslate'
PAVE = 'gray_concrete'
YELLOW = 'yellow_concrete'
LIGHT = 'sea_lantern'
GLASS = 'cyan_stained_glass'
NAVY = 'blue_terracotta'
PATINA = 'waxed_oxidized_cut_copper'


class Flight(Kit):
    def put(self, x, y, z, *args, **kwargs):
        super().put(x+16, y, z+32, *args, **kwargs)


def apron(k):
    for x in range(48):
        for z in range(48):
            if (10 <= x <= 15 and 22 <= z <= 27 or x == 19 and 3 <= z <= 8
                    or z >= 46 and (8 <= x <= 11 or 36 <= x <= 39)):
                continue
            road = (13 <= z <= 20 or 31 <= z <= 38 or
                    20 <= z <= 31 and (2 <= x <= 9 or 38 <= x <= 45))
            b = STEEL if x % 6 == 0 or z % 6 == 0 else 'smooth_stone'
            if road:
                b = BEAM if k.g['noise'](x, z, 811) < .09 else PAVE
                if z in (13, 20, 31, 38) and not (2 <= x <= 9 or 38 <= x <= 45):
                    b = PALE
                if z in (16, 34) and x % 6 < 3:
                    b = WHITE
            if 18 <= x <= 29 and z >= 13:
                b = PAVE
                if x in (18, 29) and not road:
                    b = LIGHT if z % 9 == 0 else YELLOW
                if x in (23, 24) and z % 6 < 3:
                    b = WHITE
                if z in (21, 39) and x % 2:
                    b = WHITE
            if 30 <= x <= 38 and 21 <= z <= 29:
                b = YELLOW if x in (30, 38) or z == 21 else BEAM
            if 10 <= x <= 15 and z in (21, 28):
                b = YELLOW if x % 2 else BEAM
            k.put(x, 0, z, b)

    def fence(x, z, i):
        k.put(x, 1, z, STEEL)
        if i % 8 == 0:
            k.put(x, 2, z, BEAM)
            k.put(x, 3, z, LIGHT if i % 16 == 0 else YELLOW)
        else:
            k.bars(x, 2, z)
            k.drop(x, 3, z)

    for x in range(-16, 64):
        fence(x, -32, x+16)
        if not (-13 <= x <= -4 or 51 <= x <= 60 or 8 <= x <= 39):
            fence(x, 47, x+16)
    k.put(7, 2, 47, BEAM)
    for z in range(-31, 47):
        for x in (-16, 63):
            fence(x, z, z+32)
    for x in (-10, 58):
        k.fill(x-3, 7, 8, x+3, 11, 11, 'air')
        for i in range(-3, 4):
            for z in (1, 7):
                k.put(x+i, 8, z, YELLOW if i == 0 else WHITE)
                k.slab(x+i, 11, z+(1 if z == 7 else -1), 'polished_deepslate')
        for z in (2, 6):
            for y in (2, 6, 10):
                for u in (-2, 2):
                    if y >= 7 or u*(x-24) > 0:
                        k.put(x+u, y, z, YELLOW)
        k.put(x-1, 8, 2, 'cartography_table')
        k.stairs(x+1, 8, 3, 'south', 'polished_andesite')
    for x in (-2, 49):
        k.fill(x-1, 4, 40, x+1, 4, 44, YELLOW)
        for u in range(x-1, x+2):
            k.slab(u, 5, 46, 'polished_deepslate')
        for u in (-1, 1):
            k.fill(x+u, 1, 45, x+u, 4, 45, BEAM)
            k.put(x+u, 2, 45, YELLOW)


def operations(k):
    for x in range(18, 31):
        for z in range(1, 14):
            dx, dz = abs(x-24), abs(z-7)
            r = max(dx, dz)
            if r == 4:
                for y in range(1, 15):
                    b = PALE
                    if min(dx, dz) == 4 or y in (5, 10, 14):
                        b = BEAM
                    elif min(dx, dz) <= 2 and y % 5 in (2, 3):
                        b = GLASS
                    k.put(x, y, z, b)
            if r <= 5 and dx+dz <= 9:
                if x != 27 or not 5 <= z <= 9:
                    k.put(x, 15, z, BEAM if r == 5 else STEEL)
                if r == 5 or dx == dz == 4:
                    k.put(x, 16, z, WHITE)
                    k.fill(x, 17, z, x, 19, z, BEAM if dx == dz else GLASS)
                k.put(x, 20, z, YELLOW if r == 5 else PALE)
            if dx+dz <= 10:
                k.slab(x, 21, z, 'polished_deepslate')
    k.fill(23, 1, 11, 25, 3, 11, 'air')
    for x in (20, 28):
        k.fill(x, 1, 12, x, 14, 12, STEEL)
        for y in (4, 9, 14):
            k.put(x, y, 12, YELLOW)
    k.fill(21, 5, 12, 27, 5, 12, BEAM)
    for x in range(20, 29):
        k.slab(x, 5, 13, 'polished_deepslate')
    for y in (5, 10, 15, 20):
        k.put(24, y, 7, LIGHT)
    for x in range(21, 27):
        k.put(x, 16, 11, 'cartography_table' if x == 23 else PAVE)
    for x in (22, 25):
        k.put(x, 17, 11, 'stone_button', face='floor', facing='north', powered=False)
    for z in range(4, 9):
        for x in (26, 28):
            k.bars(x, 16, z)
    k.bars(27, 16, 4)
    k.fill(22, 21, 5, 26, 21, 9, BEAM)
    k.fill(23, 22, 6, 25, 22, 8, WHITE)
    k.put(24, 23, 7, YELLOW)
    k.put(24, 24, 7, LIGHT)
    for x, y, z, b in ((26, 1, 5, 'crafting_table'), (22, 6, 9, 'cartography_table'),
                       (22, 11, 9, 'smithing_table')):
        k.put(x, y, z, b)
    service_entry(k)


def service_entry(k):
    # The apron looks south onto this face. Keep the window bands clear.
    for x in (21, 27):
        k.fill(x, 1, 2, x, 14, 2, BEAM)
        for y in (1, 6, 11):
            k.fill(x, y, 2, x, y+2, 2, PATINA)
            k.put(x, y+3, 2, LIGHT)
    for y in (4, 9, 14):
        k.fill(22, y, 3, 26, y, 3, NAVY)
        k.fill(22, y, 2, 26, y, 2, STEEL)
        k.slab(24, y, 1, 'polished_deepslate', 'top')
        for x in (23, 24, 25):
            k.put(x, y, 2, YELLOW if x == 24 else WHITE)
    k.fill(28, 1, 7, 28, 2, 8, 'air')
    k.fill(28, 3, 7, 28, 3, 8, NAVY)
    k.fill(29, 4, 6, 31, 4, 9, BEAM)
    for z in (6, 9):
        k.fill(30, 1, z, 30, 3, z, STEEL)
    for z in (7, 8):
        k.put(30, 4, z, LIGHT)
        k.fill(28, 0, z, 31, 0, z, STEEL)
    k.fill(30, 0, 9, 31, 0, 12, STEEL)

    for z in (5, 10):
        k.fill(29, 1, z, 29, 3, z, 'waxed_cut_copper')
        k.put(29, 4, z, PATINA)
        k.put(28, 4, z, PATINA)
    for x in (20, 28):
        for z in (4, 10):
            k.put(x, 2, z, STEEL)
            k.bars(x, 3, z)
        k.fill(x, 9, 5, x, 9, 9, NAVY)
        k.fill(x, 14, 5, x, 14, 9, NAVY)
    for x, z in ((24, 4), (25, 8), (24, 10)):
        k.put(x, 5, z, LIGHT)
    k.put(27, 1, 4, 'cartography_table')
    k.barrel(26, 1, 10, 'south')
    k.put(27, 1, 8, 'fletching_table')
    k.barrel(22, 11, 10, 'east')
    k.put(24, 11, 10, 'crafting_table')
    k.put(26, 11, 10, 'stonecutter', facing='north')
    k.put(22, 14, 10, LIGHT)
    k.put(25, 14, 10, LIGHT)


def tokens(name):
    if name != 'airfield':
        return {}
    placements = {
        'G': ([(x, 0, z) for x in (*range(0, 19), *range(30, 49)) for z in range(-31, -27)]
              + [(x, 0, z) for x in (*range(3, 19), *range(31, 45)) for z in (0, 1)]
              + [(x, 0, -27) for x in (*range(1, 19), *range(30, 48))]),
        'W': ([(x, 1, 11) for x in (4, 6, 8, 12, 14, 16)]
              + [(x, y, z) for x in (20, 28) for y in (6, 11) for z in range(5, 10)]),
        'C': ([(x, 6, z) for x in range(4, 17) for z in (4, 10)]
              + [(x, 21, z) for x in range(19, 30) for z in (3, 11)]),
    }
    return {
        'positions': {token: [(x + 16, y, z + 32) for x, y, z in cells]
                      for token, cells in placements.items()},
        'baseline': {'G': 'packed_mud', 'W': 'stone_bricks', 'C': 'deepslate_tiles'},
        'protected_extra': [('ROUTE', 39, 1, 77, 40, 3, 79),
                            ('AIR', 39, 1, 77, 40, 3, 79),
                            ('SOLID', 33, 1, 79, 33, 1, 79),
                            ('SOLID', 40, 5, 77, 40, 5, 77),
                            ('AIR', 40, 5, 78, 40, 5, 79),
                            ('AIR', 44, 1, 39, 45, 2, 40)],
    }


def service_approach(k):
    for z in range(13, 38):
        if z == 21:
            # Keep the continuous hazard stripe at the edge of the hardstand.
            continue
        bend = min(3, (z - 13) // 5)
        left = 30 + bend
        for x in range(left, left + 3):
            k.put(x, 0, z, STEEL if x != left else 'smooth_stone')
        if z in (15, 26, 37):
            k.put(left + 1, 0, z, WHITE)
    for x in (20, 21, 26, 27):
        k.put(x, 0, 42, YELLOW)
    for x in range(25, 31):
        k.slab(x, 7, 46, 'polished_deepslate')
        k.slab(x, 7, 47, 'polished_deepslate')
    k.fill(30, 5, 46, 30, 6, 46, BEAM)
    k.put(29, 6, 46, LIGHT)

    skin = tokens('airfield')
    for token, cells in skin['positions'].items():
        for x, y, z in cells:
            k.put(x - 16, y, z - 32, skin['baseline'][token])


def crew(k):
    for x in range(3, 18):
        for z in range(3, 12):
            k.put(x, 0, z, 'stripped_spruce_wood', axis='x')
            if z in (3, 11) or x in (3, 17):
                post = x in (3, 7, 9, 11, 13, 17) and z in (3, 11)
                k.fill(x, 1, z, x, 4, z, BEAM if post else PALE)
                if not post and (z in (3, 11) or 5 <= z <= 9):
                    k.fill(x, 2, z, x, 3, z, GLASS)
            k.put(x, 5, z, STEEL)
            if 5 <= z <= 9:
                k.put(x, 6, z, GLASS if z in (5, 9) else WHITE)
                if z in (5, 9):
                    k.drop(x, 5, z)
                k.slab(x, 7, z, 'polished_deepslate')
    for x in range(3, 18):
        k.slab(x, 5, 12, 'polished_deepslate')
        k.slab(x, 5, 2, 'polished_deepslate')
    k.fill(9, 1, 11, 11, 3, 11, 'air')
    k.fill(9, 4, 11, 11, 4, 11, YELLOW)
    for x in (4, 6, 8, 12, 14, 16):
        k.bed(x, 5, 'north', 'gray' if x % 4 else 'cyan')
    for x in (6, 14):
        k.put(x, 5, 7, LIGHT)
    for x, b in enumerate(('cauldron', 'crafting_table', 'loom'), 4):
        k.put(x, 1, 10, b, **({'facing': 'north'} if b == 'loom' else {}))
    # Flight-kit lockers and a lit map bench opposite the bunks.
    k.barrel(7, 1, 10, 'north')
    k.lantern(7, 2, 10)
    k.put(4, 1, 8, 'bookshelf')
    k.put(4, 2, 8, 'bookshelf')
    k.put(4, 1, 7, 'cartography_table')
    k.fill(5, 1, 7, 7, 1, 8, 'cyan_carpet')
    k.barrel(16, 1, 6, 'west')
    for x in range(13, 17):
        k.stairs(x, 1, 10, 'south', 'spruce')
        k.slab(x, 1, 8, 'spruce', 'top')


def hangar(k):
    for x in range(32, 46):
        d = min(x-32, 45-x)
        h = 6+min(3, d)
        for z in range(2, 12):
            rib = z in (2, 5, 8, 11)
            k.put(x, 0, z, YELLOW if d == 2 else PAVE)
            if d == 0 or z == 2 or (z == 11 and d < 3):
                k.fill(x, 1, z, x, h-1, z, BEAM if rib else PALE)
                if not rib or z == 2 and d > 1:
                    k.fill(x, 3, z, x, 4, z, GLASS)
            if z == 11 and d >= 3:
                k.fill(x, 6, z, x, h-1, z, STEEL)
                k.put(x, 6, z, YELLOW if x % 2 else BEAM)
                k.put(x, 8, z, GLASS)
            k.put(x, h, z, BEAM if rib else GLASS if d == 5 else PALE)
            if d < 3:
                k.stairs(x, h+1, z, 'east' if x < 39 else 'west', 'polished_andesite')
        if d < 3:
            k.put(x, 3, 11, YELLOW)
        else:
            k.slab(x, 6, 12, 'polished_deepslate', 'top')
    for z in (5, 8):
        k.fill(33, 6, z, 44, 6, z, BEAM)
        for x in (35, 42):
            k.put(x, 6, z, LIGHT)
    for x, b in ((33, 'smithing_table'), (34, 'crafting_table'), (43, 'cauldron'), (44, 'stonecutter')):
        k.put(x, 1, 3, b, **({'facing':'south'} if x == 44 else {}))
    for z in (4, 7, 10):
        k.put(33, 1, z, 'grindstone', face='floor', facing='east')
        k.barrel(44, 1, z, 'west')


def checkpoint(k):
    for side in (0, 1):
        def at(x):
            return 47-x if side else x
        for x in range(3, 18):
            for z in range(37, 45):
                u = at(x)
                k.put(u, 8, z, LIGHT if x == 7 and z == 41 else
                      YELLOW if x in (4, 10) and z in (39, 43) else STEEL)
                k.put(u, 7, z, BEAM if z in (37, 44) or x in (3, 10, 17) else PALE)
                if z in (38, 43) and x in (6, 14):
                    k.put(u, 7, z, LIGHT)
                if z >= 39:
                    k.put(u, 0, z, WHITE if x in (4, 8, 12, 16) else PAVE)
                if not side and x >= 16:
                    if x == 17:
                        k.put(u, 6, z, BEAM)
                    continue
                if z == 44 or x in (3, 10, 17) and z >= 39:
                    k.fill(u, 1, z, u, 6, z, BEAM if x in (3, 10, 17) else PALE)
                    if z == 44 and x not in (3, 10, 17):
                        k.fill(u, 3, z, u, 4, z, GLASS)
                if z == 39 and x in (3, 10, 17):
                    k.fill(u, 5, 37, u, 6, 39, BEAM)
                    k.put(u, 2, 39, YELLOW)
        k.fill(at(2), 1, 39, at(2), 8, 39, 'ladder',
               facing='east' if side else 'west', waterlogged=False)
        for x in range(12, 18):
            u = at(x)
            k.fill(u, 1, 45, u, 4, 45, BEAM if x in (12, 17) else PALE)
            if 12 < x < 17:
                k.fill(u, 2, 45, u, 3, 45, GLASS)
            k.fill(u, 5, 45, u, 5, 47, BEAM)
            k.put(u, 5, 47, YELLOW if x == 17 else WHITE)
        k.fill(at(12), 1, 46, at(12), 4, 47, STEEL)
        k.fill(at(17), 1, 46, at(17), 4, 46, STEEL)
        k.put(at(13), 1, 46, 'cartography_table')
        k.put(at(14), 5, 46, LIGHT)
    k.fill(18, 5, 45, 23, 5, 45, BEAM)
    k.fill(25, 5, 45, 29, 5, 45, BEAM)
    for x in range(17, 31):
        k.slab(x, 6, 45, 'polished_deepslate')
        if x in (19, 20, 27, 28):
            k.put(x, 5, 45, YELLOW)
    for x, b in ((31, 'smithing_table'), (32, 'crafting_table'), (36, 'cauldron'),
                 (39, 'fletching_table'), (43, 'cartography_table')):
        k.put(x, 1, 43, b)
    for x in (33, 35, 40, 42):
        k.barrel(x, 1, 43, 'north')


def airfield(g):
    k = Flight(g)
    for (i, y, j), (name, props, tag) in list(k.grid.items()):
        x, z = i-16, j-32
        if not (0 <= x < 48 and z >= 0 and y):
            continue
        if name in ('minecraft:bell', 'minecraft:redstone_lamp', 'minecraft:chest'):
            continue
        if 21 <= x <= 27 and 4 <= z <= 10 and y <= 15:
            if name.endswith('_stairs'):
                k.stairs(x, y, z, props['facing'], 'polished_andesite')
            elif name.endswith('_planks'):
                k.put(x, y, z, STEEL)
            continue
        if name != 'minecraft:air':
            k.drop(x, y, z)
    apron(k)
    operations(k)
    crew(k)
    hangar(k)
    checkpoint(k)
    service_approach(k)
    k.connect()


def coast(k):
    for x in range(11):
        for z in range(21):
            if x in (0, 10) or z in (0, 20):
                for y in range(4):
                    k.put(x, y, z, 'mossy_stone_bricks' if (x*13+z*7+y)%5 == 0 else 'tuff_bricks')
            if z >= 13 and (x in (0, 10) or z >= 19):
                pier = x in (1, 5, 9) if z >= 19 else z in (13, 17)
                if z == 20 and not pier:
                    k.fill(x, 5, z, x, 8, z, 'air')
                    k.stairs(x, 5, z, 'north', 'tuff_brick')
                    k.stairs(x, 8, z, 'north', 'stone_brick', 'top')
                else:
                    k.fill(x, 5, z, x, 8, z, STEEL if pier else 'stone_bricks')
                    if pier:
                        k.fill(x, 7, z, x, 8, z, WHITE)
                k.put(x, 9, z, PATINA)
                k.put(x, 10, z, WHITE if pier else BEAM)
            if 3 <= x <= 7 and 1 <= z <= 7:
                k.put(x, 4, z, 'spruce_planks')
                k.put(x, 9, z, 'stone_bricks')
    for x in (2, 8):
        for z in range(9):
            if z != 5:
                k.put(x, 5, z, 'tuff_bricks')
                k.put(x, 6, z, GLASS if z in (1, 2, 3, 6, 7) else WHITE)
            k.put(x, 7, z, WHITE)
            k.put(x, 8, z, NAVY)
            k.put(x, 9, z, PATINA)
            k.put(x, 10, z, BEAM)
            if z in (0, 4, 8):
                k.put(x, 11, z, LIGHT if z == 0 else WHITE)
            else:
                k.bars(x, 11, z)
        u = 1 if x == 2 else 9
        for z in (0, 4):
            k.fill(u, 5, z, u, 8, z, 'stone_bricks')
            k.put(u, 7, z, WHITE)
            k.stairs(u, 9, z, 'east' if x == 2 else 'west', 'oxidized_cut_copper')
        k.put(x, 7, 0, LIGHT)
    k.fill(3, 7, 0, 7, 7, 0, BEAM)
    k.fill(3, 8, 0, 7, 8, 0, WHITE)
    k.fill(3, 9, 0, 7, 9, 0, PATINA)
    for x in range(3, 8):
        k.put(x, 10, 0, WHITE if x in (3, 7) else NAVY)
        k.put(x, 10, 8, PATINA)
    for z in range(1, 5):
        k.stairs(3, 5, z, 'west', 'spruce')
    k.put(7, 5, 1, 'cartography_table')
    k.put(7, 5, 2, 'crafting_table')
    k.put(7, 5, 4, 'cauldron')
    k.put(4, 5, 7, 'grindstone', face='floor', facing='north')
    k.put(6, 5, 7, 'smithing_table')
    for x in (3, 7):
        k.put(x, 6, 0, GLASS)
        k.put(x, 8, 5, LIGHT)
    k.connect()


def apply(g, name):
    if name == 'airfield':
        airfield(g)
    elif name == 'coast':
        coast(Kit(g))
    else:
        raise ValueError(name)
