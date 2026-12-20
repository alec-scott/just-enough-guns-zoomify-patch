"""Single-client AC-130 animation capture in the disposable runway world."""
import sys
import time


def capture():
    from __main__ import chat, key, photo, pilot, flightstate

    plane = '@e[type=jeg:ac130,limit=1,sort=nearest]'
    chat('time set noon')
    chat('gamemode spectator')
    if '--probe' in sys.argv:
        import json
        import shutil
        from __main__ import RUN, EVIDENCE
        chat('tag ' + plane + ' add anim_review')
        from __main__ import ROOT
        seats = json.loads((ROOT / 'src/main/resources/data/jeg/vehicles/ac130.json').read_text())['seats']
        if '--arrival' in sys.argv:
            for distance in (12, 50, 120):
                chat(f'execute at {plane} run tp @s ~10 ~3 ~{distance} facing ~10 ~1.8 ~4')
                photo(f'outer-hub-{distance}')
        for seat in ([] if '--maneuver' in sys.argv else seats):
            i = seat['index']
            x, y, z = seat['x'], seat['y'], seat['z']
            dx = -1.5 if i == 4 else 1.5
            chat(f'execute at {plane} run tp @s ~{x+dx} ~{y+.4} ~{z+2.4} facing ~{x} ~{y-.8} ~{z}')
            chat(f'jegacmotion crew{i}')
            time.sleep(.45)
            photo(f'crew-inside-{i}')
        chat('jegacmotion crewEnd')
        chat('summon villager 0 -60 4 {Tags:["anim_pilot","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
        chat('ride @e[tag=anim_pilot,limit=1] mount ' + plane)
        chat('jegacmotion idle')
        chat('forceload add 8 8')
        chat('gamerule command_block_output false')

        def camera(x, y, z, aim_z):
            follow = f'execute at {plane} run tp @p ~{x} ~{y} ~{z} facing ~ ~4 ~{aim_z}'
            chat('setblock 8 -61 8 air')
            chat('setblock 8 -61 8 repeating_command_block{auto:1b,TrackOutput:0b,Command:' + json.dumps(follow) + '}')
            chat(follow)
            time.sleep(.35)

        def pair(phase):
            camera(0, 4, 23, 4)
            photo(phase + '-front')
            camera(19, 4, 9, 4)
            photo(phase + '-side')

        if '--arrival' in sys.argv:
            camera(13, 2, 7, 1)
            chat('tick freeze')
            try:
                chat('jegacmotion approach')
                chat(f'tp {plane} 0 -39 20 0 -3')
                chat(f'data merge entity {plane} {{Motion:[0.0d,-0.13d,1.45d],OnGround:0b}}')
                path = RUN / 'ac130-traceLanding.csv'
                before = path.stat().st_mtime_ns if path.exists() else 0
                chat('jegacmotion traceLanding')
            finally:
                chat('tick unfreeze')
            for i in range(18):
                photo(f'arrival-{i:02}')
            for _ in range(48):
                if path.exists() and path.stat().st_mtime_ns > before:
                    break
                time.sleep(.25)
            else:
                raise RuntimeError('Landing trace missing')
            shutil.copyfile(path, EVIDENCE / 'traceLanding.csv')
            chat('jegacmotion off')
            return

        time.sleep(3)
        if '--maneuver' not in sys.argv:
            pair('idle-detail')
        chat('jegacmotion fly')
        time.sleep(5)
        if '--maneuver' in sys.argv:
            camera(10, 1, 0, 0)
            chat('tick freeze')
            try:
                chat(f'tp {plane} 0 160 24 0 -4')
                chat(f'data merge entity {plane} {{Motion:[0.0d,0.1d,2.5d],OnGround:0b}}')
                chat('jegacmotion maneuver')
            finally:
                chat('tick unfreeze')
            time.sleep(1)
        else:
            pair('takeoff-detail')
        for distance in (10, 120):
            camera(distance, 1, 0, 0)
            label = ('traceTurn' if '--maneuver' in sys.argv else 'trace') + str(distance)
            path = RUN / ('ac130-' + label + '.csv')
            before = path.stat().st_mtime_ns if path.exists() else 0
            chat('jegacmotion ' + label)
            for _ in range(80):
                time.sleep(.25)
                if path.exists() and path.stat().st_mtime_ns > before:
                    break
            else:
                raise RuntimeError('No completed trace ' + label)
            if '--maneuver' in sys.argv:
                import csv
                with path.open() as stream:
                    rows = list(csv.DictReader(stream))
                if any(row['ground'] == 'true' for row in rows):
                    raise RuntimeError(f'Ground contact during {label}')
            shutil.copyfile(path, EVIDENCE / (label + '.csv'))
            photo(label + '-view')
        if '--maneuver' not in sys.argv:
            pair('cruise-detail')
        chat('jegacmotion off')
        return
    if '--landing' in sys.argv:
        chat('tick freeze')
        try:
            chat(f'tp {plane} 0 -20 4 0 0')
            chat(f'data merge entity {plane} {{Motion:[0.0d,0.0d,1.4d]}}')
            chat('tick step 75')
            time.sleep(4.1)
            chat(f'tp {plane} 0 -49 25 0 0')
            chat(f'data merge entity {plane} {{Motion:[0.0d,-0.15d,1.0d]}}')
            for i in range(20):
                chat('tick step 3')
                time.sleep(.23)
                chat(f'execute at {plane} run tp @s ~13 ~0.4 ~6 facing ~ ~1.2 ~1')
                photo(f'landing-{i:02}')
        finally:
            chat('tick unfreeze')
        return
    chat('tp @s 0 -56 25 facing 0 -56 7')
    time.sleep(2)
    photo('parked')
    chat('summon villager 0 -60 4 {Tags:["anim_pilot","JEGEnemyVehicleCrew"],NoAI:1b,Silent:1b}')
    chat('ride @e[tag=anim_pilot,limit=1] mount ' + plane)
    for i in range(5):
        photo(f'start-{i}')
    photo('idle')
    chat('ride @e[tag=anim_pilot,limit=1] dismount')
    for i in range(6):
        photo(f'parked-stop-{i}')
    for distance in (10, 120):
        chat('tick freeze')
        try:
            chat(f'tp {plane} 0 -23 4 0 -4')
            chat('ride @e[tag=anim_pilot,limit=1] mount ' + plane)
            chat('data merge entity ' + plane + ' {Motion:[0.0d,0.15d,1.8d]}')
            for i in range(6):
                chat('tick step 8')
                time.sleep(.6)
                chat(f'execute at {plane} run tp @s ~{distance} ~1 ~ facing ~ ~3 ~')
                photo(f'server-flight-{distance}-{i}')
        finally:
            chat('tick unfreeze')
        for i in range(3):
            chat(f'execute at {plane} run tp @s ~{distance} ~1 ~ facing ~ ~3 ~')
            photo(f'server-flight-live-{distance}-{i}')
        chat('ride @e[tag=anim_pilot,limit=1] dismount')
    chat('kill ' + plane)
    chat('summon jeg:ac130 0 -60 4 {Rotation:[0f,0f]}')
    chat('gamemode creative')
    chat('tp @s 4 -60 9')
    chat('ride @s mount ' + plane)
    pilot()
    key('key.togglePerspective')
    key('key.togglePerspective')
    key('key.forward', 200)
    for i in range(4):
        photo(f'takeoff-{i}')
    key('key.forward', 200)
    for _ in range(20):
        if flightstate()[6] >= 1.6:
            break
        time.sleep(.3)
    chat('jegstick 0 -12 17')
    for i in range(4):
        photo(f'climb-{i}')
    photo('cruise')
