"""Photograph the parked AC-130 or measure exterior frame times.

From the repo root, with both lanes reserved and no other client running,
use the lane A Gradle lock and allow 1200 s for the live command:
    python design/ac130/walkaround.py --bench-balanced=block01-current
Use a fresh label for each build/session. Output goes to
design/ac130/review-model/perf-current/balanced/draw-<label>.csv.
The two warmup rows are unscored. Require all six scored pairs, then take
the median of the six AC/LAV frame-time ratios. Randomize build order in
each matched block and use this same protocol on both builds. Compare the
current median to 1.05 times the matched baseline median. A current-only
run checks order sensitivity and cannot replace the original benchmark.
Legacy --bench=<label> retains its original format and order.

Offline comparison of matched balanced files (baseline first):
    python design/ac130/compare_balanced.py baseline.csv current.csv
Exit codes are 0 within budget, 1 over budget and 2 for invalid inputs.
Offline verification: python -B design/ac130/test_balanced_benchmark.py
"""

import json
import math
import re
import os
import shutil
import socket
import subprocess
import sys
import time

import playtest as pack


PLANE = "@e[type=jeg:ac130,limit=1,sort=nearest]"
OUTPUT = pack.ROOT / "design/ac130/review-model"
FIX = OUTPUT / "fix"
FOLLOWUP = OUTPUT / "fix2"
DYES = ("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
        "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black")


def relative(position):
    return " ".join(f"~{value:.3f}" for value in position)


def camera(label, eye, target):
    if len(sys.argv) > 1 and label not in sys.argv[1:]:
        return
    pack.chat(f"execute at {PLANE} run tp @s {relative(eye)} facing {relative(target)}")
    time.sleep(0.7)
    pack.photo(label)


def capture_mode(mode, exterior_fix):
    if "--followup" in sys.argv:
        pack.EVIDENCE = FOLLOWUP / ("before" if "--before" in sys.argv else "after") / mode
        pack.EVIDENCE.mkdir(parents=True, exist_ok=True)
        pack.chat(f"execute at {PLANE} run tp @s ~3.8 ~1.8 ~-17.5 facing ~ ~2.2 ~-12.8")
        time.sleep(.7)
        pack.photo("ramp-aft-fuselage")
        if "--before" not in sys.argv:
            crew = "@e[tag=tail_light_crew,limit=1]"
            pack.chat('summon villager 0 -60 4 {Tags:["tail_light_crew","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
            pack.chat(f"ride {crew} mount {PLANE}")
            try:
                pack.chat("time set midnight")
                pack.chat("tick step 16")
                pack.chat(f"execute at {PLANE} run tp @s ~3.0 ~3.0 ~-20 facing ~ ~4.25 ~-15.75")
                time.sleep(2)
                pack.photo("tail-position-light")
            finally:
                pack.chat(f"kill {crew}")
                pack.chat("time set noon")
        return
    pack.EVIDENCE = (FIX / "after" if exterior_fix or "--colour" in sys.argv else OUTPUT) / mode
    pack.EVIDENCE.mkdir(parents=True, exist_ok=True)
    for angle in range(0, 360, 30):
        radians = math.radians(angle)
        radius = 26 + 4 * abs(math.sin(radians))
        camera(f"orbit-{angle:03}", (radius * math.sin(radians), 1.6,
                                     -2.5 + radius * math.cos(radians)), (0, 4.1, -2.5))

    for label, eye, target in (
        ("nose-radome", (2.6, 2.8, 15.4), (0, 2, 11.5)),
        ("chin-sensors", (2.8, 0.45, 12.8), (0, 0.6, 9.7)),
        ("port-sensor", (5.3, 0.7, 4.9), (2.4, 0.5, 3.2)),
        ("flight-deck-glazing", (4.5, 5.1, 13.3), (0.8, 4.1, 10.1)),
        ("nose-gear", (3.8, 0.7, 11.4), (0, 0.7, 9.3)),
        ("port-main-gear", (4.7, 0.28, 3.2), (2.1, 0.55, 0)),
        ("starboard-main-gear", (-4.7, 0.28, 3.2), (-2.1, 0.55, 0)),
        ("upper-wing", (10, 9, -1), (9, 4.6, -1)),
        ("tail-fin", (5.4, 9.4, -16), (0, 8, -12.5)),
        ("ramp-aft-fuselage", (3.8, 1.8, -17.5), (0, 2.2, -12.8)),
        ("silhouette-front", (0, 4, 37.5), (0, 4, -2.5)),
        ("silhouette-port", (40, 4, -2.5), (0, 4, -2.5)),
        ("silhouette-rear", (0, 4, -42.5), (0, 4, -2.5)),
        ("silhouette-top", (0, 44, -2.65), (0, 4, -2.5)),
    ):
        camera(label, eye, target)

    rig = json.loads((OUTPUT.parent / "rig.json").read_text(encoding="utf8"))
    for name, (x, y, z) in rig["muzzle_locators_from_source"].items():
        camera(name.replace("_", "-"), (x + 3.2, y + 0.55, z + 1.15), (x - 0.45, y, z))
    for side, sign in (("port", 1), ("starboard", -1)):
        for station, x, y in (("inner", 5.19, 3.91), ("outer", 10.4, 4.12)):
            camera(f"{side}-{station}-nacelle", (sign * (x + 1.7), y + 0.7, 8),
                   (sign * x, y, 3.46))

    if "--colour" in sys.argv:
        return
    if exterior_fix:
        for dye in DYES:
            pack.chat(f'data merge entity {PLANE} {{Paint:"{dye}"}}')
            camera(f"dye-{dye}", (12, 2.2, 14), (3, 2.75, 4))
        pack.chat(f'data merge entity {PLANE} {{Paint:""}}')
        pack.chat("time set midnight")
        crew = "@e[tag=exterior_crew,limit=1]"
        pack.chat('summon villager 0 -60 4 {Tags:["exterior_crew","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
        pack.chat(f"ride {crew} mount {PLANE}")
        pack.chat("tick step 4")
        try:
            camera("tail-fin-night", (5.4, 12.8, -19), (0, 10.4, -14.5))
            camera("tailplane-night", (11.3, 6, -18.5), (7, 4.5, -14.4))
        finally:
            pack.chat(f"ride {crew} dismount")
            pack.chat(f"tp {crew} 0 -60 100")
            pack.chat(f"kill {crew}")
            pack.chat(f"tp {PLANE} 0.5 -60 4.5 0 0")
            pack.chat("time set noon")


    # Shoot below the runway last, then let the aircraft settle before switching modes.
    pack.chat(f"execute at {PLANE} run tp {PLANE} ~ ~12 ~")
    try:
        pack.chat("tick step 4")
        time.sleep(0.7)
        camera("underside", (2.4, -3.3, 5), (0, 0.2, 1.5))
    finally:
        pack.chat(f"tp {PLANE} 0.5 -60 4.5 0 0")
        pack.chat("tick unfreeze")
        time.sleep(2)
        pack.chat("tick freeze")


def assert_shader(expected):
    for attempt in range(18):
        log = (pack.RUN / "logs/latest.log").read_text(encoding="utf8", errors="replace")
        modes = re.findall(r"\(Iris\) (Using shaderpack: [^\r\n]+|Shaders are disabled[^\r\n]*)", log)
        if modes and modes[-1].startswith(expected):
            return
        time.sleep(0.7)
    raise RuntimeError(f"Iris did not report {expected}")


def capture(exterior_fix, shaders_off_only):
    pack.chat("time set noon")
    pack.chat("weather clear")
    pack.chat("gamemode spectator")
    pack.chat("tick freeze")
    try:
        if not shaders_off_only:
            capture_mode("photon", exterior_fix)
        if "--colour" in sys.argv or "--photon-only" in sys.argv:
            return
        pack.key("iris.keybind.toggleShaders")
        try:
            assert_shader("Shaders are disabled")
            time.sleep(3)
            capture_mode("shaders-off", exterior_fix)
        finally:
            pack.key("iris.keybind.toggleShaders")
            assert_shader("Using shaderpack: photon-yftm.zip")
    finally:
        pack.chat("tick unfreeze")

def sample_vehicle(round_number, kind):
    for victim in ("lav150", "ac130"):
        pack.chat(f"kill @e[type=jeg:{victim}]")
    for i in range(12):
        x, z = -18 + (i % 4) * 12, 103 + (i // 4) * 17
        pack.chat(f"summon jeg:{kind} {x} -60 {z} {{Rotation:[180f,0f]}}")
    time.sleep(12)
    log = pack.RUN / "logs/latest.log"
    offset = log.stat().st_size
    pack.chat("jegfps 15")
    deadline = time.monotonic() + 55
    while time.monotonic() < deadline:
        line = re.search(rb"\[jegfps\] avg .*?frame median ([\d.]+) ms",
                         log.read_bytes()[offset:])
        if line:
            return line[1].decode()
        time.sleep(2)
    raise RuntimeError(f"No FPS sample for round {round_number}, {kind}")


def balanced_path(label):
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,80}", label):
        raise ValueError("Use a fresh 1-80 character label with letters, digits, _ or -")
    return OUTPUT / "perf-current" / "balanced" / f"draw-{label}.csv"


def benchmark(label, balanced=False):
    pack.chat("time set noon")
    pack.chat("weather clear")
    pack.chat("gamemode creative")
    pack.chat("tp @s 0.5 -57 82.5 0 8")
    result = balanced_path(label) if balanced else FOLLOWUP / f"draw-{label}.csv"
    result.parent.mkdir(parents=True, exist_ok=True)
    with result.open("x" if balanced else "w", encoding="utf8") as report:
        header = "round,kind,frame_median_ms"
        report.write(header + (",phase,sequence,position" if balanced else "") + "\n")
        for number in (range(7) if balanced else range(1, 4)):
            # Round zero uses the full sampling procedure for each unscored warmup.
            kinds = ("lav150", "ac130")
            if balanced and number and number % 2 == 0:
                kinds = kinds[::-1]
            for position, kind in enumerate(kinds, 1):
                sample = f"{number},{kind},{sample_vehicle(number, kind)}"
                if balanced:
                    phase = "scored" if number else "warmup"
                    sample += f",{phase},{2 * number + position},{position}"
                print(sample, flush=True)
                report.write(sample + "\n")
                report.flush()

def benchmark_args(args):
    if any(arg.startswith("--bench-balanced") for arg in args):
        if len(args) != 1 or not args[0].startswith("--bench-balanced="):
            raise SystemExit("Use --bench-balanced=<label> alone")
        label = args[0].split("=", 1)[1]
        path = balanced_path(label)
        if path.exists():
            raise FileExistsError(path)
        return label, True, []
    label = next((arg.split("=", 1)[1] for arg in args if arg.startswith("--bench=")), None)
    return label, False, [arg for arg in args if not arg.startswith("--bench=")]


def main():
    bench, balanced, sys.argv[1:] = benchmark_args(sys.argv[1:])
    # A manual client can run without an MCP bridge.
    if bench is not None and pack.game_processes():
        raise RuntimeError("Minecraft client already running. Benchmark cancelled.")
    os.environ["MCP_RUN"] = str(pack.RUN)
    port = json.loads((pack.RUN / "config/mcpfabric.config.json").read_text())["port"]
    exterior_fix = "--exterior-fix" in sys.argv
    shaders_off_only = "--shaders-off-only" in sys.argv
    if shaders_off_only:
        sys.argv.remove("--shaders-off-only")
    sys.argv = [arg for arg in sys.argv if arg != "--exterior-fix"]
    if exterior_fix:
        sys.argv.extend(f"dye-{dye}" for dye in DYES)
        sys.argv.extend(("tail-fin-night", "tailplane-night"))
    with socket.socket() as probe:
        if probe.connect_ex(("127.0.0.1", port)) == 0:
            raise RuntimeError("Pack bridge already occupied")
    world = "AC130Walk" + str(time.time_ns())
    name = "ACWalk" + str(time.time_ns())[-9:]
    shutil.copytree(pack.ROOT / "build/run/packClient/saves/AC130Airframe",
                    pack.RUN / "saves" / world)
    options = pack.RUN / "options.txt"
    original_options = options.read_bytes() if bench or exterior_fix else None
    if original_options is not None:
        settings = original_options
        if bench:
            settings = re.sub(rb"(?m)^enableVsync:[^\r\n]*", b"enableVsync:false", settings)
            settings = re.sub(rb"(?m)^maxFps:[^\r\n]*", b"maxFps:260", settings)
        if exterior_fix:
            settings = re.sub(rb"(?m)^entityShadows:[^\r\n]*", b"entityShadows:false", settings)
        options.write_bytes(settings)
    launch = subprocess.Popen([
        r".\gradlew.bat", "--offline", "runPackClient", "-PwithPack", "-PwithMcp",
        "-Pminecraft_version=26.1.2", "-Pfabric_version=0.155.3+26.1.2",
        "-Ploader_version=0.20.1",
        f"--args=--username {name} --quickPlaySingleplayer {world}",
    ], cwd=pack.ROOT)
    joined = False
    restore_shaders_off = False
    try:
        deadline = time.monotonic() + 180
        while time.monotonic() < deadline:
            if launch.poll() is not None:
                raise RuntimeError(f"Pack client exited before join ({launch.returncode})")
            log_path = pack.RUN / "logs/latest.log"
            if log_path.is_file():
                log = log_path.read_text(encoding="utf8", errors="replace")
                if f"{name} joined the game" in log:
                    with socket.socket() as probe:
                        if probe.connect_ex(("127.0.0.1", port)) == 0:
                            joined = True
                            break
            time.sleep(2)
        if not joined:
            raise RuntimeError("Pack client join timed out")
        time.sleep(4)
        log = log_path.read_text(encoding="utf8", errors="replace")
        modes = re.findall(r"\(Iris\) (Using shaderpack: [^\r\n]+|Shaders are disabled[^\r\n]*)", log)
        if modes and modes[-1].startswith("Shaders are disabled"):
            pack.key("iris.keybind.toggleShaders")
            restore_shaders_off = True
        assert_shader("Using shaderpack: photon-yftm.zip")
        if "--flight-only" not in sys.argv and (len(sys.argv) > 1 or not bench):
            capture(exterior_fix, shaders_off_only)
        if "--followup" in sys.argv or "--flight-only" in sys.argv:
            from exterior_flight import capture_flight
            capture_flight(PLANE)
        if bench:
            benchmark(bench, balanced)
    finally:
        try:
            if joined:
                if restore_shaders_off:
                    pack.key("iris.keybind.toggleShaders")
                    assert_shader("Shaders are disabled")
                try:
                    pack.chat("jegquitclient")
                except RuntimeError:
                    # Shutdown can close the HTTP connection before sending a reply.
                    pass
            code = launch.wait(timeout=25)
            if code and joined:
                raise RuntimeError(f"Pack launch returned {code}")
        finally:
            if original_options is not None:
                options.write_bytes(original_options)
            # Match both unique launch arguments before touching any client process.
            command = (
                "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | "
                f"Where-Object {{ $_.CommandLine -like '*{name}*{world}*' "
                "-and $_.CommandLine -like '*KnotClient*' } | "
                "ForEach-Object { Stop-Process -Id $_.ProcessId }"
            )
            if any(world in line and name in line for line in pack.game_processes()):
                subprocess.run(["powershell", "-NoProfile", "-Command", command], check=True)
            if launch.poll() is None:
                launch.wait(timeout=35)
            if any(world in line and name in line for line in pack.game_processes()):
                raise RuntimeError("Walk-around client is still running")


if __name__ == "__main__":
    main()
