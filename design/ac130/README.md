# AC-130H airframe

To board, walk up to either side of the nose and right-click the cockpit windows or the panel just below them. Clicking the middle of the aircraft no longer boards you.

There are **two seats**. Seat 0 is the pilot. Seat 1 is the gunner station and has no flight controls. Use the vehicle seat-change binding to transfer to a free seat and F5 to change perspective.

In the optional **AC130Airframe** test world the fueled aircraft starts on a 48 x 416 block runway. Boarding leaves the engines off. Tap Forward in the pilot seat to start them. They take about six seconds to reach idle and keep running when you release Forward on the ground. Hold Forward to increase throttle, let speed build and pitch up gently. Watch the HUD for speed, altitude, gear and engine state. Flaps are automatic. Allow room beyond the runway for rollout.

For the cosmetic airshow, switch to the rear view with F5 and run `/jegairshow` from the pilot seat. Wait six seconds between bursts.

For a scenic circle, fly at least 36 m/s in open sky, turn cruise off, release the controls and tap Jump (Space by default) over the desired centre. Allow extra room for the entry turn. The aircraft aims for a 260-block radius at 52 m/s and cannot avoid obstacles. The circle cancels below 34 m/s. Tap Jump again, steer, brake or change throttle to cancel manually. Switching to the gunner seat keeps the circle active.

The circle also ends if the pilot leaves, another pilot takes over, power fails or the aircraft exceeds the attitude limits. Outside the circle, changing seats in flight can leave the aircraft climbing or descending on its existing trim. Allow ample clearance before transferring.

See [verification, limitations and replay instructions](IMPLEMENTATION_STATUS.md), [asset credits](CREDITS.md) and [model permission](../superbwarfare-port/PERMISSION.md). The packaged assets under `src/main/resources` are the runtime inputs. The following authoring steps overwrite assets, so use an isolated working copy and compare outputs before adopting them.

## Airframe authoring

From the project root, regenerate the refit, collision, paint mask and render assets in this order.

```powershell
python -I design/superbwarfare-port/fetch_sbw.py design/ac130/sbw-source ac_130h --pin 2026-11
python design/ac130/refit.py
python design/ac130/fit_airframe.py
python design/ac130/lods.py
python design/ac130/make_cockpit.py
```

## Regenerate airframe audio

Place the [credited masters](CREDITS.md#airframe-sound-revision-441-khz) in sibling directories under `build/ac130-sound-sources/`.

- `dvids/` requires public-domain MP4s named `<video-id>.mp4` for 311520, 421071, 421415, 475934, 554984, 842045, 886761 and 965328.
- `freesound-originals/` requires the original 48 kHz stereo CC0 flyby recording matching `239918__*.wav`.

From the project root, run `python -I design/ac130/audio.py` to rebuild and check the 44.1 kHz mono Vorbis clips. [The script](audio.py) requires NumPy, SciPy, SoundFile and FFmpeg at `%APPDATA%\Syncios YouTube Video Downloader\bin\win32\ffmpeg.exe`.

The optional first argument selects the DVIDS directory. Keep `freesound-originals/` beside it. Further arguments select cut names, including their automatic cockpit variants. For example, `python -I design/ac130/audio.py build/ac130-sound-sources/dvids engine_start stall_warning` rebuilds the start pair and synthesized horn.
