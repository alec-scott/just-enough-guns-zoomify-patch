"""Onsets, peaks and speech-likeness inside a time window of a candidate (reads the media only as data).

usage: python -I survey.py <media> <start> <end>
"""
import subprocess, sys
import numpy as np
from scipy import signal

FFMPEG = r"C:\Users\User\AppData\Roaming\Syncios YouTube Video Downloader\bin\win32\ffmpeg.exe"
SR = 48000


def decode(path, start, end):
    raw = subprocess.run([FFMPEG, "-v", "error", "-ss", str(start), "-t", str(end - start), "-i", str(path), "-vn",
                          "-ac", "1", "-ar", str(SR), "-f", "f32le", "-"], capture_output=True).stdout
    return np.frombuffer(raw, dtype="<f4").astype(np.float64)


def envelope_db(x, lo=1000, hi=8000, hop=96):
    y = signal.sosfilt(signal.butter(4, [lo, hi], "bandpass", fs=SR, output="sos"), x)
    e = np.sqrt(np.convolve(y ** 2, np.ones(hop) / hop, "same")[::hop]) + 1e-9
    return 20 * np.log10(e), SR / hop


def onsets(x, rise_db=9, over_median_db=10):
    e, fps = envelope_db(x)
    k = max(1, int(.01 * fps))
    rise = np.r_[np.zeros(k), e[k:] - e[:-k]]
    med = signal.medfilt(e, min(1001, (len(e) // 2) * 2 - 1))
    found, last = [], -1e9
    for i in np.where((rise > rise_db) & (e > med + over_median_db))[0]:
        if i - last > .015 * fps:
            found.append(i / fps)
        last = i
    return found


def speechiness(x):
    sos = lambda kind, f, o=4: signal.butter(o, f, kind, fs=SR, output="sos")
    env = signal.sosfilt(sos("lowpass", 30.0, 2), np.abs(signal.sosfilt(sos("bandpass", [300, 3400]), x)))[::480]
    f, p = signal.welch(env - env.mean(), fs=SR / 480, nperseg=min(len(env), 128))
    return float(np.sum(p[(f >= 3) & (f <= 7)]) / max(np.sum(p[(f >= .5) & (f <= 40)]), 1e-20))


if __name__ == "__main__":
    path, start, end = sys.argv[1], float(sys.argv[2]), float(sys.argv[3])
    x = decode(path, start, end)
    print(f"{path}: {start}-{end}s peak {np.max(np.abs(x)):.3f} clipped {(np.abs(x) > .995).sum()} "
          f"rms {20*np.log10(np.sqrt(np.mean(x**2))+1e-12):.1f} dB syl {speechiness(x):.2f}")
    e, fps = envelope_db(x, 1000, 8000, 480)
    print("  1-8k env per 100 ms:", " ".join(f"{v:.0f}" for v in e[::10]))
    o = onsets(x)
    print(f"  {len(o)} onsets:", " ".join(f"{start + t:.2f}" for t in o[:60]))
