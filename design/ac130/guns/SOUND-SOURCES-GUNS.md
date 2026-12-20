# AC-130 firing audio

The current mix replaces the earlier DVIDS grain sets. The SBW recordings are by the Superb Warfare development team, used under [their permission](../../superbwarfare-port/PERMISSION.md). The original Ogg extracts live under `build/ac130-sound-sources/sbw/sounds/vehicle/ac_130h/`. The CC0 originals listed below are in `build/ac130-sound-sources/freesound-originals/`.

| Mix | Original files | Added layers |
|---|---|---|
| 20 mm | bofos_fire_3p.ogg | A resampled transient repeated with timing jitter, motor sweep, ripple, cabin feed chatter and delayed reflections. The main loop blends the original burst with synthesized layers. |
| 40 mm | bofos_fire_1p_1.ogg, bofos_fire_1p_2.ogg, bofos_fire_1p_3.ogg, bofos_fire_3p.ogg, bofos_fire_far.ogg | Pitched low transient, metallic feed and deck impacts, ground reflections |
| 105 mm | m102_fire_1p.ogg, m102_fire_3p.ogg | Low sweep, airframe resonance, return hiss, brass impacts and filtered, staggered echoes |

Remaining layers are generated from oscillators and seeded noise in [mix_reports.py](sound/mix_reports.py). Run it from the project root with NumPy, SciPy and SoundFile, then run [audit_reports.py](sound/audit_reports.py) with the local Silero ONNX QA dependencies. The [decoded audit](../review-gun-sound/audit.md) reports peak, RMS, minimum sliding window level, speech probability and loop edge difference. Only sustained loops have a wrap measurement.

The 40 mm master adds attack gain and reinforces 72–220 Hz. Its distant takes roll off above 300 Hz. The final cabin 20 mm loop uses circular band levelling to keep the repeated burst consistent. The 105 mm uses the original SBW transient, a separately slowed SBW body, a short descending pressure tone and a quieter contribution from the base mix for the return and echoes.

To reproduce the revisions, generate the full base mix in a scratch tree with the local sources. From the project root, run [master_heavy_reports.py](../review-gun-sound/master_heavy_reports.py) with the base gun directory and a separate copy of it as output. That copy now contains the previous heavy mix. Copy it to a new output directory, then run [rebuild_reports.py](../review-gun-sound/rebuild_reports.py) with the base directory and the new output directory. Only the cabin 20 mm loop and nine 105 mm takes change in this last step. Check the shipping assets with [check_reports.py](../review-gun-sound/check_reports.py) passing the previous heavy mix directory, then run the decoded audit.

Freesound originals under CC0, as recorded in the local download report

- qubodup [163119](https://freesound.org/people/qubodup/sounds/163119/) supplies the 20 mm burst, attack and release.
- GryffDavid [318964](https://freesound.org/people/GryffDavid/sounds/318964/) supplies the 40 and 105 mm cabin casing impacts.
- qubodup [182822](https://freesound.org/people/qubodup/sounds/182822/) and [239137](https://freesound.org/people/qubodup/sounds/239137/) supply the 105 mm distant and far echo layers.
