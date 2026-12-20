"""Capture the AC-130 seat views in a disposable sandbox using the dedicated pack client."""
import json
import os
from pathlib import Path
import shutil
import socket
import math
import re
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
RUN = ROOT / 'build/run/packClient'
EVIDENCE = ROOT / 'design/ac130/playtest' / ('lamps-off' if '--lamps' in sys.argv and '--unshaded' in sys.argv else 'lamps' if '--lamps' in sys.argv else 'flight' if '--flight' in sys.argv else 'unshaded' if '--unshaded' in sys.argv else 'verified' if '--revised' in sys.argv else '')
BRIDGE = ROOT / 'design/playtest/mcp.py'
WORLD = 'AC130Review' + str(int(time.time()))
NAME = 'ACReview' + str(int(time.time()))[-7:]


def rpc(method, params=None, dest=None):
    args = [sys.executable, '-I', str(BRIDGE), method, json.dumps(params or {})]
    if dest:
        args.append(str(dest))
    result = subprocess.run(args, capture_output=True, text=True, timeout=30)
    if result.returncode:
        raise RuntimeError(result.stderr.splitlines()[-1] if result.stderr else 'Bridge request failed')
    if dest:
        if not dest.exists():
            raise RuntimeError(result.stdout)
    elif 'error' in json.loads(result.stdout):
        raise RuntimeError(result.stdout)


def chat(command):
    rpc('chat.send', {'message': '/' + command})


def photo(label):
    chat('jegclearchat')
    time.sleep(.4)
    rpc('vision.screenshot', dest=EVIDENCE / (label + '.png'))


def key(binding, ticks=1):
    chat('jegkey ' + binding + ' ' + str(ticks))


def flightstate():
    log = RUN / 'logs/latest.log'
    offset = log.stat().st_size
    chat('jegflightstate')
    for _ in range(20):
        with log.open('rb') as stream:
            stream.seek(offset)
            text = stream.read().decode('utf8', errors='replace')
        match = re.search(r'\[flightstate\] (.*)', text)
        if match:
            seat, x, y, z, yaw, pitch, speed, throttle, ground = match[1].split()
            return int(seat), *map(float, (x, y, z, yaw, pitch, speed, throttle)), ground == 'true'
        time.sleep(.1)
    raise RuntimeError('Aircraft telemetry unavailable')


def pilot():
    for _ in range(7):
        if flightstate()[0] == 0:
            return
        key('vehicle_change_seat')
        time.sleep(.4)
    raise RuntimeError('Pilot seat unavailable')


def capture_finish():
    for daylight in ('noon', 'midnight'):
        chat('time set ' + daylight)
        chat('gamemode spectator')
        if 'revision' in sys.argv and daylight == 'noon':
            chat('data merge entity @e[type=jeg:ac130,limit=1,sort=nearest] {Paint:"blue"}')
            chat('tp @s 12 -57 23 facing 0 -56 6')
            time.sleep(2)
            photo('front-three-quarter-10')
            chat('tp @s 30 -58 4 facing 0 -57 4')
            time.sleep(2)
            photo('blue-side-10')
            chat('data remove entity @e[type=jeg:ac130,limit=1,sort=nearest] Paint')
        for label, x, y, z, focus in (
            ('exterior-10', 7, -55, 11, '0 -56 4'),
            ('exterior-40', 28, -48, 30, '0 -56 4'),
            ('exterior-120', 85, -32, 85, '0 -56 4'),
            ('port-apertures', 9, -56, 3, '0 -56 2'),
        ):
            if '--deck' in sys.argv:
                continue
            chat(f'tp @s {x} {y} {z} facing {focus}')
            time.sleep(2)
            photo(f'{daylight}-{label}')
        chat('tp @s 4 -60 9')
        chat('gamemode creative')
        chat('ride @s mount @e[type=jeg:ac130,limit=1,sort=nearest]')
        pilot()
        for seat in range(6):
            if flightstate()[0] != seat:
                raise RuntimeError(f'Unexpected seat for {seat}')
            if '--deck' not in sys.argv or seat in (0,4,5):
                time.sleep(1.8)
                photo(f'{daylight}-seat-{seat}')
            key('vehicle_change_seat')
            time.sleep(.7)
        chat('ride @s dismount')
    if '--finish' in sys.argv and 'after' in sys.argv and '--deck' not in sys.argv:
        capture_lenses()


def capture_lenses():
    chat('gamemode spectator')
    chat('time set midnight')
    chat('forceload add -32 -32 31 383')
    time.sleep(3)
    chat('fill -24 -61 -32 23 -61 383 gray_concrete replace sea_lantern')
    chat('fill -3 -63 2 3 -61 6 air')
    chat('summon villager 0 -60 4 {Tags:["finish_crew","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
    chat('ride @e[tag=finish_crew,limit=1] mount @e[type=jeg:ac130,limit=1,sort=nearest]')
    for name, camera, focus in (
        ('port', '24 -55 9', '20.2 -55.2 4.6'),
        ('starboard', '-24 -55 9', '-20.2 -55.2 4.6'),
        ('tail', '4 -55 -18', '0 -55.25 -13.25'),
        ('dorsal', '3 -52 2', '0 -54.06 2.5'),
        ('ventral', '2 -62.4 4', '0 -59.35 3.75'),
        ('taxi', '5 -56 11', '3.63 -55.94 5.44'),
    ):
        if '--beacons' in sys.argv and name not in ('ventral', 'dorsal'):
            continue
        x,y,z = map(float,camera.split())
        tx,ty,tz = map(float,focus.split())
        yaw = math.degrees(math.atan2(x-tx,tz-z))
        pitch = math.degrees(math.atan2(y+1.62-ty,math.hypot(tx-x,tz-z)))
        chat(f'tp @s {camera} {yaw:.3f} {pitch:.3f}')
        time.sleep(1)
        if name in ('ventral','dorsal'):
            from PIL import Image
            import numpy as np
            import tempfile
            # One complete flash cycle, including the short peak between dark frames.
            with tempfile.TemporaryDirectory() as scratch:
                chat('tick freeze')
                try:
                    best = -1
                    for tick in range(24):
                        chat('tick step 1')
                        chat('jegclearchat')
                        time.sleep(.15)
                        path = Path(scratch) / 'flash.png'
                        rpc('vision.screenshot', dest=path)
                        rgb = np.asarray(Image.open(path).convert('RGB'), dtype=int)
                        h,w = rgb.shape[:2]
                        crop = rgb[h//4:3*h//4,w//4:3*w//4]
                        score = np.maximum(0,crop[:,:,0]-crop[:,:,1]-30).sum()
                        if score > best:
                            best = score
                            shutil.copyfile(path,EVIDENCE / f'lamp-{name}.png')
                    print(name, 'peak red score', best, flush=True)
                finally:
                    chat('tick unfreeze')
        else:
            photo('lamp-' + name)


def circuit():
    pilot()
    key('key.forward', 100)
    time.sleep(5)
    key('key.forward', 200)
    for _ in range(18):
        st = flightstate()
        print('departure', st, flush=True)
        if not st[-1] and st[2] > -52:
            break
        if st[6] > 1.65 and st[5] > -6:
            chat('jegstick 0 -8 10')
        time.sleep(.55)
    else:
        raise RuntimeError('Aircraft did not climb')
    if '--approach' not in sys.argv:
        key('key.togglePerspective')
    photo('airborne')
    if '--rotate' in sys.argv:
        return
    targets = [(0, 600, -8), (-1100, 1050, -8), (-1300, -650, -8), (-800, -3200, -8),
               (0, -3400, -8), (0, -600, -23), (0, -180, -40), (0, 100, -60)]
    final = len(targets) - 1
    previous_yaw = flightstate()[4]
    previous_y = flightstate()[2]
    previous_time = time.monotonic()
    for index, (tx, tz, ty) in enumerate(targets):
        for _ in range(180):
            _, x, y, z, yaw, pitch, speed, throttle, ground = flightstate()
            distance = math.hypot(tx-x, tz-z)
            if ground and index > 0:
                photo('touchdown')
                print('touchdown', index, x, y, z, flush=True)
                if index < final - 1 or abs(x) > 24 or not -32 < z < 384:
                    raise RuntimeError('Landed outside intended runway approach')
                return
            established_final = index == 4 and z < -2500 and abs(x) < 450 and abs(yaw) < 30
            if established_final or (index < 5 and distance < 150) or (5 <= index < final and z >= tz):
                break
            lead = 260 if z < -350 else max(60, min(140, 120-z))
            desired_yaw = math.degrees(math.atan2(x-tx, lead if index >= 5 else tz-z))
            yaw_change = (yaw - previous_yaw + 180) % 360 - 180
            previous_yaw = yaw
            error = (desired_yaw-yaw-1.8*yaw_change+180)%360-180
            now = time.monotonic()
            climb = (y-previous_y) / max(.15, now-previous_time)
            previous_y, previous_time = y, now
            desired_climb = max(-4, min(5, (ty-y) * (.18 if index < 5 else 65 / max(80, distance))))
            target_pitch = max(-12, min(9, pitch + (climb-desired_climb)*1.3))
            if index == final and z >= 100:
                target_pitch = max(target_pitch, 2.0)
            dx = round(max(-55, min(55, error*.75)))
            dy = round(max(-22, min(22, (target_pitch-pitch)*1.4)))
            chat(f'jegstick {dx} {dy} 12')
            if index >= 4:
                wanted = 0.50 if index <= 5 else (0.40 if z < -35 else 0.24)
                if speed < 1.65 and z < -35:
                    wanted = max(wanted, 0.65)
                if throttle > wanted + .05:
                    key('key.back', 2)
                elif throttle < wanted - .05:
                    key('key.forward', 2)
            time.sleep(.35)
        else:
            raise RuntimeError(f'Missed waypoint {index}')
        print('passed waypoint', index, flush=True)
        if '--approach' in sys.argv:
            if index == 6:
                photo('runway-approach')
                return
        else:
            photo(f'leg-{index}')
    raise RuntimeError('No runway touchdown recorded')


def game_processes():
    command = ("Get-CimInstance Win32_Process -Filter \"Name='java.exe' OR Name='javaw.exe'\" | "
               "Where-Object { $_.CommandLine -match 'KnotClient|net\\.minecraft\\.client\\.main\\.Main|BootstrapLauncher.*forgeclient' } | "
               "ForEach-Object { [string]$_.ProcessId + ' ' + $_.CommandLine }")
    return subprocess.check_output(['powershell', '-NoProfile', '-Command', command], text=True).splitlines()


def animation_followup():
    import csv

    plane = '@e[tag=anim_review,limit=1]'
    pilot = '@e[tag=anim_pilot,limit=1]'
    chat('time set noon')
    chat('gamemode spectator')
    chat('gamerule command_block_output false')
    chat('forceload add 8 8')
    chat('forceload add 0 24')
    chat('tag @e[type=jeg:ac130,limit=1] add anim_review')
    chat('summon villager 0 -60 4 {Tags:["anim_pilot","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
    chat(f'ride {pilot} mount {plane}')
    camera = f'execute at {plane} run tp @p ~10 ~1 ~ facing ~ ~4 ~'
    chat('setblock 8 -61 8 repeating_command_block{auto:1b,TrackOutput:0b,Command:' + json.dumps(camera) + '}')

    def trace(label, drive, position, motion, airborne=False):
        path = RUN / ('ac130-' + label + '.csv')
        before = path.stat().st_mtime_ns if path.exists() else 0
        if drive == 'followTurn' and '--original-turns' in sys.argv:
            drive = 'maneuver'
            chat(f'tp {plane} 0 -60 24 0 0')
            chat(f'data merge entity {plane} {{Motion:[0d,0d,0d]}}')
            chat('jegacmotion fly')
            time.sleep(5)
            chat(camera)
            time.sleep(.35)
        chat('tick freeze')
        try:
            chat(f'tp {plane} {position}')
            chat(f'data merge entity {plane} {{Motion:{motion},OnGround:0b}}')
            chat('jegacmotion ' + drive)
        finally:
            chat('tick unfreeze')
        time.sleep(1 if airborne else .2)
        if drive == 'maneuver':
            chat('setblock 8 -61 8 air')
            chat('setblock 8 -61 8 repeating_command_block{auto:1b,TrackOutput:0b,Command:' + json.dumps(camera) + '}')
            chat(camera)
            time.sleep(.35)
        chat('jegacmotion ' + label)
        for _ in range(300):
            time.sleep(.25)
            if path.exists() and path.stat().st_mtime_ns > before:
                break
        else:
            raise RuntimeError(f'Missing {label}')
        shutil.copyfile(path, EVIDENCE / (label + '.csv'))
        with path.open() as stream:
            rows = list(csv.DictReader(stream))
        if airborne and any(row['ground'] == 'true' for row in rows):
            raise RuntimeError(f'Ground contact during {label}')
        chat('jegacmotion off')

    if '--surfaces-only' in sys.argv:
        chat('jegacmotion fly')
        time.sleep(7)
        trace('traceFullAc130', 'full', '0 160 24 0 -4', '[0d,0.1d,2.5d]', True)
        return
    if '--photon-turns' not in sys.argv and '--original-turns' not in sys.argv:
        trace('traceLanding', 'approach', '0 -39 20 0 -3', '[0d,-0.13d,1.45d]')
        chat('jegacmotion traceParked')
        time.sleep(12)
        shutil.copyfile(RUN / 'ac130-traceParked.csv', EVIDENCE / 'traceParked.csv')
        with (EVIDENCE / 'traceParked.csv').open() as stream:
            parked = [r for r in csv.DictReader(stream) if float(r['seconds']) >= 9]
        if not parked or any(r['ground'] != 'true' or abs(float(r['noseY']) + 60) > .01
                             or math.dist([float(r[k]) for k in 'xyz'],
                                          [float(parked[0][k]) for k in 'xyz']) > .01 for r in parked):
            raise RuntimeError('Nose wheel did not settle on the runway')
        if '--seat-only' in sys.argv:
            return
    trace('traceTurnAc130', 'followTurn', '0 160 24 0 -4', '[0d,0.1d,2.5d]', True)
    for repeat in (2, 3):
        trace(f'traceTurnAc130r{repeat}', 'followTurn', '0 160 24 0 -4', '[0d,0.1d,2.5d]', True)
    trace('traceFullAc130', 'full', '0 160 24 0 -4', '[0d,0.1d,2.5d]', True)
    chat(f'kill {pilot}')
    chat(f'kill {plane}')
    chat('summon jeg:a10 0 160 24 {Tags:["anim_review"]}')
    chat('summon villager 0 160 24 {Tags:["anim_pilot","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
    chat(f'ride {pilot} mount {plane}')
    trace('traceTurnA10', 'followTurn', '0 160 24 0 -4', '[0d,0.1d,2.5d]', True)
    for repeat in (2, 3):
        trace(f'traceTurnA10r{repeat}', 'followTurn', '0 160 24 0 -4', '[0d,0.1d,2.5d]', True)


def main():
    if game_processes():
        raise RuntimeError('Another Minecraft client is running')
    os.chdir(ROOT)
    os.environ['MCP_RUN'] = str(RUN)
    port = json.loads((RUN / 'config/mcpfabric.config.json').read_text())['port']
    with socket.socket() as probe:
        if probe.connect_ex(('127.0.0.1', port)) == 0:
            raise RuntimeError('Pack bridge already occupied')
    shutil.copytree(RUN / 'saves/AC130Airframe', RUN / 'saves' / WORLD)
    EVIDENCE.mkdir(parents=True, exist_ok=True)
    toggled = False
    launch = subprocess.Popen(['.\\gradlew.bat', *([] if '--resolve' in sys.argv else ['--offline']), 'runPackClient', '-PwithPack', '-PwithMcp',
                               '-Pminecraft_version=26.1.2', '-Pfabric_version=0.155.3+26.1.2',
                               '-Ploader_version=0.20.1', '--args=--username ' + NAME + ' --quickPlaySingleplayer ' + WORLD])
    try:
        deadline = time.monotonic() + 300
        while time.monotonic() < deadline:
            if launch.poll() is not None:
                raise RuntimeError('Client exited before join')
            log = (RUN / 'logs/latest.log').read_text(encoding='utf8', errors='replace')
            if NAME + ' joined the game' in log:
                with socket.socket() as probe:
                    if probe.connect_ex(('127.0.0.1', port)) == 0:
                        break
            time.sleep(2)
        else:
            raise RuntimeError('Join timed out')
        time.sleep(4)
        def shader_active():
            log = (RUN / 'logs/latest.log').read_text(encoding='utf8', errors='replace')
            modes = re.findall(r'\(Iris\) (Using shaderpack: [^\r\n]+|Shaders are disabled[^\r\n]*)', log)
            if not modes:
                raise RuntimeError('Iris did not report its shader state')
            return modes[-1].strip() == 'Using shaderpack: photon-yftm.zip'
        wanted = '--unshaded' not in sys.argv
        if shader_active() != wanted:
            key('iris.keybind.toggleShaders')
            toggled = True
            time.sleep(5)
        if shader_active() != wanted:
            raise RuntimeError('Requested shader mode unavailable')
        chat('gamemode creative')
        if '--followup' in sys.argv:
            animation_followup()
            return
        if '--animation' in sys.argv:
            from animation_review import capture
            capture()
            return
        if '--beacons' in sys.argv:
            capture_lenses()
            return
        if '--finish' in sys.argv:
            capture_finish()
            return
        if '--draw' in sys.argv:
            for _ in range(3 if '--three-rounds' in sys.argv else 1):
                chat('kill @e[type=jeg:ac130]')
                subprocess.run([sys.executable, '-I', 'design/playtest/draw_fps.py', 'lav150,ac130', '1', 'noon'],
                               check=True)
            return
        chat('tp @s 30 -51 34 facing 0 -56 4')
        time.sleep(2)
        photo('runway')
        if '--revised' in sys.argv:
            chat('jegdebugboxes')
            time.sleep(1)
            photo('hitboxes')
            chat('jegdebugboxes')
        chat('tp @s 4 -60 9')
        chat('ride @s mount @e[type=jeg:ac130,sort=nearest,limit=1]')
        if '--lamps' in sys.argv:
            pilot()
            chat('time set midnight')
            time.sleep(3)
            photo('cockpit-lights')
            key('key.togglePerspective')
            for i in range(4):
                photo(f'exterior-lights-{i}')
            return
        if '--flight' in sys.argv:
            circuit()
            return
        pilot()
        for daylight in ['noon', 'midnight']:
            chat('time set ' + daylight)
            time.sleep(3)
            for expected in range(6):
                seat = flightstate()[0]
                if seat != expected:
                    raise RuntimeError(f'Expected seat {expected}, got {seat}')
                photo(f'{daylight}-seat-{seat}-first')
                key('key.togglePerspective')
                time.sleep(.6)
                photo(f'{daylight}-seat-{seat}-chase')
                key('key.togglePerspective')
                time.sleep(.4)
                key('key.togglePerspective')
                key('vehicle_change_seat')
                time.sleep(1)
    finally:
        # A unique launch username and copied world identify this JVM even when another game is open.
        command = ("Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { "
                   "$_.CommandLine.Contains('" + NAME + "') -and $_.CommandLine.Contains('" + WORLD +
                   "') -and $_.CommandLine.Contains('KnotClient') } | ForEach-Object { Stop-Process -Id $_.ProcessId }")
        try:
            if toggled:
                key('iris.keybind.toggleShaders')
                time.sleep(4)
            chat('jegquitclient')
            launch.wait(timeout=25)
        except (OSError, RuntimeError, ValueError, subprocess.SubprocessError):
            subprocess.run(['powershell', '-NoProfile', '-Command', command], check=True)
        launch.wait(timeout=45)
        if any(WORLD in line and NAME in line for line in game_processes()):
            subprocess.run(['powershell', '-NoProfile', '-Command', command], check=True)
            if any(WORLD in line and NAME in line for line in game_processes()):
                raise RuntimeError('The AC-130 review client is still running')


if __name__ == '__main__':
    if '--followup' in sys.argv:
        EVIDENCE = ROOT / 'design/ac130/review-anim/followup' / ('photon-turns' if '--photon-turns' in sys.argv else 'after' if '--after' in sys.argv else 'before')
        if '--original-turns' in sys.argv:
            EVIDENCE = EVIDENCE.parent / 'original-turns'
        if '--surfaces-only' in sys.argv:
            EVIDENCE = EVIDENCE.parent / 'surfaces'
    if '--finish' in sys.argv:
        stage = sys.argv[sys.argv.index('--finish') + 1]
        if stage not in ('before', 'after', 'revision'):
            raise ValueError('Finish capture requires before or after')
        mode = 'vanilla' if '--unshaded' in sys.argv else 'photon'
        EVIDENCE = ROOT / 'design/ac130/review-finish' / stage / mode
    if '--animation' in sys.argv:
        EVIDENCE = ROOT / 'design/ac130/review-anim/single' / ('vanilla' if '--unshaded' in sys.argv else 'photon')
    if '--approach' in sys.argv:
        EVIDENCE = ROOT / 'design/ac130/review-finish/approach'
    main()
