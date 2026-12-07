# LAV-AD implementation status (2026-12-04), first pass

Brief: [BRIEF.md](BRIEF.md). Refit of Superb Warfare's `lav_ad` (the SBW team's permission,
`design/superbwarfare-port/PERMISSION.md`) on the LAV-25's hull, wheels, doors, lamps, engine and renderer parts
([../lav25/](../lav25/IMPLEMENTATION_STATUS.md)); how to regenerate it: [README.md](README.md).

## Built

- **Model:** SBW's model at scale 0.8 by [refit.py](refit.py) (which loads the LAV-25 refit's steps): every bone named, smoke
  launcher boxes stripped, 87 coplanar face pairs resolved to 0, texture rebaked (2048 x 832), desert tan with "810".
  2,049 faces; LODs 1,249 and 557. Hull 6.39 long x 2.57 wide (`rig.json` `hull_bounds`; real 6.4 x 2.5: -0.2% and +2.9%).
- **Blazer turret:** 57 degrees a second in traverse and elevation, -8 to +60; GAU-12/U barrels spin with the gun; the two
  four-round Stinger pods ride the cradle.
- **GAU-12/U:** `vehicle_gau12_cannon`, 385 ready rounds, a round a tick once spun up, 30 blocks a tick, impact-fused,
  long-range round (`firesLongRangeRounds`), heard through `CiwsAudio` as the HPJ-11's gun (real GAU-22/A recording).
- **Stinger:** `vehicle_fim92_missile`, 8 in the pods, a round every 1.5 s, 13 s reload, the 9M336's profile; leaves from the
  next loaded tube of the eight (`"tubes"`); seek on V (held), range 384, 20-degree cone, warns the target.
- **Seats:** driver (the LAV-25's head-out view), gunner (sight on the turret's left flank, `"transform": "turret"`),
  commander (mirrored on the right). No riders.
- **Shared with the LAV-25:** eight wheels with Ackermann steering, rear doors, lamps, engine and tyre sounds, swim, wreck.
- **Wiring:** `ModEntities.LAVAD` (2.6 x 2.9), data `data/jeg/vehicles/lavad.json` ([make_data.py](make_data.py)), assembly
  recipe and the assembling screen, lang (English, Chinese), both Carry On blacklists, `RADAR_WARNING_VEHICLES`, weapon list
  icons, hitbox from the model (8 rows), ArmourTest sandbox entry (the end of the LAV row), READINESS row.

## Measured and tested (`-PwithPack`, 2026-12-04)

| Test | Result |
| --- | --- |
| `LavadClientGameTest` (new) | passes: turning radius 7.82 (real 7.75, +-10%, arc over angle); turret 2.87 / 2.86 deg/tick (57.3 deg/s), the gun reaches 40 degrees up; no lock with the key up, lock 1 tick after V on an AH-6 flying 1 block a tick at 40 up; the Stinger, fired while the turret still slewed, hit (AH-6 72 to 0 at tick 89, closest 2.6 blocks), from a muzzle 2.2-3.6 above the hull; range 589 blocks of 608 (160 ticks x 3.8) |
| `VehicleGunReachClientGameTest` | passes with the GAU-12: 1,200 blocks from the muzzle on the long-range round, heard (the `CiwsAudio` fire event) |
| `VehicleBoxLandingClientGameTest` | passes with the LAV-AD |
| `VehicleServerCostClientGameTest` | see below |
| `Hpj11ClientGameTest` | passes: the HPJ-11's gun sounds as before after the `CiwsAudio` change |
| `Lav25ClientGameTest` | passes after the shared pitch fix (radius 7.73, 100.1 km/h, swims 10.4, turret 1.80 / 1.25) |

## Server cost (`.team/2026-12-03-lavad/cost-lavad.log`)

| | LAV-150 | LAV-25 | LAV-AD |
| --- | --- | --- | --- |
| Isolated tick, parked (us) | 3.8 | 3.8 | 3.7 |
| Isolated tick, driven (us) | 24.5 | 20.5 | 19.5 |
| World tick per parked vehicle over an empty world (us) | 8.0 | 8.5 | 7.9 |
| Dirty-data ticks parked | 0 | 0 | 0 |

Seek: a crewless LAV-AD or one with the key up runs 0 entity searches (6.3 us); with a gunner holding V, 150 searches in 600
ticks (one every 4) and 450 cheap re-checks of the held target, 9.5 us (the Mi-28 holding seek: 11.6). All within +10% of
the LAV-150 (the LAV-AD is under it).

## Draw cost

Twelve vehicles of a type parked in view, pack client with Photon (RTX 3080, 1440p, `/jegfps 15`, three interleaved rounds,
median frame ms; `.team/2026-12-03-lavad/tools/draw_fps_lavad.py`, logs `draw-cost.log` and `draw-cost-flat.log`):

| Run | Time | empty | LAV-150 | LAV-25 | LAV-AD | LAV-AD over LAV-150 |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-04 | noon | 2.35 | 6.98 | - | 7.77 | +11.3% |
| 2026-12-04 | midnight | 2.33 | 6.74 | - | 7.86 | +16.6% |
| 2026-12-05 (static bones folded, 93 to 32) | noon | 2.13 | 6.46 | 6.96 (+7.7%) | 7.31 | +13.2% |
| 2026-12-05 (static bones folded, 93 to 32) | midnight | 2.11 | 6.29 | 6.89 (+9.5%) | 6.86 | +9.1% |

**Over the +10% limit** in three of four readings (+9 to +17%, the LAV-25 +8 to +10% in the same run). 2,049 faces
(the LAV-150 1,821, the LAV-25 2,004): the hull is the LAV-25's, already cut by face; the rest is the Blazer turret and the
pods. Folding the static bones made no measurable difference (GeckoLib bakes cubes into quads), so it was not kept
(`.team/2026-12-03-lavad/tools/flatten_lavad.py`). Written down as a limit; see Limits.

## Played (mcpfabric, pack client with Photon, a flat plain, 2026-12-04)

- Gunner's sight: tuned in game (the pod filled a third of the view further in, a mast stood in it further back); clear at
  x 0.85, y 0.95, z 0.75. Commander's mirrored view clear forward.
- Loaded the hold (16 Stingers, 128 shells), fired the GAU-12 (a held 3 s burst spun up and fired 41 rounds, tracer from the
  gun); held V on an AH-6 on a barrier 70 blocks off: MISSILE LOCK, the Stinger left the pod and killed it (72 to 0).
- Day and midnight from outside; a destroyed LAV-AD burns, smokes and throws its cook-off.
- Screens: `.team/2026-12-03-lavad/screens/` (06 sight, 08-12 GAU-12 and Stinger, 14-17 commander, 22-26 night and wreck).

## Limits (written down)

- The GAU-12 fires 1,200 rounds a minute (a round a tick, the most a tick allows); the real gun is governed to 1,800.
- The Stinger flies the Igla's profile and has no gunner lock tone (as the Mi-28's 9M336); the lock is on the HUD.
- SBW's smoke boxes are removed from the model; G is the shared built-in smoke screen.
- The ammo items are the shared autocannon shell and medium anti-air missile.
- **Draw cost** is +9 to +17% of the LAV-150's frame with twelve in view (limit +10%); the LAV-25 hull alone is +8 to +10%.
  Getting under means cutting visible turret or pod detail (a further face cut at a coarser `MIN_PIXELS`) or a shorter
  LOD distance for 8x8 hulls; neither done without a decision.

## Not covered

- **Listen:** the GAU-12 and Stinger by ear (the GAU-12 was checked by the `CiwsAudio` event and the generic loop being
  skipped in code, not heard); the HPJ-11 by test only.
- Driving and swimming the LAV-AD by hand (shared with the LAV-25, whose test drives and swims it; the LAV-AD's turning circle
  is tested); the F5 chase camera; Carry On's sneak-click; the dedicated server (Sable); multiplayer; a paint other than tan.
- The Stinger against a jet (the A-10 at speed): tested only against an AH-6.
