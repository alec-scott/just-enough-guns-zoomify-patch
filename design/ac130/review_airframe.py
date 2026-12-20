"""Render packaged AC-130 geometry from above the port wing and near the ground."""
import argparse
from pathlib import Path
import struct

import numpy as np
from PIL import Image

import refit


def read_mesh(path, geo):
    pivots = {bone["name"]: np.array(bone["pivot"]) * refit.MIRROR_X
              for bone in refit.lib.bones_of(geo)}
    data = path.read_bytes()
    magic, version, parts = struct.unpack_from("<4sii", data)
    assert (magic, version) == (b"JMSH", 1)
    offset = 12
    for _ in range(parts):
        length, = struct.unpack_from("<H", data, offset)
        offset += 2
        name = data[offset:offset + length].decode()
        offset += length
        kind, count = struct.unpack_from("<Bi", data, offset)
        offset += 5
        vertices = np.frombuffer(data, "<f4", count * 32, offset).reshape(count, 4, 8)
        offset += count * 128
        if kind == 2:
            continue
        for quad in vertices:
            yield name, quad[:, :3] * 16 + pivots[name], quad[:, 5:], quad[:, 3:5]
    assert offset == len(data)


def render_level(assets, output, level):
    stem = "ac130" if level == 0 else f"ac130_lod{level}"
    models = assets / "geckolib/models/entity/vehicle"
    geo = refit.lib.load_json((models if level == 0 else models / "lod") / f"{stem}.geo.json")
    mesh = list(read_mesh(assets / "models/mesh" / f"{stem}.bin", geo))
    boxes, size, _, _ = refit.review.load_quads(geo)
    texture = Image.open(assets / "textures/entity/vehicle/ac130.png").convert("RGBA")
    # Give the separate translucent panes a visible tint in the opaque-only review rasterizer.
    glass = Image.open(assets / "textures/entity/vehicle/ac130_glass.png").resize(texture.size)
    glass = np.asarray(glass)
    textured = np.array(texture)
    pane = (glass[:, :, 3] > 0) & (textured[:, :, 3] == 0)
    textured[pane] = (116, 142, 150, 255)
    scene = boxes + [(name, kind, p, uv * size) for name, kind, p, uv in refit.posed_mesh(geo, mesh)]
    for view, yaw, pitch in (("port-wing", 92, 39), ("port-belly", 88, -4)):
        image = refit.review.render(scene, Image.fromarray(textured), size, yaw, pitch, size=(1160, 620))
        image.save(output / f"{stem}-{view}.png")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--assets", type=Path, default=refit.lib.ASSETS)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    for lod in range(3):
        render_level(args.assets, args.output, lod)
