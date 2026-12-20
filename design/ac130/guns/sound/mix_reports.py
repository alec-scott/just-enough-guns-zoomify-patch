"""Rebuild from local Superb Warfare and CC0 originals. Run from the project root."""
from pathlib import Path
import json
import re
import sys
import numpy as np
from scipy import signal
import soundfile as sf

assets = Path("src/main/resources/assets/jeg")
dest = assets / "sounds/vehicle/ac130/guns"
source = Path("build/ac130-sound-sources/sbw/sounds/vehicle/ac_130h")
originals = Path("build/ac130-sound-sources/freesound-originals")
rng = np.random.default_rng(130)
sr = 48000
events = {}
files = set()
heavy_only = sys.argv[1:] == ["--heavy-only"]
if sys.argv[1:] and not heavy_only:
    raise SystemExit("usage: mix_reports.py [--heavy-only]")


def unit(x):
    return x / max(.0001, abs(x).max())


def low(x, freq):
    return signal.sosfilt(signal.butter(3, freq, fs=sr, output="sos"), x)


def sample(name, speed=1):
    x, rate = sf.read(source / (name + ".ogg"), always_2d=True)
    x = x.mean(axis=1)
    return unit(np.interp(np.arange(0, len(x), speed * rate / sr), np.arange(len(x)), x))


def cut(number, at, duration, speed=1):
    path = next(originals.glob(f"{number}__*"))
    with sf.SoundFile(path) as sound:
        rate = sound.samplerate
        sound.seek(round(at * rate))
        x = sound.read(round(duration * rate), always_2d=True).mean(axis=1)
    x = unit(np.interp(np.arange(0, len(x), speed * rate / sr), np.arange(len(x)), x))
    x[:96] *= np.linspace(0, 1, 96)
    x[-2400:] *= np.linspace(1, 0, 2400)
    return x


def add(x, y, time, gain):
    i = int(time * sr)
    n = min(len(x)-i, len(y))
    if n > 0:
        x[i:i+n] += gain * y[:n]


def noise(t, freq):
    return unit(low(rng.normal(size=len(t)), freq))


def clang(x, time, freq, gain, decay):
    t = np.arange(int(sr * decay * 6)) / sr
    y = sum(np.sin(2*np.pi*t*freq*k)/k for k in (1, 1.59, 2.76, 4.13))
    add(x, (y + 5*noise(t, 8400)*np.exp(-t/.006))*np.exp(-t/decay), time, gain)


def render(gun, part, view, take):
    far, inside = view == "_distant", view == "_interior"
    loop = gun == 20 and part == "fire"
    length = 2 if loop else (.31 if part == "start" else 1.23 if part == "stop"
                             else (4.7 if far else 3.65) if gun == 105 else 1.87)
    t = np.arange(round(length*sr))/sr
    x = np.zeros_like(t)
    speed = [1, .967, 1.032][take-1]
    if loop:
        # Wrap individual grains, including their tails, before shaping the sustained texture.
        grain = sample("bofos_fire_3p", 1.48)[:6000]
        grain *= np.exp(-np.arange(len(grain))/1370)
        for i in range(160):
            index = (np.arange(len(grain)) + i*600 + rng.integers(-32, 33)) % len(x)
            x[index] += grain*rng.uniform(.61, 1)
        tape = cut(163119, .21, 1.43, .715)[:len(t)]
        x = .41*unit(x) + .73*tape + .24*np.sin(2*np.pi*80*t + .36*np.sin(2*np.pi*3*t))
        x += .28*noise(t, 4100)*(1+.6*np.sin(2*np.pi*160*t))
        if inside:
            x += .12*np.sin(2*np.pi*963*t + 2*np.sin(2*np.pi*8*t))
            x += noise(t, 9300)*.48*np.maximum(0, np.sin(2*np.pi*40*t))**8
        if far:
            x = low(x + .53*np.roll(x, 8171) + .32*np.roll(x, 17933), 690)
        x = np.tanh(x*2.4)
        # Equal-power overlap across the wrap, then rotate to a low-slope crossing.
        n = 12000
        a = np.linspace(0, np.pi/2, n)
        x[:n] = x[:n]*np.sin(a) + x[-n:]*np.cos(a)
        x = x[:-n]
        i = np.argmin(abs(x[1:])+abs(x[:-1]))+1
        x = np.roll(x, -i)
    elif gun == 20:
        start = part == "start"
        a, b = (207, 1090) if start else (990, 71)
        motor = signal.chirp(t, a*speed, length, b*speed, "logarithmic")
        env = np.exp(-t/(.19 if start else .32))
        x = (motor*(.23 if inside else .11) + noise(t, 3350)*.47)*env
        add(x, cut(163119, .13 if start else 1.69, .23 if start else 1.07, speed), 0, .46)
        add(x, sample("bofos_fire_3p", 1.31)*np.exp(-np.arange(len(sample("bofos_fire_3p", 1.31)))/6800), 0, .68)
        for i in range(8):
            clang(x, .008 + (.012*i if start else .009*i*i), 630*speed, .092/(1+i*.22), .023)
    else:
        big = gun == 105
        name = ("m102_fire_1p" if inside else "m102_fire_3p") if big else (
            f"bofos_fire_1p_{take}" if inside else "bofos_fire_far" if far else "bofos_fire_3p")
        shot = sample(name, speed * (.87 if big else 1))
        if big:
            shot = .47*shot + .72*low(shot, 385)
        add(x, shot, 0, .94)
        decay = .285 if big else .105
        phase = 2*np.pi*speed*((36 if big else 74)*t + 1.5*(1-np.exp(-t/.025)))
        x += (.75 if big else .61)*np.sin(phase)*np.exp(-t/decay)
        x += noise(t, 194 if big else 330)*.38*np.exp(-t/(decay*2.4))
        if not big:
            x *= 1 + .65*np.exp(-t/.105)
        if inside:
            at = ([16.80, 18.95, 20.93] if big else [4.60, 6.95, 8.47])[take-1]
            add(x, cut(318964, at, 1.12, .64 if big else .93), 1.04 if big else .277, .43 if big else .28)
            clang(x, .094, 179 if big else 297, .18, .043)
            clang(x, (.69 if big else .21)/speed, 311 if big else 591, .155, .045)
            if big:
                add(x, noise(t, 4800)*np.exp(-t/.37), .24, .19)
            for i in range(3):
                clang(x, (1.14 if big else .34)/speed + i*(.24-.04*i),
                      (428 if big else 1017)*speed, .17/(1+i), .159 if big else .073)
        if far:
            if big:
                add(x, cut(182822, [.60, 2.67, 4.14][take-1], 1.25, .78), .075, .62)
                add(x, cut(239137, [0, 3.04, 5.06][take-1], 1.79, .66), .19, .39)
            dry = x.copy()
            for lag, weight in ((.145, .41), (.31, .29), (.49, .17), (.71, .11)):
                add(x, low(dry, 510), lag*speed*(1.9 if big else 1), weight)
            x += noise(t, 143)*.27*np.exp(-t/(1.04 if big else .45))
    if not loop:
        if far:
            x = low(x, 770)
        x += .002*noise(t, 800)
        x *= np.minimum(1, t/.001)*np.minimum(1, (length-t)/.048)
        x = np.tanh((2.8 if gun == 40 else 2.3)*unit(x))
    stem = f"{gun}_{part}{view}" + ("" if loop else f"_{take}")
    path = dest / (stem + ".ogg")
    files.add(path)
    if heavy_only and gun == 20:
        return
    x = unit(x)*(.74 if loop else .79)
    for attempt in range(4):
        sf.write(path, x, sr, compression_level=.12)
        decoded, _ = sf.read(path)
        if abs(decoded).max() < .88:
            break
        x *= .85/abs(decoded).max()
    key = f"vehicle.ac130.gun_{stem.replace('_', '.', 1)}"
    events[key] = dict(subtitle="subtitle.jeg.vehicle.fire", sounds=[
        dict(name="jeg:vehicle/ac130/guns/"+stem, stream=False)])
    if take == 1 and not loop and part == "fire":
        events[key[:-2]] = events[key]


for gun in (20, 40, 105):
    for view in ("", "_interior", "_distant"):
        for part in (("fire", "start", "stop") if gun == 20 else ("fire",)):
            for take in range(1, 2 if gun == 20 and part == "fire" else 4):
                render(gun, part, view, take)

if heavy_only:
    raise SystemExit(0)

for old in dest.glob("*.ogg"):
    if old not in files and re.fullmatch(r"(20_fire(_interior|_distant)?_[1-4]|(40|105)_fire(_distant)?)", old.stem):
        old.unlink()
registry = assets / "sounds.json"
data = registry.read_bytes().decode()
pattern = r'  "vehicle\.ac130\.gun_[^"]+": \{[^\n]*\n(?:.*\n)*?  \}'
blocks = list(re.finditer(pattern, data))
assert blocks and all(data[a.end():b.start()].strip()=="," for a,b in zip(blocks, blocks[1:]))
entries = json.dumps(events, indent=2)[2:-2]
if "\r\n" in data:
    entries = entries.replace("\n", "\r\n")
data = data[:blocks[0].start()] + entries + data[blocks[-1].end():]
json.loads(data)
registry.write_bytes(data.encode())
