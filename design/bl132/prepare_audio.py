"""The BL-132's reports: the Mk42's own recordings made heavier (the user, 2026-12-08: the BL-132 should sound like the
other naval gun, only heavier).

python -I design/bl132/prepare_audio.py [comparison.wav]

Each Mk42 take (fire, fire_interior, fire_distant; SBW, used with permission) is slowed to a lower pitch (a bigger gun
and a slower, longer decay), given low-mid body where speakers play it (90-250 Hz, not sub-bass) and high-passed under
32 Hz. The Mk42 files are only read. The BL-132 fires four rounds 200 ms apart, so every take's gain leaves room for a
full salvo, each round a random take at a random report pitch (0.96-1.04) as the game plays them, to peak under -1 dBFS.
The crew takes are modelled as GunReportAudio plays them: each round eases the earlier ones' tails down by CREW_DUCK
over two ticks, so they sit about 5 dB above an unducked salvo's level (2026-12-09). The optional comparison is the Mk42
crew report, then the BL-132's at the same loudness, then a BL-132 salvo.
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import numpy as np
import pyloudnorm
import soundfile as sf
from scipy import signal

ROOT = Path(__file__).resolve().parents[2]
SOUNDS = ROOT / "src/main/resources/assets/jeg/sounds/vehicle"
MK42 = SOUNDS / "mk42"
OUT = SOUNDS / "bl132"
RATE = 44100
SPACING = 0.2
CEILING_DB = -1.0
# GunReportAudio.CREW_TAIL_DUCK: a crew report's tail when the same gun fires again (eased 0.6x a tick).
CREW_DUCK = 0.355
TICK = RATE // 20
# Three takes for each perspective: how far each is slowed (0.89 = 11 % lower).
SLOWING = (0.89, 0.86, 0.92)
PITCHES = np.linspace(0.96, 1.04, 33)


def db(value: float) -> float:
    return float(20 * np.log10(max(value, 1e-12)))


def bell(x: np.ndarray, hz: float, q: float, gain_db: float) -> np.ndarray:
    a = 10 ** (gain_db / 40)
    w = 2 * np.pi * hz / RATE
    alpha = np.sin(w) / (2 * q)
    b = [1 + alpha * a, -2 * np.cos(w), 1 - alpha * a]
    d = [1 + alpha / a, -2 * np.cos(w), 1 - alpha / a]
    return signal.lfilter(b, d, x, axis=0)


def slow(x: np.ndarray, factor: float) -> np.ndarray:
    up, down = round(1000 / factor), 1000
    return signal.resample_poly(x, up, down, axis=0)


def heavier(x: np.ndarray, factor: float, distant: bool) -> np.ndarray:
    y = slow(x, factor)
    y = signal.sosfilt(signal.butter(2, 32, "highpass", fs=RATE, output="sos"), y, axis=0)
    y = bell(y, 100 if distant else 120, 0.8, 4.0)
    y = bell(y, 230, 1.0, 2.5)
    if not distant:
        # Lift upper-mid presence so the shot cuts forward in the mix alongside its heavy body.
        y = bell(y, 1800, 0.8, 2.2)
        # The body under 200 Hz rings for most of a second and piles up under the next three rounds: it keeps its full
        # weight through the first 150 ms of each report, then eases down 6 dB by 500 ms.
        low = signal.sosfiltfilt(signal.butter(4, 200, "lowpass", fs=RATE, output="sos"), y, axis=0)
        t = np.arange(len(y)) / RATE
        ramp = np.interp(t, [0.15, 0.5], [1.0, 10 ** (-6 / 20)])[:, None]
        y = y - low + low * ramp
        # Ease the late tail slightly after 180 ms so 4-round exterior salvos (unducked) don't force single shots down.
        tail_ramp = np.interp(t, [0.16, 0.48], [1.0, 10 ** (-5.5 / 20)])[:, None]
        y = y * tail_ramp
        # Soft-limit brief single-sample spikes so each round sits forward in the mix without clipping a 4-round salvo.
        raw_peak = float(np.abs(y).max())
        if raw_peak > 1e-9:
            drive = 0.42 * raw_peak
            y = np.tanh(y / drive) * drive
    fade = int(0.04 * RATE)
    y[-fade:] *= np.linspace(1, 0, fade)[:, None]
    return y


def load(name: str) -> np.ndarray:
    x, rate = sf.read(MK42 / name, always_2d=True, dtype="float64")
    assert rate == RATE, (name, rate)
    return x


def pitched(x: np.ndarray, pitch: float) -> np.ndarray:
    return slow(x, pitch) if abs(pitch - 1) > 1e-6 else x


def duck_envelope(length: int, later: int, duck: float) -> np.ndarray:
    """A round's gain over time when {@code later} more rounds follow it, each ducking it (GunReportAudio.CrewReport)."""
    gain = np.ones(length)
    volume = 1.0
    step = int(SPACING * RATE)
    for t in range(TICK, length, TICK):
        target = duck ** min(t // step, later)
        volume = max(target, volume * 0.6)
        gain[t:t + TICK] = volume
    return gain


def salvo_peak(takes: list[np.ndarray], duck: float = 1.0) -> float:
    """The loudest of 3000 random four-round salvos, each round a random take at a random report pitch, as the game
    plays them (with the crew mix's duck, if any)."""
    rng = np.random.default_rng(132)
    step = int(SPACING * RATE)
    variants = [[pitched(t, p) for p in PITCHES] for t in takes]
    length = step * 3 + max(len(v) for row in variants for v in row)
    worst = 0.0
    for _ in range(3000):
        mix = np.zeros((length, takes[0].shape[1]))
        for i in range(4):
            v = variants[rng.integers(len(takes))][rng.integers(len(PITCHES))]
            mix[i * step:i * step + len(v)] += v * duck_envelope(len(v), 3 - i, duck)[:, None]
        worst = max(worst, float(np.abs(mix).max()))
    return worst


def measure(x: np.ndarray) -> dict:
    m = x.mean(axis=1)
    total = float(np.sum(m ** 2))
    share = lambda lo, hi: float(np.sum(signal.sosfilt(signal.butter(4, [lo, hi], "bandpass", fs=RATE, output="sos"), m) ** 2) / total)
    sub = float(np.sum(signal.sosfilt(signal.butter(4, 60, "lowpass", fs=RATE, output="sos"), m) ** 2) / total)
    w = int(0.1 * RATE)
    loud = max(float(np.sqrt(np.mean(m[i:i + w] ** 2))) for i in range(0, len(m) - w, w // 4))
    spectrum = np.abs(np.fft.rfft(m)) ** 2
    freqs = np.fft.rfftfreq(len(m), 1 / RATE)
    return {
        "seconds": round(len(m) / RATE, 2),
        "peak_db": round(db(float(np.abs(x).max())), 1),
        "loudest_100ms_db": round(db(loud), 1),
        "sub60": round(sub, 2),
        "body_90_250": round(share(90, 250), 2),
        "centroid_hz": round(float(np.sum(freqs * spectrum) / np.sum(spectrum))),
    }


def main() -> None:
    report = {}
    built = {}
    for source, names, distant in (
        ("fire.ogg", [f"fire_{i}.ogg" for i in (1, 2, 3)], False),
        ("fire_interior.ogg", [f"fire_interior_{i}.ogg" for i in (1, 2, 3)], False),
        ("fire_distant.ogg", ["fire_distant.ogg"], True),
    ):
        mk42 = load(source)
        takes = [heavier(mk42, f, distant) for f in SLOWING[:len(names)]]
        peak = salvo_peak(takes, CREW_DUCK if "interior" in source else 1.0) if not distant else max(float(np.abs(t).max()) for t in takes)
        gain = 10 ** (CEILING_DB / 20) / peak
        takes = [t * gain for t in takes]
        report[source] = {"mk42": measure(mk42), "gain_db": round(db(gain), 1),
                          "salvo_peak_db": round(db(peak * gain), 1)}
        for name, take in zip(names, takes):
            assert np.abs(take).max() < 1.0
            sf.write(OUT / name, take, RATE, format="OGG", subtype="VORBIS")
            back, _ = sf.read(OUT / name, always_2d=True)
            report[source][name] = measure(back)
            built[name] = back
    (Path(__file__).parent / "audio-validation.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report, indent=2))
    if len(sys.argv) > 1:
        comparison(built, Path(sys.argv[1]))


def comparison(built: dict, path: Path) -> None:
    meter = pyloudnorm.Meter(RATE)
    mk42 = load("fire_interior.ogg")
    bl = built["fire_interior_1.ogg"]
    target = -20.0
    level = lambda x: 10 ** ((target - meter.integrated_loudness(x)) / 20)
    gap = np.zeros((int(0.8 * RATE), 2))
    step = int(SPACING * RATE)
    takes = [built[f"fire_interior_{i}.ogg"] for i in (1, 2, 3, 1)]
    salvo = np.zeros((step * 3 + max(len(t) for t in takes), 2))
    for i, t in enumerate(takes):
        salvo[i * step:i * step + len(t)] += t
    bl_gain = level(bl)
    parts = [mk42 * level(mk42), gap, bl * bl_gain, gap, salvo * bl_gain]
    out = np.concatenate(parts)
    out *= min(1.0, 10 ** (-1 / 20) / np.abs(out).max())
    sf.write(path, signal.resample_poly(out, 160, 147, axis=0), 48000, subtype="PCM_24")
    starts = np.cumsum([0] + [len(p) for p in parts[:-1]]) / RATE
    print(f"comparison {path}: Mk42 crew 0:{starts[0]:05.2f}, BL-132 crew 0:{starts[2]:05.2f}, BL-132 salvo 0:{starts[4]:05.2f}")


if __name__ == "__main__":
    main()
