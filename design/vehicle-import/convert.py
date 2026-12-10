#!/usr/bin/env python3
"""
Bulk import of AshVehicle and Superb Warfare vehicles into JEGN (design/vehicle-import/README.md).

    python3 design/vehicle-import/convert.py --ash <AshVehicle-neoforge>/src/main/resources --sbw <sbw dir>

--sbw is a folder holding geo/, textures/entity/ and sbw/vehicles/ as fetched by
design/superbwarfare-port/fetch_sbw.py --pin 2026-11. Reads vehicles.json beside this script and writes, for each
vehicle: its model, texture (and glow), data/jeg/vehicles/<id>.json (stats from a jeg template vehicle, seats, boxes,
turret and weapons from the source), its assembly recipe, the lang entries, the Carry On blacklist entries and the
generated ImportedVehicles.java registry. Rerunning overwrites everything it wrote before; nothing else is touched.
"""
import argparse
import json
import math
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
RES = REPO / "src/main/resources"
DATA = RES / "data/jeg"
ASSETS = RES / "assets/jeg"
JAVA = REPO / "src/main/java/ttv/migami/jeg/vehicle/imported/ImportedVehicles.java"
MAX_TEXTURE = 2048

# ---- Stats per kind --------------------------------------------------------------------------------------------

# [max_forward_speed, stall_speed, rotate_speed, max_dive_speed, acceleration]
JET_SPEEDS = {
    "fighter": [3.6, 1.2, 1.45, 4.2, 0.016],
    "attack": [3.0, 1.0, 1.25, 3.6, 0.013],
    "bomber": [2.9, 1.15, 1.35, 3.4, 0.009],
    "transport": [2.4, 0.9, 1.1, 3.0, 0.010],
    "drone": [2.0, 0.7, 0.9, 2.6, 0.016],
    "warbird": [2.6, 0.85, 1.05, 3.2, 0.020],
}
# SBW health to jeg health, by kind (the mi28 is 110 against SBW's 350-ish attack helicopters).
HEALTH_SCALE = {"heli": 0.32, "jet": 0.7, "prop": 0.7, "tank": 1.2, "apc": 1.0, "wheel": 1.0, "boat": 1.0,
                "gun": 0.5, "airship": 1.0}
# Entity box width caps: a jet's box is its fuselage, never its wingspan.
WIDTH_CAP = {"heli": 3.0, "jet": 3.2, "prop": 3.0, "tank": 3.8, "apc": 3.5, "wheel": 3.0, "boat": 4.0, "gun": 7.2,
             "airship": 3.5}
MASS = {"wheelchair": 0.3, "tiny_speedboat": 0.8, "rubber_boat": 1.0, "zumwalt": 60.0, "air_sheep": 0.3,
        "happy_ghast": 4.0, "rah66": 1.4, "uh60": 7.0, "mh60m": 7.0, "v22": 15.0, "ah64": 8.0, "ka52": 8.6}
SPEED_OVERRIDE = {"wheelchair": 0.45, "tiny_speedboat": 0.7, "rubber_boat": 0.75, "zumwalt": 0.6,
                  "air_sheep": 0.3, "happy_ghast": 0.32, "annihilator": 0.0}
RECIPES = {
    "heli": [("minecraft:iron_ingot", 40), ("minecraft:copper_ingot", 24), ("minecraft:redstone", 16), ("minecraft:feather", 16)],
    "jet": [("minecraft:iron_ingot", 64), ("minecraft:iron_block", 4), ("minecraft:copper_ingot", 24), ("minecraft:redstone", 24), ("minecraft:feather", 24)],
    "prop": [("minecraft:iron_ingot", 40), ("minecraft:copper_ingot", 16), ("minecraft:redstone", 12), ("minecraft:feather", 16)],
    "tank": [("minecraft:iron_ingot", 64), ("minecraft:iron_block", 8), ("minecraft:copper_ingot", 24), ("minecraft:redstone", 20)],
    "apc": [("minecraft:iron_ingot", 64), ("minecraft:iron_block", 4), ("minecraft:copper_ingot", 20), ("minecraft:redstone", 16)],
    "wheel": [("minecraft:iron_ingot", 48), ("minecraft:copper_ingot", 16), ("minecraft:redstone", 12)],
    "boat": [("minecraft:iron_ingot", 24), ("minecraft:oak_planks", 16), ("minecraft:redstone", 8)],
    "gun": [("minecraft:iron_ingot", 64), ("minecraft:iron_block", 12), ("minecraft:redstone", 32), ("minecraft:diamond", 4)],
    "airship": [("minecraft:white_wool", 32), ("minecraft:string", 16), ("minecraft:redstone", 8)],
}
SMALL_RECIPES = {"wheelchair": [("minecraft:iron_ingot", 6), ("minecraft:leather", 2)],
                 "rubber_boat": [("minecraft:leather", 12), ("minecraft:redstone", 4)],
                 "tiny_speedboat": [("minecraft:oak_planks", 12), ("minecraft:iron_ingot", 6), ("minecraft:redstone", 4)],
                 "zumwalt": [("minecraft:iron_block", 48), ("minecraft:redstone_block", 8), ("minecraft:diamond", 4)],
                 "air_sheep": [("minecraft:white_wool", 16), ("minecraft:string", 8), ("minecraft:feather", 8)]}
# The template keys that only make sense for the template's own model or crew.
DROP_KEYS = {"tracks", "wheels", "no_first_person_seats", "standing_seats", "grip_seats", "floor_seats",
             "turret_riders", "obb_deployed", "amphibious"}

TANK_SHELLS = [("vehicle_yx100_he", "shell_5in_he"), ("vehicle_yx100_ap", "shell_5in_ap"),
               ("vehicle_yx100_cm", "shell_5in_cm"), ("vehicle_yx100_gs", "shell_5in_gs")]
ARTILLERY_SHELLS = [("vehicle_plz05_he", "shell_5in_he"), ("vehicle_plz05_ap", "shell_5in_ap"),
                    ("vehicle_plz05_cm", "shell_5in_cm"), ("vehicle_plz05_gs", "shell_5in_gs")]
AA_VEHICLES = {"gepard", "lav_ad", "pantsir"}
BOMBS = ("mk_82", "sc_250", "sc_50", "cbu87", "nuke", "gbu", "bomb", "swarm_drone", "mortar_shell")

dropped = {}  # id -> [weapon names dropped]


def r(v, n=4):
    return round(float(v), n)


def vec(v, default=(0.0, 0.0, 0.0)):
    if v is None:
        return list(default)
    return [float(x) for x in v]


def add(*vs):
    return [sum(c) for c in zip(*vs)]


class Frames:
    """SBW's frames, as points with the turret at rest: Vehicle, Turret, Barrel, WeaponStation(Barrel)."""

    def __init__(self, src):
        self.turret = vec(src.get("TurretPos"))
        self.barrel = add(self.turret, vec(src.get("BarrelPos")))
        self.station = add(self.turret, vec(src.get("PassengerWeaponStationPos")))
        self.station_barrel = add(self.station, vec(src.get("PassengerWeaponStationBarrelPos")))

    def origin(self, transform):
        return {"Turret": self.turret, "Barrel": self.barrel, "WeaponStation": self.station,
                "WeaponStationBarrel": self.station_barrel}.get(transform or "Vehicle", [0.0, 0.0, 0.0])

    def absolute(self, p, transform):
        return add(self.origin(transform), vec(p))


def rotated_half_extents(size, angles):
    """The axis-aligned half extents of a box of half extents `size` turned by `angles` (degrees, X then Y then Z)."""
    if not angles or not any(angles):
        return size
    ax, ay, az = (math.radians(a) for a in angles)
    cx, sx, cy, sy, cz, sz = math.cos(ax), math.sin(ax), math.cos(ay), math.sin(ay), math.cos(az), math.sin(az)
    rx = [[1, 0, 0], [0, cx, -sx], [0, sx, cx]]
    ry = [[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]]
    rz = [[cz, -sz, 0], [sz, cz, 0], [0, 0, 1]]

    def mul(a, b):
        return [[sum(a[i][k] * b[k][j] for k in range(3)) for j in range(3)] for i in range(3)]

    m = mul(rz, mul(ry, rx))
    return [sum(abs(m[i][j]) * size[j] for j in range(3)) for i in range(3)]


PARTS = {"body": "body", "turret": "turret", "wheelleft": "wheel_left", "wheelright": "wheel_right",
         "leftwheel": "wheel_left", "rightwheel": "wheel_right", "mainengine": "main_engine",
         "subengine": "sub_engine", "engine": "main_engine", "mainrotor": "main_engine", "tailrotor": "sub_engine"}


def convert_obb(src, frames):
    boxes = []
    for box in src.get("OBB", []):
        transform = box.get("Transform", "Vehicle")
        centre = frames.absolute(box.get("Position", [0, 0, 0]), transform)
        half = rotated_half_extents(vec(box.get("Size", [0.5, 0.5, 0.5])), box.get("RotationAngles"))
        part = PARTS.get(str(box.get("Part", "body")).replace("_", "").lower(), "body")
        follows = box.get("Rotation", transform if transform in ("Turret", "Barrel") else None)
        if follows in ("Turret", "Barrel") and part == "body":
            part = "turret"
        out = {"part": part, "x": r(centre[0]), "y": r(centre[1]), "z": r(centre[2]),
               "half_width": r(max(half[0], 0.03)), "half_height": r(max(half[1], 0.03)),
               "half_depth": r(max(half[2], 0.03))}
        if follows in ("Turret", "Barrel"):
            out["follows"] = follows.lower()
        boxes.append(out)
    return boxes


def seats_of(src):
    seats = src.get("Seats", [])
    return [seats] if isinstance(seats, dict) else list(seats)


def convert_seats(src, frames, kind):
    out = []
    has_turret = "TurretPos" in src
    for i, seat in enumerate(seats_of(src)):
        p = frames.absolute(seat.get("Position", [0, 0.5, 0]), seat.get("Transform"))
        s = {"index": i, "x": r(p[0]), "y": r(p[1]), "z": r(p[2]), "driver": i == 0,
             "enclosed": bool(seat.get("IsEnclosed", kind in ("tank", "jet") and i == 0))}
        if seat.get("HidePassenger"):
            s["hide_passenger"] = True
        if seat.get("BanHand") or i == 0:
            s["ban_hand"] = True
        for key, name in (("MinPitch", "min_pitch"), ("MaxPitch", "max_pitch"), ("MinYaw", "min_yaw"), ("MaxYaw", "max_yaw")):
            if key in seat:
                s[name] = float(seat[key])
        if "Sensitivity" in seat:
            sens = vec(seat["Sensitivity"])
            s["sensitivity_x"], s["sensitivity_y"], s["sensitivity_z"] = (r(v, 3) for v in sens[:3])
        cam = seat.get("CameraPos")
        if isinstance(cam, dict) and "Position" in cam:
            transform = cam.get("Transform", "Vehicle")
            if transform == "Vehicle" or not has_turret:
                c = frames.absolute(cam["Position"], transform)
                zc = {"x": r(c[0]), "y": r(c[1]), "z": r(c[2])}
            else:
                # jeg's turret and barrel cameras are given from those frames' origins.
                base = {"Turret": "turret", "Barrel": "barrel", "WeaponStation": "turret", "WeaponStationBarrel": "turret"}[transform]
                c = vec(cam["Position"])
                if transform.startswith("WeaponStation"):
                    c = add(c, [a - b for a, b in zip(frames.origin(transform), frames.turret)])
                zc = {"x": r(c[0]), "y": r(c[1]), "z": r(c[2]), "transform": base}
            zc["use_fixed_camera_pos"] = bool(cam.get("UseFixedCameraPos", True))
            if cam.get("UseAircraftCamera") and "AircraftCameraPos" in cam:
                a = vec(cam["AircraftCameraPos"])
                zc.update({"use_aircraft_camera": True, "aircraft_x": r(a[0]), "aircraft_y": r(a[1]), "aircraft_z": r(a[2])})
            s["zoom_camera"] = zc
        dm = seat.get("DismountInfo")
        if isinstance(dm, dict) and "Position" in dm:
            d = frames.absolute(dm["Position"], dm.get("Transform"))
            s["dismount"] = {"x": r(d[0]), "y": r(d[1]), "z": r(d[2])}
        out.append(s)
    if not out:
        out.append({"index": 0, "x": 0.0, "y": 0.6, "z": 0.0, "driver": True, "enclosed": False, "ban_hand": True})
    return out


def resolve_weapon(weapons, name):
    w = weapons.get(name)
    if not isinstance(w, dict):
        return {}
    template = w.get("Template")
    if isinstance(template, str) and template in weapons and template != name:
        merged = dict(resolve_weapon(weapons, template))
        merged.update(w)
        return merged
    return w


def classify(name, w, v):
    """The jeg weapon and ammo a source weapon maps to, or None to drop it."""
    kind, vid = v["kind"], v["id"]
    proj = str(w.get("Projectile") or "").lower()
    template = str(w.get("Template") or "").lower()
    key = name.lower()
    text = " ".join([proj, template, key])
    if key.startswith("@") or key == "closebay" or any(b in text for b in BOMBS):
        return None
    if proj == "@ray" or "laser" in key:
        return None  # the annihilator's beam is a shell gun instead (gun: artillery)
    if "cannon_shell" in proj and "small" not in proj:
        return "shell"
    if "small_cannon_shell" in proj or key in ("cannon", "cannon20mm", "gau8", "m61", "bofors", "m102"):
        if key == "m102":
            return None
        if key == "bofors":
            return ("vehicle_30mm_cannon_he", "autocannon_shell")
        if vid == "ac130":
            return ("vehicle_20mm_cannon", "small_shell")
        if kind in ("jet", "prop"):
            # The A-10's GAU-8 for the attack jets; the fighters' 20 mm rotary cannon.
            return ("vehicle_gau8_cannon", "rifle_ammo") if v.get("speed") == "attack" else ("vehicle_20mm_cannon", "small_shell")
        if kind in ("heli", "airship"):
            return ("vehicle_20mm_cannon", "small_shell")
        if vid in AA_VEHICLES:
            return ("vehicle_30mm_cannon_he", "autocannon_shell")
        return ("vehicle_25mm_cannon", "autocannon_shell")
    if "rocket" in text and "missile" not in text:
        return ("vehicle_80mm_rocket", "small_rocket") if vid == "tos1" else ("vehicle_70mm_rocket", "small_rocket")
    aa = any(t in text for t in ("aim", "r60", "aam", "fim", "aamissile", "aa_missile", "seekmissile", "9m336", "stinger", "aa"))
    if "missile" in text or any(t in proj for t in ("aim", "r60", "agm", "kh_", "ru_", "wire_guide", "fim")):
        if "ru_3m14" in proj or "tomahawk" in text:
            return ("vehicle_kh39_missile", "large_anti_ground_missile")
        if aa and "agm" not in proj:
            return ("vehicle_9m336_missile", "medium_anti_air_missile")
        if kind in ("jet", "prop"):
            return ("vehicle_agm65_missile", "medium_anti_ground_missile")
        if kind in ("heli", "airship"):
            return ("vehicle_9m120_driver_missile", "medium_anti_ground_missile")
        return ("vehicle_bmp2_missile", "medium_anti_ground_missile")
    if proj == "superbwarfare:projectile" or "gun" in key or key.startswith("mg") or "@mg" in template:
        if kind in ("jet", "prop", "heli", "airship"):
            return ("light_machine_gun", "rifle_ammo")
        if key == "machinegun":
            return ("vehicle_coax_machine_gun", "rifle_ammo")
        return ("vehicle_m240_machine_gun", "rifle_ammo")
    return None


def guided(weapon):
    return "missile" in weapon


def convert_weapons(src, frames, v):
    weapons = src.get("Weapons", {}) if isinstance(src.get("Weapons"), dict) else {}
    has_turret = "TurretPos" in src
    out, seen = [], set()
    shell_done = False
    for seat_index, seat in enumerate(seats_of(src)):
        names = seat.get("Weapons") or []
        for name in [names] if isinstance(names, str) else names:
            w = resolve_weapon(weapons, name)
            mapped = classify(name, w, v)
            gun = v.get("gun")
            if gun == "artillery" and not shell_done and (mapped in ("shell", None) and (w.get("Projectile") in ("@ray",) or mapped == "shell")):
                mapped = "shell"
            if mapped is None:
                dropped.setdefault(v["id"], []).append(name)
                continue
            shoot = w.get("ShootPos", {}) if isinstance(w.get("ShootPos"), dict) else {}
            positions = shoot.get("Positions") or [[0.0, 1.0, 1.0]]
            transform = shoot.get("Transform", "Vehicle")
            p = frames.absolute(positions[0], transform)
            mirror = any(abs(q[0] + positions[0][0]) < 1e-3 and abs(positions[0][0]) > 1e-3 for q in positions[1:])
            muzzle = {"x": r(p[0]), "y": r(p[1]), "z": r(p[2])}
            if mirror:
                if p[0] > 0:
                    muzzle["x"] = r(-p[0])
                muzzle["mirror"] = True
            if mapped == "shell":
                if shell_done or not gun:
                    if not gun:
                        dropped.setdefault(v["id"], []).append(name)
                    continue
                shell_done = True
                for weapon, ammo in TANK_SHELLS if gun == "tank" else ARTILLERY_SHELLS:
                    out.append({"weapon": "jeg:" + weapon, "ammo": "jeg:" + ammo, "energy_cost": 0, "guided": False,
                                "seat": seat_index, "muzzle": dict(muzzle)})
                continue
            weapon, ammo = mapped
            if weapon == "vehicle_9m120_driver_missile" and seat_index > 0:
                weapon = "vehicle_9m120_passenger_missile"
            if (weapon, seat_index) in seen:
                continue
            seen.add((weapon, seat_index))
            entry = {"weapon": "jeg:" + weapon, "ammo": "jeg:" + ammo, "energy_cost": 1 if "gun" in weapon or "cannon" in weapon else 2,
                     "guided": guided(weapon), "seat": seat_index, "muzzle": muzzle}
            if has_turret and transform in ("Vehicle", None) and v["kind"] in ("heli", "airship", "jet", "prop"):
                entry["turret_mounted"] = False
            elif has_turret and transform.startswith("WeaponStation"):
                entry["turret_mounted"] = False
            out.append(entry)
    return out


def bounds(boxes):
    if not boxes:
        return [-1, 0, -2], [1, 2, 2]
    lo = [min(b[c] - b[h] for b in boxes) for c, h in (("x", "half_width"), ("y", "half_height"), ("z", "half_depth"))]
    hi = [max(b[c] + b[h] for b in boxes) for c, h in (("x", "half_width"), ("y", "half_height"), ("z", "half_depth"))]
    return lo, hi


def strike_points(boxes):
    lo, hi = bounds(boxes)
    # Wingtips: the outermost box each side.
    right = max(boxes, key=lambda b: b["x"] + b["half_width"]) if boxes else {"x": 1, "y": 1, "z": 0, "half_width": 0}
    tip_x = r(right["x"] + right["half_width"] - 0.2, 2)
    mid_y = r((lo[1] + hi[1]) / 2, 2)
    return [[tip_x, r(right["y"], 2), r(right["z"], 2), 1], [-tip_x, r(right["y"], 2), r(right["z"], 2), 1],
            [0.0, mid_y, r(hi[2] - 0.2, 2), 0], [0.0, r(hi[1] - 0.3, 2), r(lo[2] + 0.3, 2), 2],
            [0.0, mid_y, r(lo[2] + 0.3, 2), 2]]


def build_data(v, src, templates):
    kind = v["kind"]
    data = json.loads(json.dumps(templates[v["template"]]))
    for k in list(data):
        if k in DROP_KEYS or k.startswith("_"):
            del data[k]
    frames = Frames(src)
    data["entity_type"] = "jeg:" + v["id"]
    data["max_health"] = r(min(1000.0, max(20.0, float(src.get("MaxHealth", 200)) * HEALTH_SCALE[kind])), 1)
    if v["id"] in MASS:
        data["mass"] = MASS[v["id"]]
    seats = convert_seats(src, frames, kind)
    data["seats"] = seats
    data["obb"] = convert_obb(src, frames) or data.get("obb", [])
    data["weapons"] = convert_weapons(src, frames, v)
    if not data["weapons"] and "seek" in data:
        del data["seek"]
    lo, hi = bounds(data["obb"])
    length = hi[2] - lo[2]
    data["third_person_camera"] = {"x": 0.0, "y": r(min(12.0, hi[1] + 2.5), 2), "z": r(-min(45.0, length * 1.1 + 6.0), 2)}
    d = seats[0].get("dismount")
    data["dismount"] = d if d else {"x": r(hi[0] + 1.0, 2), "y": 0.1, "z": 0.0}
    engine = data["engine"]
    if kind in ("jet", "prop"):
        speed = JET_SPEEDS[v.get("speed", "fighter")]
        engine.update({"max_forward_speed": speed[0], "stall_speed": speed[1], "rotate_speed": speed[2],
                       "max_dive_speed": speed[3], "acceleration": speed[4]})
        aircraft = dict(data.get("aircraft", {}))
        aircraft.pop("wing_camera", None)
        if v.get("speed") == "transport":
            aircraft["thrust_lapse"] = 0.3
        aircraft["strike_points"] = strike_points(data["obb"])
        data["aircraft"] = aircraft
        for s in seats:
            zc = s.get("zoom_camera")
            if s["driver"] and zc and not zc.get("use_aircraft_camera"):
                zc.update({"use_aircraft_camera": True, "aircraft_x": 0.0, "aircraft_y": r(hi[1] + 2.5, 2), "aircraft_z": r(-(length * 1.1 + 6.0), 2)})
    if kind in ("heli", "airship") and v["family"] in ("ah6", "mi28", "ch47"):
        engine["engine_start_sound"] = "jeg:vehicle.%s.startup" % v["family"]
    elif kind == "airship":
        engine.pop("engine_start_sound", None)
    if v["id"] in SPEED_OVERRIDE:
        engine["max_forward_speed"] = SPEED_OVERRIDE[v["id"]]
    # The turret: SBW's turret and barrel positions; a helicopter's body pivot height.
    pivot = float(src.get("RotateOffsetHeight", 0.0)) if kind in ("heli", "airship", "jet", "prop") else 0.0
    turret = {k: val for k, val in data.get("turret", {}).items() if k in ("traverse_rate", "elevation_rate", "guided_uses_turret", "fallback_seat")}
    turret["render_pivot_y"] = r(pivot, 3)
    if "TurretPos" in src:
        t, b = vec(src["TurretPos"]), vec(src.get("BarrelPos"))
        seat = int(src.get("TurretControllerIndex", 0))
        turret.update({"seat": seat if seat < len(seats) else 0, "origin_x": r(t[0]), "origin_y": r(t[1]), "origin_z": r(t[2]),
                       "barrel_x": r(b[0]), "barrel_y": r(b[1]), "barrel_z": r(b[2])})
        turret.setdefault("guided_uses_turret", kind in ("heli",))
        if turret.get("fallback_seat", 0) >= len(seats):
            turret.pop("fallback_seat")
        turret.setdefault("traverse_rate", 2.5 if kind in ("tank", "gun") else 4.0)
        turret.setdefault("elevation_rate", 2.0)
    else:
        for k in ("traverse_rate", "elevation_rate", "guided_uses_turret", "fallback_seat"):
            turret.pop(k, None)
    data["turret"] = turret
    if kind == "boat":
        boat = data["boat"]
        half_width = max(0.5, max(abs(lo[0]), abs(hi[0])))
        boat["bow_probe_half_width"] = r(min(half_width, 6.0), 2)
    # Keep the armour's parts only where the vehicle has such boxes.
    parts = {b["part"] for b in data["obb"]}
    armor = data.get("armor", {})
    if "parts" in armor:
        armor["parts"] = {k: val for k, val in armor["parts"].items() if k in parts}
    return data, hi, lo


def entity_size(v, boxes):
    lo, hi = bounds(boxes)
    width = min(WIDTH_CAP[v["kind"]], max(0.8, 2 * max(abs(lo[0]), abs(hi[0]))))
    height = min(5.0, max(0.9, hi[1]))
    return round(width, 1), round(height, 1)


def write_json(path, obj, compact_lists=True):
    path.parent.mkdir(parents=True, exist_ok=True)
    text = json.dumps(obj, indent=2, ensure_ascii=False)
    if compact_lists:
        # One seat, box or weapon a line, as the hand-written files have them.
        text = re.sub(r"\{\n\s+([^{}\[\]]*?)\n\s+\}", lambda m: "{" + re.sub(r"\n\s+", " ", m.group(1)) + "}", text)
        for _ in range(3):
            text = re.sub(r"\{\n\s+((?:[^{}\[\]]|\{[^{}\n]*\}|\[[^\[\]\n]*\])*?)\n\s+\}",
                          lambda m: "{" + re.sub(r"\n\s+", " ", m.group(1)) + "}", text)
        text = re.sub(r"\[\n\s+([^\[\]{}]*?)\n\s+\]", lambda m: "[" + re.sub(r"\n\s+", " ", m.group(1)) + "]", text)
    path.write_text(text + "\n", encoding="utf-8")


def copy_texture(src, dst):
    from PIL import Image
    dst.parent.mkdir(parents=True, exist_ok=True)
    img = Image.open(src)
    if max(img.size) > MAX_TEXTURE:
        scale = MAX_TEXTURE / max(img.size)
        img = img.resize((max(1, int(img.width * scale)), max(1, int(img.height * scale))), Image.LANCZOS)
    img.save(dst, optimize=True)


def copy_geo(src, dst, vid):
    geo = json.loads(Path(src).read_text(encoding="utf-8"))
    for g in geo.get("minecraft:geometry", []):
        g.setdefault("description", {})["identifier"] = "geometry.jeg." + vid
    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_text(json.dumps(geo, separators=(",", ":")) + "\n", encoding="utf-8")
    return geo


def bone_names(geo):
    return {b.get("name") for g in geo.get("minecraft:geometry", []) for b in g.get("bones", [])}


def java_str(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def write_java(rows):
    lines = []
    for v, (w, h) in rows:
        spins = ", ".join("new Spin(%s, '%s', %sF, %s)" % (java_str(b), a, float(sign), "true" if drv == "fan" else "false")
                          for b, a, sign, drv in v.get("spin", []))
        lines.append("        add(new Spec(%s, %sF, %sF, %s, %s, %s, %s, %sF, %sF, %sF, List.of(%s)));" % (
            java_str(v["id"]), w, h, java_str(v["family"]), java_str(v.get("gun", "")),
            java_str(v.get("turret", "")), java_str(v.get("barrel", "")), float(v.get("barrel_sign", 1)),
            float(v.get("min_elev", -8.0)), float(v.get("max_elev", 20.0)), spins))
    body = "\n".join(lines)
    JAVA.parent.mkdir(parents=True, exist_ok=True)
    JAVA.write_text(JAVA_TEMPLATE.replace("%ROWS%", body), encoding="utf-8")


JAVA_TEMPLATE = """package ttv.migami.jeg.vehicle.imported;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * The vehicles brought across in bulk from AshVehicle and Superb Warfare (design/vehicle-import/README.md).
 * GENERATED by design/vehicle-import/convert.py from vehicles.json: edit those and rerun, not this file.
 */
public final class ImportedVehicles {
    /**
     * A spinning part: its bone, the axis it turns about, the turn's sign and scale, and whether it is a jet's or
     * propeller's fan (VehicleEntity#jetFanRotation) rather than a helicopter rotor (VehicleEntity#propellerRot).
     */
    public record Spin(String bone, char axis, float sign, boolean fan) {}

    /**
     * @param family the jeg vehicle whose sounds this one borrows
     * @param gun    "tank" or "artillery" for a shell gun (ImportedShellGunEntity), else empty
     * @param turretBone the bone the turret's yaw turns, empty for none
     * @param barrelBone the bone the gun's elevation turns, empty for none
     */
    public record Spec(String id, float width, float height, String family, String gun, String turretBone,
                       String barrelBone, float barrelSign, float minElevation, float maxElevation, List<Spin> spins) {
        public boolean shellGun() {
            return !this.gun.isEmpty();
        }
    }

    private static final Map<String, Spec> SPECS = new LinkedHashMap<>();

    static {
%ROWS%
    }

    private ImportedVehicles() {}

    private static void add(Spec spec) {
        SPECS.put(spec.id(), spec);
    }

    public static Collection<Spec> all() {
        return SPECS.values();
    }

    @Nullable
    public static Spec get(String id) {
        return SPECS.get(id);
    }

    public static boolean isImported(String id) {
        return SPECS.containsKey(id);
    }

    /** The vehicle whose sounds this one uses: an imported vehicle's family, else the vehicle itself. */
    public static String family(String id) {
        Spec spec = SPECS.get(id);
        return spec == null ? id : spec.family();
    }
}
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--ash", required=True, type=Path, help="AshVehicle-neoforge's src/main/resources")
    ap.add_argument("--sbw", required=True, type=Path, help="the Superb Warfare fetch (geo/, textures/entity/, sbw/vehicles/)")
    ap.add_argument("--only", nargs="*", help="convert only these ids")
    args = ap.parse_args()
    manifest = json.loads((HERE / "vehicles.json").read_text(encoding="utf-8"))["vehicles"]
    templates = {}
    for v in manifest:
        t = v["template"]
        if t not in templates:
            templates[t] = json.loads((DATA / "vehicles" / (t + ".json")).read_text(encoding="utf-8"))
    rows, lang, problems = [], {}, []
    for v in manifest:
        vid = v["id"]
        origin, name = v["src"].split(":", 1)
        if origin == "ash":
            src_json = args.ash / "data/ashvehicle/sbw/vehicles" / (name + ".json")
            geo_path = args.ash / "assets/ashvehicle/geo" / (v.get("geo", name) + ".geo.json")
            tex_dir = args.ash / "assets/ashvehicle/textures/entity"
            tex = tex_dir / (v.get("tex", name) + ".png")
            glow = tex_dir / (v["glow"] + ".png") if "glow" in v else None
        else:
            src_json = args.sbw / "sbw/vehicles" / (name + ".json")
            geo_path = args.sbw / "geo" / (name + ".geo.json")
            tex_dir = args.sbw / "textures/entity"
            tex = tex_dir / (name + ".png")
            glow = tex_dir / (name + "_e.png")
        src = json.loads(src_json.read_text(encoding="utf-8"))
        if args.only and vid not in args.only:
            data = json.loads((DATA / "vehicles" / (vid + ".json")).read_text(encoding="utf-8"))
        else:
            geo = copy_geo(geo_path, ASSETS / "geckolib/models/entity/vehicle" / (vid + ".geo.json"), vid)
            bones = bone_names(geo)
            for bone in [s[0] for s in v.get("spin", [])] + [v.get("turret"), v.get("barrel")]:
                if bone and bone not in bones:
                    problems.append("%s: no bone %s in the model" % (vid, bone))
            copy_texture(tex, ASSETS / "textures/entity/vehicle" / (vid + ".png"))
            if glow is not None and glow.exists():
                copy_texture(glow, ASSETS / "textures/entity/vehicle" / (vid + "_glow.png"))
            data, hi, lo = build_data(v, src, templates)
            write_json(DATA / "vehicles" / (vid + ".json"), data)
            recipe = SMALL_RECIPES.get(vid, RECIPES[v["kind"]])
            write_json(DATA / "vehicle_assembly" / (vid + ".json"), {
                "result_vehicle": "jeg:" + vid,
                "ingredients": [{"item": item, "count": count} for item, count in recipe]}, compact_lists=False)
        if "TurretPitchRange" in src:
            # SBW's [lowest, highest] elevation in degrees (the M1A2's -9 to +20): jeg's minElevation/maxElevation.
            v["min_elev"], v["max_elev"] = (float(x) for x in src["TurretPitchRange"])
        rows.append((v, entity_size(v, data["obb"])))
        lang["entity.jeg." + vid] = v["name"]
        lang["vehicle.jeg." + vid + ".short"] = v["short"]
        lang["hud.jeg." + vid + ".title"] = v["short"]
    write_java(rows)
    # Lang: merge into en_us.json, keeping its order and adding ours at the end.
    lang_path = ASSETS / "lang/en_us.json"
    existing = json.loads(lang_path.read_text(encoding="utf-8"))
    existing.update(lang)
    lang_path.write_text(json.dumps(existing, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    # Carry On must not pick the vehicles up.
    for folder in ("entity_type", "entity_types"):
        path = RES / "data/carryon/tags" / folder / "entity_blacklist.json"
        tag = json.loads(path.read_text(encoding="utf-8"))
        have = {e["id"] if isinstance(e, dict) else e for e in tag["values"]}
        for v in manifest:
            if "jeg:" + v["id"] not in have:
                tag["values"].append({"id": "jeg:" + v["id"], "required": False})
        path.write_text(json.dumps(tag, indent=2) + "\n", encoding="utf-8")
    (HERE / "dropped_weapons.json").write_text(json.dumps(dropped, indent=2) + "\n", encoding="utf-8")
    for p in problems:
        print("WARNING", p, file=sys.stderr)
    print("converted %d vehicles" % len(rows))


if __name__ == "__main__":
    main()
