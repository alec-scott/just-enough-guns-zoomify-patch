# 4x4 pickup sound assets

Prepared by `design/pickup/prepare_audio.py` (pass 2, 2026-12-03) from public HQ previews of real recordings on
Freesound; the script checks each source page carries the CC0 1.0 licence before using it. Author links are kept as a
courtesy.

| Asset | Recording | Author / source | Adaptation |
| --- | --- | --- | --- |
| engine_start, engine_start_cab | Cold start of old diesel car | [Mullumbimby, 622829](https://freesound.org/people/Mullumbimby/sounds/622829/) | The starter and the catch (2.6-8.6 s); the cab version muffled |
| engine_idle, engine_cab_idle, engine_stop, engine_stop_cab | truck pickup idle smoky and drive off far, then pass by | [kyles, 450222](https://freesound.org/people/kyles/sounds/450222/) | A real pickup's idle (24-36 s) as a 16 s loop that varies; muffled for the cab; the stop is the idle running down |
| engine_load, engine_distant | 4WD Engine & Rev.wav | [Alex_hears_things, 379914](https://freesound.org/people/Alex_hears_things/sounds/379914/) | The engine held at revs (48.5-66.5 s) as a 16 s loop; the distant rumble low-passed with a ground echo |
| engine_cab | Driving pickup truck - ambience inside.aif | [logancircle2, 503181](https://freesound.org/people/logancircle2/sounds/503181/) | Inside a real pickup pulling away (100-108 s) as an 18 s loop |
| door_open, door_close | truck pickup door open close real nice slam.flac | [kyles, 450225](https://freesound.org/people/kyles/sounds/450225/) | A pickup's own door: the latch and swing open (3.9 s), the slam (11.9 s) |
| ../movement/skid | Chrysler LHS tire squeal 02; Nissan Maxima handbrake turn | [audible-edge, 71737](https://freesound.org/people/audible-edge/sounds/71737/), [audible-edge, 71741](https://freesound.org/people/audible-edge/sounds/71741/) | Tyres sliding on tarmac (4.0-7.0 s and 5.2-6.8 s) as a 4 s loop |
| ../movement/skid_loose | truck pickup break medium gravel nice and idle; auto car or van stop brake skid gravel short | [kyles, 450822](https://freesound.org/people/kyles/sounds/450822/), [kyles, 637161](https://freesound.org/people/kyles/sounds/637161/) | Tyres scrubbing over gravel (1.0-3.6 s and the whole skid) as a 3 s loop |

All levelled by what is heard (`design/ground-vehicles/presence.py`): high-passed under the speakers' range, the body
lifted, RMS rather than peak. No asset carries a human voice (syllabic modulation in
`design/pickup/audio-validation.json`). Tyres rolling are the shared gravel recording (`../tyres/CREDITS.md`).

License: [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/).
