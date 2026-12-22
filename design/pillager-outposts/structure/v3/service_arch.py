"""Freight interchange and polar station in the shared regional yard frame."""

BASE = 'polished_deepslate'
STEEL = 'polished_andesite'
OAK = 'spruce_planks'
BEAM = 'stripped_spruce_log'
BRICK = 'bricks'
COPPER = 'waxed_oxidized_cut_copper'
WHITE = 'white_concrete'
SHELL = 'smooth_quartz'
RED = 'red_concrete'
GLASS = 'gray_stained_glass'
LIGHT = 'ochre_froglight'


def apply(g, name):
    if name not in ('depot', 'polar'):
        return
    cold = name == 'polar'
    apron(g, cold)
    boundary(g, cold)
    for a, b in ((2, 18), (32, 45)):
        g['air'](a, 1, 2, b, 11, 12)
    # Remove the old suspended crane load and aerials without clearing extra sky.
    for (x, y, z), (block, _, _) in g['grid'].items():
        if z <= 13 and y >= (20 if x <= 30 else 12) and block != 'minecraft:air':
            g['put'](x, y, z, 'air')
    if cold:
        station(g)
    else:
        freight(g)
    lookout(g, cold)
    motor_pool(g, cold)
    arrival(g, cold)
    stores(g, cold)


def route_center(z, cold):
    if cold:
        return 24 if z >= 43 else 24 + min(3, (44 - z) // 2)
    return 24 if z >= 43 else 24 - min(3, (44 - z) // 2)


def tokens(name):
    cold = name == 'polar'
    ground = [(x, 0, z) for x in (*range(10, 16), *range(33, 38)) for z in range(13, 38)
              if (x <= 15 or not 21 <= z <= 30) and (cold or x != 36 or z >= 16)]
    if cold:
        ground.extend((route_center(z, cold) - 4, 0, z) for z in range(26, 40))
        yard_wall = [(x, 3, 11) for x in (*range(3, 10), *range(11, 18), *range(33, 45))
                     if x not in (5, 6, 7, 13, 14, 15, 38, 39, 40)]
        roof = [(x, 5 + (12 - z) // 2, z)
                for x in (*range(3, 10), *range(11, 18), *range(33, 45)) for z in (4, 8)]
    else:
        ground.extend((x, 0, z) for x in range(27, 30) for z in range(14, 38))
        yard_wall = [(x, 3, 11) for x in range(3, 45)
                     if (x < 18 or x >= 33) and x not in (7, 14, 35, 36, 37, 40, 41, 42)]
        roof = [(x, y, z) for x, y in ((7, 10), (14, 9), (38, 11)) for z in range(3, 12)]
    return {'positions': {'G': ground, 'W': yard_wall, 'C': roof},
            'baseline': {'G': 'calcite' if cold else 'rooted_dirt',
                         'W': 'polished_diorite' if cold else 'tuff_bricks',
                         'C': 'quartz_bricks' if cold else 'deepslate_bricks'},
            'protected_extra': [('ROUTE', 23, 1, 45, 24, 3, 47),
                                ('AIR', 20, 1, 45, 27, 3, 47),
                                ('SOLID', 17, 1, 47, 17, 1, 47),
                                ('SOLID', 24, 5, 45, 24, 5, 45),
                                ('AIR', 24, 5, 46, 24, 5, 47)]}


def arrival(g, cold):
    put, fill = g['put'], g['fill']
    for (x, y, z), (block, _, _) in g['grid'].items():
        if y == 0 and block in ('minecraft:yellow_concrete', 'minecraft:white_concrete'):
            if not cold or block == 'minecraft:yellow_concrete' or 17 <= x <= 30:
                put(x, 0, z, 'diorite' if cold else 'tuff')
        if z >= 39 and y and block in ('minecraft:yellow_concrete', 'minecraft:black_concrete'):
            put(x, y, z, RED if cold else 'polished_tuff')

    for z in range(14, 48):
        lane = route_center(z, cold)
        for x in range(18, 30):
            offset = abs(x - lane)
            n = g['noise'](x, z, 82)
            if offset in (2, 3):
                tile = ('andesite' if n < .7 else STEEL) if cold else ('cobblestone' if n < .7 else 'tuff')
            elif offset <= 4:
                tile = ('diorite' if n < .8 else 'light_gray_concrete') if cold else ('packed_mud' if n < .25 else 'polished_tuff')
            elif offset == 5:
                tile = STEEL if cold else 'stone_bricks'
            else:
                tile = 'light_gray_concrete' if cold else 'coarse_dirt'
            put(x, 0, z, tile)

    skin = tokens('polar' if cold else 'depot')
    for token, cells in skin['positions'].items():
        for p in cells:
            put(*p, skin['baseline'][token])

    if cold:
        for x, z in ((30, 44), (30, 40)):
            put(x, 1, z, STEEL)
            put(x, 2, z, RED)
        for x, z in ((18, 44), (19, 40)):
            put(x, 0, z, RED)
        fill(18, 6, 45, 19, 7, 46, WHITE)
        fill(28, 6, 45, 29, 7, 46, WHITE)
        for x in (18, 19, 28, 29):
            put(x, 7, 46, RED)
        for x in (18, 29):
            put(x, 6, 47, 'light_gray_concrete')
            put(x, 5, 47, LIGHT, axis='z')
        fill(18, 7, 45, 29, 7, 47, WHITE)
        fill(20, 8, 46, 27, 8, 47, SHELL)
        for x in (19, 28):
            put(x, 7, 47, RED)
    else:
        # Asymmetric scale canopy sits over the shoulder, outside the two-wide coastal exit.
        fill(26, 6, 43, 29, 6, 46, BEAM, axis='x')
        for x in range(26, 30):
            g['stairs'](x, 7, 43, 'south', COPPER)
        put(29, 6, 44, LIGHT, axis='y')
        for x in range(18, 24):
            g['air'](x, 8, 45, x, 8, 46)
            for z in (45, 46):
                g['slab'](x, 7, z, COPPER, 'top')
        for x in range(25, 30):
            g['slab'](x, 8, 47, COPPER, 'top')


def stores(g, cold):
    put, fill = g['put'], g['fill']
    if cold:
        for x, z in ((5, 6), (7, 6), (13, 6), (15, 6)):
            put(x, 1, z, 'red_carpet')
        for x, z in ((4, 9), (16, 9), (41, 9)):
            g['barrel'](x, 1, z, 'south')
        for x, z in ((6, 6), (14, 6), (39, 6)):
            fill(x, 5, z, x, 6, z, OAK)
            put(x, 4, z, LIGHT, axis='y')
        put(8, 1, 9, 'smoker', facing='west', lit=False)
    else:
        for x in (5, 9):
            put(x, 1, 6, 'brown_carpet')
            put(x, 1, 4, 'spruce_trapdoor', facing='north', half='top',
                open=False, powered=False, waterlogged=False)
        for x, z in ((4, 9), (9, 10)):
            g['barrel'](x, 1, z, 'south')
        for x in (5, 9):
            fill(x, 5, 7, x, 6, 7, BEAM, axis='y')
            put(x, 4, 7, LIGHT, axis='y')
        for x in (34, 39, 43):
            put(x, 0, 12, 'stone_bricks')
        for x in (36, 41):
            for z in range(12, 16):
                put(x, 0, z, 'cobblestone')


def apron(g, cold):
    put = g['put']
    for (x, y, z), (block, props, _) in g['grid'].items():
        if y or (20 <= x <= 28 and 3 <= z <= 11):
            continue
        n = g['noise'](x, z, 47)
        if block.endswith(('gray_concrete', 'polished_andesite')):
            track = (x in (4, 7, 40, 43) or z in (15, 18, 33, 36)
                     or x in (21, 26) and z > 13)
            if track and n < .88:
                tile = 'andesite' if cold else 'deepslate_tiles'
            elif cold:
                tile = 'light_gray_concrete' if n < .76 else STEEL
            else:
                tile = 'tuff' if n < .16 else 'polished_tuff'
            put(x, 0, z, tile)
        elif block.endswith(('grass_block', 'cut_sandstone', 'terracotta', 'smooth_quartz')):
            tile = WHITE if cold else 'coarse_dirt'
            put(x, 0, z, tile if n < .78 else 'diorite' if cold else 'packed_mud')
    for x in (12, 13):
        for z in range(22, 29):
            put(x, 1, z, BASE if cold else BRICK)
            if z in (22, 28):
                put(x, 2, z, RED if cold else STEEL)
            else:
                g['slab'](x, 2, z, 'smooth_quartz' if cold else COPPER)
    for a, b in ((3, 17), (33, 44)):
        for x in range(a, b+1):
            put(x, 0, 12, STEEL if cold else 'stone_bricks')
            put(x, 0, 11, BASE if x in (a, b) else OAK)


def boundary(g, cold):
    put, fill = g['put'], g['fill']
    for a in (0, 46):
        g['air'](a, 1, 0, a+1, 7, 47)
    g['air'](2, 1, 0, 45, 7, 1)
    for a in (2, 31):
        g['air'](a, 1, 45, a+14, 7, 47)
    for face in range(4):
        for i in range(1 if face < 2 else 2, 47 if face < 2 else 45):
            if face == 1 and 17 <= i <= 30:
                continue
            x, z, dx, dz = ((i, 1, 0, -1), (i, 45, 0, 1),
                            (1, i, -1, 0), (46, i, 1, 0))[face]
            pier = i % 5 == 1 or (x in (1, 46) and z in (1, 45))
            put(x, 1, z, BASE if cold else 'stone_bricks')
            if pier:
                fill(x, 2, z, x, 4, z, STEEL if cold else BRICK)
                put(x, 4, z, LIGHT if i % 15 == 1 else RED if cold else 'chiseled_stone_bricks')
                g['slab'](x, 5, z, 'smooth_quartz' if cold else COPPER)
                if face != 1:
                    fill(x+dx, 1, z+dz, x+dx, 2, z+dz, BASE if cold else 'stone_bricks')
                    g['stairs'](x+dx, 3, z+dz, ('south','north','east','west')[face],
                                'polished_andesite' if cold else 'stone_brick')
            elif cold:
                put(x, 2, z, WHITE)
                put(x, 3, z, GLASS if i % 5 in (3, 4) else SHELL)
                g['slab'](x, 4, z, 'smooth_quartz')
            else:
                if face == 1:
                    fill(x, 2, z, x, 3, z, 'stone_bricks')
                lower, upper = (4, 4) if face == 1 else (2, 3)
                fill(x, lower, z, x, upper, z, 'iron_bars', north=bool(dx), south=bool(dx),
                     west=bool(dz), east=bool(dz), waterlogged=False)
                g['slab'](x, upper+1, z, 'stone_brick')


def freight(g):
    put, fill = g['put'], g['fill']
    # Two trussed spans share a central bearing. The east hall has twin loading doors.
    for a, b, ridge in ((3, 11, 7), (11, 17, 14), (33, 44, 38)):
        fill(a, 0, 3, b, 0, 11, OAK if a < 33 else STEEL)
        for x in range(a, b+1):
            d = min(x-a, b-x)
            h = 5 + d
            for z in range(2, 13):
                if z in (3, 11):
                    fill(x, 1, z, x, h-1, z, BRICK)
                    if d in (1, 2):
                        fill(x, 2, z, x, 3, z, GLASS)
                    put(x, 5, z, BEAM, axis='x')
                    if d >= 3:
                        put(x, 6, z, 'orange_stained_glass')
                if not d and 3 <= z <= 11:
                    fill(x, 1, z, x, 4, z, BRICK)
                    if z in (5, 6, 8, 9):
                        put(x, 2, z, GLASS)
                    if z in (3, 7, 11):
                        fill(x, 1, z, x, 5, z, BEAM, axis='y')
                if z in (3, 7, 11):
                    put(x, 4, z, BEAM, axis='x')
                    if d:
                        put(x, h-1, z, OAK)
                if d and z not in (3, 7, 11):
                    put(x, h-1, z, OAK)
                if x == ridge or b-x == ridge-a:
                    put(x, h, z, COPPER)
                else:
                    g['stairs'](x, h, z, 'east' if x < ridge else 'west',
                                COPPER if z in (2, 12) or not d else 'dark_oak')
                if z == 7 and x == ridge:
                    fill(x, 5, z, x, h-1, z, BEAM, axis='y')
                    put(x, 4, z, LIGHT, axis='y')
        for x in (a, b):
            fill(x, 1, 12, x, 4, 12, BRICK)
            put(x, 1, 12, 'stone_bricks')
            put(x, 4, 12, 'chiseled_stone_bricks')
    for x in (7, 14, 36, 41):
        w = int(x > 17)
        g['air'](x-w, 1, 11, x+w, 2+w, 11)
        fill(x-w-1, 3+w, 12, x+w+1, 3+w, 12, BEAM, axis='x')
        put(x, 3+w, 11, LIGHT, axis='z')
        if w:
            for u in (x-1, x+1):
                fill(u, 0, 5, u, 0, 12, BASE)
            for z in (5, 6, 7):
                g['barrel'](x-1, 1, z, 'east')
            g['barrel'](x-1, 2, 5, 'east')
            put(x, 3, 7, 'iron_chain', axis='y', waterlogged=False)
    for x in (4, 6, 8, 10):
        g['bed'](x, 5, 'north', 'brown')
    put(4, 1, 10, 'loom', facing='east')
    put(10, 1, 10, 'cauldron')
    fill(12, 1, 7, 15, 1, 7, OAK)
    put(13, 1, 7, 'cartography_table')
    g['barrel'](12, 1, 4, 'south')
    put(15, 1, 4, 'crafting_table')
    for x in (13, 14):
        put(x, 1, 9, 'heavy_weighted_pressure_plate', power=0)
        put(x, 0, 9, STEEL)
    put(43, 1, 5, 'smithing_table')
    put(43, 1, 6, 'grindstone', facing='west', face='floor')
    put(43, 1, 7, 'stonecutter', facing='west')
    fill(16, 1, 5, 16, 8, 5, BRICK)
    put(16, 7, 5, BASE)
    g['slab'](16, 9, 5, 'stone_brick')


def station(g):
    put, fill = g['put'], g['fill']
    for a, b, door in ((3, 9, 6), (11, 17, 14), (33, 44, 39)):
        fill(a, 0, 3, b, 0, 11, OAK)
        for z in range(2, 13):
            rise = (12-z)//2
            h = 4 + rise
            for x in range(a, b+1):
                edge = x in (a, b)
                if 3 <= z <= 11 and (edge or z in (3, 11)):
                    put(x, 1, z, BASE)
                    fill(x, 2, z, x, h-1, z, WHITE)
                    if (edge and z in (6, 7, 8)) or (not edge and z == 11):
                        put(x, 2, z, GLASS)
                    if edge and z in (3, 7, 11):
                        fill(x, 2, z, x, h-1, z, STEEL)
                        put(x, 3, z, RED)
                    if z == 3 and not edge:
                        fill(x, 5, z, x, 6, z, 'light_blue_stained_glass')
                if z in (4, 8, 10):
                    fill(x, 4, z, x, h-1, z, STEEL if edge else OAK)
                    if x == door:
                        put(x, 4, z, LIGHT, axis='y')
                if z % 2 == 0 and z < 12 and not edge:
                    put(x, h-1, z, WHITE if z != 4 else OAK)
                put(x, h, z, SHELL if edge else WHITE)
                if z % 2:
                    g['slab'](x, h+1, z, 'smooth_quartz')
        g['air'](door, 1, 11, door, 2, 11)
        for x in (door-1, door+1):
            fill(x, 1, 12, x, 3, 12, STEEL)
            put(x, 3, 12, RED)
            fill(x, 1, 9, x, 3, 10, OAK)
            put(x, 2, 9, GLASS)
        put(door, 3, 12, LIGHT, axis='z')
        fill(door, 3, 9, door, 3, 11, SHELL)
        for x in range(a+1, b, 2):
            g['bed'](x, 5, 'north', 'white' if x != a+1 else 'red')
        g['barrel'](a+1, 1, 10, 'up')
        put(b-1, 1, 10, 'cauldron')
    put(4, 1, 7, 'loom', facing='east')
    put(8, 1, 7, 'crafting_table')
    fill(12, 1, 7, 12, 7, 7, BASE)
    put(12, 1, 7, 'blast_furnace', facing='east', lit=False)
    put(12, 2, 7, 'orange_stained_glass')
    put(12, 3, 7, LIGHT, axis='y')
    fill(12, 8, 7, 12, 9, 7, 'polished_deepslate_wall', up=True,
         north='none', south='none', east='none', west='none', waterlogged=False)
    put(16, 1, 7, 'smithing_table')
    fill(34, 1, 7, 37, 1, 7, 'birch_planks')
    put(35, 1, 7, 'cartography_table')
    put(36, 2, 7, 'flower_pot')
    put(43, 1, 7, 'crafting_table')
    # Cross the wind gap above head level with a covered passage.
    for x in (9, 10, 11):
        g['air'](x, 1, 8, x, 2, 8)
        put(x, 0, 8, STEEL)
        put(x, 3, 8, SHELL)
    for z in (7, 9):
        fill(10, 1, z, 10, 3, z, STEEL)
        put(10, 2, z, GLASS)


def lookout(g, cold):
    put, fill = g['put'], g['fill']
    for face in range(4):
        for i in range(-4, 5):
            x, z, dx, dz = ((24+i,3,0,-1), (24+i,11,0,1),
                            (20,7+i,-1,0), (28,7+i,1,0))[face]
            u, v = x+dx, z+dz
            for y in range(1, 15):
                block, props, data = g['grid'][x, y, z]
                if data or block.endswith(('air','froglight','stairs','slab')):
                    continue
                if abs(i) == 4:
                    tile = BASE if y < 5 else STEEL if cold else 'dark_oak_planks'
                elif y in (5, 10, 14):
                    tile = RED if cold and y == 14 else BASE
                elif abs(i) in (1, 2) and y in (7, 8, 12, 13):
                    tile = GLASS
                elif cold:
                    tile = WHITE if y > 2 else BASE
                else:
                    tile = BRICK if y < 11 else OAK
                put(x, y, z, tile)
            if abs(i) == 4:
                fill(u, 5, v, u, 14, v, SHELL if cold else BRICK)
                g['stairs'](u, 4, v, ('south','north','east','west')[face],
                            'polished_deepslate' if cold else 'stone_brick', 'top')
            elif abs(i) < 3:
                for y in (6, 11):
                    g['slab'](u, y, v, 'polished_andesite' if cold else COPPER, 'top')
            put(u, 15, v, BASE)
            put(u, 16, v, WHITE if cold else OAK)
            put(u, 19, v, STEEL if cold else 'dark_oak_planks')
            if cold or abs(i) == 3:
                fill(u, 17, v, u, 18, v, GLASS if cold else BEAM)
    for x in (23, 25):
        fill(x, 1, 12, x, 3, 12, STEEL if cold else BEAM)
        put(x, 3, 12, RED if cold else COPPER)
    put(24, 3, 12, LIGHT, axis='z')
    for x in (19, 29):
        for z in (2, 12):
            fill(x, 15, z, x, 19, z, BASE if cold else BRICK)
            put(x, 18, z, RED if cold else LIGHT)
    for x in range(18, 31):
        for z in range(1, 14):
            d = min(x-18, 30-x, z-1, 13-z)
            if cold:
                h = 20 + (d > 1)
                put(x, h, z, WHITE if d else SHELL)
                if d == 2:
                    put(x, 20, z, STEEL)
            else:
                h = 20 + min(d, 3)
                if d < 3:
                    facing = ('east' if x < 24 else 'west') if abs(x-24) > abs(z-7) else (
                        'south' if z < 7 else 'north')
                    g['stairs'](x, h, z, facing, COPPER if d == 0 else 'dark_oak')
                else:
                    put(x, h, z, COPPER if d == 3 else 'dark_oak_planks')
                if 0 < d <= 3:
                    put(x, h-1, z, OAK)
    fill(19, 20, 7, 29, 20, 7, BASE if cold else OAK)
    put(24, 20, 7, LIGHT, axis='y')
    if cold:
        fill(24, 22, 7, 24, 23, 7, BASE)
        fill(22, 23, 7, 26, 23, 7, STEEL)
        for x in (22, 26):
            put(x, 24, 7, RED)
        put(24, 24, 7, 'sea_lantern')
    else:
        for x in (21, 27):
            fill(x, 24, 5, x, 24, 9, 'stone_bricks')


def motor_pool(g, cold):
    put, fill = g['put'], g['fill']
    for lo, center, posts in ((3, 7, (3, 9, 11, 17)), (30, 40, (30, 37, 44))):
        hi = lo+14
        g['air'](lo, 5, 37, hi, 8, 44)
        for x in range(lo, hi+1):
            for z in range(37, 45):
                r = max(abs(x-center), abs(z-41))
                if z <= 40 or r <= 3:
                    put(x, 8, z, BASE if r == 3 else STEEL if cold else OAK)
                    if z in (37, 40, 44) or x in posts or r == 3:
                        put(x, 7, z, WHITE if cold else BASE)
                if z >= 39:
                    put(x, 5, z, BASE if cold else OAK)
                if r == 3 and z >= 40:
                    put(x, 6, z, GLASS if z == 44 and abs(x-center) < 3 else
                        SHELL if cold else BRICK)
                if z in (39, 44) and x in posts:
                    fill(x, 5 if x == 17 else 1, z, x, 7, z, STEEL if cold else BRICK)
                    if x != 17:
                        put(x, 1, z, BASE)
                    put(x, 5, z, RED if cold else COPPER)
            if x in posts:
                fill(x, 6, 38, x, 6, 39, BASE if cold else OAK)
                g['stairs'](x, 6, 37, 'south', 'polished_deepslate' if cold else 'spruce', 'top')
            elif cold:
                g['slab'](x, 6, 37, 'smooth_quartz', 'top')
            else:
                g['stairs'](x, 6, 38, 'south', COPPER, 'top')
            if x < 16 or x >= 30:
                for y in range(1, 5):
                    block, props, data = g['grid'][x, y, 44]
                    if not data and not props and not block.endswith('air') and x not in posts:
                        put(x, y, 44, GLASS if y == 2 else WHITE if cold else BRICK)
        for x in (lo+3, lo+11):
            for z in (39, 43):
                put(x, 5, z, LIGHT, axis='y')
        put(center, 8, 41, 'sea_lantern')
    if not cold:
        # The south turn reserves x >= 16 and the pickup backs up to z = 43.
        put(15, 1, 44, BASE)
        fill(15, 2, 44, 15, 4, 44, BRICK)
        put(15, 5, 44, COPPER)
        put(16, 5, 44, BEAM, axis='x')
        fill(11, 6, 39, 17, 6, 39, BEAM, axis='x')
        for x in range(32, 36):
            for z in range(39, 44):
                for y in range(1, 5):
                    if g['grid'][x, y, z][0].endswith(('cut_sandstone', 'terracotta')):
                        put(x, y, z, BEAM if y == 1 else OAK)
    # Two portal rings leave the lamp sightline and the switch recess open.
    for x in (17, 30):
        fill(x, 1, 45, x, 7, 46, WHITE if cold else BRICK)
        put(x, 3, 46, LIGHT, axis='z')
        put(x, 6, 46, RED if cold else 'chiseled_stone_bricks')
        g['slab'](x, 8, 46, 'smooth_quartz' if cold else COPPER)
        if cold:
            fill(x, 5, 41, x, 6, 44, STEEL)
            if x == 30:
                fill(x, 1, 41, x, 4, 41, BASE)
    for x in range(18, 30):
        if x != 24:
            put(x, 5, 45, BASE)
            put(x, 5, 46, WHITE if cold else OAK)
        if cold:
            fill(x, 6, 41, x, 6, 46, SHELL)
            put(x, 5, 41, RED if x in (18, 29) else BASE)
            put(x, 6, 46, RED if x in (18, 19, 28, 29) else WHITE)
            if x in (20, 27):
                put(x, 6, 43, LIGHT, axis='y')
        else:
            for z in (45, 46):
                put(x, 6, z, BEAM if x % 3 == 0 else 'air')
                put(x, 7, z, BEAM, axis='x')
                g['stairs'](x, 8, z, 'south' if z == 45 else 'north', COPPER)
