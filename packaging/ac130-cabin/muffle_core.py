"""The AC-130 cabin tone: -7 dB high shelf from 1.2 kHz and a 2nd-order low-pass at 4.5 kHz.

Lows under ~500 Hz are untouched so engine body and pitch stay; loops are filtered circularly so the seam is clean.
Shared by make_overlay.py (B8-style pack overlay) and apply_stock.py (the mod's own interior clips).
"""
import io

import numpy as np
import soundfile as sf
from scipy import signal

SHOTS = ('touchdown', 'tyre', 'brake', 'start_catch', 'roll_start', 'roll_full')
SHELF_HZ, SHELF_DB, LP_HZ = 1200.0, -7.0, 4500.0


def high_shelf(sr, f0, gain_db, s=.7):
    a = 10 ** (gain_db / 40)
    w = 2 * np.pi * f0 / sr
    alpha = np.sin(w) / 2 * np.sqrt((a + 1 / a) * (1 / s - 1) + 2)
    c = np.cos(w)
    b0 = a * ((a + 1) + (a - 1) * c + 2 * np.sqrt(a) * alpha)
    b1 = -2 * a * ((a - 1) + (a + 1) * c)
    b2 = a * ((a + 1) + (a - 1) * c - 2 * np.sqrt(a) * alpha)
    a0 = (a + 1) - (a - 1) * c + 2 * np.sqrt(a) * alpha
    a1 = 2 * ((a - 1) - (a + 1) * c)
    a2 = (a + 1) - (a - 1) * c - 2 * np.sqrt(a) * alpha
    return signal.tf2sos([b0 / a0, b1 / a0, b2 / a0], [1, a1 / a0, a2 / a0])


def muffle(x, sr, loop):
    sos = np.vstack([high_shelf(sr, SHELF_HZ, SHELF_DB), signal.butter(2, LP_HZ, fs=sr, output='sos')])
    pad = min(len(x), sr // 2)
    head = x[-pad:] if loop else np.zeros((pad,) + x.shape[1:])
    y = signal.sosfilt(sos, np.concatenate([head, x]), axis=0)[pad:]
    return np.clip(y, -1, 1)



def encode(y, sr, channels):
    buf = io.BytesIO()
    # libsndfile's Vorbis encoder overflows the stack on one large write.
    with sf.SoundFile(buf, 'w', sr, channels, format='OGG', subtype='VORBIS') as f:
        for i in range(0, len(y), 4096):
            f.write(y[i:i + 4096])
    return buf.getvalue()


def process(data, name):
    x, sr = sf.read(io.BytesIO(data), dtype='float64', always_2d=True)
    y = muffle(x, sr, not any(s in name for s in SHOTS))
    return encode(y[:, 0] if x.shape[1] == 1 else y, sr, x.shape[1])
