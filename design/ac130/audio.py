"""Rebuild from local DVIDS and CC0 masters with python -I and audit decoded mono Vorbis."""
import os
from pathlib import Path
import subprocess
import sys

import numpy as np
import soundfile as sf
from scipy import ndimage, signal

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / 'src/main/resources/assets/jeg/sounds/vehicle/ac130'
FF = Path(os.environ['APPDATA']) / 'Syncios YouTube Video Downloader/bin/win32/ffmpeg.exe'
RATE = 44100
PHASE_RATE = 48000

# Name, DVIDS/project source, seconds, target dB RMS, low pass, loop overlap, cockpit variant
CUTS = [
    ('engine_idle', 421415, 110, 128, -20, 15500, .8, False),
    ('engine_idle_cockpit', 886761, 43, 53, -20, 4700, .75, False),
    ('engine', 554984, 367, 384, -14.5, 3400, 1, False),
    ('engine_cockpit', 965328, 264, 284, -14.5, 5600, 1, False),
    ('engine_distant', 311520, 75, 85, -15, 1850, .7, False),
    ('engine_shutdown', 554984, 474, 489, -17, 12000, 0, True),
    ('flyby', 239918, 15.1, 27, -15, 15500, 0, False),
    ('cabin', 965328, 310, 329, -22, 7700, 1, False),
    ('cockpit_flight', 965328, 245, 260, -24, 5100, 1, False),
    ('runway_roll', 475934, 171, 181, -16, 5200, .5, True),
    ('apu', 842045, 32, 40.4, -25, 11000, .55, True),
    ('feather', 554984, 483, 489, -16, 7400, 0, True),
    ('gear', 421071, 231, 232.91, -16, 4800, 0, True),
    ('lock', 421071, 232.58, 232.99, -14, 7200, 0, True),
    ('flaps', 'ramp_hydraulic', 3.6, 8.4, -30, 1650, .4, True),
    ('surface', 421071, 450, 453, -18, 6500, .23, True),
    ('strut', 421071, 454.74, 455.2, -15, 2250, 0, True),
    ('touchdown', 475934, 189.04, 190.12, -14, 13200, 0, True),
]

# Cleared public-domain DVIDS C-130H/C-130 phase loops (48 kHz mono Vorbis, rotated equal-power crossfade):
# stem: (dvids_id, start_s, end_s, overlap_s, exterior_rms_db, lp_out, lp_in, low_out, low_in, mid_tilt)
PHASE_CUTS = {
    'runup': (554984, 256.0, 269.0, 1.5, -16.0, 9500, 2200, 0.72, 1.15, 0.28),
    'takeoff': (703753, 255.0, 267.0, 1.5, -14.0, 8200, 2150, 0.85, 1.20, 0.22),
    'climb': (892717, 590.0, 599.0, 1.0, -16.0, 5800, 2050, 0.42, 0.78, 0.35),
    'descent': (475934, 151.0, 157.0, 1.0, -15.0, 4800, 1850, 0.88, 1.25, 0.18),
}

# Cleared public-domain DVIDS crew radio cadence recipes (DVIDS 318375 & 401260, non-identifying speech texture)
CREW_POOLS = {
    'A': (318375, 125.2, 3.6),
    'B': (318375, 224.5, 10.5),
    'C': (318375, 347.2, 5.5),
    'D': (401260, 120.0, 13.0),
}
CREW_RECIPES = [
    (2.97, [('A', 0, 6, 0.10, 0.97, 1.00), ('B', 2, 7, 1.38, 1.02, 0.90)], 11),
    (2.19, [('D', 1, 5, 0.09, 1.03, 0.96), ('C', 0, 4, 1.24, 0.96, 0.88)], 22),
    (4.55, [('B', 5, 7, 0.11, 0.98, 0.95), ('B', 13, 8, 1.56, 1.01, 1.00), ('D', 7, 6, 3.28, 0.95, 0.84)], 33),
    (1.09, [('C', 3, 4, 0.08, 1.00, 1.00)], 44),
    (1.24, [('A', 5, 5, 0.08, 0.96, 1.00)], 55),
    (3.09, [('D', 12, 7, 0.10, 0.99, 1.00), ('A', 9, 5, 1.88, 1.02, 0.86)], 66),
]


def filt(x, mode, hz, fs=RATE):
    return signal.sosfilt(signal.butter(3, hz, mode, fs=fs, output='sos'), x)


def band_zero(x, lo, hi, fs=PHASE_RATE, order=3):
    return signal.sosfiltfilt(signal.butter(order, (lo, hi), 'bandpass', fs=fs, output='sos'), x)


def syllables(x, fs=RATE):
    step = max(1, round(fs / 200))
    env = filt(abs(filt(x, 'bandpass', [300, 3400], fs=fs)), 'lowpass', 30, fs=fs)[::step]
    f, p = signal.welch(env, fs / step, nperseg=min(256, len(env)))
    return p[(f >= 3) & (f <= 7)].sum() / max(1e-15, p[(f >= .5) & (f <= 40)].sum())


def db(v):
    return 20 * np.log10(max(1e-12, v))


def unit(x):
    return x / max(1e-8, x.std())


def render(name, raw, source, target, cutoff, overlap):
    if name.startswith(('engine', 'cabin', 'cockpit_flight', 'apu', 'flyby', 'feather')):
        x = filt(filt(raw, 'highpass', 68 if name in ('engine_cockpit', 'cabin', 'cockpit_flight') else 54),
                 'lowpass', cutoff)
        x = .25 * x + .75 * signal.sosfiltfilt(
            signal.butter(2, 520, 'lowpass', fs=RATE, output='sos'), x)
    else:
        x = filt(filt(raw, 'highpass', 68), 'lowpass', cutoff)
        x += .38 * filt(x, 'bandpass', [650, 2200])
    if name.startswith('runway_roll'):
        asphalt = road('runway_roll', len(x) / RATE)
        x = .75 * unit(filt(x, 'bandpass', [74, 155])) + unit(filt(asphalt, 'bandpass', [310, 1650]))
    if name.startswith('flaps'):
        motor = unit(filt(raw, 'bandpass', [185, 315]))
        gears = unit(filt(raw, 'bandpass', [490, 1280]))
        x = filt(motor + .68 * gears, 'lowpass', cutoff)
    if name.startswith(('gear', 'surface')):
        x = filt(x, 'highpass', 265)
    if name.startswith(('strut', 'lock', 'touchdown')):
        x *= np.exp(-np.arange(len(x)) / (RATE * (.32 if name.startswith('touchdown') else .14)))
    x = .68 * np.tanh(x / x.std() * 10 ** ((target + 1) / 20) / .68)
    if overlap:
        n = round(overlap * RATE)
        t = np.linspace(0, np.pi / 2, n)
        x[-n:] = x[-n:] * np.cos(t) + x[:n] * np.sin(t)
        x = x[n:]
    else:
        n = min(len(x) // 3, RATE // 2)
        x[:900] *= np.linspace(0, 1, 900)
        x[-n:] *= np.linspace(1, 0, n)
    path = (OUT if name.startswith('engine') or name == 'flyby' else OUT / 'airframe') / (name + '.ogg')
    subprocess.run([FF, '-v', 'error', '-y', '-f', 'f32le', '-ar', str(RATE), '-ac', '1',
                    '-i', '-', '-c:a', 'libvorbis', '-q:a', '7', path], input=x.astype('<f4').tobytes(), check=True)
    y, rate = sf.read(path)
    peak = abs(y).max()
    sub = db(filt(y, 'lowpass', 60).std() / y.std())
    assert rate == RATE and y.ndim == 1 and peak < .97 and sub < -6, (name, peak, sub)
    print(f'| {name} | {source} | {rate} | {syllables(raw):.3f} | {syllables(y):.3f} | {db(y.std()):.1f} | {db(peak):.1f} | {sub:.1f} |')


def road(name, duration):
    samples, rate = sf.read(OUT.parent / 'a10' / (name + '.ogg'))
    samples = signal.resample_poly(samples, RATE, rate)
    count = round(duration * RATE)
    return samples[:count] if count <= len(samples) else signal.resample(samples, count)


def tyre_screech():
    """Preserve the approved 48 kHz A-10 touchdown2 (0.00-0.88 s) landing screech pair."""
    src_clip, rate = sf.read(OUT.parent / 'a10/touchdown2.ogg')
    base = signal.resample_poly(src_clip[:round(.88 * rate)], PHASE_RATE, rate)
    for inside in (False, True):
        name = 'tyre_cockpit' if inside else 'tyre'
        y = band_zero(base, 310, 2350 if inside else 8800, PHASE_RATE)
        y[:480] *= np.linspace(0, 1, 480)
        y[-4800:] *= np.linspace(1, 0, 4800)
        target = -16 if inside else -14
        y = .78 * np.tanh(unit(y) * 10 ** (target / 20) / .78)
        y = unit(y) * 10 ** (target / 20)
        path = OUT / 'airframe' / f'{name}.ogg'
        subprocess.run([FF, '-v', 'error', '-y', '-f', 'f32le', '-ar', str(PHASE_RATE), '-ac', '1',
                        '-i', '-', '-c:a', 'libvorbis', '-q:a', '7', path],
                       input=y.astype('<f4').tobytes(), check=True)
        dec, r = sf.read(path)
        peak = abs(signal.resample_poly(dec, 4, 1)).max()
        assert r == PHASE_RATE and dec.ndim == 1 and peak < .89
        print(f'| {name} | a10/touchdown2 0-0.88 | {r} | {syllables(base, PHASE_RATE):.3f} | {syllables(dec, r):.3f} | {db(dec.std()):.1f} | {db(peak):.1f} | {db(filt(dec, "lowpass", 60, r).std()/dec.std()):.1f} |')


def phases(src, only=()):
    """Build the 8 cleared public-domain DVIDS C-130H/C-130 flight-phase loops."""
    (OUT / 'airframe').mkdir(exist_ok=True)
    for stem, (vid, st, en, ov, lvl, lpo, lpi, lbo, lbi, mt) in PHASE_CUTS.items():
        if only and 'phases' not in only and stem not in only:
            continue
        raw = np.frombuffer(subprocess.check_output([
            FF, '-v', 'error', '-ss', str(st), '-i', src / f'{vid}.mp4', '-t', str(en - st),
            '-vn', '-ar', str(PHASE_RATE), '-ac', '1', '-f', 'f32le', '-'
        ]), '<f4').astype(np.float64)
        assert abs(len(raw) / PHASE_RATE - (en - st)) < .03, (stem, len(raw) / PHASE_RATE)
        for inside in (False, True):
            name = stem + ('_cockpit' if inside else '')
            hi = lpi if inside else lpo
            x = band_zero(raw, 62, hi, PHASE_RATE)
            lb = lbi if inside else lbo
            x = (unit(x)
                 + lb * unit(band_zero(raw, 78, 410, PHASE_RATE))
                 + (mt * (.65 if inside else 1.0)) * unit(band_zero(raw, 410, 1750, PHASE_RATE)))
            env = np.sqrt(ndimage.uniform_filter1d(x * x, int(.35 * PHASE_RATE), mode='reflect') + 1e-12)
            x *= np.clip(np.median(env) / env, .72, 1.38)
            n = round(ov * PHASE_RATE)
            theta = np.linspace(0, np.pi / 2, n)
            x[-n:] = x[-n:] * np.cos(theta) + x[:n] * np.sin(theta)
            loop = x[n:]
            # Rotate seam away from encoder boundary onto the quietest matching zero-crossing step
            third = len(loop) // 3
            window = slice(third - 2400, third + 2400)
            diffs = np.abs(np.diff(loop[window])) + .35 * np.abs(loop[window][:-1])
            rot = (third - 2400) + int(np.argmin(diffs)) + 1
            loop = np.roll(loop, -rot)
            target = lvl - (2.0 if inside else 0.0)
            y = .76 * np.tanh(unit(loop) * (10 ** (target / 20)) / .76)
            y = unit(y) * (10 ** (target / 20))
            if abs(signal.resample_poly(y, 4, 1)).max() > .82:
                y = unit(.80 * np.tanh(y / .80)) * (10 ** (target / 20))
            path = OUT / 'airframe' / f'{name}.ogg'
            subprocess.run([FF, '-v', 'error', '-y', '-f', 'f32le', '-ar', str(PHASE_RATE), '-ac', '1',
                            '-i', '-', '-c:a', 'libvorbis', '-q:a', '7', path],
                           input=y.astype('<f4').tobytes(), check=True)
            dec, r = sf.read(path)
            peak = abs(signal.resample_poly(dec, 4, 1)).max()
            step = abs(dec[0] - dec[-1]) / np.quantile(abs(np.diff(dec)), .999)
            sub = db(filt(dec, 'lowpass', 60, r).std() / dec.std())
            assert r == PHASE_RATE and dec.ndim == 1 and peak < .89 and step < 1.0 and sub < -6, (name, peak, step, sub)
            print(f'| {name} | DVIDS {vid} {st}-{en} | {r} | {syllables(raw, PHASE_RATE):.3f} | {syllables(dec, r):.3f} | {db(dec.std()):.1f} | {db(peak):.1f} | {sub:.1f} |')


def crew_radio(src):
    """Build the 6 cleared public-domain DVIDS non-identifying crew radio clips (44.1 kHz mono Vorbis)."""
    crew_out = OUT / 'crew'
    crew_out.mkdir(exist_ok=True)

    def load_clean_voice(vid, start, dur):
        raw = np.frombuffer(subprocess.check_output([
            FF, '-v', 'error', '-ss', str(start), '-i', src / f'{vid}.mp4', '-t', str(dur),
            '-vn', '-ar', str(RATE), '-ac', '1', '-f', 'f32le', '-'
        ]), '<f4').astype(np.float64)
        x = signal.sosfiltfilt(signal.butter(3, [260, 3400], btype='bandpass', fs=RATE, output='sos'), raw)
        _, _, z = signal.stft(x, RATE, nperseg=1024, noverlap=768)
        floor = np.percentile(np.abs(z), 22, axis=1, keepdims=True)
        gain = ndimage.gaussian_filter(np.clip(1.0 - 1.65 * (floor / (np.abs(z) + 1e-9)) ** 2, .08, 1.0), (1.0, 1.2))
        x = signal.istft(z * gain, RATE, nperseg=1024, noverlap=768)[1][:len(x)]
        return unit(x)

    def extract_grains(wave, grain_ms_list, seed):
        rng = np.random.default_rng(seed)
        env = np.sqrt(ndimage.uniform_filter1d(wave * wave, int(.035 * RATE)) + 1e-12)
        thresh = np.percentile(env, 58)
        grains = []
        pos = int(.08 * RATE)
        while pos < len(wave) - int(.24 * RATE):
            if env[pos] >= thresh:
                gms = grain_ms_list[len(grains) % len(grain_ms_list)]
                glen = round(gms * .001 * RATE)
                g = wave[pos:pos + glen].copy()
                if len(grains) % 2 == 1:
                    g = g[::-1].copy()
                grains.append(unit(g))
                pos += int(glen * .85)
            else:
                pos += int(.025 * RATE)
        rng.shuffle(grains)
        return grains

    def build_phrase(grains, start_idx, count, rate_ratio):
        xf = int(.024 * RATE)
        pieces = []
        for i in range(count):
            g = grains[(start_idx + i) % len(grains)].copy()
            if abs(rate_ratio - 1.0) > 1e-3:
                g = signal.resample(g, max(xf * 3, round(len(g) / rate_ratio)))
            pos_frac = i / max(1, count - 1)
            g *= (.92 + .18 * np.sin(np.pi * pos_frac)) * (.82 if i == count - 1 else 1.0)
            pieces.append(g)
        out = pieces[0].copy()
        for p in pieces[1:]:
            n = min(xf, len(out) // 3, len(p) // 3)
            th = np.linspace(0, np.pi / 2, n)
            out[-n:] = out[-n:] * np.cos(th) + p[:n] * np.sin(th)
            out = np.concatenate([out, p[n:]])
        fa = min(int(.022 * RATE), len(out) // 4)
        fr = min(int(.038 * RATE), len(out) // 4)
        out[:fa] *= np.sin(np.linspace(0, np.pi / 2, fa)) ** 2
        out[-fr:] *= np.cos(np.linspace(0, np.pi / 2, fr)) ** 2
        return out

    grain_menu = {
        k: extract_grains(load_clean_voice(*spec), [125, 155, 180, 140, 195, 135], 100 + idx)
        for idx, (k, spec) in enumerate(CREW_POOLS.items())
    }
    for idx, (dur, bursts, seed) in enumerate(CREW_RECIPES, 1):
        rng = np.random.default_rng(seed)
        n = round(dur * RATE)
        t = np.arange(n) / RATE
        mix = np.zeros(n, dtype=np.float64)
        c_in = int(.009 * RATE)
        mix[:c_in] += .09 * rng.standard_normal(c_in) * np.hanning(c_in)
        floor_noise = signal.sosfiltfilt(signal.butter(2, [340, 2600], btype='bandpass', fs=RATE, output='sos'),
                                         rng.standard_normal(n))
        mix += .018 * unit(floor_noise)
        for pool_key, goff, cnt, at_s, rr, rg in bursts:
            ph = build_phrase(grain_menu[pool_key], goff, cnt, rr) * rg
            s0 = round(at_s * RATE)
            s1 = min(n - int(.07 * RATE), s0 + len(ph))
            if s1 > s0 + 400:
                seg = ph[:s1 - s0].copy()
                fr = min(int(.032 * RATE), len(seg) // 3)
                seg[-fr:] *= np.cos(np.linspace(0, np.pi / 2, fr)) ** 2
                mix[s0:s1] += seg
        sq_len = int(.042 * RATE)
        sq0 = max(0, n - int(.058 * RATE))
        sq1 = min(n, sq0 + sq_len)
        mix[sq0:sq1] += .085 * rng.standard_normal(sq1 - sq0) * np.hanning(sq1 - sq0)
        mix = signal.sosfiltfilt(signal.butter(3, [330, 2650], btype='bandpass', fs=RATE, output='sos'), mix)
        mix = np.tanh(1.35 * unit(mix))
        mix = signal.sosfiltfilt(signal.butter(2, [320, 2850], btype='bandpass', fs=RATE, output='sos'), mix)
        mix *= np.minimum(1.0, t / .025) * np.minimum(1.0, t[::-1] / .055)
        mix *= .095 / max(1e-9, mix.std())
        env = ndimage.maximum_filter1d(np.abs(mix), 401)
        mix *= ndimage.uniform_filter1d(.46 / np.maximum(.46, env), 301)
        mix[:220] *= np.linspace(0, 1, 220)
        mix[-220:] *= np.linspace(1, 0, 220)
        path = crew_out / f'radio_{idx}.ogg'
        sf.write(path, mix, RATE, compression_level=.15)
        y, r = sf.read(path)
        peak = abs(signal.resample_poly(y, 4, 1)).max()
        edge = max(abs(y[0]), abs(y[-1]))
        sub = db(filt(y, 'lowpass', 60, r).std() / y.std())
        assert r == RATE and y.shape == mix.shape and peak < .60 and edge < .005
        print(f'| crew/radio_{idx} | DVIDS 318375 + 401260 grains | {r} | - | {syllables(y, r):.3f} | {db(y.std()):.1f} | {db(peak):.1f} | {sub:.1f} |')


def cold_start(src):
    t = np.arange(6 * RATE) / RATE
    def rise(start, end):
        return np.sin(np.clip((t-start)/(end-start), 0, 1) * np.pi/2)**2

    def band(x, lo, hi):
        return unit(signal.sosfiltfilt(signal.butter(3, [lo, hi], 'bandpass', fs=RATE, output='sos'), x))

    def sample(x, position):
        return np.interp(position * RATE, np.arange(len(x)), x, left=0, right=0)

    def detail(path):
        x, rate = sf.read(OUT.parent / path)
        return signal.resample_poly(x, RATE, rate)

    args = [FF, '-v', 'error', '-ss', '63.5', '-i', src / '842045.mp4', '-t', '11',
            '-vn', '-ar', str(RATE), '-ac', '1', '-f', 'f32le', '-']
    reel = np.frombuffer(subprocess.check_output(args), '<f4')
    assert len(reel) >= 10.95 * RATE
    latch = sample(band(detail('ah6/startup.ogg')[:RATE], 170, 6500), t + .21)
    crank = band(detail('a10/engine_start.ogg')[:len(t)], 210, 1550)
    sweep = band(reel[:len(t)], 1700, 6100)
    light = band(reel[4*RATE:10*RATE], 74, 1200)
    wash = band(reel, 62, 790)
    # Different sections of the same flight-line take accelerate into the running prop layers.
    props = np.zeros_like(t)
    for i, at in enumerate((1.85, 2.49, 3.09, 3.62)):
        age = np.maximum(0, t-at)
        position = .51 + 1.95*i + .94*age - .52*(1-np.exp(-age))
        props += sample(wash, position) * rise(at, at+.82)
    for inside in (False, True):
        name = 'engine_start_cockpit' if inside else 'engine_start'
        x = latch * rise(.04, .16) * (1-rise(.43, .73)) * (.021 if inside else .015)
        x += crank * rise(.23, .81) * (1-rise(1.65, 3.46)) * .155
        x += sweep * rise(.35, 1.94) * (1-rise(3.65, 5.48)) * (.029 if inside else .042)
        x += light * rise(1.48, 1.83) * (1-rise(2.03, 3.29)) * .055
        x += props * (.044 + .03*rise(2.83, 3.13)) * (1-rise(3.9, 6))
        if inside:
            x = .35*x + .65*filt(x, 'lowpass', 1850)
            x *= .88
        x = .61*np.tanh(x/.61) * (1-rise(5.77, 6))
        path = OUT / (name + '.ogg')
        sf.write(path, x, RATE, compression_level=.2)
        y, rate = sf.read(path)
        peak = abs(signal.resample_poly(y, 4, 1)).max()
        assert rate == RATE and len(y) == len(t) and peak < .85 and y[-441:].std() < .0001
        print(f'| {name} | 842045 63.5-74.5 + AH-6/A-10 | {rate} | {syllables(reel):.3f} | {syllables(y):.3f} | {db(y.std()):.1f} | {db(peak):.1f} | {db(filt(y, "lowpass", 60).std()/y.std()):.1f} |')


def main(src, only=()):
    (OUT / 'airframe').mkdir(exist_ok=True)
    print('| Sound | Source and seconds | Hz | Raw syllables | Ogg syllables | RMS dBFS | Peak | Sub-60 dB |')
    print('|---|---|---:|---:|---:|---:|---:|---:|')
    if not only or 'engine_start' in only:
        cold_start(src)
    if not only or 'phases' in only or any(k in only for k in PHASE_CUTS):
        phases(src, only)
    if not only or 'tyre' in only:
        tyre_screech()
    if not only or 'crew' in only:
        crew_radio(src)
    for name, reel, start, end, level, cutoff, overlap, inside in CUTS:
        if only and name not in only:
            continue
        cc0 = reel == 239918
        if name == 'flaps':
            raw, rate = sf.read(OUT.parent / 'ch47' / (reel + '.ogg'))
            raw = raw[round(start*rate):round(end*rate)]
            raw = signal.resample_poly(raw, RATE, rate)
        elif cc0:
            path, = (src.parent / 'freesound-originals').glob(f'{reel}__*.wav')
            raw, rate = sf.read(path, start=round(start*48000), stop=round(end*48000))
            assert rate == 48000 and abs(raw).max() < .999
            raw = signal.resample_poly(raw.mean(axis=1), 147, 160)
        else:
            args = [FF, '-v', 'error', '-ss', str(start), '-i', src / f'{reel}.mp4', '-t', str(end-start),
                    '-vn', '-ar', str(RATE), '-ac', '1', '-f', 'f32le', '-']
            raw = np.frombuffer(subprocess.check_output(args), '<f4')
        assert abs(len(raw) / RATE - (end-start)) < .05
        source = ('Freesound ' if cc0 else '') + f'{reel} {start}-{end}'
        render(name, raw, source, level, cutoff, overlap)
        if inside:
            render(name + '_cockpit', raw, source, level - 1, min(2700, cutoff * .57), overlap)
    if only and 'stall_warning' not in only:
        return
    t = np.arange(RATE) / RATE
    horn = signal.square(2 * np.pi * 835 * t, duty=.38) * (.65 - .35 * np.cos(6 * np.pi * t))
    render('stall_warning', horn, 'Original pulsing horn 0-1', -16, 3500, .33333)


if __name__ == '__main__':
    main(Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / 'build/ac130-sound-sources/dvids', sys.argv[2:])
