"""Regional NBT QA and comparison plates. Uses the shipped client blockstate models."""
import json
import re
from pathlib import Path
from math import tan, radians
from functools import lru_cache
from io import BytesIO

from PIL import Image, ImageDraw, ImageFont
import build_decor as decor
import verify_yard_v1 as v
import verify_guard_routes as guards

SCENES = []
AIR = 'minecraft:air'


DIRECTIONS = {'east': (1, 0), 'west': (-1, 0), 'north': (0, -1), 'south': (0, 1)}
ROUTES = {c for *_, c in guards.route_cells()}


@lru_cache(None)
def cached_plans():
    source = Path(decor.JAVA).read_text(encoding='utf8')
    plans = {}
    for key, body in re.findall(r'Map.entry\("([A-Z]+:[123])",([^)]*)\)', source):
        specs = ''.join(re.findall(r'"([^"]*)"', body))
        cells = []
        for spec in specs.split(';'):
            x, y, z, state = spec.split(',', 3)
            block, _, props = state.rstrip(']').partition('[')
            values = dict(pair.split('=') for pair in props.split(',')) if props else {}
            cells.append(((int(x), int(y), int(z)), (block.removeprefix('minecraft:'), values)))
        plans[key] = cells
    assert len(plans) == 36
    return plans


def access(tag, w, stations):
    def block(x, y, z):
        if tag == 'coast' and y >= 12:
            return AIR
        return w.get((x, y, z), {}).get('Name', '')

    def open_cell(x, y, z):
        n = block(x, y, z)
        return n in v.PASSABLE or n.endswith(('ladder', 'pressure_plate', '_carpet', '_wall_banner'))

    start = (5, 5, 0) if tag == 'coast' else (24, 1, 47)
    seen = {start}
    todo = [start]
    while todo:
        x, y, z = todo.pop()
        if block(x, y, z) == 'minecraft:ladder' and open_cell(x, y+2, z):
            above = x, y+1, z
            if above not in seen:
                seen.add(above)
                todo.append(above)
        for dx, dz in DIRECTIONS.values():
            a, b = x+dx, z+dz
            for h in (y, y+1, y-1):
                p = a, h, b
                if p in seen or not open_cell(*p) or not open_cell(a, h+1, b):
                    continue
                floor = block(a, h-1, b)
                if not floor or open_cell(a, h-1, b) or floor.endswith(v.TALL):
                    continue
                if h > y and not (floor.endswith('_stairs') and open_cell(x, y+2, z)):
                    continue
                if h < y and not open_cell(a, y+1, b):
                    continue
                seen.add(p)
                todo.append(p)
    goals = {(5, 5, 4), (5, 11, 14)} if tag == 'coast' else {
        (24, 1, 24), (18, 1, 47), (2, 1, 38), (45, 1, 38), *map(tuple, v.CONTRACT['guards'])}
    assert goals <= seen, (tag, goals-seen)
    def usable(x, y, z):
        for dx, dz in DIRECTIONS.values():
            if any((x+dx, h, z+dz) in seen for h in (y, y-1)):
                return True
            # A clear top face can be used over a one-block counter from standing eye height.
            if ((x+2*dx, y, z+2*dz) in seen and open_cell(x+dx, y+1, z+dz)
                    and open_cell(x, y+1, z)):
                return True
        return False

    blocked = [(p, block(*p)) for p in stations if not usable(*p)]
    assert not blocked, (tag, blocked)


def fixtures(w):
    stations = []
    for p, state in w.items():
        n = state['Name']
        if n.endswith(('_table', 'grindstone', 'stonecutter', 'loom', 'cauldron', 'furnace', 'barrel',
                       'chest', 'anvil', 'smoker', 'brewing_stand')) or (
                n.endswith('_bed') and state['Properties']['part'] == 'foot'):
            stations.append(p)
        if n.endswith('_bed'):
            x, y, z = p
            dx, dz = DIRECTIONS[state['Properties']['facing']]
            step = 1 if state['Properties']['part'] == 'foot' else -1
            other = w[x+step*dx, y, z+step*dz]
            assert other['Name'] == n and other['Properties']['part'] != state['Properties']['part']
            assert other['Properties']['facing'] == state['Properties']['facing']
        if n.endswith(('_pane', 'iron_bars')):
            x, y, z = p
            for d, (dx, dz) in DIRECTIONS.items():
                m = w.get((x+dx, y, z+dz), {}).get('Name', AIR)
                connected = m.endswith(('_pane', 'iron_bars', '_wall')) or decor.full_name(m)
                assert state['Properties'][d] == str(connected).lower(), (p, n, d, m)
    return stations


def clear_decks(w):
    for center in (14, 33):
        for x in range(center-2, center+3):
            for z in range(37, 41):
                assert decor.full_name(w[x, 8, z]['Name'])
                assert all(w[x, y, z]['Name'] == AIR for y in range(9, 17))
    for mx, ladder, landing in ((7, 2, 3), (40, 45, 44)):
        assert all(w[ladder, y, 39]['Name'] == 'minecraft:ladder' for y in range(1, 9))
        assert all(w[ladder, y, 38]['Name'] == AIR for y in (1, 2))
        assert all(w[ladder, y, 39]['Name'] == AIR for y in (9, 10))
        for x in range(48):
            for z in range(37, 48):
                pad = max(abs(x-mx), abs(z-41)) <= 3 or (x == landing and z == 39)
                if pad:
                    assert w[x, 8, z]['Name'] != AIR
                if pad or abs(x-mx) <= (z-41)*tan(radians(70)):
                    for y in range(9, 25):
                        assert w.get((x, y, z), {'Name': AIR})['Name'] == AIR, (x, y, z)


def validate(name, path, layout, source, jar):
    root, world, chests, _ = v.load(path)
    assert root['size'] == layout['size'] and not root['entities']
    assert len(world) == len(root['blocks'])
    assert all(all(0 <= a < b for a, b in zip(p, root['size'])) for p in world)
    v.validate_states(name, [v.rot_state(s, t) for s in root['palette'] for t in range(4)], jar)
    assert root['DataVersion'] == 4790
    location = 'jeg:outpost/v2/regional/' + path.stem
    assert layout['start'] == layout['layout'] == location
    if source is None:
        access(name, world, fixtures(world))
        assert all(world[x, 11, z]['Name'] == AIR for x in range(11) for z in range(9, 21))
        assert all(world[x, 10, z]['Name'] != AIR for x in range(11) for z in range(13, 21))
        for side in (1, 9):
            for x in range(1, 10):
                for y in (5, 6):
                    assert world[x, y, 5]['Name'] == AIR
            for z in range(6, 14):
                h = min(10, z-2)
                assert world[side, h, z]['Name'] != AIR
                if 7 <= z <= 12:
                    assert world[side, h, z]['Properties']['facing'] == 'south'
                for y in range(h+1, min(h+4, 12)):
                    assert world[side, y, z]['Name'] == AIR
        assert all(world[5, y, z]['Name'] == AIR for y in (5, 6) for z in range(6))
    else:
        assert len(chests) == 1
        w = v.core_frame(world) if name == 'airfield' else world
        if name == 'airfield':
            v.check_airfield(w, json.loads(json.dumps(layout)), jar)
        assert chests[0][1]['LootTable'] == 'minecraft:chests/pillager_outpost'
        assert w[v.CONTRACT['chest']]['Name'] == 'minecraft:chest'
        assert layout['guard_feet'] == list(map(list, v.CONTRACT['guards']))
        assert layout['variant'] == v.REGIONAL.index('regional/' + path.stem) + 1
        assert layout['tower']['loot_chest'] == list(v.CONTRACT['chest'])
        assert layout['alert_bell']['pos'] == [17, 1, 47]
        assert layout['alert_lamp']['pos'] == list(v.CONTRACT['lamp'])
        assert w[25, 17, 6]['Name'] == AIR
        clear_decks(w)
        for x in range(22, 27):
            for z in range(5, 10):
                core = 'ochre_froglight' if (x, z) == (24, 8) else 'smooth_stone'
                assert w[x, 10, z]['Name'] == 'minecraft:'+core, (name, x, z, w[x, 10, z])
        stations = fixtures(w)
        changed = 0
        access(name, w, stations)
        for region in decor.REGIONS:
            cells, _, _ = decor.build_combo(region, source, w, v.failures)
            cached = cached_plans()[f'{region}:{source}']
            expected = [(p, state) for p, state, _, _ in cells]
            assert len(cached) == len(expected)
            for (p, (block, props)), (target, (n, fresh)) in zip(cached, expected):
                assert (p, block) == (target, n)
                if props != fresh:
                    assert n.endswith(('_fence', '_wall'))
                    assert props.keys() == fresh.keys()
                    assert all(k in DIRECTIONS or value == fresh[k] for k, value in props.items())
            merged = w.copy()
            for (p, (n, props)), (_, (_, fresh)) in zip(cached, expected):
                assert w[p]['Name'] == AIR, (name, region, p)
                assert p[1] < 9
                changed += sum(value != fresh[k] for k, value in props.items())
                merged[p] = {'Name': 'minecraft:'+n, 'Properties': fresh}
            access(name+'/'+region, merged, stations)
            guards.check_posts(merged, name == 'airfield')
            for turn in range(4):
                v.check_world(f'{name}/{region} r{turn*90}', v.rotate(merged, turn), 25, turn, True, [])
            for x, z in ROUTES:
                why = guards.cell_ok(merged, x, z, False)
                assert not why, (name, region, x, z, why)
        print(name, len(stations), 'fixtures, 12 cached plans,', changed, 'horizontal side changes')
        for turn in range(4):
            v.check_world(name, v.rotate(w, turn), 25, turn, True, [])
    if v.failures:
        raise AssertionError(v.failures[:10])
    SCENES.append((name, {p: s['Name'][10:] for p, s in world.items() if s['Name'] != AIR}, root['size'][0]))


def finish(folder, jar):
    @lru_cache(None)
    def color(block):
        for suffix in ('', '_side', '_top'):
            file = 'assets/minecraft/textures/block/'+block+suffix+'.png'
            try:
                with Image.open(BytesIO(jar.read(file))) as tex:
                    return tex.convert('RGB').resize((1, 1)).getpixel((0, 0))
            except KeyError:
                pass
        if 'spruce' in block or 'oak' in block:
            return color('spruce_planks')
        if 'deepslate' in block:
            return color('deepslate_tiles')
        return (104, 104, 100)

    for page in range(2):
        plate = Image.new('RGB', (1680, 1370), '#17212c')
        draw = ImageDraw.Draw(plate)
        for i, (name, scene, size) in enumerate(SCENES[page*4:page*4+4]):
            left, top = i%2*840, i//2*685
            scale = min(18, 395/size)
            def project(x, y, z):
                return (round(left+420+(x-z)*scale),
                        round(top+240+(x+z-size)*scale*.50+(size*.5-y)*scale*1.03))
            for x, y, z in sorted(scene, key=lambda p: (sum(p), p)):
                rgb = color(scene[x, y, z])
                for d, corners, shade in (
                    ((0, 0, 1), ((0,0,1),(1,0,1),(1,1,1),(0,1,1)), .91),
                    ((1, 0, 0), ((1,0,0),(1,0,1),(1,1,1),(1,1,0)), .68),
                    ((0, 1, 0), ((0,1,0),(1,1,0),(1,1,1),(0,1,1)), 1.16)):
                    if (x+d[0], y+d[1], z+d[2]) not in scene:
                        draw.polygon([project(x+a, y+b, z+c) for a,b,c in corners],
                                     tuple(min(255, int(c*shade)) for c in rgb))
            draw.text((left+36, top+30), name.upper(), fill='#eedab5', font=ImageFont.truetype('arialbd.ttf', 24))
        plate.save(folder / f'plate-{page+1}.png')
        plate.resize((840, 685)).save(folder / f'small-{page+1}.png')
