"""Exterior paint in AC-130 model coordinates, continuous across UV islands."""
import numpy as np


def _line(distance, width=.65):
    return np.clip(1 - np.abs(distance) / width, 0, 1)


def _box(u, v, a, b, radius):
    du, dv = np.abs(u) - a + radius, np.abs(v) - b + radius
    return np.hypot(np.maximum(du, 0), np.maximum(dv, 0)) + np.minimum(np.maximum(du, dv), 0) - radius


def _joint(distance, along):
    # Recess, rubbed lip, then flush fasteners just inboard of the lip.
    dots = np.hypot(distance - 1.1, (along + 1.6) % 3.2 - 1.6)
    return -12 * _line(distance) + 4 * _line(distance - .6) + 13 * _line(dots, .55)


def _cover(value, u, v, a, b):
    d = _box(u, v, a, b, 1.4)
    value += 3 * np.clip(.5 - d, 0, 1) - 16 * _line(d) + 5 * _line(d + .62)
    screw = np.hypot(np.abs(u) - a + 1.2, np.abs(v) - b + 1.2)
    value += 15 * _line(screw, .65) - 4 * _line(d - 1.1, 1.8)


def _sample(text, u, v):
    # Bilinear reconstruction at glyph texel centres, with a transparent border.
    u = np.clip(u + .5, 0, text.shape[1] - 1.001)
    v = np.clip(v + .5, 0, text.shape[0] - 1.001)
    i, j = u.astype(int), v.astype(int)
    a, b = u - i, v - j
    return ((1 - b) * ((1 - a) * text[j, i] + a * text[j, i+1])
            + b * ((1 - a) * text[j+1, i] + a * text[j+1, i+1]))


def _markings(x, y, z, rgb, mask, active, labels):
    def stamp(region, coverage, colour):
        alpha = coverage[:, None]
        rgb[region] += (colour - rgb[region]) * alpha
        mask[region] = np.where(coverage > .04, 0, mask[region])

    # Integrate over the projected atlas pixel. Long cabin strips and small
    # triangular faces can have very different texel footprints.
    if np.max(np.abs(x)) <= 15 or y.min() > 52 or y.max() < 16 or z.max() < -132 or z.min() > 82:
        return
    dy, dz = np.gradient(y), np.gradient(z)
    for cz, cy, a, b, side in ((-123, 29.2, 6.1, 10.4, x < -23),
                               (71.8, 36.1, 7.5, 13, np.abs(x) > 28)):
        d = _box(z - cz, y - cy, a, b, 1.8)
        region = active & side & (np.abs(d) < 1.6)
        if not region.any():
            continue
        # Smooth the gold border and inset a dark rubber seal.
        width = np.clip(sum(np.abs(g[region]) for g in np.gradient(d)), .38, 1.2)
        def band(offset, radius):
            return np.clip(.5 + (radius - np.abs(d[region] - offset)) / width, 0, 1)
        stamp(region, band(-.65, .27) * .66, (34, 38, 41))
        stamp(region, band(0, .32), (177, 155, 95))

    for text, left, top, scale in labels:
        u, v = (z - left) / scale, (top - y) / scale
        h, w = text.shape
        region = active & (np.abs(x) > 15) & (u > -3) & (u < w+3) & (v > -3) & (v < h+3)
        if not region.any():
            continue
        glyph = np.pad(text, 1).astype(float) / 255
        ink = np.zeros(region.sum())
        for i in (-1/3, 0, 1/3):
            for j in (-1/3, 0, 1/3):
                s = u[region] + (i * dz[0][region] + j * dz[1][region]) / scale
                t = v[region] - (i * dy[0][region] + j * dy[1][region]) / scale
                ink += _sample(glyph, w - s if x.mean() > 0 else s, t)
        stamp(region, ink / 9, (37, 40, 43))


def apply(name, x, y, z, rgb, value, paintable, active, mask, labels):
    """Finish one exterior patch before the shared lens and border passes."""
    span = np.abs(x)
    hull = name in ('fuselage', 'cabin_port', 'cabin_starboard')
    # These complete, opaque skins inherit transparent black from the source
    # UVs. Use model-space paint across the whole face, including its padding.
    if name == 'nose_cap':
        grain = 1.1 * np.sin(.9 * x + .7 * y) * np.cos(1.2 * z)
        value = 52 + .28 * (y - 33) + grain - 6 * _line(z + 180.35, .7)
        rgb[:] = np.stack([value - 4, value, value + 5], axis=-1)
        return
    if name == 'nose_skin':
        paintable[:] = True
        grain = 1.2 * np.sin(.73 * x + .8 * y) * np.cos(z * 1.1)
        value = 87 + grain - 5 * np.clip((42-y)/24, 0, 1)
        value += _joint(z + 140 + .045 * (y - 42), y)
        _cover(value, z + 155, y - 37, 3.6, 3)
    elif name.startswith(('tailplane', 'fin', 'elevator_', 'rudder', 'tail_fairings', 'fuel_tank_')):
        paintable[:] = True
        value = 86 + 1.5 * np.cos(.19 * z + .13 * y) + 1.2 * np.sin(.27 * span + .16 * z)
        if name.startswith('fuel_tank_'):
            value -= 4 + 5 * np.clip((50 - y) / 12, 0, 1)
            for ring in (-24, -9, 29, 44):
                value += _joint(z - ring, y + span * .38)
            value -= 6 * _line(y - 49, .8)
            _cover(value, z - 9, y - 51, 5, 3)
        elif name.startswith(('fin', 'rudder')) or (name == 'tail_fairings' and y.mean() > 80):
            value += _joint((y - 86) % 23 - 11.5, z)
            value += _joint(z - 222 - .12 * np.maximum(0, y - 100), y)
            _cover(value, z - 206, y - 109, 5, 4)
        else:
            value += _joint((span + 4) % 27 - 13.5, z)
            value += _joint(z - 222, span)
            _cover(value, span - 50, z - 209, 6, 4)
    elif name.startswith('wing_'):
        chord = z + .03 * span
        value += _joint(chord - 8, span)
        value += 2.4 * np.sin(np.floor((span + 5) / 36) * 2.1) * _line(chord, 23)
        for station in (59, 110, 188, 246):
            _cover(value, span - station, chord - 2, 6, 3.5)
    elif name.startswith('nacelle_'):
        value += _joint(z + 29, y + .5 * span)
        value -= 7 * np.exp(-((y - 56) / 3)**2 - ((z - 15) / 10)**2)
    elif hull:
        side = np.abs(x) > 25
        # Follow the existing circumferential seams and drain below their lips.
        ring = (z + 12) % 29 - 14.5
        value += 4 * _line(ring - .68) - 3 * _line(ring, 2.4)
        value += 2.2 * np.sin(np.floor((z + 12) / 29 + .5) * 2.4)
        value -= 4 * _line(y - 28, 2.2) * side
        for station, height in ((-70, 57), (-18, 55), (43, 53), (105, 49)):
            if z.min() < station + 9 and z.max() > station - 9 and side.any():
                _cover(value, z - station, y - height, 6, 3.5)
                value -= 5 * _line(z - station - 4.8, 1.6) * _line(y - height + 4, 8)

    rgb[paintable] = np.stack([value - 5, value, value + 4], axis=-1)[paintable]
    mask[:] = paintable * 255
    if name.startswith(('fuselage', 'cabin_')):
        _markings(x, y, z, rgb, mask, active, labels)
