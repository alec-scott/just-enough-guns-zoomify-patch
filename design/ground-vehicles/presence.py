"""Make a cut audible on ordinary speakers and headphones, and level it by what is heard rather than by its peak.

Found 2026-12-03 (the user: the LAV-25 had "no sound effects for shooting" and "no driving sounds"): the assets were
peak-normalised, and several were mostly energy under 60 Hz, which laptop speakers and most headphones barely play. The
M240's interior report had 89 % of its energy there (a breech-thump low-pass and a tail of low-passed noise), the LAV-25's
working loop sat 10 dB under its idle, and the pickup's cab loop was a 43 Hz rumble. Each was "playing" in game, at full
volume, and nearly silent.

- present(x): a steep high-pass under the speakers' range, the 60-150 Hz boom trimmed, the 0.4-3 kHz body that carries
  an engine's character on small speakers lifted.
- level(x, rms_db): set the RMS of the presented sound (a stand-in for loudness), then soft-limit the peaks to 0.68 (Vorbis rings up to a quarter over a limited peak on decode).
- loudest(x): the loudest 100 ms, in dBFS (for one-shots like gun reports, which are short and peaky).
- sub_share(x): the share of energy under 60 Hz, in dB; asserted under -6 dB for anything written through here.
"""
from __future__ import annotations

import numpy as np
from scipy import signal

RATE = 44100


def _sos(kind, freq, order=2):
    return signal.butter(order, freq, fs=RATE, btype=kind, output="sos")


def _peaking(x, freq, gain_db, q=0.8):
    """An RBJ peaking EQ."""
    a = 10 ** (gain_db / 40)
    w = 2 * np.pi * freq / RATE
    alpha = np.sin(w) / (2 * q)
    b = [1 + alpha * a, -2 * np.cos(w), 1 - alpha * a]
    den = [1 + alpha / a, -2 * np.cos(w), 1 - alpha / a]
    return signal.lfilter(np.array(b) / den[0], np.array(den) / den[0], x)


def present(x, low_cut=55.0, boom_db=-3.0, body_db=4.0):
    y = signal.sosfilt(_sos("highpass", low_cut, 4), x)
    y = _peaking(y, 90.0, boom_db, 0.9)
    y = _peaking(y, 1200.0, body_db, 0.5)
    return y


def limit(x, ceiling=0.68, knee=0.45):
    """Soft limiter: untouched under {knee}, a tanh curve to {ceiling} above it."""
    a = np.abs(x)
    over = a > knee
    out = x.copy()
    span = ceiling - knee
    out[over] = np.sign(x[over]) * (knee + span * np.tanh((a[over] - knee) / span))
    return out


def rms_db(x):
    return 20 * np.log10(np.sqrt(np.mean(x ** 2)) + 1e-12)


def loudest(x, window=0.1):
    w = max(1, int(window * RATE))
    return 20 * np.log10(np.sqrt(np.convolve(x ** 2, np.ones(w) / w, "valid").max()) + 1e-12)


def sub_share(x):
    spec = np.abs(np.fft.rfft(x)) ** 2
    f = np.fft.rfftfreq(len(x), 1 / RATE)
    return 10 * np.log10(spec[f < 60].sum() / spec.sum() + 1e-12)


def compress(x, crest_db=11.0, ratio=4.0, attack=0.008, release=0.15):
    """A feed-forward compressor whose threshold sits {crest_db} over the RMS: brings a peaky take's transients down so
    it can be levelled by loudness without the limiter flattening it (the LAV-25's working loop peaked 19 dB over its
    RMS)."""
    env = np.abs(x)
    a, r = np.exp(-1.0 / (attack * RATE)), np.exp(-1.0 / (release * RATE))
    smooth = np.empty_like(env)
    level_ = 0.0
    for i, v in enumerate(env):
        level_ = a * level_ + (1 - a) * v if v > level_ else r * level_ + (1 - r) * v
        smooth[i] = level_
    threshold = 10 ** ((rms_db(x) + crest_db - 3.0) / 20)
    over = np.maximum(smooth / threshold, 1.0)
    return x * over ** (1.0 / ratio - 1.0)


def level(x, target_db):
    """Compressed to a moderate crest, scaled to an RMS of {target_db} dBFS, then soft-limited (a sustained loop)."""
    y = compress(x)
    y = y * 10 ** ((target_db - rms_db(y)) / 20)
    return limit(y)


def level_peak100(x, target_db):
    """Scale so its loudest 100 ms is {target_db} dBFS, then soft-limit (a one-shot)."""
    y = x * 10 ** ((target_db - loudest(x)) / 20)
    return limit(y)


def check(name, x):
    s = sub_share(x)
    assert s < -6.0, f"{name}: {s:.1f} dB of its energy is under 60 Hz"
    assert np.max(np.abs(x)) < 0.95, f"{name} clips"
    return {"rms": round(rms_db(x), 1), "loudest_100ms": round(loudest(x), 1), "sub60": round(s, 1)}
