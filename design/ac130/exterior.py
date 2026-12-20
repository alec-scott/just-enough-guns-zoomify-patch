"""Continuous AC-130 skin and running gear in the refit's model coordinates."""
import numpy as np

import refit


def surface(name, points, outward, material=0):
    points = np.asarray(points, dtype=float)
    direction = np.cross(points[1] - points[0], points[2] - points[0])
    if not np.array_equal(points[2], points[3]):
        direction += np.cross(points[2] - points[0], points[3] - points[0])
    if np.dot(direction, outward) < 0:
        order = (0, 2, 1, 1) if np.array_equal(points[2], points[3]) else (0, 3, 2, 1)
        points = points[list(order)]
        direction = -direction
    direction /= np.linalg.norm(direction)
    uv = np.tile([730 + 6 * material, 18], (4, 1)) / 1024
    return name, points, np.tile(direction, (4, 1)), uv


NOSE_JOIN = -125.0


def nose_angle(point):
    return np.arctan2(point[0], point[1] - 43) % (2 * np.pi)


def trim_nose(faces):
    section = {}
    retained = []
    for face in faces:
        name, points, normals, uv = face
        if name == 'cockpit_glass':
            continue
        if name != 'fuselage' or points[:, 2].min() >= NOSE_JOIN:
            retained.append(face)
            continue
        if points[:, 2].max() < NOSE_JOIN:
            continue
        # Clip the two triangles as rendered so the replacement shares the
        # exact opening, including intersections on a quad's diagonal.
        vertices = np.column_stack((points, uv))
        for triangle in (vertices[[0, 1, 2]], vertices[[0, 2, 3]]):
            if np.array_equal(triangle[1], triangle[2]):
                continue
            clipped = []
            for a, b in zip(triangle, np.roll(triangle, -1, axis=0)):
                if a[2] >= NOSE_JOIN:
                    clipped.append(a)
                if (a[2] >= NOSE_JOIN) != (b[2] >= NOSE_JOIN):
                    edge = a + (b - a) * ((NOSE_JOIN - a[2]) / (b[2] - a[2]))
                    key = tuple(edge[:2].round(5))
                    edge[:3] = [*key, NOSE_JOIN]
                    section[key] = edge[:3]
                    clipped.append(edge)
            for i in range(1, len(clipped) - 1):
                quad = np.array([clipped[0], clipped[i], clipped[i + 1], clipped[i + 1]])
                a, b, c = quad[:3, :3]
                direction = np.cross(b - a, c - a)
                length = np.linalg.norm(direction)
                if length > 1e-6:
                    retained.append((name, quad[:, :3], np.tile(direction / length, (4, 1)), quad[:, 3:]))
    return retained, np.array(sorted(section.values(), key=nose_angle))


def mirrored_section(half):
    points = np.asarray(half, dtype=float)
    return np.concatenate((points, points[-2:0:-1] * [-1, 1, 1]))


def radome_section(z, y, width, height):
    angle = np.linspace(0, np.pi, 9)
    return mirrored_section(np.column_stack((
        width * np.sin(angle), y + height * np.cos(angle), np.full_like(angle, z))))


def inset_panel(points, width):
    return points + (points.mean(axis=0) - points) * width


def panel_border(points, opening, outward, name):
    for i in range(4):
        j = (i + 1) % 4
        yield surface(name, [points[i], points[j], opening[j], opening[i]], outward, 5)


def window_cell(points, outward, recess=None):
    frame = points if recess is None else recess
    if recess is not None:
        yield from panel_border(points, frame, outward, 'nose_skin')
    pane = inset_panel(frame, .085 if recess is None else .15)
    yield from panel_border(frame, pane, outward, 'deck_trim')
    yield surface('flightdeck_panes', pane, outward, 5)


def join_nose(crown, section):
    angles = [np.append([nose_angle(p) for p in ring], 2 * np.pi)
              for ring in (crown, section)]
    angles[1][-1] += angles[1][0]
    i, j = 0, 0
    while i < len(crown) or j < len(section):
        a = crown[i % len(crown)]
        b = section[j % len(section)]
        if j == len(section) or (i < len(crown) and angles[0][i + 1] <= angles[1][j + 1]):
            c = crown[(i + 1) % len(crown)]
            i += 1
        else:
            c = section[(j + 1) % len(section)]
            j += 1
        outward = (a + b + c) / 3 - [0, 43, NOSE_JOIN]
        outward[2] = 0
        yield surface('nose_skin', [a, b, c, c], outward, 5)


def nose_shell(section):
    cap = radome_section(-180, 33.5, 16, 15)
    sill = mirrored_section((
        (0, 53.8, -175), (10.5, 53.5, -172.5), (19.2, 52.5, -165),
        (25.8, 51.2, -155), (29.6, 50.5, -143), (30, 36, -150),
        (23, 24, -155), (13, 16, -155), (0, 14, -154)))
    brow = mirrored_section((
        (0, 64.5, -167), (10, 64.2, -165), (18, 63.3, -159),
        (24.6, 62, -152), (27.5, 60, -140), (32, 40, -140),
        (26, 25, -142), (14, 15, -141), (0, 13.8, -140)))
    crown = mirrored_section((
        (0, 72.3, -147), (10, 71.8, -147), (18, 68.5, -144),
        (26, 63.5, -139), (31, 57.8, -132), (34, 41, -132),
        (28.5, 22, -133), (14, 13.5, -133), (0, 12.8, -133)))
    rings = (radome_section(-194.8, 34.2, 5.8, 5.8),
             radome_section(-190.7, 34, 11, 10.5),
             radome_section(-185.5, 33.8, 14.4, 13.5),
             cap, cap * .38 + sill * .62, sill, brow, crown)
    tip = np.array([0, 34.2, -196.5])
    faces = []
    for i in range(len(cap)):
        a, b = rings[0][i], rings[0][(i + 1) % len(cap)]
        faces.append(surface('nose_cap', [tip, a, b, b], [0, 0, -1], 5))
    for band, (front, aft) in enumerate(zip(rings, rings[1:])):
        for i in range(len(cap)):
            j = (i + 1) % len(cap)
            panel = min(i, len(cap) - i - 1)
            points = np.array([front[i], front[j], aft[j], aft[i]])
            centre = points.mean(axis=0)
            outward = centre - [0, 35 if band < 4 else 42, centre[2]]
            if band == 5 and panel < 4:
                faces.extend(window_cell(points, outward))
            elif band == 4 and panel == 2:
                faces.extend(window_cell(points, outward, inset_panel(points, .22)))
            elif band == 6 and panel == 3:
                delta = aft[[i, j]] - front[[i, j]]
                lower = front[[i, j]] + delta * .10
                upper = front[[i, j]] + delta * .57
                lower += (lower.mean(axis=0) - lower) * .09
                upper += (upper.mean(axis=0) - upper) * .17
                faces.extend(window_cell(points, outward, np.vstack((lower, upper[::-1]))))
            else:
                name = 'nose_cap' if band < 3 else 'nose_skin'
                faces.append(surface(name, points, outward, 5))
    faces.extend(join_nose(crown, section))
    neighbours = {}
    for name, points, normals, _ in faces:
        if name.startswith('nose_'):
            for key in set(map(tuple, points)):
                neighbours.setdefault(key, []).append(normals[0])
    for name, points, normals, uv in faces:
        if name.startswith('nose_'):
            direction = normals[0]
            normals = np.array([np.sum([n for n in neighbours[tuple(p)] if n @ direction > .54], axis=0)
                                for p in points])
            normals /= np.linalg.norm(normals, axis=1)[:, None]
        yield name, points, normals, uv


def tube(name, rings, centre, axes, segments, materials):
    angles = np.arange(segments) * (2 * np.pi / segments)
    radial = np.zeros((segments, 3))
    radial[:, axes[0]], radial[:, axes[1]] = np.cos(angles), np.sin(angles)
    axis = 3 - sum(axes)
    points = []
    for offset, radius_a, radius_b in rings:
        ring = radial * np.array([radius_a if i == axes[0] else radius_b for i in range(3)])
        ring[:, axis] = offset
        points.append(ring + centre)
    for ring, (first, second) in enumerate(zip(points, points[1:])):
        for i in range(segments):
            j = (i + 1) % segments
            face = np.array([first[i], first[j], second[j], second[i]])
            outward = radial[i] + radial[j]
            delta = rings[ring + 1][0] - rings[ring][0]
            if delta == 0:
                # The first and last bands are caps, facing away from the body.
                outward[axis] = -1 if ring < len(materials) / 2 else 1
                outward[list(axes)] = 0
            if rings[ring][1] == 0:
                face = face[[0, 2, 3, 3]]
            elif rings[ring + 1][1] == 0:
                face = face[[0, 1, 2, 2]]
            name, face, normals, uv = surface(name, face, outward, materials[ring])
            if delta != 0:
                for corner, point in enumerate(face):
                    direction = point - centre
                    direction[axis] = 0
                    length = np.linalg.norm(direction)
                    if length:
                        radial_scale = np.linalg.norm(normals[corner, list(axes)])
                        normals[corner, list(axes)] = direction[list(axes)] / length * radial_scale
            yield name, face, normals, uv


def nacelles(bones, segments):
    for hub in bones:
        name = hub["name"]
        if not name.startswith("propeller_") or "_detail_" in name:
            continue
        x, y, z = np.array(hub["pivot"]) * refit.MIRROR_X
        bone = "nacelle_" + name.removeprefix("propeller_")
        centre = np.array([x, y, z])
        # The shaft begins inside the spinner and the aft fairing buries into the wing.
        rings = ((-1, 0, 0), (-1, 4.65, 4.65), (3, 5.1, 5.1),
                 (7, 9, 9.4), (18, 10, 12.2), (43, 9.4, 10.4),
                 (65, 5.8, 6.3), (78, 0, 0))
        yield from tube(bone, rings, centre, (0, 1), segments, (5, 7, 5, 5, 5, 5, 5))


def wings():
    # Span, leading edge, upper shoulder, hinge line, lower skin.
    stations = (
        (24, -26.5, 76, 49.5, 61), (94, -26.2, 78.1, 49.5, 62.5),
        (101, -25.8, 78.1, 22, 63), (177, -23.8, 78.7, 21, 66),
        (216, -22.8, 79.2, 19, 68), (226, -22.3, 79.2, 15, 68.8),
        (274, -20.9, 79.8, 12, 71.6), (318, -19.5, 80.4, 10, 74.7),
        (324, -18.2, 78.5, 5.4, 75.3),
    )
    for side, name in ((-1, "wing_left"), (1, "wing_right")):
        rings = []
        for span, front, top, back, bottom in stations:
            depth = back - front
            rings.append(np.array([
                (span * side, top - (top - bottom) * .45, front),
                (span * side, top - (top - bottom) * .19, front + depth * .06),
                (span * side, top, front + depth * .28),
                (span * side, top - (top - bottom) * .19, front + depth * .72),
                (span * side, top - (top - bottom) * .44, back),
                (span * side, top - (top - bottom) * .67, back),
                (span * side, bottom + (top - bottom) * .08, front + depth * .58),
                (span * side, bottom, front + depth * .25),
            ]))
        for first, second in zip(rings, rings[1:]):
            centre = (first.mean(0) + second.mean(0)) * .5
            for i, j in zip(range(8), (1, 2, 3, 4, 5, 6, 7, 0)):
                face = np.array([first[i], second[i], second[j], first[j]])
                yield surface(name, face, face.mean(0) - centre, 5)
        for ring, direction in ((rings[0], -side), (rings[-1], side)):
            for i in range(1, 7):
                yield surface(name, ring[[0, i, i + 1, i + 1]], [direction, 0, 0], 5)


def tail_fairings():
    # Inset skins behind the fixed tail pieces. Stop forward of the control hinges.
    fin = np.array([(86, 159), (128, 194), (181, 224), (181, 234), (88, 226)], float)
    for side in (-1, 1):
        skin = np.column_stack((np.full(len(fin), side * 1.3), fin))
        for i in range(1, len(skin) - 1):
            yield surface("tail_fairings", skin[[0, i, i + 1, i + 1]], [side, 0, 0], 5)
        for y, outward in ((69, -1), (73.4, 1)):
            root = np.array([(0, y, 173), (17 * side, y, 180), (25 * side, y, 204),
                             (25 * side, y, 222), (0, y, 222)])
            for i in range(1, len(root) - 1):
                yield surface("tail_fairings", root[[0, i, i + 1, i + 1]], [0, outward, 0], 5)


def belly():
    # The lofted nose provides its own backing, including at the coarse LODs.
    stations = ((-125, 32, 14.5, 71),
                (-117, 33, 14, 72), (-96, 34, 13, 72), (72, 34, 13, 72),
                (100, 32, 20, 72), (120, 31, 27, 72), (144, 29, 37, 73),
                (166, 27, 45, 76), (190, 24, 55, 77), (210, 21, 62, 76),
                (230, 14, 66, 73), (246, 8, 68, 70), (251, 2, 68.5, 69.5))
    rings = []
    angles = np.arange(16) * np.pi / 8
    for z, width, bottom, roof in stations:
        height = (roof - bottom) / 2
        rings.append(np.column_stack((width * np.cos(angles), bottom + height + height * np.sin(angles),
                                      np.full(16, z))))
    for first, second in zip(rings, rings[1:]):
        centre = (first.mean(0) + second.mean(0)) * .5
        for i in range(16):
            j = (i + 1) % 16
            face = np.array([first[i], second[i], second[j], first[j]])
            yield surface("belly_skin", face, face.mean(0) - centre, 5)
    for ring, direction in ((rings[0], -1), (rings[-1], 1)):
        for i in range(1, 15):
            yield surface("belly_skin", ring[[0, i, i + 1, i + 1]], [0, 0, direction], 5)


TYRE_PROFILES = {
    24: (0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
    12: (0, 2, 4, 5, 7, 9),
    6: (0, 2, 4, 5, 7, 9),
}


def tyre(name, axle, width, radius, segments):
    # Both sides have a dished hub, raised rim and moulded shoulder.
    rings = (
        (-width * .40, 0), (-width * .40, radius * .35),
        (-width * .50, radius * .48), (-width * .50, radius * .80),
        (-width * .31, radius), (width * .31, radius), (width * .50, radius * .80),
        (width * .50, radius * .48), (width * .40, radius * .35), (width * .40, 0),
    )
    profile = TYRE_PROFILES[segments]
    materials = (7, 7, 6, 5, 5, 5, 6, 7, 7)
    bands = wheel_bands(segments)
    yield from tube(name, [(rings[i][0], rings[i][1], rings[i][1]) for i in profile],
                    axle, (1, 2), segments, [materials[i] for i in bands])


def wheel_bands(segments):
    profile = TYRE_PROFILES[segments]
    bands = [(first + last - 1) // 2 for first, last in zip(profile, profile[1:])]
    # The end faces sample the original hub caps, whose UVs match the collapsed centres.
    bands[0], bands[-1] = 0, len(TYRE_PROFILES[24]) - 2
    return bands


def wheel_atlas(coarse, detailed, segments):
    full_bands = len(TYRE_PROFILES[24]) - 1
    indices = [start + band * 24 + sector * 24 // segments
               for start in range(0, len(detailed), full_bands * 24)
               for band in wheel_bands(segments) for sector in range(segments)]
    for (name, points, normals, _), index in zip(coarse, indices, strict=True):
        detailed_name, _, _, uv = detailed[index]
        assert name == detailed_name
        if np.array_equal(points[2], points[3]) and not np.array_equal(uv[2], uv[3]):
            uv = uv[[0, 1, 2, 2]]
        yield name, points, normals, uv


def wheels(bones, segments):
    for station in ("nose", "left_front", "left_rear", "right_front", "right_rear"):
        name = "tire_" + station
        if station == "nose":
            parent, pivot = "gear_nose", [0, 7.13392, -148.60508]
            centres, width = (-6.67, 6.67), 6.74
        else:
            parent = "gear_main"
            pivot = next(b["pivot"] for b in bones if b["name"] == "wheel_" + station)
            centres, width = (-pivot[0],), 6.74
        if not any(b["name"] == name for b in bones):
            bones.append(dict(name=name, parent=parent, pivot=pivot))
        for x in centres:
            yield from tyre(name, (x, pivot[1], pivot[2]), width, 7.2, segments)


def reuse_atlas(coarse, detailed, segments, original_segments):
    indices = [start + sector * original_segments // segments
               for start in range(0, len(detailed), original_segments) for sector in range(segments)]
    for (name, points, normals, _), index in zip(coarse, indices, strict=True):
        detailed_name, _, _, uv = detailed[index]
        assert name == detailed_name
        yield name, points, normals, uv
