"""Bone, cube and face diff of the AC-130 LOD models against design/ac130/guns/baseline."""
import json, sys
from collections import Counter
from pathlib import Path
HERE = Path(__file__).resolve().parent
ASSETS = HERE.parents[2] / 'src/main/resources/assets/jeg/geckolib/models/entity/vehicle'
GUN = ('gun_', 'recoil_', 'rotary_')

def load(path):
    bones = json.loads(path.read_text())['minecraft:geometry'][0]['bones']
    faces = Counter()
    cubes = Counter()
    for b in bones:
        for c in b.get('cubes', []):
            cubes[b['name']] += 1
            faces[b['name']] += len(c['uv']) if isinstance(c['uv'], dict) else 6
    return {b['name'] for b in bones}, cubes, faces

for stem, path in (('near', 'ac130.geo.json'), ('lod1', 'lod/ac130_lod1.geo.json'), ('lod2', 'lod/ac130_lod2.geo.json')):
    ob, oc, of = load(HERE / 'baseline' / Path(path).name)
    nb, nc, nf = load(ASSETS / path)
    gun = lambda c: sum(v for k, v in c.items() if k.startswith(GUN))
    print(f'{stem}: bones {len(ob)} -> {len(nb)}, cubes {sum(oc.values())} -> {sum(nc.values())}, '
          f'box faces {sum(of.values())} -> {sum(nf.values())}; gun bones {sum(n.startswith(GUN) for n in nb)}, '
          f'gun cubes {gun(nc)}, gun faces {gun(nf)}')
    lost = {k: (oc[k], nc.get(k, 0)) for k in oc if nc.get(k, 0) < oc[k]}
    gained = {k: (oc.get(k, 0), nc[k]) for k in nc if nc[k] > oc.get(k, 0) and not k.startswith(GUN)}
    print('  non-gun cubes lost:', lost or 'none')
    if gained:
        print('  non-gun cubes gained:', gained)
    print('  bones lost:', sorted(ob - nb) or 'none')
