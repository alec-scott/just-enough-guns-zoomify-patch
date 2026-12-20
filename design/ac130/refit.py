"""Refit the permitted SBW development team's AC-130H assets (see ../superbwarfare-port/PERMISSION.md).

python -I design/superbwarfare-port/fetch_sbw.py design/ac130/sbw-source ac_130h --pin 2026-11
python -I design/ac130/refit.py
"""

import collections
import json
from pathlib import Path
import struct
import sys

import numpy as np
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "superbwarfare-port"))
import refit_lib as lib
import render_geo as review

SOURCE = HERE / "sbw-source"
SBW = "ac_130h"
ID = "ac130"
SCALE = 0.72
LENGTH_SCALE = 29.8 / (32.0875 / SCALE)
SCALE_AXES = np.array([SCALE, SCALE, LENGTH_SCALE])
NAMES = {
    "root": "root", "body": "fuselage", "glass": "glass",
    "door1": "gear_door_nose", "door2": "gear_door_left", "men": "gear_leaf_left",
    "door3": "gear_door_right", "men2": "gear_leaf_right",
    "wheel1": "gear_nose", "wheel2": "gear_main",
    "wl": "wheel_left_front", "wl2": "wheel_left_rear", "wl3": "wheel_right_front", "wl4": "wheel_right_rear",
    "move_tailWingHL": "elevator_left", "move_tailWingHR": "elevator_right",
    "move_tailWingV": "rudder",
    "move_wingFL": "aileron_left", "move_wingFR": "aileron_right",
    "engine": "nacelle_left_inner", "engine2": "nacelle_right_inner",
    "engine3": "nacelle_left_outer", "engine4": "nacelle_right_outer",
    "move_prop1": "propeller_left_inner", "move_prop2": "propeller_right_inner",
    "move_prop3": "propeller_right_outer", "move_prop4": "propeller_left_outer",
    "jsc": "cockpit_glass", "neishi": "cockpit_fittings", "msic": "fuselage_fittings",
    "wyce": "tailplane", "wyz": "tailplane_left", "wyz4": "tailplane_right",
    "md": "airframe_fittings", "zxc": "port_station_fittings", "move_gd": "port_sensor_fairing",
    "zqc": "nose_fittings", "yxc": "starboard_station_fittings", "zc": "cabin_port", "zc2": "cabin_starboard",
    "jy": "wing", "zy": "wing_left", "yy": "wing_right",
    "youxiang": "fuel_tank_left", "youxiang2": "fuel_tank_right",
    "wy": "fin", "wyz3": "fin_left", "wyz2": "fin_right",
    "weapon": "gun_mounts", "move_bofors": "gun_40", "barrelAction": "recoil_40",
    "move_m102": "gun_105", "move": "recoil_105",
    "move_m61a": "gun_20_forward", "move_m61b": "gun_20_aft",
    "rot_barrel": "rotary_forward", "rot_barrel2": "rotary_aft",
}
DROP = ("flare", "flare2", "flare3", "flare4", "glass", "bone11")
CLIPS = {
    "animation.ac_130h.idle": "animation.ac130.idle",
    "animation.ac_130h.gear_up": "animation.ac130.gear_up",
    "animation.ac_130h.gear_down": "animation.ac130.gear_down",
    "animation.bofors.fire": "animation.ac130.recoil_40",
    "animation.m102.fire": "animation.ac130.recoil_105",
}
MIRROR_X = np.array([-1, 1, 1])


def prepare(raw):
    bones = lib.bones_of(raw)
    by_name = {bone["name"]: bone for bone in bones}
    dropped = set().union(*(lib.subtree(by_name, name) for name in DROP))
    raw["minecraft:geometry"][0]["bones"] = [bone for bone in bones if bone["name"] not in dropped]
    mapping = {}
    counts = collections.Counter()
    for bone in lib.bones_of(raw):
        name = bone["name"]
        if name in NAMES:
            mapping[name] = NAMES[name]
        else:
            parent = mapping[bone["parent"]]
            counts[parent] += 1
            mapping[name] = f"{parent}_detail_{counts[parent]}"
    geo = lib.to_face_uv(lib.rename_bones(raw, mapping, "geometry.ac130"))
    meshes = {bone["name"]: bone.pop("poly_mesh") for bone in lib.bones_of(geo) if "poly_mesh" in bone}
    geo = lib.scale(geo, SCALE)
    # Keep the real span and bring the source's slightly long fuselage back to 29.8 blocks.
    for bone in lib.bones_of(geo):
        bone["pivot"][2] *= LENGTH_SCALE / SCALE
        for cube in bone.get("cubes", []):
            for key in ("origin", "pivot", "size"):
                if key in cube:
                    cube[key][2] = round(cube[key][2] * LENGTH_SCALE / SCALE, 5)
    return geo, meshes, mapping, dropped


def mesh_geometry(meshes, texture_size):
    for name, mesh in meshes.items():
        points = np.asarray(mesh["positions"])
        uv = np.asarray(mesh["uvs"])
        if not mesh.get("normalized_uvs", False):
            uv = uv / texture_size
        uv[:, 1] = 1 - uv[:, 1]
        for polygon in mesh["polys"]:
            corners = list(dict.fromkeys(tuple(vertex) for vertex in polygon))
            if len(corners) < 3:
                continue
            vertex_ids, _, uv_ids = np.asarray(corners[::-1]).T
            rest = points[vertex_ids]
            x = np.abs(rest[:, 0])
            if name.startswith("fuel_tank_") and x.min() > 280:
                continue
            if name in ("wing_left", "wing_right") and x.min() > 285 and x.max() < 335:
                continue
            p, t = rest * MIRROR_X * SCALE_AXES, uv[uv_ids]
            cross = np.cross(p[1] - p[0], p[-1] - p[0])
            area = np.linalg.norm(cross)
            if area < 1e-7:
                continue
            if len(corners) == 3:
                p, t = p[[0, 1, 2, 2]], t[[0, 1, 2, 2]]
            yield name, p, np.tile(cross / area, (4, 1)), t


def posed_mesh(geo, polygons):
    matrices = {}
    for bone in lib.bones_of(geo):
        pivot = np.asarray(bone["pivot"]) * MIRROR_X
        rx, ry, rz = bone.get("rotation", (0, 0, 0))
        local = review.affine(pivot, (-rx, -ry, rz))
        matrices[bone["name"]] = matrices.get(bone.get("parent"), np.eye(4)) @ local
    for name, points, _, uv in polygons:
        matrix = matrices[name]
        # The review rasterizer's vertex order is clockwise from the outside.
        order = [0, 2, 1, 1] if np.array_equal(points[2], points[3]) else [0, 3, 2, 1]
        points = points @ matrix[:3, :3].T + matrix[:3, 3]
        yield name, "mesh", points[order], uv[order]


def write_mesh(path, geo, polygons):
    pivots = {bone["name"]: np.asarray(bone["pivot"]) * MIRROR_X for bone in lib.bones_of(geo)}
    parts = collections.defaultdict(list)
    for name, points, normals, uv in polygons:
        kind = 1 if name == "flightdeck_panes" else 0
        vertices = np.column_stack(((points - pivots[name]) / 16, uv, normals))
        parts[name, kind].append(vertices.astype("<f4").tobytes())
    data = bytearray(struct.pack("<4sii", b"JMSH", 1, len(parts)))
    for (name, kind), quads in sorted(parts.items()):
        name_bytes = name.encode("utf-8")
        data += struct.pack("<H", len(name_bytes)) + name_bytes
        data += struct.pack("<Bi", kind, len(quads)) + b"".join(quads)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def to_data(points):
    return points / np.array([-16, 16, -16])


def bounds(quads):
    points = to_data(np.concatenate([quad[2] for quad in quads]))
    return np.vstack((points.min(axis=0), points.max(axis=0))).round(4).tolist()


def fit_bounds(geo, quads):
    bones = {bone["name"]: bone for bone in lib.bones_of(geo)}
    roots = {
        "fuselage": ("fuselage",),
        "wing_left": ("wing_left", "aileron_left"),
        "wing_right": ("wing_right", "aileron_right"),
        "tailplane_left": ("tailplane_left", "elevator_left"),
        "tailplane_right": ("tailplane_right", "elevator_right"),
        "vertical_tail": ("fin", "rudder"),
        **{name: (name,) for name in NAMES.values() if name.startswith("nacelle_")},
    }
    out = {}
    for label, group in roots.items():
        names = set().union(*(lib.subtree(bones, name) for name in group))
        names = {name for name in names if not name.startswith(("cockpit_fittings", "propeller_", "fuel_tank_"))}
        if label == "fuselage":
            names -= lib.subtree(bones, "wing") | lib.subtree(bones, "tailplane") | lib.subtree(bones, "fin")
        out[label] = bounds([quad for quad in quads if quad[0] in names])
    return out


def review_model(geo, polygons, texture):
    boxes, tex_size, _, _ = review.load_quads(geo)
    mesh = [(name, face, p, uv * tex_size) for name, face, p, uv in posed_mesh(geo, polygons)]
    quads = review.visible(boxes + mesh, texture, tex_size)
    views = (("front", 0, 0), ("left", 90, 0), ("top", 0, 90), ("right", -90, 0))
    sheet = Image.new("RGB", (1480, 940), "white")
    for index, (label, yaw, pitch) in enumerate(views):
        image = review.render(quads, texture, tex_size, yaw, pitch, size=(736, 466), player=pitch == 0)
        ImageDraw.Draw(image).text((12, 12), label, fill="#192126", font=review.font(22))
        sheet.paste(image, ((index % 2) * 744, (index // 2) * 474))
    sheet.save(HERE / "review-orthographic.png", optimize=True)
    yaw, pitch = 80, -13
    size, margin = (1550, 590), 0.08
    image = review.render(quads, texture, tex_size, yaw, pitch, size=size, margin=margin)
    right, up, _ = review.view_basis(yaw, pitch)
    all_points = np.concatenate([quad[2] for quad in quads])
    overall = all_points @ np.column_stack((right, up))
    centre = (overall.max(0) + overall.min(0)) / 2
    scale = min(np.asarray(size) * (1 - 2 * margin) / np.ptp(overall, axis=0))
    by_name = {bone["name"]: bone for bone in lib.bones_of(geo)}
    gun_bones = lib.subtree(by_name, "gun_mounts")
    gun_points = np.concatenate([q[2] for q in quads if q[0] in gun_bones])
    screen = (gun_points @ np.column_stack((right, up)) - centre) * scale * [1, -1] + np.asarray(size) / 2
    left, top = np.floor(screen.min(0)).astype(int) - [90, 105]
    right_edge, bottom = np.ceil(screen.max(0)).astype(int) + [90, 85]
    image = image.crop((max(left, 0), max(top, 0), min(right_edge, size[0]), min(bottom, size[1])))
    ImageDraw.Draw(image).text((12, 12), "Port gun stations",
                              fill="#192126", font=review.font(22))
    image.save(HERE / "review-port-stations.png", optimize=True)
    return quads, len(boxes), len(mesh)


def main():
    raw = lib.load_json(SOURCE / "geo" / f"{SBW}.geo.json")
    sockets = {name: (np.asarray(lib.bone_pivot(raw, bone)) * SCALE_AXES / [16, 16, -16]).round(4).tolist()
               for name, bone in (("gun_20_forward", "flare"), ("gun_20_aft", "flare2"),
                                  ("gun_40", "flare3"), ("gun_105", "flare4"))}
    texture = Image.open(SOURCE / "textures/entity" / f"{SBW}.png").convert("RGBA")
    geo, meshes, mapping, dropped = prepare(raw)
    polygons = list(mesh_geometry(meshes, texture.size))
    quads, box_count, mesh_count = review_model(geo, polygons, texture)
    model_bounds = bounds(quads)
    seats = lib.load_json(SOURCE / "sbw/vehicles" / f"{SBW}.json")["Seats"]
    pose_geom = {bone["name"]: bone for bone in lib.bones_of(geo)}
    data = {
        "source": "Superb Warfare ReFabricated c5189d1, ac_130h",
        "coordinate_frame": "vehicle data, blocks, +X port, +Y up, +Z forward",
        "scale": SCALE_AXES.round(5).tolist(),
        "bounds": model_bounds,
        "size": np.diff(model_bounds, axis=0)[0].round(4).tolist(),
        "quad_count": {"geckolib": box_count, "mesh": mesh_count, "total": box_count + mesh_count},
        "bone_map": mapping,
        "removed_bones": sorted(dropped),
        "removed_mesh_details": ["outboard tank and pylon on each wing"],
        "seats": [(np.asarray(seat["Position"]) * SCALE_AXES).round(5).tolist() for seat in seats],
        "muzzle_locators_from_source": sockets,
        "fitting_extents": fit_bounds(geo, quads),
        "pivots": {name: to_data(np.asarray(lib.bone_pivot(geo, name)) * MIRROR_X).round(4).tolist()
                   for name in NAMES.values() if name in pose_geom},
    }
    lib.write_json(HERE / "rig.json", data)
    animation = lib.load_json(SOURCE / "animations" / f"{SBW}.animation.json")
    animation = lib.rename_animations(animation, mapping, CLIPS)
    for clip in animation["animations"].values():
        clip["bones"] = {name: channels for name, channels in clip["bones"].items() if name in pose_geom}
    animation = lib.scale_animations(animation, SCALE)
    for clip in animation["animations"].values():
        for channels in clip["bones"].values():
            for value in channels.get("position", {}).values():
                for vector in (value.values() if isinstance(value, dict) else [value]):
                    if isinstance(vector, list) and isinstance(vector[2], (float, int)):
                        vector[2] *= LENGTH_SCALE / SCALE
    lib.write_json(lib.ASSETS / "geckolib/models/entity/vehicle" / f"{ID}.geo.json", geo)
    lib.write_json(lib.ASSETS / "geckolib/animations/entity/vehicle" / f"{ID}.animation.json", animation)
    write_mesh(lib.ASSETS / "models/mesh" / f"{ID}.bin", geo, polygons)
    texture.save(lib.ASSETS / "textures/entity/vehicle" / f"{ID}.png")
    print(json.dumps({key: data[key] for key in ("bounds", "size", "quad_count")}, indent=2))


if __name__ == "__main__":
    main()
