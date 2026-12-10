# 4x4 pickup sound assets

Prepared by `design/pickup/prepare_audio.py` (pass 2, 2026-12-03) from public HQ previews of real recordings on
Freesound; the script checks each source page carries the CC0 1.0 licence before using it. Author links are kept as a
courtesy.

| Asset | Recording | Author / source | Adaptation |
| --- | --- | --- | --- |
| engine_start, engine_start_cab | Cold start of old diesel car | [Mullumbimby, 622829](https://freesound.org/people/Mullumbimby/sounds/622829/) | The starter and the catch (2.6-5.9 s); the cab version muffled |
| engine_idle, engine_cab_idle | Cold start of old diesel car | [Mullumbimby, 622829](https://freesound.org/people/Mullumbimby/sounds/622829/) | Steady diesel idle (8-20 s) as a 16 s loop; muffled for the cab |
| engine_stop, engine_stop_cab | truck pickup idle smoky and drive off far, then pass by | [kyles, 450222](https://freesound.org/people/kyles/sounds/450222/) | Preserved rundown from the existing pickup stop clips |
| engine_load, engine_distant | Cold start of old diesel car; Interior_Truck-manual_Some_traffic_Noise.wav | [Mullumbimby, 622829](https://freesound.org/people/Mullumbimby/sounds/622829/), [roisin.gleeson, 699130](https://freesound.org/people/roisin.gleeson/sounds/699130/) | The diesel's idle (8-20 s) sped up 1.25 over the driving take's 40-450 Hz (36-50 s) as a 16 s exterior loop; the distant rumble low-passed with a ground echo |
| engine_cab | Interior_Truck-manual_Some_traffic_Noise.wav | [roisin.gleeson, 699130](https://freesound.org/people/roisin.gleeson/sounds/699130/) | Same 36-50 s driving take as the exterior, low-passed at 950 Hz and levelled for an enclosed cab as a 16 s loop |
| door_open, door_close | truck pickup door open close real nice slam.flac | [kyles, 450225](https://freesound.org/people/kyles/sounds/450225/) | A pickup's own door: the latch and swing open (3.9 s), the slam (11.9 s) |
| ../movement/skid | Chrysler LHS tire squeal 02; Nissan Maxima handbrake turn | [audible-edge, 71737](https://freesound.org/people/audible-edge/sounds/71737/), [audible-edge, 71741](https://freesound.org/people/audible-edge/sounds/71741/) | Tyres sliding on tarmac (4.0-7.0 s and 5.2-6.8 s) as a 4 s loop |
| ../movement/skid_loose | truck pickup break medium gravel nice and idle; auto car or van stop brake skid gravel short | [kyles, 450822](https://freesound.org/people/kyles/sounds/450822/), [kyles, 637161](https://freesound.org/people/kyles/sounds/637161/) | Tyres scrubbing over gravel (1.0-3.6 s and the whole skid) as a 3 s loop |

All levelled by what is heard (`design/ground-vehicles/presence.py`): high-passed under the speakers' range, the body
lifted, RMS rather than peak. No asset carries a human voice (syllabic modulation in
`design/pickup/audio-validation.json`). Tyres rolling are the shared gravel recording (`../tyres/CREDITS.md`).

License: [CC0 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/).
