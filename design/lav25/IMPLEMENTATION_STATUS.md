# LAV-25 implementation status (2026-11-29), first pass

Brief: [BRIEF.md](BRIEF.md). Refit of Superb Warfare's `lav_25` (the SBW team's permission, `design/superbwarfare-port/PERMISSION.md`);
how to regenerate it: [README.md](README.md). The LAV-AD takes this hull next.

## Built

- **Model:** SBW's model at scale 0.8 by [refit.py](refit.py): every bone named, the dog tags, flares, smoke launchers and TOW
  box stripped, the unit emblem repainted, 87 coplanar face pairs resolved, texture rebaked and detailed (2048 x 896). Hidden
  faces cut (below), two LODs. 2.6 x 4.5 x 6.4 blocks with the antennas (the hull is 2.6 wide, 6.4 long).
- **Eight wheels** on the shared wheel driver: all roll; the front two axles steer, the second by Ackermann around a turn
  centre between axles 3 and 4 (`"steer_ratio"` 0.636 in the data's `wheels` block; `WheelInfo.angleFor`).
- **Turret and guns:** M242 25 mm (AP and HE on the dual feed, 200 rounds a minute, recoil, muzzle flash on the barrel) and
  the coax M240, turret 36 degrees a second and gun 25 degrees a second (-8 to +60). The gunner's first person is above and behind
  the gun; the driver's is out of the hatch, above the roof.
- **Rear doors:** the twin clamshell doors swing open (100 degrees, outer hinges) while someone boards or leaves.
- **Lights:** headlamps with their beam, the blackout drive lamp, tail, brake and reversing lamps; on with the engine.
- **Sound:** a real heavy diesel (CC0 Freesound recordings, `sounds/vehicle/lav25/CREDITS.md`; the real 6V53T has none), tyres,
  brakes, the M242's and the M240's reports (`gun/25mm`, `gun/m240`), turret drive. Static loops.
- **Swims** at 10.4 km/h (`"amphibious"`), climbs out up a bank. **Wreck** cooks off and burns.
- **Data and wiring:** `data/jeg/vehicles/lav25.json`, the assembly recipe (48 iron, 18 copper, 14 redstone), lang (English and
  Chinese), the Carry On blacklists (both folders), `RADAR_WARNING_VEHICLES`, the weapon HUD icons lettered 25
  (`make_icons.py`), the ArmourTest sandbox (between the LAV-150 and the FSV-6).

## Measured and tested (`-PwithPack`, 2026-11-29)

| Test | Result |
| --- | --- |
| `Lav25ClientGameTest` (new) | passes (round 1, 2026-11-30): circle radius 7.73 (real 7.75, +-10 %), measured as the arc over 200 degrees, summing only the ticks within 0.15 +-0.03 blocks/tick (170 of 207 lap ticks, mean 0.159) (the 7.83 of the first run was a chord read as an arc: the real radius was about 10.9); 100.1 km/h; swims 10.4 km/h across a 4-deep river and out up the bank; turret 1.80 deg/tick traverse and 1.25 elevation; front axles 14.1 and 9.1 degrees (ratio 0.636) |
| `VehicleGunReachClientGameTest` | passes: the 25 mm AP and HE and the M240 reach 1200 blocks from the muzzle with long-range rounds and their reports |
| `VehicleBoxLandingClientGameTest` | passes with the LAV-25 |
| `ArmourNightLightsClientGameTest` | passes with the LAV-25: lit with its beam at night, off by day |
| `Lav150WheelsClientGameTest` | passes (the shared wheel driver change leaves the LAV-150 as it was) |
| `VehicleServerCostClientGameTest` | the LAV-25 parked costs the server 9.9 us per vehicle over an empty world (LAV-150 10.4, BMP-2 10.9), driven 21.6 us in the isolated tick (LAV-150 24.4), 0 dirty ammo ticks parked; the isolated parked tick alone is 7.0 us against 4.7 (not seen in the world tick). [cost log](../../.team/2026-11-27-lav25-lavad/cost-lav25.log) |

## Draw cost

Twelve vehicles of a type parked in view in the pack client (Photon, RTX 3080, 1440p, `/jegfps 15`, three interleaved rounds):

| | LAV-150 | LAV-25 as first refit (2,894 faces) | with the faces cut (2,204) | final (2,004) |
| --- | --- | --- | --- | --- |
| noon, frame ms | 10.5 | 15.0 | 11.7 | **10.7** (LAV-150 9.75 the same run) |
| midnight, frame ms | 9.8 | 15.3 | 11.7 | **11.4** (LAV-150 10.2) |

The final LAV-25 is +9.5% (noon) and +11% (midnight) of the LAV-150's frame time with twelve in view, or +12% and +14% of the
cost above the empty scene (1.9 ms). The LODs (past 32 and 96 blocks) are 1,182 and 451 faces. The numbers and the method are in
`design/playtest/draw_fps.py` and the guide's section 3.

## Played (mcpfabric, pack client, Photon, ArmourTest and a flat plain)

- Drove and turned in third person; fired the 25 mm (flash on the barrel, rounds used); head-out driver view, gunner's view above
  the gun, commander's seat; rear doors swinging open for a rider; midnight with the beam on the ground; a destroyed hull cooking
  off into a burning hulk; swimming across the test river; the weapon list's own 25 AP and 25 HE icons.

## Sound pass (2026-12-03)

The user: "no sound effects for shooting, no driving sounds". Both were wired and playing; the assets could not be heard.
The coax's crew take was almost all sub-bass (under 60 Hz only 0.5 dB below the whole), the engine was normalised to its
peak with the working loop 4-10 dB under the idle, and in a capture of the game's output driving was 2 dB over idling.
`prepare_audio.py` now levels every asset by what is heard (`design/ground-vehicles/presence.py`: a high-pass under the
speakers' range, the body lifted, RMS targets, a soft limiter; the coax 3 dB under the cannon because its rounds stack), and
the engine runs through a five-speed box (`GroundVehicleSounds.LAV_8X8`). Played in the pack (capture of the game's
output): idling about -33 dBFS, driving -26 to -28, the 25 mm and the coax clearly over both (the coax's burst peaked the mix
at 0 dBFS before the 3 dB cut).

## Gun elevation and gunner's sight (2026-12-04, found building the LAV-AD)

- The gunner's and commander's `min_pitch`/`max_pitch` were -8 / 60, but they are view pitch (negative is up): the gun rose
  only 8 degrees and dipped 60. Now -60 / 8 in the data and `refit.py`, so it lays -8 to +60 as built.
- With the gun able to rise, the gunner's `"transform": "barrel"` camera (behind the trunnion) sank into the turret above
  about 30 degrees. It is now `"transform": "turret"` at x 0.45, y 0.95, z 0.4: on the turret roof, turning with the turret.
- `Lav25ClientGameTest` re-run with `-PwithPack`: passes (radius 7.73, 100.1 km/h, swims 10.4 km/h, turret 1.80 / 1.25
  deg/tick). Played: gunner's view at 60 degrees up (open sky) and level (deck and barrel below the crosshair, nothing in the
  way); at 20 degrees down the view stops at 8 degrees. Screens in `.team/2026-12-03-lavad/screens/18-21`.

## Limits (written down)

- **The roof-hatch pintle M240 and the M257 smoke dischargers (2 x 4)** are not built: the vehicle systems have no second gun
  seat or smoke launcher for a land vehicle here. The HUD's "G Smoke" line is the shared one.
- **The engine is a real heavy diesel, not a 6V53T:** no CC0 recording of one exists.
- **No TOW:** SBW's box is removed; the real LAV-25 has none (that is the LAV-AT).
- The ammo item is the shared autocannon shell, named "30mm AP Shell" in the hold; the weapon list shows 25 mm.
- **Frame cost** is 10% over the LAV-150's with twelve in view at the final cull; further cuts would be visible parts.

## Not covered

- **Listen:** the 2026-12-03 levels and gears by ear (measured only), `tyres/gravel`, brakes, the turret drive, the reports
  from far away.
- The rear doors' hinge pose from the inside, the seats 3-8 (benches) from a third-person camera, where a rider stands on
  dismounting, Carry On (the entity is in both blacklists but the sneak-click was not tried), the dedicated server (Sable and
  the server's other mods), multiplayer.
- A paint colour other than the desert tan.
