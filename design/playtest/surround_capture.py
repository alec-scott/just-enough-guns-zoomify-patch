"""Cut an OpenAL wave-writer capture of RadioSurroundFoldClientGameTest into its eight listening phases and report
each channel's level, the share in the front pair and two headphone downmixes.

    python -I surround_capture.py <capture.wav>

Phases, in order: fold on at bearings 0 (facing), right, 180 (behind), left, then the same with the fold off. They are
separated by about a second of near-silence (Records at 0.1 %). The "route" downmix models the player's 7.1-to-headphone
route of 2026-12-03, which played the rear and side channels about 12 dB down; "itu" folds them in at -3 dB.
"""
import math
import struct
import sys

import numpy as np

NAMES = {1: ["M"], 2: ["L", "R"], 4: ["FL", "FR", "BL", "BR"], 6: ["FL", "FR", "FC", "LFE", "BL", "BR"],
         8: ["FL", "FR", "FC", "LFE", "BL", "BR", "SL", "SR"]}
LABELS = ["fold on, facing", "fold on, right", "fold on, behind", "fold on, left",
          "fold off, facing", "fold off, right", "fold off, behind", "fold off, left"]


def read(path):
    with open(path, "rb") as f:
        data = f.read()
    pos, fmt, pcm = 12, None, None
    while pos + 8 <= len(data):
        cid, size = data[pos:pos + 4], struct.unpack("<I", data[pos + 4:pos + 8])[0]
        body = data[pos + 8:pos + 8 + size]
        if cid == b"fmt ":
            fmt = struct.unpack("<HHIIHH", body[:16])
        elif cid == b"data":
            pcm = body if size != 0xFFFFFFFF and size else data[pos + 8:]
        pos += 8 + size + (size & 1)
    tag, ch, rate, _, align, bits = fmt
    if bits != 16:
        sys.exit("set sample-type = int16 in the capture's alsoft.ini")
    frames = len(pcm) // align
    samples = np.frombuffer(pcm[:frames * align], dtype="<i2").reshape(frames, ch).T.astype(np.float64) / 32768.0
    return ch, rate, list(samples)


def db(x):
    return 20.0 * math.log10(max(x, 1e-9))


def rms(xs):
    return float(np.sqrt(np.mean(np.square(xs)))) if len(xs) else 0.0


def segments(chans, rate):
    win = rate // 20
    n = len(chans[0]) // win
    power = sum(np.square(c[:n * win]).reshape(n, win).mean(axis=1) for c in chans)
    level = list(np.sqrt(power))
    peak = max(level)
    loud = [v > peak * 0.03 for v in level]
    out, start = [], None
    for i, on in enumerate(loud + [False]):
        if on and start is None:
            start = i
        elif not on and start is not None:
            if i - start >= 40:
                out.append((start * win, i * win))
            start = None
    return out


def main():
    ch, rate, chans = read(sys.argv[1])
    names = NAMES.get(ch, ["c%d" % i for i in range(ch)])
    segs = segments(chans, rate)
    print("channels=%d rate=%d loud segments=%d" % (ch, rate, len(segs)))
    segs = segs[-8:]
    ref = None
    for k, (label, (a, b)) in enumerate(zip(LABELS, segs)):
        if k % 4 == 0:
            ref = None
        a += rate // 2
        b -= rate // 4
        lv = [rms(c[a:b]) for c in chans]
        idx = {n: i for i, n in enumerate(names)}
        row = " ".join("%s %6.1f" % (n, db(v)) for n, v in zip(names, lv))
        if ch == 2:
            left, right = lv[0], lv[1]
            total = db(math.hypot(left, right))
            ref = total if ref is None else ref
            print("%-18s %s | total %6.1f (%+5.1f vs facing) L-R %+5.1f dB" % (label, row, total, total - ref, db(left) - db(right)))
            continue
        energy = sum(v * v for v in lv)
        front = (lv[idx["FL"]] ** 2 + lv[idx["FR"]] ** 2) / max(energy, 1e-18)

        def mix(surround_gain):
            g = lambda n: lv[idx[n]] if n in idx else 0.0
            c = 0.7071 * g("FC")
            left = math.sqrt(g("FL") ** 2 + c ** 2 + (surround_gain * g("SL")) ** 2 + (surround_gain * g("BL")) ** 2)
            right = math.sqrt(g("FR") ** 2 + c ** 2 + (surround_gain * g("SR")) ** 2 + (surround_gain * g("BR")) ** 2)
            return left, right

        rl, rr = mix(10 ** (-12 / 20))
        il, ir = mix(0.7071)
        route = db(math.hypot(rl, rr))
        ref = route if ref is None else ref
        print("%-18s %s | front pair %3.0f%% | route %6.1f (%+5.1f vs facing) L-R %+5.1f | itu %6.1f L-R %+5.1f"
              % (label, row, front * 100, route, route - ref, db(rl) - db(rr), db(math.hypot(il, ir)), db(il) - db(ir)))


if __name__ == "__main__":
    main()
