"""python -B regional.py [client.jar] builds only the regional pack and QA plates."""
from pathlib import Path
import hashlib
import shutil
import sys
import zipfile

import airfield
import air_arch
import fort_arch
import service_arch
import woodland_arch
import build_field_camps as base
import camps
import build_decor as decor
import regional_decor as qa

OUT = Path(base.STRUCTURES) / 'v2' / 'regional'
QA = Path(base.ROOT) / 'build/qa-regional-art'
FAMILIES = ('field', 'depot', 'highland', 'airfield', 'polar', 'kasbah', 'stockade')
WHITE, IRON, RED = 'white_concrete', 'polished_deepslate', 'red_concrete'
SAND, CLAY, BLUE = 'smooth_sandstone', 'terracotta', 'cyan_terracotta'
PINE, EARTH, MOSS = 'spruce_planks', 'packed_mud', 'moss_block'
LIGHT = 'sea_lantern'
KIT = {
    'field': (EARTH, 'green_terracotta', 'brown_terracotta'),
    'depot': ('cut_sandstone', CLAY, 'orange_terracotta'),
    'highland': ('stone_bricks', 'deepslate_tiles', PINE),
    'airfield': ('light_gray_concrete', IRON, 'orange_concrete'),
    'polar': (WHITE, 'smooth_quartz', RED),
    'kasbah': (SAND, 'cut_sandstone', BLUE),
    'stockade': (PINE, 'dark_oak_planks', 'green_wool'),
}


def livery(g, name):
    wall, cap, stripe = KIT[name]
    for (x, y, z), (block, props, data) in g['grid'].items():
        if props or data or block == 'minecraft:air':
            continue
        material = block[10:]
        if y == 0:
            if material in ('coarse_dirt', 'packed_mud', 'tuff', 'andesite'):
                if name in ('polar', 'kasbah', 'depot'):
                    g['put'](x, y, z, wall if g['noise'](x, z) < .8 else cap)
            continue
        if material in ('green_wool', 'green_terracotta', 'brown_terracotta', 'terracotta',
                        'gray_concrete', 'light_gray_concrete', 'packed_mud', 'mud_bricks'):
            g['put'](x, y, z, cap if y % 4 == 0 else wall)
        elif material in ('polished_blackstone', 'polished_deepslate') and y > 1:
            g['put'](x, y, z, stripe if y in (3, 16) else cap)
        elif material == 'yellow_concrete' and name in ('polar', 'kasbah'):
            g['put'](x, y, z, stripe)


def camouflage(g, x, z):
    tile = int(10 * g['noise'](x // 2, z // 2, 23))
    return (['green_wool'] * 3 + ['green_terracotta'] * 3 + ['brown_wool'] * 2 + [MOSS, EARTH])[tile % 10]


def quarters(g, name):
    put, box = g['put'], g['fill']
    wall, cap, stripe = KIT[name]
    box(2, 1, 2, 18, 10, 11, 'air')
    box(33, 1, 2, 44, 10, 11, 'air')
    for x in (4, 17, 36):
        put(x, 2, 12, 'air')
        put(x, 1, 12, 'air')
    for i, (a, b, rear, front) in enumerate(((3, 9, 3, 10), (11, 17, 4, 11), (33, 44, 3, 11))):
        mid = (a + b) // 2
        for x in range(a, b + 1):
            for z in range(rear, front + 1):
                edge = min(x-a, b-x, z-rear, front-z)
                corner = x in (a, b) and z in (rear, front)
                put(x, 0, z, PINE if name in ('field', 'stockade') else cap)
                if edge == 0:
                    box(x, 1, z, x, 3, z, wall)
                    if not corner and (x+z) % 4 < 2:
                        put(x, 2, z, 'gray_stained_glass')
                    if corner:
                        box(x, 1, z, x, 3, z, IRON if name == 'polar' else cap)
                if name == 'polar':
                    height = 4 + (edge >= 1) + (edge >= 2 and i != 1)
                    box(x, 4, z, x, height, z, cap if edge == 0 else WHITE)
                    if z == front and x in (mid-2, mid+2):
                        box(x, 1, z, x, 4, z, RED)
                        put(x, 3, z, LIGHT)
                    if edge == 1 and x == a+1 and z in (rear+1, front-1):
                        box(x, height+1, z, x, height+2, z, IRON)
                        put(x, height+2, z, 'iron_trapdoor', facing='north', half='bottom',
                            open=False, powered=False, waterlogged=False)
                elif name == 'kasbah':
                    put(x, 4, z, cap)
                    if edge == 0 and ((x+z) % 2 == 0 or corner):
                        put(x, 5, z, wall)
                    if corner:
                        box(x, 5, z, x, 6, z, 'chiseled_sandstone')
                    if z == front:
                        put(x, 3, z, stripe)
                elif name == 'field' and i == 2:
                    box(x, 3, z, x, 4, z, EARTH)
                    put(x, 4, z, MOSS)
                    if edge == 0 and z != front:
                        put(x, 3, z, 'mud_bricks')
                    if edge > 0 and g['noise'](x, z) < .45:
                        put(x, 5, z, camouflage(g, x, z))
                else:
                    peak = min(x-a, b-x, 4)
                    height = 3 + (peak if name == 'stockade' else min(peak, 2-i))
                    cloth = camouflage(g, x, z) if name == 'field' else cap
                    if edge == 0 and name == 'field' and not corner:
                        put(x, 1, z, cloth)
                    box(x, 3 if z in (rear, front) else max(3, height-1), z, x, height, z, cloth)
                    if name == 'stockade' and (z in (rear, front) or x == mid):
                        put(x, height, z, stripe)
        box(mid, 1, front, mid+1, 2, front, 'air')
        put(mid, 3, front, LIGHT)
        put(mid, 6 if name == 'stockade' and i == 2 else 4, rear+2, LIGHT)
        for x in range(a+1, b, 2):
            g['bed'](x, rear+2, 'north', 'white' if name == 'polar' else 'gray')
        g['barrel'](a+1, 1, front-1)
        put(b-1, 1, front-1, 'crafting_table')
        if name == 'kasbah':
            for x in range(a, b+1):
                put(x, 3, front+1, 'orange_wool' if x % 2 else 'white_wool')
            if i != 0:
                for x in range(a, a+3):
                    for z in range(rear, rear+3):
                        box(x, 5, z, x, 8+i, z, wall)
                        put(x, 7+i, z, IRON if x == a+1 or z == rear+1 else wall)
                        put(x, 8+i, z, stripe)
        if name == 'field' and i == 2:
            for x in (a-1, b+1):
                for z in range(rear, front):
                    box(x, 1, z, x, 2, z, EARTH)
                    put(x, 3, z, MOSS)
    if name == 'field':
        for x in (2, 18):
            for z in (3, 11):
                box(x, 1, z, x, 7, z, 'spruce_log', axis='y')
        for x in range(2, 19):
            for z in range(3, 12):
                if x in (2, 18) or z in (3, 11) or x % 3 == 0 or z % 3 == 0 or g['noise'](x, z, 88) > .55:
                    y = 7 if min(x-2, 18-x, z-3, 11-z) < 2 else 6
                    put(x, y, z, camouflage(g, x, z))
                    if y == 6 and (z in (5, 9) or x in (4, 16)):
                        put(x, 7, z, camouflage(g, x, z))
    elif name == 'stockade':
        for x in range(2, 46):
            box(x, 4, 1, x, 5+x%2, 1, 'spruce_log', axis='y')
        for x in (1, 46):
            for z in range(2, 38):
                box(x, 1, z, x, 4+z%3, z, 'spruce_log', axis='y')
                put(x, 3, z, 'dark_oak_planks')
                if z % 9 == 0:
                    put(x, 4, z, LIGHT)
        for x in (2, 18, 33, 44):
            box(x, 1, 12, x, 5, 12, 'dark_oak_log', axis='y')
            put(x, 6, 12, LIGHT)


def emplacements(g, name):
    put, box = g['put'], g['fill']
    wall, cap, stripe = KIT[name]
    for center, lo, hi, side in ((7, 3, 17, 2), (40, 30, 44, 45)):
        box(lo-1, 6, 37, hi+1, 24, 44, 'air')
        for x in range(lo, hi+1):
            for z in range(37, 45):
                radius = max(abs(x-center), abs(z-41))
                if radius <= 3 or z <= 40:
                    panel = stripe if radius == 3 and (x == center or z == 41) else cap
                    put(x, 8, z, panel if radius else LIGHT)
                    if x in (lo, hi) or z in (38, 44) or radius == 3:
                        box(x, 6, z, x, 7, z, wall)
                        if z in (38, 44) and x % 4 == 0:
                            put(x, 7, z, LIGHT)
        post = lo if side == 2 else hi
        box(post, 1, 39, post, 8, 39, wall)
        box(side, 1, 39, side, 8, 39, 'ladder', facing='west' if side == 2 else 'east', waterlogged=False)
        if name == 'polar':
            for y in range(2, 9):
                put(post, y, 39, WHITE if y % 2 else RED)
        if name == 'field':
            for x in range(lo, hi+1):
                for z in range(37, 45):
                    if g['grid'][x, 8, z][0] not in ('minecraft:air', 'minecraft:sea_lantern'):
                        put(x, 8, z, camouflage(g, x, z))


def highland_fort(g):
    k = camps.Kit(g)
    timber = 'dark_oak'
    stone = 'stone_bricks'
    for outer, step in ((13, 1), (35, -1)):
        for i in range(4):
            x = outer + i * step
            height = 4 if i == 0 else 5 if i < 3 else 6
            k.fill(x, 1, 46, x, height, 47, stone)
            k.slab(x, height, 47, 'stone_brick')
        light_x = outer + 2 * step
        k.put(light_x, 3, 46, 'chiseled_stone_bricks')
        k.lantern(light_x, 3, 47, hanging=True)
        jamb = 17 if step == 1 else 30
        k.fill(jamb, 4, 45, jamb, 6, 46, 'stripped_dark_oak_log', axis='y')

    for x in range(18, 30):
        if x != 24:
            k.put(x, 5, 46, 'stripped_dark_oak_log', axis='x')
    # Build above the lintel and keep the center lamp's two sight cells open.
    for z in (45, 46):
        for x in range(17, 31):
            if x < 19 or x > 28:
                k.stairs(x, 7, z, 'east' if x < 19 else 'west', timber)
            else:
                k.put(x, 7, z, 'dark_oak_planks')
        for x in range(19, 29):
            if x < 21 or x > 26:
                k.stairs(x, 8, z, 'east' if x < 21 else 'west', timber)
            else:
                k.slab(x, 8, z, timber)

    # Keep the ceiling and its lights; turn the hip above it into a long timber-trimmed ridge.
    k.clear(18, 1, 30, 13, y_from=21)
    for x in range(18, 31):
        for z in (1, 13):
            _, props, _ = g['grid'][x, 20, z]
            k.put(x, 20, z, 'dark_oak_stairs', **props)
    for rise in range(1, 5):
        left, right, y = 18 + rise, 30 - rise, 20 + rise
        for z in range(2, 13):
            k.stairs(left, y, z, 'east', 'deepslate_tile')
            k.stairs(right, y, z, 'west', 'deepslate_tile')
        for x in range(left + 1, right):
            for z in (2, 12):
                k.put(x, y, z, 'stripped_spruce_log', axis='x')
            if rise == 4:
                for z in range(3, 12):
                    k.slab(x, y, z, 'deepslate_tile', 'top')
    for x in (20, 24, 28):
        k.stairs(x, 19, 1, 'south', timber, 'top')
    for z in (4, 7, 10):
        k.stairs(18, 19, z, 'east', timber, 'top')
        k.stairs(30, 19, z, 'west', timber, 'top')


def finish_panels(g):
    grid = g['grid']
    for (x, y, z), (name, props, data) in grid.items():
        if not name.endswith(('_pane', 'iron_bars')):
            continue
        sides = {}
        for d, (dx, dz) in qa.DIRECTIONS.items():
            other = grid.get((x+dx, y, z+dz), ('minecraft:air',))[0]
            connected = other.endswith(('_pane', 'iron_bars', '_wall')) or decor.full_name(other)
            sides[d] = str(connected).lower()
        grid[x, y, z] = name, {**props, **sides}, data


def yard(name):
    g = base.base_namespace()
    source = name if name in camps.VARIANTS else 'highland' if name == 'airfield' else 'field'
    layout = airfield.apply(g) if name == 'airfield' else camps.apply(g, source)
    if name == 'airfield':
        grid = g['grid']
        g['grid'] = {(x-16, y, z-32): state for (x, y, z), state in grid.items() if 16 <= x < 64 and z >= 32}
    livery(g, name)
    if source == 'field':
        quarters(g, name)
    emplacements(g, name)
    if name == 'highland':
        highland_fort(g)
    if name == 'airfield':
        grid.update({(x+16, y, z+32): state for (x, y, z), state in g['grid'].items()})
        g['grid'] = grid
    architecture = {'field': woodland_arch, 'stockade': woodland_arch,
                    'highland': fort_arch, 'kasbah': fort_arch,
                    'depot': service_arch, 'polar': service_arch, 'airfield': air_arch}
    dx, dz = (16, 32) if name == 'airfield' else (0, 0)
    command = {(x+dx, 10, z+dz): g['grid'][x+dx, 10, z+dz]
               for x in range(22, 27) for z in range(5, 10)}
    architecture[name].apply(g, name)
    g['grid'].update(command)
    if name == 'airfield':
        k = air_arch.Flight(g)
        for z in (-25, -19, 24, 40):
            k.fill(61, 2, z, 62, 3, z+2, 'air')
            k.fill(61, 2, z, 61, 2, z+2, 'barrel', facing='up', open=False)
            k.put(62, 2, z, 'hay_block', axis='y')
            k.put(61, 3, z+2, 'hay_block', axis='x')
        k.drop(33, 1, 4)
        k.drop(44, 1, 4)
        k.put(33, 1, 5, 'grindstone', face='floor', facing='east')
        k.barrel(44, 1, 5, 'west')
        k.fill(17, 1, 46, 17, 3, 46, 'air')
    finish_panels(g)
    layout.update(variant=FAMILIES.index(name)+1, variant_name=name, interior=name,
                  start='jeg:outpost/v2/regional/yard_'+name, layout='jeg:outpost/v2/regional/yard_'+name,
                  flak=[7, 9, 41], roof_sentry=[40, 9, 41])
    return g, layout, camps.VARIANTS[source]


def battery():
    g = base.base_namespace()
    g.update(SX=11, SY=12, SZ=21)
    g['grid'].clear()
    box, put = g['fill'], g['put']
    stone = 'stone_bricks'
    box(0, 0, 0, 10, 3, 20, stone)
    box(0, 4, 0, 10, 4, 20, 'polished_andesite')
    box(0, 5, 0, 10, 11, 20, 'air')
    box(2, 5, 0, 8, 8, 8, 'light_gray_concrete')
    box(3, 5, 1, 7, 7, 7, 'air')
    box(4, 5, 0, 6, 6, 0, 'air')
    box(2, 5, 5, 8, 6, 5, 'air')
    box(2, 9, 0, 8, 9, 8, IRON)
    box(2, 5, 9, 8, 9, 12, stone)
    box(0, 5, 13, 10, 9, 20, stone)
    box(2, 10, 0, 8, 10, 12, 'smooth_stone')
    box(0, 10, 13, 10, 10, 20, 'smooth_stone')
    for x in (2, 8):
        box(x, 6, 1, x, 6, 3, 'cyan_stained_glass')
        box(x, 7, 0, x, 7, 8, BLUE)
        box(x, 5, 0, x, 8, 0, IRON)
        put(x, 7, 0, LIGHT)
        g['barrel'](x + (1 if x == 2 else -1), 5, 7)
    for x in (0, 1, 9, 10):
        for z in range(7, 13):
            y = z-2
            if y > 5:
                box(x, 5, z, x, y-1, z, IRON)
            g['stairs'](x, y, z, 'south', 'stone_brick')
    for z in range(9):
        for x in (2, 8):
            put(x, 11, z, LIGHT if z in (0, 8) else IRON)
    for x in range(2, 9):
        put(x, 10, 0, RED if x % 2 else WHITE)
        put(x, 10, 8, BLUE)
    for z in range(1, 8):
        put(5, 10, z, WHITE)
    for x in range(11):
        for z in range(13, 21):
            if (x-5)**2 + (z-14)**2 in (16, 17, 18, 20):
                put(x, 10, z, WHITE)
            if x in (0, 10):
                put(x, 10, z, RED if z % 4 < 2 else WHITE)
                box(x, 5, z, x, 9, z, IRON if z % 3 else 'polished_andesite')
        if x % 3 == 2:
            box(x, 4, 20, x, 9, 20, IRON)
            put(x, 8, 20, LIGHT)
    put(5, 10, 14, IRON)
    for z in (1, 6):
        put(5, 8, z, LIGHT)
    air_arch.apply(g, 'coast')
    finish_panels(g)
    location = 'jeg:outpost/v2/regional/coast_battery'
    return g, dict(start=location, layout=location, size=[11, 12, 21], guard=[5, 5, 4], mk42_coast=[5, 11, 14]), None


def main():
    QA.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)
    jar = zipfile.ZipFile(sys.argv[1] if len(sys.argv) > 1 else
                          'E:/BuildCache/JEG-local/caches/fabric-loom/26.1.2/minecraft-client.jar')
    qa.v.verify_history()
    for name in (*FAMILIES, 'coast'):
        g, layout, source = battery() if name == 'coast' else yard(name)
        filename = 'yard_'+name if source else 'coast_battery'
        target = QA / (filename+'.nbt')
        g['serialise'](str(target), str(QA / (filename+'.json')), layout)
        qa.validate(name, target, layout, source, jar)
        print(filename, hashlib.sha256(target.read_bytes()).hexdigest())
    qa.finish(QA, jar)
    qa.v.verify_history()
    for name in [f'yard_{n}.nbt' for n in FAMILIES] + ['coast_battery.nbt']:
        if not (OUT / name).exists() or (QA / name).read_bytes() != (OUT / name).read_bytes():
            shutil.copyfile(QA / name, OUT / name)
    print('COMPLETE regional geometry')


if __name__ == '__main__':
    main()
