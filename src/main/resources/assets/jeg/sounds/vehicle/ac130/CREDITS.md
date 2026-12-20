# AC-130H Spectre assets and sounds

All recordings below are adapted for this mod (mono conversion, resampling to 44.1 kHz or 48 kHz, filtering, layering, fades or equal-power loop crossfades, soft limiting, and Ogg Vorbis encoding). Original works remain the property of their respective creators under the licences stated below. The source catalogue marks the specific DVIDS recordings credited below as Public Domain. Use of DVIDS material does not imply U.S. Department of Defense endorsement.

## Airframe model, textures, animations and Superb Warfare gun samples

- Airframe geometry (`ac130*.geo.json`), base textures (`ac130*.png`) and base animations (`ac130.animation.json`), together with the base 40 mm Bofors (`bofos_fire_1p_1..3`, `bofos_fire_3p`, `bofos_fire_far`) and 105 mm M102 (`m102_fire_1p`, `m102_fire_3p`) weapon recordings used in `guns/20_*`, `guns/40_*` and `guns/105_*`, were created by the **Superb Warfare (SBW) development team** (`ac_130h`, pinned ref `c5189d1c09f66d9036303510bd224d8c7bd4f183`, https://www.curseforge.com/minecraft/mc-mods/superb-warfare). Upstream SBW assets are All Rights Reserved and are redistributed and adapted here **with the explicit permission of the Superb Warfare development team covering public releases**.

## Top-level engine and flyby audio (`sounds/vehicle/ac130/`)

- `engine_start.ogg` and `engine_start_cockpit.ogg`:
  - **B-Roll Stringer (Pittsburgh C-130H flight line)**, U.S. Air Force, DVIDS video **842045** (VIRIN `170908-F-DO473-807`, https://www.dvidshub.net/video/842045), **Public Domain** (63.5–74.5 s turbine sweep, light-off and staggered prop wash).
  - Starter catch excerpt adapted from `vehicle/ah6/startup.ogg`: **Explorer Helicopter Engine Start Up Ignition Sequence and Idle .wav**, by **Paul368**, Freesound **410604** (https://freesound.org/people/Paul368/sounds/410604/), licensed under **Creative Commons Attribution 4.0** (https://creativecommons.org/licenses/by/4.0/).
  - Filtered starter crank excerpt adapted from `vehicle/a10/engine_start.ogg`: **A-10 Thunderbolt Maximum RPM.wav**, by **SoundFX.studio**, Freesound **456267** (https://freesound.org/people/SoundFX.studio/sounds/456267/), licensed under **Creative Commons Attribution-NonCommercial 4.0** (https://creativecommons.org/licenses/by-nc/4.0/; non-commercial use only, matching the A-10 sound set).
- `engine_idle.ogg`: **EC-130H, 41st ECS, starting engines and taxiing**, U.S. Air Force, DVIDS video **421415** (VIRIN `150819-F-PV522-002`, https://www.dvidshub.net/video/421415), **Public Domain** (110–128 s).
- `engine_idle_cockpit.ogg`: **Airman for a Day: high-speed taxi from the flight deck (C-130H)**, U.S. Air Force, DVIDS video **886761** (VIRIN `230523-F-KJ690-2023`, https://www.dvidshub.net/video/886761), **Public Domain** (43–53 s).
- `engine.ogg`, `engine_shutdown.ogg` and `engine_shutdown_cockpit.ogg`: **C-130 Engine Check**, by **SMSgt Jeremy Farson** (Georgia Air National Guard), DVIDS video **554984** (VIRIN `170929-Z-CN322-0001`, https://www.dvidshub.net/video/554984/c-130-engine-check), **Public Domain** (367–384 s steady power loop; 474–489 s shutdown wind-down).
- `engine_cockpit.ogg`: **C-130H Air Force Reserve crew flies over Colorado Rocky Mountains** (302d Airlift Wing), U.S. Air Force, DVIDS video **965328** (VIRIN `250603-F-ZJ473-1002`, https://www.dvidshub.net/video/965328), **Public Domain** (264–284 s).
- `engine_distant.ogg`: **AC-130H Heritage Documentation: take-off**, U.S. Air Force (1st Special Operations Wing), DVIDS video **311520** (VIRIN `131129-F-JB022-001`, https://www.dvidshub.net/video/311520), **Public Domain** (75–85 s, low-passed and looped).
- `flyby.ogg`: **C130TurboPropFlyBy.wav**, by **Sclolex**, Freesound **239918** (https://freesound.org/people/Sclolex/sounds/239918/), dedicated under **Creative Commons Zero 1.0** (https://creativecommons.org/publicdomain/zero/1.0/, 15.1–27.0 s).

## Airframe phase loops, mechanicals and landing cues (`sounds/vehicle/ac130/airframe/`)

- `runup.ogg` and `runup_cockpit.ogg`: **C-130 Engine Check**, by **SMSgt Jeremy Farson**, DVIDS video **554984** (VIRIN `170929-Z-CN322-0001`, https://www.dvidshub.net/video/554984/c-130-engine-check), **Public Domain** (256.0–269.0 s, 1.5 s equal-power loop crossfade).
- `takeoff.ogg` and `takeoff_cockpit.ogg`: **C-130 taxi, take-off, in flight B-roll**, by **Tech. Sgt. Michael Mason** (386th Air Expeditionary Wing), DVIDS video **703753** (VIRIN `190804-F-YO514-2007`, https://www.dvidshub.net/video/703753), **Public Domain** (255.0–267.0 s, 1.5 s equal-power loop crossfade).
- `climb.ogg` and `climb_cockpit.ogg`: **MAFFS C-130H starts engines, taxis, departs**, U.S. Air Force, DVIDS video **892717** (VIRIN `230804-F-ZJ473-1001`, https://www.dvidshub.net/video/892717), **Public Domain** (590.0–599.0 s, 1.0 s equal-power loop crossfade).
- `descent.ogg` and `descent_cockpit.ogg`: **C-130 landing, taxi, parking**, U.S. Air Force, DVIDS video **475934** (VIRIN `160722-F-DO473-002`, https://www.dvidshub.net/video/475934), **Public Domain** (151.0–157.0 s, 1.0 s equal-power loop crossfade).
- `cabin.ogg` and `cockpit_flight.ogg`: **C-130H Air Force Reserve crew flies over Colorado Rocky Mountains**, U.S. Air Force, DVIDS video **965328** (VIRIN `250603-F-ZJ473-1002`, https://www.dvidshub.net/video/965328), **Public Domain** (310–329 s and 245–260 s).
- `apu.ogg` and `apu_cockpit.ogg`: **B-Roll Stringer (Pittsburgh C-130H flight line)**, U.S. Air Force, DVIDS video **842045** (VIRIN `170908-F-DO473-807`, https://www.dvidshub.net/video/842045), **Public Domain** (32.0–40.4 s).
- `feather.ogg` and `feather_cockpit.ogg`: **C-130 Engine Check**, by **SMSgt Jeremy Farson**, DVIDS video **554984** (VIRIN `170929-Z-CN322-0001`, https://www.dvidshub.net/video/554984/c-130-engine-check), **Public Domain** (483–489 s).
- `runway_roll.ogg` and `runway_roll_cockpit.ogg`: **C-130 landing, taxi, parking**, U.S. Air Force, DVIDS video **475934** (VIRIN `160722-F-DO473-002`, https://www.dvidshub.net/video/475934), **Public Domain** (171–181 s), layered with **Car rolling on asphalt .wav**, by **orlandorizo**, Freesound **591079** (https://freesound.org/people/orlandorizo/sounds/591079/), **Creative Commons Zero 1.0**.
- `touchdown.ogg` and `touchdown_cockpit.ogg`: **C-130 landing, taxi, parking**, U.S. Air Force, DVIDS video **475934** (VIRIN `160722-F-DO473-002`, https://www.dvidshub.net/video/475934), **Public Domain** (189.04–190.12 s).
- `tyre.ogg` and `tyre_cockpit.ogg`: adapted from 0.00–0.88 s of `vehicle/a10/touchdown2.ogg`, mixed from:
  - **Tires.wav**, by **oldestmillennial**, Freesound **538213** (https://freesound.org/people/oldestmillennial/sounds/538213/), licensed under **Creative Commons Attribution 3.0** (https://creativecommons.org/licenses/by/3.0/) — trimmed, pitch-shifted, band-filtered (310–8800 Hz exterior, 310–2350 Hz cockpit), faded and relevelled.
  - **Chrysler LHS tire squeal 01**, by **audible-edge**, Freesound **71736** (https://freesound.org/people/audible-edge/sounds/71736/), **Creative Commons Zero 1.0**.
  - **Landing Gear**, by **77Pacer**, Freesound **425273** (https://freesound.org/people/77Pacer/sounds/425273/), **Creative Commons Zero 1.0**.
  - **Car rolling on asphalt .wav**, by **orlandorizo**, Freesound **591079** (https://freesound.org/people/orlandorizo/sounds/591079/), **Creative Commons Zero 1.0**.
- `flaps.ogg` and `flaps_cockpit.ogg`: adapted from 3.6–8.4 s of `vehicle/ch47/ramp_hydraulic.ogg`, built from **piranha_rampe.mp3**, by **granconill**, Freesound **156360** (https://freesound.org/people/granconill/sounds/156360/), and **Motors_Hydraulic_Handycap_Ramp**, by **SoundsofTheMachine**, Freesound **784981** (https://freesound.org/people/SoundsofTheMachine/sounds/784981/), both **Creative Commons Zero 1.0**.
- `gear.ogg`, `gear_cockpit.ogg`, `lock.ogg`, `lock_cockpit.ogg`, `strut.ogg`, `strut_cockpit.ogg`, `surface.ogg` and `surface_cockpit.ogg`: **Swift Response 2015 Dyess loadmaster B-roll**, U.S. Air Force, DVIDS video **421071** (VIRIN `150823-F-YH963-002`, https://www.dvidshub.net/video/421071), **Public Domain** (231.0–232.91 s, 232.58–232.99 s, 454.74–455.20 s and 450.0–453.0 s).
- `stall_warning.ogg`: project-original synthesized 835 Hz pulsing cockpit horn (`design/ac130/audio.py`), no third-party recording.

## Taxi, tread and taxi-brake audio (`sounds/vehicle/ac130/taxi/`)

All six clips are built from **Creative Commons Zero 1.0** (https://creativecommons.org/publicdomain/zero/1.0/) originals on Freesound (with quiet project-synthesized prop/compressor harmonics added on `taxi` and `taxi_cockpit`):

- `taxi.ogg`: **airplane prop Dash-8 taxi and stop.flac**, by **kyles**, Freesound **637148** (https://freesound.org/people/kyles/sounds/637148/, 16–27 s).
- `taxi_cockpit.ogg`: **airplane prop Dash-8 int cockpit idle, take off, cruise, land.flac**, by **kyles**, Freesound **450148** (https://freesound.org/people/kyles/sounds/450148/, 32–45 s), layered with Freesound **637148** (16–27 s).
- `tread.ogg` and `tread_cockpit.ogg`: **Car rolling on asphalt .wav**, by **orlandorizo**, Freesound **591079** (https://freesound.org/people/orlandorizo/sounds/591079/, 1–14 s).
- `brake.ogg` and `brake_cockpit.ogg`: **Car Brakes**, by **WavJunction.com**, Freesound **456764** (https://freesound.org/people/WavJunction.com/sounds/456764/, 2.32–2.52 s slowed and tapered), layered with Freesound **591079** (1.00–1.56 s).

## Crew radio texture (`sounds/vehicle/ac130/crew/`)

- `radio_1.ogg` through `radio_6.ogg`: short, non-identifying, non-operational cockpit/radio voice-texture grains denoised, rearranged, headset band-limited (320–2850 Hz) and mixed with subtle PTT/squelch gating from two U.S. Air Force **Public Domain** DVIDS recordings:
  - **AC-130H Heritage Documentation: range firing**, U.S. Air Force (1st Special Operations Wing), DVIDS video **318375** (VIRIN `131130-F-JB022-002`, https://www.dvidshub.net/video/318375, 125.2–128.8 s, 224.5–235.0 s and 347.2–352.7 s).
  - **Preparation of an AC-130 take-off**, U.S. Air Force, DVIDS video **401260** (VIRIN `150428-F-AY943-001`, https://www.dvidshub.net/video/401260, 120.0–133.0 s).

## Gun reports (`sounds/vehicle/ac130/guns/`)

Built from the **Superb Warfare** `ac_130h` weapon recordings credited above (used with permission of the Superb Warfare development team), project-synthesized mechanical/resonance layers, and **Creative Commons Zero 1.0** Freesound originals:

- `20_fire.ogg`, `20_fire_distant.ogg`, `20_fire_interior.ogg`, `20_start_1..3.ogg`, `20_start_distant_1..3.ogg`, `20_start_interior_1..3.ogg`, `20_stop_1..3.ogg`, `20_stop_distant_1..3.ogg` and `20_stop_interior_1..3.ogg`: SBW `bofos_fire_3p` transient + **Navy MK 15 Phalanx CIWS Anti-Air Fast Burst**, by **qubodup**, Freesound **163119** (https://freesound.org/people/qubodup/sounds/163119/, **CC0 1.0**) + synthesized rotary/motor layers.
- `40_fire_1..3.ogg`, `40_fire_distant_1..3.ogg` and `40_fire_interior_1..3.ogg`: SBW `bofos_fire_1p_1..3`, `bofos_fire_3p` and `bofos_fire_far` + cabin casing impacts from **Bouncing Shell Casings (Various Sizes)**, by **GryffDavid**, Freesound **318964** (https://freesound.org/people/GryffDavid/sounds/318964/, **CC0 1.0**) + synthesized feed/recoil layers.
- `105_fire_1..3.ogg`, `105_fire_distant_1..3.ogg` and `105_fire_interior_1..3.ogg`: SBW `m102_fire_1p` and `m102_fire_3p` + distant/echo artillery layers from **Artillery Shots.flac** (Freesound **182822**, https://freesound.org/people/qubodup/sounds/182822/) and **Artillery Gunfire** (Freesound **239137**, https://freesound.org/people/qubodup/sounds/239137/), both by **qubodup** (**CC0 1.0**), + cabin casing impacts from Freesound **318964** by **GryffDavid** (**CC0 1.0**) + synthesized airframe resonance layers.
