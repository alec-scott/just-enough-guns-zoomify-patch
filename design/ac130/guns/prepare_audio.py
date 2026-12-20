"""Build the AC-130H gun report sets (task 01a26970): near, distant and in-cabin layers per station, played by
GunReportAudio on the aircraft distance curve (speed-of-sound delay, near/far crossfade; guide section 7).

python -I design/superbwarfare-port/fetch_sbw.py build/ac130-sound-sources/sbw --pin 2026-11 --extra \
    sounds/vehicle/ac_130h/bofos_fire_1p_1.ogg sounds/vehicle/ac_130h/bofos_fire_1p_2.ogg \
    sounds/vehicle/ac_130h/bofos_fire_1p_3.ogg sounds/vehicle/ac_130h/bofos_fire_3p.ogg \
    sounds/vehicle/ac_130h/bofos_fire_far.ogg
python -I design/ac130/guns/prepare_audio.py

Sources (design/ac130/CREDITS.md, SOUND-SOURCES.md "Guns"): public-domain DVIDS clips in build/ac130-sound-sources/guns/
for the M61 and the 105 mm, the SBW team's Bofors takes for the 40 mm (no public-domain near or cabin Bofors exists).

The M61 fires a round a tick and every round sends a report, so its layers are grains: 70 ms from the steady middle of a
real burst with 15 ms edges, each followed by a quiet slice of the same burst's echo. Played a tick apart they overlap
into the continuous roar and ring out when the trigger is let go. The 105's distant layer is derived from its near report
(low-passed to what carries, softened attack, ground echoes), as the vehicle guns' are (design/vehicle-guns).
Writes the oggs to src/main/resources/assets/jeg/sounds/vehicle/ac130/guns/ and a check sheet to
design/ac130/review-guns/audio-checks.json (peak, clipping, speech-likeness and length of every cut).
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import numpy as np
from scipy import signal

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(HERE))
try:
    import soundfile as sf
except ImportError:
    sys.path.insert(0, str(ROOT / "build/audio-tools-local"))
    import soundfile as sf
import survey

SR = survey.SR
SOURCES = ROOT / "build/ac130-sound-sources"
OUT = ROOT / "src/main/resources/assets/jeg/sounds/vehicle/ac130/guns"
CHECKS = HERE.parent / "review-guns/audio-checks.json"


def fade(x, inn, out):
    x = x.copy()
    a, b = int(inn * SR), int(out * SR)
    if a:
        x[:a] *= np.sin(np.linspace(0, np.pi / 2, a)) ** 2
    if b:
        x[-b:] *= np.cos(np.linspace(0, np.pi / 2, b)) ** 2
    return x


def highpass(x, hz):
    return signal.sosfilt(signal.butter(4, hz, "highpass", fs=SR, output="sos"), x)


def normalise(x, peak):
    return x / (np.max(np.abs(x)) or 1.0) * peak


def grain(clip, at, tail_at, tail_gain):
    """A 70 ms slice of a burst at `at` (s into the clip) and a 0.5 s slice of its echo at `tail_at`, quietly behind."""
    body = fade(clip[int(at * SR):int((at + .1) * SR)], .015, .015)
    tail = fade(clip[int(tail_at * SR):int((tail_at + .5) * SR)], .03, .3) * tail_gain
    out = np.zeros(int(.085 * SR) + len(tail))
    out[:len(body)] += body
    start = int(.07 * SR)
    out[start:start + len(tail)] += tail
    return out


def distant(x):
    low = signal.sosfilt(signal.butter(4, 900.0, "lowpass", fs=SR, output="sos"), x)
    attack = int(.02 * SR)
    low[:attack] *= np.linspace(0.0, 1.0, attack)
    tail = np.zeros(len(low) + int(.9 * SR))
    tail[:len(low)] += low
    for delay, gain in ((.11, .45), (.23, .3), (.41, .18), (.62, .1)):
        start = int(delay * SR)
        tail[start:start + len(low)] += low * gain
    tail *= np.linspace(1.0, 0.0, len(tail)) ** .5
    return tail


def dvids(clip_id, start, end):
    return survey.decode(SOURCES / "guns" / f"{clip_id}.mp4", start, end)


def sbw(name):
    data, rate = sf.read(SOURCES / "sbw/sounds/vehicle/ac_130h" / name, always_2d=True)
    x = data.mean(axis=1)
    return signal.resample_poly(x, SR, rate) if rate != SR else x


def build():
    """(file stem, samples, source note) for every cut."""
    cuts = []
    # M61 near: the USS Boxer burst (DVIDS 462336), steady 15.0-16.6 s; its echo after the burst stops at 16.9 s.
    boxer = highpass(dvids(462336, 14.5, 17.8), 60)
    for i, at in enumerate((.62, .98, 1.41, 1.83), 1):
        cuts.append((f"20_fire_{i}", normalise(grain(boxer, at, 2.45, .35), .5), "DVIDS 462336 Phalanx M61A1 burst"))
    # M61 far: the USS Nimitz burst heard from farther back (DVIDS 943751), 68.2-70.6 s, wind cut below 150 Hz.
    nimitz = highpass(dvids(943751, 67.8, 71.8), 150)
    for i, at in enumerate((.6, 1.3, 2.0), 1):
        cuts.append((f"20_fire_distant_{i}", normalise(grain(nimitz, at, 2.9, .4), .45), "DVIDS 943751 Phalanx far burst"))
    # In the cabin: the AC-130U's GAU-12 heard inside the aircraft (DVIDS 355808), the only rotary gun recorded aboard
    # an AC-130, 1.0-4.5 s (the clip has edit gaps before 1.0 s).
    cabin = highpass(dvids(355808, 0.9, 4.6), 40)
    for i, at in enumerate((.4, 1.2, 2.1, 2.9), 1):
        cuts.append((f"20_fire_interior_{i}", normalise(grain(cabin, at, at + .15, .2), .5), "DVIDS 355808 GAU-12 in an AC-130U cabin"))

    # Bofors: the SBW team's takes (permission: design/superbwarfare-port/PERMISSION.md).
    cuts.append(("40_fire", normalise(sbw("bofos_fire_3p.ogg"), .8), "SBW bofos_fire_3p"))
    for i in (1, 2, 3):
        cuts.append((f"40_fire_interior_{i}", normalise(sbw(f"bofos_fire_1p_{i}.ogg"), .8), f"SBW bofos_fire_1p_{i}"))
    cuts.append(("40_fire_distant", normalise(sbw("bofos_fire_far.ogg"), .7), "SBW bofos_fire_far"))

    # 105 mm near: a night M119A2 report at JRTC (DVIDS 300503), 23.05 s, alone over a quiet bed; 3 s with its roll.
    m119 = highpass(dvids(300503, 23.0, 26.4), 30)
    near = fade(m119, .004, .8)
    cuts.append(("105_fire", normalise(near, .85), "DVIDS 300503 M119A2 report"))
    cuts.append(("105_fire_distant", normalise(distant(near), .7), "DVIDS 300503, derived distant"))
    # In the cabin: AC-130J 105 mm shots over the engine drone (DVIDS 826283), with breech and recoil.
    for i, at in enumerate((78.42, 84.40, 81.58), 1):
        shot = fade(highpass(dvids(826283, at, at + 2.2), 30), .004, .5)
        cuts.append((f"105_fire_interior_{i}", normalise(shot, .85), f"DVIDS 826283 AC-130J cabin shot at {at:.2f} s"))
    return cuts


def check(name, x, note):
    return dict(file=name + ".ogg", source=note, seconds=round(len(x) / SR, 3), peak=round(float(np.max(np.abs(x))), 3),
                clipped=int((np.abs(x) > .995).sum()), speech_likeness=round(survey.speechiness(x), 3) if len(x) > SR else None)


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    checks = []
    for name, x, note in build():
        sf.write(OUT / f"{name}.ogg", x.astype(np.float32), SR, format="OGG", subtype="VORBIS")
        checks.append(check(name, x, note))
    CHECKS.parent.mkdir(parents=True, exist_ok=True)
    CHECKS.write_text(json.dumps(checks, indent=1) + "\n")
    for row in checks:
        print(row)


if __name__ == "__main__":
    main()
