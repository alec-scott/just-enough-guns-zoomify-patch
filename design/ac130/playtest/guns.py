"""AC-130H guns play-test (task 01a26cae): one gunner in seat 1 toggles 20/40/105 mm. Pack client with mcpfabric, Photon,
a disposable copy of AC130Airframe.

Parked, day and night: unzoomed first person at each gun after a switch, zoomed sensor before and after switches, each
gun fired at its 400/600/800 marker, the port guns from outside near and far. In flight: the scenic circle with the
pilot moved to the guns, the seek-key lock on the circle's centre, screenshots at 0/90/180/270 degrees of the orbit,
the mouse thrown, a nudge and the release.

python -I design/ac130/playtest/guns.py
python -I design/ac130/playtest/guns.py --range-only

Evidence goes to design/ac130/review-guns/single-gunner/, with a log of every count in log.txt.
The range-only follow-up puts each elevated wall in a separate firing lane and saves its own evidence.
"""
import json
import math
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[3]
RUN = ROOT / 'build/run/packClient'
SOURCE = ROOT / 'build/run/packClient/saves/AC130Airframe'
RANGE_ONLY = '--range-only' in sys.argv[1:]
EVIDENCE = ROOT / 'design/ac130/review-guns' / ('range-followup' if RANGE_ONLY else 'single-gunner')
BRIDGE = ROOT / 'design/playtest/mcp.py'
STAMP = str(int(time.time()))
WORLD = 'AC130Guns' + STAMP
NAME = 'ACGuns' + STAMP[-7:]
JDK = (os.environ.get('JEG_PLAYTEST_JDK') or os.environ.get('JAVA_HOME')
       or str(Path(ROOT.anchor) / 'BuildCache/JEG-local/jdk-25'))
LOG = []

AMMO = ('{Energy:100000,Items:{Items:[{Slot:0b,id:"jeg:small_shell",count:64},{Slot:1b,id:"jeg:small_shell",count:64},'
        '{Slot:2b,id:"jeg:small_shell",count:64},{Slot:3b,id:"jeg:autocannon_shell",count:64},'
        '{Slot:4b,id:"jeg:shell_105mm_he",count:16}]}}')
GROUND = -61
GUNS = ((1, 400, 'twenty', 70), (2, 600, 'forty', 70), (3, 800, 'onezerofive', 1))
REST = {1: 31.5, 2: 25.1, 3: 20.0}


def note(*parts):
    line = ' '.join(str(p) for p in parts)
    print(line, flush=True)
    LOG.append(line)


def rpc(method, params=None, dest=None):
    args = [sys.executable, '-I', str(BRIDGE), method, json.dumps(params or {})]
    if dest:
        args.append(str(dest))
    result = subprocess.run(args, capture_output=True, text=True, timeout=30, env=os.environ)
    if result.returncode:
        raise RuntimeError(result.stderr.splitlines()[-1] if result.stderr else 'bridge request failed')
    if dest and not Path(dest).exists():
        raise RuntimeError(result.stdout)
    return result.stdout


def chat(command):
    rpc('chat.send', {'message': '/' + command})


def log_text():
    return (RUN / 'logs/latest.log').read_text(encoding='utf8', errors='replace')


def answer(command, pattern, wait=4.0):
    """Runs a command and returns the first match of pattern in what it printed to the log."""
    offset = len(log_text())
    chat(command)
    deadline = time.monotonic() + wait
    while time.monotonic() < deadline:
        m = re.search(pattern, log_text()[offset:])
        if m:
            return m
        time.sleep(.15)
    return None


def since(offset, pattern):
    return re.findall(pattern, log_text()[offset:])


def count(selector):
    m = answer('execute if entity ' + selector, r'(?:Test passed\. Count: (\d+)|Test failed|No entity was found)')
    return int(m[1]) if m and m[1] else 0


def holes(box):
    m = answer(f'fill {box} glass replace air', r'(?:[Ff]illed (\d+)|No blocks)')
    return int(m[1]) if m and m[1] else 0


def photo(label):
    chat('jegclearchat')
    time.sleep(.5)
    rpc('vision.screenshot', dest=EVIDENCE / (label + '.png'))


def key(binding, ticks=1):
    chat(f'jegkey {binding} {ticks}')


def flightstate():
    m = answer('jegflightstate', r'\[flightstate\] (.*)')
    if not m:
        raise RuntimeError('no flight telemetry')
    seat, x, y, z, yaw, pitch, speed, throttle, ground = m[1].split()
    return int(seat), float(x), float(y), float(z), float(yaw), float(pitch), float(speed), float(throttle), ground == 'true'


def seat(wanted):
    for _ in range(8):
        if flightstate()[0] == wanted:
            return
        key('vehicle_change_seat')
        time.sleep(.5)
    raise RuntimeError(f'seat {wanted} unreachable')


def select(gun):
    """The hotbar number picks the gunner's weapon: 1 = 20 mm, 2 = 40 mm, 3 = 105 mm."""
    key(f'key.hotbar.{gun}')
    time.sleep(.6)


def marker(rng, tag, z=0):
    """A white wall two blocks behind a 3x3 grid of armour stands, all facing the aircraft at x 0."""
    x = rng
    chat(f'fill {x + 2} {GROUND + 1} {z - 7} {x + 2} {GROUND + 13} {z + 7} white_stained_glass')
    chat(f'fill {x + 2} {GROUND + 5} {z - 1} {x + 2} {GROUND + 7} {z + 1} red_stained_glass')
    chat(f'fill {x - 1} {GROUND + 1} {z - 3} {x + 1} {GROUND + 1} {z + 3} smooth_stone')
    chat(f'kill @e[type=armor_stand,tag={tag}]')
    for dz in (-2, 0, 2):
        for dy in (1, 3, 5):
            chat(f'summon armor_stand {x} {GROUND + 1 + dy - 1} {z + dz + .5} {{Tags:["{tag}"],NoGravity:1b,Rotation:[90f,0f]}}')


def wall_box(rng, z=0):
    return f'{rng + 2} {GROUND + 1} {z - 7} {rng + 2} {GROUND + 13} {z + 7}'


def summon_plane(tag, x, y, z, extra=''):
    chat(f'kill @e[type=jeg:ac130,tag={tag}]')
    chat(f'summon jeg:ac130 {x} {y} {z} ' + AMMO[:-1] + f',Tags:["{tag}"],Rotation:[0f,0f]{extra}}}')
    time.sleep(1.5)


def board(tag):
    chat(f'ride @s mount @e[type=jeg:ac130,tag={tag},limit=1]')
    time.sleep(1.0)


def aim(x, y, z):
    chat(f'rotate @s facing {x} {y} {z}')
    time.sleep(.6)


def rounds():
    return count('@e[type=jeg:bullet]'), count('@e[type=jeg:cannon_shell]')


def parked_pass(daylight):
    note(f'--- parked, {daylight}')
    chat('time set ' + daylight)
    time.sleep(3)
    for gun, rng, tag, ticks in GUNS:
        marker(rng, tag)
    time.sleep(2)
    board('guns_parked')
    note('rounds in the air after boarding:', rounds())
    seat(1)
    time.sleep(1.0)
    note('rounds in the air at the guns, before any fire input:', rounds())
    # Unzoomed: the eye moves to each gun on a switch. Looking out of the port (yaw -90) along each gun's rest bore,
    # and level, where a parked gunner looks over the port's top.
    for gun, rng, tag, ticks in GUNS:
        select(gun)
        note(f'rounds in the air after selecting gun {gun}:', rounds())
        chat(f'rotate @s -90 {REST[gun]}')
        time.sleep(.8)
        photo(f'{daylight}-fp-gun{gun}')
        aim(rng, GROUND + 4, .5)
        photo(f'{daylight}-fp-gun{gun}-level')
    aim(400, GROUND + 4, .5)
    # Zoomed: one sensor view whatever the gun; only the bore marker and arc change.
    select(1)
    key('key.use', 360)
    time.sleep(1.5)
    for gun, label in ((1, 'gun1'), (2, 'gun2'), (3, 'gun3'), (1, 'gun1-again')):
        select(gun)
        time.sleep(.4)
        photo(f'{daylight}-zoom-{label}')
    time.sleep(14)
    # Each gun at its marker through the zoomed sensor, as a gunner fires: the rounds go from the muzzle to what the
    # crosshair is on (the middle armour stand).
    for gun, rng, tag, ticks in GUNS:
        select(gun)
        key('reload')
        time.sleep(9 if gun == 1 else 6)
        before = count(f'@e[type=armor_stand,tag={tag}]')
        chat('kill @e[type=jeg:bullet]')
        chat('kill @e[type=jeg:cannon_shell]')
        key('key.use', 120 + ticks)
        time.sleep(1.2)
        aim(rng, GROUND + 3, .5)
        photo(f'{daylight}-gun{gun}-aim')
        key('key.attack', 2 if gun == 3 else ticks)
        time.sleep(.3)
        kind = 'jeg:cannon_shell' if gun == 3 else 'jeg:bullet'
        pos = answer(f'data get entity @e[type={kind},sort=furthest,limit=1] Pos', r'has the following entity data: \[([^\]]*)\]')
        motion = answer(f'data get entity @e[type={kind},sort=furthest,limit=1] Motion', r'has the following entity data: \[([^\]]*)\]')
        note(f'gun {gun} round: pos {pos[1] if pos else "none"}, motion {motion[1] if motion else "none"}')
        photo(f'{daylight}-gun{gun}-firing')
        last = None
        for _ in range(12):
            time.sleep(.15)
            pos = answer(f'data get entity @e[type={kind},sort=furthest,limit=1] Pos', r'has the following entity data: \[([^\]]*)\]')
            if not pos:
                break
            last = pos[1]
        note(f'gun {gun} furthest round last seen at {last}')
        time.sleep(3.0 + ticks / 20)
        after = count(f'@e[type=armor_stand,tag={tag}]')
        note(f'gun {gun} at {rng}: armour stands {before} -> {after}, wall holes {holes(wall_box(rng))}')
    chat('ride @s dismount')
    time.sleep(1)
    chat('gamemode spectator')
    for gun, rng, tag, ticks in GUNS:
        chat(f'tp @s {rng - 14} {GROUND + 8} 10 facing {rng + 2} {GROUND + 6} 0')
        time.sleep(2.5)
        photo(f'{daylight}-marker-{rng}')
    # The port guns from outside, near and far (LOD 0, 1 and 2).
    for dist in (14, 70, 160):
        chat(f'tp @s {dist + 2.5} -58.5 -29 facing 2.5 -58.8 -29')
        time.sleep(3)
        photo(f'{daylight}-port-guns-{dist}m')
    chat('gamemode creative')
    chat('tp @s 4 -59 -10')
    time.sleep(1)


def elevated_range_pass(daylight):
    """One wall at a time and room below the line of sight for the 105 mm shell's drop."""
    chat('time set ' + daylight)
    misses = []
    for gun, distance, _, _ in reversed(GUNS):
        case = f'{daylight}-{distance}'
        wall = f'{distance} -55 -48 {distance} -5 -12'
        chat(f'fill {wall} white_stained_glass')
        chat(f'fill {distance} -19 -33 {distance} -13 -27 red_stained_glass')
        if holes(wall) != 0:
            raise RuntimeError(f'{case} wall was incomplete before firing')

        chat('teleport @s 4 -19 -30')
        summon_plane('guns_range', '0.5', '-20', '-30',
                     ',LoadedWeaponAmmo:[{WeaponSlot:0,LoadedAmmo:300},{WeaponSlot:1,LoadedAmmo:16},'
                     '{WeaponSlot:2,LoadedAmmo:1}]')
        board('guns_range')
        seat(1)
        select(gun)
        _, x, y, z, _, _, speed, _, ground = flightstate()
        if not ground or abs(y + 20) > 1 or speed > 0.1:
            raise RuntimeError(f'{case} fixture was not parked on the elevated platform: y={y}, speed={speed}, ground={ground}')
        key('key.use', 360)
        time.sleep(1.2)
        aim(distance, -14, -30.5)
        photo(f'{case}-aim')
        key('key.attack', {1: 55, 2: 176, 3: 2}[gun])
        time.sleep({1: 5, 2: 11, 3: 4}[gun])
        chat('ride @s dismount')
        chat('gamemode spectator')
        chat(f'tp @s {distance - 34} -14 -34 facing {distance} -18 -30')
        time.sleep(3)
        photo(f'{case}-after')
        measured = answer(f'fill {wall} glass replace air', r'(?i)(?:filled (\d+)|no blocks)')
        if measured is None:
            raise RuntimeError(f'{case} did not return a wall damage count')
        damage = int(measured[1] or 0)
        note(f'{case} blocks: gun {gun}, parked at ({x:.2f}, {y:.2f}, {z:.2f}), wall holes {damage}')
        chat(f'fill {wall} air')
        chat('gamemode creative')
        if damage == 0:
            misses.append(case)
    return misses


def bearing(cx, cz):
    s = flightstate()
    return math.degrees(math.atan2(s[3] - cz, s[1] - cx)), math.hypot(s[1] - cx, s[3] - cz), s


def orbit_pass():
    note('--- scenic circle: pilot spools up, circles, moves to the guns and locks the centre')
    chat('time set noon')
    chat('tick freeze')
    chat(f'tp @s 4 {GROUND + 200} -40')
    time.sleep(1)
    summon_plane('guns_air', '0.5', str(GROUND + 200), '-40', ',Motion:[0.0d,0.0d,2.6d]')
    board('guns_air')
    seat(0)
    chat('tick unfreeze')
    key('key.forward', 140)
    time.sleep(8.5)
    # "Circling X .. Z .." is an overlay message, not in the log: the centre is the block the aircraft is over when
    # Jump goes down, and the yaw falling (a left orbit) shows the circle flying.
    s = flightstate()
    key('key.jump', 2)
    cx, cz = math.floor(s[1]) + .5, math.floor(s[3]) + .5
    time.sleep(3.0)
    t = flightstate()
    note(f'circling {cx} {cz}: yaw {s[4]:.1f} -> {t[4]:.1f} in 3 s, roll shown by speed {t[6]:.2f}')
    if (t[4] - s[4] + 540) % 360 - 180 > -2:
        note('circle did not start')
        raise RuntimeError('no scenic circle')
    seat(1)
    aim(cx, GROUND + 1, cz)
    for gun in (1, 2, 3):
        select(gun)
        time.sleep(.6)
        photo(f'orbit-fp-gun{gun}')
    select(1)
    key('key.use', 1200)
    time.sleep(1.0)
    aim(cx, GROUND + 1, cz)
    offset = len(log_text())
    key('vehicle_seek', 2)
    time.sleep(1.0)
    note('lock:', since(offset, r'(Locked on [^\r\n]*|Nothing under[^\r\n]*|Zoom the sensor[^\r\n]*)'))
    photo('orbit-lock-join')
    for _ in range(60):
        b, r, s = bearing(cx, cz)
        if r > 240:
            break
        time.sleep(.5)
    start, _, _ = bearing(cx, cz)
    last, swept, quarter = start, 0.0, 0
    note(f'on the ring at bearing {start:.0f}')
    photo('orbit-lock-000')
    deadline = time.monotonic() + 80
    while quarter < 4 and time.monotonic() < deadline:
        time.sleep(.4)
        b, r, s = bearing(cx, cz)
        swept += abs((b - last + 540) % 360 - 180)
        last = b
        if quarter == 1 and 140 < swept < 170:
            chat('jegstick 30 15 10')
        if swept >= (quarter + 1) * 90:
            quarter += 1
            photo(f'orbit-lock-{quarter * 90:03d}')
            note(f'{quarter * 90} deg: radius {r:.0f}, y {s[2]:.0f}, speed {s[6]:.2f}')
    note(f'swept {swept:.0f} degrees')
    key('vehicle_switch_weapon')
    time.sleep(.6)
    photo('orbit-lock-switched')
    offset = len(log_text())
    key('key.forward', 20)
    time.sleep(1.5)
    photo('orbit-lock-nudged')
    key('vehicle_seek', 2)
    time.sleep(1.0)
    note('release:', since(offset, r'(Lock released|Lock lost|Locked on [^\r\n]*)'))
    photo('orbit-released')
    chat('ride @s dismount')
    chat('kill @e[type=jeg:ac130,tag=guns_air]')
    chat('tp @s 4 -59 -10')
    time.sleep(1)


def game_processes():
    command = ("Get-CimInstance Win32_Process -Filter \"Name='java.exe' OR Name='javaw.exe'\" | "
               "ForEach-Object { [string]$_.ProcessId + ' ' + $_.CommandLine }")
    return subprocess.check_output(['powershell', '-NoProfile', '-Command', command],
                                   text=True, timeout=10).splitlines()


def main():
    os.chdir(ROOT)
    os.environ['MCP_RUN'] = str(RUN)
    port = json.loads((RUN / 'config/mcpfabric.config.json').read_text())['port']
    with socket.socket() as probe:
        if probe.connect_ex(('127.0.0.1', port)) == 0:
            raise RuntimeError('pack bridge already occupied')
    shutil.copytree(SOURCE, RUN / 'saves' / WORLD)
    if EVIDENCE.exists() and not RANGE_ONLY:
        shutil.rmtree(EVIDENCE)
    EVIDENCE.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ, JAVA_HOME=JDK)
    launch = subprocess.Popen(['cmd', '/c', 'gradlew.bat', '--offline', 'runPackClient', '--no-daemon', '-PwithPack', '-PwithMcp',
                               '-Pminecraft_version=26.1.2', '-Pfabric_version=0.155.3+26.1.2', '-Ploader_version=0.20.1',
                               '--args=--username ' + NAME + ' --quickPlaySingleplayer ' + WORLD], env=env)
    try:
        deadline = time.monotonic() + 420
        while time.monotonic() < deadline:
            if launch.poll() is not None:
                raise RuntimeError('client exited before join')
            if (RUN / 'logs/latest.log').exists() and NAME + ' joined the game' in log_text():
                with socket.socket() as probe:
                    if probe.connect_ex(('127.0.0.1', port)) == 0:
                        break
            time.sleep(2)
        else:
            raise RuntimeError('join timed out')
        time.sleep(6)
        modes = re.findall(r'\(Iris\) (Using shaderpack: [^\r\n]+|Shaders are disabled[^\r\n]*)', log_text())
        note('shader state:', modes[-1] if modes else 'unreported')
        if not modes or 'photon' not in modes[-1].lower():
            key('iris.keybind.toggleShaders')
            time.sleep(6)
            modes = re.findall(r'\(Iris\) (Using shaderpack: [^\r\n]+|Shaders are disabled[^\r\n]*)', log_text())
            note('shader state now:', modes[-1] if modes else 'unreported')
        chat('gamemode creative')
        chat('gamerule command_block_output false')
        chat('gamerule tnt_explodes true')
        chat('gamerule advance_time false')
        chat('forceload add -16 -48 400 47')
        chat('forceload add 401 -48 816 47')
        time.sleep(4)
        if RANGE_ONLY:
            chat('fill -20 -21 -50 20 -21 -10 stone')
            misses = []
            for daylight in ('noon', 'midnight'):
                misses.extend(elevated_range_pass(daylight))
            if misses:
                raise RuntimeError(f'No wall damage recorded for: {", ".join(misses)}')
        else:
            chat('tp @s 4 -59 -10')
            summon_plane('guns_parked', '0.5', str(GROUND + 1), '-30')
            for daylight in ('noon', 'midnight'):
                parked_pass(daylight)
            orbit_pass()
        note('done')
    except Exception as error:
        note(f'{type(error).__name__}: {error}')
        raise
    finally:
        (EVIDENCE / 'log.txt').write_text('\n'.join(LOG) + '\n', encoding='utf8')
        try:
            chat('jegquitclient')
            launch.wait(timeout=40)
        except (OSError, RuntimeError, ValueError, subprocess.SubprocessError):
            pass
        if launch.poll() is None:
            try:
                mine = [line.split()[0] for line in game_processes() if NAME in line and WORLD in line]
                for pid in mine:
                    subprocess.run(['taskkill', '/F', '/T', '/PID', pid], timeout=10)
                launch.wait(timeout=15)
            except (OSError, subprocess.SubprocessError):
                subprocess.run(['taskkill', '/F', '/T', '/PID', str(launch.pid)], timeout=10)


if __name__ == '__main__':
    main()
