"""Verify the checked-in coastal NBT, including clear routes and port sweep in each rotation."""

from collections import deque
from hashlib import sha256
from itertools import product
import json
from math import cos, floor, radians, sin
from pathlib import Path
from tempfile import TemporaryDirectory

from build_field_camps import POOL, ROOT, STRUCTURES
from coastal_battery import ENTRIES, MOUNT_X, SIZE, TEMPLATE, build
import nbt
from verify_yard_v1 import rot_state

AIR = 'minecraft:air'
GUARD = (16, 3)
LEGACY = {
    'regional/coast_battery.nbt': '86f3434056f9fc2b65c32f01ca3289c4a159d016b57cb7cdbe8a0761c547ec9f',
    'v2/regional/coast_battery.nbt': '7bd9e696095519946d7dccc109f620bce24982ea1e33ed639d4edbea6752970c',
}


def rotate(x, z, turns):
    return ((x, z), (-z, x), (-x, -z), (z, -x))[turns]


def name(state):
    return state.get('Name')


def is_air(block):
    return name(block) == AIR


def check_geometry(blocks, turns, weapon):
    world = {(*rotate(x, z, turns), y): rot_state(state, turns) for (x, y, z), state in blocks.items()}

    def at(x, y, z):
        return world.get((*rotate(x, z, turns), y), {})

    for x, z in product(range(SIZE[0]), range(SIZE[2])):
        assert all(at(x, y, z) and not is_air(at(x, y, z)) for y in range(3)), (turns, x, z, 'foundation')

    for entry in ENTRIES:
        for x in (entry, entry + 1):
            stair = at(x, 3, 0)
            assert name(stair) == 'minecraft:stone_brick_stairs', (turns, x, 'entry step')
            assert stair['Properties']['facing'] == ('south', 'west', 'north', 'east')[turns]
            assert stair['Properties']['half'] == 'bottom'
            for z in range(4):
                assert all(is_air(at(x, y, z)) for y in (4, 5)), (turns, x, z, 'landing')

        # Traverse at feet y4. Simulate the wide entity box at each occupied pad.
        start = rotate(entry, 1, turns)
        goals = {rotate(*GUARD, turns), *(rotate(x + 3, 10, turns) for x in MOUNT_X)}
        blocked = {rotate(x + dx, z, turns)
                   for x in MOUNT_X for dx in range(-2, 3) for z in range(8, 13)}

        def walkable(pos):
            x, z = pos
            return (pos not in blocked
                    and name(world.get((x, z, 3), {})) in (
                        'minecraft:polished_andesite', 'minecraft:cyan_terracotta', 'minecraft:smooth_stone')
                    and all(is_air(world.get((x, z, y), {})) for y in (4, 5)))

        seen = {start}
        queue = deque([start])
        while queue:
            x, z = queue.popleft()
            for pos in ((x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)):
                if pos not in seen and walkable(pos):
                    seen.add(pos)
                    queue.append(pos)
        assert goals <= seen, (turns, entry, 'unreachable', goals - seen)

    turret = weapon['turret']
    pivot_y = turret['origin_y'] + turret['barrel_y']
    pivot_z = turret['barrel_z']
    barrel_end = weapon['weapons'][0]['muzzle']['z']
    for x in MOUNT_X:
        for bx, by, bz in product(range(x - 2, x + 3), range(4, 9), range(8, 13)):
            assert is_air(at(bx, by, bz)), (turns, x, (bx, by, bz), 'housing volume')
        for bx, bz in product(range(x - 3, x + 4), range(7, 16)):
            assert name(at(bx, 9, bz)) == ('minecraft:gray_concrete' if bz == 15
                                         else 'minecraft:light_gray_concrete'), (turns, x, 'roof')
        for bx, by, bz in product(range(x - 3, x + 4), range(4, 9), range(14, 16)):
            open_port = abs(bx - x) <= 1 and 5 <= by <= 7
            cheek_reveal = abs(bx - x) == 3 and bz == 15 and 5 <= by <= 7
            assert is_air(at(bx, by, bz)) == (open_port or cheek_reveal), (turns, (bx, by, bz), 'front aperture')
        for bx, by in product((x - 4, x - 3, x + 3, x + 4), range(5, 8)):
            assert is_air(at(bx, by, 15)), (turns, bx, by, 'recessed wing')
            assert name(at(bx, by, 14)) in ('minecraft:stone_bricks', 'minecraft:cracked_stone_bricks')

        for yaw_deg, pitch_deg in product(range(-10, 11, 2), range(-8, 9, 2)):
            yaw, pitch = map(radians, (yaw_deg, pitch_deg))
            for sample in range(1, 41):
                distance = (barrel_end - pivot_z) * sample / 40
                local_z = pivot_z + distance * cos(pitch)
                bore_x = x + 0.5 + local_z * sin(yaw)
                bore_y = 4 + pivot_y + distance * sin(pitch)
                bore_z = 10.5 + local_z * cos(yaw)
                for dx, dy, dz in product((-0.30, 0.30), (-0.32, 0.32), (-0.18, 0.18)):
                    cell = tuple(map(floor, (bore_x + dx, bore_y + dy, bore_z + dz)))
                    if cell[2] < SIZE[2]:
                        assert is_air(at(*cell)), (turns, x, yaw_deg, pitch_deg, cell, 'barrel sweep')

    lights = [pos for pos, block in world.items() if name(block) == 'minecraft:sea_lantern']
    assert len(lights) == 16, (turns, 'fixture count')
    for x, z, y in lights:
        assert name(world.get((x, z, y + 1), {})) in (
            'minecraft:light_gray_concrete', 'minecraft:gray_concrete'), (turns, x, y, z, 'light mounting')


def main():
    for filename, digest in LEGACY.items():
        path = Path(STRUCTURES) / filename
        assert sha256(path.read_bytes()).hexdigest() == digest, filename
        assert nbt.read(path)['size'] == [11, 12, 21], filename

    with TemporaryDirectory(dir=ROOT) as temp:
        rebuilt = Path(temp) / TEMPLATE.name
        build(rebuilt)
        assert TEMPLATE.read_bytes() == rebuilt.read_bytes(), 'template differs from deterministic rebuild'

    structure = nbt.read(TEMPLATE)
    assert structure['size'] == list(SIZE) and not structure['entities']
    blocks = {tuple(block['pos']): structure['palette'][block['state']] for block in structure['blocks']}
    assert len(blocks) == len(structure['blocks']), 'duplicate block positions'
    assert all(all(0 <= n < extent for n, extent in zip(pos, SIZE)) for pos in blocks), 'out-of-bounds block'
    elements = json.loads(Path(POOL).read_text(encoding='utf-8'))['elements']
    for loc in ('v2/regional/coast_battery', 'coastal/v1/coast_battery'):
        matches = [item for item in elements if item['element']['location'] == 'jeg:outpost/' + loc]
        assert len(matches) == 1, loc
        assert matches[0]['element']['projection'] == 'rigid', loc

    weapon = json.loads((Path(ROOT) / 'src/main/resources/data/jeg/vehicles/mk42.json').read_text(encoding='utf-8'))
    for turns in range(4):
        check_geometry(blocks, turns, weapon)
    print('PASS: deterministic NBT, legacy hashes, four rotations, access, roof, light mounting and port clearance')


if __name__ == '__main__':
    main()
