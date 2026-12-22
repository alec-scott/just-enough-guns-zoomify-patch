"""Final woodland yards in the 48-block gameplay frame."""

PINE = 'spruce_planks'
OAK = 'oak_planks'
EARTH = 'packed_mud'
BAGS = 'mud_bricks'
MOSS = 'moss_block'
STONE = 'stone_bricks'
OLIVE = 'green_terracotta'
DARK = 'dark_oak_planks'


def apply(g, name):
    if name not in ('field', 'stockade'):
        return
    timber = name == 'stockade'
    ground(g, timber)
    perimeter(g, timber)
    quarters(g, timber)
    lookout(g, timber)
    batteries(g, timber)
    stores(g, timber)
    entrance(g, timber)
    skin = tokens(name)
    for key, cells in skin['positions'].items():
        for pos in cells:
            block, props, data = g['grid'][pos]
            grass = key == 'G' and block == 'minecraft:grass_block' and props == {'snowy': 'false'}
            assert (not props or grass) and not data and block != 'minecraft:air', (name, pos, block)
            g['put'](*pos, skin['baseline'][key])


def ground(g, timber):
    for (x, y, z), (block, props, data) in g['grid'].items():
        if y or props or data or 20 <= x <= 28 and 3 <= z <= 11:
            continue
        n = g['noise'](x, z, 170)
        if block.endswith(('gray_concrete', 'white_concrete', 'yellow_concrete', 'polished_andesite')):
            rut = x in (21, 26) and z >= 13 or z in (15, 18, 33, 36) or x in (4, 7, 40, 43)
            if timber and (39 <= z <= 44 or z in (12, 13)):
                paint = PINE if (x + z) % 7 else OAK
            elif rut and n < .86:
                paint = 'cobblestone' if timber else 'coarse_dirt'
            else:
                paint = ('tuff' if timber else 'rooted_dirt') if n < .25 else EARTH
            g['put'](x, 0, z, paint)
        elif z == 12 and (4 <= x <= 17 or 33 <= x <= 44):
            g['put'](x, 0, z, PINE if timber else 'coarse_dirt')


def perimeter(g, timber):
    put, fill, noise = g['put'], g['fill'], g['noise']
    for x in (0, 46):
        g['air'](x, 1, 0, x+1, 7, 47)
    g['air'](2, 1, 0, 45, 7, 1)
    for a in (2, 31):
        g['air'](a, 1, 45, a+14, 7, 47)
    for side in range(4):
        for i in range(1, 47 if side < 2 else 45):
            if side == 1 and 17 <= i <= 30:
                continue
            x, z, dx, dz = ((i, 1, 0, -1), (i, 45, 0, 1), (1, i, -1, 0), (46, i, 1, 0))[side]
            corner = x in (1, 46) and z in (1, 45)
            axis = 'x' if side < 2 else 'z'
            n = noise(x, z, 13)
            post = corner or i % 5 == 1
            brace = side != 1 or 6 <= i <= 16 or 31 <= i <= 40
            if timber:
                h = 6 if post else 4 + (i % 5 in (0, 2))
                put(x, 1, z, 'mossy_cobblestone' if n < .23 else 'cobblestone')
                fill(x, 2, z, x, h, z, 'spruce_log' if post or n < .55 else 'stripped_spruce_log', axis='y')
                if not post and h == 5:
                    put(x, h, z, DARK)
                g['slab'](x, h+1, z, 'dark_oak')
                if brace:
                    put(x+dx, 3, z+dz, 'stripped_dark_oak_log', axis=axis)
                    if post or i in (16, 40):
                        fill(x+dx, 1, z+dz, x+dx, 2, z+dz, STONE)
                        g['slab'](x+dx, 4, z+dz, 'spruce')
            else:
                put(x, 1, z, EARTH)
                put(x, 2, z, BAGS if n < .7 else EARTH)
                if post:
                    fill(x, 1, z, x, 4 if corner else 3, z, 'spruce_log', axis='y')
                elif side == 1 and i in (2, 3, 5):
                    put(x, 3, z, 'stripped_spruce_log', axis='x')
                elif i % 10 < 6:
                    g['fence'](x, 3, z, 'spruce', east=side < 2, west=side < 2,
                               north=side >= 2, south=side >= 2)
                elif n < .72:
                    g['slab'](x, 3, z, 'mud_brick')
                if brace and n < .83:
                    put(x+dx, 1, z+dz, MOSS if n < .44 else EARTH)
                    if n < .28:
                        g['slab'](x+dx, 2, z+dz, 'mud_brick')
            if corner:
                put(x, 4, z, 'ochre_froglight', axis='y')
                if not timber:
                    g['slab'](x, 5, z, 'spruce')


def quarters(g, timber):
    put, fill = g['put'], g['fill']
    for a, b in ((2, 18), (32, 45)):
        g['air'](a, 1, 2, b, 10, 12)
    for i, (a, b, back, front) in enumerate(((3, 9, 3, 10), (11, 17, 4, 11), (33, 44, 3, 11))):
        mid = (a+b)//2
        fill(a, 0, back, b, 0, front, OAK if timber else PINE)
        for z in range(back, front+1):
            for x in range(a, b+1):
                end = z in (back, front)
                if not end and x not in (a, b):
                    continue
                post = x in (a, b) and (end or z == 7)
                if post:
                    fill(x, 1, z, x, 4 if timber else 3, z, 'spruce_log', axis='y')
                    if timber:
                        put(x, 1, z, STONE)
                elif z == front and (mid <= x <= mid+1 or i == 0):
                    continue
                elif timber:
                    put(x, 1, z, 'cobblestone')
                    window = (x if end else z) % 4 in (1, 2)
                    fill(x, 2, z, x, 3, z, 'brown_stained_glass' if window else OAK)
                    put(x, 4, z, 'stripped_spruce_log', axis='x' if end else 'z')
                else:
                    put(x, 1, z, BAGS)
                    if z == back or z == front or z % 4 < 2:
                        put(x, 2, z, OLIVE if i != 1 else 'light_gray_wool')
                    put(x, 3, z, 'green_wool')
        if timber:
            fill(a+1, 4, front, b-1, 4, front, 'stripped_spruce_log', axis='x')
            gable(g, a, b, back, front)
            if i == 0:
                g['stairs'](a+1, 3, front, 'west', 'spruce', 'top')
                g['stairs'](b-1, 3, front, 'east', 'spruce', 'top')
        else:
            fly(g, a, b, back, front)
        for x in (a, b):
            g['stairs'](x, 3, front+1, 'north', 'spruce', 'top')
        if i:
            for x in range(a+1, b-1, 2):
                g['bed'](x, back+2, 'north', 'white' if i == 1 else 'green')
                g['slab'](x, 1, back+3, 'spruce')
            g['barrel'](b-1, 1, front-1)
            put(a+1, 1, front-1, 'loom', facing='south')
            if i == 1:
                put(a+1, 1, front-2, 'cauldron')
            else:
                put(b-1, 1, front-2, 'crafting_table')
                fill(a+4, 1, front-2, b-4, 1, front-2, PINE)
                for x in (a+4, b-4):
                    g['stairs'](x, 1, front-3, 'north', 'spruce')
                g['lantern'](mid, 2, front-2)
        else:
            put(4, 1, 4, 'crafting_table')
            g['barrel'](8, 1, 4)
            if timber:
                put(5, 1, 4, 'smithing_table')
                put(7, 1, 4, 'grindstone', face='floor', facing='south')
                put(4, 1, 7, 'stonecutter', facing='east')
                for z in (6, 7, 8):
                    put(8, 1, z, 'oak_log', axis='z')
                put(8, 2, 7, 'oak_log', axis='z')
            else:
                put(5, 1, 4, 'smoker', facing='south', lit=False)
                put(7, 1, 4, 'cauldron')
                fill(4, 1, 9, 6, 1, 9, PINE)
                g['lantern'](4, 2, 9)
                fill(5, 2, 4, 5, 6, 4, 'tuff_bricks')
                g['slab'](5, 7, 4, 'polished_tuff')
        if timber:
            fill(a+1, 4, 7, b-1, 4, 7, 'stripped_spruce_log', axis='x')
            g['lantern'](mid, 3, 7, True)
        else:
            g['lantern'](mid, 3, back, True)
    if not timber:
        for x in (32, 45):
            for z in range(3, 11):
                put(x, 1, z, EARTH)
                put(x, 2, z, MOSS if z % 4 else BAGS)
        fill(12, 3, 12, 16, 4, 12, 'light_gray_wool')
        put(14, 5, 12, 'light_gray_wool')
        fill(12, 2, 12, 13, 2, 12, 'light_gray_wool')
        put(13, 3, 13, 'white_wall_banner', {
            'id': 'minecraft:banner',
            'patterns': [
                {'color': 'red', 'pattern': 'minecraft:straight_cross'},
                {'color': 'white', 'pattern': 'minecraft:stripe_top'},
                {'color': 'white', 'pattern': 'minecraft:stripe_bottom'},
                {'color': 'white', 'pattern': 'minecraft:border'},
            ],
        }, facing='south')
    for x in (17, 31):
        fill(x, 1, 12, x, 3, 12, 'spruce_log', axis='y')
        put(x, 4, 12, 'ochre_froglight', axis='y')
        g['slab'](x, 5, 12, 'spruce')


def gable(g, a, b, back, front):
    for x in range(a-1, b+2):
        d = min(x-a, b-x)
        h = 5 + min(d, 4)
        for z in range(back-1, front+2):
            if z in (back, front) and h > 5:
                g['fill'](x, 5, z, x, h-1, z, OAK)
                if d == 3:
                    g['put'](x, 6, z, 'brown_stained_glass')
            if x == 10:
                g['slab'](x, 4, z, 'spruce', 'top')
            elif d == 4 or x*2 == a+b:
                g['put'](x, h, z, DARK)
                g['slab'](x, h+1, z, 'dark_oak')
            else:
                g['stairs'](x, h, z, 'east' if x*2 < a+b else 'west',
                            'spruce' if z in (back-1, front+1) else 'dark_oak')
    for x in (a, b):
        g['fill'](x, 4, back-1, x, 4, front+1, 'spruce_log', axis='z')


def fly(g, a, b, back, front):
    for x in range(a, b+1):
        d = min(x-a, b-x)
        h = 3 + min(d, 2)
        for z in range(back-1, front+2):
            if z in (back, front):
                g['fill'](x, 3, z, x, h, z, 'stripped_spruce_log', axis='x')
            cloth = 'green_wool' if d != 1 else OLIVE
            if a == 33 and d >= 2 and g['noise'](x//3, z//2, 18) < .46:
                cloth = OLIVE
            if a == 11 and 1 <= d <= 2:
                cloth = 'light_gray_wool'
            elif z in (back-1, front+1) or d == 0:
                cloth = 'brown_wool'
            g['fill'](x, h-(d in (1, 2)), z, x, h, z, cloth)
            if d >= 3 and z in (back+2, front-2):
                g['put'](x, h-1, z, 'green_wool')
        if d == 0:
            g['fill'](x, 3, back, x, 3, front, 'spruce_log', axis='z')


def lookout(g, timber):
    put, fill = g['put'], g['fill']
    g['air'](18, 20, 1, 30, 24, 13)
    for face in range(4):
        for i in range(-4, 5):
            x, z, dx, dz = ((24+i, 3, 0, -1), (24+i, 11, 0, 1),
                            (20, 7+i, -1, 0), (28, 7+i, 1, 0))[face]
            axis = 'x' if dx == 0 else 'z'
            for y in range(1, 15):
                block, props, data = g['grid'][x, y, z]
                if block.endswith(('air', 'froglight', 'iron_bars', 'glass_pane')) or data:
                    continue
                if abs(i) == 4 or timber and abs(i) == 2 and y >= 5:
                    put(x, y, z, 'spruce_log', axis='y')
                elif y in (5, 10, 14):
                    put(x, y, z, 'stripped_spruce_log', axis=axis)
                elif y < 5:
                    put(x, y, z, 'cobblestone' if timber else BAGS)
                elif abs(i) == 1 and y in (8, 12, 13):
                    put(x, y, z, 'brown_stained_glass' if timber else 'air')
                else:
                    put(x, y, z, OAK if timber else OLIVE if y >= 11 else EARTH)
            u, v = x+dx, z+dz
            if abs(i) == 4:
                fill(u, 11 if not timber else 6, v, u, 14, v, 'stripped_spruce_log', axis='y')
                g['stairs'](u, 10 if not timber else 5, v, ('south','north','east','west')[face], 'spruce', 'top')
            elif not timber and abs(i) < 2:
                for y in (9, 14):
                    g['slab'](u, y, v, 'spruce', 'top')
            elif timber:
                put(u, 10, v, 'dark_oak_log', axis=axis)
            put(u, 15, v, DARK if timber else PINE)
            put(u, 16, v, PINE if timber else BAGS)
            put(u, 19, v, 'spruce_log', axis=axis)
    for x in (19, 29):
        for z in (2, 12):
            fill(x, 15, z, x, 19, z, 'spruce_log', axis='y')
    for x in range(18, 31):
        for z in range(1, 14):
            d = min(x-18, 30-x, z-1, 13-z)
            if timber:
                h = 20 + min(d, 4)
                if d < 4:
                    facing = ('east' if x < 24 else 'west') if abs(x-24) > abs(z-7) else (
                        'south' if z < 7 else 'north')
                    g['stairs'](x, h, z, facing, 'dark_oak')
                    if d:
                        put(x, h-1, z, PINE)
                else:
                    put(x, h, z, DARK)
            else:
                h = 20 + (d >= 2)
                if not d and (x+z) % 4 == 0 and x != 18:
                    continue
                put(x, h, z, 'brown_wool' if not d else OLIVE if d < 3 or g['noise'](x//3, z//2) < .5 else 'green_wool')
                if d == 2:
                    put(x, h-1, z, 'green_wool')
    fill(19, 20, 7, 29, 20, 7, 'spruce_log', axis='x')
    fill(24, 20, 2, 24, 20, 12, 'spruce_log', axis='z')
    put(24, 20, 7, 'ochre_froglight', axis='y')
    if timber:
        fill(22, 23, 5, 26, 23, 9, PINE)
    else:
        fill(20, 21, 4, 20, 23, 4, 'spruce_log', axis='y')
        g['fence'](20, 24, 4, 'spruce')


def batteries(g, timber):
    put, fill = g['put'], g['fill']
    for lo, center, posts in ((3, 7, (3, 9, 11, 17)), (30, 40, (30, 37, 44))):
        hi = lo+14
        g['air'](lo, 5, 37, hi, 8, 44)
        for x in range(lo, hi+1):
            for z in range(37, 45):
                r = max(abs(x-center), abs(z-41))
                if z <= 40 or r <= 3:
                    put(x, 8, z, (PINE if timber else MOSS) if r == 3 else
                        (STONE if timber else EARTH) if r <= 2 else PINE)
                    if z in (37, 40, 44) or abs(x-center) == 3 or x in posts:
                        put(x, 7, z, 'spruce_log', axis='x' if z in (37, 40, 44) else 'z')
                if z in (39, 44):
                    put(x, 5, z, 'stripped_spruce_log', axis='x')
                if z >= 39 and r > 3:
                    put(x, 5, z, DARK if timber else OLIVE)
            if abs(x-center) <= 3:
                put(x, 6, 44, OAK if timber else BAGS)
                if abs(x-center) in (1, 2):
                    put(x, 7, 44, 'brown_stained_glass' if timber else OLIVE)
            if x in posts and x != 17:
                for z in (39, 44):
                    fill(x, 1, z, x, 7, z, 'spruce_log', axis='y')
                    put(x, 1, z, STONE if timber else BAGS)
                    g['stairs'](x, 5, z-1, 'south', 'spruce', 'top')
            if x not in posts and (x < 16 or x >= 30):
                fill(x, 1, 44, x, 4, 44, OAK if timber else EARTH)
                if x % 4 in (1, 2):
                    fill(x, 2, 44, x, 3, 44, 'brown_stained_glass' if timber else 'air')
        for x in range(lo, hi+1):
            if x in posts or (x-lo) % 4 == 0:
                g['stairs'](x, 6, 37, 'south', 'spruce', 'top')
                put(x, 6, 38, 'spruce_log', axis='z')
            elif timber:
                g['slab'](x, 6, 37, 'spruce', 'top')
            else:
                put(x, 7, 37, OLIVE if x % 3 else 'green_wool')
            if abs(x-center) <= 3:
                if timber:
                    put(x, 6, 45, 'stripped_spruce_log', axis='x')
                    g['stairs'](x, 7, 45, 'north', 'dark_oak')
                else:
                    if abs(x-center) in (0, 3):
                        fill(x, 3, 45, x, 5, 45, 'spruce_log', axis='y')
                    put(x, 6, 45, BAGS)
                    if x % 3:
                        g['slab'](x, 7, 45, 'mud_brick')
                for z in (41, 42, 43):
                    if abs(x-center) == 3:
                        put(x, 6, z, OAK if timber else EARTH)
        for x in (lo, hi):
            fill(x, 5, 37, x, 7, 40, DARK if timber else BAGS)
        put(center, 8, 41, 'sea_lantern')
        landing = 3 if lo == 3 else 44
        put(landing, 8, 39, PINE)
        for x in range(center-3, center+4):
            for z in (40, 44):
                if abs(x-center) in (0, 3):
                    fill(x, 5, z, x, 7, z, 'spruce_log', axis='y')
        fill(center-3, 5, 40, center+3, 5, 44, PINE if timber else BAGS)
        for x in (lo+3, lo+11):
            for z in (39, 44):
                put(x, 5, z, 'ochre_froglight', axis='y')
    gate(g, timber)


def gate(g, timber):
    put, fill = g['put'], g['fill']
    for x in (17, 30):
        fill(x, 1, 45, x, 7, 46, 'spruce_log', axis='y')
        put(x, 3, 46, 'ochre_froglight', axis='y')
        g['slab'](x, 8, 46, 'dark_oak' if timber else 'mud_brick')
        for i in range(1, 4):
            u = x + (-i if x == 17 else i)
            fill(u, 1, 46, u, 4-i//2, 46, STONE if timber else BAGS)
            if timber:
                put(u, 5-i//2, 46, 'stripped_spruce_log', axis='x')
            else:
                g['slab'](u, 5-i//2, 46, 'mud_brick')
    for x in range(18, 30):
        if x != 24:
            put(x, 5, 45, 'stripped_spruce_log', axis='x')
            put(x, 5, 46, DARK if timber else OLIVE)
        if timber:
            fill(x, 6, 45, x, 6, 46, OAK)
            put(x, 7, 45, 'spruce_log', axis='x')
            for z in (44, 46):
                g['stairs'](x, 7, z, 'south' if z == 44 else 'north', 'dark_oak')
            g['slab'](x, 8, 45, 'dark_oak')
            if x in (20, 23, 26, 28):
                put(x, 6, 46, 'air')
                put(x, 6, 45, 'air')
            elif x % 3 == 0:
                put(x, 6, 46, 'spruce_log', axis='y')
        else:
            g['slab'](x, 6, 45, 'spruce')
            put(x, 6, 46, 'green_wool' if x % 5 < 3 else 'brown_wool')



def stores(g, timber):
    put, fill, barrel, lamp = g['put'], g['fill'], g['barrel'], g['lantern']
    if timber:
        # Log cradle, sawing bench and a rack of finished boards.
        barrel(4, 1, 6, 'east')
        put(4, 2, 6, 'bookshelf')
        put(4, 1, 8, 'fletching_table')
        lamp(4, 2, 8)
        fill(8, 3, 5, 8, 3, 9, 'stripped_oak_log', axis='z')
        put(6, 1, 4, 'anvil', facing='east')
        for z in (8, 9):
            put(6, 1, z, 'brown_carpet')
        barrel(12, 1, 8, 'east')
        put(12, 2, 8, 'bookshelf')
        lamp(12, 3, 8)
    else:
        # The field kitchen has a serving hatch and a separate dry pantry.
        put(6, 1, 4, 'furnace', {'id': 'minecraft:furnace'}, facing='south', lit=False)
        barrel(8, 1, 7, 'west')
        put(8, 2, 7, 'hay_block', axis='x')
        barrel(8, 1, 6, 'west')
        put(4, 1, 6, 'water_cauldron', level=3)
        put(4, 1, 7, 'composter', level=3)
        g['stairs'](8, 1, 9, 'east', 'spruce')
        put(12, 1, 8, 'brewing_stand', {'id': 'minecraft:brewing_stand'},
            has_bottle_0=False, has_bottle_1=False, has_bottle_2=False)
        put(16, 1, 8, 'white_wool')
        lamp(16, 2, 8)
    for x in (13, 15):
        barrel(x, 1, 5, 'south')
    for x in (35, 39, 43):
        barrel(x, 1, 4, 'south')
        put(x, 2, 4, 'bookshelf' if x == 39 else 'spruce_planks')
    for z in (7, 8, 9):
        put(36, 1, z, 'brown_carpet' if timber else 'green_carpet')
    for x in (34, 43):
        barrel(x, 1, 8, 'east' if x == 34 else 'west')
        lamp(x, 2, 8)
    put(34, 1, 9, 'cartography_table')
    put(34, 2, 10, 'bookshelf')


def entrance(g, timber):
    put, fill, lamp = g['put'], g['fill'], g['lantern']
    if timber:
        # The east ladder reaches the walk behind the firing slots.
        fill(18, 6, 44, 29, 6, 45, PINE)
        g['air'](18, 7, 44, 29, 8, 45)
        for x in range(18, 30):
            put(x, 7, 46, 'stripped_spruce_log', axis='x')
            if x % 3 != 1:
                put(x, 8, 46, DARK)
            else:
                g['slab'](x, 8, 46, 'spruce')
            if x in (18, 21, 26):
                put(x, 7, 43, 'spruce_log', axis='y')
                lamp(x, 8, 43)
            put(x, 6, 43, 'stripped_spruce_log', axis='x')
        for x in (17, 30):
            fill(x, 5 if x == 17 else 1, 44, x, 8, 44, 'spruce_log', axis='y')
            u = 16 if x == 17 else 31
            fill(u, 2, 46, u, 4, 46, 'spruce_log', axis='y')
        fill(30, 1, 43, 30, 6, 43, 'ladder', facing='north', waterlogged=False)
        g['air'](30, 7, 43, 30, 8, 43)
        g['air'](29, 7, 43, 29, 8, 43)
        for x in (18, 19, 28, 29):
            g['stairs'](x, 5, 47, 'west' if x < 24 else 'east', 'spruce', 'top')
    else:
        # A shallow, striped canvas fly on twin guy frames, open in front of the alarm.
        for x in range(16, 32):
            h = 6 if x in (16, 17, 30, 31) else 7
            fill(x, h, 45, x, h, 47, 'brown_wool' if x % 4 < 2 else 'green_wool')
            if x in (16, 17, 30, 31):
                fill(x, 5, 46, x, 6, 46, 'spruce_log', axis='y')
            if x in (18, 21, 26, 29):
                put(x, 6, 47, 'brown_wool')
        for x in (16, 31):
            put(x, 5, 47, 'spruce_log', axis='x')
            lamp(x, 4, 47, True)
        for x in (17, 30):
            put(x, 7, 46, 'spruce_log', axis='y')
            g['slab'](x, 8, 46, 'spruce')


def tokens(name):
    timber = name == 'stockade'
    ground = []
    for x in range(2, 46):
        for z in range(13, 45):
            if (30 <= x <= 38 and 21 <= z <= 30 or 28 <= x <= 30 and 28 <= z <= 30
                    or z >= 37 and (x <= 17 or x >= 30)):
                continue
            # Keep wheel tracks continuous through irregular patches of ground cover.
            if x in (21, 26) or z in (15, 18, 33, 36) or x in (4, 7, 40, 43):
                continue
            patch = (17*(x//3) + 13*(z//4) + (z//3)*(x//2)) % 11
            if patch < 8 or (x*7 + z*5) % 13 < 4 or min(x, 47-x) <= 3:
                ground.append((x, 0, z))
    wall = [(x, 1, z) for x in (1, 46) for z in range(3, 44) if z % 5 != 1]
    wall += [(x, 1, 44) for x in (4, 5, 6, 7, 8, 12, 13, 14, 15, 31, 32, 33, 34, 35, 36, 38, 39, 40, 41, 42, 43)]
    if timber:
        caps = [(x, 8, 46) for x in range(18, 30) if x % 3 != 1]
        caps += [(x, 24, z) for x in range(22, 27) for z in range(5, 10)]
        caps += [(x, 5, z) for x in (1, 46) for z in range(3, 44) if z % 5 in (0, 2)]
        cloth = [(x, 5, 46) for x in (19, 20, 21, 26, 27, 28)]
    else:
        caps = [(x, 5, z) for x in (5, 7, 13, 15, 35, 42) for z in range(5, 11)]
        caps += [(x, 21, z) for x in range(20, 29) for z in range(3, 12)
                 if max(abs(x-24), abs(z-7)) == 4 and (x, z) != (20, 4)]
        cloth = [(x, 7, z) for x in (18, 19, 22, 23, 26, 27) for z in range(45, 48)]
        cloth += [(x, 4, z) for x in (4, 8, 12, 16, 34, 43) for z in range(5, 11)]
    stripe = [(x, 2, 46) for x in (14, 15, 32, 33)]
    return {'positions': {'G': ground, 'W': wall, 'C': caps, 'S': stripe, 'F': cloth},
            'baseline': {'G': EARTH, 'W': 'cobblestone' if timber else BAGS,
                         'C': DARK if timber else 'green_wool', 'S': PINE if timber else 'coarse_dirt',
                         'F': 'light_gray_wool'},
            'protected_extra': [('ROUTE', 23, 1, 45, 24, 3, 47), ('AIR', 18, 1, 45, 29, 4, 47),
                                ('AIR', 24, 5, 46, 24, 5, 47), ('AIR', 24, 5, 44, 24, 5, 44)]}
