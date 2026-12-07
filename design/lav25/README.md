# LAV-25

`jeg:lav25`: the USMC's Light Armored Vehicle with the M242 25 mm Bushmaster, an 8x8 that swims. Refit from Superb Warfare's
`lav_25` with the SBW team's permission. See the [brief](BRIEF.md) for the design and
[implementation status](IMPLEMENTATION_STATUS.md) for what is played and tested. The LAV-AD (the Stinger and Gatling
version) takes this hull next.

![The LAV-25 refit](review-elevation-0.png)

## Seats

| Seat | Who | What they do |
| --- | --- | --- |
| 0 | Driver, front left | Drives; works the turret and the guns while the gunner's seat is empty |
| 1 | Gunner, turret left | Lays the turret and the gun, fires the 25 mm (AP and HE) and the coax |
| 2 | Commander, turret right | Rides the turret |
| 3-8 | Six riders on the side benches | Climb in and out through the twin rear doors |

## Keys

| Key | Action |
| --- | --- |
| W / S | Throttle / reverse (100 km/h flat out; 10.4 km/h afloat) |
| A / D | Steer: the front four wheels, the second axle by Ackermann (a 7.75-block radius circle from a crawl) |
| Left Ctrl | Brake |
| Mouse | Lay the turret (36 degrees a second) and the gun (25 degrees a second, -8 to +60) |
| Left mouse button | Fire the selected gun |
| X / Z | Next / previous weapon: M242 AP, M242 HE, M240 coax |
| B | Change seat |
| E | The hold: 25 mm rounds and 7.62 mm |
| F5 | First person, chase camera |
| Left Alt | Dismount |

The rear clamshell doors swing open on their outer hinges while someone boards or leaves. Headlamps with their beam, the
blackout drive lamp, tail, brake and reversing lamps come on with the engine.

## Not built (limits)

- The roof-hatch pintle M240: no system for it on a land vehicle here. The M257 dischargers are not modelled firing; G
  throws the built-in smoke screen every land vehicle has.
- The real vehicle's 6V53T has no CC0 recording; its engine is a real heavy diesel (credits in `sounds/vehicle/lav25/`).
- SBW's TOW box was removed: the real LAV-25 has none (that is the LAV-AT).

## Regenerate

- Model, textures, LODs, hitbox rows, wheel block and the data draft: `python -I design/superbwarfare-port/fetch_sbw.py
  <sbw_dir> lav_25 --pin 2026-11`, then `python -I design/lav25/refit.py <sbw_dir>` (`--dry` for `rig.json`, the draft and
  the review renders only; about 15 minutes, most of it the visibility cut).
- Sounds: `python -I design/lav25/prepare_audio.py` (CC0 recordings from Freesound, credits in
  `sounds/vehicle/lav25/CREDITS.md`).
- Sandbox: `./gradlew runClientGameTest -PgameTests=ArmourSandboxSetup -PwithPack ...` rebuilds the ArmourTest world; the
  LAV-25 stands between the LAV-150 and the FSV-6.
