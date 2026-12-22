"""Builds the four natural Field Camp starts and the jeg:outposts start pool.

Run:  python -I design/pillager-outposts/structure/build_field_camps.py
Then: python -I design/pillager-outposts/structure/verify_yard_v1.py

Each variant runs build_yard_v1.py in a fresh namespace as its base (the v1 layout plus interior.py and checkpoint.py,
without writing yard_v1), then camps.apply(namespace, variant), then the shared serialiser. The legacy
jeg:outpost/yard_v1 template is not written here and stays byte-identical for existing saves; it is no longer in the
pool. Deterministic: the same scripts give the same bytes.
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import camps  # noqa: E402
import airfield  # noqa: E402

BASE = os.path.join(HERE, 'build_yard_v1.py')
ROOT = os.path.abspath(os.path.join(HERE, '..', '..', '..'))
PACK = os.path.join(ROOT, 'src', 'main', 'resources', 'resourcepacks', 'outposts')
STRUCTURES = os.path.join(PACK, 'data', 'jeg', 'structure', 'outpost')
POOL = os.path.join(PACK, 'data', 'minecraft', 'worldgen', 'template_pool', 'pillager_outpost', 'jeg_yards.json')
VARIANTS = ('field', 'depot', 'highland', 'airfield')


def base_namespace():
    g = {'__file__': BASE, '__name__': 'yard_base'}
    with open(BASE, encoding='utf-8') as f:
        exec(compile(f.read(), BASE, 'exec'), g)
    return g


def main():
    for variant in (() if '--pool-only' in sys.argv else VARIANTS):
        g = base_namespace()
        layout = airfield.apply(g) if variant == 'airfield' else camps.apply(g, variant)
        g['serialise'](os.path.join(STRUCTURES, f'yard_{variant}.nbt'),
                       os.path.join(HERE, f'yard_{variant}.layout.json'), layout)
    if '--templates-only' in sys.argv:
        return
    paths = [f'yard_{v}' for v in VARIANTS]
    paths += [f'v2/regional/yard_{v}' for v in (*VARIANTS, 'polar', 'kasbah', 'stockade')]
    paths += ['v2/cliff/yard_cliff', 'v2/regional/coast_battery', 'coastal/v1/coast_battery']
    pool = {
        'elements': [{'element': {'element_type': 'minecraft:single_pool_element',
                                  'location': f'jeg:outpost/{v}',
                                  'processors': {'processors': []},
                                  'projection': 'rigid'},
                      'weight': 1} for v in paths],
        'fallback': 'minecraft:empty',
    }
    with open(POOL, 'w', encoding='utf-8', newline=os.linesep) as f:
        json.dump(pool, f, indent=2)
        f.write('\n')
    print(f'wrote {os.path.relpath(POOL, ROOT)}: {len(paths)} elements, equal weight')


if __name__ == '__main__':
    main()
