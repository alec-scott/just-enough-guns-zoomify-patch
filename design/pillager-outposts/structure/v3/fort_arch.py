"""Stone keep and desert citadel. Apply to the completed 48-block regional frame."""
from camps import Kit

STONE = 'stone_bricks'
TUFF = 'tuff_bricks'
SLATE = 'deepslate_tiles'
OAK = 'stripped_dark_oak_log'
FIR = 'stripped_spruce_log'
SAND = 'smooth_sandstone'
CUT = 'cut_sandstone'
CLAY = 'terracotta'
TEAL = 'warped_planks'


def tile(k, x, y, z):
    k.put(x, y, z, 'cyan_glazed_terracotta', facing='south')


def paving(k, desert):
    for x in range(48):
        for z in range(48):
            if 20 <= x <= 28 and 3 <= z <= 11:
                continue
            dx = min(abs(x-5.5), abs(x-41.5))
            dz = min(abs(z-16.5), abs(z-34.5))
            d = min(dx if 13 <= z <= 38 else 20, dz if 2 <= x <= 45 else 20,
                    abs(x-23.5)-1 if z >= 12 else 20)
            n = k.g['noise'](x, z, 39)
            if d < 2.5 or (d == 2.5 and n < .65):
                b = (SAND if n < .8 else 'sandstone') if desert else ('andesite' if n < .75 else 'stone')
            elif d == 3.5:
                b = CUT if desert else 'polished_tuff'
            else:
                b = ('sandstone' if n < .7 else SAND) if desert else ('tuff' if n < .65 else 'coarse_dirt')
            if 30 <= x <= 38 and 21 <= z <= 29:
                b = (CUT if desert else TUFF) if x in (31, 37) else (SAND if desert else 'polished_andesite')
            if 28 <= x <= 30 and 28 <= z <= 30:
                b = CUT if desert else 'polished_deepslate'
            if z >= 39 and x in (18, 29):
                b = CLAY if desert else TUFF
            k.put(x, 0, z, b)


def curtain(k, desert):
    def span(x, z, i, ox, oz):
        pier = i % 7 == 0
        if desert:
            k.fill(x, 1, z, x, 3, z, SAND)
            k.put(x, 1, z, CUT)
            if pier:
                k.fill(ox, 1, oz, ox, 5, oz, CUT)
                tile(k, ox, 4, oz)
                k.slab(ox, 6, oz, 'smooth_sandstone')
            if pier or i % 7 in (2, 5):
                k.put(x, 4, z, CLAY)
            else:
                k.wall(x, 4, z, 'sandstone')
            k.slab(x, 5, z, 'cut_sandstone')
        else:
            h = 3 + (i // 7 % 2)
            for y in range(1, h+1):
                b = TUFF if y < h and (y <= 2 or i % 7 == 1) else STONE
                if k.g['noise'](x+y, z, 80) < .13:
                    b = 'mossy_stone_bricks' if y == 1 else 'cracked_stone_bricks'
                k.put(x, y, z, b)
            if pier:
                k.fill(ox, 1, oz, ox, h+1, oz, 'polished_tuff')
                k.slab(ox, h+2, oz, 'stone_brick')
            if i % 7 in (0, 1, 4, 5):
                k.put(x, h+1, z, STONE)
                k.slab(x, h+2, z, 'stone_brick')
            else:
                k.slab(x, h+1, z, 'tuff_brick')
        if pier:
            k.light(x, 3, z)

    for x in (0, 46):
        k.fill(x, 1, 0, x+1, 8, 47, 'air')
        for z in range(1, 46):
            span(1 if x == 0 else 46, z, z-1, 0 if x == 0 else 47, z)
    k.fill(2, 1, 0, 45, 8, 1, 'air')
    k.fill(2, 1, 45, 45, 8, 46, 'air')
    for x in range(2, 46):
        span(x, 1, x-1, x, 0)
        if x < 13 or x > 35:
            # The entire apron beyond z45 is reserved for biome scenery.
            span(x, 45, 1+(x % 6), x, 45)
    for x in (0, 45):
        for z in (0, 44):
            h = 8 if desert else 7
            for a in range(x, x+3):
                for b in range(z, z+2):
                    k.fill(a, 1, b, a, h-2, b, CUT if desert else TUFF)
                    k.put(a, h-1, b, CLAY if desert else 'polished_tuff')
                    k.put(a, h, b, SAND if desert else STONE)
                    if a != x+1:
                        k.slab(a, h+1 if z == 0 else h, b, 'smooth_sandstone' if desert else 'stone_brick')
            k.light(x+1, h-1, z+int(z > 0))


def portal(k, desert):
    wall, trim = (SAND, CUT) if desert else (TUFF, STONE)
    for a, b, jamb in ((13, 17, 17), (30, 35, 30)):
        k.fill(a, 1, 46, b, 8, 46, 'air')
        k.fill(a, 2, 47, b, 8, 47, 'air')
        k.fill(a, 1, 47, b-1 if a == 13 else b, 1, 47, 'air')
        for x in range(a, b+1):
            h = 8 if abs(x-jamb) <= 2 else 6
            k.fill(x, 1, 45, x, h-1, 46, wall)
            k.put(x, 1, 46, trim)
            k.put(x, 5, 46, CLAY if desert else 'polished_tuff')
            if x in (a, b, jamb) or abs(x-jamb) == 2:
                k.fill(x, 1, 46, x, h, 46, trim)
                k.put(x, h, 45, trim)
                if desert:
                    tile(k, x, 6, 46)
            else:
                k.bars(x, 4, 46)
                k.drop(x, 4, 45)
                k.slab(x, h, 46, 'smooth_sandstone' if desert else 'stone_brick')
        k.light(jamb, 3, 46)
        k.put(jamb, 4, 47, CUT if desert else 'dark_oak_planks')
        k.lantern(jamb, 3, 47, True)
    for x in range(18, 30):
        edge = min(x-18, 29-x)
        k.fill(x, 5, 45, x, 8, 47, 'air')
        if desert:
            k.put(x, 5, 45, CUT)
            k.put(x, 6, 46, CLAY)
            if edge == 2:
                k.stairs(x, 5, 46, 'west' if x < 24 else 'east', 'smooth_sandstone', 'top')
            k.put(x, 7, 46, SAND)
            if edge % 2 == 0:
                k.wall(x, 8, 46, 'sandstone')
            if edge in (0, 5):
                tile(k, x, 6, 46)
        else:
            k.put(x, 5, 45, OAK, axis='x')
            k.put(x, 6, 46, OAK, axis='x')
            if edge % 3 != 1:
                k.put(x, 7, 46, TUFF)
                k.slab(x, 8, 46, 'stone_brick')
            k.stairs(x, 6, 47, 'north', 'deepslate_tile')
    # The walk joins both galleries above the switch and leaves the lamp visible.
    k.fill(16, 6, 44, 31, 6, 45, trim)
    for x in (16, 17, 30, 31):
        k.fill(x, 7, 44, x, 8, 45, 'air')
        k.drop(x, 8, 43)
        k.stairs(x, 6, 44, 'south', 'sandstone' if desert else 'stone_brick')
    for x in range(18, 30):
        d = min(x-18, 29-x)
        if desert:
            if d <= 1:
                k.put(x, 5, 46, CUT)
                k.stairs(x, 5, 47, 'west' if x < 24 else 'east', 'smooth_sandstone', 'top')
            if d <= 2:
                k.put(x, 6, 47, SAND)
            if d == 0:
                k.put(x, 7, 47, CUT)
            if d % 2:
                k.slab(x, 8, 46, 'smooth_sandstone')
        else:
            if d in (0, 2, 5):
                k.put(x, 6, 47, FIR, axis='z')
            if d < 2:
                k.put(x, 5, 46, FIR, axis='x')
    k.put(24, 5, 45, 'redstone_lamp', lit=False)


def batteries(k, desert):
    wall, rim = (SAND, CUT) if desert else (TUFF, STONE)
    k.fill(2, 1, 37, 45, 8, 44, 'air')
    for a in (3, 30):
        b = a+14
        k.fill(a, 0, 37, b, 0, 44, CUT if desert else 'polished_andesite')
        k.fill(a, 5, 37, b, 5, 44, rim)
        k.fill(a, 8, 37, b, 8, 44, CUT if desert else SLATE)
        for x in (a, a+7, b):
            for z in (39, 44):
                k.fill(x, 1, z, x, 8, z, wall)
                k.put(x, 1, z, rim)
                if desert:
                    tile(k, x, 5, z)
                else:
                    k.fill(x, 2, z, x, 4, z, OAK, axis='y')
            for z in (37, 38):
                k.fill(x, 6, z, x, 7, z, wall)
            k.fill(x, 5, 37, x, 5, 39, rim if desert else 'spruce_planks')
            if desert:
                k.put(x, 5, 37, CLAY)
            else:
                k.put(x, 5, 37, FIR, axis='z')
        for mid in (a+3, a+11):
            k.light(mid, 5, 40)
            for x in (mid-2, mid+2):
                k.fill(x, 0, 39, x, 0, 43, CLAY if desert else TUFF)
        for x in range(a, b+1):
            for z in (37, 44):
                if (x-a) % 7 in (1, 6):
                    k.stairs(x, 7, z, 'west' if (x-a) % 7 == 1 else 'east',
                             'smooth_sandstone' if desert else 'spruce', 'top')
                if desert and (x-a) % 7 in (2, 5):
                    k.wall(x, 6, z, 'sandstone')
                    k.wall(x, 7, z, 'sandstone')
                if not desert:
                    k.put(x, 8, z, FIR, axis='x')
                elif (x-a) % 7 == 0:
                    tile(k, x, 8, z)
                if (x-a) % 7 in (3, 4):
                    k.bars(x, 6, z)
            if (x-a) % 7 == 0:
                k.fill(x, 7, 39, x, 7, 44, rim)
        for x in (a, b):
            k.fill(x, 1, 40, x, 4, 43, wall)
            for z in (41, 42):
                k.bars(x, 3, z)
                k.fill(x, 6, z, x, 7, z, rim)
        k.fill(a+1, 1, 44, b-1, 4, 44, wall)
        for x in (a+3, a+11):
            k.light(x, 7, 43)
        mx = 7 if a == 3 else 40
        for x in range(mx-3, mx+4):
            for z in range(38, 45):
                if (x-mx)**2+(z-41)**2 in (8, 9, 10):
                    k.put(x, 8, z, CLAY if desert else 'polished_tuff')
        k.put(mx, 8, 41, 'sea_lantern')
        side = 2 if a == 3 else 45
        k.fill(side, 1, 39, side, 8, 39, 'ladder', facing='west' if a == 3 else 'east', waterlogged=False)
    # Cantilever the west gallery over the south turning box.
    k.fill(16, 1, 39, 17, 4, 44, 'air')
    for z in (39, 44):
        k.fill(10, 5, z, 17, 5, z, CUT if desert else OAK, **({} if desert else {'axis': 'x'}))
    for x in (10, 37):
        k.fill(x, 1, 40, x, 5, 40, 'ladder', facing='south', waterlogged=False)
        k.drop(x, 7, 40)
    for x in (16, 17, 30, 31):
        k.drop(x, 7, 43)
        k.drop(x, 6, 43)
    for x in (31, 38):
        k.fill(x, 1, 43, x+4, 1, 43, TEAL if desert else 'spruce_planks')
        k.put(x, 1, 43, 'crafting_table')
        k.put(x+2, 1, 43, 'grindstone', face='floor', facing='north')
        k.put(x+4, 1, 43, 'fletching_table')
        k.stairs(x+2, 1, 40, 'north', 'jungle' if desert else 'spruce')


def keep(k, desert):
    for i in range(9):
        for x, z, axis in ((20+i, 11, 'x'), (20+i, 3, 'x'), (20, 3+i, 'z'), (28, 3+i, 'z')):
            if i in (0, 8):
                k.fill(x, 1, z, x, 14, z, CUT if desert else TUFF)
            elif i in (2, 6):
                k.fill(x, 11, z, x, 14, z, CLAY if desert else FIR, **({} if desert else {'axis':'y'}))
            for y in (5, 10, 14):
                if desert:
                    k.put(x, y, z, CLAY if y == 10 else CUT)
                else:
                    k.put(x, y, z, OAK, axis=axis)
            if desert and i in (0, 4, 8):
                tile(k, x, 10, z)
    for x in (20, 28):
        k.fill(x, 1, 12, x, 9, 12, CUT if desert else TUFF)
        k.stairs(x, 10, 12, 'north', 'sandstone' if desert else 'stone_brick')
    for x in (21, 23, 25, 27):
        k.stairs(x, 14, 12, 'north', 'smooth_sandstone' if desert else 'spruce', 'top')
    for x in (23, 25):
        k.fill(x, 1, 12, x, 3, 12, CUT if desert else FIR, **({} if desert else {'axis':'y'}))
    for x in range(22, 27):
        k.stairs(x, 4, 12, 'north', 'smooth_sandstone' if desert else 'deepslate_tile')
    if desert:
        k.fill(18, 21, 1, 30, 24, 13, 'air')
        for x in range(18, 31):
            for z in range(1, 14):
                dx, dz = abs(x-24), abs(z-7)
                if max(dx, dz) == 6:
                    k.put(x, 20, z, CLAY)
                    if (x+z) % 2:
                        k.wall(x, 21, z, 'sandstone')
                        k.slab(x, 22, z, 'smooth_sandstone')
                if min(dx, dz) >= 4:
                    k.fill(x, 20, z, x, 22, z, SAND)
                    if dx == dz == 5:
                        k.put(x, 24, z, TEAL)
                    elif dx == 5 or dz == 5:
                        tile(k, x, 22, z)
                    if dx == dz == 5:
                        k.put(x, 23, z, CUT)
                    else:
                        k.slab(x, 23, z, 'cut_sandstone')
        for x in (19, 29):
            for z in (2, 12):
                k.fill(x, 15, z, x, 19, z, CLAY)
    else:
        for z in (2, 12):
            for i in range(-4, 5):
                for y in range(21, min(25, 26-abs(i))):
                    k.put(24+i, y, z, FIR if i == 0 or abs(i) == 25-y else 'spruce_planks',
                          **({'axis':'y'} if i == 0 or abs(i) == 25-y else {}))
            for x in (23, 25):
                k.bars(x, 22, z)
        for x in (19, 29):
            for z in (2, 12):
                k.fill(x, 15, z, x, 19, z, OAK, axis='y')


def highland(k):
    k.fill(3, 0, 3, 16, 0, 11, 'spruce_planks')
    for x in range(3, 17):
        for z in range(3, 12):
            if x in (3, 16) or z in (3, 11):
                k.fill(x, 1, z, x, 4, z, STONE)
                k.put(x, 1, z, TUFF)
                if x in (5, 6, 13, 14) or z in (5, 9):
                    for y in (2, 3):
                        k.bars(x, y, z, 'gray_stained_glass_pane')
    for x in (3, 8, 11, 16):
        for z in (3, 11):
            k.fill(x, 2, z, x, 5, z, FIR, axis='y')
            k.put(x, 4, z-1 if z == 3 else 12, OAK, axis='z')
        k.fill(x, 5, 3, x, 5, 11, OAK, axis='z')
        k.fill(x, 5, 7, x, 9, 7, FIR, axis='y')
        for dz in (-3, -2, -1, 1, 2, 3):
            k.put(x, 9-abs(dz), 7+dz, FIR, axis='x')
    for z in range(2, 13):
        h = 10-abs(z-7)
        for x in range(2, 18):
            if x in (3, 16) and h >= 6:
                k.fill(x, 5, z, x, h-1, z, 'spruce_planks')
                if z == 7:
                    k.bars(x, 7, z)
            if z == 7:
                k.put(x, h, z, SLATE)
                k.slab(x, h+1, z, 'deepslate_tile')
            else:
                k.stairs(x, h, z, 'south' if z < 7 else 'north',
                         'dark_oak' if x in (2, 17) else 'deepslate_tile')
    k.fill(9, 1, 11, 10, 3, 11, 'air')
    k.fill(8, 4, 11, 11, 4, 11, OAK, axis='x')
    for x in (4, 6, 8, 11, 13, 15):
        k.bed(x, 5, 'north', 'gray' if x < 9 else 'red')
    for x in (5, 14):
        k.fill(x, 1, 8, x, 1, 9, 'spruce_planks')
        for dx in (-1, 1):
            k.stairs(x+dx, 1, 8, 'west' if dx < 0 else 'east', 'spruce')
    for x in (8, 11):
        k.lantern(x, 4, 7, True)
        k.lantern(x, 3, 12, True)
    k.fill(9, 1, 6, 10, 1, 10, 'red_carpet')
    k.fill(9, 0, 11, 10, 0, 12, 'polished_tuff')
    k.put(4, 1, 10, 'crafting_table')
    k.put(15, 1, 10, 'cartography_table')

    k.fill(33, 0, 3, 44, 0, 11, 'polished_tuff')
    k.fill(33, 1, 3, 44, 3, 3, STONE)
    k.fill(33, 4, 3, 41, 4, 3, STONE)
    k.fill(33, 1, 4, 33, 4, 10, TUFF)
    k.fill(44, 1, 4, 44, 3, 10, STONE)
    for z in (3, 7, 11):
        for x in (33, 41, 44):
            k.fill(x, 1, z, x, 3 if x == 44 else 5, z, FIR, axis='y')
            k.put(x, 1, z, TUFF)
        k.fill(33, 5, z, 41, 5, z, OAK, axis='x')
        k.fill(37, 5, z, 37, 9, z, FIR, axis='y')
        for dx in (-3, -2, -1, 1, 2, 3):
            k.put(37+dx, 9-abs(dx), z, FIR, axis='z')
            if z in (3, 11) and abs(dx) < 3:
                k.fill(37+dx, 6, z, 37+dx, 9-abs(dx), z, 'spruce_planks')
        for x in (34, 40):
            k.stairs(x, 4, z, 'west' if x == 34 else 'east', 'spruce', 'top')
    for z in range(2, 13):
        for x in range(32, 43):
            if x == 37:
                k.put(x, 9, z, SLATE)
            else:
                k.stairs(x, 9-abs(x-37), z, 'east' if x < 37 else 'west', 'deepslate_tile')
        k.slab(43, 4, z, 'deepslate_tile')
        k.slab(44, 4, z, 'deepslate_tile')
        if z in (3, 7, 11):
            k.fill(42, 3, z, 44, 3, z, OAK, axis='x')
        k.stairs(45, 4, z, 'west', 'deepslate_tile')
    k.fill(34, 1, 4, 36, 3, 5, TUFF)
    k.fill(35, 3, 4, 35, 10, 4, STONE)
    k.slab(35, 11, 4, 'tuff_brick')
    for x in (34, 35, 36):
        k.put(x, 1, 5, 'furnace', {'id':'minecraft:furnace'}, facing='south', lit=False)
    k.put(35, 1, 8, 'smithing_table')
    k.put(40, 1, 6, 'grindstone', face='floor', facing='west')
    k.put(40, 1, 8, 'water_cauldron', level=3)
    k.put(43, 1, 7, 'stonecutter', facing='west')
    k.put(43, 1, 8, 'crafting_table')
    for z in (7, 11):
        k.lantern(37, 4, z, True)


def arcade(k, a, b, z, y):
    for x in range(a, b+1):
        k.put(x, y, z, CUT)
        if (x-a) % 4 == 0:
            k.fill(x, 1, z, x, y-1, z, SAND)
            k.put(x, 1, z, CLAY)
            tile(k, x, y, z)
        elif (x-a) % 2:
            k.stairs(x, y-1, z, 'west' if (x-a) % 4 == 1 else 'east', 'smooth_sandstone', 'top')


def kasbah(k):
    k.fill(3, 0, 3, 17, 0, 11, CUT)
    k.fill(3, 1, 3, 17, 4, 3, CLAY)
    k.fill(3, 1, 4, 3, 4, 11, SAND)
    k.fill(17, 1, 4, 17, 4, 10, SAND)
    k.fill(3, 5, 3, 17, 5, 7, SAND)
    k.fill(3, 5, 8, 6, 5, 11, SAND)
    arcade(k, 3, 15, 7, 5)
    k.fill(16, 1, 7, 17, 5, 7, CUT)
    for x in (4, 6, 8, 10, 12, 14, 16):
        k.bed(x, 5, 'north', 'cyan' if x % 4 else 'white')
        k.wall(x, 6, 7, 'sandstone')
        k.bars(x, 3, 3, 'cyan_stained_glass_pane')
    for x in (5, 13):
        k.lantern(x, 4, 5, True)
    for x in (3, 6):
        k.fill(x, 1, 11, x, 5, 11, CLAY)
        tile(k, x, 4, 11)
    k.put(4, 1, 9, 'cartography_table')
    k.put(4, 1, 10, 'crafting_table')
    for x in range(9, 14):
        for z in range(9, 12):
            if z == 10 and x in (10, 11, 12):
                k.put(x, 1, z, 'water_cauldron', level=3)
            elif x in (9, 13) and z == 10:
                k.fill(x, 1, z, x, 3, z, CUT)
                tile(k, x, 2, z)
            elif z == 11 and 10 <= x <= 12:
                k.put(x, 0, z, TEAL)
            else:
                k.slab(x, 1, z, 'smooth_sandstone')
    k.fill(9, 4, 10, 13, 4, 10, TEAL)
    for x in (9, 13):
        k.slab(x, 5, 10, 'sandstone')
    for x in (10, 12):
        k.stairs(x, 4, 11, 'north', 'sandstone', 'top')
    k.lantern(11, 3, 10, True)

    k.fill(33, 0, 3, 44, 0, 11, 'sandstone')
    k.fill(33, 1, 3, 44, 4, 3, SAND)
    k.fill(44, 1, 4, 44, 4, 9, CLAY)
    k.fill(33, 1, 4, 33, 4, 9, CLAY)
    k.fill(33, 5, 3, 44, 5, 9, CUT)
    arcade(k, 33, 41, 9, 5)
    k.fill(44, 1, 9, 44, 5, 9, CUT)
    for x in range(33, 45):
        if x % 2 == 0:
            k.wall(x, 6, 9, 'sandstone')
        cloth = 'orange_wool' if x % 4 < 2 else 'white_wool'
        k.fill(x, 4, 10, x, 4, 12, cloth)
        k.put(x, 3, 12, cloth)
    for x in (33, 37, 41, 44):
        k.fill(x, 1, 12, x, 3, 12, 'stripped_jungle_log', axis='y')
    for x in (35, 39, 43):
        k.lantern(x, 4, 7, True)
        k.put(x-1, 1, 10, 'jungle_planks')
        k.put(x, 1, 10, 'jungle_planks')
    k.put(34, 1, 10, 'loom', facing='south')
    k.put(38, 1, 10, 'stonecutter', facing='south')
    k.put(42, 1, 10, 'crafting_table')
    k.fill(34, 1, 4, 35, 2, 4, 'red_wool')
    k.fill(36, 1, 4, 37, 1, 4, 'white_wool')
    k.put(39, 1, 4, 'grindstone', face='floor', facing='south')
    k.put(43, 1, 5, 'smithing_table')
    k.fill(41, 6, 3, 44, 8, 6, CLAY)
    k.fill(42, 6, 4, 43, 8, 5, 'air')
    k.fill(42, 5, 4, 43, 5, 5, 'air')
    k.fill(41, 9, 3, 44, 9, 6, SAND)
    for x in (42, 43):
        for z in (3, 6):
            k.fill(x, 7, z, x, 8, z, 'air')
        k.fill(x, 10, 4, x, 10, 5, TEAL)


def apply(g, name):
    if name not in ('highland', 'kasbah'):
        return
    k = Kit(g)
    desert = name == 'kasbah'
    for a, b in ((2, 17), (31, 45)):
        k.fill(a, 1, 2, b, 12, 12, 'air')
    if not desert:
        k.fill(18, 5, 2, 18, 10, 11, 'air')
    paving(k, desert)
    curtain(k, desert)
    batteries(k, desert)
    portal(k, desert)
    keep(k, desert)
    (kasbah if desert else highland)(k)
    (courtyard if desert else barracks)(k)
    watch_rooms(k, desert)
    skin = tokens(name)
    for key, cells in skin['positions'].items():
        for pos in cells:
            block, props, data = g['grid'][pos]
            assert not props and not data and block != 'minecraft:air', (name, pos, block)
            k.put(*pos, skin['baseline'][key])
    k.connect()



def barracks(k):
    for x in (5, 7, 12, 14):
        k.barrel(x, 1, 4, 'south')
        if x in (5, 14):
            k.lantern(x, 2, 4)
        else:
            k.put(x, 2, 4, 'bookshelf')
    for x in (5, 14):
        k.lantern(x, 2, 9)
        k.put(x, 1, 10, 'spruce_planks')
    for x in (7, 12):
        k.put(x, 1, 10, 'fletching_table')
        k.fill(x, 2, 10, x, 3, 10, 'bookshelf')
    for z in (6, 7):
        for x in (8, 11):
            k.put(x, 1, z, 'gray_carpet')
    # Coal and blanks at the forge, finished gear at the sheltered side bench.
    k.put(37, 1, 4, 'coal_block')
    k.barrel(38, 1, 4, 'south')
    k.put(39, 1, 4, 'anvil', facing='east')
    k.lantern(38, 2, 4)
    k.barrel(43, 1, 5, 'west')
    k.put(43, 2, 5, 'bookshelf')
    k.put(43, 1, 9, 'fletching_table')
    k.lantern(43, 2, 9)
    k.barrel(34, 1, 10, 'east')
    k.put(34, 2, 10, 'iron_block')
    k.fill(36, 1, 9, 38, 1, 9, 'gray_carpet')


def courtyard(k):
    # Anchor both ends of the woven shade to the arcade and the cistern piers.
    for x in range(7, 16):
        k.fill(x, 5, 8, x, 5, 10, 'white_wool' if x % 3 else 'cyan_wool')
    for x in (9, 13):
        k.fill(x, 5, 7, x, 5, 10, TEAL)
        k.fill(x, 1, 8, x, 3, 8, CUT)
        tile(k, x, 2, 8)
        k.stairs(x, 4, 8, 'north', 'smooth_sandstone', 'top')
    for x in (7, 15):
        k.fill(x, 5, 7, x, 5, 10, 'stripped_jungle_log', axis='z')
        k.lantern(x, 4, 10, True)
    for x in (5, 9, 13):
        k.barrel(x, 1, 4, 'south')
        k.put(x, 2, 4, 'bookshelf')
    for x in (7, 11, 15):
        k.put(x, 1, 4, 'warped_planks')
        k.lantern(x, 2, 4)
    k.fill(3, 1, 7, 3, 1, 11, CLAY)
    for z in (7, 11):
        tile(k, 3, 2, z)
    k.fill(5, 1, 8, 6, 1, 10, 'cyan_carpet')
    k.put(4, 1, 8, 'bookshelf')
    k.put(4, 2, 8, 'bookshelf')
    k.lantern(4, 2, 10)
    k.barrel(16, 1, 8, 'west')
    k.put(16, 1, 9, 'water_cauldron', level=3)
    k.put(16, 1, 10, 'crafting_table')
    k.lantern(16, 2, 10)
    # The covered market doubles as a chart room and dye store.
    k.barrel(34, 1, 5, 'east')
    k.put(34, 1, 6, 'water_cauldron', level=3)
    k.fill(36, 1, 6, 39, 1, 7, 'orange_carpet')
    k.put(40, 1, 4, 'cartography_table')
    k.put(41, 1, 4, 'bookshelf')
    k.put(41, 2, 4, 'bookshelf')
    k.barrel(43, 1, 7, 'west')
    k.lantern(43, 2, 7)
    for x in (35, 39, 43):
        k.lantern(x, 2, 10)


def watch_rooms(k, desert):
    for x in (5, 12, 32, 39):
        k.barrel(x, 6, 43, 'north')
        k.put(x+1, 6, 43, 'cartography_table' if x in (12, 32) else 'fletching_table')
        k.put(x+1, 6, 42, 'cyan_carpet' if desert else 'red_carpet')
        k.light(x, 6, 44)
    for x in (31, 38):
        k.barrel(x+1, 1, 43, 'north')
        k.put(x+3, 1, 43, 'bookshelf')
        k.lantern(x+3, 2, 43)


def tokens(name):
    desert = name == 'kasbah'
    ground = [(x, 0, z) for x in range(2, 46) for z in range(13, 45)
              if (z in (13, 14, 19, 20, 31, 36) or x in (2, 3, 8, 9, 18, 19, 28, 29, 39, 40, 44, 45))
              and not (30 <= x <= 38 and 21 <= z <= 30 or 28 <= x <= 30 and 28 <= z <= 30
                       or z >= 37 and (x <= 17 or x >= 30))]
    wall = [(x, 2, z) for x in (1, 46) for z in range(3, 44) if z % 7 not in (0, 1)]
    stripe = [(x, 1, z) for x in (1, 46) for z in range(3, 44) if z % 7 in (0, 2)]
    if desert:
        caps = [(x, 5, 3) for x in (*range(4, 17), *range(34, 44))]
        caps += [(x, 5, z) for x in (3, 17, 33, 44) for z in range(4, 7)]
        cloth = [(x, 4, z) for x in (34, 35, 38, 39, 42, 43) for z in range(10, 13)]
        cloth += [(x, 5, z) for x in (8, 10, 11, 12, 14) for z in (8, 9, 10)]
    else:
        caps = [(x, 3 + (z-1)//7 % 2, z) for x in (1, 46) for z in range(3, 44) if z % 7 != 1]
        # Dark mountain plinths and pale quoins frame both lanterns. Leave the
        # protected gate walk, iron slits and the alarm assembly untouched.
        piers = (13, 15, 17, 30, 32, 35)
        caps += [(x, 1, 46) for x in range(13, 36) if x <= 17 or x >= 30]
        stripe += [(x, y, 46) for x in piers for y in (2, 3, 4)
                   if y != 3 or x not in (17, 30)]
        caps += [(x, 5, 46) for x in (13, 14, 15, 16, 31, 32, 33, 34, 35)]
        stripe += [(x, 6, 46) for x in (13, 15, 32, 35)]
        # Match the keep's eaves and gable inlay to the gate.
        caps += [(x, 20, z) for z in (2, 12) for x in range(19, 30)]
        stripe += [(x, 21, z) for z in (2, 12) for x in (21, 22, 23, 25, 26, 27)]
        caps += [(x, y, 12) for x in (20, 28) for y in range(1, 10)]
        stripe += [(x, 4, 11) for x in (4, 5, 6, 7, 12, 13, 14, 15)]
        cloth = [(x, 1, 10) for x in (5, 14)]
    return {'positions': {'G':ground,'W':wall,'C':caps,'F':cloth,'S':stripe},
            'baseline': {'G':'sandstone' if desert else 'andesite','W':SAND if desert else STONE,
                         'C':CUT if desert else TUFF,'F':'white_wool' if desert else 'red_wool',
                         'S':CLAY if desert else 'polished_tuff'},
            'protected_extra': [('ROUTE',23,1,45,24,3,47), ('AIR',18,1,45,29,4,47),
                                ('AIR',24,5,46,24,5,47), ('AIR',24,5,44,24,5,44)]}
