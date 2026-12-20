"""Static check of OutpostGuards.waypoint (mirror its logic here if it changes) over every yard template (template-local, rotation 0; routing is local)."""
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.argv = ['x']
import verify_yard_v1 as V  # noqa: E402

WALK_X, NORTH_Z, SOUTH_Z = 25, 17, 34
HOMES = [(19, 34), (29, 34), (16, 19), (32, 19)]
CENTER = (24, 24)


def jdiv(a, b):
    return int(a / b)


def muster(h):
    return (24 + jdiv(h[0] - CENTER[0], 3), 40 + jdiv(h[1] - CENTER[1], 3))


def band(p):
    x, z = p
    if z <= 20: return 0
    if 31 <= z <= 37: return 1
    if 38 <= z <= 44 and 21 <= x <= 27: return 2
    return -1


def walkway(p):
    x, z = p
    return abs(x - WALK_X) <= 1 and 13 <= z <= 37 or 21 <= x <= 27 and 38 <= z <= 44


def waypoint(p, goal):
    target, here = band(goal), band(p)
    if target < 0 or here == target: return goal
    x, z = p
    if walkway(p):
        return goal if target == 2 else (WALK_X, NORTH_Z if target == 0 else SOUTH_Z)
    if here == 0: return (WALK_X, NORTH_Z)
    if here == 1: return (WALK_X, SOUTH_Z)
    if z >= 37: return (x, SOUTH_Z)
    if z <= 25: return (x, NORTH_Z)
    if 28 <= x <= 30 and z <= 27: return (WALK_X, z)
    if x >= 28 or x <= 20: return (x, SOUTH_Z)
    return (WALK_X, max(NORTH_Z, min(SOUTH_Z, z)))


def route(start, goal):
    legs, p = [], start
    for _ in range(8):
        n = waypoint(p, goal)
        legs.append((p, n))
        if n == goal: return legs
        p = n
    raise AssertionError(f'no convergence {start}->{goal}: {legs}')


ENTITY_BOXES = {k: v['box'] for k, v in V.RESERVED.items()}
OPEN = set(V.PASSABLE) | {'minecraft:structure_void'}


def cell_ok(world, x, z, legacy):
    for y in (1, 2):
        s = world.get((x, y, z))
        n = s['Name'] if s else 'minecraft:structure_void'
        if n not in OPEN and not n.endswith(('_carpet', 'pressure_plate')) and n != 'minecraft:snow':
            return f'{n} at y{y}'
    f = world.get((x, 0, z))
    if f is None or f['Name'] in ('minecraft:air', 'minecraft:water', 'minecraft:lava'):
        return f'no floor ({f and f["Name"]})'
    if f['Name'].endswith(V.TALL): return f'{f["Name"]} in floor'
    for name, ((x0, _, z0), (x1, _, z1)) in ENTITY_BOXES.items():
        if not legacy and x0 <= x <= x1 and z0 <= z <= z1:
            return f'inside {name} box'
    return None


def sweep(a, b):
    """Cells a 0.6-wide pillager touches walking centre-to-centre from a to b."""
    (ax, az), (bx, bz) = a, b
    steps = max(1, int(math.hypot(bx - ax, bz - az) * 8))
    cells = set()
    for i in range(steps + 1):
        t = i / steps
        cx, cz = ax + 0.5 + (bx - ax) * t, az + 0.5 + (bz - az) * t
        for dx in (-0.3, 0.3):
            for dz in (-0.3, 0.3):
                cells.add((math.floor(cx + dx), math.floor(cz + dz)))
    return cells


def main():
    failures, checked = [], 0
    starts = set(HOMES) | {muster(h) for h in HOMES}
    # Where the lane-B guard stuck (beside the sentry), and the gate apron.
    starts |= {(27, 30), (27, 31), (26, 29), (24, 44), (24, 41)}
    for tag in ['v1'] + list(V.VARIANTS):
        path = os.path.join(V.STRUCTURES, f'yard_{tag}.nbt')
        _, world, _, _ = V.load(path)
        if tag == 'airfield':
            world = V.core_frame(world)
        legacy = tag == 'v1'
        for s in sorted(starts):
            for goal in HOMES + [muster(h) for h in HOMES]:
                for a, b in route(s, goal):
                    for c in sweep(a, b):
                        checked += 1
                        why = cell_ok(world, *c, legacy)
                        # A start or goal cell is where the guard already stands or must stand.
                        if why and c not in (s, goal):
                            failures.append(f'{tag} {s}->{goal} leg {a}->{b} cell {c}: {why}')
    for f in sorted(set(failures))[:60]:
        print('FAIL', f)
    print(f'{len(set(failures))} failures, {checked} cell checks, routes:')
    for h in HOMES:
        print(' gate', muster(h), '->', h, [b for _, b in route(muster(h), h)],
              '| home->muster', [b for _, b in route(h, muster(h))])
    return 1 if failures else 0


sys.exit(main())
