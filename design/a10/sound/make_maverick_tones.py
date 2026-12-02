"""Synthesises the A-10 Maverick lock tones (order 2026-12-01-maverick-lock-tone), so they can be retuned.

  maverick_seek_beep.ogg  one cockpit seeker beep: a clean tone with a faint 2nd harmonic, soft attack, no click
  maverick_lock_tone.ogg  the locked tone: a steady higher tone whose length is a whole number of cycles, so it loops
                          with no seam while the missile is locked

Both are mono, 44.1 kHz, static (not streamed). Retune by editing the numbers below and running:

    python -I design/a10/sound/make_maverick_tones.py [--out DIR] [--report FILE]

--out defaults to src/main/resources/assets/jeg/sounds/vehicle/a10. Needs numpy and soundfile (this workspace's
build/audio-tools-local copy is used when the package is not installed, as design/bulldozer/prepare_audio.py does).
The --report text puts the new tones beside the radar-warning files they must not be mistaken for.
"""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
try:
    import soundfile as sf
except ImportError:
    sys.path.insert(0, str(ROOT / "build/audio-tools-local"))
    import soundfile as sf

RATE = 44100

# ---- The numbers to retune.
BEEP_HZ = 1000.0          # the fundamental; the RWR "locking" has its tone at ~1120 Hz over a 230 Hz buzz, so stay clear of it
BEEP_HARMONIC = 0.12      # 2nd harmonic (2 kHz), relative level: the faint overtone of a real cockpit tone
BEEP_MS = 70.0            # 60-80 ms
BEEP_ATTACK_MS = 6.0      # raised-cosine in, so there is no click
BEEP_RELEASE_MS = 14.0    # raised-cosine out
BEEP_PEAK = 0.5           # linear full scale; the instance volume sets the rest

LOCK_HZ = 1700.0          # the steady locked tone (1.5-1.8 kHz); the RWR files have nothing up here
LOCK_HARMONIC = 0.08
LOCK_SECONDS = 0.5        # LOCK_HZ * LOCK_SECONDS must be a whole number of cycles for a seamless loop
LOCK_FADE_MS = 0.0        # none: a loop must start and end at the same phase (it does, by construction)
LOCK_PEAK = 0.4


def raised_cosine(n: int, rising: bool) -> np.ndarray:
    ramp = 0.5 - 0.5 * np.cos(np.pi * np.arange(n) / max(1, n - 1))
    return ramp if rising else ramp[::-1]


def beep() -> np.ndarray:
    n = int(round(RATE * BEEP_MS / 1000.0))
    t = np.arange(n) / RATE
    wave = np.sin(2 * np.pi * BEEP_HZ * t) + BEEP_HARMONIC * np.sin(2 * np.pi * 2 * BEEP_HZ * t + 0.6)
    env = np.ones(n)
    a = int(round(RATE * BEEP_ATTACK_MS / 1000.0))
    r = int(round(RATE * BEEP_RELEASE_MS / 1000.0))
    env[:a] = raised_cosine(a, True)
    env[n - r:] = raised_cosine(r, False)
    wave = wave * env
    return (wave / np.max(np.abs(wave)) * BEEP_PEAK).astype(np.float32)


def lock_tone() -> np.ndarray:
    cycles = LOCK_HZ * LOCK_SECONDS
    assert abs(cycles - round(cycles)) < 1e-9, "LOCK_HZ * LOCK_SECONDS must be a whole number of cycles for a seamless loop"
    n = int(round(RATE * LOCK_SECONDS))
    t = np.arange(n) / RATE
    wave = np.sin(2 * np.pi * LOCK_HZ * t) + LOCK_HARMONIC * np.sin(2 * np.pi * 2 * LOCK_HZ * t)
    # 2*LOCK_HZ*LOCK_SECONDS is also a whole number, so both partials end where they began.
    return (wave / np.max(np.abs(wave)) * LOCK_PEAK).astype(np.float32)


def describe(name: str, data: np.ndarray, rate: int) -> str:
    mono = data.mean(axis=1) if data.ndim > 1 else data
    spectrum = np.abs(np.fft.rfft(mono * np.hanning(len(mono))))
    freqs = np.fft.rfftfreq(len(mono), 1.0 / rate)
    peaks = []
    for i in np.argsort(spectrum)[::-1]:
        if all(abs(freqs[i] - p) > 60 for p in peaks):
            peaks.append(freqs[i])
        if len(peaks) == 4:
            break
    envelope = np.abs(mono)
    bins = 40
    chunk = max(1, len(envelope) // bins)
    top = max(1e-9, envelope.max())
    bars = "".join(" .:-=+*#%@"[min(9, int(envelope[i:i + chunk].max() / top * 9.99))] for i in range(0, chunk * bins, chunk))
    centroid = float((spectrum * freqs).sum() / spectrum.sum())
    return "%-22s %.3f s  peak %.2f  rms %.3f  strongest Hz %s  centroid %d Hz\n%22s |%s|" % (
        name, len(mono) / rate, envelope.max(), float(np.sqrt((mono ** 2).mean())),
        [int(round(p)) for p in peaks], int(centroid), "", bars)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default=str(ROOT / "src/main/resources/assets/jeg/sounds/vehicle/a10"))
    parser.add_argument("--report", default=None)
    args = parser.parse_args()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    tones = {"maverick_seek_beep": beep(), "maverick_lock_tone": lock_tone()}
    for name, data in tones.items():
        sf.write(out / (name + ".ogg"), data, RATE, format="OGG", subtype="VORBIS")
    lines = ["Maverick tones (mono, %d Hz) against the radar-warning files:" % RATE, ""]
    for name in tones:
        data, rate = sf.read(out / (name + ".ogg"), always_2d=True)
        lines.append(describe(name + ".ogg", data, rate))
        lines.append("")
    warning = ROOT / "src/main/resources/assets/jeg/sounds/warning"
    for name in ("locking", "locked", "missile"):
        data, rate = sf.read(warning / (name + ".ogg"), always_2d=True)
        lines.append(describe("RWR " + name + ".ogg", data, rate))
        lines.append("")
    loop, rate = sf.read(out / "maverick_lock_tone.ogg", always_2d=True)
    loop = loop.mean(axis=1)
    seam = float(abs(loop[0] - loop[-1]))
    lines.append("lock tone loop seam: first sample %.4f, last sample %.4f (step %.4f; the tone's own step is about %.4f)" % (
        loop[0], loop[-1], seam, float(np.max(np.abs(np.diff(loop))))))
    text = "\n".join(lines)
    print(text)
    if args.report:
        Path(args.report).write_text(text + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
