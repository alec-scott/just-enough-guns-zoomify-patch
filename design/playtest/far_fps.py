"""Frame cost of vehicles drawn far out and seen from altitude (the draw-distance A/B).

Needs a running pack client with mcpfabric in a disposable copy of a flat world (it kills the vehicle types in KILL),
`maxFps:260`, `enableVsync:false`, `inactivityFpsLimit:"minimized"` in options.txt, creative player.

python -I design/playtest/far_fps.py LABEL ROUNDS

Fifteen vehicles (five each of pickup, lav150, bmp2) stand at z 150..190, the camera 120 blocks up at z 0 looking at them;
"empty" is the same view with none. Prints one median frame time per scene and round.
"""
import pathlib
import re
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parents[2]
LOG = ROOT / "build/run/packClient/logs/latest.log"
import os
ALT = os.environ.get("ALT", "60")
LABEL = sys.argv[1]
ROUNDS = int(sys.argv[2])
KINDS = tuple(os.environ.get("KINDS", "pickup,lav150,bmp2").split(","))
SECS = 15


def chat(message):
    subprocess.run([sys.executable, "-I", "design/playtest/mcp.py", "chat.send", '{"message":"%s"}' % message], cwd=ROOT,
                   capture_output=True, text=True)
    time.sleep(0.8)


def sample(since):
    deadline = time.time() + SECS + 40
    while time.time() < deadline:
        text = LOG.read_text(encoding="utf-8", errors="replace")[since:]
        m = re.search(r"\[jegfps\] avg ([\d.]+) fps, min (\d+) fps, frame median ([\d.]+) ms, p99 ([\d.]+) ms", text)
        if m:
            return [float(x) for x in m.groups()]
        time.sleep(2)
    return None


chat("/gamemode creative")
chat("/attribute @s minecraft:gravity base set 0")
chat("/forceload add -30 140 30 200")
time.sleep(5)
chat("/time set noon")
results = {"full": [], "empty": []}
for rnd in range(ROUNDS):
    for scene in ("full", "empty"):
        for kind in KINDS:
            chat("/kill @e[type=jeg:%s,x=-40,y=-62,z=140,dx=80,dy=20,dz=70]" % kind)
        time.sleep(1)
        if scene == "full":
            for i in range(15):
                chat("/summon jeg:%s %d -60 %d {Rotation:[180f,0f]}" % (KINDS[i % 3], -20 + (i % 5) * 9, 150 + (i // 5) * 20))
        chat("/tp @s 0.5 %s 0.5 0 60" % ALT)
        time.sleep(12)
        since = len(LOG.read_text(encoding="utf-8", errors="replace"))
        chat("/jegfps %d" % SECS)
        row = sample(since)
        print(LABEL, rnd, scene, row, flush=True)
        results[scene].append(row)
for scene, rows in results.items():
    frames = sorted(r[2] for r in rows if r)
    print(LABEL, scene, "median frame ms", frames[len(frames) // 2] if frames else None)
for kind in KINDS:
    chat("/kill @e[type=jeg:%s,x=-40,y=-62,z=140,dx=80,dy=20,dz=70]" % kind)
