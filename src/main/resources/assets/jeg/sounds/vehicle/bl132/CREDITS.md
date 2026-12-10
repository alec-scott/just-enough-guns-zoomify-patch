# BL-132 sounds

By the Superb Warfare development team, used with their permission
(`design/superbwarfare-port/PERMISSION.md`).

| File | Source |
| --- | --- |
| `fire_1.ogg` .. `fire_3.ogg` | `vehicle/mk42/fire.ogg` (SBW `mk_42/mk_42_fire_3p`), made heavier |
| `fire_interior_1.ogg` .. `fire_interior_3.ogg` | `vehicle/mk42/fire_interior.ogg` (SBW `mk_42/mk_42_fire_1p_1`), made heavier |
| `fire_distant.ogg` | `vehicle/mk42/fire_distant.ogg` (SBW `mk_42/mk_42_far`), made heavier |
| `load_1.ogg` .. `load_3.ogg` | `bl_132/bl_132_reload_01` .. `03`, imported by `design/bl132/refit.py` |

The firing reports (2026-12-09, `design/bl132/prepare_audio.py`): the Mk42's own reports slowed 8-14 % (a bigger gun,
lower and longer), given 90-250 Hz body, high-passed under 32 Hz, with the low ring easing down between the four
rounds of a salvo, and levelled so a full salvo peaks under -1 dBFS.

`load_1.ogg` .. `load_3.ogg` (2026-11-19, `design/mk42/prepare_reload_audio.py`): the crew loading by hand: two big cases on the deck ("Heavy Metal Thud on Ground" by 7of9Designs, https://freesound.org/people/7of9Designs/sounds/640204/, CC0 1.0, under "Brass bullet shell casing drop onto concrete" by GrayJoy, https://freesound.org/people/GrayJoy/sounds/210102/, CC0 1.0, lowered) and two heavy rams ("SFX Metal Shed Door - Hits, Clangs, Rattle" by EpicWizard, https://freesound.org/people/EpicWizard/sounds/264889/, CC0 1.0, lowered), over the SBW BL-132 reload above.
