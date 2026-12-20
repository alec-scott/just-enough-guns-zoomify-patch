# AC-130H sound source catalogue

Original research for the AC-130H sound pack (task `01a263eb`, 2026-12-12). The candidate lists below describe the research stage.

## Implemented cold start (2026-12-13)

Both `engine_start` variants use the local public-domain C-130H recording DVIDS 842045 (170908-F-DO473-807), 63.5–74.5 s. The AH-6 starter supplies a short catch from 0.21 s into `ah6/startup.ogg`. The opening of `a10/engine_start.ogg` supplies the filtered crank. The rising whine, ignition and four accelerating prop layers come from the C-130H. Their entrances at 1.85, 2.49, 3.09 and 3.62 s compress the sequence into the 120-tick idle ramp. The cockpit mix reduces high frequencies and brings the starter forward.

From the repo root, run `python -I design/ac130/audio.py build/ac130-sound-sources/dvids engine_start` for both views. Full regeneration uses the same recipe. Run `python -I design/ac130/review-sound/cold-start/check.py` to rebuild listening WAVs and print mix measurements. Keep the original OGGs in `before/` as the comparison baseline. Each AB file plays the old mix first and the new one at 15 s.

## Implemented flap actuator (2026-12-13)

Both flap loops use 3.6–8.4 s of the project's `ch47/ramp_hydraulic.ogg`. The motor band (185–315 Hz) carries the gear texture (490–1280 Hz at 0.68 relative gain). A 400 ms equal-power overlap gives a 4.4 s continuous loop. The cockpit low-pass rolls off earlier. Neither the ramp beep nor its stop cue is mixed in.

Run `python -I design/ac130/audio.py build/ac130-sound-sources/dvids flaps` from the repo root, then `python -I design/ac130/review-sound/flaps/check.py`. The AB previews play the original first and the revision at 6.4 s, with identical playback gain.

## Implemented distributable flight-phase loops and crew radio texture (2026-12-14)

Public distribution replaces the 8 unverified AN-22 phase loops and 6 private War Room MP3 crew clips with cleared U.S. military public-domain DVIDS recordings (48 kHz mono Vorbis for the 8 phase loops with rotated equal-power crossfades; 44.1 kHz mono Vorbis for the 6 crew radio texture clips):

- `runup`, `runup_cockpit`: DVIDS `554984` (`170929-Z-CN322-0001`), 256.0–269.0 s (1.5 s overlap -> 11.50 s loop, -16 / -18 dBFS).
- `takeoff`, `takeoff_cockpit`: DVIDS `703753` (`190804-F-YO514-2007`), 255.0–267.0 s (1.5 s overlap -> 10.50 s loop, -14 / -16 dBFS).
- `climb`, `climb_cockpit`: DVIDS `892717` (`230804-F-ZJ473-1001`), 590.0–599.0 s (1.0 s overlap -> 8.00 s loop, -16 / -18 dBFS).
- `descent`, `descent_cockpit`: DVIDS `475934` (`160722-F-DO473-002`), 151.0–157.0 s (1.0 s overlap -> 5.00 s loop, -15 / -17 dBFS).
- `crew/radio_1..6`: STFT-denoised, staggered non-identifying human speech-texture grains from DVIDS `318375` (`131130-F-JB022-002`, 125.2–128.8 s, 224.5–235.0 s, 347.2–352.7 s) and DVIDS `401260` (`150428-F-AY943-001`, 120.0–133.0 s), band-limited 320–2850 Hz (`~ -20.4 dBFS` RMS, `<= -9.7 dBTP`). Freesound `183990` is excluded from public builds because its uploader description identifies the speech layer as cut from an unspecified AC-130 recording without verifiable primary-source provenance.

Rebuild only these 14 release clips via `python -I design/ac130/audio.py build/ac130-sound-sources/dvids phases crew` and validate all 92 AC-130 audio assets via `python -I design/ac130/review-performance/audio/check.py`.

## How to read this

- **Not auditioned.** I cannot listen. Every time range comes from a script (`level`, speech-likeness at 3–7 Hz syllable rate as in `design/chinook/prepare_audio.py`, centroid, share below 60 Hz) plus a look at each spectrogram. Treat all ranges as leads to confirm by ear. "Speech-like" is a heuristic and also fires on rhythmic drone, so a flag means "check", not "there is talking". The absence of a flag is not proof there is none: **radio chatter, music and wind were not separately detected**, only the speech and sub-60 Hz share.
- **Ranges marked `~`** were read off a spectrogram by eye (±5 s). Ranges without `~` are script output: at least 10 s, level within ±3 dB of the range median, speech-likeness below 0.28.
- Spectrograms and per-second tables are in `%TEMP%\snd\an\<id>.png/.json` (not in the repo). Rerun with the scripts listed at the end.
- Downloaded candidates are in `build/ac130-sound-sources/` (`dvids/<id>.mp4` and `freesound/<id>-hq.mp3`, git-ignored). Nothing there was executed.

### Engine match matters

The AC-130H, C-130H, EC-130H and C-130E use Allison T56 turboprops. The C-130J (AE2100, six-blade Dowty props) and the Dash-8 (PW100) do not, and the "eight-bladed C-130H3" has the NP2000 props. Each candidate below is labelled. Rank 1 is always a T56 airframe when one exists.

### Tool notes

No `yt-dlp` or `ffprobe` on this machine. DVIDS pages expose a direct `mp4` link, so I used plain HTTP downloads. I decoded with an old `ffmpeg.exe` found in the Syncios downloader folder (reads AAC, MP3, FLAC). Freesound only serves a 128 kbps MP3 preview without a login; **the CC0 originals (WAV/FLAC) need a free Freesound account to download**. All sample-rate and channel facts below are the originals'; the spectral analysis used the previews.

## Licence evidence

| Source family | Evidence | Strength |
| --- | --- | --- |
| DVIDS video | Each page shows a `PUBLIC DOMAIN` banner plus "must comply with the restrictions shown on https://www.dvidshub.net/about/copyright" (checked on all pages in the table, 2026-12-12). Works of the US federal government (17 U.S.C. 105). No credit line is required, but DVIDS asks for one; the restriction concerns endorsement and imagery of identifiable people. | Good |
| Freesound | Each page states "Creative Commons 0" with `creativecommons.org/publicdomain/zero/1.0/` (checked per page). | Good, but uploader is the claimed rights holder |

DVIDS originals are all AAC, 48 kHz, stereo (one lossy generation). The DVIDS public-domain notice covers the video, which includes the audio track.

## Source table

All DVIDS: `https://www.dvidshub.net/video/<id>`. All AAC 48 kHz stereo.

| ID | Title | Aircraft | Length | Date | VIRIN |
| --- | --- | --- | --- | --- | --- |
| 421415 | EC-130H, 41st ECS, starting engines and taxiing | **EC-130H (T56, 4-blade)** | 5:54 | 2015-08-19 | 150819-F-PV522-002 |
| 135685 | C-130 Engine Start | C-130 (E/H), Bagram | 3:58 | 2012-01-23 | 120117-F-ZN655-001 |
| 554984 | C-130 Engine Check | **C-130H** | 8:11 | 2017-09-29 | 170929-Z-CN322-0001 |
| 768372 | The C-130H Hercules H-Model B-Roll | **C-130H** | 2:08 | 2020-10-03 | 201003-F-WH822-1002 |
| 842045 | B-Roll Stringer, 14 clips: flight line, taxi, start-up, take-off | C-130H (Pittsburgh) | 10:09 | 2017-09-08 | 170908-F-DO473-807 |
| 892717 | MAFFS C-130H starts engines, taxis, departs | **C-130H** | 10:38 | 2023-08-03 | 230804-F-ZJ473-1001 |
| 886761 | Airman for a Day: high-speed taxi from the flight deck | **C-130H** | 1:43 | 2023-05-23 | 230523-F-KJ690-2023 |
| 311520 | AC-130H Heritage Documentation: take-off | **AC-130H** | 2:05 | 2013-11-29 | 131129-F-JB022-001 |
| 318375 | AC-130H Heritage Documentation: range firing | **AC-130H** | 5:55 | 2013-11-30 | 131130-F-JB022-002 |
| 400614 | Aircraft taxi and takeoffs, Emerald Warrior 2015 | AC-130H, C-130H and C-130J mixed | 10:28 | 2015-04-23 | 150423-F-LF925-001 |
| 586139 | AC-130 taxi 1 | AC-130 (type not stated) | 1:08 | 2018-02-23 | 180223-F-HF520-005 |
| 401260 | Preparation of an AC-130 take-off | AC-130U | 2:33 | 2015-04-28 | 150428-F-AY943-001 |
| 703753 | C-130 taxi, take-off, in flight B-roll | C-130 (type not stated) | 7:34 | 2019-08-04 | 190804-F-YO514-2007 |
| 703751 | C-130 night-vision flight and landing | C-130 (type not stated) | 1:39 | 2019-08-04 | 190804-F-YO514-2005 |
| 703752 | C-130 pre-flight B-roll | C-130 (type not stated) | 2:08 | 2019-08-04 | 190804-F-YO514-2006 |
| 703744 | C-130 night ops cargo and passenger loading | C-130 (type not stated) | 4:36 | 2019-08-04 | 190804-F-YO514-2002 |
| 781888 | C-130 engine running offload (ERO) | C-130 (type not stated) | 1:37 | 2020-10-16 | 201016-F-WV167-1003 |
| 475934 | C-130 landing, taxi, parking | C-130 (type not stated) | 3:59 | 2016-07-22 | 160722-F-DO473-002 |
| 619159 | C-130 landing at Ramstein | C-130 (type not stated) | 0:08 | 2018-08-14 | 180814-F-F3227-001 |
| 1008871 | C-130H A Final Ride | C-130H | 1:40 | 2026-05-18 | 260519-F-QZ836-2100 |
| 953975 | Training with eight-bladed C-130H3 | C-130H3 (NP2000 props) | 0:30 | 2025-02-28 | 250228-F-SP486-1242 |
| 808906 | Last C-130H mission, 130th AW | C-130H3 | 4:59 | 2021-08-03 | 210803-Z-QM802-003 |
| 461674 | C-130 retirement B-roll | C-130 | 6:16 | 2016-05-02 | 160502-Z-MN820-001 |
| 421071 | Swift Response 2015 Dyess loadmaster B-roll | C-130J (six-blade) | 11:35 | 2015-08-21 | 150823-F-YH963-002 |
| 761372 | Herk Nation Stampede: C-130J taxi and takeoff | C-130J | 3:33 | 2020-07-14 | 200714-F-AZ123-0001 |
| 781917 | Herk Nation Stampede: C-130J pre-flight | C-130J | 3:13 | 2020-07-14 | 200714-F-XY725-906 |
| 720742 | HC-130J take off | HC-130J | 2:17 | 2019-11-03 | 191103-F-FZ485-789 |
| 975425 | C-130 lands at Gatot Sobroto | C-130J | 1:21 | 2025-08-27 | 250828-F-HI767-5368 |
| 992668 | Operation Christmas Drop 2025 take-off and landing | C-130 (type not stated) | 0:46 | 2025-12-11 | 251212-F-VO394-1001 |

**Added 2026-12-12 (task 01a26552):** DVIDS 965328 "C-130H Air Force Reserve crew flies over Colorado Rocky Mountains" (14:02 video, 1,042 MB, 2025-06-03, VIRIN 250603-F-ZJ473-1002, public domain, AAC 48 kHz stereo, C-130H, 302d Airlift Wing). See "In-flight cruise (DVIDS 965328)" below. Still not fetched: 875552 AC-130J B-roll (175 MB), 972927 C-130J time-lapse (52 MB, J, time-lapse).

Freesound (CC0 licence checked on each page; originals' format from the page):

| ID | Title and author | Original | What it is |
| --- | --- | --- | --- |
| [239918](https://freesound.org/s/239918/) | C130TurboPropFlyBy, Sclolex | WAV 48 kHz 16-bit stereo, 41.2 s | C-130 flies overhead on the way to an airshow, Jones Beach NY |
| [330816](https://freesound.org/s/330816/) | Hercules C130, Sandermotions | WAV 48 kHz 16-bit stereo, 17.9 s | C-130 over at close range, Leeuwarden NL, Zoom H1 |
| [183990](https://freesound.org/s/183990/) | AC130 Internal Sound (speech + drone), UnderlinedDesigns | WAV 44.1 kHz 32-bit stereo, 5:23.7 | "Layered sounds ... drone of the propellers and real speech cut up from real ac130 session. included noise for realism": **a composite, not a raw recording** |
| [464893](https://freesound.org/s/464893/) | Lockheed Electra turboprop flyover, HootOwl | MP3 44.1 kHz stereo, 32.6 s | L-188 Electra, four Allison 501-D13 (civil T56 family), flyover |
| [450148](https://freesound.org/s/450148/) | Dash-8 interior cockpit: idle, take off, cruise, land, kyles | FLAC 48 kHz 24-bit stereo, 18:53 | Turboprop flight deck, whole flight (PW100 engines, not T56) |
| [637148](https://freesound.org/s/637148/) | Dash-8 taxi and stop, kyles | FLAC 48 kHz 24-bit mono, 39.7 s | Prop taxi exterior |
| [437848](https://freesound.org/s/437848/) | C-45 four-engine prop starts and away, craigsmith | WAV 48 kHz 24-bit mono, 2:45 | Vintage four-prop starts (inertia starters, piston radials): wrong engine, used only for sequence idea |
| [828952](https://freesound.org/s/828952/) | Airplane Turboprop (Outside Perspective) 2, Saladsounds | WAV 48 kHz 16-bit mono, 37.4 s | Spliced from other Freesound sounds, not a recording |
| [733735](https://freesound.org/s/733735/) | 400 Hz electrical mains hum (airplane APU), chungus43A | WAV 48 kHz 16-bit stereo, 5.5 s | Airliner 400 Hz bus hum |
| [704945](https://freesound.org/s/704945/) | Jet Engine Start Cart, C-V | WAV 48 kHz 16-bit stereo, 2:42 | J79 start cart firing up and shutting down (jet, not T56) |
| [763119](https://freesound.org/s/763119/) | landing gear, Ramstar757 | MP3 44.1 kHz stereo, 25.2 s | Airliner gear lowering for landing |
| [853742](https://freesound.org/s/853742/) | Airplane Cabin (near ground), jasonm911 | WAV 44.1 kHz 32-bit stereo, 2:00 | Jet cabin drone with flap sounds at the start, creaks, seatbelt chime |
| [412197](https://freesound.org/s/412197/) | Airplane warning, OutofPhaze | AIFF 48 kHz 16-bit stereo, 9.4 s | Computer voice "stall, stall / too low, terrain" on a Twin Otter: speech |
| Not downloaded | [784981](https://freesound.org/s/784981/) Motors_Hydraulic_Handycap_Ramp (13.5 s, 48 kHz); [346856](https://freesound.org/s/346856/) Lowering Ramp (11.1 s, 44.1 kHz) | | Ramp motor/hydraulic stand-ins, not aircraft |

## Ranked candidates per sound

"Level" is mean-window dBFS of the AAC (DVIDS clips are quietly mixed; normalise). "c" is spectral centroid, a low value means heavy low-frequency content.

### APU or ground power
1. **No C-130 APU or GTC found.** Gap.
2. Freesound 733735, whole clip (5.5 s): 400 Hz bus hum, clean, short, loopable; airliner not C-130. Pair with a small turbine whine layer.
3. Freesound 704945: start-cart J79 firing and shutting down; speech-like flags at 14–15 s and 114–115 s; a jet, use only for a ground-power whine.

### Engine start (each engine, prop unfeathering)
1. **DVIDS 421415 (EC-130H, same T56 and props), ~22–73 s.** Visible spool-up sweeps in the spectrogram at ~22–40 s and ~62–73 s with the harmonic stack rising from ~100 Hz and settling at ~73 s. Starts one or two engines at a time. Constant ~-12 dB level, no speech or low-frequency flag. Mono-ised stems per engine will need a manual cut at each sweep.
2. **DVIDS 842045 (C-130H, Pittsburgh), shots 04 and 06: left-engine start-up and wide engine start.** Spool sweeps near ~63–76 s, ~225–244 s and ~263–274 s (the shot list gives shot order but no timestamps; shot 03 "four C-130s on apron preparing for start-ups" and shot 07 "crew chiefs closing door after start-up" bracket them). Steady near-field low range 0–59 s (-34 dB, c545 Hz) may be pre-start ground power. Speech-like only at 591–609 s.
3. **DVIDS 135685, steady 33–69 s (-42.6 dB, c3.5 kHz)**, the range already used for the cockpit start clip that a speech scan flagged; only 232–233 s is flagged now, so check whether the flagged speech is under 32–45 s by ear before reusing.
4. DVIDS 892717 (C-130H MAFFS), first steady range 0–46 s (-21 dB, c1.0 kHz): start sequence before taxi per the title; `~` unverified.

### Ground idle
1. **DVIDS 421415, ~80–230 s** (steady -12.5 dB for 228 s, no speech/rumble flags): a 150 s clean idle on the right engine type, long enough to loop with crossfades.
2. DVIDS 554984 (C-130H), 360–375 s (-13.7 dB, c980 Hz): already used for `engine_idle` (367–384 s). Whole clip has no speech flags; the loudest stretches are most of it (mean -9 dB), so idle is probably in 20–110 s per the spectrogram (`~`).
3. DVIDS 135685, 114–124 s (-24.8 dB, c110 Hz) and 132–145 s (-33 dB, c148 Hz): low-centroid steady idle, short.
4. DVIDS 586139 (AC-130 taxi 1), 12–47 s and 55–68 s (-25 dB, c310–340 Hz): quiet, low centroid, AC-130 itself; likely taxi at idle thrust.

### Taxi
1. **DVIDS 886761 (C-130H, flight deck)**, 11–35 s and 38–59 s (-18 to -19 dB, c182 Hz): constant harmonic stack, interior-like very low centroid. Speech flags only at 8–10 s. Also usable as flight-deck taxi.
2. DVIDS 586139 (AC-130), as above, exterior taxi, AC-130 airframe.
3. DVIDS 703753 (C-130), 23–38 s, 72–85 s, 103–113 s, 147–158 s (-10 dB flat bed): the whole clip is a near-constant -9.9 dB harmonic bed with no speech or rumble flag, so it is probably one continuous track under cuts; check by ear for cut seams.
4. DVIDS 400614 Emerald Warrior (mixed types): AC-130H, C-130H and C-130J are all in it, so identify by tail number in the video before using; steady ranges include 133–186 s (-52.8 dB, very quiet distant taxi) and 229–268 s (-17.6 dB).

### Run-up (before takeoff)
1. **DVIDS 554984 (C-130H engine check), ~190–330 s**: spectrogram shows a harmonic stack climbing in two steps to a high plateau (~250–330 s) and a brief peak near 330 s (`~`). This is an operational-check run-up on a C-130H.
2. DVIDS 781888 (ERO), 33–48 s (-20 dB, c1.15 kHz) and 48–68 s (-18.7 dB, c960 Hz): engines running during offload; type not stated.
3. DVIDS 892717, 130–226 s (-20 to -17 dB, c2.1 kHz): high centroid, probably power-up before departure (`~`).

### Takeoff roll
1. **DVIDS 311520 (AC-130H, Afghanistan), 5–45 s (-28 dB, c1.46 kHz)**: the only AC-130H takeoff clip I found; no speech flags. Quiet, distance unclear.
2. DVIDS 703753, 242–252 s (-9.4 dB): near the clip's end, bed gets denser from ~265 s (`~`).
3. DVIDS 892717, 487–546 s (-17.2 dB, c1.27 kHz) then 581–638 s (-17 dB, c320 Hz): departure then climb on a C-130H (`~`).
4. DVIDS 761372 (C-130J), 48–103 s (-14 dB, c1.45 kHz): loud J takeoff; wrong props.

### Climb
1. DVIDS 892717, 581–638 s (-17.1 dB, c317 Hz): low centroid = distant, climbing (`~`).
2. DVIDS 703753 tail end; DVIDS 1008871 (C-130H final ride, 0–100 s; no steady range, level varies).

### Cruise exterior, near and far
1. **Freesound 239918** (C-130 overhead, 41 s): near-field, with sub-60 Hz flags at 31–33 s and 35–36 s (wind or handling; trim those). Far-field: use the first and last 8 s.
2. Freesound 330816 (close flyover, 17.9 s): short, rumble flags at 0–1 s and 15–16 s.
3. DVIDS 768372: `flight` 59–67 s and the pass-by 65–78 s are already used for `engine`, `engine_distant`, `flyby`. Only rumble flag at 67–68 s. A few seconds overlap the two stems.
4. **Gap:** no long steady C-130 cruise exterior. **Download DVIDS 965328 (14 min, C-130H over Colorado)** to fill this.
5. Freesound 464893 (Electra, 32 s): usable flyby as a T56-family cross-check; stereo MP3 original (already lossy).

### Flyby, close
1. **Freesound 330816**, whole clip (Doppler pass at close range).
2. Freesound 239918, ~12–28 s (Doppler minimum), per a spectrogram look I have not done; verify.
3. DVIDS 768372 65–78 s (already used).

### Distant drone for the far track
1. Freesound 239918, outer 8 s each end, low-pass.
2. DVIDS 703753 steady 103–113 s or any `c < 900 Hz` range, low-pass 600 Hz (already how `engine_distant` is made).
3. DVIDS 311520, 75–85 s (-38 dB, c750 Hz): AC-130H at a distance.

### Flight-deck interior at cruise
1. **Freesound 450148** (Dash-8 cockpit, whole flight, 18:53): longest clean turboprop flight-deck bed: steady from 263–680 s at -21 dB (c207–250 Hz); speech flags only at 76–79 s, 222–225 s, 973–977 s; sub-60 Hz flags at 187–214 s and 1067–1132 s. PW100 engines, so a different blade-pass pattern; fine if mixed under C-130 cues.
2. DVIDS 886761 (C-130H flight deck, taxi): see above; real C-130H flight deck at idle.
3. Freesound 183990 (AC130 internal, drone + speech): the drone layer is a true AC-130 reference, but speech is mixed all through. The longest clear spans per the detector: 63–75 s, 79–89 s, 100–111 s, 117–129 s, 138–157 s, 169–195 s, 201–206 s (all "no flag", each 5–26 s). Borderline use only.
4. Freesound 853742 (jet cabin, 120 s): jet; low centroid (c194–266 Hz); steady 37–74 s.

### Cargo-bay interior at cruise
No C-130 cargo-bay-at-cruise recording found. **Gap.** Nearest: DVIDS 421071 (C-130J loadmaster), steady 4–236 s at -18.2 dB c870 Hz (engine and ramp area, no speech flags but a J); and 703744 (cargo loading, many speech flags, skip).

### Prop pitch change and feather
No isolated recording found. **Gap.** Leads: the wind-down in DVIDS 554984 at ~474–491 s has the prop falling in pitch (already used as `engine_shutdown`); DVIDS 731744 "Prop change WC-130J" (maintenance, not fetched, J).

### Landing gear extend, retract and lock-down clunk
1. Freesound 763119 (airliner gear lowering, 25 s, c136 Hz, steady -16 dB, no speech): extend whine and lock; not a C-130.
2. **Gap for C-130 gear**: takeoff and landing clips (DVIDS 703751, 475934, 992668) contain gear sounds only buried in engine noise. 703751 is night-vision flight and landing, 99 s with no steady range, so its level varies and may contain the gear movement; listen to it.
3. Freesound 853742 for generic hydraulic whine at the start (jet).

### Flap motor
1. **Gap.** C-130 flaps are hydraulic motor driven (about 12 s full travel; see RESEARCH.md §5), so the right sound is a hydraulic whine plus mechanical drive noise. Freesound 853742 has "flaps of the plane opening at the beginning" on a jet cabin recording (first ~15 s, -30 dB, c266 Hz); stand-in only.

### Ramp and door hydraulics
1. **DVIDS 421071 (Dyess, "cargo door of a C-130 opening and closing", 11:35)**: type is a J; speech-free per detector. Time of the door shot is not stated; by level history the steady blocks are 4–236 s, 237–443 s, 443–529 s, 529–684 s, so the door is likely at a block change (~236 s, ~443 s, ~529 s). Check by ear.
2. DVIDS 842045 shot 07 "crew chiefs entering and closing aircraft door after engine start-up" (door only, no hydraulics).
3. Freesound 784981 and 346856 (ramp motor/lowering, CC0): hydraulic stand-ins.

### Touchdown and tyre chirp
1. **DVIDS 475934 (C-130 landing, taxi, parking), ~125–190 s**: strong broadband surge with heavy low frequencies in the spectrogram (`~`), consistent with touchdown and rollout. No speech flags. Contains the landing sequence in 4 minutes.
2. DVIDS 619159 (C-130 landing at Ramstein, 8 s, -38 dB): single short touchdown pass, quiet, no flags.
3. DVIDS 975425 (C-130J landing, 81 s, quiet -35 dB, J).
4. A dedicated tyre-chirp sample is missing. Candidate generic CC0 skids (car tyres) exist but are wrong character; **gap**.

### Reverse thrust on rollout
1. **DVIDS 475934, ~140–190 s** (`~`): sustained loud broadband with the stack at higher centroid than approach, the signature of props in reverse pitch. Needs confirmation by ear.
2. DVIDS 992668 and 975425 for J reverse (J props differ).

### Shutdown and prop wind-down
1. **DVIDS 554984, ~474–491 s**: the falling stack is already in use; the spectrogram shows the stack falling away from ~460 s to the end.
2. DVIDS 475934, 218–232 s (-41 dB, c438 Hz): engines winding down after parking (quiet).
3. DVIDS 135685 and 421415's tail (233–355 s, quieter, falling) are shutdown-ish; confirm by ear.

### Stall or warning horn
**Not documented for the C-130 in any recording found. Gap.** Freesound 412197 is a GPWS computer voice on a Twin Otter ("stall, stall"): speech, wrong aircraft.

## In-flight cruise (DVIDS 965328)

The only long C-130H in-flight audio found. It has **three audio blocks and a long silence**: 0–138 s, 150–383 s and 675–842 s have sound; **383–675 s is digital silence** (about 290 s of video with no audio track). Do not use that gap.

What the three blocks sound like (spectrogram, not heard): a very broadband, noise-dominated bed with no clear blade-pass harmonic stack, very strong energy below ~300 Hz and a broad band near 1–2 kHz, no speech flags anywhere (peak speech-likeness 0.24), and a faint steady line near 7–8 kHz in the first block. That points to a **cabin or flight-deck interior, or a wind-buffeted camera**, not a clean exterior. I cannot tell which from the page (the description only says a crew flew over the Rockies). Listen before use.

| Range | Level, centroid | Use | Notes |
| --- | --- | --- | --- |
| 150–383 s (233 s) | -23.2 dB, c223 Hz | **Flight-deck or cabin interior cruise, rank 1 for C-130H interior** | Steady within ±3 dB for the whole span; no speech flag. Sub-60 Hz flags at 164–166, 186–187, 203–244, 268–269, 350–353, 377–381 s (wind or handling); pick 245–349 s for the cleanest ~100 s |
| 0–137 s (137 s) | -22.9 dB, c289 Hz | Interior cruise, rank 2 | Sub-60 Hz flags at 11–37 s: use 38–137 s (~100 s) |
| 675–842 s (167 s) | -23.5 dB, c253 Hz | Interior cruise, rank 3 | Starts with a level step near ~690 s; no speech or rumble flag after ~690 s |

Exterior cruise from this clip: **none confirmed**. The broadband character argues against a clean exterior. The exterior-cruise gap in the sections above stays open (best remaining: Freesound 239918 and DVIDS 768372).

## Guns (M61 20 mm, 40 mm Bofors, M102 105 mm)

Research for the gun-station task (`01a2653e`), done in task `01a26969` on 2026-12-12. Same method and caveats as above: **I did not listen to anything.** Times come from `shots.py` (gunshot onsets and clusters), `analyze.py` (speech-likeness) and a look at each clip's contact sheet (`contact.py`: video frames with the spectrogram under them), which shows which gun is on screen and where the camera is. Ranges marked `~` were read off a sheet (±1 s at 2 s tiles). Speech-likeness also fires on rhythmic gunfire, so a flag inside a firing run means "listen", not "talking". Music beds were judged by eye from steady harmonic lines plus edited cuts.

Candidates are in `build/ac130-sound-sources/guns/` (`<id>.mp4` and `freesound/<id>-hq.mp3`, git-ignored, nothing executed). **Every DVIDS clip below is AAC 48 kHz stereo** and its page shows the `PUBLIC DOMAIN` banner (checked by `dvids_meta.py` on 2026-12-12, all `pd=True`).

### Which AC-130 carries which gun

| Clip | Aircraft | Guns in it |
| --- | --- | --- |
| DVIDS 318375 | AC-130H, 2013 | 40 mm and 105 mm, **heard from the target area at night** (NVG view of impacts) |
| DVIDS 387408 | AC-130U, 2011 (4th SOS, Hurlburt) | 105 mm in the cabin, 40 mm clips handled in flight |
| DVIDS 400654 | AC-130U, 2015 | 40 mm clips loaded on the ground; 25 mm GAU-12 tracers at night; 105 mm casings |
| DVIDS 826283 | AC-130J, 2021 | 105 mm in the cabin (yellow loader tray), 30 mm GAU-23 drum |
| DVIDS 816144 | AC-130W, 2021 | 105 mm and 30 mm GAU-23 in the cabin |
| DVIDS 355808 | AC-130U, 2014 | 25 mm GAU-12 burst seen through a port, 5 s |

No public-domain clip of an AC-130's **20 mm M61** or of the **40 mm firing inside the cabin** turned up. Those two needs fall back to stand-ins (below).

### M61 20 mm (twin Vulcans, forward)

No AC-130 M61 footage found. The Navy's Mk 15 Phalanx uses the same M61A1 six-barrel gun, so its bursts are the closest real recording. **Two differences to correct in the edit:** Phalanx fires 3,000–4,500 rounds a minute, at or above the top of the AC-130H M61's 2,500–4,000 (RESEARCH.md section 2), and the recordings are on a ship's deck over open sea, not in or beside an aircraft. The AC-130H lost its M61s after 1994, so the 2013 AC-130H range clip (318375) has no 20 mm in it.

| Rank | Source | Use | Usable time (s) | Speech / radio / music | Notes |
| --- | --- | --- | --- | --- | --- |
| 1 | DVIDS [462336](https://www.dvidshub.net/video/462336) (USS Boxer, 21 s) | Near exterior burst | 14.8–17.6 | None flagged | One clean ~2.5 s burst with tail; calm sea bed before it (0–14 s) is a usable room tone |
| 2 | DVIDS [999801](https://www.dvidshub.net/video/999801) (USS Nimitz, 57 s) | Very near burst, barrel close-up | 19.8–20.4, 24.3–26.5, 29.3–34.0, 36.5–36.7 | Flags 0–4, 13–18 s (crew before firing) | **24.3–34.0 clips** (peak above full scale); 19.8–20.4 and 36.5 are under it. Rank 1 for spin-down tail |
| 3 | DVIDS [1024699](https://www.dvidshub.net/video/1024699) (USS Mustin, 38 s) | Near bursts, several angles | 1.4–1.7, 12.2–17.0, 20.0–21.6 | None | 6.5–7.8 clips. Wind on a fisheye camera |
| 4 | DVIDS [934763](https://www.dvidshub.net/video/934763) (USS Nimitz, 5:49) | Many bursts, two camera positions | 20.7–21.2, 32.2–32.8, 60.3–63.2, 151.8–152.8, 162.9–164.7, 207–220, 240.6–242.2 | Flag 65–69 s | 28.9, 36.1, 42.5, 101.8, 122.4 s clip. Longest supply of bursts |
| 5 | DVIDS [943751](https://www.dvidshub.net/video/943751) (USS Nimitz, 2:35) | **Far burst** (camera farther back) | ~67–72, ~113–117 | None | Wind across the whole clip; the bursts stand well above it. Use for the far track |
| 6 | DVIDS [994248](https://www.dvidshub.net/video/994248) (USS George H.W. Bush, 36 s) | Medium-far bursts | ~5–7, ~32–33 | None | Heavy wind |
| alt | Freesound [163119](https://freesound.org/s/163119/) (qubodup, CC0, FLAC 44.1 kHz 24-bit stereo, 6 s) | Near Phalanx fast burst | whole | n/a | Extracted from an unnamed US Government video. Prefer the DVIDS originals, whose source is known |
| stand-in | DVIDS [355808](https://www.dvidshub.net/video/355808) (AC-130U, 5 s) | **In-cabin rotary burst** (25 mm GAU-12 heard inside the aircraft) | 1.0–5.0 | None | The only clip of a rotary cannon firing from inside an AC-130. GAU-12 is a five-barrel 25 mm, not the M61 |
| stand-in | DVIDS [400654](https://www.dvidshub.net/video/400654) (AC-130U, 6:18) | In-cabin rotary bursts at night (GAU-12) | ~220–224, ~251–262 | None in these spans; flags everywhere after 269 s (interview) | Continuous buzz under the engine bed, NVG tracer shots |

### 40 mm Bofors

**Near exterior and in-cabin firing: gap.** No DVIDS, af.mil, NASA or Freesound CC0 recording of a 40 mm L/60 firing up close was found. DVIDS 147746 ("40mm Battery Salutes") is a saluting battery firing blanks, not a Bofors. The two National Museum of the U.S. Army "Bofors Gun" videos (770959, 786675) are narrated pieces and were not downloaded. Internet Archive NPC-967 (USS Indiana, 1943, Public Domain Mark) shows 40 mm tracers but is a 1940s reel, probably silent; not checked.

| Rank | Source | Use | Usable time (s) | Speech / radio / music | Notes |
| --- | --- | --- | --- | --- | --- |
| 1 | DVIDS [318375](https://www.dvidshub.net/video/318375) (AC-130H, 5:55) | **Far track and at-target rhythm**: rounds arriving every ~0.45 s with the orbit drone above | 186–215 | Flag 216–217 s | Night, ground camera near the targets. Regular rounds at about the Bofors rate (100–120 a minute) with NVG flashes at impact. What you hear is impacts plus delayed reports, not a muzzle |
| 2 | DVIDS 318375 | Other firing runs, mixed 40 mm and 105 mm | ~38–46, ~87–109, ~133–157, ~159–184, ~261–299, ~313–347 | Flags 116, 232–236, 307–310, 348–355 | Tell the guns apart by ear; heavy single booms with a long tail are the 105 |
| 3 | DVIDS [400654](https://www.dvidshub.net/video/400654) (AC-130U) | **Clip handling**: four-round 40 mm clips loaded into the ready racks | 62–78 | Flags 51–62, 78–108 s | On the ground, aircraft open; metal-on-metal clip sounds |
| 4 | DVIDS [387408](https://www.dvidshub.net/video/387408) (AC-130U, in flight) | 40 mm clips handled in the cabin | ~196–201 | Flags 201–210 s | Under the cabin drone; short |
| fallback | SBW's Bofors/M102 recordings, which BRIEF.md (Sound) asks to check (permission in `design/superbwarfare-port/PERMISSION.md`) | Near report | n/a | n/a | Not located or checked here. **Outside this task's licence rule** (not PD or CC0); the Lead decides whether the SBW permission covers them |

### M102 105 mm

No near exterior recording of an AC-130's 105 mm exists in the public domain (the gun only fires in flight). Ground artillery M102 and M119 batteries are the stand-in for the report itself; the cabin recordings give the real gunship character: breech, recoil, ejection and casings over the engine drone.

| Rank | Source | Use | Usable time (s) | Speech / radio / music | Notes |
| --- | --- | --- | --- | --- | --- |
| 1 | DVIDS [826283](https://www.dvidshub.net/video/826283) (AC-130J, 6:06) | **In-cabin 105 mm shots, breech and recoil**, natural sound | Shots at ~75, ~81–82, ~95, ~98, ~105, ~110, ~115, ~117, ~120, ~125; whole span 64–126 | None in 64–126; flags 127–131, 161–195, 213–251 s (part of these is firing rhythm, listen) | **255–365 clips** (peak at or above full scale): reference only. 0–64 s is gun service with no firing (mechanism sounds, quiet) |
| 2 | DVIDS [816144](https://www.dvidshub.net/video/816144) (AC-130W, 3:24) | In-cabin 105 mm shots and **casings hitting the floor** | 105 shots 148.9–152.5, 154.8–158.5, 160.2–163.7; casings ~160–164 | Flags 138–147 (30 mm firing rhythm), 169–177 s | 138–147 and 170–176 are the **30 mm GAU-23**, not wanted. The produced opening (0–64 s) may carry a music bed: check by ear before using anything from it |
| 3 | DVIDS [387408](https://www.dvidshub.net/video/387408) (AC-130U, 2011) | In-cabin 105 mm, loader tray, muzzle-flash view | Shots ~161, ~170, ~174, ~177–178, ~181–183, ~189; loading 162–180 | Flags 78–84, 201–210 s | Older SD camera, quieter shots |
| 4 | DVIDS [783918](https://www.dvidshub.net/video/783918) (Schofield Barracks, 1992, 23:22) | **Real M102**, near exterior report (ground battery) | Firing runs in ~650–1190 s; cleaner clusters at ~730–755, ~957–962, ~1042–1050, ~1068–1071 | Speech-flagged often (crew commands, a general's address before 650 s) | The only confirmed M102 on DVIDS. 640×480 SD transfer, low level (-17 to -25 dB peaks) |
| 5 | DVIDS [903125](https://www.dvidshub.net/video/903125) (M119, Alaska 2023, 2:50) | Near and **distant** howitzer reports | Distant battery ~48–51; near shots ~21–29, ~93–100, ~118–122, ~123–133 | Flags 39–42, 60–66, 110–113, 143–162 s | Crew commands sit between shots; pick single reports |
| 6 | DVIDS [300503](https://www.dvidshub.net/video/300503) (M119A2 at night, JRTC, 36 s) | Near night report | 9.9–28 | Flag 29–33 s | Short |
| alt | Freesound [182822](https://freesound.org/s/182822/) (qubodup, CC0, FLAC 48 kHz 16-bit mono, 41 s) | Artillery shots, from US Government videos | whole | n/a | Preview clips; get the original |
| alt | Freesound [239137](https://freesound.org/s/239137/) (qubodup, CC0, FLAC 48 kHz 16-bit stereo, 7 s) | Artillery gunfire | whole | n/a | Same provenance as above |

### Casings and loading (all guns)

| Rank | Source | Use | Notes |
| --- | --- | --- | --- |
| 1 | DVIDS 816144, 160–164 s | 105 mm casings on the cabin floor | Real gunship casings over the drone |
| 2 | Freesound [318964](https://freesound.org/s/318964/) (GryffDavid, CC0, WAV 44.1 kHz 16-bit stereo, 41 s) | Mixed casings bouncing on tile, recorded dry | Small arms casings; pitch down for 20 mm and 40 mm brass |
| 3 | Freesound [210102](https://freesound.org/s/210102/) (GrayJoy, CC0, MP3 original, 14 s) | Brass on concrete | Original is already MP3, so no login needed |
| 4 | DVIDS 400654, 264–269 s | 105 mm casings stacked in the cabin | Flag 269–272 s |

### Do not use (guns)

- DVIDS 855701, 851225 and 828801: music beds and captions.
- DVIDS 875552: edited with muted gaps.
- DVIDS 743016 and 761857: no audio (-240 dB); 481645 and 355786: near-silent (-94 and -64 dB mean); 636377: near-silent.
- DVIDS 717884 and 150244: crew speech over most of the firing.
- DVIDS 147746: saluting blanks, not a Bofors.
- Freesound 486030, 486039 and 675587 (craigsmith): transfers of 1930s–60s Hollywood studio effects; the CC0 claim does not establish the studio's rights.
- Freesound 611449 ("M61A2 Minigun"): described as an F-35 firing, but the F-35A's gun is the 25 mm GAU-22/A, and the recording's source is not stated.

### Guns: gaps for the sound task to decide

1. 40 mm Bofors near report and in-cabin firing (no PD/CC0 source; SBW fallback needs the Lead's decision).
2. M61 in or beside an aircraft (Phalanx is a ship mount; slow the rate and re-space rounds from single-round slices).
3. Speed-of-sound delay and Doppler must be built in the edit; no recording has a measured distance.

## Needs Freesound login

> **Originals downloaded (2026-12-12).** The user signed in to Freesound themselves, and the Lead fetched all 12 originals below from its own tab into build/ac130-sound-sources/freesound-originals/. Every page shows CC0 1.0 (download-report.json). build/ac130-sound-sources/freesound/ holds only the old 128 kbps research previews, which never ship.

Freesound only gives a 128 kbps MP3 preview without an account. The user must sign in themselves; nothing here logs in or types credentials. Originals (CC0) wanted for the sound task:

| ID | Use | Why the original is needed |
| --- | --- | --- |
| [239918](https://freesound.org/s/239918/) | Cruise exterior, near and far, and distant drone | Original is 48 kHz 16-bit WAV; the preview is a lossy MP3 and would add a second lossy step before the OGG |
| [330816](https://freesound.org/s/330816/) | Flyby, close | Original 48 kHz 16-bit WAV; the Doppler pass has the content the preview's lossy coding degrades most |
| [450148](https://freesound.org/s/450148/) | Flight-deck interior at cruise (turboprop bed, 18:53) | Original is 48 kHz 24-bit FLAC; long steady bed to cut and loop; preview is 1 MB per minute and band-limited |
| [183990](https://freesound.org/s/183990/) | AC-130 interior drone reference (speech mixed in) | Original 44.1 kHz 32-bit WAV; needed to isolate the drone between speech spans |
| [733735](https://freesound.org/s/733735/) | APU / 400 Hz ground power | Only 5.5 s; a loop needs full bandwidth; original 48 kHz 16-bit WAV |
| [763119](https://freesound.org/s/763119/) | Landing gear extend and lock (stand-in) | Original is already MP3 (44.1 kHz); the preview is a second lossy copy, so the login adds little. Lowest priority |
| [464893](https://freesound.org/s/464893/) | T56-family flyby cross-check (Electra) | Original is MP3 already; low priority |
| [853742](https://freesound.org/s/853742/) | Flap-motor stand-in and cabin drone | Original 44.1 kHz 32-bit WAV, 2:00 |
| [163119](https://freesound.org/s/163119/) | Guns: Phalanx (M61) fast burst, alternate | Original 44.1 kHz 24-bit FLAC; the preview smears the burst's attacks. Low priority, DVIDS originals rank above it |
| [182822](https://freesound.org/s/182822/) | Guns: artillery shots (105 mm report alternate) | Original 48 kHz 16-bit FLAC; the preview overshoots full scale on the shots |
| [239137](https://freesound.org/s/239137/) | Guns: artillery gunfire, alternate | Original 48 kHz 16-bit FLAC; preview clips |
| [318964](https://freesound.org/s/318964/) | Guns: casings bouncing (to pitch down for 20/40 mm brass) | Original 44.1 kHz 16-bit WAV; transients are what MP3 coding hurts most |

Not needed: 704945, 637148, 437848, 828952 and 412197 (wrong aircraft, spliced or speech).

## Do not use

- DVIDS 461674 (retirement ceremony): speech-like in most windows.
- DVIDS 703744 (cargo loading): speech flags at 12–20 s, 49–58 s, 67–80 s and more.
- DVIDS 318375 (AC-130H range firing): gunfire; use for weapons, not engine beds. Speech flags at 13–16 s, 32–35 s, 232–236 s, 348–355 s.
- DVIDS 401260 (AC-130U preparation): speech flags at 9–18 s, 97–102 s, 119–138 s.
- Freesound 828952 (spliced from other sounds) and 437848 (piston radials).

## Gaps for the sound task to decide

1. C-130 APU / GTC.
2. Cruise exterior longer than a few seconds. DVIDS 965328 was fetched and gives long interior-like beds, not a confirmed exterior; still open.
3. Cargo-bay interior at cruise (965328 may be it if the camera was in the cargo bay; unverified).
4. Prop pitch change and feather as separate events.
5. C-130 landing gear and flap motors (stand-ins from other aircraft only).
6. Tyre chirp.
7. Stall or warning horn.

## Reproducing the analysis

Scripts are in [research/sound/](research/sound/) (no audio is committed; candidates live in the git-ignored `build/ac130-sound-sources/`):

- `dvids_meta.py <video ids>`: fetches each DVIDS page, prints title, length, date, VIRIN and the public-domain notice, writes `dvids_meta.json` (including the direct `mp4` link) in the current directory.
- `fs_search.py "<query>" ...`: Freesound search restricted to CC0, prints id, user, title, duration and sample rate; writes `fs_hits.json`.
- `fs_page.py <sound ids>`: reads each sound page (licence, original format, description, preview URL).
- `analyze.py <media> <outdir>`: decodes with ffmpeg to 24 kHz mono, writes a per-second JSON table and a spectrogram PNG. It has the path of the ffmpeg binary hard-coded (`FFMPEG`; change it to your own ffmpeg). Needs numpy, scipy and Pillow.
- `segments.py <json dir> [min seconds]`: lists steady, speech-free ranges plus speech-flagged and rumble-flagged windows.
- `shots.py <media> <outdir>`: gunshot onsets (10 ms rises of the 1–8 kHz envelope) grouped into clusters, with each cluster's rate, peak, clipping and 60–250 Hz share; writes `<stem>.shots.json` and `.shots.png`. Echoes add onsets, so its rates are rough; use it to find firing runs and clipped spans.
- `contact.py <video> <out.png> [step] [start] [end]`: contact sheet of video frames with the spectrogram of the same seconds under each, to see which gun is firing and where the camera is.

Order: `dvids_meta.py` -> download the `mp4` -> `analyze.py` -> `segments.py`. Run `analyze.py` and `segments.py` with `python -I`.
