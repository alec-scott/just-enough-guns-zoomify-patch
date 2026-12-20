"""Modern field-camp interior for jeg:outpost/yard_v1 (phase 2 visual redesign).

build_yard_v1.py calls apply(globals()) immediately before palette serialisation. apply() clears and rebuilds only
the interior it owns:

  x 2..45, z 2..44 at every height, except the gate pillar cells x 19..20 and 28..29 at z 44;
  plus the command tower's roof overhang at z 1, y >= 15.

The perimeter wall, gate, alert lamp, bell and apron outside that region are left exactly as the caller built them.
Gameplay coordinates are unchanged: tower door (24, 1, 11), the three five-step stair flights, the loot chest at
(25, 16, 6), clear guard spots, the yard loop, the gate lane x 21..27 and the three parking bays, and the switch cell
(24, 5, 44) stays air.

Art direction: a contemporary field camp. Layered gray concrete with dark deepslate and blackstone edging, olive
(green terracotta) panel bands, olive and khaki camo canvas, white road dashes, sparse yellow and black caution
paint, iron grates, warm ochre froglight work lights recessed into walls, floors and ceilings, a few pillager banners.
No weapons, no new vehicles, no entities.
"""

ROAD = [('gray_concrete', 7), ('andesite', 1)]
YARD = [('tuff', 3), ('coarse_dirt', 3), ('packed_mud', 2), ('andesite', 1)]
CAMO = [('green_wool', 6), ('green_terracotta', 2), ('brown_terracotta', 1), ('terracotta', 1)]
LIGHT = 'ochre_froglight'

# Blocks that are not full cubes: panes and bars do not connect to them.
NOT_FULL = ('air', '_slab', '_stairs', 'lantern', '_banner', 'torch', '_trapdoor', '_wall', '_fence', 'bell',
            'lightning_rod', 'iron_chain', '_carpet', '_button', '_pressure_plate', '_bed', 'chest', 'daylight_detector',
            'campfire', 'azalea', 'poppy', 'anvil', 'grindstone', 'stonecutter')


def owned(x, y, z):
    if 2 <= x <= 45 and 2 <= z <= 44:
        return not (z == 44 and x in (19, 20, 28, 29))
    return z == 1 and y >= 15 and 17 <= x <= 31


def apply(g):
    grid, put, fill, mixed = g['grid'], g['put'], g['fill'], g['mixed']
    stairs, slab, wall_banner, banner = g['stairs'], g['slab'], g['wall_banner'], g['banner']
    lantern, barrel, bed = g['lantern'], g['barrel'], g['bed']
    SY, CLEAR_TO = g['SY'], g['CLEAR_TO']
    LOOT_CHEST = g['LOOT_CHEST']

    # ------------------------------------------------------------ clear the owned region and lay the ground
    for p in [p for p in grid if owned(*p)]:
        del grid[p]
    for x in range(2, 46):
        for z in range(2, 45):
            if not owned(x, 0, z):
                continue
            put(x, 0, z, mixed(x, 0, z, YARD, 21))
            for y in range(1, CLEAR_TO + 1):
                put(x, y, z, 'air')

    def road(x0, z0, x1, z1, salt):
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                put(x, 0, z, mixed(x, 0, z, ROAD, salt))

    road(2, 13, 45, 18, 22)
    road(2, 31, 45, 36, 23)
    road(2, 13, 7, 36, 24)
    road(40, 13, 45, 36, 25)
    road(21, 12, 27, 44, 26)

    def dash(i):
        return (i // 2) % 2 == 0

    for z in range(13, 44):          # gate lane centre line, 2 on 2 off
        if dash(z):
            put(24, 0, z, 'white_concrete')
    for x in list(range(8, 21)) + list(range(28, 40)):   # loop centre lines, broken at the lane crossing
        if dash(x):
            put(x, 0, 15, 'white_concrete')
            put(x, 0, 33, 'white_concrete')
    for z in range(19, 31):
        if dash(z):
            put(4, 0, z, 'white_concrete')
            put(42, 0, z, 'white_concrete')
    for x in range(21, 28):          # stop line just inside the gate
        put(x, 0, 43, 'white_concrete')

    def hatch(cells):
        for i, (x, z) in enumerate(cells):
            put(x, 0, z, 'yellow_concrete' if i % 2 == 0 else 'black_concrete')

    def work_light_post(x, z):
        for y in (1, 2, 3):
            put(x, y, z, 'polished_deepslate_wall', up=True, north='none', east='none', south='none', west='none',
                waterlogged=False)
        put(x, 4, z, LIGHT, axis='y')

    # ------------------------------------------------------------ command tower (x 20..28, z 3..11)
    TX0, TX1, TZ0, TZ1 = 20, 28, 3, 11
    for x in range(TX0 - 1, TX1 + 2):
        for z in range(TZ0 - 1, TZ1 + 2):
            put(x, 0, z, 'polished_deepslate')
    for x in range(TX0, TX1 + 1):
        for z in range(TZ0, TZ1 + 1):
            edge = x in (TX0, TX1) or z in (TZ0, TZ1)
            corner = x in (TX0, TX1) and z in (TZ0, TZ1)
            if not edge:
                put(x, 0, z, 'polished_andesite')
                for y in range(1, 15):   # the control room reaches above the terrain clearing height
                    put(x, y, z, 'air')
                for floor in (5, 10):
                    put(x, floor, z, 'smooth_stone')
                continue
            for y in range(1, 15):
                if corner:
                    b = 'polished_deepslate'
                elif y == 1:
                    b = 'polished_deepslate'
                elif y in (5, 10):
                    b = 'green_terracotta'
                elif y in (12, 13):
                    b = 'gray_stained_glass_pane'
                elif y <= 4 or y == 14:
                    b = 'gray_concrete'
                else:
                    b = 'light_gray_concrete'
                if b.endswith('pane'):
                    put(x, y, z, b, north=False, east=False, south=False, west=False, waterlogged=False)
                else:
                    put(x, y, z, b)
    # Door with a dark frame, a cantilevered canopy and recessed work lights either side.
    for y in (1, 2):
        put(24, y, TZ1, 'air')
    for y in (1, 2, 3):
        put(23, y, TZ1, 'polished_blackstone')
        put(25, y, TZ1, 'polished_blackstone')
    put(24, 3, TZ1, 'polished_blackstone')
    for x in range(22, 27):
        slab(x, 4, TZ1 + 1, 'polished_blackstone', half='top')
    put(22, 3, TZ1, LIGHT, axis='y')
    put(26, 3, TZ1, LIGHT, axis='y')
    hatch([(x, 12) for x in range(22, 27)])
    # Narrow grated windows on the middle storey.
    for y in (7, 8):
        for p in ((24, y, TZ0), (24, y, TZ1), (TX0, y, 7), (TX1, y, 7)):
            put(*p, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
    # Stairs: three runs of five; the fifth step sits in the floor above so the landing is level.
    for i in range(1, 6):
        stairs(21, i, 11 - i, 'north', wood='polished_andesite')
        stairs(21 + i, 5 + i, 4, 'east', wood='polished_andesite')
        stairs(27, 10 + i, 4 + i, 'south', wood='polished_andesite')
    fill(21, 5, 7, 21, 5, 10, 'air')
    fill(22, 10, 4, 25, 10, 4, 'air')
    for i in range(1, 6):
        for y in range(1, i):
            put(21, y, 11 - i, 'gray_concrete')
    # Ground floor: store and plotting room. Middle: map room. Top: glazed control room.
    put(25, 0, 7, LIGHT, axis='y')
    barrel(27, 1, 4, 'up')
    barrel(27, 2, 4, 'up')
    barrel(27, 1, 5, 'up')
    put(27, 1, 9, 'green_terracotta')
    put(27, 1, 10, 'green_terracotta')
    slab(27, 2, 10, 'spruce')
    put(25, 5, 8, LIGHT, axis='y')
    put(27, 6, 9, 'cartography_table')
    barrel(27, 6, 10, 'west')
    put(26, 6, 10, 'loom', facing='north')
    put(24, 10, 8, LIGHT, axis='y')
    for z in range(6, 10):
        put(21, 11, z, 'polished_blackstone')
    put(21, 12, 6, 'daylight_detector', inverted=False, power=0)
    put(21, 12, 9, 'daylight_detector', inverted=False, power=0)
    stairs(22, 11, 7, 'east', wood='polished_andesite')
    # Open lookout deck with grated railing, the loot chest and the stair-hole guard.
    for x in range(TX0 - 1, TX1 + 2):
        for z in range(TZ0 - 1, TZ1 + 2):
            ring = x in (TX0 - 1, TX1 + 1) or z in (TZ0 - 1, TZ1 + 1)
            put(x, 15, z, 'polished_deepslate' if ring else 'smooth_stone')
            for y in range(16, 20):
                put(x, y, z, 'air')
            if ring:
                put(x, 16, z, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
    put(23, 15, 7, LIGHT, axis='y')
    fill(27, 15, 5, 27, 15, 8, 'air')
    stairs(27, 15, 9, 'south', wood='polished_andesite')
    for z in range(5, 9):
        for x in (26, 28):
            put(x, 16, z, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
    for x in (26, 27, 28):
        put(x, 16, 4, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
    put(25, 16, 6, 'chest', dict(LOOT_CHEST), facing='west', type='single', waterlogged=False)
    corners = ((TX0 - 1, TZ0 - 1), (TX1 + 1, TZ0 - 1), (TX0 - 1, TZ1 + 1), (TX1 + 1, TZ1 + 1))
    for x, z in corners:
        for y in range(16, 20):
            put(x, y, z, 'gray_concrete')
    # Olive fascia band, flat roof with a thin dark cantilevered rim, recessed deck lights.
    for x in range(TX0 - 1, TX1 + 2):
        for z in range(TZ0 - 1, TZ1 + 2):
            ring = x in (TX0 - 1, TX1 + 1) or z in (TZ0 - 1, TZ1 + 1)
            if ring and (x, z) not in corners:
                put(x, 19, z, 'green_terracotta')
            put(x, 20, z, 'gray_concrete')
            if ring:
                slab(x, 21, z, 'polished_deepslate')
    for x in range(TX0 - 2, TX1 + 3):
        for z in range(TZ0 - 2, TZ1 + 3):
            if x in (TX0 - 2, TX1 + 2) or z in (TZ0 - 2, TZ1 + 2):
                slab(x, 20, z, 'polished_blackstone', half='top')
    for x, z in ((21, 4), (27, 4), (21, 10), (27, 10), (24, 7)):
        put(x, 20, z, LIGHT, axis='y')
    # Roof plant: an aerial mast, a whip aerial, a sensor panel and an olive equipment box.
    for y in (21, 22, 23):
        put(21, y, 4, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
    put(21, 24, 4, 'lightning_rod', facing='up', powered=False, waterlogged=False)
    put(27, 21, 10, 'iron_chain', axis='y', waterlogged=False)
    put(27, 22, 10, 'iron_chain', axis='y', waterlogged=False)
    put(27, 23, 10, 'lightning_rod', facing='up', powered=False, waterlogged=False)
    put(26, 21, 4, 'light_gray_concrete')
    put(26, 22, 4, 'daylight_detector', inverted=False, power=0)
    fill(22, 21, 9, 23, 21, 10, 'green_terracotta')
    put(22, 22, 9, 'iron_trapdoor', facing='north', half='bottom', open=False, powered=False, waterlogged=False)
    put(23, 22, 9, 'iron_trapdoor', facing='north', half='bottom', open=False, powered=False, waterlogged=False)
    # Pillager banners on solid wall beside the middle-storey windows, one per face.
    wall_banner(22, 8, TZ0 - 1, 'north')
    wall_banner(26, 8, TZ1 + 1, 'south')
    wall_banner(TX0 - 1, 8, 9, 'west')
    wall_banner(TX1 + 1, 8, 5, 'east')

    # ------------------------------------------------------------ barracks: two olive camo field tents (x 3..15)
    for t, x0 in enumerate((3, 10)):
        for x in range(x0, x0 + 6):
            for z in range(3, 12):
                put(x, 0, z, 'spruce_planks')
        for z in range(3, 12):
            end = z in (3, 11)
            for u in range(6):
                x = x0 + u
                cells = {0: (1, 2), 5: (1, 2), 1: (3,), 4: (3,)}.get(u, (4,))
                for y in cells:
                    put(x, y, z, mixed(x, y, z, CAMO, 30 + t))
                if end:
                    inner = {0: (), 5: (), 1: (1, 2), 4: (1, 2)}.get(u, (1, 2, 3))
                    for y in inner:
                        put(x, y, z, mixed(x, y, z, CAMO, 32 + t))
                if u in (0, 5):
                    put(x, 3, z, 'green_carpet')
        for y in (1, 2):   # door flap open at the south end
            put(x0 + 2, y, 11, 'air')
            put(x0 + 3, y, 11, 'air')
        for z in (5, 8):
            bed(x0 + 1, z, 'north', colour='green' if (z + t) % 2 else 'brown')
            bed(x0 + 4, z, 'north', colour='brown' if (z + t) % 2 else 'green')
        lantern(x0 + 2, 3, 7, hanging=True)
        if t == 0:
            barrel(x0 + 1, 1, 10, 'east')
            barrel(x0 + 4, 1, 10, 'west')
            wall_banner(x0 + 1, 2, 12, 'south')
        else:
            put(x0 + 1, 1, 10, 'crafting_table')
            barrel(x0 + 4, 1, 10, 'west')
    # Pallet stacks between the tents and beside the tower.
    for x, z, h in ((9, 4, 2), (9, 5, 1), (9, 9, 1), (17, 5, 2), (18, 5, 1), (17, 6, 1), (17, 9, 1)):
        put(x, 1, z, 'spruce_planks' if (x + z) % 2 else 'green_terracotta')
        if h == 2:
            put(x, 2, z, 'green_terracotta' if (x + z) % 2 else 'spruce_planks')
    slab(18, 2, 5, 'spruce')
    barrel(18, 1, 9, 'up')

    # ------------------------------------------------------------ modular depot (x 33..44, z 3..11)
    DX0, DX1, DZ0, DZ1 = 33, 44, 3, 11
    for x in range(DX0, DX1 + 1):
        for z in range(DZ0, DZ1 + 1):
            put(x, 0, z, 'smooth_stone')
            edge = x in (DX0, DX1) or z in (DZ0, DZ1)
            corner = x in (DX0, DX1) and z in (DZ0, DZ1)
            seam = x in (38, 39) and z in (DZ0, DZ1)   # the joint between the two container modules
            for y in range(1, 5):
                if corner or seam and y in (1, 4):
                    put(x, y, z, 'polished_deepslate')
                elif edge:
                    rib = (x + z) % 3 == 0
                    put(x, y, z, 'polished_deepslate' if y == 1 else 'gray_concrete' if y == 4
                        else 'brown_terracotta' if rib else 'green_terracotta')
            if edge:
                slab(x, 5, z, 'polished_blackstone')
            else:
                put(x, 5, z, 'gray_concrete')
    for z in (5, 8):     # grated vents in the end walls
        put(DX0, 3, z, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
        put(DX1, 3, z, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
    for x in (38, 39):   # roller-door bay with the shutter rolled up
        put(x, 1, DZ1, 'air')
        put(x, 2, DZ1, 'air')
        put(x, 3, DZ1, 'iron_trapdoor', facing='south', half='top', open=False, powered=False, waterlogged=False)
    hatch([(37, 12), (38, 12), (39, 12), (40, 12)])
    put(36, 5, 7, LIGHT, axis='y')
    put(41, 5, 7, LIGHT, axis='y')
    put(37, 3, DZ1, LIGHT, axis='y')
    put(40, 3, DZ1, LIGHT, axis='y')
    for x in range(34, 44):
        if x in (38, 39):
            continue
        barrel(x, 1, 4, 'south')
        if x % 2:
            barrel(x, 2, 4, 'up')
        else:
            put(x, 2, 4, 'green_terracotta')
    for z in (6, 7):
        slab(34, 1, z, 'spruce')
        put(43, 1, z, 'green_terracotta')
        slab(43, 2, z, 'spruce')
    put(34, 2, 6, 'air')
    put(36, 1, 8, 'cartography_table')
    put(41, 1, 8, 'loom', facing='west')
    wall_banner(35, 2, DZ1 + 1, 'south')

    # Generator set and fuel drums between the tower and the depot.
    fill(30, 1, 5, 31, 1, 6, 'green_terracotta')
    put(31, 2, 5, 'iron_trapdoor', facing='east', half='bottom', open=False, powered=False, waterlogged=False)
    put(31, 2, 6, 'iron_trapdoor', facing='east', half='bottom', open=False, powered=False, waterlogged=False)
    put(30, 2, 6, 'iron_trapdoor', facing='west', half='bottom', open=False, powered=False, waterlogged=False)
    put(30, 2, 5, 'lightning_rod', facing='up', powered=False, waterlogged=False)
    put(30, 0, 5, 'polished_deepslate')
    put(31, 0, 5, 'polished_deepslate')
    put(30, 0, 6, 'polished_deepslate')
    put(31, 0, 6, 'polished_deepslate')
    barrel(30, 1, 9, 'up')
    barrel(31, 1, 9, 'up')
    barrel(30, 2, 9, 'up')

    # ------------------------------------------------------------ fenced pen (x 9..18, z 21..29): iron grates, camo net
    AX0, AX1, AZ0, AZ1 = 9, 18, 21, 29
    for x in range(AX0, AX1 + 1):
        for z in range(AZ0, AZ1 + 1):
            rim = x in (AX0, AX1) or z in (AZ0, AZ1)
            put(x, 0, z, 'polished_andesite' if rim else 'grass_block', **({} if rim else {'snowy': False}))
            if rim:
                post = (x in (AX0, AX1) and z in (AZ0, AZ1)) or ((x - AX0) % 3 == 0 and z in (AZ0, AZ1)) \
                    or ((z - AZ0) % 4 == 0 and x in (AX0, AX1))
                for y in range(1, 4):
                    if post:
                        put(x, y, z, 'polished_deepslate')
                    else:
                        put(x, y, z, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
                slab(x, 4, z, 'polished_deepslate')
            elif (x + 2 * z) % 3:
                put(x, 4, z, mixed(x, 4, z, [('green_wool', 3), ('brown_wool', 1), ('green_terracotta', 1)], 40))
    for x in (13, 14):
        put(x, 1, AZ1, 'air')
        put(x, 2, AZ1, 'air')
        put(x, 3, AZ1, 'polished_blackstone')
    put(13, 4, 25, 'green_wool')
    lantern(13, 3, 25, hanging=True)
    put(11, 1, 23, 'note_block', instrument='harp', note=0, powered=False)
    put(16, 1, 27, 'hay_block', axis='y')
    put(16, 1, 23, 'flowering_azalea')
    put(11, 1, 27, 'poppy')

    # ------------------------------------------------------------ briefing pad (x 30..38, z 21..29)
    for x in range(30, 39):
        for z in range(21, 30):
            rim = x in (30, 38) or z in (21, 29)
            put(x, 0, z, 'polished_deepslate' if rim else 'light_gray_concrete' if (x + z) % 2 else 'gray_concrete')
    for x in range(32, 37):
        put(x, 0, 23, 'white_concrete')
        put(x, 0, 27, 'white_concrete')
    for x, z in ((31, 22), (37, 22)):
        for y in (1, 2, 3):
            put(x, y, z, 'polished_deepslate_wall', up=True, north='none', east='none', south='none', west='none',
                waterlogged=False)
        banner(x, 4, z, 0)
    put(34, 1, 25, 'cartography_table')
    slab(33, 1, 25, 'polished_blackstone', half='top')
    slab(35, 1, 25, 'polished_blackstone', half='top')
    stairs(34, 1, 26, 'south', wood='polished_andesite')

    # ------------------------------------------------------------ motor pool bays (A x 3..9, B x 11..17; z 37..44)
    for bx0, kind in ((3, 'tools'), (11, 'spares')):
        for x in range(bx0, bx0 + 7):
            for z in range(37, 45):
                lane_line = x in (bx0, bx0 + 6)
                put(x, 0, z, 'white_concrete' if lane_line else
                    'gray_concrete' if (x * 7 + z * 3) % 11 == 0 else 'light_gray_concrete')
        hatch([(x, 37) for x in range(bx0 + 1, bx0 + 6)])
        for x in (bx0, bx0 + 6):
            for z in (37, 44):
                for y in range(1, 5):
                    put(x, y, z, 'yellow_concrete' if z == 37 and y == 1 else
                        'black_concrete' if z == 37 and y == 2 else 'polished_deepslate')
        for x in range(bx0, bx0 + 7):
            for z in range(37, 45):
                rim = x in (bx0, bx0 + 6) or z in (37, 44)
                if rim:
                    slab(x, 5, z, 'polished_blackstone')
                else:
                    put(x, 5, z, mixed(x, 5, z, CAMO, 41 + bx0))
        put(bx0 + 3, 5, 40, LIGHT, axis='y')
        if kind == 'tools':
            put(bx0 + 1, 1, 44, 'anvil', facing='east')
            put(bx0 + 2, 1, 44, 'grindstone', face='floor', facing='south')
            put(bx0 + 3, 1, 44, 'iron_trapdoor', facing='north', half='bottom', open=True, powered=False, waterlogged=False)
            barrel(bx0 + 5, 1, 44, 'up')
            barrel(bx0 + 5, 2, 44, 'up')
        else:
            put(bx0 + 1, 1, 44, 'coal_block')
            put(bx0 + 2, 1, 44, 'coal_block')
            put(bx0 + 1, 2, 44, 'coal_block')
            put(bx0 + 4, 1, 44, 'green_terracotta')
            put(bx0 + 5, 1, 44, 'green_terracotta')
            slab(bx0 + 4, 2, 44, 'spruce')
            barrel(bx0 + 5, 2, 44, 'up')
    # Supply pallets in the gap beside bay B.
    barrel(18, 1, 39, 'up')
    put(18, 1, 40, 'green_terracotta')
    put(18, 1, 41, 'green_terracotta')
    put(18, 2, 40, 'green_terracotta')
    slab(18, 1, 42, 'spruce')

    # ------------------------------------------------------------ maintenance shed (x 30..44, z 37..44)
    for x in range(30, 45):
        for z in range(37, 45):
            put(x, 0, z, 'polished_andesite' if x < 36 or z > 42 else 'gray_concrete')
    hatch([(x, 37) for x in range(36, 43)])
    for z in range(37, 45):
        for y in range(1, 5):
            put(44, y, z, 'polished_deepslate' if y == 1 else 'green_terracotta' if y == 3 else 'gray_concrete')
    for x in range(30, 45):
        for y in range(1, 5):
            put(x, y, 44, 'polished_deepslate' if y == 1 else 'green_terracotta' if y == 3 else 'gray_concrete')
    for z in (39, 41):
        put(44, 3, z, 'iron_bars', north=False, east=False, south=False, west=False, waterlogged=False)
    for x, z in ((30, 37), (37, 37), (30, 44), (37, 44), (44, 37), (44, 44)):
        for y in range(1, 5):
            put(x, y, z, 'polished_blackstone')
    for x in range(30, 45):
        for z in range(37, 45):
            rim = x == 30 or z == 37
            if rim:
                slab(x, 5, z, 'polished_blackstone')
            else:
                put(x, 5, z, 'gray_concrete')
    for x, z in ((33, 40), (39, 39), (39, 42), (43, 40)):
        put(x, 5, z, LIGHT, axis='y')
    put(43, 1, 38, 'smithing_table')
    put(43, 1, 39, 'blast_furnace', {'id': 'minecraft:blast_furnace'}, facing='west', lit=False)
    put(43, 1, 40, 'anvil', facing='north')
    put(43, 1, 41, 'stonecutter', facing='west')
    put(43, 1, 42, 'grindstone', face='floor', facing='west')
    put(42, 1, 43, 'crafting_table')
    barrel(40, 1, 43, 'up')
    barrel(39, 1, 43, 'north')
    put(31, 1, 43, 'heavy_weighted_pressure_plate', power=0)
    # A turretless olive hull on stands under a chain hoist: the existing static repair prop, repainted.
    for x in range(32, 36):
        for z in range(39, 43):
            put(x, 1, z, 'polished_blackstone' if z in (39, 42) else 'green_terracotta')
    for x in range(32, 36):
        put(x, 2, 40, 'green_terracotta')
        put(x, 2, 41, 'green_terracotta')
    slab(33, 3, 40, 'polished_blackstone')
    slab(34, 3, 41, 'polished_blackstone')
    put(33, 4, 41, 'iron_chain', axis='y', waterlogged=False)
    put(33, 3, 41, 'iron_chain', axis='y', waterlogged=False)

    # ------------------------------------------------------------ work-light poles on the verges
    for x, z in ((17, 12), (31, 12), (19, 37), (29, 37), (8, 24), (39, 24), (8, 30), (39, 30), (30, 21), (38, 29)):
        work_light_post(x, z)

    # ------------------------------------------------------------ connect panes and grates to their neighbours
    def full(p):
        cell = grid.get(p)
        if cell is None:
            return False
        n = cell[0]
        return n.endswith(('_pane', 'iron_bars')) or not any(s in n for s in NOT_FULL)

    for (x, y, z), (n, props, data) in list(grid.items()):
        if owned(x, y, z) and (n.endswith('_pane') or n == 'minecraft:iron_bars'):
            sides = {'north': (x, y, z - 1), 'south': (x, y, z + 1), 'east': (x + 1, y, z), 'west': (x - 1, y, z)}
            for d, q in sides.items():
                props[d] = 'true' if full(q) else 'false'

    # ------------------------------------------------------------ manifest
    layout = g.get('layout')
    if isinstance(layout, dict):
        layout['interior'] = 'field_camp_v2'
        layout['buildings'] = {
            'bunks': [[3, 0, 3], [15, 4, 11]], 'store': [[DX0, 0, DZ0], [DX1, 5, DZ1]],
            'allay_yard': [[AX0, 0, AZ0], [AX1, 4, AZ1]], 'banner_courtyard': [[30, 0, 21], [38, 4, 29]],
            'workshop': [[30, 0, 37], [44, 5, 44]],
        }
        layout['tower'] = dict(layout.get('tower', {}), bounds=[[TX0 - 2, 0, TZ0 - 2], [TX1 + 2, SY - 1, TZ1 + 2]])
