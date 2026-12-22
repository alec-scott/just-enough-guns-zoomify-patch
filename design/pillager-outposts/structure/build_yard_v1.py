"""Builds jeg:outpost/yard_v1, the 48 x 48 pillager compound, as a structure template and a layout manifest.

Run:  python -I design/pillager-outposts/structure/build_yard_v1.py
Then: python -I design/pillager-outposts/structure/verify_yard_v1.py

Local frame: x east, z south, y up; y = 0 is the surface floor (feet stand at y = 1). The gate opens south (+Z) at
x = 24. Nothing in the template is an entity, a command block or a spawner. Unlisted positions are structure void:
inside the compound the template clears terrain up to CLEAR_TO; above that only the buildings are written.
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import nbt  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
PACK = os.path.join(ROOT, 'src', 'main', 'resources', 'resourcepacks', 'outposts')
TEMPLATE = os.path.join(PACK, 'data', 'jeg', 'structure', 'outpost', 'yard_v1.nbt')
LAYOUT = os.path.join(HERE, 'yard_v1.layout.json')

DATA_VERSION = 4790  # 26.1.2 world_version (client jar version.json)
SX, SY, SZ = 48, 25, 48
CLEAR_TO = 12
LAYOUT_VERSION = 1

OMINOUS = {
    'components': {'minecraft:rarity': 'uncommon',
                   'minecraft:item_name': {'translate': 'block.minecraft.ominous_banner'}},
    'patterns': [{'color': c, 'pattern': 'minecraft:' + p} for c, p in (
        ('cyan', 'rhombus'), ('light_gray', 'stripe_bottom'), ('gray', 'stripe_center'), ('light_gray', 'border'),
        ('black', 'stripe_middle'), ('light_gray', 'half_horizontal'), ('light_gray', 'circle'), ('black', 'border'))],
    'id': 'minecraft:banner',
}
LOOT_CHEST = {'LootTable': 'minecraft:chests/pillager_outpost', 'id': 'minecraft:chest'}

grid = {}


def put(x, y, z, name, nbt_data=None, **props):
    if not (0 <= x < SX and 0 <= y < SY and 0 <= z < SZ):
        raise ValueError(f'{name} at {(x, y, z)} is outside the template')
    grid[(x, y, z)] = ('minecraft:' + name, {k: str(v).lower() for k, v in props.items()}, nbt_data)


def fill(x0, y0, z0, x1, y1, z1, name, **props):
    for x in range(min(x0, x1), max(x0, x1) + 1):
        for y in range(min(y0, y1), max(y0, y1) + 1):
            for z in range(min(z0, z1), max(z0, z1) + 1):
                put(x, y, z, name, **props)


def air(x0, y0, z0, x1, y1, z1):
    fill(x0, y0, z0, x1, y1, z1, 'air')


def noise(x, z, salt=0):
    h = (x * 73856093) ^ (z * 19349663) ^ (salt * 83492791)
    h = (h ^ (h >> 13)) * 0x5bd1e995 & 0xffffffff
    return ((h ^ (h >> 15)) & 0xffff) / 0xffff


def mixed(x, y, z, choices, salt=0):
    """A deterministic pick from [(name, weight)] at this column."""
    total = sum(w for _, w in choices)
    r = noise(x + y * 31, z, salt) * total
    for name, w in choices:
        r -= w
        if r <= 0:
            return name
    return choices[-1][0]


def stairs(x, y, z, facing, wood='dark_oak', half='bottom', shape='straight'):
    put(x, y, z, wood + '_stairs', facing=facing, half=half, shape=shape, waterlogged=False)


def slab(x, y, z, kind='dark_oak', half='bottom'):
    put(x, y, z, kind + '_slab', type=half, waterlogged=False)


def fence(x, y, z, wood='dark_oak', **sides):
    props = {d: sides.get(d, False) for d in ('north', 'east', 'south', 'west')}
    put(x, y, z, wood + '_fence', waterlogged=False, **props)


def wall(x, y, z, kind='cobblestone', up=True, **sides):
    props = {d: sides.get(d, 'none') for d in ('north', 'east', 'south', 'west')}
    put(x, y, z, kind + '_wall', up=up, waterlogged=False, **props)


def lantern(x, y, z, hanging=False):
    put(x, y, z, 'lantern', hanging=hanging, waterlogged=False)


def wall_torch(x, y, z, facing):
    put(x, y, z, 'wall_torch', facing=facing)


def wall_banner(x, y, z, facing):
    put(x, y, z, 'white_wall_banner', OMINOUS, facing=facing)


def banner(x, y, z, rotation):
    put(x, y, z, 'white_banner', OMINOUS, rotation=rotation)


def log(x, y, z, axis='y', wood='dark_oak'):
    put(x, y, z, wood + '_log', axis=axis)


def barrel(x, y, z, facing='up'):
    put(x, y, z, 'barrel', {'id': 'minecraft:barrel'}, facing=facing, open=False)


def bed(x, z, facing, colour='red', y=1):
    dx, dz = {'north': (0, -1), 'south': (0, 1), 'east': (1, 0), 'west': (-1, 0)}[facing]
    put(x, y, z, colour + '_bed', {'id': 'minecraft:bed'}, facing=facing, part='foot', occupied=False)
    put(x + dx, y, z + dz, colour + '_bed', {'id': 'minecraft:bed'}, facing=facing, part='head', occupied=False)


def post_lantern(x, z, height=2, kind='cobblestone'):
    for y in range(1, height + 1):
        wall(x, y, z, kind, up=True)
    lantern(x, height + 1, z)


# ---------------------------------------------------------------- ground and clearing
air(0, 1, 0, SX - 1, CLEAR_TO, SZ - 1)
for x in range(SX):
    for z in range(SZ):
        inside = 2 <= x <= 45 and 2 <= z <= 44
        if inside:
            put(x, 0, z, mixed(x, 0, z, [('coarse_dirt', 3), ('tuff', 2), ('dirt', 1), ('packed_mud', 1)], 1))
        elif noise(x, z, 2) < 0.12:
            put(x, 0, z, 'coarse_dirt')
        else:
            put(x, 0, z, 'grass_block', snowy=False)


def road(x0, z0, x1, z1, salt):
    for x in range(x0, x1 + 1):
        for z in range(z0, z1 + 1):
            put(x, 0, z, mixed(x, 0, z, [('dirt_path', 4), ('tuff', 3), ('coarse_dirt', 1)], salt))


road(2, 13, 45, 18, 3)     # north leg of the yard loop
road(2, 31, 45, 36, 4)     # south leg
road(2, 13, 7, 36, 5)      # west leg
road(40, 13, 45, 36, 6)    # east leg
road(21, 13, 27, 47, 7)    # gate lane, straight from the apron to the tower door
for x in range(22, 27):
    put(x, 0, 12, 'dirt_path')

# ---------------------------------------------------------------- perimeter (broken stone and timber)
def perimeter_column(x, z, along):
    if (x, z) in gate_gap:
        return
    post = (x + z) % 6 == 0
    breach = (along == 'x' and 18 <= z <= 19 and x == 1) or (along == 'z' and z == 1 and 35 <= x <= 37)
    low = mixed(x, 1, z, [('cobblestone', 5), ('mossy_cobblestone', 2), ('andesite', 1)], 8)
    if breach:
        put(x, 1, z, 'cobblestone_slab', type='bottom', waterlogged=False)
        return
    put(x, 1, z, low)
    if post:
        for y in range(2, 5):
            log(x, y, z)
        lantern(x, 5, z) if (x + z) % 12 == 0 else None
        return
    worn = noise(x, z, 9) < 0.18
    put(x, 2, z, 'cobblestone' if not worn else 'mossy_cobblestone')
    if noise(x, z, 10) > 0.25:
        if along == 'x':
            fence(x, 3, z, north=True, south=True)
        else:
            fence(x, 3, z, east=True, west=True)


gate_gap = {(x, 45) for x in range(21, 28)}
for x in range(1, 47):
    perimeter_column(x, 1, 'z')
    perimeter_column(x, 45, 'z')
for z in range(2, 45):
    perimeter_column(1, z, 'x')
    perimeter_column(46, z, 'x')

# Gate: two stone towers, a log header with the alert lamp in the middle, banners facing the approach.
for gx in (19, 20, 28, 29):
    for gz in (44, 45, 46):
        for y in range(1, 7):
            corner = gx in (19, 29) and gz in (44, 46)
            put(gx, y, gz, 'dark_oak_log' if corner else 'stone_bricks', **({'axis': 'y'} if corner else {}))
    put(gx, 7, 44, 'stone_brick_wall', up=True, north='none', east='none', south='none', west='none', waterlogged=False)
    put(gx, 7, 46, 'stone_brick_wall', up=True, north='none', east='none', south='none', west='none', waterlogged=False)
air(21, 1, 44, 27, 4, 47)
for x in range(20, 29):
    if x != 24:
        log(x, 5, 45, axis='x')
put(24, 5, 45, 'redstone_lamp', lit=False)
air(24, 5, 44, 24, 5, 44)   # the alert switch goes here (a redstone block lights the lamp)
for x in range(21, 28):
    slab(x, 6, 45, 'stone_brick')
wall_banner(20, 5, 47, 'south')
wall_banner(28, 5, 47, 'south')
wall_torch(19, 3, 47, 'south')
put(20, 0, 47, 'polished_andesite')
put(20, 1, 47, 'bell', {'id': 'minecraft:bell'}, attachment='floor', facing='south', powered=False)
wall_torch(29, 3, 47, 'south')
lantern(20, 7, 45)
lantern(28, 7, 45)

# ---------------------------------------------------------------- watchtower (x 20..28, z 3..11, deck y 15)
TX0, TX1, TZ0, TZ1 = 20, 28, 3, 11
for x in range(TX0, TX1 + 1):
    for z in range(TZ0, TZ1 + 1):
        edge = x in (TX0, TX1) or z in (TZ0, TZ1)
        corner = x in (TX0, TX1) and z in (TZ0, TZ1)
        put(x, 0, z, 'cobblestone')
        for y in range(1, 15):
            if corner:
                log(x, y, z)
            elif edge:
                put(x, y, z, mixed(x, y, z, [('cobblestone', 4), ('mossy_cobblestone', 1)], 11) if y <= 4
                    else 'dark_oak_planks' if y not in (5, 10) else 'stripped_dark_oak_log',
                    **({'axis': 'x' if z in (TZ0, TZ1) else 'z'} if y in (5, 10) and not corner else {}))
            else:
                put(x, y, z, 'air')
        if not edge:
            for floor in (5, 10):
                put(x, floor, z, 'spruce_planks')
# Door and windows
air(24, 1, TZ1, 24, 2, TZ1)
stairs(24, 0, TZ1 + 1, 'north', wood='cobblestone')
for y in (7, 8, 12, 13):
    air(24, y, TZ0, 24, y, TZ0)
    air(24, y, TZ1, 24, y, TZ1)
    air(TX0, y, 7, TX0, y, 7)
    air(TX1, y, 7, TX1, y, 7)
for y in (2, 3):
    air(TX0, y, 5, TX0, y, 5)
    air(TX1, y, 8, TX1, y, 8)
# Stairs: three runs of five; the fifth step sits in the floor above so the landing is level.
for i in range(1, 6):
    stairs(21, i, 11 - i, 'north', wood='spruce')
    stairs(21 + i, 5 + i, 4, 'east', wood='spruce')
    stairs(27, 10 + i, 4 + i, 'south', wood='spruce')
air(21, 5, 7, 21, 5, 10)
air(22, 10, 4, 25, 10, 4)
for i in range(1, 6):   # fill under the first run so it reads as a solid flight
    for y in range(1, i):
        put(21, y, 11 - i, 'spruce_planks')
# Deck, railing, roof posts and roof
for x in range(TX0 - 1, TX1 + 2):
    for z in range(TZ0 - 1, TZ1 + 2):
        put(x, 15, z, 'dark_oak_planks')
        for y in range(16, 20):
            put(x, y, z, 'air')
air(27, 15, 5, 27, 15, 8)
stairs(27, 15, 9, 'south', wood='spruce')
for x in range(TX0 - 1, TX1 + 2):
    for z in (TZ0 - 1, TZ1 + 1):
        fence(x, 16, z, east=x < TX1 + 1, west=x > TX0 - 1)
for z in range(TZ0, TZ1 + 1):
    for x in (TX0 - 1, TX1 + 1):
        fence(x, 16, z, north=True, south=True)
for x, z in ((TX0 - 1, TZ0 - 1), (TX1 + 1, TZ0 - 1), (TX0 - 1, TZ1 + 1), (TX1 + 1, TZ1 + 1)):
    for y in range(16, 20):
        log(x, y, z)
# Stair-hole rail on the deck, open only at the south end where the flight arrives.
for z in range(5, 9):
    fence(26, 16, z, north=True, south=z < 8)
    fence(28, 16, z, north=True, south=z < 8)
fence(26, 16, 4, east=True, south=True)
fence(27, 16, 4, east=True, west=True)
fence(28, 16, 4, west=True, south=True)
for step, (x0, z0, x1, z1) in enumerate(((TX0 - 2, TZ0 - 2, TX1 + 2, TZ1 + 2), (TX0, TZ0, TX1, TZ1),
                                         (TX0 + 2, TZ0 + 2, TX1 - 2, TZ1 - 2))):
    y = 20 + step
    for x in range(x0, x1 + 1):
        for z in range(z0, z1 + 1):
            if x in (x0, x1) or z in (z0, z1):
                facing = 'south' if z == z0 else 'north' if z == z1 else 'east' if x == x0 else 'west'
                shape = 'straight'
                if (x in (x0, x1)) and (z in (z0, z1)):
                    shape = 'outer_left' if (x == x0) == (z == z0) else 'outer_right'
                    facing = 'south' if z == z0 else 'north'
                stairs(x, y, z, facing, shape=shape)
            else:
                put(x, y, z, 'dark_oak_planks')
put(24, 23, 7, 'dark_oak_slab', type='bottom', waterlogged=False)
fence(24, 24, 7)
for x, z in ((21, 4), (27, 4), (21, 10), (27, 10)):
    lantern(x, 19, z, hanging=True)
# Loot chest on the deck, ominous banners under the deck on each face
put(25, 16, 6, 'chest', dict(LOOT_CHEST), facing='west', type='single', waterlogged=False)
wall_banner(22, 13, TZ0 - 1, 'north')
wall_banner(26, 13, TZ1 + 1, 'south')
wall_banner(TX0 - 1, 13, 9, 'west')
wall_banner(TX1 + 1, 13, 5, 'east')
# Floor lights inside each storey
lantern(26, 1, 9)
lantern(25, 6, 9)
lantern(22, 11, 9)
wall_torch(24, 3, TZ1 + 1, 'south')

# ---------------------------------------------------------------- canvas bunks (x 3..15, z 3..11)
BX0, BX1, BZ0, BZ1 = 3, 15, 3, 11
for x in range(BX0, BX1 + 1):
    for z in range(BZ0, BZ1 + 1):
        put(x, 0, z, 'spruce_planks')
        edge = x in (BX0, BX1) or z in (BZ0, BZ1)
        corner = x in (BX0, BX1) and z in (BZ0, BZ1)
        for y in range(1, 4):
            if corner or (edge and x % 4 == 3 and z in (BZ0, BZ1)):
                log(x, y, z, wood='spruce')
            elif edge:
                put(x, y, z, 'spruce_planks' if y == 1 else ('white_wool' if noise(x, z + y, 12) > 0.15 else 'light_gray_wool'))
# A-frame canvas roof along x
for x in range(BX0 - 1, BX1 + 2):
    for k, (y, za, zb) in enumerate(((4, BZ0 - 1, BZ1 + 1), (5, BZ0, BZ1), (6, BZ0 + 1, BZ1 - 1), (7, BZ0 + 2, BZ1 - 2), (8, BZ0 + 3, BZ1 - 3))):
        cloth = 'brown_wool' if k == 0 else 'white_wool'
        put(x, y, za, cloth)
        put(x, y, zb, cloth)
    fill(x, 8, BZ0 + 4, x, 8, BZ1 - 4, 'white_wool')
for x in (BX0, BX1):   # gable ends filled with canvas
    for y, za, zb in ((5, BZ0 + 1, BZ1 - 1), (6, BZ0 + 2, BZ1 - 2), (7, BZ0 + 3, BZ1 - 3)):
        fill(x, y, za, x, y, zb, 'light_gray_wool')
air(9, 1, BZ1, 9, 2, BZ1)
for x in (5, 8, 11, 13):
    bed(x, 5, 'north', colour='gray' if x % 2 else 'brown')
for x in (5, 8, 11):
    bed(x, 9, 'south', colour='brown' if x % 2 else 'gray')
barrel(4, 1, 7, 'east')
barrel(14, 1, 7, 'west')
put(14, 1, 9, 'crafting_table')
fence(7, 1, 7)
put(7, 2, 7, 'spruce_pressure_plate', powered=False)
lantern(10, 1, 7)
lantern(9, 7, 7, hanging=True)
wall_banner(7, 3, BZ1 + 1, 'south')
put(6, 1, 12, 'campfire', lit=False, facing='south', signal_fire=False, waterlogged=False)
for x in (4, 8):
    log(x, 1, 12, axis='z', wood='spruce')

# ---------------------------------------------------------------- store (x 33..44, z 3..11)
SX0, SX1, SZ0, SZ1 = 33, 44, 3, 11
for x in range(SX0, SX1 + 1):
    for z in range(SZ0, SZ1 + 1):
        put(x, 0, z, 'stone_bricks' if (x + z) % 3 else 'cracked_stone_bricks')
        edge = x in (SX0, SX1) or z in (SZ0, SZ1)
        corner = x in (SX0, SX1) and z in (SZ0, SZ1)
        for y in range(1, 5):
            if corner:
                log(x, y, z)
            elif edge:
                put(x, y, z, 'stone_bricks' if y <= 2 else 'dark_oak_planks')
        put(x, 5, z, 'dark_oak_planks' if not edge else 'stone_brick_slab', **({} if not edge else {'type': 'bottom', 'waterlogged': False}))
for x in range(SX0, SX1 + 1):
    slab(x, 5, SZ0 - 1, 'dark_oak')
    slab(x, 5, SZ1 + 1, 'dark_oak')
for z in range(SZ0 + 2, SZ1, 3):
    air(SX0, 3, z, SX0, 3, z)
    air(SX1, 3, z, SX1, 3, z)
air(38, 1, SZ1, 39, 3, SZ1)
for x in range(34, 44):
    if x in (38, 39):
        continue
    barrel(x, 1, 4, 'south')
    if x % 2:
        barrel(x, 2, 4, 'up')
for z in (6, 7):
    put(34, 1, z, 'hay_block', axis='z')
    put(43, 1, z, 'spruce_planks')
    put(43, 2, z, 'spruce_slab', type='bottom', waterlogged=False)
put(36, 1, 8, 'cartography_table')
put(41, 1, 8, 'fletching_table')
put(37, 1, 6, 'dark_oak_log', axis='x')
put(40, 1, 6, 'dark_oak_log', axis='x')
lantern(38, 4, 7, hanging=True)
wall_torch(37, 3, SZ1 + 1, 'south')
wall_torch(40, 3, SZ1 + 1, 'south')

# ---------------------------------------------------------------- allay yard (x 9..18, z 21..29)
AX0, AX1, AZ0, AZ1 = 9, 18, 21, 29
for x in range(AX0, AX1 + 1):
    for z in range(AZ0, AZ1 + 1):
        put(x, 0, z, 'grass_block', snowy=False)
for x in range(AX0, AX1 + 1):
    for z in range(AZ0, AZ1 + 1):
        if x in (AX0, AX1) or z in (AZ0, AZ1):
            post = x in (AX0, AX1) and z in (AZ0, AZ1) or (x - AX0) % 3 == 0 and z in (AZ0, AZ1) \
                or (z - AZ0) % 4 == 0 and x in (AX0, AX1)
            for y in range(1, 4):
                if post:
                    log(x, y, z)
                elif x in (AX0, AX1):
                    fence(x, y, z, north=True, south=True)
                else:
                    fence(x, y, z, east=True, west=True)
        put(x, 4, z, 'dark_oak_slab', type='bottom', waterlogged=False) if (x + z) % 2 or x in (AX0, AX1) or z in (AZ0, AZ1) else None
air(13, 1, AZ1, 14, 2, AZ1)
put(13, 3, AZ1, 'dark_oak_planks')
put(14, 3, AZ1, 'dark_oak_planks')
put(11, 1, 23, 'note_block', instrument='harp', note=0, powered=False)
put(16, 1, 27, 'hay_block', axis='y')
put(16, 1, 23, 'flowering_azalea')
put(11, 1, 27, 'poppy')
put(13, 4, 25, 'dark_oak_slab', type='bottom', waterlogged=False)
lantern(13, 3, 25, hanging=True)

# ---------------------------------------------------------------- banner courtyard (x 30..38, z 21..29)
for x in range(30, 39):
    for z in range(21, 30):
        put(x, 0, z, mixed(x, 0, z, [('polished_andesite', 3), ('stone_bricks', 2), ('mossy_stone_bricks', 1)], 13))
for x, z, rot in ((31, 22, 8), (37, 22, 8), (31, 28, 0), (37, 28, 0)):
    for y in (1, 2):
        wall(x, y, z, 'cobblestone')
    banner(x, 3, z, rot)
for x, z in ((33, 25), (35, 25)):
    fence(x, 1, z)
    put(x, 2, z, 'target', power=0)
put(34, 1, 25, 'hay_block', axis='y')
put(34, 2, 25, 'carved_pumpkin', facing='south')
for x in range(31, 38, 3):
    put(x, 1, 29, 'cobblestone_slab', type='bottom', waterlogged=False)
post_lantern(30, 21)
post_lantern(38, 29)

# ---------------------------------------------------------------- pickup bays (bay A x 3..9, bay B x 11..17; z 37..44)
for bx0, paint, prop in ((3, 'yellow', 'tools'), (11, 'orange', 'spares')):
    for x in range(bx0, bx0 + 7):
        for z in range(37, 45):
            put(x, 0, z, 'smooth_stone' if x not in (bx0, bx0 + 6) else paint + '_concrete')
    for x in (bx0, bx0 + 6):    # lean-to posts and canvas roof over the bay
        for z in (37, 44):
            for y in range(1, 5):
                log(x, y, z, wood='spruce')
    for x in range(bx0, bx0 + 7):
        for z in range(37, 45):
            put(x, 5, z, ('green_wool' if paint == 'yellow' else 'brown_wool') if 1 <= x - bx0 <= 5 else 'spruce_planks')
    if prop == 'tools':
        put(bx0 + 1, 1, 44, 'anvil', facing='east')
        put(bx0 + 2, 1, 44, 'grindstone', face='floor', facing='south')
        barrel(bx0 + 5, 1, 44, 'up')
        barrel(bx0 + 5, 2, 44, 'up')
        put(bx0 + 3, 1, 44, 'spruce_trapdoor', facing='north', half='bottom', open=True, powered=False, waterlogged=False)
    else:
        put(bx0 + 1, 1, 44, 'coal_block')
        put(bx0 + 1, 2, 44, 'polished_blackstone_button', face='floor', facing='south', powered=False)
        put(bx0 + 2, 1, 44, 'coal_block')
        put(bx0 + 4, 1, 44, 'spruce_planks')
        put(bx0 + 5, 1, 44, 'spruce_planks')
        put(bx0 + 4, 2, 44, 'spruce_slab', type='bottom', waterlogged=False)
        put(bx0 + 5, 2, 44, 'barrel', {'id': 'minecraft:barrel'}, facing='up', open=False)
    lantern(bx0, 4, 40, hanging=True)   # on the open side, outside the parking box
# A block-built supply trailer parked between the bays and the gate, out of both bays' lanes
for z in range(39, 44):
    put(18, 1, z, 'dark_oak_planks') if z in (39, 43) else put(18, 1, z, 'spruce_trapdoor', facing='east', half='top', open=False, powered=False, waterlogged=False)
put(18, 2, 40, 'white_wool')
put(18, 2, 41, 'white_wool')
put(18, 2, 42, 'light_gray_wool')

# ---------------------------------------------------------------- workshop (x 30..44, z 37..44)
for x in range(30, 45):
    for z in range(37, 45):
        put(x, 0, z, mixed(x, 0, z, [('stone', 2), ('andesite', 2), ('cobblestone', 1)], 14))
for z in range(37, 45):
    for y in range(1, 5):
        put(44, y, z, 'cobblestone' if y <= 2 else 'spruce_planks')
for x in range(30, 45):
    for y in range(1, 5):
        put(x, y, 44, 'cobblestone' if y <= 2 else 'spruce_planks')
for x, z in ((30, 37), (37, 37), (30, 44), (37, 44)):
    for y in range(1, 5):
        log(x, y, z)
for x in range(30, 45):
    for z in range(37, 45):
        put(x, 5, z, 'dark_oak_slab', type='bottom', waterlogged=False) if (x + z) % 5 else put(x, 5, z, 'dark_oak_planks')
put(43, 1, 38, 'smithing_table')
put(43, 1, 39, 'blast_furnace', {'id': 'minecraft:blast_furnace'}, facing='west', lit=False)
put(43, 1, 40, 'anvil', facing='north')
put(43, 1, 41, 'stonecutter', facing='west')
put(43, 1, 42, 'grindstone', face='floor', facing='west')
put(42, 1, 43, 'crafting_table')
barrel(40, 1, 43, 'up')
barrel(39, 1, 43, 'north')
put(38, 1, 43, 'iron_chain', axis='y', waterlogged=False)
put(38, 2, 43, 'iron_chain', axis='y', waterlogged=False)
lantern(34, 4, 38, hanging=True)
lantern(43, 4, 43, hanging=True)
# A block-built tracked hull under repair: an original static model on stands, not a vehicle
for x in range(32, 36):
    for z in range(39, 43):
        put(x, 1, z, 'polished_blackstone' if z in (39, 42) else 'gray_concrete')
for x in range(32, 36):
    put(x, 2, 40, 'gray_concrete')
    put(x, 2, 41, 'gray_concrete')
put(33, 3, 40, 'polished_blackstone_slab', type='bottom', waterlogged=False)
put(34, 3, 40, 'polished_blackstone_slab', type='bottom', waterlogged=False)
put(33, 3, 41, 'iron_bars', north=False, east=True, south=False, west=False, waterlogged=False)
put(31, 3, 41, 'iron_bars', north=False, east=True, south=False, west=True, waterlogged=False)
put(32, 3, 41, 'iron_bars', north=False, east=True, south=False, west=True, waterlogged=False)

# ---------------------------------------------------------------- yard dressing: lamp posts, log piles, crates
# Everything here stands off the roads: lamp posts on the verges, stores in the gaps between buildings.
for x, z in ((17, 12), (31, 12), (19, 37), (29, 37), (8, 24), (39, 24), (8, 30), (39, 30)):
    post_lantern(x, z)
for x in (17, 18):   # log pile between the bunks and the tower
    for z in range(5, 8):
        log(x, 1, z, axis='z', wood='spruce' if (x + z) % 2 else 'dark_oak')
log(17, 2, 6, axis='z', wood='spruce')
log(18, 2, 6, axis='z', wood='dark_oak')
for x, z in ((30, 5), (31, 5), (30, 6)):   # crates between the tower and the store
    put(x, 1, z, 'spruce_planks')
put(30, 2, 5, 'spruce_slab', type='bottom', waterlogged=False)
put(31, 1, 9, 'hay_block', axis='x')
put(30, 1, 9, 'hay_block', axis='z')
put(31, 2, 9, 'hay_block', axis='y')

# ---------------------------------------------------------------- layout manifest
GUARDS = [(19, 1, 34), (29, 1, 34), (16, 1, 19), (32, 1, 19)]
layout = {
    'layout': 'jeg:outpost/yard_v1',
    'version': LAYOUT_VERSION,
    'frame': 'template local: x east, y up, z south; floor y=0, feet y=1; rotate and translate with the placed start piece',
    'size': [SX, SY, SZ],
    'centre': [24, 1, 24],
    'gate': {'opening': {'x': [21, 27], 'y': [1, 4], 'z': 45}, 'faces': 'south', 'axis_x': 24},
    'approach': {'demo_player_feet': [24, 1, 64], 'looks': 'north', 'lane': {'x': [21, 27], 'z': [12, 47]}},
    'alert_lamp': {'pos': [24, 5, 45], 'block': 'minecraft:redstone_lamp', 'switch': [24, 5, 44]},
    'alert_bell': {'pos': [20, 1, 47], 'block': 'minecraft:bell', 'attachment': 'floor', 'ring_from': [20, 1, 48]},
    'guard_feet': [list(g) for g in GUARDS],
    'tower': {'bounds': [[TX0 - 2, 0, TZ0 - 2], [TX1 + 2, 24, TZ1 + 2]], 'door': [24, 1, TZ1], 'deck_y': 15,
              'loot_chest': [25, 16, 6]},
    'bays': [
        {'id': 'pickup_a', 'kind': 'pickup', 'min': [4, 1, 37], 'max': [8, 4, 43], 'park_facing': 'north',
         'entry': [6, 1, 36]},
        {'id': 'pickup_b', 'kind': 'pickup', 'min': [12, 1, 37], 'max': [16, 4, 43], 'park_facing': 'north',
         'entry': [14, 1, 36]},
        {'id': 'workshop', 'kind': 'tank_or_turret', 'min': [36, 1, 38], 'max': [42, 4, 42], 'park_facing': 'west',
         'entry': [39, 1, 36], 'note': 'tank bay is shallow in v1; confirm the YX100 swept box before use'},
    ],
    'route_loop': [[4, 1, 15], [43, 1, 15], [43, 1, 34], [4, 1, 34]],
    'route_lane': [[24, 1, 47], [24, 1, 34], [24, 1, 24], [24, 1, 15]],
    'road_width': 6,
    'buildings': {
        'bunks': [[BX0, 0, BZ0], [BX1, 8, BZ1]], 'store': [[SX0, 0, SZ0], [SX1, 5, SZ1]],
        'allay_yard': [[AX0, 0, AZ0], [AX1, 4, AZ1]], 'banner_courtyard': [[30, 0, 21], [38, 3, 29]],
        'workshop': [[30, 0, 37], [44, 5, 44]],
    },
}

# ---------------------------------------------------------------- field camp art (phase 2)
# The interior module rebuilds everything inside the walls; the checkpoint module rebuilds the perimeter
# and the south gate. Both keep the gameplay coordinates above. Order matters: checkpoint runs last.
import checkpoint  # noqa: E402
import interior  # noqa: E402

interior.apply(globals())
checkpoint.apply(globals())

# ---------------------------------------------------------------- write
def serialise(template=TEMPLATE, layout_path=LAYOUT, manifest=None):
    """Writes grid as a structure template and the manifest beside it. build_field_camps.py reuses this."""
    manifest = layout if manifest is None else manifest
    palette, index, blocks = [], {}, []
    for pos in sorted(grid, key=lambda p: (p[1], p[2], p[0])):
        name, props, data = grid[pos]
        key = (name, tuple(sorted(props.items())))
        if key not in index:
            index[key] = len(palette)
            entry = {'Name': name}
            if props:
                entry = {'Properties': dict(sorted(props.items())), 'Name': name}
            palette.append(entry)
        block = {'pos': list(pos), 'state': index[key]}
        if data is not None:
            block['nbt'] = data
        blocks.append(block)

    os.makedirs(os.path.dirname(template), exist_ok=True)
    nbt.write(template, {'size': [SX, SY, SZ], 'entities': [], 'blocks': blocks, 'palette': palette,
                         'DataVersion': DATA_VERSION})
    print(f'wrote {os.path.relpath(template, ROOT)}: {len(blocks)} blocks, {len(palette)} states')
    if layout_path is not None:
        with open(layout_path, 'w', encoding='utf-8', newline='\n') as f:
            json.dump(manifest, f, indent=2)
            f.write('\n')
        print(f'wrote {os.path.relpath(layout_path, ROOT)}')


# Run as a script it writes the legacy yard_v1; build_field_camps.py executes it as a base and writes the variants.
if __name__ == '__main__':
    serialise()
