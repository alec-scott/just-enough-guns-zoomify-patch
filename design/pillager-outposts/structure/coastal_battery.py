"""Build only the independently versioned three-casemate coastal battery."""

from pathlib import Path

from build_field_camps import STRUCTURES, base_namespace

TEMPLATE = Path(STRUCTURES) / 'coastal/v1/coast_battery.nbt'
SIZE = (33, 11, 16)
MOUNT_X = (5, 16, 27)
ENTRIES = (4, 27)
CONCRETE = 'light_gray_concrete'
DARK = 'gray_concrete'
STONE = 'stone_bricks'
TRIM = 'polished_andesite'


def shell(g):
    box, put, air = g['fill'], g['put'], g['air']
    box(0, 0, 0, 32, 2, 15, STONE)
    box(0, 3, 0, 32, 3, 15, TRIM)
    box(0, 4, 2, 32, 9, 15, CONCRETE)
    air(1, 4, 3, 31, 8, 5)
    air(1, 4, 7, 31, 8, 13)
    # An inner stone lining and the concrete sea wall provide a two-block port throat.
    box(0, 4, 14, 32, 8, 14, STONE)
    for divider in (11, 21):
        box(divider, 4, 6, divider, 8, 13, DARK)
    box(0, 4, 15, 32, 4, 15, DARK)
    box(0, 8, 15, 32, 9, 15, DARK)

    # Seawall masonry courses, patched concrete, and runoff beneath the drip edge.
    for x in range(SIZE[0]):
        if g['noise'](x, 15, 19) < 0.26:
            put(x, 2, 15, 'mossy_stone_bricks')
        if g['noise'](x, 15, 37) < 0.19:
            put(x, 1, 15, 'cracked_stone_bricks')
        if g['noise'](x, 15, 51) < 0.19:
            put(x, 5, 15, 'light_gray_terracotta')
    for x in (0, 11, 21, 32):
        box(x, 5, 15, x, 8, 15, DARK)
        for y in (3, 4):
            put(x, y, 15, 'polished_andesite')
    for x in (0, 32):
        for z in (5, 8, 11):
            box(x, 3, z, x, 7, z, DARK)

    # A raised central roof cap and distinct end-house roof profiles.
    box(1, 10, 7, 10, 10, 14, DARK)
    for x in range(12, 21):
        for z in range(5, 15):
            if x in (12, 20):
                g['stairs'](x, 10, z, 'east' if x == 12 else 'west', 'polished_andesite')
            else:
                put(x, 10, z, TRIM)
    for x in range(23, 32):
        for z in range(8, 15):
            g['slab'](x, 10, z, 'smooth_stone')
    for x, z in ((3, 9), (18, 7), (29, 10)):
        put(x, 10, z, 'polished_basalt', axis='y')
        g['slab'](x + 1, 10, z, 'polished_andesite')


def rear_access(g):
    box, put, air = g['fill'], g['put'], g['air']
    # Recesses in the rear wall open under concrete hoods. The exposed stair's rise faces the deck.
    for entry in ENTRIES:
        air(entry, 4, 0, entry + 1, 6, 2)
        box(entry - 1, 7, 0, entry + 2, 8, 2, DARK)
        for x in (entry, entry + 1):
            g['stairs'](x, 3, 0, 'south', 'stone_brick')
        for x in (entry - 1, entry + 2):
            box(x, 3, 0, x, 3, 2, STONE)
            for z in range(3):
                g['wall'](x, 4, z, 'stone_brick', north='low' if z else 'none',
                          south='low' if z < 2 else 'none')
        put(entry, 6, 2, 'sea_lantern')

    # Glazed observation recesses have a solid sill and face the landward approaches.
    for left in (9, 15, 22):
        box(left, 5, 2, left + 2, 5, 2, 'gray_stained_glass')
        box(left - 1, 4, 2, left + 3, 4, 2, DARK)
        box(left - 1, 6, 2, left + 3, 6, 2, DARK)
    for x in (2, 13, 20, 31):
        put(x, 6, 2, 'iron_bars', east=True, west=True, north=False, south=False, waterlogged=False)

    # Ready alcoves branch off the roofed gallery, leaving both running lanes clear.
    for x, bench in ((2, 7), (12, 14), (24, 26)):
        g['barrel'](x, 4, 3, 'south')
        g['barrel'](x + 1, 4, 3, 'south')
        g['stairs'](bench, 4, 3, 'south', 'polished_andesite')
        put(x, 8, 3, 'sea_lantern')
    put(16, 3, 3, 'cyan_terracotta')
    for x in (5, 10, 16, 22, 27):
        put(x, 8, 4, 'sea_lantern')


def casemate(g, x):
    box, put, air = g['fill'], g['put'], g['air']
    air(x + 2, 4, 6, x + 3, 6, 6)
    box(x + 2, 3, 6, x + 3, 3, 7, 'cyan_terracotta')
    # Inset cheeks widen one block on each side behind the outer two-block throat.
    air(x - 2, 5, 13, x + 2, 7, 13)
    air(x - 1, 5, 14, x + 1, 7, 15)
    box(x - 2, 8, 14, x + 2, 8, 15, DARK)
    for cap_x in range(x - 3, x + 4):
        g['slab'](cap_x, 10, 15, 'smooth_stone')
    for sill_x in range(x - 1, x + 2):
        g['stairs'](sill_x, 4, 15, 'north', 'polished_andesite')
    for side in (-1, 1):
        box(x + side * 3, 4, 13, x + side * 3, 7, 14, DARK)
        box(x + side * 2, 4, 15, x + side * 2, 8, 15, CONCRETE)
        inner, outer = sorted((x + side * 3, x + side * 4))
        air(inner, 5, 15, outer, 7, 15)
        for wing_x in range(inner, outer + 1):
            for y in (5, 6, 7):
                brick = 'cracked_stone_bricks' if g['noise'](wing_x, y, 61) < 0.2 else STONE
                put(wing_x, y, 14, brick)
    # Stores are left of the pad and kept clear of the right-side dismount aisle.
    g['barrel'](x - 4, 4, 7, 'east')
    g['barrel'](x - 4, 5, 7, 'east')
    put(x - 4, 4, 8, 'crafting_table')
    put(x - 4, 8, 7, 'sea_lantern')
    put(x + 4, 8, 8, 'sea_lantern')
    for floor_x in range(x - 2, x + 3):
        box(floor_x, 3, 8, floor_x, 3, 12, 'smooth_stone')


def build(path=TEMPLATE):
    g = base_namespace()
    g.update(zip(('SX', 'SY', 'SZ'), SIZE))
    g['grid'].clear()
    shell(g)
    rear_access(g)
    for x in MOUNT_X:
        casemate(g, x)
    g['serialise'](path, layout_path=None)


if __name__ == '__main__':
    build()
