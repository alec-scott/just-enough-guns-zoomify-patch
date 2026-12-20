"""Capture AC-130 propeller and gear states in the disposable walkaround world."""
import json
import shutil
import sys
import time

import playtest as pack


def capture_flight(plane):
    from walkaround import FOLLOWUP

    chat, key, photo = pack.chat, pack.key, pack.photo
    pack.EVIDENCE = FOLLOWUP / ("before" if "--before" in sys.argv else "after") / "photon"
    pack.EVIDENCE.mkdir(parents=True, exist_ok=True)
    crew = '@e[tag=exterior_pilot,limit=1]'
    chat(f'tag {plane} add anim_review')
    chat('summon villager 0 -60 4 {Tags:["exterior_pilot","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
    chat(f'ride {crew} mount {plane}')
    chat('jegacmotion idle')
    chat(f'execute at {plane} run tp @s ~13 ~3 ~12 facing ~5 ~3 ~4')
    time.sleep(8)
    photo('ground-idle')
    photo('ground-idle-next')
    chat('jegacmotion off')
    chat(f'kill {crew}')
    chat('gamemode creative')
    chat(f'ride @s mount {plane}')
    pack.pilot()
    key('key.togglePerspective')
    key('key.forward', 650)
    for _ in range(70):
        state = pack.flightstate()
        if state[2] > -33 and state[6] > 2.0 and not state[-1]:
            break
        if state[6] > 1.6 and state[5] > -6:
            chat('jegstick 0 -8 10')
        time.sleep(.45)
    else:
        raise RuntimeError(f'Cruise conditions not reached: {state}')
    print('Cruise chase:', state, flush=True)
    photo('cruise-chase')
    key('key.forward', 1)
    key('key.togglePerspective')
    key('key.togglePerspective')
    chat('tick freeze')
    try:
        chat('ride @s dismount')
        chat('gamemode spectator')
        chat(f'tp {plane} 0 130 80 0 -6')
        chat('tp @s 20 133 94 facing 2 133 81')
        chat(f'execute at {plane} run summon villager ~ ~ ~ {{Tags:["exterior_pilot","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}}')
        chat(f'ride {crew} mount {plane}')
        chat(f'data merge entity {plane} {{Motion:[0.0d,0.0d,2.5d],OnGround:0b}}')
        chat('jegacmotion fly')
        chat('forceload add 8 8')
        chat('gamerule command_block_output false')
    finally:
        chat('tick unfreeze')
    for label, eye, target in (
        ('cruise-side', '~20 ~3 ~14', '~2 ~3 ~1'),
        ('gear-up-side', '~8 ~-0.4 ~5', '~2 ~1 ~'),
        ('gear-up-below', '~3 ~-4 ~6', '~ ~0.8 ~'),
    ):
        follow = f'execute at {plane} run tp @p {eye} facing {target}'
        chat('setblock 8 -61 8 air')
        chat('setblock 8 -61 8 repeating_command_block{auto:1b,TrackOutput:0b,Command:'
             + json.dumps(follow) + '}')
        chat(follow)
        time.sleep(3 if label == 'cruise-side' else .6)
        photo(label)
        if label == 'gear-up-below':
            trace = pack.RUN / 'ac130-traceExterior.csv'
            previous = trace.stat().st_mtime_ns if trace.exists() else 0
            chat('jegacmotion traceExterior')
            for _ in range(50):
                if trace.exists() and trace.stat().st_mtime_ns > previous:
                    shutil.copyfile(trace, pack.EVIDENCE / 'cruise.csv')
                    break
                time.sleep(.3)
            else:
                raise RuntimeError('Cruise trace missing')
    chat('setblock 8 -61 8 air')
    chat('jegacmotion off')
