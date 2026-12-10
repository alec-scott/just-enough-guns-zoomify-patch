# LAV-25 sound assets

Prepared by `design/lav25/prepare_audio.py` from public HQ previews of real recordings on Freesound; the script checks
each source page carries the CC0 1.0 licence before using it. Author links are kept as a courtesy. No CC0 recording of
the real 6V53T (a two-stroke Detroit Diesel) exists; the engine is a real heavy truck diesel, chosen not to be the
LAV-150's or the BMP-2's.

| Asset | Recording | Author / source | Adaptation |
| --- | --- | --- | --- |
| engine_start, engine_start_cab | FORD LTL 9000_engine start and idle.wav | [YellowJacketStudios, 435656](https://freesound.org/people/YellowJacketStudios/sounds/435656/) | The starter and the catch (0-6 s, the catch at 2.0 s); the cab version muffled |
| engine_idle, engine_cab_idle, engine_stop, engine_stop_cab | the same take (36-54 s) | as above | The idle as a 16 s loop that varies; muffled for the cab; the stop is that idle running down |
| engine_load, engine_distant | truck big diesel engine work up a hill sustained rev and pass by2.flac; dump truck pass close heavy mid frequency diesel engine doppler.flac | [kyles, 637914](https://freesound.org/people/kyles/sounds/637914/), [kyles, 637503](https://freesound.org/people/kyles/sounds/637503/) | The hill climb at sustained revs with the dump truck's mid-high whine (the blower's note) quietly over it, a 16 s loop; the distant rumble low-passed with a ground echo |
| engine_cab | Humvee - Truck Driving Inside Convoy Assault Ops | [qubodup, 160357](https://freesound.org/people/qubodup/sounds/160357/) | A real armoured vehicle's cab (90-114 s, the stretch least like speech) as an 18 s loop |
| gun/25mm, gun/25mm_he | Excalibur Howitzer Shot; GUNArtl_69thFieldArtilleryGun01_InMotionAudio_FREESampleSunday.wav; SBW 30 mm autocannon (`vehicle/gun/30mm/fire.ogg`, by permission) | [qubodup, 175430](https://freesound.org/people/qubodup/sounds/175430/), [InMotionAudio, 702245](https://freesound.org/people/InMotionAudio/sounds/702245/), SBW `PERMISSION.md` | Layered heavy autocannon reports with warm 50-220 Hz punch and clip-free 200 RPM burst decay: `25mm` (AP) pitched tighter for high-velocity crack; `25mm_he` (HE-I) pitched deeper with heavier blast body; full-band armored-turret interior (no low-pass) and diffuse distant rolls |
| gun/m240 | CH-47 side-gun / sentry report (`vehicle/gun/door_gun/*`) | see `../gun/door_gun/CREDITS.md` | Routed in `sounds.json` directly to the exact sentry / CH-47 side-gun firing audio (`jeg:vehicle/gun/door_gun/*`) |

No asset carries a human voice (syllabic modulation in `design/lav25/audio-validation.json`). Tyres are the shared
gravel recording (`../tyres/CREDITS.md`); turret traverse and elevation are the shared `../movement/` loops.

License: [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/).
