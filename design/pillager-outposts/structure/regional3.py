"""Build the seven v3 land templates and their exact-state biome palette."""
import hashlib
import json
import tempfile
from pathlib import Path

import airfield
import build_field_camps as base
import camps
import regional_decor as qa
from regional import FAMILIES, livery, quarters, emplacements, highland_fort, finish_panels
from v3 import air_arch, air_defence, structure_detail, fort_arch, service_arch, woodland_arch, merge

ARCH = {'field': woodland_arch, 'stockade': woodland_arch,
        'highland': fort_arch, 'kasbah': fort_arch,
        'depot': service_arch, 'polar': service_arch, 'airfield': air_arch}
FRAME = {n: (80, 25, 80) if n == 'airfield' else (48, 25, 48) for n in FAMILIES}
SOUTH_TURN = (14, 25, 27, 38)
OUT = Path(base.STRUCTURES) / 'v3' / 'regional'
SKIN = Path(base.STRUCTURES).parents[1] / 'biome_skin.json'


def protected(name):
    dx, dz = (16, 32) if name == 'airfield' else (0, 0)
    return [('SOLID', dx+22, 10, dz+5, dx+26, 10, dz+9),
            ('AIR', dx+23, 1, dz+45, dx+24, 3, dz+47)]


def cells(box):
    _, x0, y0, z0, x1, y1, z1 = box
    return ((x, y, z) for x in range(x0, x1+1) for y in range(y0, y1+1) for z in range(z0, z1+1))


def snapshot(g, name):
    return {p: g['grid'][p] for box in protected(name) if box[0] == 'SOLID' for p in cells(box)}


def check(g, name, command):
    assert all(g['grid'][p] == state for p, state in command.items())
    for box in protected(name):
        if box[0] == 'AIR':
            for p in cells(box):
                assert g['grid'][p][0].split(':')[-1] == 'air', (name, p, g['grid'][p])


def build(name):
    g = base.base_namespace()
    source = name if name in camps.VARIANTS else 'highland' if name == 'airfield' else 'field'
    layout = airfield.apply(g) if name == 'airfield' else camps.apply(g, source)
    if name == 'airfield':
        grid = g['grid']
        g['grid'] = {(x-16, y, z-32): state for (x, y, z), state in grid.items() if 16 <= x < 64 and z >= 32}
    livery(g, name)
    if source == 'field':
        quarters(g, name)
    emplacements(g, name)
    if name == 'highland':
        highland_fort(g)
    if name == 'airfield':
        grid.update({(x+16, y, z+32): state for (x, y, z), state in g['grid'].items()})
        g['grid'] = grid
    command = snapshot(g, name)
    ARCH[name].apply(g, name)
    g['grid'].update(command)
    if name == 'airfield':
        k = air_arch.Flight(g)
        for z in (-25, -19, 24, 40):
            k.fill(61, 2, z, 62, 3, z+2, 'air')
            k.fill(61, 2, z, 61, 2, z+2, 'barrel', facing='up', open=False)
            k.put(62, 2, z, 'hay_block', axis='y')
            k.put(61, 3, z+2, 'hay_block', axis='x')
        k.drop(33, 1, 4)
        k.drop(44, 1, 4)
        k.put(33, 1, 5, 'grindstone', face='floor', facing='east')
        k.barrel(44, 1, 5, 'west')
        k.fill(17, 1, 46, 17, 3, 46, 'air')
    structure_detail.apply(g, name)
    air_defence.apply(g, name)
    finish_panels(g)
    check(g, name, command)
    # Turn on the loop, west of the sentry and north of the pickup jamb.
    layout['turning_areas'][1] = list(SOUTH_TURN)
    layout.update(variant=FAMILIES.index(name)+1, variant_name=name, interior=name,
                  start='jeg:outpost/v3/regional/yard_'+name, layout='jeg:outpost/v3/regional/yard_'+name,
                  flak=[7, 9, 41], roof_sentry=[40, 9, 41])
    return g, layout, camps.VARIANTS[source]


def main():
    qa.v.verify_history()
    pool = SKIN.parent.parent / 'minecraft/worldgen/template_pool/pillager_outpost/jeg_yards.json'
    entries = json.loads(pool.read_text())['elements']
    yards = [(e['element']['location'], e['weight']) for e in entries if '/regional/yard_' in e['element']['location']]
    assert sorted(yards) == sorted(('jeg:outpost/v3/regional/yard_'+n, 1) for n in FAMILIES)
    with tempfile.TemporaryDirectory(dir=base.ROOT) as work:
        generate(Path(work))


def generate(work):
    families = {}
    for name in FAMILIES:
        g, layout, _ = build(name)
        target = work / f'yard_{name}.nbt'
        g['serialise'](str(target), None)
        template, world, chests, _ = qa.v.load(target)
        assert tuple(template['size']) == FRAME[name] and len(chests) == 1
        assert layout['guard_feet'] == list(map(list, qa.v.CONTRACT['guards']))
        core = qa.v.core_frame(world) if name == 'airfield' else world
        qa.clear_decks(air_defence.checked_core(core, name))
        qa.access(name, core, qa.fixtures(core))
        qa.guards.check_posts(core, name == 'airfield')
        families[name] = merge.compile_family(name, template, ARCH[name].tokens(name), protected(name))
        print(name, hashlib.sha256(target.read_bytes()).hexdigest())
    assert not qa.v.failures, qa.v.failures[:5]
    merge.write_skin(work / SKIN.name, families)
    OUT.mkdir(parents=True, exist_ok=True)
    for name in FAMILIES:
        (OUT / f'yard_{name}.nbt').write_bytes((work / f'yard_{name}.nbt').read_bytes())
    SKIN.write_bytes((work / SKIN.name).read_bytes())


if __name__ == '__main__':
    main()
