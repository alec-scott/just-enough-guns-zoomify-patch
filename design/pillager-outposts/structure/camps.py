"""The three natural Field Camp starts: jeg:outpost/yard_field, yard_depot and yard_highland.

build_field_camps.py runs build_yard_v1.py as a base (v1 layout, then interior.apply and checkpoint.apply), then calls
apply(g, variant) here before serialising. Every variant keeps the shared gameplay frame: the tower door, stairs and
loot chest, the four guard spots, the roads and lane, the gate opening, the unlit alert lamp and its air switch cell,
and the floor bell. Every variant also reserves the vehicle and sentry spaces:

  pickup bays   centre (6, 1, 40) and (14, 1, 40), facing north, clear x 4..8 / 12..16, z 37..43, y 1..4
  tank pad      centre (34, 1, 25), facing south, clear x 30..38, z 21..29, y 1..6 (the old briefing pad),
                plus x 32..36, z 30, y 1..3 for the large tank model's overhang
  JEG sentry    (29, 1, 29), facing south, on a solid pad, clear x 28..30, z 28..30, y 1..4

The variants differ in geometry and floor plan, not just palette:
  field     forward camp: hooped field tents, a hip-roofed command marquee, a sandbag supply island, a canvas
            hip roof on the tower and HESCO-style gate wings.
  depot     logistics depot: stacked shipping containers (barracks and stores inside), a gantry crane, a second
            container module on the depot roof, a crane jib on the tower and container gate wings.
  highland  alpine post: a stone and timber barracks with a steep tiled gable, an A-frame storage hall, a timber supply island,
            a stone-clad tower under a tiled hip roof, gabled gate wings and stonier ground.
No entities, no snow blocks, no falling blocks, nothing unsupported.
"""

VARIANTS = {'field': 1, 'depot': 2, 'highland': 3}
CAMO = [('green_wool', 6), ('green_terracotta', 2), ('brown_terracotta', 1), ('terracotta', 1)]
LIGHT = 'ochre_froglight'
SIDES = ('north', 'east', 'south', 'west')
NOT_FULL = ('air', '_slab', '_stairs', 'lantern', '_banner', 'torch', '_trapdoor', '_wall', '_fence', 'bell',
            'lightning_rod', 'iron_chain', '_carpet', '_button', '_pressure_plate', '_bed', 'chest', 'daylight_detector',
            'campfire', 'azalea', 'poppy', 'anvil', 'grindstone', 'stonecutter', 'heavy_core', 'end_rod', '_pane',
            'iron_bars')
ROADS = ((2, 13, 45, 18), (2, 31, 45, 36), (2, 13, 7, 36), (40, 13, 45, 36), (21, 12, 27, 44))

PICKUP_BAYS = [
    {'id': 'pickup_a', 'kind': 'pickup', 'pos': [6, 1, 40], 'facing': 'north', 'min': [4, 1, 37], 'max': [8, 4, 43],
     'entry': [6, 1, 36]},
    {'id': 'pickup_b', 'kind': 'pickup', 'pos': [14, 1, 40], 'facing': 'north', 'min': [12, 1, 37], 'max': [16, 4, 43],
     'entry': [14, 1, 36]},
]
TANK_PAD = {'id': 'tank', 'kind': 'tank', 'pos': [34, 1, 25], 'facing': 'south', 'min': [30, 1, 21], 'max': [38, 6, 29],
            'entry': [34, 1, 31], 'overhang': {'min': [32, 1, 30], 'max': [36, 3, 30]}}
SENTRY = {'id': 'sentry', 'kind': 'sentry', 'pos': [29, 1, 29], 'facing': 'south', 'min': [28, 1, 28], 'max': [30, 4, 30]}


class Kit:
    """The generator's helpers plus a record of every cell this module wrote (for the pane and wall connection pass)."""

    def __init__(self, g):
        self.g = g
        self.grid = g['grid']
        self.mixed = g['mixed']
        self.clear_to = g['CLEAR_TO']
        self.mine = set()

    def put(self, x, y, z, name, nbt_data=None, **props):
        self.g['put'](x, y, z, name, nbt_data, **props)
        self.mine.add((x, y, z))

    def fill(self, x0, y0, z0, x1, y1, z1, name, **props):
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                for z in range(min(z0, z1), max(z0, z1) + 1):
                    self.put(x, y, z, name, **props)

    def camo(self, x, y, z, salt):
        self.put(x, y, z, self.mixed(x, y, z, CAMO, salt))

    def stairs(self, x, y, z, facing, kind, half='bottom', shape='straight'):
        self.put(x, y, z, kind + '_stairs', facing=facing, half=half, shape=shape, waterlogged=False)

    def slab(self, x, y, z, kind, half='bottom'):
        self.put(x, y, z, kind + '_slab', type=half, waterlogged=False)

    def bars(self, x, y, z, kind='iron_bars'):
        self.put(x, y, z, kind, waterlogged=False, **{d: False for d in SIDES})

    def wall(self, x, y, z, kind):
        self.put(x, y, z, kind + '_wall', up=True, waterlogged=False, **{d: 'none' for d in SIDES})

    def light(self, x, y, z):
        self.put(x, y, z, LIGHT, axis='y')

    def lantern(self, x, y, z, hanging=False):
        self.put(x, y, z, 'lantern', hanging=hanging, waterlogged=False)

    def barrel(self, x, y, z, facing='up'):
        self.put(x, y, z, 'barrel', {'id': 'minecraft:barrel'}, facing=facing, open=False)

    def bed(self, x, z, facing, colour, y=1):
        dx, dz = {'north': (0, -1), 'south': (0, 1), 'east': (1, 0), 'west': (-1, 0)}[facing]
        self.put(x, y, z, colour + '_bed', {'id': 'minecraft:bed'}, facing=facing, part='foot', occupied=False)
        self.put(x + dx, y, z + dz, colour + '_bed', {'id': 'minecraft:bed'}, facing=facing, part='head', occupied=False)

    def wall_banner(self, x, y, z, facing):
        self.put(x, y, z, 'white_wall_banner', self.g['OMINOUS'], facing=facing)

    def clear(self, x0, z0, x1, z1, y_from=1, y_to=None):
        """Empties the columns from y_from up: air to the terrain clearing height, structure void above it."""
        y_to = self.g['SY'] - 1 if y_to is None else y_to
        for p in [p for p in self.grid if x0 <= p[0] <= x1 and z0 <= p[2] <= z1 and y_from <= p[1] <= y_to]:
            del self.grid[p]
            self.mine.discard(p)
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                for y in range(y_from, min(self.clear_to, y_to) + 1):
                    self.put(x, y, z, 'air')

    def drop(self, x, y, z):
        """Replaces a leftover base decoration outside a cleared plot with air."""
        self.put(x, y, z, 'air')

    def name(self, p):
        cell = self.grid.get(p)
        return cell[0][len('minecraft:'):] if cell else None

    def connect(self):
        """Panes and bars join full blocks and each other; walls join walls and full blocks (low)."""
        def full(p):
            n = self.name(p)
            return n is not None and not any(s in n for s in NOT_FULL)

        for (x, y, z) in sorted(self.mine):
            cell = self.grid.get((x, y, z))
            if cell is None:
                continue
            n, props, _ = cell
            near = {'north': (x, y, z - 1), 'south': (x, y, z + 1), 'east': (x + 1, y, z), 'west': (x - 1, y, z)}
            if n.endswith('_pane') or n == 'minecraft:iron_bars':
                for d, q in near.items():
                    m = self.name(q) or ''
                    props[d] = 'true' if full(q) or m.endswith('_pane') or m == 'iron_bars' else 'false'
            elif n.endswith('_wall'):
                for d, q in near.items():
                    m = self.name(q) or ''
                    props[d] = 'low' if full(q) or m.endswith('_wall') else 'none'


# ------------------------------------------------------------------------------------------------ shared
def reserved_spaces(k):
    """Tank pad in place of the briefing pad, and the sentry plinth. Both are marked in the floor at ground level."""
    k.clear(30, 21, 38, 29)
    k.clear(28, 28, 30, 30)
    k.clear(32, 30, 36, 30)                 # the large tank model's south overhang past the marked pad
    for x in range(30, 39):
        for z in range(21, 30):
            rim = x in (30, 38) or z in (21, 29)
            k.put(x, 0, z, 'white_concrete' if rim else 'gray_concrete' if (x + z) % 5 else 'light_gray_concrete')
    for x, z in ((30, 21), (31, 21), (30, 22), (38, 21), (37, 21), (38, 22), (37, 29), (38, 29), (38, 28)):
        k.put(x, 0, z, 'yellow_concrete')
    for z in range(23, 28):                 # arrow: the tank parks facing south, toward the south road
        k.put(34, 0, z, 'white_concrete')
    for x, z in ((33, 27), (35, 27), (32, 26), (36, 26), (34, 28)):
        k.put(x, 0, z, 'white_concrete')
    for x in range(28, 31):                 # sentry plinth: a solid dark pad with a yellow front mark
        for z in range(28, 31):
            k.put(x, 0, z, 'polished_deepslate')
    k.put(29, 0, 29, 'chiseled_polished_blackstone')
    k.put(29, 0, 30, 'yellow_concrete')

def clear_tower_roof(k):
    k.clear(17, 1, 31, 13, y_from=20)


def tower_hip_roof(k, kind, top_slab):
    """A stepped hip roof of stairs over the deck, y 20..24, eaves one block past the deck."""
    for step in range(5):
        x0, x1, z0, z1 = 18 + step, 30 - step, 1 + step, 13 - step
        y = 20 + step
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                ring = x in (x0, x1) or z in (z0, z1)
                if ring:
                    facing = 'south' if z == z0 else 'north' if z == z1 else 'east' if x == x0 else 'west'
                    shape = 'straight'
                    if x in (x0, x1) and z in (z0, z1):
                        shape = 'outer_left' if (x == x0) == (z == z0) else 'outer_right'
                        facing = 'south' if z == z0 else 'north'
                    k.stairs(x, y, z, facing, kind, shape=shape)
                elif step == 0:
                    k.put(x, y, z, top_slab[0])          # the deck ceiling
                elif step == 4:
                    k.slab(x, y, z, top_slab[1])
    for x, z in ((21, 4), (27, 4), (21, 10), (27, 10), (24, 7)):
        k.light(x, 20, z)


def container(k, x0, y0, z0, length, colour, door=None, salt=0):
    """A 3-wide, 3-high shipping container along x: x0..x0+length-1, y0..y0+2, z0..z0+2, ribbed sides.

    The floor is the block below (ground or the container under it). door is 'east' or 'west' to leave that end open.
    """
    base, rib = {'olive': ('green_terracotta', 'green_concrete'), 'khaki': ('terracotta', 'brown_terracotta'),
                 'gray': ('light_gray_concrete', 'light_gray_terracotta'), 'brown': ('brown_terracotta', 'brown_concrete')}[colour]
    x1 = x0 + length - 1
    for x in range(x0, x1 + 1):
        for z in range(z0, z0 + 3):
            for y in range(y0, y0 + 3):
                end = x in (x0, x1)
                side = z in (z0, z0 + 2)
                if y == y0 + 2 or end or side:
                    corner = end and side
                    k.put(x, y, z, 'polished_deepslate' if corner else rib if side and x % 2 else base)
                else:
                    k.put(x, y, z, 'air')
    if door:
        x = x1 if door == 'east' else x0
        k.put(x, y0, z0 + 1, 'air')
        k.put(x, y0 + 1, z0 + 1, 'air')


def rewild_ground(k, choices, salt):
    names = {'minecraft:tuff', 'minecraft:coarse_dirt', 'minecraft:packed_mud', 'minecraft:andesite'}
    for x in range(2, 46):
        for z in range(2, 45):
            if any(a <= x <= c and b <= z <= d for a, b, c, d in ROADS):
                continue
            cell = k.grid.get((x, 0, z))
            if cell and cell[0] in names:
                k.put(x, 0, z, k.mixed(x, 0, z, choices, salt))


# ------------------------------------------------------------------------------------------------ field
def field(k):
    clear_tower_roof(k)
    # Canvas hip roof over the lookout: camo cloth rings stepping up to a flat cap.
    for step in range(5):
        x0, x1, z0, z1 = 18 + step, 30 - step, 1 + step, 13 - step
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                if step in (0, 4) or x in (x0, x1) or z in (z0, z1):
                    k.camo(x, 20 + step, z, 50 + step)
    for x, z in ((21, 4), (27, 4), (21, 10), (27, 10), (24, 7)):
        k.light(x, 20, z)
    # Sandbag parapet on the deck in place of the grille railing.
    for x in range(19, 30):
        for z in range(2, 13):
            if (x in (19, 29) or z in (2, 12)) and k.name((x, 16, z)) == 'iron_bars':
                k.wall(x, 16, z, 'mud_brick')

    # Command marquee (x 33..44, z 3..11) with a stepped hip canvas roof, replacing the depot.
    k.clear(32, 3, 44, 11)
    k.drop(35, 2, 12)
    for x in range(32, 45):
        for z in range(3, 12):
            k.put(x, 0, z, 'spruce_planks' if x >= 33 else 'coarse_dirt')
    for x in range(33, 45):
        for z in range(3, 12):
            if x in (33, 44) or z in (3, 11):
                for y in (1, 2, 3):
                    k.camo(x, y, z, 60)
    for y, (x0, x1, z0, z1) in ((4, (34, 43, 4, 10)), (5, (35, 42, 5, 9))):
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                if y == 5 or x in (x0, x1) or z in (z0, z1):
                    k.camo(x, y, z, 61)
    for y in (1, 2):
        k.put(38, y, 11, 'air')
        k.put(39, y, 11, 'air')
    for x in (34, 36, 41, 43):
        k.bed(x, 5, 'north', 'green' if x % 2 else 'brown')
    k.put(38, 1, 7, 'cartography_table')
    k.put(39, 1, 7, 'crafting_table')
    k.barrel(34, 1, 10, 'east')
    k.barrel(43, 1, 10, 'west')
    k.barrel(43, 2, 10)
    k.lantern(38, 4, 7, hanging=True)
    k.wall_banner(36, 2, 12, 'south')
    k.light(34, 3, 11)


    # HESCO-style gate wings: earth-filled cells two deep, with a sandbag course and camo cloth.
    for x0, x1 in ((13, 18), (30, 35)):
        k.clear(x0, 45, x1, 47)
        for x in range(x0, x1 + 1):
            for z in (45, 46):
                for y in (1, 2, 3):
                    k.put(x, y, z, 'mud_bricks' if (x // 2 + y) % 2 else 'packed_mud')
                k.slab(x, 4, z, 'mud_brick')
            k.wall(x, 1, 47, 'mud_brick')
        k.camo(x0 + 2, 4, 46, 64)
        k.camo(x0 + 3, 4, 46, 64)


# ------------------------------------------------------------------------------------------------ depot
def depot(k):
    # Stacked container yard (x 3..18, z 3..11) with a gantry crane, replacing the tents.
    k.clear(3, 3, 18, 11)
    k.drop(4, 2, 12)
    for x in range(3, 19):
        for z in range(3, 12):
            k.put(x, 0, z, 'gray_concrete' if (x + z) % 4 else 'andesite')
    container(k, 3, 1, 3, 7, 'olive', door='east')      # barracks
    container(k, 11, 1, 3, 7, 'khaki', door='west')     # stores
    container(k, 6, 4, 3, 7, 'gray')                    # bridging the aisle on top
    container(k, 3, 1, 8, 7, 'gray', door='east')       # barracks
    container(k, 3, 4, 8, 7, 'olive')
    container(k, 11, 1, 8, 7, 'brown', door='west')     # stores
    for x0 in (3,):
        for z0 in (3, 8):
            k.bed(x0 + 1, z0 + 1, 'east', 'green')
            k.bed(x0 + 4, z0 + 1, 'east', 'brown')
            k.lantern(x0 + 3, 2, z0 + 1, hanging=True)
    for z0 in (3, 8):
        for x in (13, 14, 15, 16):
            k.barrel(x, 1, z0 + 1, 'up')
        k.lantern(12, 2, z0 + 1, hanging=True)
    for z in (2, 12):                                   # gantry legs either side of the aisle at x 10
        for y in range(1, 9):
            k.put(10, y, z, 'yellow_concrete' if y == 1 else 'black_concrete' if y == 2 else 'polished_blackstone')
    for z in range(2, 13):
        k.put(10, 9, z, 'gray_concrete')
    k.put(10, 8, 7, 'iron_chain', axis='y', waterlogged=False)
    k.put(10, 7, 7, 'iron_chain', axis='y', waterlogged=False)
    k.put(10, 6, 7, 'heavy_core', waterlogged=False)
    k.light(10, 9, 5)
    k.light(10, 9, 10)
    k.wall_banner(14, 2, 11, 'south')

    # A second container module stacked on the depot roof.
    container(k, 35, 6, 5, 9, 'khaki')


    # Tower: slit band instead of glazing, and a crane jib off the roof over the depot.
    for x in range(20, 29):
        for z in range(3, 12):
            for y in (12, 13):
                if k.name((x, y, z)) == 'gray_stained_glass_pane':
                    if (x + z) % 2:
                        k.bars(x, y, z)
                    else:
                        k.put(x, y, z, 'gray_concrete')
    for y in (21, 22, 23):
        k.put(27, y, 7, 'gray_concrete')
    for x in (25, 26):
        k.put(x, 23, 7, 'gray_concrete')
    for x in range(28, 41):
        k.put(x, 23, 7, 'yellow_concrete' if x == 40 else 'black_concrete' if x == 39 else 'polished_blackstone')
    for y in range(18, 23):
        k.put(40, y, 7, 'iron_chain', axis='y', waterlogged=False)
    k.put(40, 17, 7, 'heavy_core', waterlogged=False)

    # Container gate wings, stacked two high.
    for x0, colours in ((13, ('olive', 'khaki')), (30, ('gray', 'olive'))):
        k.clear(x0, 45, x0 + 5, 47)
        container(k, x0, 1, 45, 6, colours[0])
        container(k, x0 + (1 if x0 == 13 else 0), 4, 45, 5, colours[1])


# ------------------------------------------------------------------------------------------------ highland
def gable_x(k, x0, x1, z0, z1, y_wall, kind, end_block):
    """A steep gable roof along x over walls z0..z1 whose tops are at y_wall; eaves one block out each side."""
    width = z1 - z0 + 1
    for i in range((width + 2) // 2):
        y = y_wall + i
        za, zb = z0 - 1 + i, z1 + 1 - i
        for x in range(x0 - 1, x1 + 2):
            k.stairs(x, y, za, 'south', kind)
            k.stairs(x, y, zb, 'north', kind)
        if i >= 1:
            for x in (x0, x1):
                for z in range(za + 1, zb):
                    k.put(x, y, z, end_block)


def gable_z(k, x0, x1, z0, z1, y_wall, kind, end_block):
    width = x1 - x0 + 1
    for i in range((width + 2) // 2):
        y = y_wall + i
        xa, xb = x0 - 1 + i, x1 + 1 - i
        for z in range(z0 - 1, z1 + 2):
            k.stairs(xa, y, z, 'east', kind)
            k.stairs(xb, y, z, 'west', kind)
        if i >= 1:
            for z in (z0, z1):
                for x in range(xa + 1, xb):
                    k.put(x, y, z, end_block)


def highland(k):
    rewild_ground(k, [('stone', 3), ('andesite', 2), ('coarse_dirt', 2), ('tuff', 2), ('mossy_cobblestone', 1)], 70)

    # Stone and timber barracks (x 3..17, z 3..10) under a steep tiled gable, replacing the tents.
    k.clear(2, 2, 18, 11)
    k.drop(4, 2, 12)
    for x in range(2, 19):
        for z in range(2, 13):
            k.put(x, 0, z, 'spruce_planks' if 3 <= x <= 17 and 3 <= z <= 10 else k.mixed(x, 0, z, [('stone', 1), ('andesite', 1)], 71))
    for x in range(3, 18):
        for z in range(3, 11):
            edge = x in (3, 17) or z in (3, 10)
            if not edge:
                continue
            corner = x in (3, 17) and z in (3, 10)
            for y in range(1, 6):
                k.put(x, y, z, 'polished_deepslate' if corner else 'stone_bricks' if y <= 2 else 'spruce_planks')
    gable_x(k, 3, 17, 3, 10, 5, 'deepslate_tile', 'spruce_planks')
    for x in (5, 8, 12, 15):
        for z in (3, 10):
            k.bars(x, 3, z, 'gray_stained_glass_pane')
    for z in (6, 7):
        k.bars(3, 3, z, 'gray_stained_glass_pane')
        k.bars(17, 3, z, 'gray_stained_glass_pane')
    k.put(10, 1, 10, 'air')
    k.put(10, 2, 10, 'air')
    for x in (4, 6, 8, 12, 14, 16):
        k.bed(x, 5, 'north', 'green' if x % 4 else 'brown')
    k.put(5, 1, 9, 'smoker', facing='north', lit=False)
    k.put(13, 1, 9, 'crafting_table')
    k.barrel(15, 1, 9, 'north')
    k.barrel(16, 1, 9, 'north')
    k.lantern(7, 8, 6, hanging=True)
    k.lantern(13, 8, 7, hanging=True)
    k.wall_banner(7, 3, 11, 'south')
    k.light(11, 3, 10)

    # A-frame storage hall (x 33..44, z 3..11), replacing the depot.
    k.clear(32, 3, 44, 11)
    k.drop(35, 2, 12)
    for x in range(32, 45):
        for z in range(3, 12):
            k.put(x, 0, z, 'smooth_stone' if x >= 33 else 'andesite')
    for i in range(6):
        y = 1 + i
        for z in range(3, 12):
            k.stairs(33 + i, y, z, 'east', 'deepslate_tile')
            k.stairs(44 - i, y, z, 'west', 'deepslate_tile')
        for z in (3, 11):
            for x in range(34 + i, 44 - i):
                k.put(x, y, z, 'spruce_planks')
    for z in range(3, 12):
        k.slab(38, 7, z, 'deepslate_tile')
        k.slab(39, 7, z, 'deepslate_tile')
    for x in (38, 39):
        for y in (1, 2, 3):
            k.put(x, y, 11, 'air')
    for z in range(4, 11):
        k.put(34, 1, z, 'spruce_planks' if z % 2 else 'green_terracotta')
        if z % 3 == 0:
            k.barrel(43, 1, z)
    k.put(41, 1, 5, 'crafting_table')
    k.lantern(38, 5, 7, hanging=True)
    k.wall_banner(36, 3, 12, 'south')


    # Stone-clad tower with timber upper storey and a tiled hip roof.
    for x in range(20, 29):
        for z in range(3, 12):
            for y in range(1, 15):
                n = k.name((x, y, z))
                if n == 'gray_concrete' and y <= 4:
                    k.put(x, y, z, 'stone_bricks')
                elif n == 'light_gray_concrete':
                    k.put(x, y, z, 'spruce_planks')
                elif n == 'gray_concrete' and y == 14:
                    k.put(x, y, z, 'stone_bricks')
    clear_tower_roof(k)
    tower_hip_roof(k, 'deepslate_tile', ('deepslate_tiles', 'deepslate_tile'))
    for x in range(19, 30):
        for z in range(2, 13):
            if k.name((x, 19, z)) == 'green_terracotta':
                k.put(x, 19, z, 'spruce_planks')

    # Pitched roof over the maintenance shed, standing on its flat ceiling.
    gable_x(k, 30, 44, 38, 43, 5, 'deepslate_tile', 'stone_bricks')

    # Stone gate wings under short gables.
    for x0, x1 in ((13, 18), (30, 35)):
        k.clear(x0, 45, x1, 47)
        for x in range(x0, x1 + 1):
            for z in (45, 46, 47):
                for y in (1, 2, 3):
                    k.put(x, y, z, 'polished_deepslate' if x in (x0, x1) and z != 46 else
                          'stone_bricks' if y <= 2 else 'spruce_planks')
            k.stairs(x, 4, 45, 'south', 'spruce')
            k.put(x, 4, 46, 'spruce_planks')
            k.stairs(x, 4, 47, 'north', 'spruce')
            k.slab(x, 5, 46, 'spruce')
        k.light(x0 + 2, 2, 47)


BUILDERS = {'field': field, 'depot': depot, 'highland': highland}


def widen(k, variant):
    # Two outward-facing biome stalls share a narrow spine instead of the old fenced storage plot.
    k.clear(8, 21, 19, 30)
    k.clear(39, 21, 39, 30)
    for x in (12, 13):
        for z in range(22, 29):
            if variant == 'highland':
                k.put(x, 1, z, 'spruce_log', axis='z')
            elif variant == 'field':
                k.put(x, 1, z, 'packed_mud')
                k.slab(x, 2, z, 'mud_brick')
            else:
                k.put(x, 1, z, 'polished_deepslate')
                k.put(x, 2, z, 'yellow_concrete' if z % 3 == 1 else 'gray_concrete')
        for z in (22, 28):
            k.put(x, 2, z, 'polished_blackstone')
            k.light(x, 3, z)

    # Recess the front posts under the existing canopy. Keep both bay entrances open.
    k.fill(2, 1, 37, 45, 4, 38, 'air')
    k.fill(16, 1, 39, 29, 4, 44, 'air')
    for x in (3, 9, 11, 30, 37, 44):
        k.fill(x, 1, 39, x, 4, 39, 'polished_blackstone')
        k.put(x, 2, 39, 'yellow_concrete')
    k.fill(44, 1, 40, 44, 4, 43, 'gray_concrete')
    for z in (40, 42):
        k.bars(44, 3, z)

    if variant == 'field':
        # Paired canvas ridges on each side of the gate, with shared rafters over the work bays.
        for start in (3, 30):
            k.fill(start, 5, 37, start + 14, 5, 44, 'air')
            for z in range(37, 45):
                for u in range(15):
                    rise = min(u, abs(u - 7), 14 - u, 2)
                    x = start + u
                    k.camo(x, 5 + rise, z, start)
                    if z in (39, 44):
                        k.fill(x, 5, z, x, 5 + rise, z, 'dark_oak_log', axis='x')
                    elif u in (1, 6, 8, 13):
                        k.camo(x, 5, z, start)
                    elif u in (2, 5, 9, 12):
                        k.camo(x, 6, z, start)
                if z in (39, 44):
                    for x in (start + 3, start + 11):
                        k.light(x, 5, z)

    # Replace both narrow jambs and the full lintel, including the old masts and banner supports.
    k.clear(17, 45, 30, 47)
    k.fill(18, 1, 44, 29, 6, 44, 'air')
    for x in (17, 30):
        k.fill(x, 1, 45, x, 6, 46, 'polished_deepslate')
        k.light(x, 3, 46)
        k.wall_banner(x, 5, 47, 'south')
        k.slab(x, 7, 46, 'polished_blackstone')
    for x in range(18, 30):
        k.put(x, 5, 45, 'polished_blackstone')
        if x != 24:
            k.put(x, 5, 46, 'yellow_concrete' if x % 4 < 2 else 'black_concrete')
        for z in (45, 46):
            k.slab(x, 6, z, 'polished_deepslate')
    k.put(24, 5, 45, 'redstone_lamp', lit=False)
    k.put(17, 0, 47, 'polished_andesite')
    k.put(17, 1, 47, 'bell', {'id': 'minecraft:bell'}, attachment='floor', facing='south', powered=False)

    for x in range(2, 46):
        for z in range(13, 48):
            cross = 13 <= z <= 20 or 31 <= z <= 38
            side = (x <= 9 or x >= 38) and 21 <= z <= 30
            main = 18 <= x <= 27 or (18 <= x <= 29 and z >= 31)
            if not (cross or side or main):
                continue
            paint = 'gray_concrete' if k.g['noise'](x, z, 88) < .9 else 'polished_andesite'
            if (x == 24 and z % 5 < 3) or (not main and z in (16, 34) and x % 5 < 3):
                paint = 'white_concrete'
            if (x in (18, 29) and z >= 39) or (x in (9, 38) and 21 <= z <= 30):
                paint = 'yellow_concrete'
            k.put(x, 0, z, paint)


def apply(g, variant):
    k = Kit(g)
    reserved_spaces(k)
    BUILDERS[variant](k)
    k.drop(12, 6, 46)
    k.drop(36, 6, 46)
    widen(k, variant)
    k.connect()
    layout = g['layout']
    layout['start'] = 'jeg:outpost/yard_' + variant
    layout['layout'] = 'jeg:outpost/yard_' + variant
    layout['variant'] = VARIANTS[variant]
    layout['variant_name'] = variant
    layout['interior'] = 'field_camp_' + variant
    layout['bays'] = [dict(b) for b in PICKUP_BAYS] + [dict(TANK_PAD)]
    layout['sentry'] = dict(SENTRY)
    layout['vehicle_spots'] = {b['id']: {'pos': b['pos'], 'facing': b['facing']} for b in PICKUP_BAYS + [TANK_PAD]}
    buildings = dict(layout.get('buildings', {}))
    buildings.pop('banner_courtyard', None)
    buildings.pop('allay_yard', None)
    buildings['supply_island'] = [[10, 0, 21], [15, 4, 30]]
    layout['gate']['opening']['x'] = [18, 29]
    layout['approach']['lane'] = {'x': [18, 27], 'z': [13, 47]}
    layout['alert_bell'].update(pos=[17, 1, 47], ring_from=[17, 1, 48])
    layout.update(road_width=8, main_width=10, turning_areas=[[16, 13, 29, 26], [16, 31, 29, 44]],
                  route_loop=[[6, 1, 16], [42, 1, 16], [42, 1, 34], [6, 1, 34]],
                  route_lane=[[24, 1, z] for z in (47, 34, 24, 16)])
    buildings['tank_pad'] = [TANK_PAD['min'][:1] + [0] + TANK_PAD['min'][2:], TANK_PAD['max']]
    layout['buildings'] = buildings
    return layout
