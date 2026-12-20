# Taxi audio

Only taxi and taxi_cockpit add generated layers, four detuned prop fundamentals at 18% of bed RMS and compressor tones at 4.5% outside and 2.5% inside. Both tread clips are entirely recorded asphalt. Both brakes use real squeal slowed 2.8 times over low tyre rumble. The 591079 raw VAD maximum covers the full 13 s used including the short brake layer.

All six clips use [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) Freesound originals. Times are seconds from the beginning of each original.

| Clip | Recording | Cut | Raw channel VAD max |
|---|---|---:|---:|
| taxi | kyles [637148](https://freesound.org/people/kyles/sounds/637148/) Dash-8 taxi and stop | 16-27 | 0.1559 |
| taxi_cockpit | kyles [450148](https://freesound.org/people/kyles/sounds/450148/) Dash-8 cockpit + 637148 | 32-45 + 16-27 | 0.3903 / 0.1559 |
| tread | orlandorizo [591079](https://freesound.org/people/orlandorizo/sounds/591079/) Car rolling on asphalt | 1-14 | 0.1416 |
| tread_cockpit | orlandorizo 591079 | 1-14 | 0.1416 |
| brake | WavJunction.com [456764](https://freesound.org/people/WavJunction.com/sounds/456764/) Car brakes + 591079 | 2.32-2.52 + 1-1.56 | 0.0480 / 0.1416 |
| brake_cockpit | WavJunction.com 456764 + 591079 | 2.32-2.52 + 1-1.56 | 0.0480 / 0.1416 |

Exterior layers two time-offset copies of a twin turboprop at 1/1.20 and 1/1.21 speed for prop beat. The cockpit mixes the native flight deck recording with the exterior at 38% relative RMS. Equal-power overlaps last 1.2 s outside and 1 s for the other loops. Brake stretches a recorded squeak to 0.56 s with a tapered envelope. Cockpit tread and brake have lower filter cutoffs. All cuts use band filtering, soft limiting and mono Vorbis encoding.

## Needs Freesound login

Original downloads completed for 637148, 456764 and 591079. 450148 was already available. Run python -B design/ac130/review-taxi/clips.py with originals under build/ac130-sound-sources/freesound-originals and the local Silero model in build/ac130-audio-qa/deps.
