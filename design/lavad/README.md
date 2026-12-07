# LAV-AD

`jeg:lavad`: the USMC's air defence LAV, the LAV-25's 8x8 hull with the Blazer turret: a GAU-12/U 25 mm five-barrel Gatling
and two four-round Stinger pods. Refit from Superb Warfare's `lav_ad` with the SBW team's permission. See the
[brief](BRIEF.md) for the design and [implementation status](IMPLEMENTATION_STATUS.md) for what is played and tested. The
hull, wheels, doors, lamps, engine and turret drive are the LAV-25's ([../lav25/](../lav25/README.md)).

![The LAV-AD refit](review-elevation-0.png)

## Seats

| Seat | Who | What they do |
| --- | --- | --- |
| 0 | Driver, front left | Drives; works the turret and both weapons while the gunner's seat is empty |
| 1 | Gunner, turret left | Lays the turret, fires the GAU-12 and the Stingers |
| 2 | Commander, turret right | Rides the turret |

No riders: the hull holds the reload Stingers and 25 mm.

## Keys

| Key | Action |
| --- | --- |
| W / S | Throttle / reverse (100 km/h flat out; 10 km/h afloat) |
| A / D | Steer: the front four wheels (a 7.75-block radius circle from a crawl) |
| Left Ctrl | Brake |
| Mouse | Lay the turret and the cradle (57 degrees a second both ways, -8 to +60) |
| Left mouse button | Fire: the GAU-12 spins up and runs while held; a Stinger leaves on each press |
| V (seek, held) | Stinger seeker on what the gunner looks at: MISSILE LOCK on the HUD, the target is warned |
| X / Z | Next / previous weapon: GAU-12, Stinger |
| G | Smoke screen |
| B | Change seat |
| E | The hold: 25 mm shells, medium anti-air missiles |
| F5 | First person, chase camera |
| Left Alt | Dismount |

## Not built (limits)

- SBW's smoke launcher boxes are removed from the model; G throws the built-in smoke screen every land vehicle has.
- The GAU-12 fires a round a tick (1,200 rounds a minute), the most a tick allows; the real gun is governed to 1,800.
- No lock tone for the gunner (as the Mi-28's 9M336): the lock shows on the HUD only.
- The Stinger flies the Igla's profile: about 600 blocks, the 9M336's speed and warhead.

## Regenerate

- Model, textures, LODs, hitbox rows, wheel block, tubes and the data draft: `python -I design/superbwarfare-port/fetch_sbw.py
  <sbw_dir> lav_25 lav_ad --pin 2026-11`, then `python -I design/lavad/refit.py <sbw_dir>` (it loads the LAV-25 refit's
  steps), then `python -I design/lavad/make_data.py` for `data/jeg/vehicles/lavad.json`.
- Weapon list icons: `python -I design/lavad/make_icons.py`. Sounds: `python -I design/lavad/prepare_audio.py`.
- Sandbox: `./gradlew runClientGameTest -PgameTests=ArmourSandboxSetup -PwithPack ...`; the LAV-AD stands at the end of
  the LAV row.
