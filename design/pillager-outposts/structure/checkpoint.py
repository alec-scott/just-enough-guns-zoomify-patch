"""Perimeter and south checkpoint for the small outpost."""


def apply(g):
    put, fill, air = g['put'], g['fill'], g['air']
    slab, stairs = g['slab'], g['stairs']
    trim = 'polished_blackstone'
    steel = 'polished_deepslate'
    olive = 'green_terracotta'
    concrete = 'light_gray_concrete'

    def grille(x, y, z, side=False):
        put(x, y, z, 'iron_bars', north=side, south=side, east=not side, west=not side, waterlogged=False)

    def panel(x, z, dx, dz, pier, opening=False):
        air(x, 1, z, x, 5, z)
        if opening:
            slab(x, 1, z, 'smooth_stone')
            return
        put(x, 1, z, steel)
        put(x, 2, z, concrete)
        if pier:
            fill(x, 2, z, x, 4, z, 'gray_concrete')
            fill(x + dx, 1, z + dz, x + dx, 2, z + dz, 'polished_andesite')
            slab(x + dx, 3, z + dz, steel)
            put(x, 5, z, steel)
        else:
            for y in (3, 4):
                grille(x, y, z, side=bool(dx))
            slab(x, 5, z, trim)

    # Keep the two low crossings in the original fence line.
    for x in range(1, 47):
        panel(x, 1, 0, -1, x in (1, 7, 13, 19, 25, 31, 34, 38, 42, 46), 35 <= x <= 37)
        if x < 13 or x > 35:
            panel(x, 45, 0, 1, x in (1, 7, 41, 46))
    for z in range(2, 45):
        panel(1, z, -1, 0, z in (7, 13, 17, 20, 26, 32, 38, 44), z in (18, 19))
        panel(46, z, 1, 0, z in (7, 13, 19, 25, 31, 37, 43))

    for x in (1, 46):
        for z in (1, 45):
            put(x, 4, z, 'ochre_froglight', axis='y')
            slab(x, 6, z, trim)

    for direction in (-1, 1):
        def col(offset):
            return 24 + direction * offset

        jamb, post, end = col(4), col(5), col(11)
        air(jamb, 1, 44, post, 7, 47)
        fill(jamb, 1, 44, post, 6, 46, 'gray_concrete')
        fill(jamb, 1, 45, end, 1, 47, steel)
        fill(post, 2, 45, end, 2, 46, concrete)
        fill(end, 2, 45, end, 5, 46, 'gray_concrete')
        fill(post, 3, 45, post, 5, 46, steel)
        fill(jamb, 1, 46, jamb, 5, 46, trim)
        put(jamb, 1, 47, 'air')
        for y in (1, 2, 3):
            put(post, y, 47, 'yellow_concrete' if y == 2 else 'black_concrete')
        put(jamb, 3, 46, 'ochre_froglight', axis='y')
        g['wall_banner'](post, 5, 47, 'south')

        # Recess a split observation slit between the projecting sill and visor.
        for i in range(6, 11):
            x = col(i)
            stairs(x, 2, 47, 'north', 'polished_andesite')
            for y in (3, 4):
                put(x, y, 45, 'gray_concrete' if y == 3 else olive)
                put(x, y, 46, steel if i == 8 else 'cyan_stained_glass')
            if i == 8 + direction:
                put(x, 4, 45, 'ochre_froglight', axis='y')
            stairs(x, 5, 47, 'north', trim, 'top')
        fill(end, 1, 47, end, 4, 47, 'polished_andesite')
        put(end, 3, 47, 'white_concrete')
        fill(jamb, 5, 45, end, 5, 46, trim)
        fill(jamb, 6, 45, end, 6, 47, olive)
        for i in range(4, 12):
            slab(col(i), 7, 45, steel)
            slab(col(i), 7, 46, steel)
        for i, paint in ((5, 'green_concrete'), (6, 'green_concrete'), (9, 'brown_terracotta'),
                         (10, 'light_gray_terracotta')):
            put(col(i), 6, 47, paint)
        put(end, 5, 47, trim)
        put(jamb, 5, 47, steel)
        slab(col(12), 6, 46, trim, 'top')

        mast = col(10)
        put(mast, 7, 46, steel)
        for y in range(8, 11):
            put(mast, y, 46, 'iron_bars', north=False, east=direction < 0 and y >= 9,
                south=False, west=False, waterlogged=False)
        if direction < 0:
            fill(mast + 1, 9, 46, mast + 2, 10, 46, 'green_wool')
            put(mast + 3, 9, 46, 'green_wool')
            put(mast + 1, 10, 46, 'gray_wool')
        else:
            put(mast, 11, 46, 'end_rod', facing='up')

    for x in range(21, 28):
        if x != 24:
            put(x, 5, 45, trim)
            put(x, 5, 46, 'yellow_concrete' if x in (22, 26) else 'black_concrete')
        slab(x, 6, 45, steel)
        slab(x, 6, 46, steel)
    put(20, 1, 47, 'bell', {'id': 'minecraft:bell'}, attachment='floor', facing='south', powered=False)
