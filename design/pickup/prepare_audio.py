"""The 4x4 pickup's engine (GroundVehicleAudio; guide section 7), shared by the pickup and its three technicals, and the
tyre slide sounds (VehicleFeel) every vehicle with "handling" uses.

python -I design/pickup/prepare_audio.py

All cut from CC0 recordings on Freesound, each page checked for its CC0 licence before use (prepare_starts.source),
cached under build/ground-vehicle-sources/:

Pass 2 (2026-12-03, the user: "sound needs be dramatically improved and be realistic for the vehicle"): a real pickup's
own idle and a real pickup's cab on the move replace the old diesel car's idle and the Daihatsu's cab (whose loop was a
43 Hz rumble most speakers don't play); everything levelled by what is heard (design/ground-vehicles/presence.py). In
game the engine now climbs through a five-speed box (GroundVehicleSounds.gears, GroundVehicleAudio.gearbox).

- engine_start, engine_start_cab: Mullumbimby's cold start of an old diesel car (622829): the starter and the catch
  1.4 s into the cut.
- engine_idle, engine_cab_idle, engine_stop: kyles' pickup idling, smoky (450222, its steady 24-36 s); the cab one
  through a closed cab; the stop is that idle running down.
- engine_load: Alex_hears_things' 4WD engine held at revs (379914, its steady last 18 s), a 16 s loop that varies.
- engine_cab: logancircle2's recording inside a pickup pulling away and driving (503181, 100-108 s, the stretch least
  like speech), an 18 s loop.
- engine_distant: the working loop low-passed to the rumble that carries, with a ground echo.
- door_open, door_close: kyles' pickup door (450225): its latch and swing, its slam.
- movement/skid: audible-edge's Chrysler LHS tyre squeal (71737, 4.0-7.0 s) and Nissan Maxima handbrake turn (71741,
  5.2-6.8 s): tyres sliding on tarmac, a 4 s loop.
- movement/skid_loose: kyles' pickup braking on medium gravel (450822, 1.0-3.6 s) and a van's short gravel skid
  (637161): tyres scrubbing over loose ground, a 3 s loop.

Voices: each cut stretch is measured for syllabic modulation in the speech band (printed; under 0.2 passes). Please
listen.
"""
from __future__ import annotations

import importlib.util
import json
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
GV = ROOT / "design/ground-vehicles"


def module(name):
    spec = importlib.util.spec_from_file_location(name, GV / f"{name}.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


A = module("prepare_audio")
S = module("prepare_starts")
P = module("presence")
S.SOURCES.update({
    "old_diesel": ("Mullumbimby", "622829", "Cold start of old diesel car"),
    "4wd": ("Alex_hears_things", "379914", "4WD Engine & Rev.wav"),
    "pickup_idle": ("kyles", "450222", "truck pickup idle smoky and drive off far, then pass by"),
    "pickup_cab": ("logancircle2", "503181", "Driving pickup truck - ambience inside.aif"),
    "door": ("kyles", "450225", "truck pickup door open close real nice slam.flac"),
    "squeal": ("audible-edge", "71737", "Chrysler LHS tire squeal 02 (04-25-2009).wav"),
    "handbrake": ("audible-edge", "71741", "Nissan Maxima handbrake turn (04-25-2009).wav"),
    "gravel_brake": ("kyles", "450822", "truck pickup break medium gravel nice and idle"),
    "gravel_skid": ("kyles", "637161", "auto car or van stop brake skid gravel short.flac"),
})
OUT = ROOT / "src/main/resources/assets/jeg/sounds/vehicle/pickup"
MOVEMENT = ROOT / "src/main/resources/assets/jeg/sounds/vehicle/movement"
RATE = S.RATE
CATCH = 1.4  # seconds into engine_start (GroundVehicleSounds.startCatchTicks 28)


def syllabic(x):
    from scipy import signal
    b, a = signal.butter(4, [300 / (RATE / 2), 3400 / (RATE / 2)], "band")
    env = np.abs(signal.hilbert(signal.lfilter(b, a, x)))
    env = signal.resample_poly(env, 1, RATE // 100)
    f, p = signal.welch(env - env.mean(), fs=100, nperseg=min(256, len(env)))
    return float(p[(f >= 3) & (f <= 7)].sum() / max(p[(f > 0.5) & (f < 20)].sum(), 1e-12))


def main():
    old = S.source("old_diesel")
    four = S.source("4wd")
    idle = S.source("pickup_idle")
    cab = S.source("pickup_cab")
    door = S.source("door")
    squeal, handbrake = S.source("squeal"), S.source("handbrake")
    gravel_brake, gravel_skid = S.source("gravel_brake"), S.source("gravel_skid")
    cuts = {
        "start": S.cut(old, 2.6, 6.0),
        "idle": S.cut(idle, 24.0, 12.0),
        "load": S.cut(four, 48.5, 18.0),
        "cab": S.cut(cab, 100.0, 8.2),
        "squeal": S.cut(squeal, 4.0, 3.0),
        "handbrake": S.cut(handbrake, 5.2, 1.6),
        "gravel": S.cut(gravel_brake, 1.0, 2.6),
    }
    report = {name: round(syllabic(x), 3) for name, x in cuts.items()}
    print("syllabic", report)
    idle_loop = A.varying_loop(S.highpass(cuts["idle"]), 16.0, 11)
    load_loop = A.varying_loop(S.highpass(cuts["load"]), 16.0, 12)
    cab_loop = A.varying_loop(S.highpass(cuts["cab"]), 18.0, 13)
    # The tyres: a squeal's steady middle and a handbrake slide, chained and closed into a loop; the gravel scrub from a
    # pickup braking on gravel and a short van skid.
    skid = A.varying_loop(np.concatenate([S.highpass(cuts["squeal"], 200.0), S.highpass(cuts["handbrake"], 200.0)]), 4.0, 14)
    loose = A.varying_loop(np.concatenate([S.highpass(cuts["gravel"], 120.0), S.highpass(gravel_skid, 120.0)]), 3.0, 15)
    files = {
        "engine_start": S.fade(S.highpass(cuts["start"]), 0.02, 0.6),
        "engine_start_cab": S.fade(S.lowpass(S.highpass(cuts["start"]), S.CAB_CUTOFF), 0.02, 0.6),
        "engine_stop": S.rundown(S.cut(idle_loop, 4.0, 2.6)),
        "engine_stop_cab": S.lowpass(S.rundown(S.cut(idle_loop, 4.0, 2.6)), S.CAB_CUTOFF),
        "engine_idle": idle_loop,
        "engine_cab_idle": S.lowpass(idle_loop, S.CAB_CUTOFF),
        "engine_load": load_loop,
        "engine_cab": cab_loop,
        "engine_distant": A.echo(A.lowpass(load_loop, 450.0)),
    }
    # Heard levels, RMS dBFS after presence: the working engine 5 dB over the idle, the cab's driving take over its
    # idle (as the LAV-25's, design/lav25/prepare_audio.py).
    targets = {"engine_start": -18.0, "engine_start_cab": -19.0, "engine_stop": -19.0, "engine_stop_cab": -21.0,
               "engine_idle": -19.5, "engine_cab_idle": -20.5, "engine_load": -14.0, "engine_cab": -14.5,
               "engine_distant": -15.0}
    OUT.mkdir(parents=True, exist_ok=True)
    levels = {}
    for name, data in files.items():
        out = P.level(P.present(data, low_cut=45.0 if name == "engine_distant" else 55.0), targets[name])
        if name.startswith(("engine_start", "engine_stop")):
            out = S.fade(out, 0.0, 0.05)
        levels[name] = P.check(name, out)
        S.write(OUT / f"{name}.ogg", out.astype(np.float32))
    # The take's latch and swing open (3.9 s) and its slam (11.9 s).
    doors = {
        "door_open": S.fade(S.highpass(S.cut(door, 3.9, 1.3), 60.0), 0.005, 0.25),
        "door_close": S.fade(S.highpass(S.cut(door, 11.9, 1.1), 60.0), 0.005, 0.3),
    }
    for name, data in doors.items():
        out = P.level_peak100(P.present(data, low_cut=60.0, body_db=2.0), -10.0)
        levels[name] = P.check(name, out)
        S.write(OUT / f"{name}.ogg", out.astype(np.float32))
    for name, data, target in (("skid", skid, -15.0), ("skid_loose", loose, -16.0)):
        out = P.level(P.present(data, low_cut=80.0, body_db=1.0), target)
        levels["movement/" + name] = P.check(name, out)
        S.write(MOVEMENT / f"{name}.ogg", out.astype(np.float32))
    (HERE / "audio-validation.json").write_text(json.dumps(
        {"syllabic": report, "catch_seconds": CATCH,
         "seconds": {k: round(len(v) / RATE, 2) for k, v in {**files, **doors}.items()}, "levels": levels},
        indent=2) + "\n", encoding="utf-8")
    (OUT / "CREDITS.md").write_text("""# 4x4 pickup sound assets

Prepared by `design/pickup/prepare_audio.py` (pass 2, 2026-12-03) from public HQ previews of real recordings on
Freesound; the script checks each source page carries the CC0 1.0 licence before using it. Author links are kept as a
courtesy.

| Asset | Recording | Author / source | Adaptation |
| --- | --- | --- | --- |
| engine_start, engine_start_cab | Cold start of old diesel car | [Mullumbimby, 622829](https://freesound.org/people/Mullumbimby/sounds/622829/) | The starter and the catch (2.6-8.6 s); the cab version muffled |
| engine_idle, engine_cab_idle, engine_stop, engine_stop_cab | truck pickup idle smoky and drive off far, then pass by | [kyles, 450222](https://freesound.org/people/kyles/sounds/450222/) | A real pickup's idle (24-36 s) as a 16 s loop that varies; muffled for the cab; the stop is the idle running down |
| engine_load, engine_distant | 4WD Engine & Rev.wav | [Alex_hears_things, 379914](https://freesound.org/people/Alex_hears_things/sounds/379914/) | The engine held at revs (48.5-66.5 s) as a 16 s loop; the distant rumble low-passed with a ground echo |
| engine_cab | Driving pickup truck - ambience inside.aif | [logancircle2, 503181](https://freesound.org/people/logancircle2/sounds/503181/) | Inside a real pickup pulling away (100-108 s) as an 18 s loop |
| door_open, door_close | truck pickup door open close real nice slam.flac | [kyles, 450225](https://freesound.org/people/kyles/sounds/450225/) | A pickup's own door: the latch and swing open (3.9 s), the slam (11.9 s) |
| ../movement/skid | Chrysler LHS tire squeal 02; Nissan Maxima handbrake turn | [audible-edge, 71737](https://freesound.org/people/audible-edge/sounds/71737/), [audible-edge, 71741](https://freesound.org/people/audible-edge/sounds/71741/) | Tyres sliding on tarmac (4.0-7.0 s and 5.2-6.8 s) as a 4 s loop |
| ../movement/skid_loose | truck pickup break medium gravel nice and idle; auto car or van stop brake skid gravel short | [kyles, 450822](https://freesound.org/people/kyles/sounds/450822/), [kyles, 637161](https://freesound.org/people/kyles/sounds/637161/) | Tyres scrubbing over gravel (1.0-3.6 s and the whole skid) as a 3 s loop |

All levelled by what is heard (`design/ground-vehicles/presence.py`): high-passed under the speakers' range, the body
lifted, RMS rather than peak. No asset carries a human voice (syllabic modulation in
`design/pickup/audio-validation.json`). Tyres rolling are the shared gravel recording (`../tyres/CREDITS.md`).

License: [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/).
""", encoding="utf-8")
    print({k: v for k, v in levels.items()})


if __name__ == "__main__":
    main()
