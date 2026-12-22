"""Open gun decks in core coordinates, including the two independent airfield lookouts."""
from camps import Kit
from v3.air_arch import Flight

# Skirt, cap slab, reinforced cheeks, recognition stripe.
ARMOUR = {
    'field': ('spruce_planks', 'spruce', 'dark_oak_planks', 'green_terracotta'),
    'kasbah': ('smooth_sandstone', 'cut_sandstone', 'chiseled_sandstone', 'cyan_terracotta'),
    'depot': ('polished_deepslate', 'waxed_exposed_cut_copper', 'deepslate_tiles', 'orange_terracotta'),
    'highland': ('stone_bricks', 'stone_brick', 'chiseled_stone_bricks', 'polished_andesite'),
    'airfield': ('gray_concrete', 'polished_andesite', 'polished_deepslate', 'yellow_concrete'),
    'polar': ('light_gray_concrete', 'smooth_quartz', 'white_concrete', 'red_concrete'),
    'stockade': ('dark_oak_planks', 'polished_blackstone', 'polished_blackstone_bricks', 'waxed_cut_copper'),
}


def mounts(name):
    if name in ARMOUR:
        yield 7, 9, 41, False
    if name in ('depot', 'highland', 'polar'):
        yield 40, 9, 41, name != 'polar'
    if name == 'airfield':
        for x in (-10, 58):
            yield x, 13, 9, False


def rim(name, x, y, z, mixed):
    _, cap, cheek, stripe = ARMOUR[name]
    # On a shared sentry deck keep plates within the shadow of the existing four-block apron.
    if mixed:
        yield (x-4, y, z-2), cap + '_slab'
        yield (x-4, y, z-1), cap + '_slab'
        for u in range(-3, 4):
            yield (x+u, y, z-3), 'iron_trapdoor'
        for u, v in ((-3, -2), (-3, -1), (3, -1)):
            yield (x+u, y, z+v), 'iron_trapdoor'
        return
    for u in range(-4, 5):
        for v in range(-4, 5):
            a, b = abs(u), abs(v)
            if not (max(a, b) == 4 and a+b <= 6 or a == b == 3):
                continue
            if y == 13:
                if v == -4 and u in (1, 2):
                    continue
            elif u == (-4 if x == 7 else 4) and v in (-2, -1):
                continue
            block = cheek if a+b == 6 else stripe if a+b == 5 and a == 4 else cap + '_slab'
            yield (x+u, y, z+v), block


def apply(g, name):
    k = Flight(g) if name == 'airfield' else Kit(g)
    for x, y, z, mixed in mounts(name):
        skirt, _, cheek, stripe = ARMOUR[name]
        if y == 13:
            # Continue from the cabin floor, clear of the mast ladder and the lamp at z4.
            k.fill(x+2, 8, 3, x+2, 11, 3, cheek)
            k.fill(x+1, 8, 3, x+1, 11, 3, 'ladder', facing='west', waterlogged=False)
            k.slab(x+1, 12, 4, 'polished_andesite')
            for i in (-2, 2):
                k.fill(x+i, 7, 8, x+i, 7, 9, cheek)
                k.put(x+i, 8, 9, cheek)
                k.fill(x+i, 8, 10, x+i, 10, 10, cheek)
                k.fill(x+i, 11, 10, x+i, 11, 12, cheek)
            k.put(x, 11, z, 'iron_block')
            for u in range(-4, 5):
                for v in range(-4, 5):
                    if abs(u)+abs(v) <= 6:
                        k.put(x+u, 12, z+v, 'polished_andesite')
            k.put(x, 12, z, 'iron_block')
        for u in range(-3, 4):
            for v in range(-3, 4):
                if max(abs(u), abs(v)) == 3:
                    k.put(x+u, y-1, z+v, stripe if not u or not v else skirt)
                elif abs(u)+abs(v) == 3:
                    k.put(x+u, y-1, z+v, cheek)
        for (i, h, j), block in rim(name, x, y, z, mixed):
            if block == 'iron_trapdoor':
                k.put(i, h, j, block, facing='north', half='bottom', open=False, powered=False, waterlogged=False)
                continue
            k.put(i, h-1, j, skirt if block == cheek else cheek)
            if block.endswith('_slab'):
                k.slab(i, h, j, block.removesuffix('_slab'))
            else:
                k.put(i, h, j, block)


def checked_core(core, name):
    """Verify the only permitted raised armour before applying the original clear-deck contract."""
    clear = core.copy()
    for mount in mounts(name):
        x, y, z, mixed = mount
        if mixed:
            for i in range(30, 45):
                for j in range(37, 41):
                    assert core[i, 8, j]['Name'] != 'minecraft:air'
        for p, block in rim(name, *mount):
            assert core[p]['Name'] == 'minecraft:' + block, (name, p)
            if block.endswith('_slab'):
                assert core[p]['Properties'] == {'type': 'bottom', 'waterlogged': 'false'}
            if block == 'iron_trapdoor':
                assert core[p]['Properties'] == dict(facing='north', half='bottom', open='false',
                                                     powered='false', waterlogged='false')
            clear[p] = {'Name': 'minecraft:air'}
        if y == 13:
            assert all(core[x, h, z]['Name'] == 'minecraft:iron_block' for h in (11, 12))
            for i in (-2, 2):
                for h, j in ((7, 6), (7, 7), (7, 8), (7, 9), (8, 9), (8, 10), (9, 10), (10, 10), (11, 10)):
                    assert core[x+i, h, j]['Name'] == 'minecraft:' + ARMOUR[name][2]
            assert all(core[x, h, 5]['Name'] == 'minecraft:ladder' for h in range(1, 9))
            assert all(core[x+1, h, 3]['Name'] == 'minecraft:ladder' for h in range(8, 12))
            assert core[x, 12, 4]['Name'] == 'minecraft:redstone_lamp'
            for i in range(x-4, x+5):
                for j in range(4, z+5):
                    for h in range(y, 25):
                        assert clear[i, h, j]['Name'] == 'minecraft:air', (i, h, j)
    return clear
