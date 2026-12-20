"""Offline port-side close-ups of the three AC-130 LODs with the gun barrels (design/ac130/review-guns/)."""
import json, struct, sys
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import refit
ASSETS = refit.lib.ASSETS

def mesh_quads(path, geo, size):
    data = path.read_bytes()
    _, _, parts = struct.unpack_from('<4sii', data, 0)
    offset = 12
    pivots = {b['name']: np.asarray(b['pivot']) * refit.MIRROR_X for b in refit.lib.bones_of(geo)}
    for _ in range(parts):
        (n,) = struct.unpack_from('<H', data, offset); offset += 2
        name = data[offset:offset + n].decode(); offset += n
        kind, count = struct.unpack_from('<Bi', data, offset); offset += 5
        verts = np.frombuffer(data, '<f4', count * 32, offset).reshape(count, 4, 8); offset += count * 128
        if kind:
            continue
        for quad in verts:
            points = quad[:, :3] * 16 + pivots.get(name, 0)
            yield name, quad[:, 5:8], points, quad[:, 3:5]

texture = Image.open(ASSETS / 'textures/entity/vehicle/ac130.png').convert('RGBA')
tiles = []
for label, geo_path, mesh_path in (('near', 'ac130.geo.json', 'ac130.bin'),
                                   ('lod1', 'lod/ac130_lod1.geo.json', 'ac130_lod1.bin'),
                                   ('lod2', 'lod/ac130_lod2.geo.json', 'ac130_lod2.bin')):
    geo = json.loads((ASSETS / 'geckolib/models/entity/vehicle' / geo_path).read_text())
    boxes, size, _, _ = refit.review.load_quads(geo)
    polys = [(name, p, normals, uv) for name, normals, p, uv in mesh_quads(ASSETS / 'models/mesh' / mesh_path, geo, size)]
    mesh = [(name, face, p, uv * size) for name, face, p, uv in refit.posed_mesh(geo, [(n, p, nn, uv) for n, p, nn, uv in polys])]
    quads = refit.review.visible(boxes + mesh, texture, size)
    port = [q for q in quads if q[2][:, 0].mean() < 0 and -130 < q[2][:, 2].mean() < 100 and q[2][:, 1].mean() < 60]
    for yaw, pitch, tag in ((90, -8, 'side'), (55, -20, 'aft34')):
        image = refit.review.render(port, texture, size, yaw, pitch, size=(1100, 420), margin=0.03)
        ImageDraw.Draw(image).text((12, 12), f'{label} {tag}', fill='#192126', font=refit.review.font(22))
        tiles.append(image)
sheet = Image.new('RGB', (1100 * 2, 420 * 3), 'white')
for i, tile in enumerate(tiles):
    sheet.paste(tile, ((i % 2) * 1100, (i // 2) * 420))
sheet.save(HERE.parent / 'review-guns' / 'offline-port-lods.png', optimize=True)
