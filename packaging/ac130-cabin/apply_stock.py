"""Apply the cabin tone to the mod's own AC-130 interior engine and flight clips, from their untouched originals.

    python -I apply_stock.py            # process (idempotent: always reads the originals, never the processed files)
    python -I apply_stock.py --restore  # put the originals back
    python -I apply_stock.py --check    # report whether src holds the processed or the original version

First run copies each original to packaging/ac130-cabin/stock-originals/ and records both hashes in
stock_manifest.json. A clip that matches neither recorded hash (edited since) is refused, never overwritten.
Cues (gear, flaps, surface, lock, strut, feather, touchdown, tyre, brake) and every exterior file are left alone.
"""
import hashlib
import json
import shutil
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE))
from muffle_core import process  # noqa: E402

SRC = ROOT / 'src/main/resources/assets/jeg/sounds/vehicle/ac130'
BACKUP = HERE / 'stock-originals'
MANIFEST = HERE / 'stock_manifest.json'
CLIPS = ['engine_cockpit', 'engine_idle_cockpit', 'engine_start_cockpit', 'engine_shutdown_cockpit',
         'airframe/apu_cockpit', 'airframe/cabin', 'airframe/climb_cockpit', 'airframe/cockpit_flight',
         'airframe/descent_cockpit', 'airframe/runup_cockpit', 'airframe/takeoff_cockpit',
         'airframe/runway_roll_cockpit', 'taxi/taxi_cockpit', 'taxi/tread_cockpit']


def sha(data):
    return hashlib.sha256(data).hexdigest()


manifest = json.loads(MANIFEST.read_text()) if MANIFEST.exists() else {}
mode = sys.argv[1] if len(sys.argv) > 1 else ''
for clip in CLIPS:
    path, backup = SRC / (clip + '.ogg'), BACKUP / (clip + '.ogg')
    now = sha(path.read_bytes())
    entry = manifest.get(clip)
    if mode == '--check':
        state = 'unknown' if not entry else 'processed' if now == entry['processed'] else \
            'original' if now == entry['original'] else 'EDITED'
        print(state, clip)
        continue
    if entry is None:
        backup.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, backup)
        entry = manifest[clip] = {'original': now}
    if now not in (entry['original'], entry.get('processed')):
        print('REFUSED (edited since):', clip)
        continue
    original = backup.read_bytes()
    if sha(original) != entry['original']:
        sys.exit('backup does not match the manifest: ' + clip)
    if mode == '--restore':
        path.write_bytes(original)
        print('restored', clip)
        continue
    out = process(original, clip)
    path.write_bytes(out)
    entry['processed'] = sha(out)
    print('processed', clip)
MANIFEST.write_text(json.dumps(manifest, indent=2))
