"""The 4x4 pickup's engine (GroundVehicleAudio; guide section 7), shared by the pickup and its three technicals, and the
tyre slide sounds (VehicleFeel) every vehicle with "handling" uses.

python -I design/pickup/prepare_audio.py
python -I design/pickup/prepare_audio.py --cab-only OUTPUT_DIR
python -I design/pickup/prepare_audio.py --start-only

All cut from CC0 recordings on Freesound, each page checked for its CC0 licence before use (prepare_starts.source),
cached under build/ground-vehicle-sources/:

Pass 2 (2026-12-03, the user: "sound needs be dramatically improved and be realistic for the vehicle"): a real pickup's
own idle and a real pickup's cab on the move replace the old diesel car's idle and the Daihatsu's cab (whose loop was a
43 Hz rumble most speakers don't play); everything levelled by what is heard (design/ground-vehicles/presence.py). In
game the engine now climbs through a five-speed box (GroundVehicleSounds.gears, GroundVehicleAudio.gearbox).

- engine_start, engine_start_cab: Mullumbimby's cold start of an old diesel car (622829): the starter and the catch
  1.4 s into the cut.
- engine_idle, engine_cab_idle: the same diesel's steady idle (622829, 8-20 s) so startup flows straight
  into a recognizable engine idle rather than distant air hiss; the cab one through a closed cab.
- engine_stop, engine_stop_cab: preserved from kyles' pickup rundown (450222).
- engine_load: the exterior diesel's idle sped up 1.25 over the low end of roisin.gleeson's manual truck driving
  (699130, 36-50 s), a 16 s loop (exterior_load; 699130 alone is recorded in the cab and sounded like a tunnel outside).
  python -I design/pickup/prepare_audio.py --exterior-only rewrites only engine_load and engine_distant.
- engine_cab: the same manual truck driving take as engine_load, filtered to soften the high end inside the cab
  while retaining the low-mid engine note.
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

import argparse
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
    "truck_drive": ("roisin.gleeson", "699130", "Interior_Truck-manual_Some_traffic_Noise.wav"),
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
START_SECONDS = 3.3  # GroundVehicleSounds.driveStartTicks 66
CAB_LOAD_TARGET = -13.5
CAB_LOAD_CUTOFF = 950.0
EXTERIOR_SPEEDUP = 1.25
EXTERIOR_BODY = 1.8


def syllabic(x):
    from scipy import signal
    b, a = signal.butter(4, [300 / (RATE / 2), 3400 / (RATE / 2)], "band")
    env = np.abs(signal.hilbert(signal.lfilter(b, a, x)))
    env = signal.resample_poly(env, 1, RATE // 100)
    f, p = signal.welch(env - env.mean(), fs=100, nperseg=min(256, len(env)))
    return float(p[(f >= 3) & (f <= 7)].sum() / max(p[(f > 0.5) & (f < 20)].sum(), 1e-12))


def load_cut():
    return S.cut(S.source("truck_drive"), 36.0, 14.0)


def cab_load_loop(load):
    # Filter the source before crossfading so the filter cannot introduce a startup transient at the loop seam.
    return A.varying_loop(S.lowpass(S.highpass(load, 115.0), CAB_LOAD_CUTOFF), 16.0, 12)


def level_cab_load(loop):
    # Prime the presence filters and compressor with the end of the loop before levelling.
    warmup = RATE
    padded = np.concatenate((loop[-warmup:], loop))
    presented = P.present(padded, low_cut=100.0, boom_db=-5.0, body_db=4.0)
    return P.level(presented, CAB_LOAD_TARGET)[warmup:]


def exterior_load(old, drive):
    """The engine heard from outside under load (third person, roadside). The truck_drive take is recorded in the cab:
    as the exterior loop it was 92% under 150 Hz and sounded like a tunnel (the player, 2026-12-08). Here: the exterior
    diesel's idle sped up 1.25 (the same voice as engine_idle, so the throttle crossfade doesn't turn dark), over the
    drive take's 40-450 Hz for the truck's weight, with a little 250 Hz body."""
    from scipy import signal
    idle = S.cut(old, 8.0, 12.0)
    work = S.highpass(signal.resample(idle, int(len(idle) / EXTERIOR_SPEEDUP)))
    n = min(len(work), len(drive))
    rumble = signal.sosfiltfilt(signal.butter(4, [40.0, 450.0], "band", fs=RATE, output="sos"), drive[:n])
    rms = lambda x: np.sqrt(np.mean(x ** 2)) + 1e-9
    mix = work[:n] / rms(work[:n]) + EXTERIOR_BODY * rumble / rms(rumble)
    return A.varying_loop(P._peaking(mix, 250.0, 5.0, 0.9), 16.0, 12)


def write_exterior_only():
    """Only engine_load and engine_distant (the cab loops are left as they are)."""
    load = P.level(P.present(exterior_load(S.source("old_diesel"), load_cut())), -14.0)
    distant = P.level(P.present(A.echo(A.lowpass(load, 450.0)), low_cut=45.0), -15.0)
    for name, x in (("engine_load", load), ("engine_distant", distant)):
        P.check(name, x)
        S.write(OUT / f"{name}.ogg", x.astype(np.float32))


def write_cab_only(output):
    load = load_cut()
    loop = cab_load_loop(load)
    cab = level_cab_load(loop)
    output.mkdir(parents=True, exist_ok=True)
    levels = P.check("engine_cab", cab)
    S.write(output / "engine_cab.ogg", cab.astype(np.float32))
    (output / "cab-validation.json").write_text(json.dumps({
        "syllabic": round(syllabic(load), 3),
        "seconds": len(cab) / RATE,
        "levels": levels,
    }, indent=2) + "\n", encoding="utf-8")


def write_starts(start):
    exterior = S.highpass(start)
    levels = {}
    for name, data, target in (("engine_start", exterior, -18.0),
                               ("engine_start_cab", S.lowpass(exterior, S.CAB_CUTOFF), -19.0)):
        clip = S.fade(P.level(P.present(S.fade(data, 0.02, 0.6), low_cut=55.0), target), 0.0, 0.05)
        levels[name] = P.check(name, clip)
        S.write(OUT / f"{name}.ogg", clip.astype(np.float32))
    return levels


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cab-only", type=Path, metavar="OUTPUT_DIR")
    parser.add_argument("--exterior-only", action="store_true")
    parser.add_argument("--start-only", action="store_true")
    args = parser.parse_args()
    if args.exterior_only:
        write_exterior_only()
        return
    if args.cab_only is not None:
        write_cab_only(args.cab_only)
        return

    old = S.source("old_diesel")
    start = S.cut(old, 2.6, START_SECONDS)
    validation = HERE / "audio-validation.json"
    if args.start_only:
        report = json.loads(validation.read_text(encoding="utf-8"))
        report["syllabic"]["start"] = round(syllabic(start), 3)
        report["catch_seconds"] = CATCH
        levels = write_starts(start)
        report["seconds"].update(dict.fromkeys(levels, len(start) / RATE))
        report["levels"].update(levels)
        validation.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        return
    door = S.source("door")
    squeal, handbrake = S.source("squeal"), S.source("handbrake")
    gravel_brake, gravel_skid = S.source("gravel_brake"), S.source("gravel_skid")
    cuts = {
        "start": start,
        "idle": S.cut(old, 8.0, 12.0),
        "load": load_cut(),
        "squeal": S.cut(squeal, 4.0, 3.0),
        "handbrake": S.cut(handbrake, 5.2, 1.6),
        "gravel": S.cut(gravel_brake, 1.0, 2.6),
    }
    report = {name: round(syllabic(x), 3) for name, x in cuts.items()}
    report["cab"] = report["load"]
    print("syllabic", report)
    idle_loop = A.varying_loop(S.highpass(cuts["idle"]), 16.0, 11)
    load_loop = exterior_load(old, cuts["load"])
    cab_loop = cab_load_loop(cuts["load"])
    # The tyres: a squeal's steady middle and a handbrake slide, chained and closed into a loop; the gravel scrub from a
    # pickup braking on gravel and a short van skid.
    skid = A.varying_loop(np.concatenate([S.highpass(cuts["squeal"], 200.0), S.highpass(cuts["handbrake"], 200.0)]), 4.0, 14)
    loose = A.varying_loop(np.concatenate([S.highpass(cuts["gravel"], 120.0), S.highpass(gravel_skid, 120.0)]), 3.0, 15)
    files = {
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
    targets = {"engine_stop": -19.0, "engine_stop_cab": -21.0,
               "engine_idle": -19.5, "engine_cab_idle": -20.5, "engine_load": -14.0,
               "engine_distant": -15.0}
    OUT.mkdir(parents=True, exist_ok=True)
    levels = write_starts(start)
    seconds = dict.fromkeys(levels, len(start) / RATE)
    for name, data in files.items():
        if name == "engine_cab":
            out = level_cab_load(data)
        else:
            out = P.level(P.present(data, low_cut=45.0 if name == "engine_distant" else 55.0), targets[name])
        if name.startswith("engine_stop"):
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
    seconds.update({k: round(len(v) / RATE, 2) for k, v in {**files, **doors}.items()})
    validation.write_text(json.dumps(
        {"syllabic": report, "catch_seconds": CATCH,
         "seconds": seconds, "levels": levels},
        indent=2) + "\n", encoding="utf-8")
    (OUT / "CREDITS.md").write_text("""# 4x4 pickup sound assets

Prepared by `design/pickup/prepare_audio.py` (pass 2, 2026-12-03) from public HQ previews of real recordings on
Freesound; the script checks each source page carries the CC0 1.0 licence before using it. Author links are kept as a
courtesy.

| Asset | Recording | Author / source | Adaptation |
| --- | --- | --- | --- |
| engine_start, engine_start_cab | Cold start of old diesel car | [Mullumbimby, 622829](https://freesound.org/people/Mullumbimby/sounds/622829/) | The starter and the catch (2.6-5.9 s); the cab version muffled |
| engine_idle, engine_cab_idle | Cold start of old diesel car | [Mullumbimby, 622829](https://freesound.org/people/Mullumbimby/sounds/622829/) | Steady diesel idle (8-20 s) as a 16 s loop; muffled for the cab |
| engine_stop, engine_stop_cab | truck pickup idle smoky and drive off far, then pass by | [kyles, 450222](https://freesound.org/people/kyles/sounds/450222/) | Preserved rundown from the existing pickup stop clips |
| engine_load, engine_distant | Cold start of old diesel car; Interior_Truck-manual_Some_traffic_Noise.wav | [Mullumbimby, 622829](https://freesound.org/people/Mullumbimby/sounds/622829/), [roisin.gleeson, 699130](https://freesound.org/people/roisin.gleeson/sounds/699130/) | The diesel's idle (8-20 s) sped up 1.25 over the driving take's 40-450 Hz (36-50 s) as a 16 s exterior loop; the distant rumble low-passed with a ground echo |
| engine_cab | Interior_Truck-manual_Some_traffic_Noise.wav | [roisin.gleeson, 699130](https://freesound.org/people/roisin.gleeson/sounds/699130/) | Same 36-50 s driving take as the exterior, low-passed at 950 Hz and levelled for an enclosed cab as a 16 s loop |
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
