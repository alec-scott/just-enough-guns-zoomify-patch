"""Decode shipped variants and verify the mix against the local Silero QA model."""
from pathlib import Path
import json
import sys
import numpy as np
import soundfile as sf
from scipy.signal import resample_poly

deps = Path("build/ac130-audio-qa/deps")
sys.path.insert(0, str(deps))
import onnxruntime as ort

options = ort.SessionOptions()
options.intra_op_num_threads = options.inter_op_num_threads = 1
model = ort.InferenceSession(str(deps/"silero_vad/data/silero_vad.onnx"), options,
                             providers=["CPUExecutionProvider"])


def vad(x):
    x = resample_poly(x, 1, 3).astype(np.float32)
    x = np.pad(x, (8256, 4096))
    state = np.zeros((2, 1, 128), dtype=np.float32)
    peak = 0
    for i in range(0, len(x)-575, 512):
        p, state = model.run(None, {"input": x[None, i:i+576], "state": state, "sr": np.array(16000, dtype=np.int64)})
        if i >= 8192:
            peak = max(peak, p.item())
    return peak


def db(x):
    return 20*np.log10(max(1.e-9, x))


root = Path("src/main/resources/assets/jeg")
out = Path("design/ac130/review-gun-sound")
out.mkdir(exist_ok=True)
events = json.loads((root/"sounds.json").read_text(encoding="utf8"))
registered = set()
for name, event in events.items():
    if name.startswith("vehicle.ac130.gun_"):
        for sound in event["sounds"]:
            assert sound["stream"] is False
            registered.add(Path(sound["name"]).name)
paths = sorted((root/"sounds/vehicle/ac130/guns").glob("*.ogg"))
assert registered == {p.stem for p in paths}
rows = ["|Clip|s|Peak dBFS|RMS dBFS|Lowest 20 ms dBFS|VAD max|Wrap Δ|",
        "|---|---:|---:|---:|---:|---:|---:|"]
failed = []
for path in paths:
    x, sr = sf.read(path)
    assert sr == 48000 and x.ndim == 1 and np.isfinite(x).all()
    peak = db(abs(x).max())
    rms = db(np.sqrt(np.mean(x*x)))
    frames = np.lib.stride_tricks.sliding_window_view(x, 960)[::480]
    floor = db(np.sqrt(np.mean(frames**2, axis=1)).min())
    score = vad(x)
    seam = abs(x[-1]-x[0]) if path.stem.startswith("20_fire") else 0
    if peak > -1 or floor < -95 or score >= .5 or seam > .04:
        failed.append(path.name)
    rows.append(f"|{path.stem}|{len(x)/sr:.2f}|{peak:.2f}|{rms:.2f}|{floor:.1f}|{score:.4f}|{seam:.4f}|")
(out/"audit.md").write_text("\n".join(rows)+"\n", encoding="utf8")
print(len(paths), "files", failed)
assert not failed
