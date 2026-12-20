"""Build an AC-130 cabin-muffle overlay pack from a flight pack (B8 or later).

    python -I make_overlay.py <flight pack zip> <out zip>

Takes only the pack's interior clips (*_cockpit.ogg, cabin.ogg, cockpit_flight.ogg). Load the result above the flight pack.
Deterministic from its input, so rebuilding from the same pack gives the same audio.
"""
import json
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from muffle_core import process  # noqa: E402


def interior(name):
    base = name.rsplit('/', 1)[-1]
    return name.endswith('.ogg') and ('_cockpit' in base or base in ('cabin.ogg', 'cockpit_flight.ogg'))


zin = zipfile.ZipFile(sys.argv[1])
meta = json.loads(zin.read('pack.mcmeta'))
meta['pack']['description'] = 'AC-130 cabin muffle (load above the AC-130 flight pack)'
with zipfile.ZipFile(sys.argv[2], 'w', zipfile.ZIP_DEFLATED) as zout:
    zout.writestr('pack.mcmeta', json.dumps(meta, indent=2))
    for name in zin.namelist():
        if interior(name):
            zout.writestr(name, process(zin.read(name), name))
            print(name)
