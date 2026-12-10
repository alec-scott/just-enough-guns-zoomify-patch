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
- gun/25mm (AP) and gun/25mm_he (HE-I): built from verified CC0 heavy cannon recordings (qubodup 175430 "Excalibur
  Howitzer Shot" + InMotionAudio 702245 "GUNArtl_69thFieldArtilleryGun01") layered with SBW's 30 mm autocannon report
  (vehicle/gun/30mm/fire.ogg, by permission). AP is pitched tighter for a sharper high-velocity crack + punch; HE-I is
  pitched deeper with heavier 55-180 Hz blast body. Crew interior stays full-band (gentle air shelf, no low-pass) with
  breech thump and mechanical crack; distant is a smooth diffuse low-passed roll.
- gun/m240 (7.62 mm coax): routed in sounds.json directly to the exact sentry / CH-47 side-gun report assets
  (vehicle/gun/door_gun/*).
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
import sys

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
    "excalibur": ("qubodup", "175430", "Excalibur Howitzer Shot"),
    "artl702245": ("InMotionAudio", "702245", "GUNArtl_69thFieldArtilleryGun01_InMotionAudio_FREESampleSunday.wav"),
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


def _hp(x, freq, order=4):
    return signal.sosfilt(signal.butter(order, freq, "highpass", fs=RATE, output="sos"), x)


def _lp(x, freq, order=3):
    return signal.sosfilt(signal.butter(order, freq, "lowpass", fs=RATE, output="sos"), x)


def _bp(x, lo, hi, order=2):
    return signal.sosfilt(signal.butter(order, [lo, hi], "bandpass", fs=RATE, output="sos"), x)


def _peaking(x, freq, gain_db, q=0.9):
    a = 10 ** (gain_db / 40.0)
    w = 2 * np.pi * freq / RATE
    alpha = np.sin(w) / (2 * q)
    b = np.array([1 + alpha * a, -2 * np.cos(w), 1 - alpha * a])
    den = np.array([1 + alpha / a, -2 * np.cos(w), 1 - alpha / a])
    return signal.lfilter(b / den[0], den / den[0], x)


def _highshelf(x, freq, gain_db, s=0.8):
    a = 10 ** (gain_db / 40.0)
    w = 2 * np.pi * freq / RATE
    cosw = np.cos(w)
    alpha = np.sin(w) / 2 * np.sqrt((a + 1 / a) * (1 / s - 1) + 2)
    sqa = 2 * np.sqrt(a) * alpha
    b = np.array([
        a * ((a + 1) + (a - 1) * cosw + sqa),
        -2 * a * ((a - 1) + (a + 1) * cosw),
        a * ((a + 1) + (a - 1) * cosw - sqa),
    ])
    den = np.array([
        (a + 1) - (a - 1) * cosw + sqa,
        2 * ((a - 1) - (a + 1) * cosw),
        (a + 1) - (a - 1) * cosw - sqa,
    ])
    return signal.lfilter(b / den[0], den / den[0], x)


def _fade_edges(x, fade_in_s=0.001, fade_out_s=0.06):
    y = x.copy()
    ni = min(len(y), int(fade_in_s * RATE))
    no = min(len(y), int(fade_out_s * RATE))
    if ni > 1:
        y[:ni] *= np.linspace(0.0, 1.0, ni)
    if no > 1:
        y[-no:] *= np.linspace(1.0, 0.0, no) ** 1.5
    return y


def _level_gun(x, target_db, ceiling):
    y = x * 10 ** ((target_db - P.loudest(x)) / 20.0)
    return P.limit(y, ceiling=ceiling, knee=ceiling * 0.70)


def _diffuse_distant(x, hp_freq, lp_freq, tail_s, decay_tau, seed):
    """Smooth outdoor distant report: low-passed, softened attack, dense diffuse ground roll (no stutter slapback)."""
    low = _lp(_hp(x, hp_freq, 3), lp_freq, 3)
    att = min(len(low), int(0.014 * RATE))
    if att > 1:
        low[:att] *= np.linspace(0.0, 1.0, att)
    ir_len = int(tail_s * RATE)
    rng = np.random.default_rng(seed)
    t = np.arange(ir_len) / RATE
    ir = rng.standard_normal(ir_len) * np.exp(-t / decay_tau) * np.clip((t - 0.015) / 0.06, 0.0, 1.0)
    ir = _lp(_hp(ir, max(55.0, hp_freq), 2), lp_freq * 0.85, 2)
    ir /= np.sqrt(np.sum(ir ** 2)) + 1e-12
    tail = signal.fftconvolve(low, ir)[:len(low) + ir_len]
    out = np.zeros_like(tail)
    out[:len(low)] += low
    out += tail * 0.65
    return _fade_edges(out, 0.004, 0.20)


def _align_onset(x, pre_ms=3.0):
    k = max(1, int(0.002 * RATE))
    env = np.convolve(np.abs(x), np.ones(k) / k, "same")
    onset = int(np.argmax(env >= 0.20 * env.max()))
    pre = int(pre_ms * 0.001 * RATE)
    if onset > pre:
        return x[onset - pre:]
    return np.pad(x, (pre - onset, 0))


def _pitch_shift(x, ratio):
    idx = np.arange(0, len(x) - 1, ratio)
    return np.interp(idx, np.arange(len(x)), x)


def _norm_l100(x):
    return x / (10 ** (P.loudest(x) / 20.0) + 1e-12)


def _hull_resonance(x, hp_freq, lp_freq, decay_tau, seed, pre_delay_s=0.012):
    """Dense low-frequency damped cabin/barrel resonance that extends body sustain without smearing attack."""
    n = len(x)
    rng = np.random.default_rng(seed)
    t = np.arange(n) / RATE
    ir = rng.standard_normal(n) * np.exp(-np.maximum(0.0, t - pre_delay_s) / decay_tau)
    ir *= np.clip((t - pre_delay_s) / 0.035, 0.0, 1.0)
    ir = _lp(_hp(ir, hp_freq, 2), lp_freq, 3)
    ir /= np.sqrt(np.sum(ir ** 2)) + 1e-12
    tail = signal.fftconvolve(_lp(_hp(x, hp_freq, 2), lp_freq * 1.15, 2), ir)[:n]
    return tail


def _build_heavy_25mm(excal, artl, sbw30, pitch, dur_s, body_hz, body_db, crack_hz, crack_db,
                      dist_lp_hz, seed, int_dur_s=0.46, int_tau=0.10, ext_tau=None,
                      hp_hz=45.0, res_mix_ext=0.0, res_mix_int=0.0, res_tau=0.28,
                      dist_tail_s=0.80, dist_tau=0.22):
    n = int(dur_s * RATE)
    t = np.arange(n) / RATE

    e = _pitch_shift(excal, pitch)
    a = _pitch_shift(artl, pitch)
    b = _pitch_shift(sbw30, pitch * 1.06)

    def fit(sig):
        return np.pad(sig, (0, max(0, n - len(sig))))[:n]

    e_n = _norm_l100(_hp(fit(e), hp_hz, 4))
    a_n = _norm_l100(_hp(fit(a), hp_hz, 4))
    b_n = _norm_l100(_hp(fit(b), hp_hz, 4))

    # Controlled decay so 200 RPM (300 ms) bursts hit hard on every round without stacking into clipping.
    if ext_tau is None:
        ext_tau = 0.145 if dur_s <= 0.70 else 0.21
    env_ext = np.where(t < 0.065, 1.0, np.exp(-(t - 0.065) / ext_tau))
    raw_ext = (0.48 * e_n + 0.34 * a_n + 0.42 * b_n) * env_ext
    low_rumble = np.tanh(_bp(raw_ext, max(38.0, hp_hz), 220.0, 2) * 2.0) * 0.36
    if res_mix_ext > 0.0:
        low_rumble = low_rumble + _hull_resonance(raw_ext, max(55.0, hp_hz), 260.0, res_tau, seed + 101) * res_mix_ext
    snap = _hp(0.6 * e_n + 0.5 * b_n, 1500.0, 3) * np.exp(-t / 0.022) * 0.45
    ext = _hp(raw_ext + low_rumble + snap, hp_hz, 4)
    ext = _peaking(ext, body_hz, body_db, 0.9)
    ext = _peaking(ext, 430.0, -2.5, 1.1)
    ext = _peaking(ext, crack_hz, crack_db, 0.8)
    ext = _level_gun(_fade_edges(ext, 0.001, 0.11 if dur_s > 0.95 else 0.09), -7.6, ceiling=0.68)

    # Full-band crew interior (gentle air shelf, NO low-pass) so it stays impactful and never muffled.
    ni = min(n, int(int_dur_s * RATE))
    ti = np.arange(ni) / RATE
    env_int = np.where(ti < 0.048, 1.0, np.exp(-(ti - 0.048) / int_tau))
    raw_int = (0.44 * e_n[:ni] + 0.44 * a_n[:ni] + 0.40 * b_n[:ni]) * env_int
    int_body = _peaking(_peaking(_hp(raw_int, hp_hz, 4), 430.0, -3.2, 1.1), crack_hz, crack_db * 0.7, 0.8)
    int_body = _highshelf(int_body, 8500.0, -2.5, 0.8)
    int_thump = np.tanh(_bp(raw_int, max(52.0, hp_hz), 210.0, 2) * 2.2) * 0.46
    if res_mix_int > 0.0:
        int_thump = int_thump + _hull_resonance(raw_int, max(58.0, hp_hz), 300.0, res_tau, seed + 202) * res_mix_int
    int_clack = _hp(b_n[:ni], 1500.0, 3) * np.exp(-ti / 0.018) * 0.42
    intr = _hp(int_body + int_thump + int_clack, hp_hz, 4)
    intr = _peaking(intr, body_hz * 0.96, body_db + 0.5, 0.9)
    intr = _level_gun(_fade_edges(intr, 0.001, 0.10 if int_dur_s > 0.90 else 0.07), -8.0, ceiling=0.66)

    dist = _level_gun(_diffuse_distant(raw_ext, hp_freq=max(44.0, hp_hz - 4.0), lp_freq=dist_lp_hz,
                                       tail_s=dist_tail_s, decay_tau=dist_tau, seed=seed),
                      -9.2, ceiling=0.64)
    return {"fire": ext, "fire_interior": intr, "fire_distant": dist}


def build_guns():
    excal = _align_onset(S.source("excalibur"), 3.0)
    artl = _align_onset(S.source("artl702245"), 3.0)
    sbw30_data, sbw30_sr = S.sf.read(SOUNDS / "gun/30mm/fire.ogg", always_2d=True)
    sbw30 = np.mean(sbw30_data, axis=1).astype(np.float64)
    if sbw30_sr != RATE:
        g = np.gcd(RATE, sbw30_sr)
        sbw30 = signal.resample_poly(sbw30, RATE // g, sbw30_sr // g)
    sbw30 = _align_onset(sbw30, 3.0)

    return {
        # APDS-T: sharper high-velocity sabot crack + heavy autocannon punch
        "25mm": _build_heavy_25mm(excal, artl, sbw30, pitch=1.08, dur_s=0.66, body_hz=115.0, body_db=2.8,
                                  crack_hz=2600.0, crack_db=4.2, dist_lp_hz=860.0, seed=31),
        # HE-I (second LAV-25 gun): deep low-body cannon boom with long armored cabin/hull resonance
        "25mm_he": _build_heavy_25mm(excal, artl, sbw30, pitch=0.62, dur_s=1.12, body_hz=74.0, body_db=5.8,
                                     crack_hz=1250.0, crack_db=1.4, dist_lp_hz=480.0, seed=37,
                                     int_dur_s=1.05, int_tau=0.19, ext_tau=0.22, hp_hz=48.0,
                                     res_mix_ext=0.10, res_mix_int=0.12, res_tau=0.28,
                                     dist_tail_s=1.05, dist_tau=0.28),
    }


def main():
    guns_only = "--guns-only" in sys.argv[1:]
    val_path = HERE / "audio-validation.json"
    existing = json.loads(val_path.read_text(encoding="utf-8")) if guns_only and val_path.exists() else {}
    report = existing.get("syllabic", {})
    engine_seconds = existing.get("seconds", {})
    levels = dict(existing.get("levels", {}))

    if not guns_only:
        ltl, hill, blower, humvee = (S.source(k) for k in ("ltl", "hill", "blower", "humvee"))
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
        targets = {"engine_start": -18.0, "engine_start_cab": -19.0, "engine_stop": -19.0, "engine_stop_cab": -21.0,
                   "engine_idle": -19.5, "engine_cab_idle": -20.0, "engine_load": -14.0, "engine_cab": -14.5,
                   "engine_distant": -14.5}
        OUT.mkdir(parents=True, exist_ok=True)
        for name, data in files.items():
            cut_at = 45.0 if name.startswith("engine_distant") else 55.0
            out = P.level(P.present(data, low_cut=cut_at), targets[name])
            if name.startswith(("engine_start", "engine_stop")):
                out = S.fade(out, 0.0, 0.05)
            levels[name] = P.check(name, out)
            S.write(OUT / f"{name}.ogg", out.astype(np.float32))
        engine_seconds = {k: round(len(v) / RATE, 2) for k, v in files.items()}

    guns = build_guns()
    for gun, layers in guns.items():
        (SOUNDS / "gun" / gun).mkdir(parents=True, exist_ok=True)
        for layer, out in layers.items():
            levels[f"{gun}/{layer}"] = P.check(f"{gun}/{layer}", out)
            S.write(SOUNDS / "gun" / gun / f"{layer}.ogg", out.astype(np.float32))
    gun_seconds = {f"{g}/{l}": round(len(d) / RATE, 2) for g, ls in guns.items() for l, d in ls.items()}
    val_path.write_text(json.dumps(
        {"syllabic": report, "catch_seconds": CATCH, "seconds": engine_seconds,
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
| gun/25mm, gun/25mm_he | Excalibur Howitzer Shot; GUNArtl_69thFieldArtilleryGun01_InMotionAudio_FREESampleSunday.wav; SBW 30 mm autocannon (`vehicle/gun/30mm/fire.ogg`, by permission) | [qubodup, 175430](https://freesound.org/people/qubodup/sounds/175430/), [InMotionAudio, 702245](https://freesound.org/people/InMotionAudio/sounds/702245/), SBW `PERMISSION.md` | Layered heavy autocannon reports with warm 50-220 Hz punch and clip-free 200 RPM burst decay: `25mm` (AP) pitched tighter for high-velocity crack; `25mm_he` (HE-I) pitched deeper with heavier blast body; full-band armored-turret interior (no low-pass) and diffuse distant rolls |
| gun/m240 | CH-47 side-gun / sentry report (`vehicle/gun/door_gun/*`) | see `../gun/door_gun/CREDITS.md` | Routed in `sounds.json` directly to the exact sentry / CH-47 side-gun firing audio (`jeg:vehicle/gun/door_gun/*`) |

No asset carries a human voice (syllabic modulation in `design/lav25/audio-validation.json`). Tyres are the shared
gravel recording (`../tyres/CREDITS.md`); turret traverse and elevation are the shared `../movement/` loops.

License: [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/).
""", encoding="utf-8")
    print(engine_seconds, gun_seconds)


if __name__ == "__main__":
    main()
