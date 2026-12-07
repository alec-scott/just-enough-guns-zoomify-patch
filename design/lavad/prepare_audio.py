"""The LAV-AD's own sounds (its hull, engine, tyres and turret drive are the LAV-25's: design/lav25/prepare_audio.py).

python -I design/lavad/prepare_audio.py

Writes sounds/vehicle/lavad/, played by CiwsAudio (the gun) and as the Stinger's fire sound (VehicleWeaponStats):
- gau12_fire.ogg: the GAU-12/U's firing loop up close, from a real F-35's GAU-22/A firing 181 rounds (Seidhepriest, CC0;
  the GAU-22 is the GAU-12's four-barrel derivative and fires the same 25 x 137 mm round). The steady 2 s of the burst,
  played at 0.8 speed so its buzz comes down from the GAU-22's 3,300 rounds a minute toward the LAV-AD's 1,800
  (RESEARCH-GAPS.md 5: slower than that takes the crack an octave too dark), its seam crossfaded.
- gau12_fire_stop.ogg: the same burst's last rounds and ring-out, at the same speed.
- gau12_fire_distant.ogg, gau12_fire_stop_distant.ogg: a rotary gun from far off, the C-RAM recorded at a distance with
  its echo (gurkenjaeger13, CC0; the HPJ-11's distant layer) at 0.85 speed for the smaller, slower gun, low-passed.
- gau12_spin_up.ogg, gau12_spin_down.ogg: an electrically driven rotary gun's motor winding up and running down (the
  Garwood M134G, rob762x51, CC0; the HPJ-11's) at 0.8 speed: the GAU-12's barrels are heavier.
- stinger_launch.ogg: a real US military rocket launch (qubodup, CC0, from US Government footage), its first launch:
  the eject motor's pop, the gap as the missile clears, the flight motor's ignition and roar fading over 5 s.

Levels by what is heard (design/ground-vehicles/presence.py, as the LAV-25's guns): loops by RMS, one-shots by their
loudest 100 ms. Every source page is checked for its CC0 licence (prepare_starts.source).
"""
from __future__ import annotations

import importlib.util
import json
from pathlib import Path

import numpy as np
from scipy import signal

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]


def _load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


S = _load("starts", ROOT / "design/ground-vehicles/prepare_starts.py")
P = _load("presence", ROOT / "design/ground-vehicles/presence.py")
RATE, sf = S.RATE, S.sf
OUT = S.SOUNDS / "lavad"

S.SOURCES.update({
    "gau22": ("Seidhepriest", "611449", "M61A2 Minigun"),
    "cram": ("gurkenjaeger13", "621817", "C-RAM - Firing (+ Echo).mp3"),
    "m134": ("rob762x51", "165042", "Minigun Burst Audio"),
    "launch": ("qubodup", "182794", "Rocket Launch.flac"),
})

CREDITS = """# LAV-AD sounds

Prepared by `design/lavad/prepare_audio.py` from public HQ previews of real recordings on Freesound (cut, re-speeded,
filtered, levelled; loops crossfaded at the seam); the script checks each source page carries the CC0 1.0 licence before
using it. The LAV-AD's engine, tyres, brakes and turret drive are the LAV-25's (`sounds/vehicle/lav25/CREDITS.md`).

| Asset | Recording | Author / source | Adaptation |
| --- | --- | --- | --- |
| gau12_fire, gau12_fire_stop | "M61A2 Minigun" (in fact an F-35's GAU-22/A 25 mm firing 181 rounds, as its description says) | [Seidhepriest, 611449](https://freesound.org/people/Seidhepriest/sounds/611449/) | The steady burst (0.9-2.9 s) looped, and its end with the ring-out; both at 0.8 speed |
| gau12_fire_distant, gau12_fire_stop_distant | "C-RAM - Firing (+ Echo).mp3" | [gurkenjaeger13, 621817](https://freesound.org/people/gurkenjaeger13/sounds/621817/) | The steady fire low-passed and looped, and its echo; at 0.85 speed |
| gau12_spin_up, gau12_spin_down | "Minigun Burst Audio" (the Garwood M134G demo) | [rob762x51, 165042](https://freesound.org/people/rob762x51/sounds/165042/) | The motor winding up before the first round and running down after the last; at 0.8 speed |
| stinger_launch | "Rocket Launch.flac" (US Government footage) | [qubodup, 182794](https://freesound.org/people/qubodup/sounds/182794/) | The first of its three launches (0.45-5.95 s): the eject pop, the flight motor's ignition and roar, faded |
"""


def band(data, low, high):
    return signal.sosfilt(signal.butter(3, [low, high], fs=RATE, btype="bandpass", output="sos"), data)


def lowpass(data, cut):
    return signal.sosfilt(signal.butter(4, cut, fs=RATE, btype="lowpass", output="sos"), data)


def loop(data, seam):
    """Closes the seam: the tail crossfaded (equal power) into the head."""
    n = round(seam * RATE)
    t = np.linspace(0, np.pi / 2, n)
    body, tail = data[:-n].copy(), data[-n:]
    body[:n] = body[:n] * np.sin(t) + tail * np.cos(t)
    return body


def seam_db(data):
    w = round(0.02 * RATE)
    head, tail = np.sqrt(np.mean(data[:w] ** 2)), np.sqrt(np.mean(data[-w:] ** 2))
    return round(float(20 * np.log10(max(head, 1e-9) / max(tail, 1e-9))), 2)


def main():
    gau22, cram, m134, launch = (S.source(k) for k in ("gau22", "cram", "m134", "launch"))
    cut, fade, slow = S.cut, S.fade, S.repitch
    near = band(slow(cut(gau22, 0.9, 2.0), 0.8), 50, 15000)
    clips = {
        # (signal, loop?, target dBFS: RMS for a loop, the loudest 100 ms for a one-shot)
        "gau12_fire": (loop(near, 0.15), True, -11.0),
        "gau12_fire_stop": (fade(band(slow(cut(gau22, 2.8, 1.76), 0.8), 50, 15000), 0.01, 1.0), False, -9.0),
        "gau12_fire_distant": (loop(lowpass(band(slow(cut(cram, 0.8, 2.4), 0.85), 40, 8000), 1300), 0.3), True, -14.0),
        "gau12_fire_stop_distant": (fade(lowpass(band(slow(cut(cram, 3.4, 1.9), 0.85), 40, 8000), 1300), 0.02, 1.8), False, -13.0),
        "gau12_spin_up": (fade(band(slow(cut(m134, 0.05, 0.72), 0.8), 60, 14000), 0.02, 0.12), False, -16.0),
        "gau12_spin_down": (fade(band(slow(cut(m134, 31.3, 1.08), 0.8), 60, 14000), 0.01, 0.6), False, -17.0),
        "stinger_launch": (fade(band(cut(launch, 0.45, 5.5), 40, 16000), 0.005, 2.5), False, -6.0),
    }
    OUT.mkdir(parents=True, exist_ok=True)
    report = {}
    for name, (data, looped, target) in clips.items():
        present = P.present(data, low_cut=55.0 if "distant" in name else 60.0, body_db=3.0)
        out = P.level(present, target) if looped else P.level_peak100(present, target)
        levels = P.check(name, out)
        path = OUT / f"{name}.ogg"
        S.write(path, out.astype(np.float32))
        decoded, _ = sf.read(path)
        report[name] = {"s": round(len(decoded) / RATE, 2), "peak": round(float(np.max(np.abs(decoded))), 3),
                        "loop_seam_db": seam_db(decoded) if looped else None, **levels}
    (OUT / "CREDITS.md").write_text(CREDITS, encoding="utf-8")
    (HERE / "audio-validation.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
