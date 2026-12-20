"""Capture matched lane B flight-deck views on an isolated disposable aircraft."""

import argparse
import re
import time

import capture_airframe_revision as lane
import playtest as pack


PLANE = "@e[type=jeg:ac130,tag=flightdeck_review,limit=1]"
CREW = "@e[tag=flightdeck_crew,limit=1]"
SHADERS = re.compile(r"\(Iris\) (Using shaderpack: [^\r\n]+|Shaders are disabled[^\r\n]*)")


def shader():
    log = (pack.RUN / "logs/latest.log").read_text(encoding="utf8", errors="replace")
    matches = SHADERS.findall(log)
    if not matches:
        raise RuntimeError("Iris did not report its shader mode")
    return matches[-1].startswith("Using shaderpack: photon-yftm.zip")


def set_shader(photon):
    if shader() == photon:
        return
    pack.key("iris.keybind.toggleShaders")
    for _ in range(35):
        time.sleep(.4)
        if shader() == photon:
            return
    raise RuntimeError(f"Unable to set Photon={photon}")


def select_seat(desired):
    for _ in range(6):
        if pack.flightstate()[0] == desired:
            return
        pack.key("vehicle_change_seat")
        time.sleep(.65)
    raise RuntimeError(f"Cannot occupy seat {desired}")


def capture_mode():
    for daylight in ("noon", "midnight"):
        pack.chat(f"time set {daylight}")
        pack.chat("gamemode creative")
        pack.chat("tp @s 0 -54 10 180 0")
        pack.chat(f"ride @s mount {PLANE}")
        time.sleep(2)
        for seat in (0, 4, 5):
            select_seat(seat)
            pack.photo(f"{daylight}-seat-{seat}")
        pack.chat("ride @s dismount")
    pack.chat("gamemode spectator")
    lane.capture("midnight-port-off", "~19 ~4.8 ~8", "~14 ~4 ~2")
    pack.chat('summon villager 0 -60 4 {Tags:["flightdeck_crew","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
    try:
        pack.chat(f"ride {CREW} mount {PLANE}")
        time.sleep(2)
        lane.capture("midnight-port-on", "~19 ~4.8 ~8", "~14 ~4 ~2")
        lane.capture("midnight-starboard-on", "~-19 ~4.8 ~8", "~-14 ~4 ~2")
        lane.capture("midnight-tail-on", "~5 ~5 ~-19", "~ ~4.4 ~-14")
        lane.capture("midnight-runway-on", "~8 ~6 ~23", "~ ~3 ~7")
    finally:
        pack.chat(f"kill {CREW}")


def capture_all():
    # The launcher made a disposable copy. Clear the fleet and place a single parked test plane.
    pack.chat("tick unfreeze")
    pack.chat("gamemode creative")
    pack.chat("tp @s 0 -53 9")
    pack.chat("kill @e[type=jeg:ac130]")
    pack.chat('summon jeg:ac130 0 -60 4 {Tags:["flightdeck_review"],Rotation:[180f,0f]}')
    pack.chat("weather clear")
    initial = shader()
    root = pack.EVIDENCE
    try:
        for enabled, mode in ((True, "photon"), (False, "unshaded")):
            set_shader(enabled)
            pack.EVIDENCE = root / mode
            pack.EVIDENCE.mkdir(parents=True, exist_ok=True)
            capture_mode()
    finally:
        set_shader(initial)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source")
    parser.add_argument("revision", choices=("before", "after"))
    args = parser.parse_args()
    lane.main(args.source, capture_all, pack.ROOT / "design/ac130/review-flightdeck" / args.revision)
