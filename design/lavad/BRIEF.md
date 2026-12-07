# LAV-AD brief

Status: **built 2026-12-04** (first pass; [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md)). The second vehicle on the
LAV 8x8 hull: the hull, wheels, doors, lamps, engine, tyres, turret drive sounds and renderer parts are the LAV-25's
([../lav25/BRIEF.md](../lav25/BRIEF.md)); this brief covers only what differs.

- **Method:** [vehicle-development-guide.md](../../docs/vehicle-development-guide.md)
- **Peers:** the LAV-25 (the hull), the HPJ-11 (a rotary gun heard through `CiwsAudio`), the Mi-28's 9M336 (the Igla: the
  lock-on seeker and missile the Stinger reuses)
- **Source:** Superb Warfare's `lav_ad` at `--pin 2026-11` (SBW team's permission, `design/superbwarfare-port/PERMISSION.md`).
  Facts: `.team/2026-11-27-lav25-lavad/RESEARCH.md` and `.team/2026-12-03-lavad/RESEARCH-GAPS.md`.

## Purpose

- **What the player uses it for:** mobile air defence that keeps up with the LAV-25: a 25 mm Gatling for close-in aircraft
  and ground targets, eight Stingers for anything flying past 200 blocks.
- **Success looks like:** the gunner tracks an AH-6 crossing the field, holds the seek key, gets the lock tone, and a Stinger
  leaves from the pod and follows it; the GAU-12 spins up and hoses a low target with red tracer.

## Real-world reference (RESEARCH-GAPS.md 1-4)

- USMC LAV-AD: the LAV-25 hull with the Blazer turret. 6.4 x 2.5 m hull, 2.69 m roof, 13.3 t, 100 km/h, swims at 10 km/h.
- **Blazer turret:** GAU-12/U 25 mm five-barrel Gatling (1,800 rpm, 385 ready rounds) and two four-round Stinger pods on one
  elevating cradle; 360 degrees at 57 deg/s; elevation -8 to +60 (Army Technology; Hunnicutt +65).
- **Crew:** three: driver (front left), gunner (turret left), commander (turret right). No dismounts: the rear holds the reload
  Stingers and 25 mm.

## Decisions

| Question (RESEARCH-GAPS review focus) | Choice | Why |
| --- | --- | --- |
| `seek.warns_target` | `true` | the order: "lock and track as the Igla does"; the 9M336 warns; fair to pilots |
| GAU-12 cadence and fuze | a round a tick (1,200 rpm, the most a tick allows), impact-fused HEI-T, 0.6 degrees of spread | as the HPJ-11 and GAU-8; real M792 has no proximity fuze |
| Stinger seeker audio | none for the gunner, as the 9M336: the HUD's MISSILE SEEK / MISSILE LOCK line; the target hears the shared lock warning | no CC0 Stinger tone; the seek path has no shooter tone (the A-10's `MaverickLockTone` is the hold-fire path only) |
| Paint | desert tan with "810" kept, as the LAV-25's tan and "514" | one hull texture style; dye works as on every vehicle |
| Elevation | -8 to +60 | at +65 the pods' rear ends go into the turret roof on this model |

## Vehicle data (`data/jeg/vehicles/lavad.json`, written by [make_data.py](make_data.py) from [lavad.draft.json](lavad.draft.json))

- **Seats:** 0 driver (as the LAV-25), 1 gunner and 2 commander under the turret's glazed stations, both riding the turret.
  The gunner's sight is a fixed camera on the turret above the left station, looking where the gunner looks (the LAV-25's
  barrel camera would sit inside the left pod). `turret.seat` 1, `fallback_seat` 0.
- **Engine and swim:** the LAV-25's numbers (`max_forward_speed` 2.51, `steering_speed` 0.225, afloat 0.1418); `mass` 13.3.
- **Weapons:** `vehicle_gau12_cannon` (autocannon shells, 385-round magazine, 30 blocks a tick, long-range round) and
  `vehicle_fim92_missile` (medium anti-air missiles, 8-round magazine, a round every 1.5 s, 13 s reload; the 9M336's
  profile). The Stinger leaves from the next loaded tube of the eight (`"tubes"` in the muzzle, firing order top-left pod
  first; `VehicleEntity.restMuzzle`).
- **Seek:** range 384, cone 20 degrees, warns the target. The search runs only while a gunner holds the seek key, once every 4
  ticks, over the lock range (the shared `tickMissileLock`).
- **Hitbox:** eight rows: the LAV-25's five hull rows, the turret (follows `turret`), the gun cradle and the right pod (follow
  `barrel`). Entity `sized(2.6, 2.9)`.

## Sound ([prepare_audio.py](prepare_audio.py), `sounds/vehicle/lavad/CREDITS.md`)

Engine, tyres, brakes, turret drive: the LAV-25's (`GroundVehicleAudio` maps `lavad` to `lav25`). The GAU-12: a real GAU-22/A
(Seidhepriest 611449) slowed to 0.8 near loop and stop; the C-RAM at distance (gurkenjaeger13 621817) far loop and stop; the
M134G motor (rob762x51 165042) for spin up and down; played by `CiwsAudio` as the HPJ-11's gun. Stinger launch: qubodup 182794
(eject pop, motor ignition and roar).

## Tests

`LavadClientGameTest` (turning circle, turret rates, Stinger lock on a flying AH-6 and the hit, Stinger range),
`VehicleGunReachClientGameTest` (the GAU-12 to full range, heard), `VehicleServerCostClientGameTest` (parked, driven, seek
held), `VehicleBoxLandingClientGameTest`. Played through mcpfabric in the pack.
