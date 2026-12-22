"""Compile explicit family tokens and replay JEG's local-coordinate palette in Python."""
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
FAMILIES = ('field', 'depot', 'highland', 'airfield', 'polar', 'kasbah', 'stockade')
REGIONS = 'SNOW DESERT BADLANDS SAVANNA TAIGA CHERRY MEADOW MOUNTAIN FOREST JUNGLE PLAINS OTHER'.split()
TOKENS = 'GWCSFP'
MASK = (1 << 64) - 1


def read_skin(path):
    return json.loads(Path(path).read_text(encoding='utf8'))


def mix(n):
    n &= MASK
    n = ((n ^ (n >> 30)) * 0xbf58476d1ce4e5b9) & MASK
    n = ((n ^ (n >> 27)) * 0x94d049bb133111eb) & MASK
    return n ^ (n >> 31)


def pack(x, y, z):
    return (y << 14) | (z << 7) | x


def changes(data, family, region, seed):
    variant = FAMILIES.index(family) + 1
    palette = data['regions'][region]
    for token, layer in data['families'][family].items():
        base = layer['baseline']
        weights = palette.get(token, {base: 1})
        salt = seed ^ (variant << 40) ^ (ord(token) << 32)
        size = layer['scale']
        for pos in layer['positions']:
            x, y, z = pos & 127, pos >> 14, pos >> 7 & 127
            fine = mix(salt ^ pos)
            group = pack(x // size, y // size, z // size)
            value = fine if fine & 7 == 0 else mix(salt ^ group ^ 0xa53c91)
            roll = value % sum(weights.values())
            for block, weight in weights.items():
                if roll < weight:
                    yield (x, y, z), base, block
                    break
                roll -= weight


def protected(name, x, y, z):
    if name == 'airfield':
        x, z = x - 16, z - 32
    return (22 <= x <= 26 and 5 <= z <= 9 and y == 10
            or 23 <= x <= 24 and 45 <= z <= 47 and y <= 3
            or x in (2, 45) and 38 <= z <= 39 and 1 <= y <= 10
            or y >= 8 and (12 <= x <= 16 or 31 <= x <= 35) and 37 <= z <= 40
            or y >= 8 and (4 <= x <= 10 or 37 <= x <= 43) and 38 <= z <= 44
            or name == 'highland' and 17 <= x <= 30 and 45 <= z <= 46 and 5 <= y <= 8)


def compile_family(name, template, tokens, boxes=()):
    width = 80 if name == 'airfield' else 48
    assert list(template['size']) == [width, 25, width]
    forbidden = set()
    for kind, x0, y0, z0, x1, y1, z1 in [*boxes, *tokens.get('protected_extra', [])]:
        forbidden.update((x, y, z) for x in range(x0, x1+1) for y in range(y0, y1+1) for z in range(z0, z1+1))
    states = {tuple(b['pos']): template['palette'][b['state']] for b in template['blocks'] if 'nbt' not in b}
    layers, seen = {}, set()
    for token, points in sorted(tokens['positions'].items()):
        if not points:
            continue
        assert token in TOKENS and len(token) == 1
        base = tokens['baseline'][token].removeprefix('minecraft:')
        assert base not in ('air', 'barrel', 'structure_void', 'water', 'lava', 'glass', 'sea_lantern', 'glowstone')
        ids = []
        for x, y, z in points:
            p = x, y, z
            assert 0 <= x < width and 0 <= z < width and 0 <= y < 25
            assert token != 'G' or y == 0, (name, token, p)
            assert p not in seen and p not in forbidden and not protected(name, *p), (name, token, p)
            seen.add(p)
            state = states.get(p, {})
            assert state.get('Name') == 'minecraft:' + base and not state.get('Properties'), (name, token, p, state, base)
            if token == 'C':
                below = states.get((x, y-1, z), {}).get('Name', 'minecraft:air')
                assert below not in ('minecraft:air','minecraft:structure_void'), (name, 'unsupported cap', p)
            ids.append(pack(*p))
        layers[token] = dict(baseline=base, scale={'G':3, 'W':4, 'C':3, 'S':6, 'F':6, 'P':1}[token],
                             positions=sorted(ids))
    assert 'G' in layers and 'C' in layers, (name, 'missing ground or roof')
    return layers


def write_skin(path, families):
    assert set(families) == set(FAMILIES)
    palettes = read_skin(HERE/'palettes.json')
    assert set(palettes) == set(REGIONS)
    for region, choices in palettes.items():
        if region in ('PLAINS','OTHER'):
            assert not choices
            continue
        assert set(choices) == set(TOKENS)
        for token, weights in choices.items():
            assert weights and all(isinstance(v,int) and v > 0 for v in weights.values())
            for block in weights:
                assert block not in ('sand','red_sand') or token == 'G'
                for prefix, allowed in [('snow', 'SNOW'), ('sand', 'DESERT'), ('red_sand','BADLANDS'),
                                        ('cherry','CHERRY'), ('jungle','JUNGLE'), ('acacia','SAVANNA')]:
                    if block.startswith(prefix):
                        assert region == allowed, (region, block)
    data = dict(regions=palettes, families={n:families[n] for n in FAMILIES})
    Path(path).write_bytes((json.dumps(data, separators=(',', ':'))+'\n').encode())
    return data
