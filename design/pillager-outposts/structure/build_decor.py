"""Biome decor for the Field Camp starts: designs, validates and generates OutpostDecor.java.

Run: python -I design/pillager-outposts/structure/build_decor.py [path/to/minecraft-client.jar]

Each OutpostRegion gets five small scenes (an entry piece, an accent, two yard pieces and a lane-side piece). Each
Field Camp variant puts them in its own set of slots: pockets of the yard and the apron outside the gate that are
air in that variant's template and off every route, reserved space and guard spot. A scene is written front-south
and turned to face its viewer.

For all 12 regions x 3 variants this script checks, against the actual template NBTs:
  every target cell is template air (never void, never a building), cells are unique, and nothing touches the roads,
  lane, gate, bays, tank pad and overhang, sentry plinth, guard spots or centre;
  every block has the support it needs in placement order (supports first), with standing lanterns only on full
  tops, fences or walls, hanging lanterns and chains under a solid face, ladders on a full side, flowers and petals on
  a grass block placed first, rails and carpets on a solid top;
  every lit campfire has open sky above it (template and decor), and SNOW has at least two lit campfires and several
  lanterns in every variant;
  block states are valid against the 26.1.2 jar in all four rotations, with no falling, flowing, ticking-hazard or
  snow blocks;
  then the whole verify_yard_v1 contract (routes, bays, pad, sentry, guards, lamp, bell, supports, floating blocks and
  the on-foot path to the loot chest) re-runs on the template with the decor merged in, in all four rotations.

It then writes src/main/java/ttv/migami/jeg/outpost/OutpostDecor.java (generated; do not edit by hand) and
decor_landmarks.md with the coordinates of every scene and campfire for close-up QA.
"""
import collections
import json
import os
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import nbt  # noqa: E402
import verify_yard_v1 as V  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
STRUCTURES = os.path.join(ROOT, 'src', 'main', 'resources', 'resourcepacks', 'outposts', 'data', 'jeg', 'structure', 'outpost')
JAVA = os.path.join(ROOT, 'src', 'main', 'java', 'ttv', 'migami', 'jeg', 'outpost', 'OutpostDecor.java')
LANDMARKS = os.path.join(HERE, 'decor_landmarks.md')
REGIONS = ('SNOW', 'DESERT', 'BADLANDS', 'SAVANNA', 'TAIGA', 'CHERRY', 'MEADOW', 'MOUNTAIN', 'FOREST', 'JUNGLE',
           'PLAINS', 'OTHER')
VARIANT_NAMES = {1: 'field', 2: 'depot', 3: 'highland'}

# ------------------------------------------------------------------------------------------------ block helpers
N, E, S, W = 'north', 'east', 'south', 'west'


def b(name, **props):
    return (name, {k: str(v).lower() for k, v in props.items()})


def log(wood, axis='y'):
    return b(wood + '_log', axis=axis)


def stripped(wood, axis='y'):
    return b('stripped_' + wood + '_log', axis=axis)


def fence(wood):
    return b(wood + '_fence', north=False, east=False, south=False, west=False, waterlogged=False)


def wall(kind):
    return b(kind + '_wall', up=True, north='none', east='none', south='none', west='none', waterlogged=False)


def slab(kind, half='bottom'):
    return b(kind + '_slab', type=half, waterlogged=False)


def stairs(kind, facing, half='bottom'):
    return b(kind + '_stairs', facing=facing, half=half, shape='straight', waterlogged=False)


def lantern(hanging=False):
    return b('lantern', hanging=hanging, waterlogged=False)


def campfire(facing=S):
    return b('campfire', lit=True, facing=facing, signal_fire=False, waterlogged=False)


def barrel(facing='up'):
    return b('barrel', facing=facing, open=False)


def water():
    return b('water_cauldron', level=3)


def leaves(kind):
    return b(kind + '_leaves', persistent=True, distance=7, waterlogged=False)


def pot(plant):
    return b('potted_' + plant)


def grass():
    return b('grass_block', snowy=False)


def petals(n, facing=S):
    return b('pink_petals', flower_amount=n, facing=facing)


def ladder(facing=S):
    return b('ladder', facing=facing, waterlogged=False)


def hive():
    return b('beehive', facing=S, honey_level=0)


def chain():
    return b('iron_chain', axis='y', waterlogged=False)


def rail(shape='east_west'):
    return b('rail', shape=shape, waterlogged=False)


HAY = b('hay_block', axis='y')
CRAFT = b('crafting_table')
COMPOSTER = b('composter', level=0)


def posts_and_roof(length, roof, post, height=2, depth=2):
    """Corner posts y 1..height at u 0 and length-1 on each row, a roof layer at height+1 over the whole footprint."""
    cells = []
    for u in (0, length - 1):
        for w in range(depth):
            for y in range(1, height + 1):
                cells.append((u, y, w, post))
    for u in range(length):
        for w in range(depth):
            cells.append((u, height + 1, w, roof(u, w) if callable(roof) else roof))
    return cells


def lamp_post(u, w, wood='spruce', height=2):
    return [(u, y, w, fence(wood)) for y in range(1, height + 1)] + [(u, height + 1, w, lantern())]


# ------------------------------------------------------------------------------------------------ scenes
# Coordinates (u, y, w): u along the front, y up from the floor (y 1 stands on the template floor), w 0 at the back
# and 1 at the front. Facing values are for a scene whose front looks south. entry/accent are 4 long, the rest 6.
def snow():
    return {
        'entry': [  # gate brazier: a lit fire on a stone hearth between two lantern posts, a seat
            *lamp_post(0, 0), (1, 1, 0, b('cobblestone')), (1, 1, 1, campfire()), (2, 1, 0, b('cobblestone')),
            (3, 1, 0, log('spruce')), (3, 2, 0, lantern()), (3, 1, 1, stairs('spruce', E))],
        'accent': [  # firewood rack and chopping block
            (0, 1, 0, log('spruce', 'x')), (1, 1, 0, log('spruce', 'x')), (2, 1, 0, log('spruce', 'x')),
            (0, 2, 0, log('spruce', 'x')), (1, 2, 0, log('spruce', 'x')), *lamp_post(3, 0),
            (1, 1, 1, stripped('spruce'))],
        'yard_a': [  # warming hearth with log benches
            *lamp_post(0, 0), (1, 1, 0, log('spruce', 'x')), (2, 1, 0, b('cobblestone')), (3, 1, 0, b('cobblestone')),
            (2, 2, 0, b('cobblestone_wall', up=True, north='none', east='none', south='none', west='none', waterlogged=False)),
            (2, 1, 1, campfire()), (3, 1, 1, slab('cobblestone')), (1, 1, 1, stairs('spruce', W)),
            (4, 1, 1, stairs('spruce', E)), (4, 1, 0, log('spruce', 'x')), (5, 1, 0, barrel()), (5, 2, 0, lantern())],
        'yard_b': [  # supply cache with a second open fire
            (0, 1, 0, barrel()), (1, 1, 0, barrel()), (0, 2, 0, barrel()), (2, 1, 0, b('spruce_planks')),
            (3, 1, 0, campfire()), (4, 1, 0, b('cobblestone')), (2, 1, 1, log('spruce', 'x')),
            (4, 1, 1, log('spruce', 'x')), *lamp_post(5, 0)],
        'lane': [  # lantern-lined wood store
            (0, 1, 0, log('spruce', 'x')), (1, 1, 0, log('spruce', 'x')), (0, 2, 0, log('spruce', 'x')),
            (1, 2, 0, log('spruce', 'x')), *lamp_post(2, 0), (3, 1, 0, b('smoker', facing=S, lit=False)),
            (4, 1, 0, barrel()), (4, 2, 0, lantern()), (5, 1, 0, log('spruce')), (5, 2, 0, lantern())],
    }


def desert():
    def cloth(u, w):
        return b('white_wool') if u % 2 == 0 else b('light_gray_wool')

    return {
        'entry': [  # shaded water post
            *posts_and_roof(4, slab('smooth_sandstone'), wall('sandstone'), height=3),
            (1, 1, 0, water()), (2, 1, 0, water()), (1, 3, 1, lantern(True))],
        'accent': [
            (0, 1, 0, barrel()), (0, 2, 0, barrel()), (1, 1, 0, b('cut_sandstone')), (2, 1, 1, pot('dead_bush')),
            (3, 1, 0, b('chiseled_sandstone')), (3, 2, 0, lantern())],
        'yard_a': [  # striped shade awning over a water and rest stop
            *posts_and_roof(6, cloth, wall('sandstone')), (1, 1, 0, water()), (2, 1, 0, water()), (3, 1, 0, barrel()),
            (4, 1, 0, stairs('sandstone', N)), (2, 2, 1, lantern(True))],
        'yard_b': [  # water tank and stores
            (0, 1, 0, barrel()), (1, 1, 0, barrel()), (2, 1, 0, water()), (3, 1, 0, water()),
            (4, 1, 0, b('smooth_sandstone')), (4, 2, 0, lantern()), (5, 1, 0, wall('sandstone')),
            (5, 2, 0, wall('sandstone')), (5, 3, 0, lantern()), (0, 1, 1, pot('cactus'))],
        'lane': [  # hitching rail with hay and a trough
            (0, 1, 0, HAY), (1, 1, 0, HAY), (0, 2, 0, HAY), (2, 1, 0, water()), (3, 1, 0, fence('birch')),
            (4, 1, 0, fence('birch')), (5, 1, 0, fence('birch')), (5, 2, 0, lantern())],
    }


def badlands():
    return {
        'entry': [  # timbered shaft mouth with a rail spur running out of it
            (0, 1, 0, log('dark_oak')), (0, 2, 0, log('dark_oak')), (3, 1, 0, log('dark_oak')), (3, 2, 0, log('dark_oak')),
            (0, 3, 0, b('dark_oak_planks')), (1, 3, 0, b('dark_oak_planks')), (2, 3, 0, b('dark_oak_planks')),
            (3, 3, 0, b('dark_oak_planks')), (1, 1, 0, b('black_concrete')), (2, 1, 0, b('black_concrete')),
            (1, 2, 0, b('black_concrete')), (2, 2, 0, b('black_concrete')), (1, 1, 1, rail('north_south')),
            (2, 1, 1, rail('north_south')), (0, 4, 0, lantern()), (3, 4, 0, lantern())],
        'accent': [  # ore heap and grindstone
            (0, 1, 0, b('copper_ore')), (1, 1, 0, b('terracotta')), (0, 2, 0, b('cobbled_deepslate')),
            (2, 1, 0, barrel()), (3, 1, 0, fence('dark_oak')), (3, 2, 0, lantern()),
            (1, 1, 1, b('grindstone', face='floor', facing=S))],
        'yard_a': [  # rail spur and hoist
            *[(u, 1, 1, rail('east_west')) for u in range(6)], (0, 1, 0, log('dark_oak')), (0, 2, 0, log('dark_oak')),
            (0, 3, 0, b('dark_oak_planks')), (1, 3, 0, b('dark_oak_planks')), (2, 3, 0, b('dark_oak_planks')),
            (2, 2, 0, chain()), (2, 1, 0, b('cobbled_deepslate')), (1, 1, 0, b('coal_ore')), (3, 1, 0, barrel()),
            (4, 1, 0, b('orange_terracotta')), (5, 1, 0, fence('dark_oak')), (5, 2, 0, lantern())],
        'yard_b': [  # assay bench
            (0, 1, 0, b('blast_furnace', facing=S, lit=False)), (1, 1, 0, b('smithing_table')), (2, 1, 0, barrel()),
            (3, 1, 0, b('red_sandstone')), (3, 2, 0, slab('red_sandstone')), (4, 1, 0, fence('dark_oak')),
            (4, 2, 0, lantern()), (5, 1, 0, b('terracotta')), (5, 2, 0, b('orange_terracotta'))],
        'lane': [  # pit-prop timber stack
            (0, 1, 0, log('dark_oak', 'x')), (1, 1, 0, log('dark_oak', 'x')), (2, 1, 0, log('dark_oak', 'x')),
            (0, 2, 0, log('dark_oak', 'x')), (1, 2, 0, log('dark_oak', 'x')), (3, 1, 0, b('coal_block')),
            *lamp_post(4, 0, 'dark_oak'), (5, 1, 0, barrel())],
    }


def savanna():
    return {
        'entry': [  # acacia shade over a trough and a bench
            *posts_and_roof(4, slab('acacia'), log('acacia')), (1, 1, 0, water()), (2, 1, 0, stairs('acacia', N)),
            (1, 2, 1, lantern(True))],
        'accent': [
            (0, 1, 0, HAY), (1, 1, 0, HAY), (0, 2, 0, HAY), (2, 1, 0, water()), (3, 1, 0, fence('acacia')),
            (3, 2, 0, lantern())],
        'yard_a': [  # rest canopy of acacia leaves
            *posts_and_roof(6, lambda u, w: log('acacia', 'x') if w == 1 else leaves('acacia'), log('acacia')),
            (1, 1, 0, stairs('acacia', N)),
            (2, 1, 0, stairs('acacia', N)), (3, 1, 0, water()), (4, 1, 0, barrel()), (2, 2, 1, lantern(True))],
        'yard_b': [  # water stop
            (0, 1, 0, water()), (1, 1, 0, water()), (2, 1, 0, barrel()), (2, 2, 0, lantern()), (3, 1, 0, fence('acacia')),
            (4, 1, 0, fence('acacia')), (5, 1, 0, fence('acacia')), (5, 2, 0, lantern()), (4, 1, 1, HAY)],
        'lane': [  # shaded watch bench
            (0, 1, 0, log('acacia')), (0, 2, 0, log('acacia')), (0, 3, 0, leaves('acacia')), (1, 3, 0, leaves('acacia')),
            (1, 1, 0, stairs('acacia', N)), (2, 1, 0, stairs('acacia', N)), (3, 1, 0, water()), (4, 1, 0, HAY),
            (5, 1, 0, fence('acacia')), (5, 2, 0, lantern())],
    }


def taiga():
    return {
        'entry': [  # chopping station
            (0, 1, 0, stripped('spruce')), (1, 1, 0, log('spruce', 'x')), (2, 1, 0, log('spruce', 'x')),
            (1, 2, 0, log('spruce', 'x')), *lamp_post(3, 0), (0, 1, 1, b('grindstone', face='floor', facing=S))],
        'accent': [  # sawhorse
            (0, 1, 0, fence('spruce')), (1, 1, 0, fence('spruce')), (0, 2, 0, slab('spruce')), (1, 2, 0, slab('spruce')),
            (2, 1, 0, barrel()), (3, 1, 0, stripped('spruce')), (3, 2, 0, lantern())],
        'yard_a': [  # lean-to firewood shed
            (0, 1, 0, log('spruce')), (0, 2, 0, log('spruce')), (5, 1, 0, log('spruce')), (5, 2, 0, log('spruce')),
            *[(u, 3, 0, b('spruce_planks')) for u in range(6)], *[(u, 3, 1, slab('spruce')) for u in range(6)],
            *[(u, y, 0, log('spruce', 'x')) for u in range(1, 5) for y in (1, 2)], (2, 1, 1, stripped('spruce')),
            (4, 2, 1, lantern(True))],
        'yard_b': [  # log pile and a woodsmen's fire
            (0, 1, 0, log('spruce', 'x')), (1, 1, 0, log('spruce', 'x')), (2, 1, 0, log('spruce', 'x')),
            (0, 2, 0, log('spruce', 'x')), (1, 2, 0, log('spruce', 'x')), (3, 1, 0, b('cobblestone')),
            (3, 1, 1, campfire()), (4, 1, 1, stairs('spruce', E)), *lamp_post(5, 0)],
        'lane': [  # stacked rounds and a smoker
            *[(u, y, 0, log('spruce', 'x')) for u in range(4) for y in (1, 2)], (4, 1, 0, b('smoker', facing=S, lit=False)),
            (5, 1, 0, barrel()), (5, 2, 0, lantern())],
    }


def cherry():
    return {
        'entry': [  # blossom planter by a lamp
            (0, 1, 0, log('cherry')), (0, 2, 0, log('cherry')), (0, 3, 0, leaves('cherry')), (1, 3, 0, leaves('cherry')),
            (0, 3, 1, leaves('cherry')), (1, 1, 0, grass()), (1, 2, 0, petals(4)), (2, 1, 0, grass()),
            (2, 2, 0, petals(3, E)), (3, 1, 0, fence('cherry')), (3, 2, 0, lantern())],
        'accent': [  # tea bench
            (0, 1, 0, stairs('cherry', N)), (1, 1, 0, stairs('cherry', N)), (2, 1, 0, pot('cherry_sapling')),
            (3, 1, 0, fence('cherry')), (3, 2, 0, lantern())],
        'yard_a': [  # blossom arbour
            *posts_and_roof(6, lambda u, w: log('cherry', 'x') if w == 1 else leaves('cherry'), log('cherry')),
            (1, 1, 0, grass()), (1, 2, 0, petals(4)),
            (2, 1, 0, stairs('cherry', N)), (3, 1, 0, stairs('cherry', N)), (4, 1, 0, grass()), (4, 2, 0, petals(2, W)),
            (2, 2, 1, lantern(True))],
        'yard_b': [  # petal beds and stepping stones
            *[(u, 1, 0, grass()) for u in range(5)], (0, 2, 0, petals(4)), (1, 2, 0, b('pink_tulip')),
            (2, 2, 0, petals(3, N)), (3, 2, 0, b('allium')), (4, 2, 0, petals(4, E)), (5, 1, 0, fence('cherry')),
            (5, 2, 0, lantern()), (1, 1, 1, slab('cherry')), (3, 1, 1, slab('cherry'))],
        'lane': [  # blossom walk
            (0, 1, 0, log('cherry')), (0, 2, 0, log('cherry')), (0, 3, 0, leaves('cherry')), (1, 3, 0, leaves('cherry')),
            (1, 1, 0, grass()), (1, 2, 0, petals(4)), (2, 1, 0, grass()), (2, 2, 0, b('pink_tulip')),
            (3, 1, 0, fence('cherry')), (3, 2, 0, lantern()), (4, 1, 0, grass()), (4, 2, 0, petals(2)),
            (5, 1, 0, pot('pink_tulip'))],
    }


def meadow():
    return {
        'entry': [  # apiary
            (0, 1, 0, hive()), (1, 1, 0, hive()), (2, 1, 0, grass()), (2, 2, 0, b('cornflower')),
            (3, 1, 0, fence('oak')), (3, 2, 0, lantern())],
        'accent': [  # flower cart
            (0, 1, 0, grass()), (0, 2, 0, b('oxeye_daisy')), (1, 1, 0, grass()), (1, 2, 0, b('allium')),
            (2, 1, 0, COMPOSTER), (3, 1, 0, barrel()), (3, 2, 0, lantern())],
        'yard_a': [  # hive row among flowers
            (0, 1, 0, hive()), (2, 1, 0, hive()), (4, 1, 0, hive()), (1, 1, 0, grass()), (1, 2, 0, b('cornflower')),
            (3, 1, 0, grass()), (3, 2, 0, b('azure_bluet')), (5, 1, 0, fence('oak')), (5, 2, 0, lantern()),
            (2, 1, 1, COMPOSTER)],
        'yard_b': [  # flower beds
            *[(u, 1, 0, grass()) for u in range(5)], (0, 2, 0, b('dandelion')), (1, 2, 0, b('poppy')),
            (2, 2, 0, b('oxeye_daisy')), (3, 2, 0, b('cornflower')), (4, 2, 0, b('allium')), (5, 1, 0, barrel()),
            (5, 2, 0, lantern()), (1, 1, 1, slab('oak')), (3, 1, 1, slab('oak'))],
        'lane': [  # honey bench
            (0, 1, 0, hive()), (1, 1, 0, stairs('oak', N)), (2, 1, 0, stairs('oak', N)), (3, 1, 0, grass()),
            (3, 2, 0, b('lily_of_the_valley')), (4, 1, 0, COMPOSTER), (5, 1, 0, fence('oak')), (5, 2, 0, lantern())],
    }


def mountain():
    rock = [b('stone'), b('andesite'), b('cobblestone')]
    return {
        'entry': [  # bouldering block with a ladder route
            (0, 1, 0, rock[0]), (1, 1, 0, rock[1]), (2, 1, 0, rock[0]), (0, 2, 0, rock[2]), (1, 2, 0, rock[0]),
            (1, 3, 0, rock[1]), (1, 1, 1, ladder()), (1, 2, 1, ladder()), (1, 3, 1, ladder()), *lamp_post(3, 0)],
        'accent': [  # rope rack: two posts, a beam and hanging ropes
            (0, 1, 0, log('spruce')), (0, 2, 0, log('spruce')), (3, 1, 0, log('spruce')), (3, 2, 0, log('spruce')),
            *[(u, 3, 0, slab('spruce')) for u in range(4)], (1, 2, 0, chain()), (2, 2, 0, chain()),
            (1, 1, 0, barrel()), (0, 1, 1, b('spruce_planks')),
            (0, 2, 1, lantern())],
        'yard_a': [  # climbing wall
            *[(u, y, 0, rock[(u + y) % 3]) for u in range(4) for y in (1, 2, 3)],
            *[(u, 4, 0, slab('cobblestone')) for u in range(4)], *[(u, y, 1, ladder()) for u in (1, 2) for y in (1, 2, 3)],
            (4, 1, 0, barrel()), *lamp_post(5, 0)],
        'yard_b': [  # summit cairn and a sheltered fire
            (0, 1, 0, b('cobblestone')), (1, 1, 0, b('cobblestone')), (0, 2, 0, b('mossy_cobblestone')),
            (2, 1, 0, b('cobblestone')), (2, 1, 1, campfire()), (1, 1, 1, stairs('spruce', W)),
            (3, 1, 1, stairs('spruce', E)), (4, 1, 0, log('spruce', 'x')), *lamp_post(5, 0)],
        'lane': [  # anchor post and kit
            (0, 1, 0, rock[0]), (0, 2, 0, rock[0]), (1, 1, 0, barrel()), (2, 1, 0, log('spruce')), (2, 2, 0, log('spruce')),
            (2, 3, 0, lantern()), (3, 1, 0, rock[1]), (4, 1, 0, rock[2]), (4, 2, 0, wall('cobblestone')),
            (5, 1, 0, fence('spruce')), (5, 2, 0, lantern())],
    }


def forest():
    return {
        'entry': [  # forager's stand
            (0, 1, 0, barrel()), (0, 2, 0, pot('brown_mushroom')), (1, 1, 0, COMPOSTER), (2, 1, 0, barrel()),
            (2, 2, 0, pot('red_mushroom')), *lamp_post(3, 0, 'oak')],
        'accent': [
            (0, 1, 0, b('moss_block')), (0, 2, 0, pot('fern')), (1, 1, 0, barrel()), (1, 2, 0, lantern()),
            (2, 1, 0, b('moss_block')), (2, 2, 0, pot('oak_sapling')), (3, 1, 0, log('oak'))],
        'yard_a': [  # lean-to supply cache
            (0, 1, 0, log('oak')), (0, 2, 0, log('oak')), (5, 1, 0, log('oak')), (5, 2, 0, log('oak')),
            *[(u, 3, 0, slab('oak')) for u in range(6)], (1, 1, 0, barrel()), (2, 1, 0, barrel()), (1, 2, 0, barrel()),
            (3, 1, 0, COMPOSTER), (4, 1, 0, CRAFT), (3, 2, 0, lantern(True)), (2, 1, 1, pot('oak_sapling'))],
        'yard_b': [  # foraging baskets by a bush
            (0, 1, 0, b('moss_block')), (0, 2, 0, pot('brown_mushroom')), (1, 1, 0, b('moss_block')),
            (1, 2, 0, pot('red_mushroom')), (2, 1, 0, COMPOSTER), (3, 1, 0, barrel()), (4, 1, 0, fence('oak')),
            (4, 2, 0, lantern()), (5, 1, 0, leaves('oak')), (5, 2, 0, leaves('oak'))],
        'lane': [  # logs and tools
            (0, 1, 0, log('oak', 'x')), (1, 1, 0, log('oak', 'x')), (2, 1, 0, log('oak', 'x')), (0, 2, 0, log('oak', 'x')),
            (1, 2, 0, log('oak', 'x')), (3, 1, 0, b('grindstone', face='floor', facing=S)), (4, 1, 0, barrel()),
            (4, 2, 0, lantern()), (5, 1, 0, leaves('oak'))],
    }


def jungle():
    return {
        'entry': [  # field desk
            (0, 1, 0, b('lectern', facing=S, has_book=False, powered=False)), (1, 1, 0, b('cartography_table')),
            (2, 1, 0, barrel()), *lamp_post(3, 0, 'jungle')],
        'accent': [  # specimen pots and brewing kit
            (0, 1, 0, b('jungle_planks')), (0, 2, 0, pot('bamboo')), (1, 1, 0, b('jungle_planks')),
            (1, 2, 0, pot('jungle_sapling')), (2, 1, 0, b('brewing_stand', has_bottle_0=False, has_bottle_1=False, has_bottle_2=False)),
            (3, 1, 0, fence('jungle')), (3, 2, 0, lantern())],
        'yard_a': [  # research awning
            *posts_and_roof(6, b('green_wool'), log('jungle')),
            (1, 1, 0, b('lectern', facing=S, has_book=False, powered=False)), (2, 1, 0, b('cartography_table')),
            (3, 1, 0, b('brewing_stand', has_bottle_0=False, has_bottle_1=False, has_bottle_2=False)),
            (4, 1, 0, barrel()), (2, 2, 1, lantern(True))],
        'yard_b': [  # sample crates
            (0, 1, 0, b('bamboo_mosaic')), (1, 1, 0, b('bamboo_mosaic')), (0, 2, 0, b('bamboo_mosaic')),
            (2, 1, 0, barrel()), (3, 1, 0, b('moss_block')), (3, 2, 0, pot('fern')), (4, 1, 0, log('jungle')),
            (4, 2, 0, leaves('jungle')), (5, 1, 0, fence('jungle')), (5, 2, 0, lantern())],
        'lane': [  # drying logs and kit
            (0, 1, 0, log('jungle', 'x')), (1, 1, 0, log('jungle', 'x')), (2, 1, 0, COMPOSTER),
            (3, 1, 0, b('loom', facing=S)), (4, 1, 0, barrel()), (4, 2, 0, pot('bamboo')), (5, 1, 0, fence('jungle')),
            (5, 2, 0, lantern())],
    }


def plains():
    return {
        'entry': [  # provision stack
            (0, 1, 0, HAY), (1, 1, 0, HAY), (0, 2, 0, HAY), (2, 1, 0, barrel()), (2, 2, 0, barrel()),
            (3, 1, 0, fence('oak')), (3, 2, 0, lantern())],
        'accent': [  # produce
            (0, 1, 0, b('pumpkin')), (1, 1, 0, b('melon')), (2, 1, 0, barrel()), (2, 2, 0, lantern()), (3, 1, 0, COMPOSTER)],
        'yard_a': [  # field kitchen under a lean-to
            (0, 1, 0, log('oak')), (0, 2, 0, log('oak')), (5, 1, 0, log('oak')), (5, 2, 0, log('oak')),
            *[(u, 3, 0, slab('oak')) for u in range(6)], (1, 1, 0, b('smoker', facing=S, lit=False)), (2, 1, 0, barrel()),
            (3, 1, 0, CRAFT), (4, 1, 0, b('cauldron')), (3, 2, 0, lantern(True))],
        'yard_b': [  # hay and sacks
            (0, 1, 0, HAY), (1, 1, 0, HAY), (0, 2, 0, HAY), (2, 1, 0, COMPOSTER), (3, 1, 0, barrel()),
            (4, 1, 0, fence('oak')), (4, 2, 0, lantern()), (5, 1, 0, HAY)],
        'lane': [  # water and feed rail
            (0, 1, 0, water()), (1, 1, 0, HAY), (2, 1, 0, fence('oak')), (3, 1, 0, fence('oak')), (4, 1, 0, fence('oak')),
            (4, 2, 0, lantern()), (5, 1, 0, barrel())],
    }


def other():
    return {
        'entry': [  # signal post
            (0, 1, 0, barrel()), (1, 1, 0, b('cauldron')), *lamp_post(2, 0), (3, 1, 0, CRAFT)],
        'accent': [  # tool bench
            (0, 1, 0, b('smithing_table')), (1, 1, 0, b('grindstone', face='floor', facing=S)), (2, 1, 0, barrel()),
            (2, 2, 0, lantern()), (3, 1, 0, b('stonecutter', facing=S))],
        'yard_a': [  # mess lean-to
            (0, 1, 0, log('spruce')), (0, 2, 0, log('spruce')), (5, 1, 0, log('spruce')), (5, 2, 0, log('spruce')),
            *[(u, 3, 0, slab('spruce')) for u in range(6)], (1, 1, 0, b('smoker', facing=S, lit=False)), (2, 1, 0, barrel()),
            (3, 1, 0, stairs('spruce', N)), (4, 1, 0, stairs('spruce', N)), (2, 2, 0, lantern(True))],
        'yard_b': [  # fire pit
            (2, 1, 0, b('cobblestone')), (2, 1, 1, campfire()), (1, 1, 1, stairs('spruce', W)),
            (3, 1, 1, stairs('spruce', E)), (0, 1, 0, barrel()), (4, 1, 0, log('spruce', 'x')), *lamp_post(5, 0)],
        'lane': [  # supply rack
            (0, 1, 0, barrel()), (1, 1, 0, barrel()), (0, 2, 0, barrel()), (2, 1, 0, b('spruce_planks')),
            (3, 1, 0, COMPOSTER), *lamp_post(4, 0), (5, 1, 0, CRAFT)],
    }


SCENES = {'SNOW': snow, 'DESERT': desert, 'BADLANDS': badlands, 'SAVANNA': savanna, 'TAIGA': taiga, 'CHERRY': cherry,
          'MEADOW': meadow, 'MOUNTAIN': mountain, 'FOREST': forest, 'JUNGLE': jungle, 'PLAINS': plains, 'OTHER': other}

# Slots: (min x, min z, front direction). Rows are 2 deep, the scene runs along the slot.
SLOTS = {
    'apron_w': (2, 46, S), 'apron_w2': (8, 46, S), 'apron_e': (36, 46, S), 'apron_e2': (42, 46, S),
    'yard_w': (10, 22, W), 'yard_e': (14, 22, E),
    'nw_gap': (18, 3, W),
}
PLAN = {   # variant -> scene -> slot
    1: {'entry': 'apron_w', 'accent': 'apron_e2', 'yard_a': 'yard_w', 'yard_b': 'yard_e', 'lane': 'nw_gap'},
    2: {'entry': 'apron_e', 'accent': 'apron_w2', 'yard_a': 'yard_e', 'yard_b': 'yard_w', 'lane': 'nw_gap'},
    3: {'entry': 'apron_w2', 'accent': 'apron_e', 'yard_a': 'yard_w', 'yard_b': 'yard_e', 'lane': 'nw_gap'},
}
TURNS = {S: 0, W: 1, N: 2, E: 3}

KEEP_CLEAR = [((2, 13), (45, 18)), ((2, 31), (45, 36)), ((2, 13), (7, 36)), ((40, 13), (45, 36)), ((21, 12), (27, 47)),
              ((4, 37), (8, 43)), ((12, 37), (16, 43)), ((30, 21), (38, 29)), ((32, 30), (36, 30)), ((28, 28), (30, 30)),
              ((23, 23), (25, 25)),
              # NPC driving: bay exit lanes x 6 / x 14 from z 40 to 33 (pickup width), the pad exit x 34 z 25..32,
              # and walk-up room along the pad's west side.
              ((5, 33), (7, 40)), ((13, 33), (15, 40)), ((32, 25), (36, 32)), ((29, 21), (29, 29))]
GUARDS = [(19, 34), (29, 34), (16, 19), (32, 19)]
HAZARDS = {'lava', 'fire', 'soul_fire', 'magma_block', 'cactus', 'sweet_berry_bush', 'pointed_dripstone', 'tnt',
           'powder_snow', 'sand', 'red_sand', 'gravel', 'suspicious_sand', 'suspicious_gravel', 'scaffolding',
           'farmland', 'wheat', 'water', 'bubble_column', 'snow', 'snow_block', 'ice', 'packed_ice', 'blue_ice',
           'frosted_ice', 'anvil', 'dragon_egg'}


def rotate_state(state, turns):
    name, props = state
    s = V.rot_state({'Name': 'minecraft:' + name, 'Properties': dict(props)} if props else {'Name': 'minecraft:' + name},
                    turns)
    out = dict(s.get('Properties', {}))
    if name == 'rail' and turns % 2 and out.get('shape') in ('north_south', 'east_west'):
        out['shape'] = {'north_south': 'east_west', 'east_west': 'north_south'}[out['shape']]
    return (name, out)


def place(scene, slot):
    x0, z0, front = SLOTS[slot]
    turns = TURNS[front]
    length = max(u for u, _, _, _ in scene) + 1
    cells = []
    for u, y, w, state in scene:
        if turns == 0:
            dx, dz = u, w
        elif turns == 1:          # front west
            dx, dz = 1 - w, u
        elif turns == 2:          # front north
            dx, dz = length - 1 - u, 1 - w
        else:                     # front east
            dx, dz = w, length - 1 - u
        cells.append(((x0 + dx, y, z0 + dz), rotate_state(state, turns)))
    return cells


def load(variant):
    root = nbt.read(os.path.join(STRUCTURES, f'yard_{VARIANT_NAMES[variant]}.nbt'))
    return root, {tuple(bk['pos']): root['palette'][bk['state']] for bk in root['blocks']}


FULL_NOT = ('air', '_slab', '_stairs', 'lantern', '_banner', 'torch', '_trapdoor', '_wall', '_fence', 'bell', 'rod',
            'chain', 'carpet', 'button', 'pressure_plate', '_bed', 'chest', 'daylight_detector', 'campfire', 'azalea',
            'poppy', 'anvil', 'grindstone', 'stonecutter', 'heavy_core', 'pane', 'iron_bars', 'rail', 'ladder', 'potted',
            'flower_pot', 'petals', 'tulip', 'allium', 'daisy', 'cornflower', 'bluet', 'dandelion', 'lily', 'lectern',
            'brewing_stand', 'composter', 'cauldron', 'leaves', 'hopper')


def full_name(n):
    return n is not None and not any(s in n for s in FULL_NOT)


def build_combo(region, variant, world, failures):
    tag = f'{region}/{VARIANT_NAMES[variant]}'
    scenes = SCENES[region]()
    cells, where = [], {}
    for scene_name, slot in PLAN[variant].items():
        for pos, state in place(scenes[scene_name], slot):
            cells.append((pos, state, scene_name, slot))
    seen = set()
    for pos, state, scene_name, slot in cells:
        if pos in seen:
            failures.append(f'{tag}: two cells at {pos}')
        seen.add(pos)
        where[pos] = state
    decor = {p: s for p, s, _, _ in cells}

    def name(p):
        if p in decor:
            return decor[p][0]
        s = world.get(p)
        return s['Name'].split(':')[1] if s else None

    for (x, y, z), (n, props), scene_name, slot in cells:
        t = f'{tag} {scene_name}@{slot} {n} at {(x, y, z)}'
        tpl = world.get((x, y, z))
        if not (1 <= y <= 12) or tpl is None or tpl['Name'] != 'minecraft:air':
            failures.append(f'{t}: target is {tpl["Name"] if tpl else "structure void"}, not template air')
        if any(a[0] <= x <= c[0] and a[1] <= z <= c[1] for a, c in KEEP_CLEAR):
            failures.append(f'{t}: inside a route or reserved space')
        if any(abs(x - gx) <= 1 and abs(z - gz) <= 1 for gx, gz in GUARDS):
            failures.append(f'{t}: next to a guard home')
        if n in HAZARDS or n.endswith('_concrete_powder'):
            failures.append(f'{t}: hazardous or unstable block')
    # Order: supports first, hanging and side-mounted blocks after the blocks they hang from.
    def deferred(state):
        n, props = state
        return props.get('hanging') == 'true' or n in ('ladder', 'iron_chain')

    # A cell is placed once its support exists: a block below, or for a roof or beam piece (slab, cloth, leaves,
    # planks, log) a supported neighbour at the same height, so spans run out from their posts.
    span = ('_slab', '_wool', '_leaves', '_planks', '_log')
    placed = {}

    def now(p):
        if p in placed:
            return placed[p][0]
        s = world.get(p)
        return s['Name'].split(':')[1] if s else None

    pending = sorted((c for c in cells if not deferred(c[1])), key=lambda c: (c[0][1], c[0][2], c[0][0]))
    ordered = []
    while pending:
        rest = []
        for c in pending:
            (x, y, z), (n, props), _, _ = c
            ok = now((x, y - 1, z)) not in (None, 'air')
            if not ok and n.endswith(span):
                ok = any(now(q) not in (None, 'air') for q in ((x + 1, y, z), (x - 1, y, z), (x, y, z + 1), (x, y, z - 1)))
            if ok:
                placed[c[0]] = c[1]
                ordered.append(c)
            else:
                rest.append(c)
        if len(rest) == len(pending):
            for (x, y, z), (n, _), scene_name, slot in rest:
                failures.append(f'{tag} {scene_name}@{slot} {n} at {(x, y, z)}: nothing supports it')
            break
        pending = rest
    for c in sorted((c for c in cells if deferred(c[1])), key=lambda c: (-c[0][1], c[0][2], c[0][0])):
        placed[c[0]] = c[1]
        ordered.append(c)

    def rigid_underside(p):
        if p in placed:
            n, props = placed[p]
        else:
            st = world.get(p)
            if st is None:
                return False
            n, props = st['Name'].split(':')[1], st.get('Properties', {})
        if n.endswith('_slab'):
            return props.get('type') in ('bottom', 'double')
        return full_name(n)

    for (x, y, z), (n, props), scene_name, slot in ordered:
        t = f'{tag} {scene_name}@{slot} {n} at {(x, y, z)}'
        below, above = now((x, y - 1, z)), now((x, y + 1, z))
        if n == 'lantern' and props['hanging'] == 'true':
            if not rigid_underside((x, y + 1, z)):
                failures.append(f'{t}: hangs from {above}, which has no solid underside (needs a beam)')
        elif n == 'iron_chain':
            if not (rigid_underside((x, y + 1, z)) or above == 'iron_chain'):
                failures.append(f'{t}: chain hangs from {above}')
        elif n == 'lantern':
            if not (full_name(below) or below.endswith(('_fence', '_wall'))):
                failures.append(f'{t}: standing on {below}, which cannot carry a lantern')
        elif n == 'ladder':
            dx, dz = {'south': (0, -1), 'north': (0, 1), 'east': (-1, 0), 'west': (1, 0)}[props['facing']]
            if not full_name(now((x + dx, y, z + dz))):
                failures.append(f'{t}: no full block behind the ladder')
        elif n in ('pink_petals', 'pink_tulip', 'allium', 'oxeye_daisy', 'cornflower', 'azure_bluet', 'dandelion',
                   'poppy', 'lily_of_the_valley'):
            if below not in ('grass_block', 'moss_block', 'dirt'):
                failures.append(f'{t}: flower on {below}')
        elif n in ('rail',) or n.endswith('_carpet'):
            if not full_name(below):
                failures.append(f'{t}: needs a solid top below, has {below}')
    # Campfires: lit, with open sky for the smoke.
    fires = []
    for (x, y, z), (n, props), scene_name, slot in cells:
        if n == 'campfire':
            fires.append((x, y, z))
            for yy in range(y + 1, 25):
                above = now((x, yy, z))
                if above not in (None, 'air'):
                    failures.append(f'{tag}: campfire at {(x, y, z)} has {above} above it at y {yy}')
                    break
    lanterns = sum(1 for _, (n, _), _, _ in cells if n == 'lantern')
    if region == 'SNOW' and (len(fires) < 2 or lanterns < 4):
        failures.append(f'{tag}: snow needs two lit campfires and several lanterns, has {len(fires)} and {lanterns}')
    # Fence, wall and pane connections against the merged world.
    for (x, y, z), (n, props), _, _ in ordered:
        if n.endswith(('_fence', '_wall')):
            near = {'north': (x, y, z - 1), 'south': (x, y, z + 1), 'east': (x + 1, y, z), 'west': (x - 1, y, z)}
            for d, q in near.items():
                m = now(q) or ''
                if n.endswith('_fence'):
                    props[d] = 'true' if m.endswith('_fence') and 'nether' not in m or full_name(m) else 'false'
                else:
                    props[d] = 'low' if m.endswith('_wall') or full_name(m) else 'none'
    return ordered, fires, lanterns


def validate_states(states, jar, failures):
    known = {'waterlogged': {'true', 'false'}, 'powered': {'true', 'false'}, 'signal_fire': {'true', 'false'},
             'persistent': {'true', 'false'}, 'distance': {str(i) for i in range(1, 8)}, 'has_book': {'true', 'false'},
             'open': {'true', 'false'}, 'snowy': {'true', 'false'}}
    for name, props in states:
        allowed = V.blockstate_props(jar, 'minecraft:' + name)
        if allowed is None:
            failures.append(f'unknown block {name}')
            continue
        for k, v in props.items():
            vals = allowed.get(k) or known.get(k)
            if name == 'composter' and k == 'level':   # multipart: empty (0) adds no part, so the file omits it
                vals = {str(i) for i in range(9)}
            if vals is None or v not in vals:
                failures.append(f'{name}: property {k}={v} not valid (allowed {sorted(vals or [])})')


def java_source(plans):
    lines = []
    for (region, variant), cells in plans.items():
        specs = []
        for (x, y, z), (n, props), _, _ in cells:
            p = ','.join(f'{k}={v}' for k, v in sorted(props.items()))
            specs.append(f'{x},{y},{z},minecraft:{n}' + (f'[{p}]' if p else ''))
        chunks = [';'.join(specs[i:i + 6]) for i in range(0, len(specs), 6)]
        body = '\n                + ";"\n                + '.join(f'"{c}"' for c in chunks)
        lines.append(f'            Map.entry("{region}:{variant}",\n                {body})')
    data = ',\n'.join(lines)
    return f'''package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Biome decor for the Field Camp starts: small outdoor scenes and lighting per {{@link OutpostRegion}} and variant.
 *
 * <p>GENERATED by design/pillager-outposts/structure/build_decor.py, which designs the scenes, validates all twelve
 * regions in all three variants against the actual template NBTs (air targets only, supports, campfire sky, routes,
 * bays, pad, sentry and guard clearances, the loot-chest path, all four rotations) and writes this file. Edit the
 * script, not this file.
 *
 * <p>Positions are unrotated template-local (48 x 25 x 48, floor y 0). Cells come supports first: a cell's supporting
 * block is either template floor or an earlier cell; hanging lanterns, chains and ladders follow what they hang on.
 * States are complete vanilla states; fence and wall sides are already joined to their neighbours. Every hanging
 * lantern hangs from a rigid beam (a full block or a bottom slab), never from leaves. Install each cell only where the
 * world holds air, a thin snow layer or a fresh ground tuft ({{@code SHORT_GRASS}} or {{@code SHORT_DRY_GRASS}}), rotating
 * with {{@code site.at}} and {{@code state.rotate}}.
 */
final class OutpostDecor {{
    record Cell(int x, int y, int z, BlockState state) {{}}

    private static final Map<String, List<Cell>> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> DATA = Map.ofEntries(
{data});

    private OutpostDecor() {{}}

    /** The decor for one site. Variant 0 (legacy yard_v1) and unknown variants get none. */
    static List<Cell> plan(OutpostRegion region, int variant) {{
        if (region == null || variant < 1 || variant > 3) return List.of();
        return CACHE.computeIfAbsent(region.name() + ":" + variant, key -> parse(DATA.getOrDefault(key, "")));
    }}

    private static List<Cell> parse(String data) {{
        List<Cell> cells = new ArrayList<>();
        if (data.isEmpty()) return List.of();
        for (String entry : data.split(";")) {{
            String[] part = entry.split(",", 4);
            cells.add(new Cell(Integer.parseInt(part[0]), Integer.parseInt(part[1]), Integer.parseInt(part[2]),
                    state(part[3])));
        }}
        return List.copyOf(cells);
    }}

    private static BlockState state(String spec) {{
        int open = spec.indexOf('[');
        String id = open < 0 ? spec : spec.substring(0, open);
        Block block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
        if (block == Blocks.AIR) throw new IllegalStateException("Unknown decor block " + spec);
        BlockState state = block.defaultBlockState();
        if (open < 0) return state;
        for (String pair : spec.substring(open + 1, spec.length() - 1).split(",")) {{
            int eq = pair.indexOf('=');
            state = with(state, block.getStateDefinition().getProperty(pair.substring(0, eq)), pair.substring(eq + 1),
                    spec);
        }}
        return state;
    }}

    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value,
                                                             String spec) {{
        if (property == null) throw new IllegalStateException("Unknown decor property in " + spec);
        T parsed = property.getValue(value)
                .orElseThrow(() -> new IllegalStateException("Bad decor property value in " + spec));
        return state.setValue(property, parsed);
    }}
}}
'''


def main():
    failures = []
    if sys.argv[1:] == ['--landmarks-only']:
        sys.argv.insert(1, os.path.expanduser('~/.gradle/caches/fabric-loom/26.1.2/minecraft-client.jar'))
    jar_path = V.find_jar()
    jar = zipfile.ZipFile(jar_path)
    plans, report = {}, []
    states = set()
    for variant in (1, 2, 3):
        root, world = load(variant)
        for region in REGIONS:
            cells, fires, lanterns = build_combo(region, variant, world, failures)
            plans[(region, variant)] = cells
            for _, (n, props), _, _ in cells:
                for t in range(4):
                    rn, rp = rotate_state((n, props), t)
                    states.add((rn, tuple(sorted(rp.items()))))
            merged = dict(world)
            for pos, (n, props), _, _ in cells:
                merged[pos] = {'Name': 'minecraft:' + n, 'Properties': dict(props)} if props else {'Name': 'minecraft:' + n}
            before = len(V.failures)
            for turns in range(4):
                V.check_world(f'{region}/{VARIANT_NAMES[variant]} r{turns * 90}', V.rotate(merged, turns),
                              root['size'][1], turns, True, [])
            failures.extend(V.failures[before:])
            report.append((region, variant, cells, fires, lanterns))
    validate_states([(n, dict(p)) for n, p in sorted(states)], jar, failures)

    lines = ['# Field Camp biome decor landmarks', '',
             'Template-local coordinates (rotation 0, floor y 0); the server rotates them with the site. Generated by',
             '`build_decor.py`.', '', '## Slots per variant', '',
             '| Variant | entry | accent | yard_a | yard_b | lane |', '|---|---|---|---|---|---|']
    for variant, slots in PLAN.items():
        cols = []
        for scene in ('entry', 'accent', 'yard_a', 'yard_b', 'lane'):
            x0, z0, front = SLOTS[slots[scene]]
            cols.append(f'{slots[scene]} ({x0},{z0}) faces {front}')
        lines.append(f'| {VARIANT_NAMES[variant]} | ' + ' | '.join(cols) + ' |')
    lines += ['', '## Per region', '', '| Region | Variant | Cells | Lanterns | Lit campfires | Scene centres |',
              '|---|---|---|---|---|---|']
    for region, variant, cells, fires, lanterns in report:
        centres = collections.defaultdict(list)
        for (x, y, z), _, scene, _ in cells:
            centres[scene].append((x, z))
        txt = ', '.join(f'{s} ({round(sum(p[0] for p in v) / len(v))},1,{round(sum(p[1] for p in v) / len(v))})'
                        for s, v in centres.items())
        lines.append(f'| {region} | {VARIANT_NAMES[variant]} | {len(cells)} | {lanterns} | '
                     f'{" ".join(str(f) for f in fires) or "-"} | {txt} |')
    with open(LANDMARKS, 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(lines) + '\n')
    total = sum(len(c) for c in plans.values())
    if failures:
        print(f'FAIL: {len(failures)} problem(s)')
        for line in failures[:80]:
            print('  ' + line)
        sys.exit(1)
    if '--landmarks-only' in sys.argv:
        print(f'36 combinations, {total} cells, {len(states)} rotated states: PASS (no Java written)')
        return
    with open(JAVA, 'w', encoding='utf-8', newline='\n') as f:
        f.write(java_source(plans))
    print(f'36 combinations, {total} cells, {len(states)} rotated states: PASS')
    print(f'wrote {os.path.relpath(JAVA, ROOT)} and {os.path.relpath(LANDMARKS, ROOT)}')


if __name__ == '__main__':
    main()
