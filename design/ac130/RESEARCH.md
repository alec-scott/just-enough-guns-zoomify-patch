# AC-130H Spectre — Real-World Research & JEG Conversions

> **Answers first; sources at the end.** Conversions use `1 block = 1 m` and `20 ticks/s`. Figures not directly verified from a cited source are marked *(unverified)*.

## 1. Airframe & Performance (AC-130H Spectre)

| Spec | Real-World | JEG Units (`1 b = 1 m, 20 t/s`) |
| --- | --- | --- |
| **Wingspan** | 132 ft 7 in (`40.4 m`) | **40.4 blocks** (SBW 56.2 b → scale **~0.72**) |
| **Length** | 97 ft 9 in (`29.8 m`) | **29.8 blocks** (SBW 42.7 b → scale **~0.70**) |
| **Height** | 38 ft 6 in (`11.7 m`) | **11.7 blocks** |
| **Engines** | 4 × Allison T56-A-15 turboprops (`4,910 shp` / `3,661 kW` each) | 4 nacelles, twin propellers per wing |
| **Max Takeoff Weight** | ~155,000–175,000 lb (~70.3–79.4 t) | ~70–79 t *(verify against JEG mass scale)* |
| **Cruise / Max Speed** | ~300 mph / ~261 kt (~134 m/s, Mach 0.40 at sea level) | **~6.7 blocks/tick** (gameplay-scaled if needed) |
| **Combat Orbit Airspeed** | 170–180 kt (`87.5–92.6 m/s`) | **~4.4–4.6 blocks/tick** (gameplay-scaled) |
| **Service Ceiling** | 25,000 ft (`7,576 m`) | Above MC build height (gameplay cap) |
| **Real Crew** | 14 (5 officers, 9 enlisted) | SBW port uses **6 seats** |

### Tail Clearance (Standard-Length C-130E/H/Q / AC-130H, `97 ft 9 in` Airframe)

- **Primary-source status:** Open-release `T.O. 1C-130H-1`, FAA TCDS `A1SO`, and public Lockheed C-130H / L-100 airport sheets do **not** state an explicit numeric tail-strike pitch threshold in text.
- **Tail-clearance / ramp-hinge ground-contact pitch *(secondary — derived from primary structural stations/waterlines & verified on NASA 3-view)*:**
  - **Static / compressed main struts:** **`~7.8°` (`~8°`) nose-up** — lower belly skin (`WL 126.0 in`, `20.6 in` / `0.52 m` above the `WL 105.4 in` static ground line; cargo floor is `WL 146.0 in` = `40.6 in` above ground) meets the **`28°` aft-fuselage upsweep** at the **`FS 737` cargo-ramp hinge bulkhead**, `150 in` (`3.81 m`) aft of the rear tandem main wheel (`≈ FS 587`, `60 in` tandem spacing centered in the `FS 517–597` wheel well): $\arctan(20.6 / 150) = 7.8^\circ$. Because the closed ramp/afterbody sweeps up at `28°`, first runway contact is at the `FS 737` ramp-hinge chine, not the tailcone. Directly scaled check on NASA/NCAR *C-130 Investigator's Handbook* `Figure 2.3` (p. 14 side-elevation cutaway) also measures **`~7.8°`** static hinge clearance (`~27°–28°` ramp upsweep).
  - **Extended main oleo struts (unloaded at liftoff / touchdown, `~8–12 in` extension):** **`~10.8°–12.3°` (`~11°–12°`) nose-up** ($\arctan((20.6 + 8\text{..}12) / 150)$). *(Do not use stretched C-130H-30 / C-130J-30 figures, whose `+80 in` aft plug lowers static contact to `~5.1°`.)*
- **Typical rotation pitch at liftoff:** **`5°–7°` nose-up** at $V_r$ (smooth `~2°–3°/s` rotation to clear the runway; raised to **`~15°` nose-up** only after airborne for initial climb-out, per `T.O. 1C-130H-1`, Section II — Normal Procedures; consistent with NASA *C-130 Investigator's Handbook*, Section 6.1, p. 42, which caps belly probes out to `FS 682` at `10 in` → `6.4°` static margin).
- **Confidence:** High on `5°–7°` liftoff rotation and `~7.8°` static / `~11°–12°` extended-strut geometry (two-way cross-check between USAF/Lockheed `FS`/`WL` coordinates and NASA's `Figure 2.3` drawing), medium on exact unloaded oleo stroke (`±1°`).

## 2. Gun Stations (Port / Left Side Only)

> **Important variant note:** The real **AC-130H Spectre** carried **dual M61 20 mm Vulcans** (removed after 1994), **one Bofors 40 mm L/60**, and **one M102 105 mm howitzer**. SBW's candidate (`design/superbwarfare-port/PLAN.md:59`) lists **105 mm, 40 mm, and 25 mm** — the **25 mm GAU-12/U Equalizer** is actually the **AC-130U Spooky** rotary cannon, and JEG already has `gau12_*` audio in `src/main/resources/assets/jeg/sounds/vehicle/lavad/` *(verify folder if reusing)*.

| Weapon | Mount / Action | Rate of Fire | JEG Cooldown | Muzzle Velocity | JEG Speed (`b/t`) | Ammo Load | Effective Blast / Frag Radius |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **M102 105 mm howitzer** *(M137 barrel, M37 recoil)* | Left rear cargo area; ~10,900 lbf recoil | Max **10 rpm** (3 min); sustained **3 rpm** | **120 t** (6.0 s) max / **400 t** (20.0 s) sustained | **472–494 m/s** (charge-dependent) | **23.6–24.7 b/t** | **96–100 rds** (HE, WP, illum) | **10–13 m** close lethal; **30–50 m** open-terrain frag |
| **Bofors 40 mm L/60** | Left side, forward of 105 mm | **100–120 rpm** cyclic (bursts / singles) | **10–12 t** (0.50–0.60 s) | **~881 m/s** | **~44.1 b/t** | **256 rds** (40×311 mmR HEPD/practice) | **2 m** (~99%), **5 m** (>66%), **13 m** (~33% outer frag) |
| **GAU-12/U 25 mm** *(SBW / AC-130U)* | 5-barrel rotary, left forward | **1,800 rpm** governed (3,600–4,200 max) | **0.67 t/rd** (30 rds/s; **1.5 rds/tick**) | **1,000–1,040 m/s** | **50–52 b/t** | *unverified for AC-130U load* (HEI, API, APEX) | **~2–5 m** localized frag/incendiary (PGU-25 HEI) |
| **M61 20 mm Vulcan** *(historical AC-130H, ×2, pre-1994)* | 6-barrel rotary, left forward | **2,500–4,000 rpm** (6,000 max), short bursts | **0.30–0.48 t/rd** (42–67 rds/s) | **1,030–1,050 m/s** | **51.5–52.5 b/t** | **~3,000 rds total** (two guns) | Light suppression; AP/HEI *(unverified exact radius)* |

**Mount Traverse / Elevation:**
- All guns fire out the **left (port) side** only, with essentially fixed/minimal mechanical traverse relative to the airframe; **the aircraft itself provides traverse** by flying a left-hand pylon turn.
- Fine-stabilized electronic/hydraulic mounts provide **limited elevation & minor azimuth trim** to track slant range and compensate for orbit radius/altitude changes (exact degree stops vary by mount/modification — *exact AC-130H degree stops unverified*).

## 3. Orbit Tactics (Left-Hand Pylon Turn)

- **Direction:** Continuous **left-hand bank** keeping all port-side guns and sensors aimed at the target point.
- **Typical Combat Parameters:**
  - **Altitude:** **12,000–15,000 ft AGL** (`3,658–4,572 m`) in standard engagements (down to ~7,000 ft in low-threat/legacy profiles).
  - **Bank angle:** **30°–40°**.
  - **Airspeed:** **170–180 kt** (`87.5–92.6 m/s`).
  - **Turn radius:** **~1–2 nmi** (`1,852–3,704 m`).
- **Math for JEG Autopilot Orbit (`r = v² / (g · tan θ)`):**
  - At Minecraft gameplay orbit speed `v` (in `b/s`) and bank `θ = 30°–40°`, turning yaw rate is `ω = v / r` (`rad/s`). Example gameplay orbit (for MC render distance, e.g., `r = 96–160 b`): keep bank visually at **~25°–35° left**, orbit altitude **~70–120 b AGL** so targets remain inside simulation/render distance and player guns remain readable.

## 4. Sound Characteristics & JEG Asset Mapping

| Sound Role | Real-World Signature | Reuse / Source Status |
| --- | --- | --- |
| **25 mm GAU-12/U rotary** | Fast metallic ripping buzz (~30 rds/s) + crisp burst stop | **Already in repo:** `gau12_fire.ogg`, `gau12_fire_distant.ogg`, `gau12_fire_stop.ogg`, `gau12_fire_stop_distant.ogg`, `gau12_spin_up.ogg`, `gau12_spin_down.ogg` under `src/main/resources/assets/jeg/sounds/vehicle/` (check `lavad/` / `lav25/`) |
| **40 mm Bofors L/60** | Heavy rhythmic "thump-thump" (~2 rds/s) with sharp crack and short echo | Adapt/layer existing autocannon/flak assets (`lav25/` or `howitzer/`) or source CC0/CC-BY Bofors 40 mm foley *(new recording recommended for authentic 2 rds/s cadence)* |
| **105 mm M102 howitzer** | Deep chesty artillery boom with heavy low-end rumble and long distant tail | Reuse/layer existing `howitzer/`, `plz05/`, or `bl132/` (recently punch-tuned) for immediate body; keep crew/interior muffled vs exterior open report |
| **4 × Allison T56 turboprops** | Constant low-frequency four-propeller drone/beat + turbine whine, heavier Doppler pass than jets | **Needs sourcing** (CC0/CC-BY C-130 / Hercules four-propeller exterior + interior cabin drone; do not reuse jet or twin-rotor helicopter audio) |
| **Countermeasure flares** | Sharp pyrotechnic pop/whoosh in salvo | Reuse existing aircraft decoy/flare sound if present *(unverified exact file)* |

## 5. Control Surfaces (C-130E/H / L-100 family; applies to AC-130H)

> Researched 2026-12-11 for the AC-130H animation follow-up (task `01a2650f`, item 3). The primary value for every main surface, tab and full flap is the FAA type certificate (TCDS `A1SO`, Rev. 16, p. 17 "Control Surface Movements"). The TCDS block applies to every Model 382 variant (382, 382B, 382E, 382F, 382G, 382J); 382B/E/F/G are the civil C-130E/H airframes. An independent C-130 flight-controls training deck gives the same main-surface and tab numbers. No AC-130-specific source was found. The AC-130H airframe is a converted C-130E, so the same travel is assumed *(inferred)*.

**Sign convention for animation:** "up"/"down" means the trailing edge moves up or down. Elevator up = nose up. Rudder right = trailing edge right = nose right. The ailerons are **differential**: in a left roll the left aileron goes **up 25°** and the right aileron goes **down 15°**.

| Surface | Travel (deg, trailing edge) | Source |
| --- | --- | --- |
| **Aileron** | **25° up / 15° down** (differential) | [TCDS A1SO p.17][a1so]; confirmed by [C-130 flight-controls deck, slides 13 and 116][fcdeck] |
| **Elevator** | **40° up / 15° down** | [TCDS A1SO p.17][a1so]; confirmed by [deck, slides 71 and 116][fcdeck] |
| **Rudder** | **35° left / 35° right** | [TCDS A1SO p.17][a1so]; confirmed by [deck, slides 45 and 116][fcdeck] |
| Aileron trim tab | **20° up / 20° down**. Electric tab on the **left aileron only**; the right aileron has a ground-adjustable fixed tab. | [TCDS A1SO p.17][a1so]; left-only and fixed right tab per [deck, slide 88][fcdeck] |
| Elevator trim tab | **6° up / 25° down** (tab). Tab up = nose-down trim, tab down = nose-up trim. The electric limit switch stops it at 6° nose-down / 25° nose-up; the mechanical stops are at 8° / 27°. | [TCDS A1SO p.17][a1so]; limit switch and mechanical stop per [deck, slide 92][fcdeck] |
| Rudder trim tab | **25° left / 25° right** | [TCDS A1SO p.17][a1so]; [deck, slide 90][fcdeck] |
| **Wing flap (Fowler)** | **0% (up, 0°) to 100% = 36° down** | [TCDS A1SO p.17][a1so] ("Wing flap 36° down (100%)") |

**Flap percent to degrees.** The cockpit indicator and flap lever read percent of travel. Only the endpoints are cited (0% = 0°, 100% = 36°). The intermediate angles below are a **linear interpolation (inferred)**. C-130 flaps are Fowler flaps, which slide aft along tracks as they lower, so the real angle at a given percent may not be linear. No primary source maps the intermediate settings. A C-130J forum post (not authoritative) puts 50% at about 18–20°, which agrees with the interpolation.

| Flap setting | Use | Angle (deg) | Max flap speed | Source |
| --- | --- | --- | --- | --- |
| 0% | Cruise / clean | 0 | — | [A1SO][a1so] |
| 10% | — | ~3.6 *(inferred, linear)* | 220 KIAS | speeds: [C-130H ops-limits sheet][opslim] |
| 15% | Rudder-boost switch point | ~5.4 *(inferred, linear)* | — | [opslim][opslim], [deck, slide 48][fcdeck] |
| 20% | Takeoff with a propeller malfunction | ~7.2 *(inferred, linear)* | — | [opslim][opslim] |
| 50% | **Normal takeoff** (detent) | **~18** *(inferred, linear)* | 180 KIAS | [opslim][opslim]; takeoff at 50% per [AOPA Pilot, Jan 2017][aopa] |
| 100% | **Landing (full)** | **36** | 145 KIAS | [A1SO][a1so]; speed per [opslim][opslim] |

**Flap travel time:** full extension or retraction takes about **12 s (±2 s)**, so about 3°/s at the surface *(the OCR of the scanned handbook is garbled here: it reads "1 2 + 17-2 seconds")*. A flap asymmetry brake trips at a 3–5° difference between the left and right torque tubes. Source: [C-130E/H Handbook, "Flight Control System Notes", p. 97 of the handbook][ehhb].

**Hydraulic boost (affects how far the surfaces move at speed; not a travel stop):**
- **Rudder:** reduced booster pressure of about **1,300 psi** (normal 1,100–1,400 psi, max 1,600 psi) at **0–15% flaps**, and full **3,000 psi** (normal 2,900–3,200 psi) at **15–100% flaps**. Sources: [deck, slides 48 and 123][fcdeck] and [ops-limits sheet][opslim]. The reduced pressure caps the force the rudder can apply at cruise. With flaps up and at speed, the rudder will reach only part of its 35° *(inferred)*.
- **Ailerons (E model):** supplied through a reducer valve at **2,050 psi**, to "exclude chances of rapid bank angles" and limit pylon and wing loads ([deck, slides 16 and 123][fcdeck]). The H probably keeps this *(inferred)*.
- **Elevator:** dual cylinders at full **3,000 psi** ([deck, slide 74][fcdeck]).
- **Operating limits for context:** max bank 60° clean and 45° with flaps ([opslim][opslim]).

[a1so]: https://drs.faa.gov/browse/excelExternalWindow/D6022B8A4485AAAA85256CC300036068.0001
[fcdeck]: https://www.scribd.com/presentation/669771552/Flight-Controls1
[opslim]: https://www.baseops.net/wp-content/uploads/2015/08/c130h1_Ops_Limits-1.pdf
[aopa]: https://www.aopa.org/news-and-media/all-news/2017/january/pilot/c130-hercules
[ehhb]: https://www.scribd.com/document/533604330/C-130-E-H-Handbook

## Sources
1. PBS / USAF fact-sheet data (AC-130H dimensions, engines, cruise speed, ceiling): https://www.pbs.org/ (AC-130H Spectre spec sheet via search result `[1]`)
2. GlobalAircraft (AC-130H Spectre engines, cruise speed, crew): https://www.globalaircraft.org/
3. American Special Ops (AC-130H crew breakdown — 5 officers, 9 enlisted): https://www.americanspecialops.com/
4. Wikipedia — Lockheed AC-130 (M102 105 mm, Bofors 40 mm, M61 20 mm removal after 1994, port-side mounting): https://en.wikipedia.org/wiki/Lockheed_AC-130
5. GlobalSecurity / Army-Guide / WeaponSystems.net (M102 rate of fire 10 rpm max / 3 rpm sustained, muzzle velocity 472–494 m/s, ~100 rds)
6. GunMag Warehouse / WeaponSystems.net / MigFlug (Bofors 40 mm 100–120 rpm, 881 m/s, 256 rds; M61 20 mm 2,500–4,000 rpm, 1,036 m/s, ~3,000 rds)
7. Wikipedia — GAU-12 Equalizer (5-barrel 25×137 mm, 1,800 rpm gunship-governed, 1,000–1,040 m/s)
8. Military Machine / MigFlug (left-hand pylon turn: 12,000–15,000 ft AGL, 30°–40° bank, 170–180 kt, 1–2 nmi radius)
9. CIA FOIA archive (AC-130 M102 ~10,900 lbf recoil load)
10. WWII Tanks / BAE Systems / General Dynamics OTS / Nammo (M1 105 mm, Bofors 40 mm, PGU-25 25 mm HEI blast/frag figures)
11. NASA Airborne Science / NCAR Earth Observing Laboratory — *C-130 Investigator's Handbook* (2022), Ch. 2 `Figure 2.2` & `Figure 2.3` (p. 14 side-elevation cutaway & `32.1 ft` wheelbase) and Section 6.1 *Design Criteria* (p. 42, `10 in` max belly probe ground-clearance note out to `FS 682`): https://airbornescience.nasa.gov/sites/default/files/C130_Investigators_Handbook_2022_0_0.pdf
12. USAF *T.O. 1C-130H-1 Flight Manual*, Section II (*Normal Procedures — Takeoff / Climb*: `5°–7°` initial liftoff rotation pitch, `~15°` climb-out pitch after liftoff): https://www.calameo.com/books/0002036207a935bc09ab6
13. Lockheed / USAF C-130E/H structural coordinates — Rob de Bie, *C-130 Fuselage Cross Section* (`WL 126` lower fuselage skin, `WL 285` crown): https://www.robdebie.nl/dc130/index.html ; C-130E/H *Fuselage Station / Waterline* technical reference (`WL 105.4` static ground line, `WL 146` cargo floor, `FS 737` ramp hinge, `FS 517–597` MLG bay, `60 in` tandem spacing per UFC 3-260-03): https://www.c-130hercules.net/index.php?/forums/topic/8001-fuselage-staion/ ; Lockheed *Service News* Vol. 6 No. 4 (`3.4 ft` / `41 in` static cargo floor height): https://www.lockheedmartin.com/content/dam/lockheed-martin/aero/documents/sustainment/csc/service-news/sn-mag-v1-v10/V6N4.pdf ; FAA TCDS `A1SO` (Model 382 datum `FS 94.0`): https://drs.faa.gov/browse/excelExternalWindow/D6022B8A4485AAAA85256CC300036068.0001
14. FAA *Type Certificate Data Sheet A1SO*, Lockheed Martin Model 382 series (382, 382B, 382E, 382F, 382G, 382J), **Revision 16, 11 Jan 2010**, p. 17 "Control Surface Movements" (main surfaces, tabs, `Wing flap 36° down (100%)`). Official location is FAA DRS: https://drs.faa.gov/browse/excelExternalWindow/D6022B8A4485AAAA85256CC300036068.0001 . The DRS page does not render for a scripted fetch, so the values were read from the full-text copy of Rev. 16 at https://www.scribd.com/document/447151997/Model-382-Hercules-Transport-Category-Aircraft (checked 2026-12-11).
15. *C-130 Flight Controls* training deck (air-force maintenance course, B/E models; author not stated): aileron, elevator and rudder deflection, the trim-tab ranges and stops, and the rudder and aileron booster pressures (slides 13, 16, 45, 48, 71, 74, 88, 90, 92, 116, 123). https://www.scribd.com/presentation/669771552/Flight-Controls1
16. *C-130H Operational Limits* crew study sheet (derived from `T.O. 1C-130H-1`; secondary): rudder booster pressure by flap range, flap limit speeds 10/50/100 %, 20 % flap for a propeller malfunction on takeoff, and max bank angles. https://www.baseops.net/wp-content/uploads/2015/08/c130h1_Ops_Limits-1.pdf
17. *C-130E/H Handbook* (scanned book), "Flight Control System Notes", p. 97: flap extend/retract time ~12 ± 2 s (garbled OCR) and the 3–5° flap asymmetry brake. https://www.scribd.com/document/533604330/C-130-E-H-Handbook
18. AOPA Pilot, Jan 2017, "Lockheed Martin C-130H Hercules: Getting the job done" (C-130H takeoff at 50 % flaps). https://www.aopa.org/news-and-media/all-news/2017/january/pilot/c130-hercules
