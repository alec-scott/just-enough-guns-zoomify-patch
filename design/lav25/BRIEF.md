# LAV-25 brief

Status: **design side done, 2026-11-28** ([refit.py](refit.py), [rig.json](rig.json), [lav25.draft.json](lav25.draft.json),
[prepare_audio.py](prepare_audio.py)); the code, registration and tests wait for the build turn. The first of the shared
LAV 8x8 hull: the LAV-AD (next step) takes the hull, wheels, lights, sounds and renderer parts from here and adds only its
turret, weapons and data.

- **Method:** [vehicle-development-guide.md](../../docs/vehicle-development-guide.md)
- **Peers:** the LAV-150 (the wheel driver, the amphibious block, a 20 mm turret), the BMP-2 (dismount seats, a turret seat,
  dual-feed 30 mm), the pickup (the worked refit, audio and LOD scripts)
- **Source:** Superb Warfare's `lav_25` at the Fabric port's `1.21-Fabric`, commit `c5189d1` (`fetch_sbw.py --pin 2026-11`),
  used with the SBW team's permission. Real-world numbers: `.team/2026-11-27-lav25-lavad/RESEARCH.md` (AFV Database,
  GlobalSecurity, Wikipedia; sources in that file).

## Purpose

- **What the player uses it for:** the fast, wheeled, swimming scout: a 25 mm autocannon on an 8x8 that crosses a map at
  100 km/h, crosses a river at 10 km/h, and carries three crew and six riders.
- **Success looks like:** in five minutes a player drives it across a road and a river, lays the 25 mm on a target from the
  gunner's seat (switching AP and HE), and unloads six riders out of the twin rear doors; a second player holds the
  commander's seat.

## Real-world reference

- **Class:** the USMC LAV-25 (a MOWAG Piranha I 8x8 built by General Motors Canada, Delco two-man turret).
- **Proportions:** hull 6.40 x 2.50 m (blocks), hull roof 1.98, turret roof 2.56, with antennas about 4.5; wheelbase
  (axle 1 to 4) 3.475 with axle gaps 1.10 / 1.34 / 1.04, track 2.18 / 2.20, tyres 0.99 m (11.00R16), clearance 0.38. SBW's
  hull is 7.99 blocks long: **scale 0.8** gives 6.39 x 2.51 with 0.98 m tyres and the turret ring at 2.0 m (measured in
  the refit: 3.53 axle 1 to 4).
- **Operator positions and views:** the driver front left, a single roof hatch, three periscopes; the engine (6V53T, 275 hp)
  front right with its muffler along the right side. Gunner turret left, commander turret right, each under a roof hatch.
  Dismounts on benches along the hull sides, out of two rear clamshell doors.
- **Moving parts:** the turret (yaw), the gun and mantlet (pitch), the recoiling `cannon_barrel`, eight wheels (rolling, the
  front four steering), the two rear doors (swing, as the LAV-150's), two propellers and four rudders at the stern (kept so a
  swimming LAV can show them), the antennas (static).
- **Real top speed / handling:** 100 km/h on the road, 10.4 km/h afloat (two propellers), 15.5 m turning circle (radius
  7.75 blocks) from a crawl, the front two axles steering, full-time 8x4 with 8x8 selectable.
- **Start-up and shut-down:** battery switch, ignition, the 6V53T cranks and catches with a high-pitched two-stroke blower
  whine. Sounds below.

## What it reuses

`GroundVehicleAudio`/`GroundVehicleSounds` (a profile `lav25`), the wheel driver (`wheels` block), the amphibious block,
`VehicleFeel` for the turret drive (G13), the 20 mm/30 mm weapon family (`VehicleWeaponStats`: new
`vehicle_25mm_cannon` and `_he` as copies with their numbers), `VehicleGunReports` (new `vehicle.gun.25mm`),
`AircraftLights`, `ConfiguredVehicleEntity`, the assembly table, the dismount seats of the BMP-2. No new projectile path.

## Controls (same family as the LAV-150)

| Key | Action |
| --- | --- |
| W / S | Throttle / reverse (driver) |
| A / D | Steer: the front four wheels |
| Left Ctrl | Brake |
| Mouse | Lay the turret and gun (gunner; the driver when alone: `fallback_seat` 0) |
| Left mouse button | Fire the selected gun: M242 25 mm (200 rpm), the 7.62 mm coax with its own key as the LAV-150 |
| X / Z (switch weapon) | AP / HE feed of the M242, coax |
| B | Change seat |
| E | The hold: 25 mm rounds and 7.62 mm |
| F5 | First person, chase camera |
| Left Alt | Dismount |

Changes from the LAV-150: the gunner is a separate seat from the driver; the turret turns at 36 deg/s with the gun at
25 deg/s (`traverse_rate` 1.8, `elevation_rate` 1.25 per tick), limited to -8 to +60.

## Vehicle data ([lav25.draft.json](lav25.draft.json))

- **Seats:** 0 driver (front left, enclosed, hidden), 1 gunner (turret left), 2 commander (turret right), 3-8 dismounts
  (benches left and right; `no_first_person_seats`; the rear doors are the exit side). Seats 1 and 2 ride the turret
  (`turret_riders`). `turret.seat` 1 pins the gunner's first-person view to the barrel, from a camera above and behind the
  gun (`zoom_camera` on the barrel: 0.2, 0.55, -0.5); the driver's first-person view is a fixed camera at the hatch, 0.3
  above the hull roof (0.62, 2.3, 1.35): from inside the hull the driver saw only the glacis's black back.
- **Engine:** `wheel`, `max_forward_speed` 2.51 (measured: 1.39 blocks a tick flat out, 100 km/h, guide 4), `steering_speed`
  0.225 for the 7.75-block radius from a 0.15 blocks/tick crawl (7.76 measured over 200 degrees of arc, round 1; at speed the
  circle is far wider, the steering weakening with speed; the LAV-150 is 1.8 / 0.024 / 0.29 at 9.9 t); the focused test pins the
  radius within +-10 %. `mass` 12.9. Afloat 0.1445/tick (10.4 km/h).
- **Armed:** M242 AP (`vehicle_25mm_cannon`) and HE (`_he`) on the shared dual feed, coax `vehicle_coax_machine_gun`. 
- **Armour:** the LAV-150's fallback and part rows to start with.
- **No TOW:** SBW's turret side box and its TOW are removed (the real LAV-25 has none; that is the LAV-AT). **Not built**
  (limits, written down): the roof-hatch pintle M240 (a second gun seat's own system) and the M257 smoke launchers (2 x 4)
  unless the existing smoke/decoy system covers a land vehicle in the build step; a note goes into
  IMPLEMENTATION_STATUS.md either way.

## Steering: Ackermann for an 8x8

The wheel driver gives every steered wheel one angle from `wheelbase x turn rate / speed` (`tickWheels`). On an 8x8 the second
axle must turn less than the first, around a turn centre on the line through the rear pair. The refit measures it: pivot z
-1.227 (between axles 3 and 4), steered wheelbases 3.004 (axle 1) and 1.911 (axle 2) in `rig.json` (`steer_wheelbase`). The
build step adds a per-wheel wheelbase to `WheelInfo` (client only) and the renderer uses it: angle_i = atan(wheelbase_i x
turn / speed), each clamped to 35.

## Hitbox ([rig.json](rig.json))

Seven rows, under the LAV-150's 25: lower hull, upper hull, engine (front right), each side's wheels, the turret (follows
`turret`) and the gun outside it (follows `barrel`). Entity `sized(2.6, 2.7)` (TRIAGE.md section 4). It has to pass a 3-wide
gap and a 3-block overhang.

## Weapons

| Weapon | Projectile path | Range | Tracers / far | Recoil / heat / reload |
| --- | --- | --- | --- | --- |
| M242 25 mm, AP and HE | the long-range vehicle round, as the 30 mm | full range (the focused test fires both feeds) | tracer on the shared sprite | `cannon_barrel` recoils |
| M240 coax | the coax's | as the LAV-150's | | |

## Sound ([prepare_audio.py](prepare_audio.py), CREDITS.md in `sounds/vehicle/lav25/`)

| Layer | Recording (CC0) | Interior / distant | Loudness | Driven by | Loop |
| --- | --- | --- | --- | --- | --- |
| engine start, stop | YellowJacketStudios 435656 (Ford LTL 9000 start, catch 2.0 s); the stop is its idle running down | cab versions muffled | | engine state | one-shot |
| engine idle, load | 435656 idle; kyles 637914 (hill pull) + 637503 (blower whine) | cab idle muffled | | RPM | loop (static) |
| engine cab | qubodup 160357 (an armoured Humvee's interior) | | | RPM, first person closed | loop (static) |
| engine distant | the load loop low-passed, ground echo | | | distance | loop (static) |
| M242 | qubodup 854186 (a real LAV-25's M242 burst, one shot) | interior thump, distant 900 Hz echo | 2.4 | firing | one-shot |
| M240 coax | qubodup 854346 and 854635 | as above | 1.6 | firing | one-shot |
| tyres | the shared gravel recording | | | speed | loop |
| traverse, elevation | the shared `movement/` loops through `VehicleFeel` | | | turret drive | loop |

No CC0 recording of the real 6V53T exists; the engine is a real heavy diesel that is neither the LAV-150's nor the BMP-2's
(speech scan under 0.2 in `audio-validation.json`; please listen).

## Lights

- **Headlamps** at the front corners of the upper glacis with beams (`headlamp_left/right`), the **hooded blackout drive
  lamp** on the driver's side below the left lamp, **tail, brake and convoy lamps** on the rear plate beside the doors,
  reversing lamp, dim **instrument glow** in the driver's and gunner's views. Night under Photon from every seat.
  `openSeat` no (all enclosed).

## Pack interplay

Carry On: the entity id goes into both blacklist folders. Sable and the rest as the LAV-150 (a `ConfiguredVehicleEntity`).
Checked with the `yftm` MCP at the build step.

## Draw cost

The model costs what its faces cost (0.37 ms per thousand faces for twelve in view; guide section 3). The refit's cull
deletes the faces no view from just under the horizon upward shows in at least 24 pixels, in every turret, gun, wheel and
door pose, and then the cubes left with none (SBW's 2,894 faces became 2,004; the picture differs by under 0.7% of a view's
pixels, hairlines). Two LODs from `make_lod` with a size floor. Judged by frame time in the pack client (commit b2d5e29's
method, `design/playtest/draw_fps.py`): see IMPLEMENTATION_STATUS.md.

## Tests (build step)

`Lav25ClientGameTest`: turning circle, road top speed, swim speed, 25 mm AP and HE reach full range from the muzzle, turret
slew rates. `VehicleServerCostClientGameTest` with `lav25`; `VehicleBoxLandingClientGameTest` with the new entry. Play-test
through mcpfabric in the ArmourTest sandbox.

## Open questions

- The pintle M240 and the smoke launchers (above).
- Dismount geometry (the rear doors' hinge pose): the doors open outward on their outer hinges, seen from behind; where a
  dismounting player stands is not checked.
