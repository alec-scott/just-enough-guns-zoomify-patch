"""Bake the three render distances from the AC-130 source with per-bone vertex clustering."""
import argparse
from collections import defaultdict
from copy import deepcopy
from pathlib import Path
import numpy as np
import exterior
import refit
import finish_texture


def cluster(faces, cell):
    grouped = defaultdict(list)
    for name, points, normals, uv in faces:
        grouped[name].append((points, normals, uv))
    out = []
    for name, items in grouped.items():
        if name in ('flightdeck_panes','deck_trim','deck_overhead'):
            out.extend((name, *item) for item in items)
            continue
        points = np.stack([item[0] for item in items])
        keys = np.floor(points.reshape(-1, 3) / cell + 0.5).astype(int)
        _, index = np.unique(keys, axis=0, return_inverse=True)
        index = index.ravel()
        centres = np.stack([np.bincount(index, weights=v) / np.bincount(index)
                            for v in points.reshape(-1, 3).T], axis=1)
        for idx, (points, normals, uv) in zip(index.reshape(-1, 4), items):
            if len(set(idx)) >= 3:
                a, b, c, d = merged = centres[idx]
                area = np.cross(b - a, c - a) + np.cross(c - a, d - a)
                # Clustering across a narrow fold can turn an exterior panel inward.
                out.append((name, merged if area @ normals.mean(0) > 0 else points, normals, uv))
    return out


LENSES = (
    ('nav_port', (324.4, 77, -9), (1.8, 1.9, 3.6), 0),
    ('nav_starboard', (-324.4, 77, -9), (1.8, 1.9, 3.6), 1),
    ('nav_tail', (0, 68, 252), (2.1, 2.1, 2.8), 2),
    ('beacon_dorsal', (0, 79.3, 24), (2.8, 1.4, 2.8), 0),
    ('beacon_ventral', (0, 10, 4), (2.8, 1.4, 2.8), 0),
    ('taxi_lens', (58, 65.5, -26), (3.2, 2.4, .7), 2),
    ('cockpit_lamp', (0, 64.9, -152), (3.8, .45, 2.2), 3),
)

LAMP_MOUNTS = (
    ('lamp_mount_dorsal', (0, 78.4, 24), (4, 1.4, 4)),
    ('lamp_mount_ventral', (0, 11.8, 4), (4, 3.1, 4)),
    ('lamp_mount_taxi', (58, 67.1, -23.6), (5.2, 6.6, 4.4)),
    ('lamp_mount_cockpit', (0, 65.4, -152), (5, .7, 3.4)),
)

SIDES = ('north', 'south', 'west', 'east', 'up', 'down')

# The barrel cubes seen through the port apertures, per render distance (None keeps every cube of the bone).
# The area-ranked budget below dropped every one of these small cubes, so they are chosen here, on top of it.
def gun_parts(level):
    parts = {}
    for gun in ('forward', 'aft'):
        barrels = (6, 7, 8, 9, 10, 11) if level == 0 else (6, 8, 10) if level == 1 else (6,)
        for barrel in barrels:
            parts[f'rotary_{gun}_detail_{barrel}_detail_1'] = None
    parts['recoil_40'] = (1, 2, 3, 4, 5, 6) if level == 0 else (1, 2) if level == 1 else (1,)
    if level == 0:
        parts.update(gun_105=(5, 22), recoil_105_detail_1=None,
                     recoil_105_detail_2=None, recoil_105_detail_3=None)
    elif level == 1:
        parts.update(recoil_105_detail_1=None, recoil_105_detail_2=(2, 3))
    else:
        parts.update(recoil_105_detail_1=(0, 2))
    return parts


def swatch(colour):
    return dict(uv=[728 + colour * 6, 16], uv_size=[4, 4])


def add_lenses(geo):
    bones = refit.lib.bones_of(geo)
    for name, position, size, colour in (*LENSES, *((*mount, 5) for mount in LAMP_MOUNTS)):
        sides = ('north',) if name == 'taxi_lens' else ('down',) if name == 'cockpit_lamp' else SIDES
        faces = {side: swatch(colour) for side in sides}
        origin = [p - d/2 for p, d in zip(position, size)]
        bones.append(dict(name=name, parent='root', pivot=list(position),
                          cubes=[dict(origin=origin, size=list(size), uv=faces)]))
    for name, dimensions in (('rudder', (3.42, 3.6, 3.34336)),
                             ('elevator_left', (6.48, 2.38218, 15.37945)),
                             ('elevator_right', (6.48, 2.38218, 15.37945))):
        surface = next(bone for bone in bones if bone['name'] == name)
        lens, = [cube for cube in surface['cubes']
                 if tuple(cube['size']) == dimensions and cube['origin'][2] > 220]
        surface['cubes'].remove(lens)
        lens['uv'] = {side: swatch(4) for side in SIDES}
        bones.append(dict(name=f'nav_tail_{name}', parent=name, pivot=list(surface['pivot']), cubes=[lens]))


GUNS = ('gun_20_forward', 'gun_20_aft', 'gun_40', 'gun_105')


def add_gun_aim(bones):
    """Two bare bones above each gun at its trunnion: traverse about the vertical, then elevation about the fore-aft
    axis. Each bore rests in the lateral plane, so the renderer lays it exactly by those two angles."""
    for gun in GUNS:
        index, bone = next((i, b) for i, b in enumerate(bones) if b['name'] == gun)
        traverse = dict(name=gun + '_traverse', parent=bone['parent'], pivot=list(bone['pivot']))
        elevation = dict(name=gun + '_elevation', parent=traverse['name'], pivot=list(bone['pivot']))
        bone['parent'] = elevation['name']
        bones[index:index] = [traverse, elevation]


def propellers(source, meshes):
    bones = refit.lib.bones_of(source)
    by_name = {bone['name']: bone for bone in bones}
    for hub in [bone for bone in bones if bone['name'].startswith('propeller_') and '_detail_' not in bone['name']]:
        name = hub['name']
        x, y, z = hub['pivot']
        hub.pop('cubes', None)
        meshes.pop(name)
        segments = ((3.5, 11.1, 4.8, 6), (11.1, 31.0, 10.4, 5),
                    (31.0, 33.6, 8.4, 5), (33.6, 35.1, 4.8, 5))
        for index in range(1, 5):
            blade = by_name[f'{name}_detail_{index}']
            blade['pivot'] = list(hub['pivot'])
            blade['rotation'] = [0, 0, (index - 1) * -90]
            blade['cubes'] = [
                dict(origin=[x - width/2, y + start, z - 6.65], size=[width, end-start, 1.7],
                     uv={side: swatch(colour) for side in SIDES if side != 'down' or start == 11.1})
                for start, end, width, colour in segments
            ]

        centre = np.asarray(hub['pivot']) * refit.MIRROR_X
        angles = np.arange(8) * np.pi / 4
        rings = [centre + np.column_stack((radius * np.cos(angles), radius * np.sin(angles),
                                            np.full(8, depth)))
                 for radius, depth in ((5.5, -.5), (5.7, -4.4), (3.5, -9.3))]
        tip = centre + [0, 0, -11.4]
        uv = np.tile(np.array([772, 18]) / 1024, (4, 1))
        for i in range(8):
            j = (i + 1) % 8
            for points in ([rings[0][i], rings[1][i], rings[1][j], rings[0][j]],
                           [rings[1][i], rings[2][i], rings[2][j], rings[1][j]],
                           [rings[2][i], tip, rings[2][j], rings[2][j]]):
                points = np.array(points)
                normal = np.cross(points[1] - points[0], points[-1] - points[0])
                yield name, points, np.tile(normal / np.linalg.norm(normal), (4, 1)), uv


def overhead_panel():
    points = np.array([[-7,64,-159],[7,64,-159],[7,66,-147],[-7,66,-147]], float)
    return exterior.surface('deck_overhead', points, [0, -1, 0])


def finish_hull_normals(faces):
    hull = []
    neighbours = defaultdict(list)
    for face in faces:
        name, points, normals, uv = face
        if name != 'fuselage':
            yield face
            continue
        x, y, z = points.mean(axis=0)
        radial = np.array([x, y - 47, min(0, z + 147) + max(0, z - 172)])
        normal = normals[0]
        if np.dot(normal, radial) < 0:
            order = [0, 2, 1, 1] if np.array_equal(points[2], points[3]) else [0, 3, 2, 1]
            points, uv, normal = points[order], uv[order], -normal
        keys = [tuple(point.round(3)) for point in points]
        for key in set(keys):
            neighbours[key].append(normal)
        hull.append((name, points, normal, uv, keys))

    for name, points, direction, uv, keys in hull:
        normals = np.array([np.sum([normal for normal in neighbours[key]
                                    if np.dot(normal, direction) > .82], axis=0) for key in keys])
        normals /= np.linalg.norm(normals, axis=1)[:, None]
        yield name, points, normals, uv


def orient_tank_shell(face):
    name, points, normals, uv = face
    # The imported tank bones also own the four pylon walls above the shell.
    if not name.startswith('fuel_tank_') or points[:, 1].max() > 60:
        return face
    x, y, _ = points.mean(axis=0)
    radial = np.array([x - np.copysign(125, x), y - 48.85, 0])
    if normals[0] @ radial >= 0:
        return face
    order = [0, 2, 1, 1] if np.array_equal(points[2], points[3]) else [0, 3, 2, 1]
    return name, points[order], -normals[order], uv[order]


def smooth_cabin(geo, level):
    quads, size, _, _ = refit.review.load_quads(geo)
    for name, side, points, uv in quads:
        if name not in ('cabin_port', 'cabin_starboard'):
            continue
        # The long cabin strips form the central section of the curved outer skin.
        normals = points - [0, 43, 0]
        normals[:, 2] = 0
        normals /= np.linalg.norm(normals, axis=1)[:, None]
        if np.dot(np.cross(points[1]-points[0], points[3]-points[0]), normals.mean(0)) < 0:
            points, normals, uv = points[::-1], normals[::-1], uv[::-1]
        if level or np.ptp(points[:, 1]) < 8:
            yield 'root', points, normals, uv / size
            continue
        # Follow the rounded section between the side rails, keeping both rails fixed.
        left, right = [0, 3], [1, 2]
        arc = np.linalg.norm(points[1, :2] - points[0, :2]) ** 2 / (8 * 36)
        for start, end in ((0, 1/3), (1/3, 2/3), (2/3, 1)):
            steps = np.array([start, end, end, start])[:, None]
            def blend(values):
                a, b = values[left], values[right]
                return (1-steps) * a[[0, 0, 1, 1]] + steps * b[[0, 0, 1, 1]]
            smooth = blend(normals)
            smooth /= np.linalg.norm(smooth, axis=1)[:, None]
            rounded = blend(points) + smooth * (4 * arc * steps * (1-steps))
            yield 'root', rounded, smooth, blend(uv) / size
    for bone in refit.lib.bones_of(geo):
        if bone['name'] in ('cabin_port', 'cabin_starboard'):
            bone.pop('cubes', None)


def wing_surfaces(bones):
    for name, points, normals, _ in exterior.wings():
        points = points.copy()
        # The fixed skin ends at the flap hinge across the inboard bay.
        span = np.abs(points[:, 0])
        inboard = span <= 94
        front = np.interp(span[inboard], (24, 94), (-26.5, -26.2))
        points[inboard, 2] = front + (points[inboard, 2] - front) * (23 - front) / (49.5 - front)
        yield exterior.surface(name, points, normals[0], 5)

    for side, sign in (('left', -1), ('right', 1)):
        wing = next(b for b in bones if b['name'] == 'wing_' + side)
        wing.pop('cubes')
        flap = dict(name='flap_' + side, parent=wing['name'], pivot=[0, 69.5, 21])
        aileron = next(b for b in bones if b['name'] == 'aileron_' + side)
        aileron.pop('rotation', None)
        bones.append(flap)
        for control, ends in (
            (flap, ((24, 69, 20, 49), (94, 70, 20, 49))),
            (aileron, ((226, 75.2, 12, 31), (318, 77.2, 7, 19))),
        ):
            sections = [np.array([(span * sign, y + height, chord)
                                  for height, chord in ((0, front), (2.1, front + 3),
                                                        (.3, rear), (-.3, rear), (-2, front + 3))])
                        for span, y, front, rear in ends]
            first, last = sections
            centre = (first.mean(0) + last.mean(0)) / 2
            for i in range(len(first)):
                j = (i + 1) % len(first)
                points = np.array([first[i], last[i], last[j], first[j]])
                yield exterior.surface(control['name'], points, points.mean(0) - centre, 5)
            for ring, direction in ((first, -sign), (last, sign)):
                for i in range(1, len(ring) - 1):
                    yield exterior.surface(control['name'], ring[[0, i, i + 1, i + 1]], [direction, 0, 0], 5)


def main(assets):
    raw = refit.lib.load_json(refit.SOURCE / 'geo/ac_130h.geo.json')
    source, meshes, _, _ = refit.prepare(raw)
    bones = refit.lib.bones_of(source)
    for bone in bones:
        if bone['name'] in ('gear_leaf_left', 'gear_leaf_right'):
            bone['parent'] = 'root'
            bone['rotation'] = [0, 0, 60 if bone['name'].endswith('_left') else -60]
    spinners = list(propellers(source, meshes))
    for bone in bones:
        if bone['name'].startswith('nacelle_'):
            bone.pop('cubes', None)
        if bone['name'] == 'airframe_fittings':
            bone['cubes'] = [c for c in bone['cubes'] if not (c['origin'][1] > 62 and c['origin'][2] < -145)]
        if bone['name'] == 'cockpit_fittings':
            for cube in bone['cubes']:
                x, _, z = cube['origin']
                width, _, length = cube['size']
                if abs(x + width / 2) > 20 and z < -155 and length > 28:
                    cube['size'][0] -= 3.8
                    if x < 0:
                        cube['origin'][0] += 3.8
    obsolete = {'wing_left', 'wing_right', 'aileron_left', 'aileron_right',
                'gear_main', 'gear_nose', 'airframe_fittings'}
    faces = [face for face in refit.mesh_geometry(meshes, (1024, 1024)) if face[0] not in obsolete]
    for bone in bones:
        if bone['name']=='nose_fittings':
            sub = {'minecraft:geometry':[dict(description={},bones=[bone])]}
            for name,_,points,uv in refit.review.load_quads(sub)[0]:
                points,uv = points[::-1],uv[::-1]/1024
                normal = np.cross(points[1]-points[0],points[3]-points[0])
                if np.linalg.norm(normal)>1e-6:
                    faces.append((name,points,np.tile(normal/np.linalg.norm(normal),(4,1)),uv))
            bone.pop('cubes')
    faces, section = exterior.trim_nose(faces)
    faces = list(finish_hull_normals(faces))
    for name in ('nose_skin', 'nose_cap', 'flightdeck_panes', 'deck_trim', 'deck_overhead'):
        bones.append(dict(name=name, parent='root', pivot=[0, 0, 0]))
    faces.extend(exterior.nose_shell(section))
    faces.append(overhead_panel())
    faces.extend(spinners)
    bones.append(dict(name='belly_skin', parent='root', pivot=[0, 0, 0]))
    bones.append(dict(name='tail_fairings', parent='root', pivot=[0, 0, 0]))
    faces.extend(wing_surfaces(bones))
    faces.extend(exterior.belly())
    faces.extend(exterior.tail_fairings())
    faces.extend(exterior.nacelles(bones, 16))
    faces.extend(exterior.wheels(bones, 24))
    for output in ('textures/entity/vehicle', 'vehicle_paint'):
        (assets / output).mkdir(parents=True, exist_ok=True)
    add_lenses(source)
    source, finished = finish_texture.finish(source, faces, assets)
    bones = refit.lib.bones_of(source)
    wheel_faces = [face for face in finished if face[0].startswith('tire_')]
    nacelle_faces = [face for face in finished if face[0].startswith('nacelle_')]
    pinned = ('wing_', 'belly_skin', 'propeller_', 'flap_', 'aileron_', 'fuel_tank_', 'tail_fairings', 'gear_door_nose')
    pinned_faces = []
    faces = []
    for face in finished:
        face = orient_tank_shell(face)
        name, points, *_ = face
        if name.startswith(('tire_', 'nacelle_')):
            continue
        cockpit_profile = (name in ('nose_skin', 'nose_cap', 'flightdeck_panes', 'deck_trim', 'deck_overhead',
                                    'nose_fittings')
                           or (name == 'fuselage' and points[:, 2].min() < -114))
        (pinned_faces if name.startswith(pinned) or cockpit_profile else faces).append(face)
    add_gun_aim(bones)
    root = assets / 'geckolib/models/entity/vehicle'
    for level, (budget, mesh_budget) in enumerate(((1810, 1090), (820, 550), (370, 245))):
        geo = deepcopy(source)
        cell = 0.75
        simplified = faces
        while len(simplified) > mesh_budget:
            simplified = cluster(faces, cell)
            cell *= 1.12
        shell_faces = len(simplified)
        simplified = list(simplified) + pinned_faces
        if level:
            tyre_segments = 12 if level == 1 else 6
            simplified.extend(exterior.wheel_atlas(exterior.wheels(bones, tyre_segments),
                                                    wheel_faces, tyre_segments))
            simplified.extend(exterior.reuse_atlas(exterior.nacelles(bones, 8), nacelle_faces, 8, 16))
        else:
            simplified.extend(wheel_faces)
            simplified.extend(nacelle_faces)
        cubes = []
        guns = refit.lib.subtree({bone['name']: bone for bone in refit.lib.bones_of(geo)}, 'gun_mounts')
        chosen = gun_parts(level)
        gun_faces = 0
        for bone in refit.lib.bones_of(geo):
            if bone['name'] in {lens[0] for lens in LENSES} or bone['name'].startswith(('lamp_mount_', 'nav_tail_', 'gear_leaf_')):
                continue
            parts = bone.pop('cubes', [])
            name = bone['name']
            if name in guns:
                if name in chosen:
                    keep = [cube for index, cube in enumerate(parts) if chosen[name] is None or index in chosen[name]]
                    assert keep, name
                    bone['cubes'] = keep
                    gun_faces += sum(len(cube['uv']) if isinstance(cube['uv'], dict) else 6 for cube in keep)
                continue
            if name.startswith('propeller_') and '_detail_' in name and level:
                _, paddle, cap, tip = parts
                paddle['size'][1] += paddle['origin'][1] - bone['pivot'][1] - 4
                paddle['origin'][1] = bone['pivot'][1] + 4
                cap['size'][1] += tip['size'][1]
                paddle['size'][1] += cap['size'][1]
                paddle['uv'] = {side: paddle['uv'][side] for side in ('north', 'south', 'west', 'east')}
                parts = [paddle]
            for cube in parts:
                dims = sorted(np.abs(cube['size']))
                x, y, z = cube['origin']
                width, _, length = cube['size']
                beacon_roof = (name == 'airframe_fittings' and y > 70
                               and x < 0 < x + width and z < 24 < z + length)
                if (name == 'gear_door_nose' or name.startswith(('fin_', 'elevator_'))
                        or (name.startswith('tailplane_') and dims[2] >= 25) or beacon_roof):
                    bone.setdefault('cubes', []).append(cube)
                    continue
                area = dims[1] * dims[2]
                if name.startswith(('wheel_', 'gear_nose')):
                    area += 100000
                if name.startswith(('propeller_', 'gear_', 'wheel_', 'ailer', 'elevator')):
                    area *= 4
                if level == 0 and name.startswith('cockpit'):
                    area *= 3
                if name.startswith('propeller_') and '_detail_' in name:
                    area += 100000
                if name.startswith('cabin_') and dims[2] > 70:
                    area += 6000
                if name in ('flap_left', 'flap_right', 'rudder'):
                    area += 50000
                cubes.append((area, bone, cube))

        remaining = budget - shell_faces + (110 if level == 2 else 0)
        count = 6 * (len(LENSES) + 3 + len(LAMP_MOUNTS))
        for _, bone, cube in sorted(cubes, key=lambda t: -t[0]):
            cost = len(cube['uv']) if isinstance(cube['uv'], dict) else 6
            if count + cost <= remaining:
                bone.setdefault('cubes', []).append(cube)
                count += cost
        # Keep the hinge and upper rudder without displacing other control surfaces.
        for _, bone, cube in cubes:
            if bone['name'].startswith('rudder_detail_') and cube['size'][1] >= 25:
                selected = bone.setdefault('cubes', [])
                if cube not in selected:
                    selected.append(cube)
        simplified.extend(smooth_cabin(geo, level))
        blades = [bone['cubes'] for bone in refit.lib.bones_of(geo)
                  if bone['name'].startswith('propeller_') and '_detail_' in bone['name']]
        assert len(blades) == 16
        assert all([cube['size'] for cube in blade] == [cube['size'] for cube in blades[0]]
                   for blade in blades)
        stem = 'ac130' if level == 0 else f'ac130_lod{level}'
        directory = root if not level else root / 'lod'
        directory.mkdir(parents=True, exist_ok=True)
        level_bones = refit.lib.bones_of(geo)
        visible = {name for name, *_ in simplified}
        for bone in reversed(level_bones):
            if bone.get('cubes') or bone['name'] in visible:
                visible.add(bone['name'])
                visible.add(bone.get('parent'))
        level_bones[:] = [bone for bone in level_bones if bone['name'] in visible]
        refit.lib.write_json(directory / (stem + '.geo.json'), geo)
        # These opaque parts stay fixed in the root frame. One draw preserves their baked UVs and normals.
        fixed = {'airframe_fittings', 'belly_skin', 'tail_fairings', 'nose_skin', 'nose_cap', 'deck_overhead', 'deck_trim', 'fuel_tank_left',
                 'fuel_tank_right', 'fuselage', 'nose_fittings', 'wing_left', 'wing_right',
                 'nacelle_left_inner', 'nacelle_left_outer', 'nacelle_right_inner', 'nacelle_right_outer'}
        parents = {bone['name']: bone for bone in level_bones}
        for name in fixed.intersection(parents):
            bone = parents[name]
            while bone.get('parent'):
                assert not any(bone.get('rotation', ())), name
                bone = parents[bone['parent']]
        simplified = [('root' if name in fixed else name, points, normals, uv)
                      for name, points, normals, uv in simplified]
        refit.write_mesh(assets / 'models/mesh' / (stem + '.bin'), geo, simplified)
        finish_texture.check_coverage(geo, simplified, assets)
        count = len(refit.review.load_quads(geo)[0])
        print(level, count, len(simplified), count + len(simplified))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--assets', type=Path, default=refit.lib.ASSETS)
    main(parser.parse_args().assets)
