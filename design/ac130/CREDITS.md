# AC-130H asset credits

The Superb Warfare development team created the original `ac_130h` model, texture and animations. JEG uses them with the team's permission. The refit uses the 2026-11 Fabric pin `c5189d1c09f66d9036303510bd224d8c7bd4f183`. [Permission record](../superbwarfare-port/PERMISSION.md) · [Pinned SuperbWarfareReFabricated source](https://github.com/CrawKatt/SuperbWarfareReFabricated/tree/c5189d1c09f66d9036303510bd224d8c7bd4f183)

Run the fetch and refit commands in [refit.py](refit.py) to regenerate the checked-in assets and review images. The original source download lives in the ignored `sbw-source/` directory.

## Engine recordings

| Game stems | Source and licence | Excerpt |
| --- | --- | --- |
| Start and cockpit start | Tech. Sgt. J Wilcox, United States Air Forces Central, public domain. [C-130 Engine Start](https://www.dvidshub.net/video/135685/c-130-engine-start) | 32–45 s |
| Idle, cockpit idle and shutdown mix | SMSgt Jeremy Farson, Georgia Air National Guard, public domain. [C-130 Engine Check](https://www.dvidshub.net/video/554984/c-130-engine-check) | 367–384 s steady engine run and 474–489 s falling engine level. The latter supplies the in-game wind-down. |
| Flight, distant engine, cockpit flight engine and flyby | TSgt Noah Tancer, U.S. Air Force, public domain. [The C-130H Hercules H-Model B-Roll](https://www.dvidshub.net/video/768372/c-130h-hercules-h-model-b-roll) | 59–67 s powered flight and 65–78 s passing aircraft |

The edits use mono downmixes, crossfades on loops and low-pass filtering for the cockpit and far tracks. See [audio.py](audio.py) for exact cuts. All three source pages identify the works as public domain under the [DVIDS public use notice](https://www.dvidshub.net/about/copyright).

## Cold start replacement

Both current starts supersede the original 135685 edit and the 421415 revision. [Pittsburgh C-130H flight line, DVIDS 842045](https://www.dvidshub.net/video/842045) (US military public domain, VIRIN 170908-F-DO473-807), 63.5 to 74.5 s, provides the turbine sweep, light-off texture and four staggered wash layers. The four entries are an edit for the six-second idle ramp. The starter uses filtered project excerpts from `ah6/startup.ogg` (0.25 to 0.94 s) and `a10/engine_start.ogg` (0.23 to 3.46 s). No synthesized tones. The cockpit has less high-frequency wash and a closer starter.

Rebuild just this pair from the project root with `python -I design/ac130/audio.py build/ac130-sound-sources/dvids engine_start`. Run `python -I design/ac130/review-sound/cold-start/check.py` to render the decoded comparisons against the archived 421415 pair. A/B WAVs contain the old and new stationary mixes separated by one second. The standalone starts and transitions into idle are separate WAVs.

## Airframe sound revision, 44.1 kHz

This set supersedes the original ten edits above. The [cut sheet](review-sound/levels.md) lists source seconds, speech-band modulation and decoded levels. Except for the two CC0 recordings below, the recordings are public-domain US military footage from DVIDS, identified by video number and VIRIN in the [catalogue](SOUND-SOURCES.md).

- [EC-130H start and idle, 421415](https://www.dvidshub.net/video/421415), [C-130H engine check, 554984](https://www.dvidshub.net/video/554984) for run-up, climb power, shutdown and the feather substitute, [AC-130H takeoff, 311520](https://www.dvidshub.net/video/311520) for departure and distance.
- [Flight deck taxi, 886761](https://www.dvidshub.net/video/886761) and [302d Airlift Wing flight, 965328](https://www.dvidshub.net/video/965328) for cabin beds. Camera position in the hold is unconfirmed.
- [Pittsburgh flight line, 842045](https://www.dvidshub.net/video/842045) for ground power, [Dyess loadmaster footage, 421071](https://www.dvidshub.net/video/421071) for mechanical textures and transients, [landing and taxi, 475934](https://www.dvidshub.net/video/475934) for approach, roll and touchdown. These are sound-design substitutes, without isolated component identification. Original synthesized stall horn.
- Exterior engine loop from [Sandermotions, Hercules C130](https://freesound.org/people/Sandermotions/sounds/330816/), CC0, 3.0 to 7.4 s. Flyby from [Sclolex, C130 turboprop flyby](https://freesound.org/people/Sclolex/sounds/239918/), CC0, 15.1 to 27 s. Both use the original WAV, downmixed and filtered.

## Gun reports

Built by [guns/prepare_audio.py](guns/prepare_audio.py) into `sounds/vehicle/ac130/guns/`. Cut checks (peak, clipping, speech-likeness) are in [review-guns/audio-checks.json](review-guns/audio-checks.json). No Freesound previews.

| Game stems | Source and licence | Excerpt |
| --- | --- | --- |
| 20 mm near (`20_fire_*`) | USS Boxer Phalanx (M61A1, the AC-130H's gun on a ship mount), U.S. Navy, public domain. [DVIDS 462336](https://www.dvidshub.net/video/462336) | Grains at 15.1–16.4 s, echo at 16.95 s |
| 20 mm distant (`20_fire_distant_*`) | USS Nimitz Phalanx from farther back, U.S. Navy, public domain. [DVIDS 943751](https://www.dvidshub.net/video/943751) | Grains at 68.4–69.9 s, echo at 70.7 s, wind cut below 150 Hz |
| 20 mm in-cabin (`20_fire_interior_*`) | AC-130U GAU-12 heard inside the aircraft, U.S. Air Force, public domain. [DVIDS 355808](https://www.dvidshub.net/video/355808) | 1.3–3.9 s (a 25 mm stand-in: the only rotary gun recorded aboard an AC-130) |
| 40 mm near, distant and in-cabin (`40_*`) | Superb Warfare development team, `bofos_fire_3p`, `bofos_fire_far`, `bofos_fire_1p_1..3`, used with the team's permission ([record](../superbwarfare-port/PERMISSION.md)), pin `c5189d1c` | Whole takes, levelled. No public-domain near or cabin Bofors recording exists (SOUND-SOURCES.md, Guns) |
| 105 mm near (`105_fire`) | M119A2 night fire at JRTC, U.S. Army, public domain. [DVIDS 300503](https://www.dvidshub.net/video/300503) | 23.0–26.4 s (an M119's 105 mm report standing in for the M102) |
| 105 mm distant (`105_fire_distant`) | Derived from the near report above: low-passed, softened attack, ground echoes | — |
| 105 mm in-cabin (`105_fire_interior_*`) | AC-130J 105 mm in the cabin, U.S. Air Force, public domain. [DVIDS 826283](https://www.dvidshub.net/video/826283) | 78.4, 81.6 and 84.4 s, 2.2 s each |

### Flight mix revision

The [revised cuts and decoded levels](review-sound/revision/levels.md) supersede the matching rows above. The exterior power loop now uses Jeremy Farson's public-domain [C-130 Engine Check](https://www.dvidshub.net/video/554984/c-130-engine-check), 367 to 384 seconds, replacing Freesound 330816. The one-second equal-power overlap leaves 16 seconds. This is a recorded aircraft mix, without separate stems for each engine. The 66 and 133 Hz peaks sit alongside the climb recording's 68 and 136 Hz peaks. The other edits retain their credited takes.

The flight tracks blend 25% direct sound with 75% low-passed at 520 Hz after band limiting. The cabin, cockpit airflow and auxiliary power targets drop 5, 7 and 6 dB respectively. Existing spool, roll, vertical speed and seat controls still drive the transitions. [Loop validation](review-sound/revision/audio-validation.json) records overlap times, minimum sliding 50 ms levels and wrap steps relative to the 99.9th percentile of internal steps. The syllable metric is a modulation proxy and cannot exclude speech.

Run `python -I design/ac130/audio.py` with local masters, then `python -I design/ac130/review-sound/revision/check.py` with the marked captures. The before and after sample WAVs contain four seconds each of startup, idle, exterior idle, runway, exterior climb, cockpit and cabin at game gain with half-second gaps.
### Flight phases and tyres

The latest exterior and cockpit cuts use the public-domain DVIDS sources linked above. Run-up uses 554984 at 275-289 s, takeoff uses 311520 at 28-41 s, the cruise bed (`climb`) uses 965328 at 267-277.6 s and approach uses 475934 at 152-162 s. Runway roll mixes 475934 at 171-181 s with filtered asphalt from the [A-10 sources](../../src/main/resources/assets/jeg/sounds/vehicle/a10/CREDITS.md). Loop overlaps range from 0.5 to 0.75 seconds.

The tyre cue trims, filters and relevels the first 1.35 s of the A-10 touchdown1 mix. Its source credits include [Tires.wav by oldestmillennial](https://freesound.org/people/oldestmillennial/sounds/538213/) under [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/), plus CC0 [Chrysler LHS tire squeal 01 by audible-edge](https://freesound.org/people/audible-edge/sounds/71736/), [Landing Gear by 77Pacer](https://freesound.org/people/77Pacer/sounds/425273/) and [Car rolling on asphalt by orlandorizo](https://freesound.org/people/orlandorizo/sounds/591079/). The asphalt recording also supplies the A-10 runway_roll layer used here.

### Distributable departure, flight, landing and crew radio revision

The public release set replaces the unverified AN-22 phase loops and private radio chatter MP3 clips with cleared U.S. military public-domain DVIDS cuts, built reproducibly via `python -I design/ac130/audio.py build/ac130-sound-sources/dvids phases crew` and validated by `python -I design/ac130/review-performance/audio/check.py` (see [in-JAR CREDITS.md](../../src/main/resources/assets/jeg/sounds/vehicle/ac130/CREDITS.md)):

| Event | Cleared public-domain source (VIRIN) | Excerpt | Output length |
| --- | --- | --- | --- |
| `runup`, `runup_cockpit` | [DVIDS 554984](https://www.dvidshub.net/video/554984/c-130-engine-check), SMSgt Jeremy Farson (`170929-Z-CN322-0001`) | 256.0–269.0 s (1.5 s crossfade) | 11.50 s |
| `takeoff`, `takeoff_cockpit` | [DVIDS 703753](https://www.dvidshub.net/video/703753), Tech. Sgt. Michael Mason (`190804-F-YO514-2007`) | 255.0–267.0 s (1.5 s crossfade) | 10.50 s |
| `climb`, `climb_cockpit` | [DVIDS 892717](https://www.dvidshub.net/video/892717), MAFFS C-130H (`230804-F-ZJ473-1001`) | 590.0–599.0 s (1.0 s crossfade) | 8.00 s |
| `descent`, `descent_cockpit` | [DVIDS 475934](https://www.dvidshub.net/video/475934), C-130 landing and taxi (`160722-F-DO473-002`) | 151.0–157.0 s (1.0 s crossfade) | 5.00 s |
| `crew/radio_1..6` | [DVIDS 318375](https://www.dvidshub.net/video/318375) (`131130-F-JB022-002`) & [DVIDS 401260](https://www.dvidshub.net/video/401260) (`150428-F-AY943-001`) | Denoised, non-identifying speech-texture grains (125.2–128.8 s, 224.5–235.0 s, 347.2–352.7 s; 120.0–133.0 s), 320–2850 Hz | 1.09–4.55 s |

Cold start (`engine_start*`) also layers project excerpts from `vehicle/ah6/startup.ogg` ([Paul368, Freesound 410604](https://freesound.org/people/Paul368/sounds/410604/), CC BY 4.0) and `vehicle/a10/engine_start.ogg` ([SoundFX.studio, Freesound 456267](https://freesound.org/people/SoundFX.studio/sounds/456267/), CC BY-NC 4.0, non-commercial use matching the A-10 sound set) with [DVIDS 842045](https://www.dvidshub.net/video/842045) (63.5–74.5 s, public domain). Flap actuators (`flaps*`) derive from `vehicle/ch47/ramp_hydraulic.ogg` (3.6–8.4 s, CC0 Freesound [156360](https://freesound.org/people/granconill/sounds/156360/) and [784981](https://freesound.org/people/SoundsofTheMachine/sounds/784981/)).

The `tyre` and `tyre_cockpit` cues supersede the `touchdown1` edits above. Both use 0.000–0.880 s of the project's `vehicle/a10/touchdown2.ogg` (48 kHz mono, credited above under CC BY 3.0 `oldestmillennial` 538213 and CC0 71736/425273/591079), preserved in `audio.py` via `tyre_screech()`.

*(Local private evaluation note: the superseded unverified 14 files are archived outside git/JAR in `build/ac130-release-qa/private-originals/` with SHA-256 manifest for local A/B comparison only and must never be shipped in public builds.)*

## Guns

The current firing mix supersedes the earlier gun cuts above. The Superb Warfare development team supplied the underlying Bofors and M102 recordings under [permission](../superbwarfare-port/PERMISSION.md). The 20 mm uses a resampled Bofors transient and synthesized rotary layers. The 40 mm and 105 mm add synthesized mechanical and resonance layers to their respective recordings. See the [source list and mix recipe](guns/SOUND-SOURCES-GUNS.md).

Freesound originals under CC0, as recorded in the local download report

- qubodup [163119](https://freesound.org/people/qubodup/sounds/163119/) supplies the 20 mm burst, attack and release.
- GryffDavid [318964](https://freesound.org/people/GryffDavid/sounds/318964/) supplies the 40 and 105 mm cabin casing impacts.
- qubodup [182822](https://freesound.org/people/qubodup/sounds/182822/) and [239137](https://freesound.org/people/qubodup/sounds/239137/) supply the 105 mm distant and far echo layers.

### Taxi and braking

The [taxi cuts](TAXI-SOUND-SOURCES.md) use [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) originals from Freesound. kyles recorded the [Dash-8 taxi and stop](https://freesound.org/people/kyles/sounds/637148/) and [flight deck](https://freesound.org/people/kyles/sounds/450148/). orlandorizo recorded [Car rolling on asphalt](https://freesound.org/people/orlandorizo/sounds/591079/). WavJunction.com recorded [Car Brakes](https://freesound.org/people/WavJunction.com/sounds/456764/). Both taxi loops add quiet generated prop and compressor tones. Edits include trimming, layering, speed changes, filtering, crossfades, limiting and Vorbis encoding.
