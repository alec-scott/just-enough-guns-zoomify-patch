"""Bake the AC-130's collision slices and paint mask from its posed render geometry."""

import json

import numpy as np
from PIL import Image, ImageDraw

import refit


def clip(points, axis, edge, sense):
    kept = []
    for a, b in zip(points, np.roll(points, -1, axis=0)):
        a_inside = sense * (a[axis] - edge) >= 0
        b_inside = sense * (b[axis] - edge) >= 0
        if a_inside:
            kept.append(a)
        if a_inside != b_inside:
            kept.append(a + (b - a) * ((edge - a[axis]) / (b[axis] - a[axis])))
    return np.asarray(kept)


def slice_boxes(quads, axis, count, part):
    points = np.concatenate(quads)
    edges = np.linspace(points[:, axis].min(), points[:, axis].max(), count + 1)
    for low, high in zip(edges, edges[1:]):
        sections = []
        for quad in quads:
            clipped = clip(clip(quad, axis, low, 1), axis, high, -1)
            if len(clipped):
                sections.append(clipped)
        if sections:
            points = np.concatenate(sections)
            a, b = points.min(axis=0), points.max(axis=0)
            centre = ((a + b) / 2).round(4)
            radius = np.maximum((b - a) / 2, 0.0125).round(4)
            yield dict(part=part, **dict(zip(('x','y','z'), centre)),
                       **dict(zip(('half_width','half_height','half_depth'), radius)))


def main():
    raw = refit.lib.load_json(refit.SOURCE / 'geo/ac_130h.geo.json')
    geo, meshes, _, _ = refit.prepare(raw)
    texture = Image.open(refit.lib.ASSETS / 'textures/entity/vehicle/ac130.png').convert('RGBA')
    boxes, size, _, _ = refit.review.load_quads(geo)
    mesh = refit.posed_mesh(geo, refit.mesh_geometry(meshes, texture.size))
    quads = boxes + [(name, face, p, uv * size) for name, face, p, uv in mesh]
    protected = ('gear', 'wheel', 'cockpit', 'propeller', 'gun', 'rotary', 'recoil', 'glass', 'cabin', 'port_sensor')
    mask = Image.new('L', texture.size, 0)
    draw = ImageDraw.Draw(mask)
    for protect in (False, True):
        for name, _, _, uv in quads:
            if name.startswith(protected) == protect:
                draw.polygon([tuple(point) for point in uv], fill=0 if protect else 255)
    mask.save(refit.lib.ASSETS / 'vehicle_paint/ac130_mask.png', optimize=True)

    faces = refit.review.visible(quads, texture, size)
    groups = {}
    for name, _, points, _ in faces:
        if name.startswith(('propeller', 'gun', 'recoil', 'rotary', 'cockpit_fittings')):
            continue
        for prefix in ('wheel_', 'gear_nose', 'fuel_tank_', 'nacelle_', 'wing_left', 'wing_right',
                       'aileron_', 'elevator_', 'tailplane_', 'fin', 'rudder'):
            if name.startswith(prefix):
                root = name.split('_detail')[0]
                axis = 1 if prefix in ('fin', 'rudder') else 0
                count = 4 if prefix.startswith(('wing', 'tailplane', 'fin')) else 1
                part = 'main_engine' if prefix == 'nacelle_' else 'body'
                break
        else:
            if name.startswith(('gear', 'wing', 'tailplane')):
                continue
            root, axis, count, part = 'fuselage', 2, 12, 'body'
        groups.setdefault((root, axis, count, part), []).append(refit.to_data(points))
    path = refit.lib.ASSETS.parents[1] / 'data/jeg/vehicles/ac130.json'
    vehicle = json.loads(path.read_text())
    vehicle['obb'] = [box for (_, axis, count, part), group in groups.items()
                      for box in slice_boxes(group, axis, count, part)]
    path.write_text(json.dumps(vehicle, indent=2) + '\n')


if __name__ == '__main__':
    main()
