"""The LAV-25's (and, next, the LAV-AD's) own sounds: engine, start and stop, cab, and the 25 mm and 7.62 mm reports.

python -I design/lav25/prepare_audio.py

Every source is a CC0 recording on Freesound whose page is checked for the CC0 licence before use
(prepare_starts.source, cached under build/ground-vehicle-sources/). None is the LAV-150's or the BMP-2's engine
(guide section 7, "Each tank its own engine"): the LAV-150 starts from kyles' 629939 and stops on YellowJacketStudios'
435667; the BMP-2 from roboroo's 436793 and qubodup's 182793.

Engine (the real 6V53T, a two-stroke Detroit with a blower whine, has no CC0 recording; RESEARCH.md section 8):
- engine_start, engine_start_cab: YellowJacketStudios' Ford LTL 9000 cold start (435656): the starter and the catch.
- engine_idle, engine_cab_idle: its steady idle, a 16 s loop that varies; the cab one muffled as the others'.
- engine_stop, engine_stop_cab: that idle running down (not the same truck's own shutdown, which is the LAV-150's).
- engine_load: kyles' heavy truck working up a hill at sustained revs (637914) with the blower-like whine of his dump
  truck pulling (637503) laid over it, a 16 s loop.
- engine_cab: qubodup's Humvee interior drive (160357), the steady stretch, an 18 s loop: a real armoured vehicle's cab.
- engine_distant: the load loop low-passed to the rumble that carries, with a ground echo.
Guns (GunReportAudio: fire, fire_interior, fire_distant; design/vehicle-guns/prepare_audio.py):
- gun/25mm: qubodup's real LAV-25 M242 three-shot burst (854186), one shot cut out of it, a breech-thump interior take
  and a ground-echo distant take. gun/m240: qubodup's M240 burst (854346), one shot; distant take from the real
  distant M240 (854635).
Voices: each cut stretch is measured for syllabic modulation in the speech band (printed and kept in
audio-validation.json; under 0.2 passes). Please listen as well.

Levels (2026-12-03, the user: "no sound effects for shooting, no driving sounds"): every file goes through
design/ground-vehicles/presence.py, high-passed under the speakers' range with its body lifted, and levelled by what is
heard (the loops by RMS, the reports by their loudest 100 ms) instead of by peak. Before, the working loop sat 10 dB under
the idle, so pulling away got quieter, and the interior reports were nearly all sub-bass (the M240's 89 % under 60 Hz, from
a low-passed noise tail), which most speakers don't play. The levels and sub-bass shares are in audio-validation.json.
"""
from __future__ import annotations

import importlib.util
import json
from pathlib import Path

import numpy as np
from scipy import signal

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
    "ltl": ("YellowJacketStudios", "435656", "FORD LTL 9000_engine start and idle.wav"),
    "hill": ("kyles", "637914", "truck big diesel engine work up a hill sustained rev and pass by2.flac"),
    "blower": ("kyles", "637503", "dump truck pass close heavy mid frequency diesel engine doppler.flac"),
    "humvee": ("qubodup", "160357", "Humvee - Truck Driving Inside Convoy Assault Ops"),
    "m242": ("qubodup", "854186", "Autocannon Three Shot Burst"),
    "m240": ("qubodup", "854346", "Machine Gun 6 Shot Burst"),
    "m240_far": ("qubodup", "854635", "Distant Machine Gun Firing"),
})
SOUNDS = ROOT / "src/main/resources/assets/jeg/sounds/vehicle"
OUT = SOUNDS / "lav25"
RATE = S.RATE
CATCH = 2.0  # seconds into engine_start (GroundVehicleSounds.startCatchTicks 40): the take's level jumps at 2.0 s


def syllabic(x):
    b, a = signal.butter(4, [300 / (RATE / 2), 3400 / (RATE / 2)], "band")
    env = np.abs(signal.hilbert(signal.lfilter(b, a, x)))
    env = signal.resample_poly(env, 1, RATE // 100)
    f, p = signal.welch(env - env.mean(), fs=100, nperseg=min(256, len(env)))
    return float(p[(f >= 3) & (f <= 7)].sum() / max(p[(f > 0.5) & (f < 20)].sum(), 1e-12))


def onsets(x, count, gap=0.12):
    """Sample indices of the first {count} shots: peaks of the rectified signal's 2 ms envelope above 35 % of the loudest."""
    k = int(0.002 * RATE)
    env = np.convolve(np.abs(x), np.ones(k) / k, "same")
    limit = 0.35 * env.max()
    found, i = [], 0
    while i < len(env) and len(found) < count:
        if env[i] >= limit:
            found.append(i)
            i += int(gap * RATE)
        else:
            i += 1
    return found


def shot(take, index, length, pre=0.012):
    """One shot of a burst: from just before its onset for {length} s, or to the next shot if that comes first."""
    marks = onsets(take, index + 2)
    start = max(0, marks[index] - int(pre * RATE))
    end = start + int(length * RATE)
    if len(marks) > index + 1:
        end = min(end, marks[index + 1] - int(0.004 * RATE))
    return take[start:end].copy()


def with_tail(x, seconds):
    """A short ring-out after the cut, so a shot cut from a burst doesn't end on its neighbour's crack."""
    out = np.concatenate([x, np.zeros(int(seconds * RATE))])
    tail = np.convolve(np.random.default_rng(3).standard_normal(int(seconds * RATE)),
                       np.exp(-np.arange(int(0.05 * RATE)) / (0.012 * RATE)), "same")
    # The smoothed noise is itself a rumble under 15 Hz: keep only its audible ring.
    tail = S.highpass(tail, 300.0)
    tail *= 1.0 / max(1e-9, np.sqrt(np.mean(tail ** 2)))
    out[len(x):] += tail * np.abs(x[-int(0.01 * RATE):]).mean() * 0.8 * np.linspace(1, 0, len(tail)) ** 2
    return out


def interior(x):
    """What the crew hears: the crack dulled by the hull (above about 2 kHz), the breech's thump under it, a short ring
    off the steel. Not the 700 Hz low-pass it was: that left only a thump most speakers can't play."""
    body = S.lowpass(x, 2200.0)
    thump = S.lowpass(x, 180.0) * 0.5
    return A.echo(body + thump)[: len(x) + int(0.2 * RATE)]


def distant(x):
    """From far off: the highs gone, the attack softened, the report rolling back off the ground."""
    low = S.lowpass(x, 900.0)
    attack = int(0.02 * RATE)
    low[:attack] *= np.linspace(0.0, 1.0, attack)
    out = np.zeros(len(low) + int(0.9 * RATE))
    out[:len(low)] += low
    for delay, gain in ((.11, .45), (.23, .3), (.41, .18), (.62, .1)):
        s = int(delay * RATE)
        out[s:s + len(low)] += low * gain
    out *= np.linspace(1.0, 0.0, len(out)) ** .5
    return out


def main():
    ltl, hill, blower, humvee = (S.source(k) for k in ("ltl", "hill", "blower", "humvee"))
    m242, m240, m240_far = (S.source(k) for k in ("m242", "m240", "m240_far"))
    cuts = {
        "start": S.cut(ltl, 0.0, 6.0),
        "idle": S.cut(ltl, 36.0, 18.0),
        "hill": S.cut(hill, 10.0, 14.0),
        "blower": S.cut(blower, 10.0, 14.0),
        "cab": S.cut(humvee, 90.0, 24.0),
    }
    report = {name: round(syllabic(x), 3) for name, x in cuts.items()}
    print("syllabic", report)

    idle_loop = A.varying_loop(S.highpass(cuts["idle"]), 16.0, 21)
    hill_hp = S.highpass(cuts["hill"])
    blower_hp = S.highpass(cuts["blower"])
    n = min(len(hill_hp), len(blower_hp))
    # The hill climb carries the load; the dump truck's mid-high whine goes over it quietly (the blower's note).
    load = hill_hp[:n] + 0.45 * S.lowpass(blower_hp[:n], 3500.0)
    load_loop = A.varying_loop(load, 16.0, 22)
    cab_loop = A.varying_loop(S.highpass(cuts["cab"]), 18.0, 23)
    files = {
        "engine_start": S.fade(S.level(S.highpass(cuts["start"]), 0.16), 0.02, 0.6),
        "engine_start_cab": S.fade(S.level(S.lowpass(S.highpass(cuts["start"]), S.CAB_CUTOFF), 0.12), 0.02, 0.6),
        "engine_stop": S.level(S.rundown(S.cut(idle_loop, 4.0, 3.0)), 0.14),
        "engine_stop_cab": S.level(S.lowpass(S.rundown(S.cut(idle_loop, 4.0, 3.0)), S.CAB_CUTOFF), 0.1),
        "engine_idle": idle_loop,
        "engine_cab_idle": S.lowpass(idle_loop, S.CAB_CUTOFF),
        "engine_load": load_loop,
        "engine_cab": cab_loop,
        "engine_distant": A.echo(A.lowpass(load_loop, 450.0)),
    }
    # Heard levels (RMS dBFS after presence, so without the sub-bass that filled the old RMS): the working engine 5 dB over
    # the idle, as the LAV-150 is heard (its idle
    # -17, its working loop -11.6); the cab's driving take over its idle; the distant rumble carrying.
    targets = {"engine_start": -18.0, "engine_start_cab": -19.0, "engine_stop": -19.0, "engine_stop_cab": -21.0,
               "engine_idle": -19.5, "engine_cab_idle": -20.0, "engine_load": -14.0, "engine_cab": -14.5,
               "engine_distant": -14.5}
    OUT.mkdir(parents=True, exist_ok=True)
    levels = {}
    for name, data in files.items():
        cut_at = 45.0 if name.startswith("engine_distant") else 55.0
        out = P.level(P.present(data, low_cut=cut_at), targets[name])
        if name.startswith(("engine_start", "engine_stop")):
            out = S.fade(out, 0.0, 0.05)
        levels[name] = P.check(name, out)
        S.write(OUT / f"{name}.ogg", out.astype(np.float32))

    guns = {}
    near = with_tail(S.highpass(shot(m242, 0, 1.4), 60.0), 0.5)
    guns["25mm"] = {"fire": near, "fire_interior": interior(near), "fire_distant": distant(near)}
    near = with_tail(S.highpass(shot(m240, 1, 0.5), 60.0), 0.25)
    far = S.highpass(shot(m240_far, 0, 0.8), 60.0)
    guns["m240"] = {"fire": near, "fire_interior": interior(near), "fire_distant": distant(far) if len(far) > 2000 else distant(near)}
    # Loudest 100 ms (dBFS): as loud as the 30 mm's (-8) near, the crew's take as loud; the distant one a little under.
    # The coax 3 dB under the cannon: its rounds come ten a second and stack (a burst peaked the mix at 0 dBFS in game).
    gun_targets = {"fire": -7.0, "fire_interior": -7.0, "fire_distant": -9.0}
    gun_offset = {"25mm": 0.0, "m240": -3.0}
    for gun, layers in guns.items():
        for layer, data in layers.items():
            out = P.level_peak100(P.present(data, low_cut=60.0, body_db=3.0), gun_targets[layer] + gun_offset[gun])
            levels[f"{gun}/{layer}"] = P.check(f"{gun}/{layer}", out)
            S.write(SOUNDS / "gun" / gun / f"{layer}.ogg", out.astype(np.float32))
    gun_seconds = {f"{g}/{l}": round(len(d) / RATE, 2) for g, ls in guns.items() for l, d in ls.items()}
    (HERE / "audio-validation.json").write_text(json.dumps(
        {"syllabic": report, "catch_seconds": CATCH, "seconds": {k: round(len(v) / RATE, 2) for k, v in files.items()},
         "gun_seconds": gun_seconds, "levels": levels}, indent=2) + "\n", encoding="utf-8")
    (OUT / "CREDITS.md").write_text("""# LAV-25 sound assets

Prepared by `design/lav25/prepare_audio.py` from public HQ previews of real recordings on Freesound; the script checks
each source page carries the CC0 1.0 licence before using it. Author links are kept as a courtesy. No CC0 recording of
the real 6V53T (a two-stroke Detroit Diesel) exists; the engine is a real heavy truck diesel, chosen not to be the
LAV-150's or the BMP-2's.

| Asset | Recording | Author / source | Adaptation |
| --- | --- | --- | --- |
| engine_start, engine_start_cab | FORD LTL 9000_engine start and idle.wav | [YellowJacketStudios, 435656](https://freesound.org/people/YellowJacketStudios/sounds/435656/) | The starter and the catch (0-6 s, the catch at 2.0 s); the cab version muffled |
| engine_idle, engine_cab_idle, engine_stop, engine_stop_cab | the same take (36-54 s) | as above | The idle as a 16 s loop that varies; muffled for the cab; the stop is that idle running down |
| engine_load, engine_distant | truck big diesel engine work up a hill sustained rev and pass by2.flac; dump truck pass close heavy mid frequency diesel engine doppler.flac | [kyles, 637914](https://freesound.org/people/kyles/sounds/637914/), [kyles, 637503](https://freesound.org/people/kyles/sounds/637503/) | The hill climb at sustained revs with the dump truck's mid-high whine (the blower's note) quietly over it, a 16 s loop; the distant rumble low-passed with a ground echo |
| engine_cab | Humvee - Truck Driving Inside Convoy Assault Ops | [qubodup, 160357](https://freesound.org/people/qubodup/sounds/160357/) | A real armoured vehicle's cab (90-114 s, the stretch least like speech) as an 18 s loop |
| gun/25mm | Autocannon Three Shot Burst (a real LAV-25's M242) | [qubodup, 854186](https://freesound.org/people/qubodup/sounds/854186/) | One shot cut from the burst with a short ring; the interior take keeps the thump; the distant take is low-passed (900 Hz) with a ground echo |
| gun/m240 | Machine Gun 6 Shot Burst; Distant Machine Gun Firing (real M240s) | [qubodup, 854346](https://freesound.org/people/qubodup/sounds/854346/), [qubodup, 854635](https://freesound.org/people/qubodup/sounds/854635/) | One shot cut from the burst; the distant take from the real distant recording |

No asset carries a human voice (syllabic modulation in `design/lav25/audio-validation.json`). Tyres are the shared
gravel recording (`../tyres/CREDITS.md`); turret traverse and elevation are the shared `../movement/` loops.

License: [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/).
""", encoding="utf-8")
    print({k: round(len(v) / RATE, 2) for k, v in files.items()}, gun_seconds)


if __name__ == "__main__":
    main()
