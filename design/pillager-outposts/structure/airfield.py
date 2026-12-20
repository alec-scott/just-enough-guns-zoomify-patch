"""Expand a fresh highland yard. All drafting coordinates are relative to the old core."""
import camps

OFFSET = (16, 0, 32)
PADS = [(8, 1, -16), (40, 1, -16)]
BAYS = [(-8, 1, 28), (56, 1, 28)]
HOMES = [(6, 1, -2), (42, 1, -2), (-6, 1, 16), (54, 1, 16)]
LAMPS = [(-10, 12, 4), (58, 12, 4)]
DARK, EDGE, METAL = 'gray_concrete', 'polished_deepslate', 'polished_andesite'
WHITE, YELLOW, ORANGE = 'white_concrete', 'yellow_concrete', 'orange_concrete'
LIGHT, GLASS = 'sea_lantern', 'cyan_stained_glass'


def apply(g):
    layout = camps.apply(g, 'highland')
    dx, _, dz = OFFSET
    g['SX'] = g['SZ'] = 80
    g['grid'] = {(x + dx, y, z + dz): state for (x, y, z), state in g['grid'].items()}

    def put(x, y, z, block, **props):
        g['put'](x + dx, y, z + dz, block, **props)

    def box(x, y, z, xx, yy, zz, block, **props):
        g['fill'](x + dx, y, z + dz, xx + dx, yy, zz + dz, block, **props)

    # Explicit air replaces terrain and foliage. Keep the old core's sky and decor unchanged.
    for x in range(-16, 64):
        for z in range(-32, 48):
            if 0 <= x < 48 and z >= 0:
                continue
            box(x, 1, z, x, 24, z, 'air')
            noise = g['noise'](x, z, 204)
            surface = 'light_gray_concrete' if noise < .77 else 'andesite' if noise < .94 else METAL
            if x % 6 == 0 or z % 6 == 0:
                surface = 'smooth_stone'
            put(x, 0, z, surface)

    # Flush crossing strips connect the original two loop roads to both apron roads.
    for x0, x1 in ((-13, 1), (46, 60)):
        for z in (13, 31):
            box(x0, 1, z, x1, 6, z + 7, 'air')
            box(x0, 0, z, x1, 0, z + 7, METAL)
            for x in range(x0, x1 + 1, 2):
                box(x, 0, z + 3, x, 0, z + 4, WHITE)

    # Low perimeter with recessed lighting, leaving two independent entry lanes to the south.
    def kerb(x, z, i):
        put(x, 1, z, EDGE)
        if i % 8 == 0:
            put(x, 2, z, METAL)
            put(x, 3, z, 'ochre_froglight')
        else:
            put(x, 2, z, 'iron_bars', north=x in (-16, 63), south=x in (-16, 63),
                east=z in (-32, 47), west=z in (-32, 47), waterlogged=False)

    for x in range(-16, 64):
        kerb(x, -32, x + 16)
        if x in (-15, -14, -3, -2, -1, 48, 49, 50, 61, 62):
            kerb(x, 47, x)
    for z in range(-31, 48):
        for x in (-16, 63):
            kerb(x, z, z + 1)

    # A short marked taxiway and landing thresholds. Inset lights leave the entire deck walkable.
    for z in range(-30, -4):
        for x in range(19, 30):
            d = abs(x - 24)
            paint = DARK
            if d == 5:
                paint = LIGHT if z % 5 == 0 else WHITE
            elif (z in (-29, -28, -7, -6) and d in (1, 3)) or (d == 0 and z % 5 < 3):
                paint = WHITE
            put(x, 0, z, paint)
    for cx, _, cz in PADS:
        for u in range(-10, 11):
            for v in range(-10, 11):
                r2 = u*u + v*v
                if r2 > 110:
                    continue
                paint = DARK if g['noise'](u, v, cx) < .9 else EDGE
                if 57 <= r2 <= 78:
                    paint = YELLOW
                if (2 <= abs(u) <= 3 and abs(v) <= 4) or (abs(u) < 2 and abs(v) <= 1):
                    paint = WHITE
                if sorted((abs(u), abs(v))) in ([0, 10], [7, 7], [4, 9]):
                    paint = LIGHT
                put(cx + u, 0, cz + v, paint)

    for cx, _, _ in BAYS:
        for z in range(-28, 48):
            # Taper by a block per row, holding eight clear columns through each lookout.
            shift = max(0, min(4, z + 5, 13 - z))
            left = -13 + shift if cx < 0 else 51 - min(shift, 2)
            right = -4 + min(shift, 2) if cx < 0 else 60 - shift
            for x in range(left, right + 1):
                u = x - cx
                paint = DARK if g['noise'](x, z, 52) < .86 else EDGE
                if x in (left, right):
                    paint = LIGHT if z % 8 == 0 else YELLOW
                elif 23 <= z <= 33:
                    if z in (23, 33) or abs(u) == 3:
                        paint = WHITE
                elif 13 <= z <= 20 or 31 <= z <= 38:
                    paint = METAL
                elif x == (left + right + 1) // 2 and z % 6 < 3:
                    paint = WHITE
                put(x, 0, z, paint)
        for z in (20, 39):
            for u in range(-2, 3):
                put(cx + u, 0, z + abs(u), YELLOW)
        # Entry booth on the core side, window toward incoming traffic, door toward the yard.
        bx = -2 if cx < 0 else 49
        for y in range(1, 5):
            for x in range(bx - 1, bx + 2):
                for z in range(40, 45):
                    if x == bx and z < 44:
                        continue
                    pillar = x != bx and z in (40, 44)
                    put(x, y, z, EDGE if pillar else GLASS if y in (2, 3) else ORANGE if y == 4 else METAL)
        box(bx - 1, 5, 39, bx + 1, 5, 45, EDGE)
        put(bx, 5, 42, LIGHT)
        put(bx, 1, 43, 'cartography_table')
        for x in (left - 1, right + 1):
            box(x, 1, 46, x, 2, 46, EDGE)
            put(x, 2, 46, ORANGE)
            put(x, 3, 46, LIGHT)
        # Supplies grouped along the outer hardstand, clear of both vehicle paths.
        for z in (-25, -19, 24, 40):
            x = -14 if cx < 0 else 62
            box(x - 1, 1, z, x, 1, z + 2, 'spruce_planks')
            for i in range(3):
                put(x, 2, z + i, 'barrel', facing='up', open=False)
            put(x - 1, 2, z, 'hay_block', axis='y')
            put(x, 3, z + 2, 'hay_block', axis='x')

    # Elevated glass lookout cabins. A ladder passes through the floor behind the central mast.
    for cx, _, cz in LAMPS:
        for u in (-2, 2):
            for v in (-2, 2):
                # Cantilever the road side from the central mast and the outer pair of legs.
                bottom = 7 if u * (cx - 24) < 0 else 1
                box(cx + u, bottom, cz + v, cx + u, 10, cz + v, EDGE)
                for y in (2, 6, 10):
                    if y >= bottom:
                        put(cx + u, y, cz + v, ORANGE)
        box(cx - 3, 7, cz - 3, cx + 3, 7, cz + 7, EDGE)
        box(cx - 3, 11, cz - 3, cx + 3, 11, cz + 7, METAL)
        for u in range(-3, 4):
            for v in range(-3, 4):
                if max(abs(u), abs(v)) == 3:
                    put(cx + u, 8, cz + v, ORANGE if u*v == 0 else DARK)
                    box(cx + u, 9, cz + v, cx + u, 10, cz + v, GLASS)
                    put(cx + u, 11, cz + v, 'ochre_froglight' if abs(u*v) == 9 else EDGE)
        box(cx, 1, cz, cx, 10, cz, METAL)
        box(cx, 1, cz + 1, cx, 8, cz + 1, 'ladder', facing='south', waterlogged=False)
        put(cx, 11, cz, ORANGE)
        put(cx, 12, cz, 'redstone_lamp', lit=False)

    layout.update(start='jeg:outpost/yard_airfield', layout='jeg:outpost/yard_airfield',
                  variant=4, variant_name='airfield', size=[80, 25, 80], core_offset=OFFSET,
                  frame='core-relative x east, y up, z south. Add core_offset before template rotation.',
                  helipads=PADS, ground_bays_north=BAYS, extra_guard_feet=HOMES, lookout_lamps=LAMPS)
    layout['secondary_gates'] = [{'x': [lo, lo + 9], 'z': 47, 'axis_x': axis}
                                 for lo, axis in ((-13, -8), (51, 56))]
    layout['turning_areas'] += [[-13, 9, 0, 22], [47, 9, 60, 22]]
    return layout
