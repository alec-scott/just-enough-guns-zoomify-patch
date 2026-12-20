"""Lane A only. Invoke through team_run_check under the gradle lock."""
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from playtest import ROOT, RUN, NAME, WORLD, chat, key, flightstate, game_processes

OUT = ROOT / "design/ac130/review-sound"
LOG = RUN / "logs/latest.log"
PLANE = "@e[tag=anim_review,limit=1]"
LANDING_ONLY = '--landing' in sys.argv
LABEL = 'landing' if LANDING_ONLY else 'mix'
NPC = "@e[tag=audio_pilot,limit=1]"


def mark(label):
    with (OUT / f'{LABEL}.log').open('a') as out:
        wav = OUT / f'{LABEL}.wav'
        print(wav.stat().st_size if wav.exists() else 0, end=' ', file=out)
        print(time.strftime('%H:%M:%S'), label, file=out)
    print(label, flush=True)


def listen():
    chat('gamemode creative')
    chat('forceload add 0 4')
    chat('tp @s 4 -60 9')
    chat('tag @e[type=jeg:ac130,limit=1,sort=nearest] add anim_review')
    chat('jegsounds 2400')
    chat(f'ride @s mount {PLANE}')
    time.sleep(1)
    mark(('pilot', flightstate()))
    time.sleep(12)
    key('vehicle_change_seat')
    time.sleep(.65)
    chat('summon villager 0 -60 4 {Tags:["audio_pilot","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
    chat(f'ride {NPC} mount {PLANE}')
    for seat in range(1, 6):
        time.sleep(1)
        state = flightstate()
        mark(('seat', state))
        if state[0] != seat:
            raise RuntimeError(f'Unexpected seat {state[0]}')
        time.sleep(2)
        if seat != 5:
            key('vehicle_change_seat')
    chat('ride @s dismount')
    chat('gamemode spectator')
    for distance, yaw in [(16, 0), (16, 180), (192, 0), (512, 0)]:
        chat(f'tp @s 0 -59 {4-distance} {yaw} 0')
        mark(('observer', distance, yaw))
        time.sleep(4)
    chat('tp @s 12 -59 20 facing 0 -56 4')
    chat(f'ride {NPC} dismount')
    time.sleep(2)
    chat('gamemode creative')
    chat(f'ride @s mount {PLANE}')
    time.sleep(1)
    for _ in range(6):
        if flightstate()[0] == 0:
            break
        key('vehicle_change_seat')
        time.sleep(.5)
    mark(('pilot again', flightstate()))
    key('key.forward', 350)
    for _ in range(24):
        time.sleep(.55)
        state = flightstate()
        mark(('departure', state))
        if not state[-1] and state[2] > -52:
            break
        if state[6] > 1.65 and state[5] > -6:
            chat('jegstick 0 -8 10')
    time.sleep(4)
    key('key.forward', 1)
    chat('ride @s dismount')
    chat('gamemode spectator')
    chat(f'tag {PLANE} remove anim_review')
    landing()


def landing():
    chat('gamemode spectator')
    chat('jegsounds 900')
    chat('tp @s 10 -58 4 facing 0 -57 4')
    if LANDING_ONLY:
        chat('tag @e[type=jeg:ac130,limit=1] add anim_review')
    else:
        chat('summon jeg:ac130 0 -60 4 {Tags:["anim_review"]}')
    chat('summon villager 0 -60 4 {Tags:["landing_pilot","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
    crew = '@e[tag=landing_pilot,limit=1]'
    chat(f'ride {crew} mount {PLANE}')
    chat('forceload add 0 4 8 350')
    camera = f'execute at {PLANE} run tp @p ~11 ~1 ~ facing ~ ~4 ~'
    chat('setblock 8 -61 8 repeating_command_block{auto:1b,TrackOutput:0b,Command:' + json.dumps(camera) + '}')
    time.sleep(7)
    chat('tick freeze')
    try:
        chat(f'tp {PLANE} 0 -39 20 0 -3')
        chat(f'data merge entity {PLANE} {{Motion:[0d,-0.13d,1.45d],OnGround:0b}}')
        chat('jegacmotion approach')
    finally:
        chat('tick unfreeze')
    mark('approach')
    time.sleep(12)
    chat('jegacmotion off')
    chat(f'ride {crew} dismount')
    mark('shutdown')
    time.sleep(10)


def clients():
    return [int(line.split()[0]) for line in game_processes() if WORLD in line and NAME in line]


def main():
    os.chdir(ROOT)
    os.environ['MCP_RUN'] = str(RUN)
    port = json.loads((RUN / 'config/mcpfabric.config.json').read_text())['port']
    with socket.socket() as probe:
        if probe.connect_ex(('127.0.0.1', port)) == 0:
            raise RuntimeError('Lane A pack bridge occupied')
    shutil.copytree(RUN / 'saves/AC130Airframe', RUN / 'saves' / WORLD)
    config = OUT / 'alsoft.ini'
    config.write_text('[general]\ndrivers = wave\nsample-type = int16\n[wave]\nfile = ' +
                      (OUT / f'{LABEL}.wav').as_posix() + '\n', encoding='utf8')
    os.environ['ALSOFT_CONF'] = str(config)
    launch = subprocess.Popen([r'.\gradlew.bat', '--offline', 'runPackClient', '-PwithPack', '-PwithMcp',
                               '-Pminecraft_version=26.1.2', '-Pfabric_version=0.155.3+26.1.2',
                               '-Ploader_version=0.20.1', '--args=--username ' + NAME + ' --quickPlaySingleplayer ' + WORLD])
    try:
        for _ in range(160):
            time.sleep(2)
            if launch.poll() is not None:
                raise RuntimeError('Client exited before join')
            if LOG.exists() and NAME + ' joined the game' in LOG.read_text(encoding='utf8', errors='replace'):
                break
        else:
            raise RuntimeError('Join timed out')
        time.sleep(5)
        pid, = clients()
        mark((WORLD, pid))
        if LANDING_ONLY:
            landing()
        else:
            listen()
    finally:
        if clients():
            try:
                chat('jegquitclient')
                launch.wait(timeout=30)
            except (OSError, ValueError, RuntimeError, subprocess.SubprocessError):
                for pid in clients():
                    os.kill(pid, 15)
        launch.wait(timeout=50)
        if clients():
            raise RuntimeError('Client still running')
        lines = LOG.read_text(encoding='utf8', errors='replace').splitlines()
        (OUT / f'{LABEL}-playing.log').write_text('\n'.join(line for line in lines if '[jegsounds]' in line
                                       or 'OpenAL' in line or 'HRTF' in line), encoding='utf8')


if __name__ == '__main__':
    main()
