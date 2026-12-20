"""Measure the AC-130 gun rig from the shipped near model: trunnion, rest bore, muzzle arm and aim-bone signs.

Writes design/ac130/guns/gun_rig.json (vehicle data coordinates: +X port, +Y up, +Z forward, blocks).
"""
import json, sys
from pathlib import Path
import numpy as np
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import refit
GEO = refit.lib.ASSETS / 'geckolib/models/entity/vehicle/ac130.geo.json'
BARRELS = {
    'gun_20_forward': [f'rotary_forward_detail_{i}_detail_1' for i in range(6, 12)],
    'gun_20_aft': [f'rotary_aft_detail_{i}_detail_1' for i in range(6, 12)],
    'gun_40': ['recoil_40'],
    'gun_105': ['recoil_105_detail_1'],
}
geo = json.loads(GEO.read_text())
bones = {b['name']: b for b in refit.lib.bones_of(geo)}
to_data = lambda v: np.asarray(v) * [-1, 1, -1]


def bore(gun, pose=None):
    quads = refit.review.load_quads(geo, pose)[0]
    p = np.concatenate([q[2] for q in quads if q[0] in BARRELS[gun]])
    centre = p.mean(0)
    axis = np.linalg.svd(p - centre)[2][0]
    if to_data(axis)[0] < 0:
        axis = -axis
    tip = centre + axis * ((p - centre) @ axis).max()
    return to_data(axis), to_data(tip) / 16


def angles(d):
    return np.degrees(np.arcsin(d[1])), np.degrees(np.arctan2(d[2], d[0]))


rig = {}
for gun in BARRELS:
    axis, tip = bore(gun)
    pivot = to_data(np.asarray(bones[gun]['pivot']) * [-1, 1, 1]) * [-1, 1, -1] / 16 * [-1, 1, -1]
    pivot = np.asarray(bones[gun]['pivot']) / 16 * [1, 1, -1]
    elevation, traverse = angles(axis)
    up = angles(bore(gun, {gun + '_elevation': (0, 0, 10)})[0])
    fwd = angles(bore(gun, {gun + '_traverse': (0, 10, 0)})[0])
    both = angles(bore(gun, {gun + '_elevation': (0, 0, 20), gun + '_traverse': (0, -15, 0)})[0])
    off_axis = np.linalg.norm(np.cross(tip - pivot, axis))
    rig[gun] = dict(pivot=pivot.round(4).tolist(), rest_elevation=round(elevation, 3), rest_traverse=round(traverse, 3),
                    muzzle_arm=round(float((tip - pivot) @ axis), 4), off_axis=round(float(off_axis), 4),
                    file_rz_plus10_gives=[round(v, 3) for v in up], file_ry_plus10_gives=[round(v, 3) for v in fwd],
                    file_rz20_ry_minus15_gives=[round(v, 3) for v in both])
print(json.dumps(rig, indent=1))
(HERE / 'gun_rig.json').write_text(json.dumps(rig, indent=1) + '\n')
