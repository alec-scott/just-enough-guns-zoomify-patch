# AC-130 cabin tone

A modest first-person muffle, like the A-10's pre-filtered `_cockpit` clips but gentler. It applies a -7 dB high shelf
from 1.2 kHz and a 2nd-order low-pass at 4.5 kHz, both set in `muffle_core.py`. Content below about 500 Hz changes by 0.5 dB
or less, so the engine body and pitch stay clear. Loop level drops about 0.3 dB, 2-4 kHz about -6.5 dB, and 4-8 kHz about -10 dB.

- `apply_stock.py`: processes the mod's own interior engine and flight clips in `src/main/resources` (14 files,
  listed in the script).
  - It always reads the originals kept in `stock-originals/` next to it (outside build/, so a clean keeps them), so a rerun
    never filters twice.
  - `--check` reports processed, original or edited. `--restore` puts the originals back.
  - Vorbis output bytes differ on each run (random stream serial), but the decoded audio is the same.
  - Left alone: cues (gear, flaps, surface, lock, strut, feather, touchdown, tyre, brake) and every exterior file.
- `make_overlay.py <flight pack> <out>`: builds an overlay of a flight pack's interior clips.
  `AC130-Cabin-Muffle.zip` is the verified overlay for AC130-Flight-B8. Load it above B8 in `resourcePacks`.
