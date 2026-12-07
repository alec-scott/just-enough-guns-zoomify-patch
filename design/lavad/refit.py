"""Refit of Superb Warfare's LAV-AD (the USMC's air defence LAV: the Blazer turret with a GAU-12/U 25 mm Gatling and two
four-round Stinger pods) on the LAV-25's hull. The imported model's generator: rerun it after any change.

python -I design/superbwarfare-port/fetch_sbw.py <sbw_dir> lav_ad --pin 2026-11
python -I design/lavad/refit.py <sbw_dir> [--dry]

The hull, wheels, doors, lamps and amphibious gear are the LAV-25's (the same cubes in both SBW models): this script
takes the LAV-25 refit's names, scale (0.8), face cut, z-fighting fix, texture rebake and weathering
(design/lav25/refit.py) and adds the Blazer turret. Writes the GeckoLib geometry, two LODs and the texture into the mod,
design/lavad/rig.json, design/lavad/lavad.draft.json (OBB rows, wheel block, muzzles, the eight Stinger tubes, turret
numbers) and review renders. --dry writes only rig.json, the draft and the renders.

Taken out: the dog-tag locators, the Gatling's muzzle flash planes (jegn draws its own, guide section 6) and SBW's smoke
launcher boxes. The hull number "810" stays (a real-style stencil, as the LAV-25's "514").

Bones that move: `turret` (traverse), `barrel` (the elevating head: the gun and both pods on one cradle, as the real
Blazer), `gatling_barrels` (the five barrels spin about their axis while the gun runs).
"""
import collections
import copy
import importlib.util
import json
import math
import pathlib
import sys

import numpy as np

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
_spec = importlib.util.spec_from_file_location("lav25_refit", ROOT / "design/lav25/refit.py")
H = importlib.util.module_from_spec(_spec)  # the LAV-25 refit: the hull's names and the shared steps
_spec.loader.exec_module(H)
L, R, D = H.L, H.R, H.D

ID = "lavad"
SBW_ID = "lav_ad"
SCALE = H.SCALE
# The Blazer's limits: -8 to +60 (Army Technology; SBW's too). Hunnicutt gives +65, but at +65 the pods' rear ends go into
# the turret roof on this model (review-elevation renders); 60 is the other primary source's number.
ELEVATION = (-8.0, 60.0)

DROPPED = {"body_right_dogTag_10x10", "body_left_dogTag_8x8", "flare", "smoke_left", "smoke_right"}

NAMED = {k: v for k, v in H.NAMED.items() if k not in {
    "paota", "paota3", "paota2", "left", "right", "lanzi", "ct", "barrelRot", "bone18", "barrel2", "breaker", "bone72"}}
NAMED.update({
    "bone6": "turret_body", "bone7": "turret_shell",
    "bone8": "trunnion_right", "bone10": "trunnion_left", "bone38": "turret_side_right", "bone39": "turret_side_left",
    "barrel": "barrel", "rocket_left": "stinger_pod_left", "rocket_right": "stinger_pod_right",
    "bone9": "pod_arm_left", "bone11": "pod_arm_right",
    "gun": "gatling", "rot_barrel": "gatling_barrels", "tube": "gatling_tubes",
})
PODS = ("stinger_pod_left", "stinger_pod_right")
DETAIL = H.DETAIL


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
    geo = copy.deepcopy(raw)
    bones = L.bones_of(geo)
    by = {b["name"]: b for b in bones}
    gone = set()
    for name in DROPPED:
        if name in by:
            gone |= L.subtree(by, name)
    geo["minecraft:geometry"][0]["bones"] = [b for b in bones if b["name"] not in gone]
    return geo


def thin_cubes_out(quads, geo, names):
    """{names} less the bones' tall whip antennas, for the hitbox: the extent of the cubes that are not a whip (taller than
    8 px and under 1.5 px across). Returns (lo, hi) in file px."""
    by = {b["name"]: b for b in L.bones_of(geo)}
    keep = copy.deepcopy(geo)
    for b in L.bones_of(keep):
        if b["name"] in names:
            b["cubes"] = [c for c in b.get("cubes", []) if not (c["size"][1] > 8 and max(c["size"][0], c["size"][2]) < 1.5)]
    q, _ = L.posed_quads(keep)
    return L.extent(q, names)


def cull_cubes(geo, texture):
    """The LAV-25 refit's face cut (design/lav25/refit.py cull_cubes: the chassis at rest, rolled, steered and with the
    doors out; faces under MIN_PIXELS in their best view go), with the Blazer turret judged at rest and at both elevation
    limits, each with the Gatling's barrels turned through a fifth of a turn (they spin: a face hidden at one angle shows
    at another; five barrels repeat every 72 degrees)."""
    by = {b["name"]: b for b in L.bones_of(geo)}
    turret = L.subtree(by, "turret")
    doors = set().union(*(L.subtree(by, n) for n in ("rear_door_left", "rear_door_right")))
    kept = doors | set().union(*(L.subtree(by, n) for n in ("propeller_left", "propeller_right", "rudder_front_left",
                                                            "rudder_rear_left", "rudder_front_right", "rudder_rear_right")))
    chassis = set(by) - turret
    steer = lambda angle: {n: (0, angle, 0) for n in H.STEERED}
    roll = {n: (15, 0, 0) for n in H.WHEELS}
    shown = H.shown_faces(geo, texture, [(None, H.HULL_VIEWS), (roll, H.POSE_VIEWS), (steer(35), H.POSE_VIEWS),
                                         (steer(-35), H.POSE_VIEWS)], keep=chassis)
    for key, n in H.shown_faces(geo, texture, [(None, H.POSE_VIEWS)], keep=chassis - doors).items():
        shown[key] = max(shown.get(key, 0), n)
    judged = set(H.cube_names(by, chassis - kept))
    poses = []
    for e in (0.0, -ELEVATION[0], -ELEVATION[1]):
        for spin in (0, 24, 48):
            poses.append(({"barrel": (e, 0, 0), "gatling_barrels": (0, 0, spin)}, H.HULL_VIEWS if spin == 0 else H.POSE_VIEWS))
    for key, n in H.shown_faces(geo, texture, poses, keep=turret).items():
        shown[key] = max(shown.get(key, 0), n)
    judged |= set(H.cube_names(by, turret))
    out = copy.deepcopy(geo)
    removed, faces_removed = collections.Counter(), collections.Counter()
    for b in L.bones_of(out):
        kept_cubes = []
        for i, c in enumerate(b.get("cubes", [])):
            name = f"{b['name']}#{i}"
            if name not in judged or max(c["size"]) < 1.0 or b["name"] in KEEP_FACES:
                kept_cubes.append(c)
                continue
            for face in list(c["uv"]):
                threshold = H.WHEEL_MIN_PIXELS if b["name"] in H.WHEELS else (32 if b["name"] in turret else H.MIN_PIXELS)
                if shown.get((name, face), 0) < threshold:
                    del c["uv"][face]
                    faces_removed[b["name"]] += 1
            if c["uv"]:
                kept_cubes.append(c)
            else:
                removed[b["name"]] += 1
        b["cubes"] = kept_cubes
    return out, removed, faces_removed


KEEP_FACES = {"headlamp_left", "headlamp_right", "exhaust", "driver_camera"}


def draft_data(rig, obb, wheel_block):
    """lavad.json's first draft: the LAV-25's data (hull, engine, wheels, lights, swim) with the AD's crew of three, its
    turret and weapons. The build step copies it to data/jeg/vehicles/lavad.json and tunes it in play."""
    lav25 = json.loads((ROOT / "src/main/resources/data/jeg/vehicles/lav25.json").read_text(encoding="utf-8"))
    data = copy.deepcopy(lav25)
    seats = [s for s in data["seats"] if s["index"] <= 2]
    for s in seats[1:]:
        s["min_pitch"], s["max_pitch"] = -ELEVATION[1], -ELEVATION[0]  # view pitch: negative is up
    data["seats"] = seats
    data.pop("no_first_person_seats", None)
    gun, tubes = rig["gatling_muzzle_rest"], rig["stinger_tubes_rest"]
    first = tubes[0]
    data["weapons"] = [
        {"weapon": "jeg:vehicle_gau12_cannon", "ammo": "jeg:autocannon_shell", "energy_cost": 2, "guided": False, "seat": 1,
         "muzzle": {"x": gun[0], "y": gun[1], "z": gun[2]}},
        {"weapon": "jeg:vehicle_fim92_missile", "ammo": "jeg:medium_anti_air_missile", "energy_cost": 2, "guided": True, "seat": 1,
         "turret_mounted": True,
         "muzzle": {"x": first[0], "y": first[1], "z": first[2], "tubes": tubes}},
    ]
    t = data["turret"]
    t.update({"origin_x": rig["turret_origin"][0], "origin_y": rig["turret_origin"][1], "origin_z": rig["turret_origin"][2],
              "barrel_x": rig["barrel_offset_from_turret"][0], "barrel_y": rig["barrel_offset_from_turret"][1],
              "barrel_z": rig["barrel_offset_from_turret"][2], "render_pivot_y": round(rig["turret_origin"][1] - 0.17, 4),
              # 1 rad/s both ways (RESEARCH-GAPS.md 1): 57.3 degrees a second, 2.865 a tick.
              "traverse_rate": 2.865, "elevation_rate": 2.865})
    data.update({
        "entity_type": "jeg:lavad", "mass": 13.3, "obb": "OBB", "wheels": wheel_block,
        # 9.6-10.0 km/h afloat (RESEARCH.md): 2.7 blocks/s; the LAV-25's 0.1505 makes 10.4 km/h, so 0.1505 x 9.8 / 10.4.
        "amphibious": {"waterline": 1.45, "max_speed": 0.1418, "no_fire_slots": []},
        # The Stinger's seeker: the Igla's cone and reach (mi28.json), the warning sent to the target as the Igla's.
        "seek": {"range": 384.0, "angle": 20.0, "warns_target": True},
    })
    return data


def tube_grid(geo, pod):
    """The four tube mouths of a 2 x 2 simplified pod: the centres of the painted holes (2/8, 6/8) on its front box, file px."""
    bone = next(b for b in L.bones_of(geo) if b["name"] == pod)
    box = next(c for c in bone["cubes"] if max(c["size"]) > 20)
    lo = np.array(box["origin"], float)
    hi = lo + np.array(box["size"], float)
    xs = (lo[0] + (hi[0] - lo[0]) * 0.25, lo[0] + (hi[0] - lo[0]) * 0.75)
    ys = (lo[1] + (hi[1] - lo[1]) * 0.25, lo[1] + (hi[1] - lo[1]) * 0.75)
    return [[float(x), float(y), float(lo[2])] for y in (ys[1], ys[0]) for x in (xs[1], xs[0])]


def simplify_pods(geo, image):
    from PIL import Image, ImageDraw
    desc = geo["minecraft:geometry"][0]["description"]
    scale = image.width / desc["texture_width"]
    base = desc["texture_height"]
    enlarged = Image.new("RGBA", (image.width, image.height + round(32 * scale)))
    enlarged.paste(image, (0, 0))
    draw = ImageDraw.Draw(enlarged)
    def rect(box, color):
        draw.rectangle(tuple(round(v * scale) for v in box), fill=color)
    rect((0, base, 32, base + 8), (73, 80, 58, 255))
    rect((0, base + 9, 8, base + 17), (73, 80, 58, 255))
    for x in (2, 6):
        for y in (base + 11, base + 15):
            box = tuple(round(v * scale) for v in (x - 1.5, y - 1.5, x + 1.5, y + 1.5))
            draw.ellipse(box, fill=(37, 42, 32, 255), outline=(105, 111, 83, 255), width=max(1, round(scale / 2)))
    desc["texture_height"] = base + 32
    for bone in L.bones_of(geo):
        if bone["name"] not in PODS:
            continue
        long_cubes = [c for c in bone["cubes"] if max(c["size"]) > 20]
        temporary = copy.deepcopy(geo)
        for b in L.bones_of(temporary):
            b["cubes"] = long_cubes if b["name"] == bone["name"] else []
        quads, _ = L.posed_quads(temporary)
        lo, hi = L.extent(quads, {bone["name"]})
        bone["cubes"] = [c for c in bone["cubes"] if max(c["size"]) <= 20 and c["size"] != [1.6, 1.6, 0.08]]
        uv = {face: {"uv": [0, base], "uv_size": [32, 8]} for face in ("east", "west", "up", "down")}
        uv.update({face: {"uv": [0, base + 9], "uv_size": [8, 8]} for face in ("north", "south")})
        bone["cubes"].append({"origin": [float(v) for v in lo], "size": [float(v) for v in hi - lo], "uv": uv})
    return enlarged


def main():
    src = pathlib.Path(sys.argv[1])
    dry = "--dry" in sys.argv
    from PIL import Image
    texture = Image.open(src / f"textures/entity/{SBW_ID}.png").convert("RGBA")
    raw = L.load_json(src / f"geo/{SBW_ID}.geo.json")
    face = L.to_face_uv(raw)
    if not L.render_identical(raw, face, texture):
        raise SystemExit("per-face UV rewrite changed the rendering")
    found = len(L.coplanar_overlaps(face))
    flash = L.bone_pivot(face, "flare")
    stripped = strip(face)
    mapping = rename_map(stripped)
    named = L.rename_bones(stripped, mapping, f"geometry.jeg.{ID}")

    before = sum(len(b.get("cubes", [])) for b in L.bones_of(named))
    faces_before = sum(len(c["uv"]) for b in L.bones_of(named) for c in b.get("cubes", []))
    culled, removed, faces_removed = cull_cubes(named, texture)
    after = sum(len(b.get("cubes", [])) for b in L.bones_of(culled))
    faces_after = sum(len(c["uv"]) for b in L.bones_of(culled) for c in b.get("cubes", []))
    print(f"cubes {before} -> {after}; faces {faces_before} -> {faces_after}; cubes removed by bone: {dict(removed.most_common(12))}")
    print(f"faces removed by bone: {dict(faces_removed.most_common(16))}")
    views = [(35, 25), (0, 0), (90, 0), (180, 0), (270, 15), (0, 80), (145, 40), (215, 10)]
    diff = H.pixel_difference(named, culled, texture, views)
    print("pixels changed by the cut, per view:", [f"{d:.5f}" for d in diff])
    if max(diff) > 0.01:
        raise SystemExit("the cut changed the picture")
    geo = L.scale(culled, SCALE)
    geo = L.resolve_zfighting(geo)
    geo, baked, _ = L.rebake_imported(geo, texture, texels=2)
    detailed, _, _ = D.detail_image(geo, baked, DETAIL)

    by = {b["name"]: b for b in L.bones_of(geo)}
    quads, _ = L.posed_quads(geo, None, detailed)
    sub = lambda name: L.subtree(by, name) if name in by else set()
    wheel_set = set().union(*(sub(n) for n in H.WHEELS))

    wheels = {}
    for name in H.WHEELS:
        lo, hi = L.extent(quads, sub(name))
        wheels[name] = {"centre": H.to_data([(lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2]),
                        "radius_px": round(float(hi[1] - lo[1]) / 2, 3)}
    radius = round(float(np.mean([w["radius_px"] for w in wheels.values()])), 3)
    axle_z = [wheels[n]["centre"][2] for n in H.WHEELS_LEFT]
    pivot_z = round((axle_z[2] + axle_z[3]) / 2, 4)
    steer_wheelbase = {n: round(abs(wheels[n]["centre"][2] - pivot_z), 4) for n in H.STEERED}
    front = steer_wheelbase["wheel_front_left"]
    wheel_block = {"roll": [{"bones": H.WHEELS, "radius": radius}], "steer": H.STEERED, "wheelbase": front,
                   "steer_ratio": {n: round(w / front, 4) for n, w in steer_wheelbase.items()}}

    # Hitbox: the LAV-25's hull rows, then the turret house (whips left out), and the elevating head as two boxes: the
    # left pod over the gun, and the right pod on its arm (one box over both would fill the gap between them).
    hull_low = sub("hull_lower") - sub("hull_upper") - sub("turret") - wheel_set
    low_lo, low_hi = L.extent(quads, hull_low)
    up_lo, up_hi = L.extent(quads, sub("hull_upper") - sub("antenna_mast") - sub("headlamp_left") - sub("headlamp_right"))
    wl_lo, wl_hi = L.extent(quads, set().union(*(sub(n) for n in H.WHEELS_LEFT)))
    wr_lo, wr_hi = L.extent(quads, set().union(*(sub(n) for n in H.WHEELS_RIGHT)))
    low_lo = low_lo.copy()
    low_lo[1] = max(low_lo[1], 0.6 * float(wl_hi[1]))
    eng_lo = np.array([up_lo[0], up_lo[1], up_lo[2]])
    eng_hi = np.array([0.0, up_hi[1] - 6, up_lo[2] + (up_hi[2] - up_lo[2]) * 0.3])
    house_lo, house_hi = thin_cubes_out(quads, geo, sub("turret") - sub("barrel"))
    left_lo, left_hi = L.extent(quads, sub("stinger_pod_left") | sub("gatling") | sub("pod_arm_left"))
    right_lo, right_hi = L.extent(quads, sub("stinger_pod_right") | sub("pod_arm_right"))
    parts = [("body", "lower hull", low_lo, low_hi), ("body", "upper hull", up_lo, up_hi),
             ("main_engine", "engine, front right", eng_lo, eng_hi),
             ("wheel_left", "left wheels", wl_lo, wl_hi), ("wheel_right", "right wheels", wr_lo, wr_hi),
             ("turret", "turret", house_lo, house_hi),
             ("turret", "left pod and gun", left_lo, left_hi), ("turret", "right pod", right_lo, right_hi)]
    obb = L.obb_rows(parts)
    for row in obb:
        if row["covers"] == "turret":
            row["follows"] = "turret"
        elif "pod" in row["covers"]:
            row["follows"] = "barrel"

    turret_pivot = np.array(by["turret"]["pivot"], float)
    trunnion = np.array(L.bone_pivot(geo, "barrel"), float)
    # The Gatling's muzzle: the front of its barrels, on their axis (where SBW's flash plane sat, scaled).
    gun_lo, gun_hi = L.extent(quads, sub("gatling_barrels"))
    axis = [v * SCALE for v in flash]
    gun_muzzle = [axis[0], axis[1], gun_lo[2]]
    all_lo, all_hi = L.extent(quads)
    detailed = simplify_pods(geo, detailed)
    tubes = tube_grid(geo, "stinger_pod_left") + tube_grid(geo, "stinger_pod_right")
    rig = {
        "model": f"jeg:entity/vehicle/{ID}",
        "source": "Superb Warfare lav_ad, CrawKatt/SuperbWarfareReFabricated@c5189d1 (used with the SBW team's permission)",
        "units_per_block": 16, "front": "-Z in the model, +Z in vehicle data", "scale_from_source": SCALE,
        "elevation_degrees": list(ELEVATION),
        "turret_origin": H.to_data(turret_pivot), "trunnion": H.to_data(trunnion),
        "barrel_offset_from_turret": [round(a - b, 4) for a, b in zip(H.to_data(trunnion), H.to_data(turret_pivot))],
        "gatling_muzzle_rest": H.to_data(gun_muzzle), "gatling_axis_px": [round(float(v), 4) for v in L.bone_pivot(geo, "gatling_barrels")],
        "stinger_tubes_rest": [H.to_data(t) for t in tubes],
        "wheels": wheels, "wheel_block": wheel_block, "steer_pivot_z": pivot_z, "steer_wheelbase": steer_wheelbase,
        "rear_door_hinges": {"left": H.to_data(L.bone_pivot(geo, "rear_door_left")), "right": H.to_data(L.bone_pivot(geo, "rear_door_right"))},
        "model_bounds": H.data_bounds(all_lo, all_hi), "hull_bounds": H.data_bounds(low_lo, up_hi),
        "turret_bounds": H.data_bounds(house_lo, house_hi), "hitbox": obb,
        "cubes": {"source": before, "after_cut": after, "removed_by_bone": dict(removed), "faces_source": faces_before,
                  "faces_after_cut": faces_after},
        "texture_size": list(detailed.size),
        "coplanar_face_pairs": {"in_source": found, "after_refit": len(L.coplanar_overlaps(geo))},
        "bone_names": mapping,
    }
    L.write_json(HERE / "rig.json", rig)
    data = draft_data(rig, obb, wheel_block)
    text = json.dumps(data, indent=2)
    text = text.replace('"obb": "OBB"', '"obb": [\n' + ",\n".join(H.json_rows(obb)) + "\n  ]")
    (HERE / "lavad.draft.json").write_text(text + "\n", encoding="utf-8")
    for e in (0.0, 30.0, ELEVATION[1]):
        sheet, _ = R.contact_sheet(geo, detailed, f"LAV-AD refit (scale {SCALE}), head at {e:.0f} deg",
                                   "SBW lav_ad, design/lavad/refit.py", "barrel", {"barrel": (-e, 0, 0)})
        sheet.save(HERE / f"review-elevation-{int(e)}.png", optimize=True)
    print(json.dumps({k: rig[k] for k in ("turret_origin", "trunnion", "gatling_muzzle_rest", "stinger_tubes_rest", "wheel_block",
                                          "model_bounds", "hull_bounds", "turret_bounds", "cubes", "texture_size",
                                          "coplanar_face_pairs")}))
    for row in obb:
        print({k: (float(v) if not isinstance(v, str) else v) for k, v in row.items()})
    if dry:
        return
    assets = L.ASSETS
    L.write_json(assets / f"geckolib/models/entity/vehicle/{ID}.geo.json", geo)
    for level in (1, 2):
        L.write_json(assets / f"geckolib/models/entity/vehicle/lod/{ID}_lod{level}.geo.json",
                     H.make_lod(geo, level, f"geometry.jeg.{ID}_lod{level}"))
    detailed.save(assets / f"textures/entity/vehicle/{ID}.png", optimize=True)


if __name__ == "__main__":
    main()
