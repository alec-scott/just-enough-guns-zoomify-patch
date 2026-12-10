# Sentry gun report

`vehicle.gun.sentry.{fire,fire_distant,fire_interior}` in `sounds.json` currently routes to the CH-47 side-gun report
assets (`vehicle/gun/door_gun/{fire,fire_distant,fire_interior}.ogg`; see `../door_gun/CREDITS.md`).

Archived Negev/M2 HB sentry files in this directory:
From "IWI Negev NG-7" by areniporgen, https://freesound.org/people/areniporgen/sounds/725798/ (CC0 1.0), a 7.62x51
machine gun in full auto recorded close outdoors: the burst's last round with its ring-out
(`design/sentry/prepare_audio.py`).

| File | Processing |
| --- | --- |
| `fire.ogg` | band 40 Hz to 16 kHz, its 60-250 Hz body raised 7 dB; 2026-11-19: laid over SBW's M2 HB report (`gun/m_2_hb/m_2_hb_fire_3p.ogg`, by permission, `design/superbwarfare-port/PERMISSION.md`) with a low thump under it and the bolt's clack, soft-clipped harder, levelled louder |
| `fire_distant.ogg` | low-passed (900 Hz), softened attack, ground-echo tail |
| `fire_interior.ogg` | band 120 Hz to 5 kHz, quieter (the operator at the camera) |
