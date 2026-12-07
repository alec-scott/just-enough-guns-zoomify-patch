"""Refit of Superb Warfare's LAV-25 (the USMC's Light Armored Vehicle with the M242 25 mm) to the vehicle guide. The
imported model's generator: rerun it after any change. The LAV-AD (next step) shares this hull and takes it from here.

python -I design/superbwarfare-port/fetch_sbw.py <sbw_dir> lav_25 --pin 2026-11
python -I design/lav25/refit.py <sbw_dir> [--dry]

Writes the GeckoLib geometry, two LODs and the texture (rebaked per face and weathered) into the mod, design/lav25/rig.json,
design/lav25/lav25.draft.json (the vehicle data: OBB rows, wheel block, weapon muzzles, turret numbers; the build step
copies it to data/jeg/vehicles/lav25.json) and review renders. --dry writes only rig.json, the draft and the renders.

Scale 0.8, by length: SBW's hull is 7.99 blocks against the real 6.40 m; at 0.8 it is 6.39 x 2.51 (real 6.40 x 2.50),
the tyres 0.98 m (real 0.99), the turret ring 2.0 m up.

Taken out: the TOW box on the turret's right (the real LAV-25 carries no TOW; that is the LAV-AT), the dog-tag locators,
the muzzle flash planes (jegn draws its own, guide section 6) and SBW's smoke launcher boxes (the smoke system adds its
own); the winged emblem on the turret side is repainted plain.

Draw cost: cubes no player can see are cut (see cull_cubes): hidden by other cubes from every direction above the
horizon, in every pose of the turret, the gun and the wheels. The wheels keep every cube that shows as they roll.
"""
import collections
import copy
import json
import math
import pathlib
import sys

import numpy as np
from PIL import Image, ImageDraw

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE.parent / "superbwarfare-port"))
sys.path.insert(0, str(HERE.parent / "ground-vehicles"))
import refit_lib as L  # noqa: E402
import render_geo as R  # noqa: E402
import detail_texture as D  # noqa: E402

ID = "lav25"
SBW_ID = "lav_25"
SCALE = 0.8
ELEVATION = (-8.0, 60.0)  # the M242's limits, degrees (RESEARCH.md section 4)

# SBW's helpers and meme: the dog-tag locators, the muzzle flash planes, the TOW box, the smoke launcher boxes.
DROPPED = {"body_right_dogTag_10x10", "body_left_dogTag_8x8", "flare", "flare2", "smoke_left", "smoke_right", "bone13"}
# The winged emblem on the turret's side (texels of SBW's 512 px sheet), repainted as the plain paint around it.
EMBLEM = (286, 35, 299, 42)

NAMED = {
    "root": "root", "base": "hull_root", "Wheel": "running_gear",
    "low": "hull_lower", "up": "hull_upper", "dizuo": "turret_base",
    "light_left": "headlamp_left", "light_right": "headlamp_right",
    "paiqiguan": "exhaust", "line": "antenna_mast",
    "door_left": "rear_door_left", "door_right": "rear_door_right",
    "propeller_left": "propeller_left", "propeller_right": "propeller_right",
    "rudder_1_left": "rudder_front_left", "rudder_2_left": "rudder_rear_left",
    "rudder_1_right": "rudder_front_right", "rudder_2_right": "rudder_rear_right",
    "wheelL0Turn": "wheel_front_left", "wheelR0Turn": "wheel_front_right",
    "wheelL1Turn": "wheel_front2_left", "wheelR1Turn": "wheel_front2_right",
    "wheelL2": "wheel_rear2_left", "wheelR2": "wheel_rear2_right",
    "wheelL3": "wheel_rear_left", "wheelR3": "wheel_rear_right",
    "turret": "turret", "paota": "turret_body", "paota3": "turret_upper", "paota2": "turret_ring_pillar",
    "left": "turret_cheek_left", "right": "turret_cheek_right", "lanzi": "turret_front_deck", "ct": "turret_cupola",
    "barrel": "barrel", "barrelRot": "mantlet", "bone18": "mantlet_sight", "barrel2": "cannon_barrel",
    "breaker": "muzzle_brake", "bone72": "cannon_jacket",
    "driver_camera": "driver_camera", "driver_zoom_camera": "driver_zoom_camera",
}
WHEELS_LEFT = ["wheel_front_left", "wheel_front2_left", "wheel_rear2_left", "wheel_rear_left"]
WHEELS_RIGHT = [n.replace("_left", "_right") for n in WHEELS_LEFT]
WHEELS = WHEELS_LEFT + WHEELS_RIGHT
STEERED = ["wheel_front_left", "wheel_front2_left", "wheel_front_right", "wheel_front2_right"]
# DETAIL: the pickup's weathering (design/ground-vehicles/detail_texture.py), the paint a little lighter and the mud lower.
DETAIL = dict(upscale=2, mud_height=8.0, mud=0.4, wear=0.45, paint_lum=0.98, paint_sat=0.5, bolts=False,
              skip="glass|window|windscreen|lens|lamp|light|glow|flash|sight|periscope")


# ---------------------------------------------------------------- the model's names

def rename_map(geo):
    bones = L.bones_of(geo)
    mapping = {b["name"]: NAMED[b["name"]] for b in bones if b["name"] in NAMED}
    counters = collections.Counter()
    for b in bones:
        name = b["name"]
        if name in mapping:
            continue
        parent = mapping.get(b.get("parent"), b.get("parent"))
        counters[parent] += 1
        mapping[name] = f"{parent}_part_{counters[parent]}"
    return mapping


def strip(raw):
    """Drop the helpers, the TOW box and the smoke launchers (each with its subtree)."""
    geo = copy.deepcopy(raw)
    bones = L.bones_of(geo)
    by = {b["name"]: b for b in bones}
    gone = set()
    for name in DROPPED:
        if name in by:
            gone |= L.subtree(by, name)
    geo["minecraft:geometry"][0]["bones"] = [b for b in bones if b["name"] not in gone]
    return geo


def repaint_emblem(texture):
    """The winged emblem as plain paint: the median of the ring of texels around it."""
    tex = texture.copy()
    x0, y0, x1, y1 = EMBLEM
    px = np.asarray(tex)
    ring = np.concatenate([px[y0 - 2:y0, x0 - 2:x1 + 2].reshape(-1, 4), px[y1:y1 + 2, x0 - 2:x1 + 2].reshape(-1, 4),
                           px[y0:y1, x0 - 2:x0].reshape(-1, 4), px[y0:y1, x1:x1 + 2].reshape(-1, 4)])
    colour = tuple(int(v) for v in np.median(ring, axis=0))
    ImageDraw.Draw(tex).rectangle((x0, y0, x1 - 1, y1 - 1), fill=colour)
    return tex


# ---------------------------------------------------------------- cutting what no one sees

def split_cubes(geo, keep=None):
    """A copy of the geometry whose every cube sits in a bone of its own ("<bone>#<i>", same transform as the bone), so a
    render can say which cube it drew. {keep}: bone names to keep (the others are left out), or all."""
    out = copy.deepcopy(geo)
    bones = []
    for b in L.bones_of(out):
        if keep is not None and b["name"] not in keep:
            continue
        cubes = b.get("cubes", [])
        for i, c in enumerate(cubes):
            if "inflate" not in c and b.get("inflate"):
                c["inflate"] = b["inflate"]
            if "mirror" not in c and b.get("mirror"):
                c["mirror"] = b["mirror"]
        b["cubes"] = []
        bones.append(b)
        for i, c in enumerate(cubes):
            bones.append({"name": f"{b['name']}#{i}", "parent": b["name"], "pivot": b.get("pivot", [0, 0, 0]), "cubes": [c]})
    out["minecraft:geometry"][0]["bones"] = bones
    return out


def painted(quads, yaw, pitch, scale=4.0, translucent=frozenset()):
    """Which faces show in a view, as (bone, face): a depth-buffered drawing, biggest faces first so that where two faces
    lie in one plane the smaller one (a decal, a lamp lens) wins, as resolve_zfighting makes it. A quad whose texture has
    see-through texels (indices in {translucent}) hides nothing behind it; it shows if any of it is in front."""
    right, up, fwd = R.view_basis(yaw, pitch)
    pts = np.stack([q[2] for q in quads])  # (n, 4, 3)
    x, y, d = pts @ right, pts @ up, pts @ fwd
    x0, y0 = x.min(), y.max()
    px, py = (x - x0) * scale + 1.0, (y0 - y) * scale + 1.0
    w, h = int(px.max()) + 3, int(py.max()) + 3
    zbuf = np.full((h, w), np.inf)
    ids = np.full((h, w), -1, np.int32)
    seen = {}
    area = np.linalg.norm(np.cross(pts[:, 1] - pts[:, 0], pts[:, 3] - pts[:, 0]), axis=1)
    order = [i for i in np.argsort(-area) if i not in translucent] + [i for i in np.argsort(-area) if i in translucent]
    for i in order:
        for t in ((0, 1, 2), (0, 2, 3)):
            ax, ay, bx, by_, cx, cy = px[i, t[0]], py[i, t[0]], px[i, t[1]], py[i, t[1]], px[i, t[2]], py[i, t[2]]
            den = (by_ - cy) * (ax - cx) + (cx - bx) * (ay - cy)
            if abs(den) < 1e-9:
                continue
            xa, xb = int(max(0, math.floor(min(ax, bx, cx)))), int(min(w - 1, math.ceil(max(ax, bx, cx))))
            ya, yb = int(max(0, math.floor(min(ay, by_, cy)))), int(min(h - 1, math.ceil(max(ay, by_, cy))))
            if xb < xa or yb < ya:
                continue
            gx, gy = np.meshgrid(np.arange(xa, xb + 1) + 0.5, np.arange(ya, yb + 1) + 0.5)
            l1 = ((by_ - cy) * (gx - cx) + (cx - bx) * (gy - cy)) / den
            l2 = ((cy - ay) * (gx - cx) + (ax - cx) * (gy - cy)) / den
            l3 = 1.0 - l1 - l2
            inside = (l1 >= 0) & (l2 >= 0) & (l3 >= 0)
            if not inside.any():
                continue
            depth = l1 * d[i, t[0]] + l2 * d[i, t[1]] + l3 * d[i, t[2]]
            region = zbuf[ya:yb + 1, xa:xb + 1]
            take = inside & (depth < region + 0.02)
            if i in translucent:
                if take.any():
                    seen[int(i)] = max(seen.get(int(i), 0), int(take.sum()))
                continue
            region[take] = depth[take]
            ids[ya:yb + 1, xa:xb + 1][take] = i
    for i, n in zip(*np.unique(ids[ids >= 0], return_counts=True)):
        seen[int(i)] = max(seen.get(int(i), 0), int(n))
    return {(quads[i][0], quads[i][1]): n for i, n in seen.items()}


def see_through(quads, tex, tex_size):
    """Indices of the quads whose texture rectangle has a texel that is not opaque."""
    alpha = np.asarray(tex.convert("RGBA"))[..., 3]
    tw, th = tex_size
    kx, ky = tex.size[0] / tw, tex.size[1] / th
    out = set()
    for i, q in enumerate(quads):
        us, vs = q[3][:, 0], q[3][:, 1]
        x0, x1 = int(math.floor(us.min() * kx)), int(math.ceil(us.max() * kx))
        y0, y1 = int(math.floor(vs.min() * ky)), int(math.ceil(vs.max() * ky))
        x0, y0 = max(0, x0), max(0, y0)
        x1, y1 = min(alpha.shape[1], max(x1, x0 + 1)), min(alpha.shape[0], max(y1, y0 + 1))
        if (alpha[y0:y1, x0:x1] < 250).any():
            out.add(i)
    return out


def shown_faces(geo, texture, poses_views, keep=None, scale=4.0):
    """The faces ("<bone>#<i>", face) drawn in any of the (pose, views) pairs, a pose being {bone: rotation} and a view
    (yaw, pitch). {keep}: the bones to draw, or all."""
    split = split_cubes(geo, keep)
    shown = {}
    for pose, views in poses_views:
        quads, tex_size, _, _ = R.load_quads(split, pose)
        quads = R.visible(quads, texture, tex_size)
        translucent = see_through(quads, texture, tex_size)
        for yaw, pitch in views:
            for key, n in painted(quads, yaw, pitch, scale, translucent).items():
                shown[key] = max(shown.get(key, 0), n)
    return {key: n for key, n in shown.items() if "#" in key[0]}


# A face that shows fewer pixels than this in its best view (4 pixels to a model unit: 24 is a 1.5 unit square patch, under 1/8 of a
# block square, a 5 pixel patch on a screen at 10 blocks) is cut. The vehicle's recognisable small parts keep every face.
MIN_PIXELS = 24
WHEEL_MIN_PIXELS = 64  # a wheel is all small faces round a ring: the slivers of its rim and tread go, the tyre and the rim face stay
KEEP_FACES = {"muzzle_brake", "headlamp_left", "headlamp_right", "mantlet_sight", "exhaust", "driver_camera"}
# Positive pitch looks down. -6 is a little from below: a vehicle on a slope shows a sliver of its underside, no more.
HULL_VIEWS = [(yaw, pitch) for pitch in (-6, 0, 20, 45, 70) for yaw in range(0, 360, 20)] + [(0, 90)]
POSE_VIEWS = [(yaw, pitch) for pitch in (-6, 0, 25, 60) for yaw in range(0, 360, 30)] + [(0, 90)]


def cube_names(by, bones):
    return [f"{b}#{i}" for b in bones for i in range(len(by[b].get("cubes", [])))]


def cull_cubes(geo, texture):
    """Remove the faces, and then the cubes, that no view from just under the horizon upward shows. The chassis (hull and
    wheels together, so the hull hides what is behind it) is judged at rest, with the wheels rolled, with the front axles
    steered both ways, and with the doors left out (open they show the inside); the turret alone in rest and at both
    elevation limits. The doors, propellers and rudders are not judged (they show when open or afloat). A cube under
    one unit in size keeps its faces. A cube left with no face goes."""
    by = {b["name"]: b for b in L.bones_of(geo)}
    turret = L.subtree(by, "turret")
    doors = set().union(*(L.subtree(by, n) for n in ("rear_door_left", "rear_door_right")))
    kept = doors | set().union(*(L.subtree(by, n) for n in ("propeller_left", "propeller_right", "rudder_front_left",
                                                            "rudder_rear_left", "rudder_front_right", "rudder_rear_right")))
    chassis = set(by) - turret
    steer = lambda angle: {n: (0, angle, 0) for n in STEERED}
    roll = {n: (15, 0, 0) for n in WHEELS}
    shown = shown_faces(geo, texture, [(None, HULL_VIEWS), (roll, POSE_VIEWS), (steer(35), POSE_VIEWS), (steer(-35), POSE_VIEWS)],
                        keep=chassis)
    for key, n in shown_faces(geo, texture, [(None, POSE_VIEWS)], keep=chassis - doors).items():
        shown[key] = max(shown.get(key, 0), n)
    judged = set(cube_names(by, chassis - kept))
    elevations = [(None, HULL_VIEWS), ({"barrel": (-ELEVATION[0], 0, 0)}, HULL_VIEWS), ({"barrel": (-ELEVATION[1], 0, 0)}, HULL_VIEWS)]
    for key, n in shown_faces(geo, texture, elevations, keep=turret).items():
        shown[key] = max(shown.get(key, 0), n)
    print("faces by their best view (pixels at 4 per unit):", sorted(collections.Counter(min(n // 4 * 4, 40) for n in shown.values()).items()))
    judged |= set(cube_names(by, turret))
    out = copy.deepcopy(geo)
    removed = collections.Counter()
    faces_removed = collections.Counter()
    for b in L.bones_of(out):
        kept_cubes = []
        for i, c in enumerate(b.get("cubes", [])):
            name = f"{b['name']}#{i}"
            if name not in judged or max(c["size"]) < 1.0 or b["name"] in KEEP_FACES:
                kept_cubes.append(c)
                continue
            for face in list(c["uv"]):
                if shown.get((name, face), 0) < (WHEEL_MIN_PIXELS if b["name"] in WHEELS else MIN_PIXELS):
                    del c["uv"][face]
                    faces_removed[b["name"]] += 1
            if c["uv"]:
                kept_cubes.append(c)
            else:
                removed[b["name"]] += 1
        b["cubes"] = kept_cubes
    return out, removed, faces_removed


def pixel_difference(geo_a, geo_b, texture, views):
    """Per view, the fraction of pixels that differ between two geometries drawn as the game draws them."""
    out = []
    for yaw, pitch in views:
        imgs = []
        for geo in (geo_a, geo_b):
            q, ts, _, _ = R.load_quads(geo)
            imgs.append(np.asarray(R.render(R.visible(q, texture, ts), texture, ts, yaw, pitch)).astype(int))
        out.append(float((np.abs(imgs[0] - imgs[1]).sum(-1) > 12).mean()))
    return out


# ---------------------------------------------------------------- the rest of the refit

def make_lod(geo, level, identifier):
    """Thin fine fittings at distance; keep every bone so the driver still finds the articulated ones."""
    out = copy.deepcopy(geo)
    out["minecraft:geometry"][0]["description"]["identifier"] = identifier
    limit = 3.0 if level == 1 else 8.0  # units: 3 is 3/16 of a block, a speck past 32 blocks (the LAV-150's LODs are as thin)
    for b in L.bones_of(out):
        cubes = b.get("cubes", [])
        if b["name"].startswith("wheel_"):
            b["cubes"] = sorted(cubes, key=lambda c: -c["size"][0] * c["size"][1] * c["size"][2])[: (6 if level == 1 else 2)]
        else:
            b["cubes"] = [c for c in cubes if max(c["size"]) >= limit]
    return out


def to_data(point_px):
    return [round(float(point_px[0]) / 16, 4), round(float(point_px[1]) / 16, 4), round(-float(point_px[2]) / 16, 4) + 0.0]


def data_bounds(lo_px, hi_px):
    a, b = to_data(lo_px), to_data(hi_px)
    return [[min(x, y) for x, y in zip(a, b)], [max(x, y) for x, y in zip(a, b)]]


def json_rows(obb):
    rows = []
    for row in obb:
        keys = ["part", "x", "y", "z", "half_width", "half_height", "half_depth"] + (["follows"] if "follows" in row else [])
        rows.append("    {" + ", ".join(f'"{k}": {json.dumps(row[k] if isinstance(row[k], str) else float(row[k]))}' for k in keys) + "}")
    return rows


def front_centre(quads, names):
    lo, hi = L.extent(quads, names)
    return [(lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, lo[2]]


def draft_data(rig, obb, wheel_block):
    """The vehicle data (lav150.json's shape) with this model's numbers; seat positions and weights are first guesses for
    the sandbox to tune (design/lav25/BRIEF.md)."""
    lav150 = json.loads((ROOT / "src/main/resources/data/jeg/vehicles/lav150.json").read_text(encoding="utf-8"))
    zoom = {"use_simulated_third_person": True, "simulated_third_person_distance": 6.0, "simulated_third_person_height": 1.0}

    def dismount_seat(index, x, z):
        return {"index": index, "x": x, "y": 0.8, "z": z, "driver": False, "enclosed": True, "hide_passenger": True,
                "ban_hand": False, "zoom_camera": zoom}

    turret_y = rig["turret_origin"][1]
    seats = [
        {"index": 0, "x": 0.62, "y": 0.4, "z": 1.25, "driver": True, "enclosed": True, "hide_passenger": True, "ban_hand": True,
         "min_pitch": -15.0, "max_pitch": 32.5, "sensitivity_x": 0.55, "sensitivity_y": 0.73, "sensitivity_z": 1.0,
         "zoom_camera": {"x": 0.62, "y": 0.9, "z": 2.0, "use_fixed_camera_pos": True}},
        # Turret crew ride the turret (turret_riders): the gunner left, the commander right.
        {"index": 1, "x": 0.4, "y": round(turret_y - 0.95, 4), "z": rig["turret_origin"][2] - 0.1, "driver": False, "enclosed": True,
         "hide_passenger": True, "ban_hand": True, "min_pitch": -ELEVATION[1], "max_pitch": -ELEVATION[0],
         "sensitivity_x": 0.55, "sensitivity_y": 0.73, "sensitivity_z": 1.0},
        {"index": 2, "x": -0.4, "y": round(turret_y - 0.95, 4), "z": rig["turret_origin"][2] - 0.1, "driver": False, "enclosed": True,
         "hide_passenger": True, "ban_hand": False, "min_pitch": -ELEVATION[1], "max_pitch": -ELEVATION[0],
         "sensitivity_x": 0.55, "sensitivity_y": 0.73, "sensitivity_z": 1.0},
    ]
    # Six dismounts on inward-facing benches along the hull sides, the rear compartment, out the twin rear doors.
    for i, (x, z) in enumerate([(0.85, -0.5), (-0.85, -0.5), (0.85, -1.4), (-0.85, -1.4), (0.85, -2.3), (-0.85, -2.3)]):
        seats.append(dismount_seat(3 + i, x, z))
    muzzle, coax = rig["cannon_muzzle_rest"], rig["coax_muzzle_rest"]
    weapons = [
        {"weapon": "jeg:vehicle_25mm_cannon", "ammo": "jeg:autocannon_shell", "energy_cost": 3, "guided": False, "seat": 1,
         "muzzle": {"x": muzzle[0], "y": muzzle[1], "z": muzzle[2]}},
        {"weapon": "jeg:vehicle_25mm_cannon_he", "ammo": "jeg:autocannon_shell", "energy_cost": 3, "guided": False, "seat": 1,
         "muzzle": {"x": muzzle[0], "y": muzzle[1], "z": muzzle[2]}},
        {"weapon": "jeg:vehicle_m240_machine_gun", "ammo": "jeg:rifle_ammo", "energy_cost": 1, "guided": False, "seat": 1,
         "muzzle": {"x": coax[0], "y": coax[1], "z": coax[2]}},
    ]
    data = dict(lav150)
    data.update({
        "entity_type": "jeg:lav25", "mass": 12.9, "max_health": 300.0, "seats": seats,
        "no_first_person_seats": [3, 4, 5, 6, 7, 8], "turret_riders": [1, 2],
        # 10.4 km/h afloat (RESEARCH.md): 2.89 blocks/s = 0.1445 per tick.
        "amphibious": {"waterline": 1.45, "max_speed": 0.1505, "no_fire_slots": []},
        # Road top speed 100 km/h = 27.8 blocks/s = 1.39 per tick = 0.6 x max_forward_speed (guide section 4): 2.32.
        "engine": {"type": "wheel", "acceleration": 0.022, "max_forward_speed": 2.51, "max_reverse_speed": 0.75, "friction": 0.8,
                   "steering_speed": 0.31, "energy_cost_rate": 70},
        "obb": "OBB", "wheels": wheel_block, "weapons": weapons,
        "turret": {"seat": 1, "fallback_seat": 0, "render_pivot_y": round(turret_y - 0.17, 4), "origin_x": rig["turret_origin"][0],
                   "origin_y": rig["turret_origin"][1], "origin_z": rig["turret_origin"][2],
                   "barrel_x": rig["barrel_offset_from_turret"][0], "barrel_y": rig["barrel_offset_from_turret"][1],
                   "barrel_z": rig["barrel_offset_from_turret"][2], "guided_uses_turret": True,
                   "traverse_rate": 1.8, "elevation_rate": 1.25},
        "seek": {"range": 72.0, "angle": 10.0, "warns_target": True},
        "third_person_camera": {"x": 0.0, "y": 3.2, "z": -11.0},
        "dismount": {"x": 0.0, "y": 0.1, "z": -4.2},
    })
    return data


def main():
    src = pathlib.Path(sys.argv[1])
    dry = "--dry" in sys.argv
    texture = Image.open(src / f"textures/entity/{SBW_ID}.png").convert("RGBA")
    raw = L.load_json(src / f"geo/{SBW_ID}.geo.json")
    face = L.to_face_uv(raw)
    if not L.render_identical(raw, face, texture):
        raise SystemExit("per-face UV rewrite changed the rendering")
    found = len(L.coplanar_overlaps(face))
    # The helpers' rest-pose positions, read before they are stripped: the muzzle flash planes sit at the muzzles.
    flash = {name: L.bone_pivot(face, name) for name in ("flare", "flare2")}
    stripped = strip(face)
    named = L.rename_bones(stripped, rename_map(stripped), f"geometry.jeg.{ID}")
    painted_texture = repaint_emblem(texture)
    before = sum(len(b.get("cubes", [])) for b in L.bones_of(named))
    faces_before = sum(len(c["uv"]) for b in L.bones_of(named) for c in b.get("cubes", []))
    culled, removed, faces_removed = cull_cubes(named, painted_texture)
    after = sum(len(b.get("cubes", [])) for b in L.bones_of(culled))
    faces_after = sum(len(c["uv"]) for b in L.bones_of(culled) for c in b.get("cubes", []))
    print(f"cubes {before} -> {after}; faces {faces_before} -> {faces_after}; cubes removed by bone: {dict(removed.most_common(12))}")
    print(f"faces removed by bone: {dict(faces_removed.most_common(16))}")
    # What the cut changes in the picture (above the horizon): must be nothing.
    views = [(35, 25), (0, 0), (90, 0), (180, 0), (270, 15), (0, 80), (145, 40), (215, 10)]
    diff = pixel_difference(named, culled, painted_texture, views)
    print("pixels changed by the cut, per view:", [f"{d:.5f}" for d in diff])
    if max(diff) > 0.01:  # the cut's slivers: faces that show 24 pixels or fewer from their best side
        raise SystemExit("the cut changed the picture")
    geo = L.scale(culled, SCALE)
    geo = L.resolve_zfighting(geo)
    geo, baked, _ = L.rebake_imported(geo, painted_texture, texels=2)
    detailed, _, _ = D.detail_image(geo, baked, DETAIL)

    by = {b["name"]: b for b in L.bones_of(geo)}
    quads, _ = L.posed_quads(geo, None, detailed)
    sub = lambda name: L.subtree(by, name) if name in by else set()
    wheel_set = set().union(*(sub(n) for n in WHEELS))

    wheels = {}
    for name in WHEELS:
        lo, hi = L.extent(quads, sub(name))
        wheels[name] = {"centre": to_data([(lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2]),
                        "radius_px": round(float(hi[1] - lo[1]) / 2, 3)}
    radius = round(float(np.mean([w["radius_px"] for w in wheels.values()])), 3)
    axle_z = [wheels[n]["centre"][2] for n in WHEELS_LEFT]
    wheelbase = round(abs(axle_z[0] - axle_z[-1]), 4)
    # Ackermann: the turn centre lies on the line through the rear pair, midway between axles 3 and 4 (RESEARCH.md: the
    # front two axles steer). Each steered axle's wheelbase is its distance to that line; the second axle's angle is
    # smaller than the first's.
    pivot_z = round((axle_z[2] + axle_z[3]) / 2, 4)
    steer_wheelbase = {n: round(abs(wheels[n]["centre"][2] - pivot_z), 4) for n in STEERED}
    front = steer_wheelbase["wheel_front_left"]
    # The wheel driver turns the first axle by the hull's turn for this wheelbase and the second by Ackermann (WheelInfo.angleFor).
    wheel_block = {"roll": [{"bones": WHEELS, "radius": radius}], "steer": STEERED, "wheelbase": front,
                   "steer_ratio": {n: round(w / front, 4) for n, w in steer_wheelbase.items()}}

    # Hitbox: the hull (lower and upper), the engine up front on the right, each side's wheels, the turret and the gun.
    hull_low = sub("hull_lower") - sub("hull_upper") - sub("turret") - wheel_set
    low_lo, low_hi = L.extent(quads, hull_low)
    up_lo, up_hi = L.extent(quads, sub("hull_upper") - sub("antenna_mast") - sub("headlamp_left") - sub("headlamp_right"))
    wl_lo, wl_hi = L.extent(quads, set().union(*(sub(n) for n in WHEELS_LEFT)))
    wr_lo, wr_hi = L.extent(quads, set().union(*(sub(n) for n in WHEELS_RIGHT)))
    low_lo = low_lo.copy()
    low_lo[1] = max(low_lo[1], 0.6 * float(wl_hi[1]))  # the belly sits up between the axles
    eng_lo = np.array([up_lo[0], up_lo[1], up_lo[2]])
    eng_hi = np.array([0.0, up_hi[1] - 6, up_lo[2] + (up_hi[2] - up_lo[2]) * 0.3])
    house_lo, house_hi = L.extent(quads, sub("turret") - sub("barrel") - sub("antenna_mast"))
    gun_lo, gun_hi = L.extent(quads, sub("cannon_barrel"))
    gun_hi = gun_hi.copy()
    gun_hi[2] = min(gun_hi[2], house_lo[2])
    parts = [("body", "lower hull", low_lo, low_hi), ("body", "upper hull", up_lo, up_hi),
             ("main_engine", "engine, front right", eng_lo, eng_hi),
             ("wheel_left", "left wheels", wl_lo, wl_hi), ("wheel_right", "right wheels", wr_lo, wr_hi),
             ("turret", "turret", house_lo, house_hi), ("turret", "cannon, outside the turret", gun_lo, gun_hi)]
    obb = L.obb_rows(parts)
    for row in obb:
        if row["covers"] == "turret":
            row["follows"] = "turret"
        elif row["covers"].startswith("cannon"):
            row["follows"] = "barrel"

    turret_pivot = np.array(by["turret"]["pivot"], float)
    trunnion = np.array(L.bone_pivot(geo, "barrel"), float)
    # Muzzles: the barrel's end, and the coax where SBW's flash plane sat (scaled with the model).
    cannon_muzzle = front_centre(quads, sub("muzzle_brake") | sub("cannon_barrel"))
    coax_muzzle = [v * SCALE for v in flash["flare2"]]
    all_lo, all_hi = L.extent(quads)
    rig = {
        "model": f"jeg:entity/vehicle/{ID}",
        "source": "Superb Warfare lav_25, CrawKatt/SuperbWarfareReFabricated@c5189d1 (used with the SBW team's permission)",
        "units_per_block": 16, "front": "-Z in the model, +Z in vehicle data", "scale_from_source": SCALE,
        "elevation_degrees": list(ELEVATION),
        "turret_origin": to_data(turret_pivot), "trunnion": to_data(trunnion),
        "barrel_offset_from_turret": [round(a - b, 4) for a, b in zip(to_data(trunnion), to_data(turret_pivot))],
        "cannon_muzzle_rest": to_data(cannon_muzzle), "coax_muzzle_rest": to_data(coax_muzzle),
        "wheels": wheels, "wheel_block": wheel_block, "steer_pivot_z": pivot_z, "steer_wheelbase": steer_wheelbase,
        "rear_door_hinges": {"left": to_data(L.bone_pivot(geo, "rear_door_left")), "right": to_data(L.bone_pivot(geo, "rear_door_right"))},
        "model_bounds": data_bounds(all_lo, all_hi), "hull_bounds": data_bounds(low_lo, up_hi),
        "turret_bounds": data_bounds(house_lo, house_hi), "hitbox": obb,
        "cubes": {"source": before, "after_cut": after, "removed_by_bone": dict(removed), "faces_source": faces_before,
                  "faces_after_cut": faces_after},
        "texture_size": list(detailed.size),
        "coplanar_face_pairs": {"in_source": found, "after_refit": len(L.coplanar_overlaps(geo))},
    }
    L.write_json(HERE / "rig.json", rig)
    data = draft_data(rig, obb, wheel_block)
    text = json.dumps(data, indent=2)
    text = text.replace('"obb": "OBB"', '"obb": [\n' + ",\n".join(json_rows(obb)) + "\n  ]")
    (HERE / "lav25.draft.json").write_text(text + "\n", encoding="utf-8")
    for e in (0.0, 30.0):
        sheet, _ = R.contact_sheet(geo, detailed, f"LAV-25 refit (scale {SCALE}), gun at {e:.0f} deg",
                                   "SBW lav_25, design/lav25/refit.py", "barrel", {"barrel": (-e, 0, 0)})
        sheet.save(HERE / f"review-elevation-{int(e)}.png", optimize=True)
    print(json.dumps({k: rig[k] for k in ("turret_origin", "trunnion", "cannon_muzzle_rest", "coax_muzzle_rest", "wheel_block",
                                          "steer_pivot_z", "steer_wheelbase", "model_bounds", "hull_bounds", "cubes",
                                          "texture_size", "coplanar_face_pairs")}))
    for row in obb:
        print({k: (float(v) if not isinstance(v, str) else v) for k, v in row.items()})
    if dry:
        return
    assets = L.ASSETS
    L.write_json(assets / f"geckolib/models/entity/vehicle/{ID}.geo.json", geo)
    for level in (1, 2):
        L.write_json(assets / f"geckolib/models/entity/vehicle/lod/{ID}_lod{level}.geo.json",
                     make_lod(geo, level, f"geometry.jeg.{ID}_lod{level}"))
    detailed.save(assets / f"textures/entity/vehicle/{ID}.png", optimize=True)
    L.write_json(assets / f"geckolib/animations/entity/vehicle/{ID}.animation.json",
                 {"format_version": "1.8.0", "animations": {f"animation.{ID}.{clip}": {"loop": True, "bones": {}} for clip in ("idle", "rest")}})


if __name__ == "__main__":
    main()
