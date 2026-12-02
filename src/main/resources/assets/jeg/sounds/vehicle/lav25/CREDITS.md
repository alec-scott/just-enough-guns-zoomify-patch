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
| gun/25mm | Autocannon Three Shot Burst (a real LAV-25's M242) | [qubodup, 854186](https://freesound.org/people/qubodup/sounds/854186/) | One shot cut from the burst with a short ring; the interior take keeps the thump; the distant take is low-passed (900 Hz) with a ground echo |
| gun/m240 | Machine Gun 6 Shot Burst; Distant Machine Gun Firing (real M240s) | [qubodup, 854346](https://freesound.org/people/qubodup/sounds/854346/), [qubodup, 854635](https://freesound.org/people/qubodup/sounds/854635/) | One shot cut from the burst; the distant take from the real distant recording |

No asset carries a human voice (syllabic modulation in `design/lav25/audio-validation.json`). Tyres are the shared
gravel recording (`../tyres/CREDITS.md`); turret traverse and elevation are the shared `../movement/` loops.

License: [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/).
