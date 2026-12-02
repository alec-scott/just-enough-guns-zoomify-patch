"""What a vehicle type costs the client to draw, by the b2d5e29 method: the same scene, `/jegfps`, in the pack client.

Twelve parked vehicles of one type stand in three rows of four in front of the camera; each type is sampled for SECONDS
after a warm-up, the types interleaved over ROUNDS rounds, once per time of day. Needs a running pack client with mcpfabric
(`runPackClient -PwithPack -PwithMcp ...`), `maxFps:260`, `enableVsync:false` and `inactivityFpsLimit:"minimized"` in
build/run/packClient/options.txt, a creative player in flat open ground at x 0, z 90 (the ArmourTest world is one).

python -I design/playtest/draw_fps.py none,lav150,lav25 3 noon,midnight

It kills every jeg:lav25, lav150 and bmp2 in the world first (edit KILL to change), so don't run it in a world you keep.
Prints one line per sample and a summary of the median frame time per type; "none" is the empty scene.
"""
import pathlib
import re
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parents[2]
LOG = ROOT / "build/run/packClient/logs/latest.log"
KILL = ("lav25", "lav150", "bmp2")
KINDS = sys.argv[1].split(",")
ROUNDS = int(sys.argv[2])
TIMES = sys.argv[3].split(",")
COUNT = 12
SECS = 15


def chat(message):
    subprocess.run([sys.executable, "-I", "design/playtest/mcp.py", "chat.send", '{"message":"%s"}' % message], cwd=ROOT,
                   capture_output=True, text=True)


def sample(since):
    deadline = time.time() + SECS + 40
    while time.time() < deadline:
        text = LOG.read_text(encoding="utf-8", errors="replace")[since:]
        m = re.search(r"\[jegfps\] avg ([\d.]+) fps, min (\d+) fps, frame median ([\d.]+) ms, p99 ([\d.]+) ms", text)
        if m:
            return [float(x) for x in m.groups()]
        time.sleep(2)
    return None


results = {}
for time_of_day in TIMES:
    chat("/time set " + time_of_day)
    for rnd in range(ROUNDS):
        for kind in KINDS:
            for victim in KILL:
                chat("/kill @e[type=jeg:%s]" % victim)
            time.sleep(1)
            if kind != "none":
                for i in range(COUNT):
                    chat("/summon jeg:%s %d -60 %d {Rotation:[180f,0f]}" % (kind, -9 + (i % 4) * 6, 96 + (i // 4) * 8))
            chat("/tp @s 0.5 -57 82.5 0 8")
            time.sleep(12)
            since = len(LOG.read_text(encoding="utf-8", errors="replace"))
            chat("/jegfps %d" % SECS)
            row = sample(since)
            print(time_of_day, rnd, kind, row, flush=True)
            results.setdefault((time_of_day, kind), []).append(row)
print()
for (time_of_day, kind), rows in results.items():
    frames = sorted(r[2] for r in rows if r)
    print(time_of_day, kind, "median frame ms", frames[len(frames) // 2] if frames else None, "rounds", [r[2] if r else None for r in rows])
