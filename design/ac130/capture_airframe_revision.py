"""Capture the revised AC-130 from lane B on a disposable copy of an airframe world."""
import argparse
import os
import shutil
import socket
import subprocess
import time

import playtest as pack


PORT = 25602
PLANE = "@e[type=jeg:ac130,limit=1,sort=nearest]"


def connected():
    with socket.socket() as probe:
        probe.settimeout(1)
        return probe.connect_ex(("127.0.0.1", PORT)) == 0


def capture(label, eye, target):
    pack.chat(f"execute at {PLANE} run tp @s {eye} facing {target}")
    time.sleep(1.2)
    pack.photo(label)


def capture_exterior():
    pack.chat("time set noon")
    pack.chat("weather clear")
    pack.chat("gamemode spectator")
    pack.chat("tp @s 0 -58 9")
    time.sleep(2)
    pack.chat("tick freeze")
    capture("ground-wing", "~9 ~10 ~3", "~1 ~4 ~1")
    capture("ground-port-belly", "~6 ~0.5 ~5", "~1 ~2 ~2")
    capture("ground-nose-door", "~3.8 ~0.6 ~11.4", "~ ~0.7 ~9")
    capture("ground-tail", "~6 ~6 ~-17", "~ ~6 ~-12.5")
    pack.chat(f"tag {PLANE} add anim_review")
    pack.chat(f"execute at {PLANE} run tp {PLANE} ~ ~22 ~")
    pack.chat(f"data merge entity {PLANE} {{Motion:[0d,0d,2.4d],OnGround:0b}}")
    pack.chat("jegacmotion fly")
    pack.chat("tick step 30")
    time.sleep(2)
    capture("air-port", "~16 ~3 ~13", "~2 ~3 ~1")
    capture("air-underside", "~5 ~-3.5 ~7", "~ ~1 ~")
    pack.chat("tick unfreeze")


def main(source, capture_scene=capture_exterior, output=None):
    pack.RUN = pack.ROOT / "build/lanes/b/run/packClient"
    if connected():
        raise RuntimeError("Lane B client is already running")
    serial = str(time.time_ns())
    world = "ACExterior" + serial
    username = "ACExt" + serial[-9:]
    pack.EVIDENCE = output or pack.ROOT / "design/ac130/review-model/exterior-revision/pack"
    pack.EVIDENCE.mkdir(parents=True, exist_ok=True)
    shutil.copytree(pack.RUN / "saves" / source, pack.RUN / "saves" / world)
    os.environ["MCP_RUN"] = str(pack.RUN)
    log = pack.RUN / "logs/latest.log"
    command = [
        r".\gradlew.bat", "-Plane=b", "--project-cache-dir", ".gradle-lanes/b", "--no-daemon", "--offline",
        "runPackClient", "-PwithPack", "-PwithMcp", "-Pminecraft_version=26.1.2",
        "-Pfabric_version=0.155.3+26.1.2", "-Ploader_version=0.20.1",
        f"--args=--username {username} --quickPlaySingleplayer {world}",
    ]
    launch = subprocess.Popen(command, cwd=pack.ROOT)
    joined = False
    try:
        deadline = time.monotonic() + 175
        while time.monotonic() < deadline:
            if launch.poll() is not None:
                raise RuntimeError(f"Client exited before joining ({launch.returncode})")
            if connected() and log.is_file() and f"{username} joined the game" in log.read_text(
                    encoding="utf8", errors="replace"):
                joined = True
                break
            time.sleep(2)
        if not joined:
            raise RuntimeError("Lane B join timed out")
        capture_scene()
    finally:
        if joined:
            try:
                pack.chat("jegquitclient")
            except RuntimeError:
                pass
        try:
            launch.wait(timeout=24)
        except subprocess.TimeoutExpired:
            # Match both nonce arguments before terminating a client spawned by this run.
            powershell = (
                "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | "
                f"Where-Object {{ $_.CommandLine -like '*{username}*{world}*' "
                "-and $_.CommandLine -like '*KnotClient*' } | ForEach-Object { Stop-Process -Id $_.ProcessId }"
            )
            subprocess.run(["powershell", "-NoProfile", "-Command", powershell], check=True)
            launch.wait(timeout=30)
        if connected():
            raise RuntimeError("Lane B bridge remains connected after shutdown")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", help="Existing lane B disposable airframe world folder to copy")
    main(parser.parse_args().source)
