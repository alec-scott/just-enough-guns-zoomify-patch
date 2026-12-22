"""Checks the jeg:outposts pack: the legacy yard_v1 and the four Field Camp starts, in all four rotations.

Run: python -I design/pillager-outposts/structure/verify_yard_v1.py [path/to/minecraft-client.jar]

Block names and properties are checked against the 26.1.2 client jar's blockstate files (the local registry data
available offline). Blocks drawn by a block-entity renderer (banners, chests, beds, bell) have no properties in those
files, so their properties are checked against the lists below, taken from the vanilla outpost templates and the game.

Every template is rotated by 0, 90, 180 and 270 degrees the way a rigid jigsaw piece is placed (positions and the
facing, rotation, axis and side properties), and every contract check runs again on the rotated copy with the
rotated contract points: gate, lane, roads, bays, tank pad and sentry spaces, guards, lamp, bell, supports and the
on-foot path to the loot chest.
"""
import collections
import glob
import hashlib
import json
import os
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import nbt  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
PACK = os.path.join(ROOT, 'src', 'main', 'resources', 'resourcepacks', 'outposts')
STRUCTURES = os.path.join(PACK, 'data', 'jeg', 'structure', 'outpost')
TEMPLATE = os.path.join(STRUCTURES, 'yard_v1.nbt')
POOL = os.path.join(PACK, 'data', 'minecraft', 'worldgen', 'template_pool', 'pillager_outpost', 'jeg_yards.json')
MCMETA = os.path.join(PACK, 'pack.mcmeta')
LAYOUT = os.path.join(HERE, 'yard_v1.layout.json')

LEGACY_MD5 = 'bc4b2e588678c160e74ee1c1f21d830c'   # yard_v1 as shipped for existing saves; must never change
VARIANTS = {'field': 1, 'depot': 2, 'highland': 3, 'airfield': 4}
SIZE = 48
REGIONAL = ('regional/yard_field', 'regional/yard_depot', 'regional/yard_highland',
            'regional/yard_airfield', 'regional/yard_polar', 'regional/yard_kasbah',
            'regional/yard_stockade', 'cliff/yard_cliff', 'regional/coast_battery')
HISTORY = {  # yftm.36, 307b39b6
    'cliff/yard_cliff.nbt': '7a549a6b2e3994c043bf2c2084ff912182c71f14dcc15ba1d0d47f56bc2eb39e',
    'regional/coast_battery.nbt': '86f3434056f9fc2b65c32f01ca3289c4a159d016b57cb7cdbe8a0761c547ec9f',
    'regional/yard_airfield.nbt': '05d44df1dcc001c37450f214dee648cf777bcc10cb4b8a1bb0e49883d1085672',
    'regional/yard_depot.nbt': 'b7992c2350a3df933ea2362fe85ccaaa401986de4448bb54da4c233d9f7c62d2',
    'regional/yard_field.nbt': '3f69ecfcbf2a560cecffba657bb8d307ae3a07514503cffead5fa002ef11f45d',
    'regional/yard_highland.nbt': '061a2e6e74e19fbb552aeb21ce835437e7827af84abd58f1ddacf530e4db0f13',
    'regional/yard_kasbah.nbt': '41f75419fb436a12829d520c3bcc940b5570c5696ccc575b1b695088a49209ae',
    'regional/yard_polar.nbt': 'fa8bfab306821d2295c6e91f16e0a34070b4039dc9ed4acc8e90d299e27e2041',
    'regional/yard_stockade.nbt': '7894155f7cfa62ad6413502bd14fa36cc2f9e7e9a4eb764817b42430b5e08fbf',
    'upgrade/yard_airfield.nbt': '2d53b79ebc36f7cb0a4e1fe03bd8e52e4dc393b5fec75292decc439a316f03f0',
    'upgrade/yard_depot.nbt': '88613c602c0a3ce1775fb94c2f85fdb24c135082e2cce8843f12cb844242281f',
    'upgrade/yard_field.nbt': '7e6d59a1092b7202909d47c1d9da17415254ec3d1ada76d8b7a042fcd57f4538',
    'upgrade/yard_highland.nbt': 'ec3dde140bf5ce151387915619760ec9b9d291d2590950a4a57d6924a2cc4767',
    'yard_airfield.nbt': '1c75b5d4215737228e1287fbc43a92a412ae83076fe07ec8676fc85bea82c7a8',
    'yard_depot.nbt': '2fe42e988d23d239232fbe102d9506ae8def81b00196540adf6b4fd4a3f8cb49',
    'yard_field.nbt': '631dabdf7c256438819bf3a930c5c9dbe09397b6e14856330a08cb3d32f1bdfb',
    'yard_highland.nbt': '7f9d49c1abfe868d681e42a5342cda78f07389e861da2fe6bb6b09a17f9885e5',
    'yard_v1.nbt': '91a324021ed28ccefb24be5cf9eacfc89dc893e9a8c7cdc66aa5d63819aef282',
}


def verify_history():
    upgrades = os.path.join(ROOT, 'src', 'main', 'resources', 'data', 'jeg', 'structure', 'outpost')
    for name, expected in HISTORY.items():
        path = os.path.join(upgrades if name.startswith('upgrade/') else STRUCTURES, name)
        with open(path, 'rb') as f:
            if hashlib.sha256(f.read()).hexdigest() != expected:
                raise ValueError(f'Changed .36 template {path}')


FACING4 = {'north', 'south', 'east', 'west'}
ENTITY_RENDERED = {
    'minecraft:white_wall_banner': {'facing': FACING4},
    'minecraft:white_banner': {'rotation': {str(i) for i in range(16)}},
    'minecraft:chest': {'facing': FACING4, 'type': {'single', 'left', 'right'}, 'waterlogged': {'true', 'false'}},
    'minecraft:bell': {'facing': FACING4, 'attachment': {'floor', 'ceiling', 'single_wall', 'double_wall'},
                       'powered': {'true', 'false'}},
}
FALLING = {'sand', 'red_sand', 'gravel', 'suspicious_sand', 'suspicious_gravel', 'anvil', 'chipped_anvil',
           'damaged_anvil', 'dragon_egg', 'pointed_dripstone', 'scaffolding'}


def falling(name):
    short = name.split(':')[-1]
    return short in FALLING or short.endswith('_concrete_powder')
SNOW = ('snow', 'powder_snow', 'ice')
OPPOSITE = {'north': (0, 0, 1), 'south': (0, 0, -1), 'east': (-1, 0, 0), 'west': (1, 0, 0)}
BEDS = {'facing': FACING4, 'part': {'head', 'foot'}, 'occupied': {'true', 'false'}}
FORBIDDEN = {'minecraft:command_block', 'minecraft:chain_command_block', 'minecraft:repeating_command_block',
             'minecraft:structure_block', 'minecraft:jigsaw', 'minecraft:spawner', 'minecraft:trial_spawner',
             'minecraft:trapped_chest', 'minecraft:tnt', 'minecraft:observer', 'minecraft:redstone_block'}
PASSABLE = {'minecraft:air', 'minecraft:cave_air', 'minecraft:torch', 'minecraft:wall_torch',
            'minecraft:white_wall_banner', 'minecraft:poppy'}
TALL = ('_fence', '_wall', 'iron_bars')
NEEDS_FLOOR = ('carpet', 'pressure_plate', 'daylight_detector', '_bed', 'flowering_azalea', 'poppy', 'note_block',
               '_banner')
RODS = ('lightning_rod', 'end_rod')   # mounted on any block, a mast of bars included
CW = {'north': 'east', 'east': 'south', 'south': 'west', 'west': 'north'}

# The shared contract (template-local, rotation 0).
CONTRACT = {
    'centre': (24, 1, 24),
    'guards': [(19, 1, 34), (29, 1, 34), (16, 1, 19), (32, 1, 19)],
    'lamp': (24, 5, 45), 'switch': (24, 5, 44),
    'bell': (20, 1, 47), 'bell_front': (21, 1, 47), 'bell_ring_from': (20, 1, 48),
    'door': (24, 1, 11),
    'chest': (25, 16, 6),
    'path_start': (24, 1, 47),
    'path_goals': [(24, 16, 6), (25, 16, 7), (25, 16, 5)],
    'gate': ((21, 1, 44), (27, 4, 47)),
    'lane': ((21, 1, 13), (27, 4, 47)),
    'roads': [((2, 1, 13), (45, 4, 18)), ((2, 1, 31), (45, 4, 36)), ((2, 1, 13), (7, 4, 36)), ((40, 1, 13), (45, 4, 36))],
}
ROUTES = {
    '12 gate': (18, 39, 29, 47), '10 spine': (18, 13, 27, 38),
    '8 north': (2, 13, 45, 20), '8 south': (2, 31, 45, 38),
    '8 west': (2, 13, 9, 38), '8 east': (38, 13, 45, 38),
    '14 north turn': (16, 13, 29, 26), '14 south turn': (16, 31, 29, 44),
}
RESERVED = {   # the Field Camp starts only
    'pickup_a': {'pos': (6, 1, 40), 'facing': 'north', 'box': ((4, 1, 37), (8, 4, 43))},
    'pickup_b': {'pos': (14, 1, 40), 'facing': 'north', 'box': ((12, 1, 37), (16, 4, 43))},
    'tank': {'pos': (34, 1, 25), 'facing': 'south', 'box': ((30, 1, 21), (38, 6, 29))},
    'tank_overhang': {'pos': (34, 1, 30), 'facing': 'south', 'box': ((32, 1, 30), (36, 3, 30))},
    'sentry': {'pos': (29, 1, 29), 'facing': 'south', 'box': ((28, 1, 28), (30, 4, 30))},
}

failures = []
notes = []


def check(ok, message):
    if not ok:
        failures.append(message)


def find_jar():
    if len(sys.argv) > 1:
        return sys.argv[1]
    home = os.path.expanduser('~')
    hits = glob.glob(os.path.join(home, '.gradle', 'caches', 'fabric-loom', '26.1.2', 'minecraft-client.jar'))
    return hits[0] if hits else None


def blockstate_props(jar, name, cache={}):
    """Allowed values per property from the blockstate file, or None when the block has no such file."""
    if name in cache:
        return cache[name]
    path = 'assets/minecraft/blockstates/' + name.split(':', 1)[1] + '.json'
    try:
        data = json.loads(jar.read(path))
    except KeyError:
        cache[name] = None
        return None
    allowed = collections.defaultdict(set)
    if 'variants' in data:
        for key in data['variants']:
            for part in filter(None, key.split(',')):
                k, v = part.split('=')
                allowed[k].add(v)
    for case in data.get('multipart', []):
        conditions = case.get('when', {})
        for cond in conditions.get('OR', conditions.get('AND', [conditions])):
            for k, v in cond.items():
                allowed[k].update(str(v).split('|'))
    if 'multipart' in data:
        # Multipart files name only the values that add a part; the default (false, or none for walls) adds nothing.
        for values in allowed.values():
            if 'true' in values:
                values.add('false')
            if values & {'low', 'tall'}:
                values.add('none')
    cache[name] = allowed
    return allowed


def validate_states(tag, states, jar):
    for entry in states:
        name = entry['Name']
        props = entry.get('Properties', {})
        check(name not in FORBIDDEN, f'{tag}: forbidden block {name}')
        check(not any(s in name.split(':')[1] for s in SNOW) or name.endswith('snowy'), f'{tag}: snow or ice block {name}')
        if name.endswith('_bed'):
            expected = BEDS
        elif name in ENTITY_RENDERED:
            expected = ENTITY_RENDERED[name]
        else:
            expected = None
        allowed = blockstate_props(jar, name)
        check(allowed is not None, f'{tag}: unknown block {name}')
        if allowed is None:
            continue
        if expected is not None:
            for k, v in props.items():
                check(k in expected and v in expected[k], f'{tag}: {name}: bad property {k}={v}')
            continue
        for k, v in props.items():
            # Properties that never change the model (waterlogged, powered, a fence's sides, a wall's up) are
            # absent from some blockstate files; accept the vanilla value sets for those.
            known = allowed.get(k)
            if known is None:
                known = {'waterlogged': {'true', 'false'}, 'powered': {'true', 'false'}, 'occupied': {'true', 'false'},
                         'signal_fire': {'true', 'false'}, 'instrument': {'harp'}, 'note': {str(i) for i in range(25)},
                         'snowy': {'true', 'false'}, 'power': {str(i) for i in range(16)}, 'open': {'true', 'false'},
                         'inverted': {'true', 'false'}}.get(k)
            check(known is not None and v in known, f'{tag}: {name}: property {k}={v} not in {sorted(known or [])}')


# ------------------------------------------------------------------------------------------------ rotation
def rot_pos(p, turns):
    x, y, z = p
    for _ in range(turns):
        x, z = SIZE - 1 - z, x
    return (x, y, z)


def rot_box(box, turns):
    a, b = rot_pos(box[0], turns), rot_pos(box[1], turns)
    return (tuple(min(i, j) for i, j in zip(a, b)), tuple(max(i, j) for i, j in zip(a, b)))


def rot_dir(d, turns):
    for _ in range(turns):
        d = CW[d]
    return d


def rot_state(state, turns):
    if not turns or 'Properties' not in state:
        return state
    props = dict(state['Properties'])
    out = {}
    for k, v in props.items():
        if k == 'facing' and v in FACING4:
            out[k] = rot_dir(v, turns)
        elif k == 'rotation':
            out[k] = str((int(v) + 4 * turns) % 16)
        elif k == 'axis' and v in ('x', 'z'):
            out[k] = v if turns % 2 == 0 else {'x': 'z', 'z': 'x'}[v]
        elif k in FACING4:
            out[rot_dir(k, turns)] = v
        else:
            out[k] = v
    return {'Properties': dict(sorted(out.items())), 'Name': state['Name']}


def rotate(world, turns):
    return {rot_pos(p, turns): rot_state(s, turns) for p, s in world.items()}


# ------------------------------------------------------------------------------------------------ checks
def check_world(tag, world, size_y, turns, reserved, legacy_bays):
    def name(p):
        s = world.get(p)
        return s['Name'] if s else None

    def passable(p):
        return name(p) in PASSABLE

    def support(p):
        n = name(p)
        return n is not None and n not in PASSABLE and not n.endswith(TALL)

    def standable(p):
        x, y, z = p
        return passable(p) and passable((x, y + 1, z)) and support((x, y - 1, z))

    R = lambda p: rot_pos(p, turns)  # noqa: E731

    def clear_box(label, box, floor=False):
        (ax, ay, az), (bx, by, bz) = rot_box(box, turns)
        for x in range(ax, bx + 1):
            for z in range(az, bz + 1):
                for y in range(ay, by + 1):
                    check(passable((x, y, z)), f'{tag}: {label} blocked at {(x, y, z)}: {name((x, y, z))}')
                if floor:
                    check(support((x, ay - 1, z)), f'{tag}: {label} has no solid floor at {(x, ay - 1, z)}')

    for x in range(SIZE):
        for z in range(SIZE):
            check(support((x, 0, z)), f'{tag}: floor missing or soft at ({x}, 0, {z}): {name((x, 0, z))}')
    for label, p in [('centre', CONTRACT['centre'])] + [(f'guard {g}', g) for g in CONTRACT['guards']]:
        check(standable(R(p)), f'{tag}: {label} at {R(p)} is not a clear standing spot')
    # Nothing that hangs, stands or is mounted may lack its supporting block; nothing floats free.
    for (x, y, z), state in world.items():
        n, props = state['Name'], state.get('Properties', {})
        short = n.split(':')[1]
        if n.endswith(('wall_banner', 'wall_torch')):
            dx, dy, dz = OPPOSITE[props['facing']]
            check(support((x + dx, y, z + dz)), f'{tag}: {n} at {(x, y, z)} has no wall behind it')
        elif any(k in short for k in NEEDS_FLOOR) or n in ('minecraft:torch', 'minecraft:bell'):
            below = name((x, y - 1, z)) or ''
            check(support((x, y - 1, z)) or below.endswith('_wall'), f'{tag}: {n} at {(x, y, z)} has nothing under it')
        elif short.endswith(RODS):
            check(name((x, y - 1, z)) not in (None, 'minecraft:air'), f'{tag}: {n} at {(x, y, z)} has nothing under it')
        elif n == 'minecraft:lantern':
            below, above = name((x, y - 1, z)), name((x, y + 1, z))
            ok = (above not in PASSABLE and above is not None) if props.get('hanging') == 'true' else (below not in PASSABLE and below is not None)
            check(ok, f'{tag}: lantern at {(x, y, z)} (hanging={props.get("hanging")}) is unsupported')
        if y == 0:
            check(not falling(n), f'{tag}: falling block {n} in the floor at {(x, y, z)}')
        elif n != 'minecraft:air':
            near = [(x + 1, y, z), (x - 1, y, z), (x, y + 1, z), (x, y - 1, z), (x, y, z + 1), (x, y, z - 1)]
            check(any(name(q) not in (None, 'minecraft:air') for q in near), f'{tag}: {n} at {(x, y, z)} floats free')
            if falling(n):
                check(support((x, y - 1, z)), f'{tag}: falling block {n} at {(x, y, z)} is not resting on a block')
    bell_pos = (17, 1, 47) if reserved else CONTRACT['bell']
    bell = world.get(R(bell_pos))
    check(bell is not None and bell['Name'] == 'minecraft:bell' and bell['Properties']['attachment'] == 'floor',
          f'{tag}: alert bell is {bell}')
    bx, by, bz = R(bell_pos)
    check(support((bx, 0, bz)) and passable((bx, 2, bz)) and passable(R((18, 1, 47) if reserved else CONTRACT['bell_front'])),
          f'{tag}: alert bell is not on a floor or not reachable')
    lamp = world.get(R(CONTRACT['lamp']))
    check(lamp == {'Properties': {'lit': 'false'}, 'Name': 'minecraft:redstone_lamp'}, f'{tag}: alert lamp is {lamp}')
    check(name(R(CONTRACT['switch'])) == 'minecraft:air', f'{tag}: lamp switch cell is {name(R(CONTRACT["switch"]))}')
    door = R(CONTRACT['door'])
    check(passable(door) and passable((door[0], 2, door[2])), f'{tag}: tower door at {door} is blocked')
    clear_box('gate opening', CONTRACT['gate'])
    clear_box('approach lane', CONTRACT['lane'])
    for i, box in enumerate(CONTRACT['roads']):
        clear_box(f'yard loop leg {i}', box)
    for label, box in legacy_bays:
        clear_box(f'bay {label}', box)
    if reserved:
        check(all(name(R((24, 5, z))) == 'minecraft:air' for z in (46, 47)),
              f'{tag}: alert lamp hidden from approach')
        for label, (x, z, xx, zz) in ROUTES.items():
            clear_box(label, ((x, 1, z), (xx, 4, zz)), floor=True)
        for label, spot in RESERVED.items():
            clear_box(label, spot['box'], floor=True)
            check(standable(R(spot['pos'])), f'{tag}: {label} centre {R(spot["pos"])} is not clear and supported')
    chest = world.get(R(CONTRACT['chest']))
    check(chest is not None and chest['Name'] == 'minecraft:chest', f'{tag}: loot chest missing at {R(CONTRACT["chest"])}')

    start = R(CONTRACT['path_start'])
    goals = {R(p) for p in CONTRACT['path_goals']}
    seen = {start}
    queue = collections.deque([start])
    reached = None
    while queue:
        p = queue.popleft()
        if p in goals:
            reached = p
            break
        x, y, z = p
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            for dy in (1, 0, -1, -2, -3):
                q = (x + dx, y + dy, z + dz)
                if q in seen or not (0 <= q[0] < SIZE and 1 <= q[1] < size_y - 1 and 0 <= q[2] < SIZE):
                    continue
                if not standable(q):
                    continue
                # Up one only onto a stair (a step), never a full-block jump; falling needs a clear drop.
                if dy == 1 and not (name((q[0], q[1] - 1, q[2])) or '').endswith('_stairs'):
                    continue
                if dy == 1 and not passable((x, y + 2, z)):
                    continue
                if dy < 0 and not all(passable((q[0], yy, q[2])) for yy in range(q[1], y + 2)):
                    continue
                seen.add(q)
                queue.append(q)
                break
    check(reached is not None, f'{tag}: the loot chest cannot be reached on foot from the gate without jumping')
    return reached


def load(path):
    root = nbt.read(path)
    palette = root['palette']
    world, chests, entity_blocks = {}, [], collections.Counter()
    for b in root['blocks']:
        state = palette[b['state']]
        world[tuple(b['pos'])] = state
        if 'nbt' in b:
            entity_blocks[state['Name']] += 1
            if state['Name'] == 'minecraft:chest':
                chests.append((tuple(b['pos']), b['nbt']))
    return root, world, chests, entity_blocks


def core_frame(world):
    return {(x - 16, y, z - 32): state for (x, y, z), state in world.items()}


def check_airfield(world, layout, jar):
    import build_decor as decor
    pads = [[8, 1, -16], [40, 1, -16]]
    bays = [[-8, 1, 28], [56, 1, 28]]
    homes = [[6, 1, -2], [42, 1, -2], [-6, 1, 16], [54, 1, 16]]
    lamps = [[-10, 12, 4], [58, 12, 4]]
    for key, value in [('core_offset', [16, 0, 32]), ('helipads', pads), ('ground_bays_north', bays),
                       ('extra_guard_feet', homes), ('lookout_lamps', lamps)]:
        check(layout[key] == value, f'airfield: wrong {key}')
    if jar:
        start = json.loads(jar.read('data/minecraft/worldgen/structure/pillager_outpost.json'))
        check(start['start_pool'] == 'minecraft:pillager_outpost/base_plates'
              and start['max_distance_from_center'] >= 40
              and start['project_start_to_heightmap'] == 'WORLD_SURFACE_WG', 'unexpected outpost placement')
    for region in decor.REGIONS:
        decor.build_combo(region, 3, world, failures)
    for turn in range(4):
        # Rotate in the 80-wide template, then recover positions from the rotated core origin.
        def actual(x, y, z):
            for _ in range(turn):
                x, z = 79 - z, x
            return x, y, z

        ox, _, oz = actual(16, 0, 32)

        def block(x, y, z):
            a, b = x, z
            for _ in range(turn):
                a, b = -b, a
            check((ox + a, y, oz + b) == actual(x + 16, y, z + 32), 'incorrect rotated origin')
            return world.get((x, y, z), {}).get('Name')

        def clear(x, z, top):
            check(all(block(x, y, z) == 'minecraft:air' for y in range(1, top + 1)),
                  f'airfield blocked at {x},{z} through {top}')

        for x in range(-16, 64):
            for z in range(-32, 48):
                floor = block(x, 0, z)
                check(floor and floor not in PASSABLE and not falling(floor), f'airfield floor {x},{z}')
        for x, _, z in pads:
            for u in range(-10, 11):
                for v in range(-10, 11):
                    clear(x + u, z + v, 24)
                    if (2 <= abs(u) <= 3 and abs(v) <= 4) or (abs(u) < 2 and abs(v) <= 1):
                        check(block(x + u, 0, z + v) == 'minecraft:white_concrete', 'missing H')
        for x, _, z in bays:
            for u in range(-3, 4):
                for v in range(12, 48):
                    clear(x + u, v, 6)
        for x, y, z in lamps:
            check(block(x, y, z) == 'minecraft:redstone_lamp' and block(x, y - 1, z) == 'minecraft:orange_concrete'
                  and block(x, y + 1, z) == 'minecraft:air', 'bad lookout')
            check(all(block(x, h, z + 1) == 'minecraft:ladder' for h in range(1, 9)), 'broken ladder')
            clear(x, z + 2, 3)
        for x, _, z in homes:
            clear(x, z, 3)
        for a, b, lane in [(-6, 6, -4), (42, 54, 52)]:
            for x in range(a, b + 1):
                clear(x, -2, 3)
                clear(x, 16, 3)
            for z in range(-2, 17):
                clear(lane, z, 3)
        for left, right, bend in ((-13, -4, -9), (51, 60, 49)):
            for z in range(-28, 48):
                start = left if z <= -5 or z >= 13 else bend
                width = 10 if start == left else 8
                for x in range(start, start + width):
                    clear(x, z, 6)
            for z in (13, 31):
                for x in (range(-13, 2) if left < 0 else range(46, 61)):
                    for v in range(z, z + 8):
                        clear(x, v, 6)
        for left in (-13, 47):
            for x in range(left, left + 14):
                for z in range(9, 23):
                    clear(x, z, 6)
        for x in (-2, 49):
            for z in range(38, 43):
                clear(x, z, 3)
    notes.append(f'airfield: four rotations, 2 decks, 2 roads, 4 homes, 2 lookouts, {len(decor.REGIONS)} decor sets')


def check_template(tag, path, layout_path, jar, reserved):
    root, world, chests, entity_blocks = load(path)
    layout = json.load(open(layout_path, encoding='utf-8'))
    size = root['size']
    width = 80 if tag == 'yard_airfield' else SIZE
    check(size == layout['size'] == [width, 25, width], f'{tag}: unexpected size {size}')
    if tag == 'yard_airfield':
        world = core_frame(world)
        chests = [((x - 16, y, z - 32), data) for (x, y, z), data in chests]
        check_airfield(world, layout, jar)
    check(root.get('DataVersion') == 4790, f"{tag}: DataVersion {root.get('DataVersion')}, expected 4790 for 26.1.2")
    check(root['entities'] == [], f'{tag}: the template contains entities')
    for b in root['blocks']:
        x, y, z = b['pos']
        check(0 <= x < size[0] and 0 <= y < size[1] and 0 <= z < size[2], f'{tag}: block outside size at {b["pos"]}')
    check(len(chests) == 1, f'{tag}: {len(chests)} chests, expected one')
    if chests:
        check(chests[0][1].get('LootTable') == 'minecraft:chests/pillager_outpost', f'{tag}: chest loot is {chests[0][1]}')
        check(chests[0][0] == CONTRACT['chest'] and list(chests[0][0]) == layout['tower']['loot_chest'],
              f'{tag}: loot chest at {chests[0][0]}')
    check(layout['centre'] == list(CONTRACT['centre']) and [tuple(g) for g in layout['guard_feet']] == CONTRACT['guards'],
          f'{tag}: manifest centre or guards disagree with the contract')
    check(layout['alert_bell']['pos'] == ([17, 1, 47] if reserved else list(CONTRACT['bell'])) and layout['alert_lamp']['pos'] == list(CONTRACT['lamp']),
          f'{tag}: manifest bell or lamp disagree with the contract')
    legacy_bays = []
    if reserved:
        check(layout.get('variant') == VARIANTS[tag.split('_', 1)[1]], f'{tag}: manifest variant {layout.get("variant")}')
        check(layout.get('start') == 'jeg:outpost/' + tag, f'{tag}: manifest start {layout.get("start")}')
        beds = collections.Counter(s['Properties']['part'] for s in world.values() if s['Name'].endswith('_bed'))
        count = {'yard_field': 12, 'yard_depot': 4, 'yard_highland': 6, 'yard_airfield': 6}[tag]
        check(beds == {'head': count, 'foot': count}, f'{tag}: housing changed {beds}')
        check(layout['gate']['opening']['x'] == [18, 29] and layout['road_width'] == 8 and
              layout['main_width'] == 10, f'{tag}: wrong gate or road manifest')
        for x in range(1, 47):
            for y in (1, 2):
                solid = world[x, y, 45]['Name'] != 'minecraft:air'
                check(solid == (x < 18 or x > 29), f'{tag}: checkpoint at {x}, {y}')
        print(f'{tag}: {count} beds, gate 12, spine 10, loop 8, turns 14, clear height 4')
        spots = {b['id']: b for b in layout['bays']}
        overhang = spots.get('tank', {}).get('overhang', {})
        check((tuple(overhang.get('min', ())), tuple(overhang.get('max', ()))) == RESERVED['tank_overhang']['box'],
              f'{tag}: manifest tank overhang is {overhang}')
        for label, spot in RESERVED.items():
            if label == 'tank_overhang':
                continue
            entry = layout['sentry'] if label == 'sentry' else spots.get(label)
            check(entry is not None and tuple(entry['pos']) == spot['pos'] and entry['facing'] == spot['facing']
                  and (tuple(entry['min']), tuple(entry['max'])) == spot['box'],
                  f'{tag}: manifest {label} disagrees with the contract: {entry}')
    else:
        legacy_bays = [(b['id'], (tuple(b['min']), tuple(b['max']))) for b in layout['bays']]
    if jar is not None:
        states = list({json.dumps(rot_state(s, t), sort_keys=True): rot_state(s, t)
                       for s in root['palette'] for t in range(4)}.values())
        validate_states(tag, states, jar)
    reached = []
    for turns in range(4):
        reached.append(check_world(f'{tag} r{turns * 90}', rotate(world, turns), size[1], turns, reserved, legacy_bays))
    solid = sum(1 for s in world.values() if s['Name'] != 'minecraft:air')
    print(f'{tag}: {len(root["blocks"])} positions, {solid} non-air, {len(root["palette"])} states, '
          f'block entities {dict(sorted(entity_blocks.items()))}')
    print(f'  chest path in rotations 0/90/180/270: {["found" if r else "NONE" for r in reached]}')
    return {p for p, s in world.items() if s['Name'] != 'minecraft:air'}, world


def main():
    jar_path = find_jar()
    jar = zipfile.ZipFile(jar_path) if jar_path and os.path.exists(jar_path) else None
    if jar is None:
        failures.append('no 26.1.2 client jar found to validate block states (pass its path)')
    else:
        notes.append(f'block states checked against {jar_path}, all four rotations')

    with open(TEMPLATE, 'rb') as f:
        md5 = hashlib.md5(f.read()).hexdigest()
    check(md5 == LEGACY_MD5, f'legacy yard_v1.nbt changed: md5 {md5}, expected {LEGACY_MD5}')
    check_template('yard_v1', TEMPLATE, LAYOUT, jar, reserved=False)
    shapes = {}
    for v in VARIANTS:
        shapes[v], _ = check_template(f'yard_{v}', os.path.join(STRUCTURES, f'yard_{v}.nbt'),
                                      os.path.join(HERE, f'yard_{v}.layout.json'), jar, reserved=True)
    # Geometry, not palette: the occupied cells of each pair of variants must differ substantially.
    names = list(VARIANTS)
    for i in range(len(names)):
        for j in range(i + 1, len(names)):
            diff = len(shapes[names[i]] ^ shapes[names[j]])
            notes.append(f'{names[i]} vs {names[j]}: {diff} cells differ in shape')
            check(diff >= 1000, f'{names[i]} and {names[j]} differ in only {diff} occupied cells')

    meta = json.load(open(MCMETA, encoding='utf-8'))
    pack = meta.get('pack', {})
    check(pack.get('min_format') == [101, 1], f"pack.mcmeta min_format {pack.get('min_format')}, expected [101, 1]")
    check('description' in pack, 'pack.mcmeta has no description')
    pool = json.load(open(POOL, encoding='utf-8'))
    elements = pool.get('elements', [])
    check(pool.get('fallback') == 'minecraft:empty', 'jeg_yards fallback is not minecraft:empty')
    verify_history()
    starts = [f'yard_{v}' for v in VARIANTS] + ['v2/' + path for path in REGIONAL]
    starts.append('coastal/v1/coast_battery')
    for entry in elements:
        location = entry['element']['location']
        check(location.startswith('jeg:outpost/') and os.path.isfile(os.path.join(
            STRUCTURES, location.removeprefix('jeg:outpost/') + '.nbt')), f'unresolved {location}')
        check(entry['element'].get('processors') == {'processors': []}, f'unexpected processors for {location}')
    check(sorted(e['element'].get('location') for e in elements) == sorted('jeg:outpost/' + p for p in starts),
          f'jeg_yards starts are {[e["element"].get("location") for e in elements]}')
    check(all(e['weight'] == 1 for e in elements), 'jeg_yards catalog entries must have weight 1')
    check(all(e['element'].get('projection') == 'rigid' and e['element'].get('element_type') == 'minecraft:single_pool_element'
              for e in elements), 'jeg_yards elements are not rigid single_pool_elements')
    data_files = []
    for dirpath, _, files in os.walk(os.path.join(PACK, 'data')):
        for f in files:
            data_files.append(os.path.relpath(os.path.join(dirpath, f), PACK).replace(os.sep, '/'))
    expected = sorted([f'data/jeg/structure/outpost/{path}.nbt' for path in [*starts, *REGIONAL, 'yard_v1']]
                      + ['data/minecraft/worldgen/template_pool/pillager_outpost/jeg_yards.json'])
    check(sorted(data_files) == expected, f'unexpected pack data files {sorted(data_files)}')

    for n in notes:
        print(n)
    if failures:
        print(f'FAIL: {len(failures)} problem(s)')
        for f in failures[:80]:
            print('  ' + f)
        sys.exit(1)
    print('PASS')


if __name__ == '__main__':
    main()
