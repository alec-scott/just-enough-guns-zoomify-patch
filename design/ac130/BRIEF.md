# AC-130H Spectre brief

- **Method** [Vehicle development guide](../../docs/vehicle-development-guide.md)
- **Standard to match** A-10 for fixed-wing systems, bush plane for propeller flight, and Mi-28 for independent gunner view.
- **Worked example** BD-40 for sandbox verification. LAV-AD for the SBW refit workflow and CH-47 for the mixed box and mesh renderer.

## Purpose

- **What the player uses it for** Crew a large fixed-wing gunship and use its port-side stations against mobs, players, vehicles and blocks under the pack protection rules while another player or the orbit controller flies.
- **Success in five minutes** Take off, mark a ground point, settle into a steady left orbit, change from pilot to gunner, acquire the marker in TV or IR, fire from the selected station, return to the pilot seat and take manual control.

## Real-world reference

- **Class / model** Lockheed AC-130H Spectre. Use the earlier H silhouette with twin 20 mm Vulcans, one Bofors 40 mm and one 105 mm station. SBW calls its paired six-barrel M61 model a 25 mm weapon in the HUD. Use 20 mm nomenclature for the earlier H. A late H would blank the two forward apertures and free up seat 1 for another role. [Hurlburt Field aircraft variant notes](https://www.hurlburt.af.mil/About-Us/Fact-Sheets/Fact-Sheets/Article/204593/ac-130a-spectre/)
- **Proportions** About 29.8 m long, 40.4 m span and 11.7 m high. High wing, four T56 nacelles, raised tail, tricycle gear and two underwing tanks. Refit measures 29.80 × 40.44 × 11.82 blocks (length × span × height). Lateral and vertical scale 0.72, longitudinal scale 0.66867. [USACE aircraft dimensions](https://transportation.erdc.dren.mil/tsmcx/downloads/Military%20Aircraft%20Characteristics%20TSC%2013-2%20Dec%2013%20Rev%202.pdf#page=21) · [USAF reference photo](https://www.afsoc.af.mil/News/Photos/igphoto/2000428388/)
- **Operator position and view** Enclosed side-by-side flight deck with a centred forward view per seat and transparent glazing. Three enclosed gun positions down the port cabin, each with a separate external sensor camera. Flight engineer sits behind the pilots.
- **Moving parts** Four independent propellers spool and blur with engine state. Nose and main gear, doors and tyres move through the gear cycle. Drive the ailerons, elevator and rudder from displayed attitude and input. Give the inboard flaps their own hinges during renderer integration. Side mount aim and recoil move the visible barrels at their apertures. The stock nose and port sensor fairings identify view positions. [Refit rig and bone map](rig.json)
- **Cosmetic fittings** The remaining paired wing tanks, antennas, radome, gear-bay trim, vents, static access panels, stencils and cabin dressing have no independent interactions in the first build. Model mounts remain plan datums until connected to gameplay. The outer duplicate pair of tanks and associated pylon faces, all SBW muzzle-flash planes and unused helpers were dropped.
- **Real speed / game handling** The historical reference gives about 300 mph. In JEG start below that, tuning takeoff, stall, brake distance and two-handed landings in the pack. With controls centred, use existing fixed-wing attitude damping and throttle behaviour. [USAF Combat Edge reference](https://www.acc.af.mil/Portals/92/Docs/TCE/01-10/2001/The%20Combat%20Edge%20November%202001.pdf#page=17)
- **Start and shutdown** Four turboprops spool into steady idle and wind down. Model this as one vehicle power request with visibly staggered prop and sound responses. Engine failures affect their own prop. Choose exact timings after aircraft audio sourcing.

## What to reuse from the A-10 / helicopters

- **Flight** Use `JetFlight` and the bush plane's `AircraftInfo` pattern. Start at `thrust_lapse: 0.45`, `fixed_gear: false`, and the bush plane's initial flap factors (0.78 stall, 1.5 deployment speed multiplier). Tune in play. Replace inherited wing camera and strike points with points from this rig. Use the port wing camera above and clear of the prop discs. Check both outer wingtips, nose, low tail, tailplane tips and gear clearances.
- **Rendering** GeckoLib drives the named bones and box details. Attach `VehicleMesh` for the curved skin, wing surfaces, glass and gear in the same bone pose, as on CH-47. Use `VehiclePaintTextures` for both paths and register an explicit mask for the textured mesh atlas. Use the bush plane's prop blur, scaled and anchored separately to each nacelle. Preserve parent-facing transforms and the renderer's X reflection exactly once.
- **Gameplay** Reuse AircraftSoundRange, exterior/cockpit/far tracks and Doppler, the gunner chase camera, server projectile ownership and swept projectile queries, shared protection checks, aircraft lights, and part damage, fire and wreck behaviour.
- **Draw cost** The current near authoring asset has 4,288 faces (2,637 GeckoLib, 1,651 mesh). First strip hidden box faces and merge compatible adjacent mesh faces while proving the silhouette, side ports, cleared gear positions and windows survive. LOD1 keeps silhouette, tail, access opening, visible propellers, active barrels and lamps, cutting interior bits and undercarriage detail. LOD2 uses coarse panels for the outline, four engines, prop silhouettes, nose glass and wingtip lights, with roots for shared animation. Start at ≤2,000 near, ≤900 LOD1 and ≤400 LOD2 faces combined across both rendering paths, then tune from Photon timings. The guide's ship gate is **within 10% of LAV-150 frame time** in the same 12-vehicle Photon scene (~10.73 ms if the LAV-150 reads 9.75 ms). Measure with `draw_fps.py` and include the glow, glass, paint and shadow passes. [Guide draw-cost method](../../docs/vehicle-development-guide.md#5-model)
- **Texture review** Preserve the 1024² imported atlas UVs on both substrates. Front, top, both sides and port detail were inspected for panel boundaries, glass openings, thin propellers, left/right markings and extra stores. The exterior already carries panel lines and geometric cut-outs; stretched grey paint panels and the cockpit finish still need a fine material/weathering pass for shipping. Apply subtle airframe wear as a UV-aware pass, glass and instrument UVs excluded. Prepare a paint mask that keeps tyres, markings, glass, lamps and bare metal separate. Check lamps and glass under Photon and dyed liveries.

## Controls (same family as fixed-wing A-10)

| Key | Action |
| --- | --- |
| W / S | Increase / decrease throttle in manual flight. With J cruise on, change the speed hold as on A-10. |
| A / D | Stock fixed-wing yaw and taxi control. Mouse remains the pilot's flight stick. |
| Left Ctrl | Ground brake / stock fixed-wing braking behaviour. |
| Space / Shift | Keep existing aircraft/seat behaviour. No new binding for either. |
| J / C / F5 | Cruise, free look, and pilot/chase views. A gunner's F5 chase follows the view aim. |
| N (pilot) | Reuse the aircraft's idle Deploy/Tow mapping. With a valid ground point in the selection reticle, engage orbit; a second press releases it. |
| N (gunner), right mouse | Toggle TV/IR with N; right mouse uses the existing gunner zoom action. Show the real bound keys on the HUD. |
| B / Left Alt | Select an available seat / dismount. B alone preserves the onboard orbit. |
| Mouse 1 / R / X or Z | Fire, reload, and select ammunition as allowed by the occupied weapon station. Pilot uses the orbit selection reticle only, with no firing assignment. |
| G | Existing aircraft decoy control if fitted. |

Use the existing retractable aircraft's speed/state-driven gear cycle for the first playable build. Confirm N in the current pack with real inputs; K is Iris. Keep pilot and gunner N mutually exclusive by seat.

The three port stations are unarmed in the airframe build. The later gameplay task uses a fuselage-relative elevation arc of -45 to +10 degrees and traverse of +/-25 degrees. Verify the marked block stays inside all three arcs in a steady default orbit.

## Vehicle data

| SBW index / role | JEG index / role | Initial seat position, blocks (x, y, z) | Control and view |
| --- | --- | --- | --- |
| 0 pilot | 0 pilot | (0.608, 2.430, 9.403) | Enclosed, hands banned, body drawn in exterior seats when posed. Full mouse stick; forward view through canopy. |
| 1 M61 / 25 mm display | 1 dual 20 mm operator | (1.440, 1.728, 5.617) | Enclosed, hands banned, hidden passenger at first. Independent port camera; game aim clipped to visible aperture. |
| 2 Bofors | 2 40 mm operator | (1.440, 1.728, −2.236) | Enclosed, hands banned, hidden passenger at first. Independent port camera and its own gun state. |
| 3 M102 | 3 105 mm operator | (1.440, 1.728, −4.486) | Enclosed, hands banned, hidden passenger at first. Independent port camera and its own gun state. |
| 4 unarmed cockpit seat | 4 co-pilot | (−0.608, 2.430, 9.403) | Enclosed, visible seated passenger, free look; no ambiguous shared pilot input. Explicitly take seat 0 for control. |
| 5 unarmed cockpit seat | 5 flight engineer / observer | (0, 2.322, 8.667) | Enclosed, visible seated passenger, interior view and read-only system status. |

- **Seat limits and exits** Start with normal aircraft free-look limits for seats 0, 4 and 5, then trim against cockpit glass and view clipping. Gun seats look left by default. Give them a sensor view wider than the gun's game aim arc, clamp weapon aim per station, and show a limit marker when the two diverge. Confirm eye heights and stage interior clearance in the registered model. Use exterior ramp-side dismount positions checked for blocked space.
- **Engine** `engine.type: jet` with turboprop aircraft settings. Prototype at 0.025 b/t² acceleration, a game cap of 4.5 b/t, clean stall at 1.55 b/t and rotate just above clean stall. Bush-plane references are 0.02, 2.5, 0.95 and 1.05. Start from its 0.95 friction and tune gear drag, braking and yaw to the large airframe. Use a lower pitch and roll response than the bush plane and check speed/height hold stays comfortably above the clean stall limit. Treat mass, engine energy and every tuning number here as a first-pass game choice.
- **Armed** Three independent enclosed gun stations. Left/port is +X in vehicle data, +Z is forward. `rig.json` maps four muzzle markers from the source model, one per tube feed. Inspect them again after moving the posed barrels; projectile spawn, recoil, flash and the visible bore must agree.
- **SBW animations** Idle and both gear clips map to `animation.ac130.*`. `barrelAction` and `move` provide the renamed 40 and 105 recoil clips. `rot_barrel` and `rot_barrel2` become separate rotary spinners driven from JEG RPM. Discard SBW gun-idle and muzzle-flash animation channels and use JEG fx and live weapon state. `move_prop1…4` are individual engine-relative pivots. `move_wingFL/FR` are outboard ailerons; `move_tailWingHL/HR/V` are the elevators and rudder. [Complete source-to-JEG bone map](rig.json)

## Hitbox

Coordinates in blocks from the rig. The ranges below seed a fitted pass on the registered model, including gear-up and flaps-out poses.

| OBB part | Model part it covers | Centre / size plan | Armour |
| --- | --- | --- | --- |
| body | Radome, cockpit, cabin, lower gear fairings and narrowing tailcone | Fit separate slices to x −2.85…3.08, y 0.49…5.86, z −17.53…12.27. Start with short tapered nose and tail slices and narrow upper/lower chord boxes. | Light airframe body profile |
| body | Each wing | Split root, inner panel, outboard panel and tip by their changing chord and height. Measured full panel spans are x ±1.34…20.22, y 3.64…5.01, z −3.86…1.64. Fit flaps down where needed. | Light skin |
| body | Split horizontal tail and vertical fin/rudder | Fit both horizontal panels separately to x ±8.11, and step the thin swept fin up to y 11.82. Keep the space beneath the tailplane open. | Light tail |
| main_engine / sub_engine | Four nacelles | Four separate boxes, roughly 1.35 × 1.83 × 4.85; x ±5.19 / ±10.40. Start by grouping inners/outers in current part types. Add independent per-engine health in the airframe task if it can ride the current damage path. | Engine damage profile |
| body / wheel_left / wheel_right | Outer visible gear, tyres, tanks and mount housings | Gear boxes follow their deployed pose. Fit tanks separately and keep the crossing gap between them and the wing. Omit spinning prop disks and very thin antennas from player walking collision. | Component-specific |

- **Model bounds** x ±20.2203, y −0.0041…11.8196, z −17.5317…12.2683. Ground datum is at y 0 within 0.005 blocks. [Fit extents](rig.json)
- **Entity `sized(w, h)`** Begin with about 6.0 × 5.9 for fuselage core fallback; use the fitted envelope for broad-phase, culling and strikes. Ensure a wingtip stays rendered when only that part is in view.
- **Must fit past / under** Reserve a 48-block-wide runway for the initial test, then test tighter taxi lanes and trees by starting with the actual wingtip profile. On-foot player must clear the free space under each wing and stop at nacelles and gear.

## Behaviour

- **Orbit flow in Minecraft** The pilot marks a ground block, sees the marker and then engages with N. Validate a stable airborne state, ground point, world border, loaded area and terrain clearance on the server. Enter a steady left pylon turn around that point, using a configurable 128-block radius and 96-block height above the point, displaying about 30 degrees of bank and holding entry speed with a floor of 1.3 times clean stall speed. Show acquisition and hold separately. Any pilot flight input, throttle/brake, N release, stall, damage that makes the hold infeasible, or invalidated ground point returns to manual. Decouple a crew camera from flight input so looking and aiming at a gun station doesn't cancel the orbit.
- **Solo handoff** Keep the orbit state on the aircraft when seat 0 becomes vacant via the seat switch. The server flies it while the same player occupies a gun seat. Seed pilot prediction with the authoritative current pose, speed and controller state when taking seat 0 again. Resume manual at first pilot control input. Test takeover with a different player, dismount, disconnect and no remaining crew. Release an unattended orbit into the existing unpiloted failsafe.
- **Limits and protection** Explicit player-only weapon input, current seat and its own cooldown validated on the server. Reuse block damage gamerule, adventure/spawn protection, claim events, server projectile budgets and world border. No target-driven chunk loads. Give blocked/out-of-arc aim clear feedback on the HUD.
- **HUD** Inter and Material icons, with airspeed, altitude, flaps, gear, engine state and orbit status on the pilot display. Gunner has TV/IR and zoom state, ammo, heat/reload, actual bore marker and out-of-arc status. Use the chase-camera mechanism for aim in F5 and the sensor eye in first person. Use only synced state. IR is a game shader overlay, independent per viewer.
- **Damage and wreck** Reuse aircraft smoke, sparks and fire thresholds and wreck physics. A disabled nacelle stops driving its visual prop; reflect actual part state in gauges and audio. Confirm wheels/flight model settle without airborne yaw snaps and a destroyed orbit controller disengages.

## Weapons

| Weapon | Minecraft projectile path | Game effective range | Tracers / impacts | Recoil / heat / reload |
| --- | --- | --- | --- | --- |
| Paired 20 mm M61 | Swept autocannon profile, alternate two port apertures from seat 1 | 400 blocks | Existing short tracer and surface effect; fire origin verified from both port barrels | Spin-up and staggered barrels, existing heat/cooldown and AP/HE-family ammunition adapted to 20 mm |
| 40 mm Bofors | Existing autocannon shell family from the middle port, seat 2 | 600 blocks | Single visible tracer plus client impact at range | Short recoil clip, separate magazine and reload state |
| 105 mm M102 | Existing howitzer shell family from the aft port, seat 3 | 800 blocks | Readable launch and hit visuals with ordinary claim/destruction checks | Single shot and long reload; run its own recoil clip and distinct heavy report |

Ranges are sandbox gameplay targets for hit visibility and projectile lifetime. Pin cadence, reload, game damage and muzzle orientation against the existing JEG profiles and the playtest.

## Pack interplay

| Mod | Pack configuration | Cooperation | Fallback | Test |
| --- | --- | --- | --- | --- |
| Carry On | Sneak-use can pick up entities | Add `jeg:ac130` to both `data/carryon/tags/entity_type/entity_blacklist.json` and legacy `entity_types` path at registration | Normal boarding | Empty-hand sneak-use boards/opens context instead of lifting aircraft |
| Iris / Photon | K toggles shader; Photon shader installed | Reuse N per seat; validate modern cockpit, IR readability, nav glow and both mesh paint paths | Base rendering and TV view | Key audit against packed controls; visuals with and without shaders |
| Sable | Optional moving assemblies | No moving-block interior in first build; rely on vehicle-relative seat transforms and existing contraption collision hooks | Normal collision on ordinary terrain | Taxi near a Sable assembly if the pack enables it |
| Claim mod | Server claim checks | Route shots and wreck damage through the existing protection events | Vanilla border, gamerules and permissions | Land and fire at practice blocks across a disposable claim boundary |
| Server range | 192-block entity range on yftm | Near/far engine and gun track handoff at entity range, far observers up to the guide's ~1,024-block track envelope | Ordinary positional audio | Observer just inside/outside 192, then far field, under pack settings |

## Sound

| Layer | Recording / current source decision | Variants | Driven by | Loop / one-shot |
| --- | --- | --- | --- | --- |
| Start, idle, load, shutdown | Audit the permitted SBW C-130 engine/start take as a candidate. Source voice-free cleared real T56 exterior, cabin and flyover recordings if needed. | Exterior, interior and distant via aircraft range pipeline | Power, spool, throttle, failures | Start/stop one-shots; 15–20 s separate steady idle and load loops |
| Landing gear, flaps, brakes, roll | Real aircraft motor and mechanical recordings; reuse A-10 generic air/runway/tyre assets where suitable | Cabin and exterior distance variants | Gear/flap transitions, rolling speed and landing | Transition one-shots; steady runway roll loop |
| Twin 20, 40 and 105 impacts / reports | Audition JEG rotary, autocannon and howitzer sound families. Check permitted SBW Bofors/M102 recordings for closer match; choose distinct layers, muzzle, mechanism and stop tails | Exterior, interior and far tracks | Each cannon, spins, reload and cooldown | Individual reports, rotary cadence and stop; reload one-shots |
| Stall, flare | Existing generic stall horn and aircraft flare event; aircraft-specific warnings after source scan | Cabin / outside as appropriate | Authoritative stall/decoy events | Existing warning and one-shots |

- **Authenticity and reach** Source real cleared recordings during airframe integration and credit links, scan for speech, cut only steady material into 15–20 s loops with drift, and listen for cadence or phase seams. Start with the A-10 AircraftSoundRange mix shape, then tune T56 levels from a ground observer and an enclosed seat. Verify the 192-block handoff and far-track cutoff outdoors.

## Lights

- **Lamps (model px)** Measure from the refitted wingtip lenses, tail and landing housings during wiring. The rig puts the wing extremes at x ±323.52 px and wingtip height near y 75 px. Record each actual lens socket in rig before registering it.
- **Beacon / navigation** Red port, green starboard, white tail; flashing beacon on the fuselage. Check actual lamps from outside and correct state from inside. Visually confirm day and dark Photon sky at night.
- **Searchlight and moving parts** No searchlight in the first build. Landing lamps on a working gear pose only if the final lens is on the gear; any fixed wing-mounted landing light uses the landing/taxi state. Emit at the posed lens.
- **`openSeat`** False for all six. Instrument spill comes from visible light sources or lit screens.

## Interior, interaction and screens

- **Flight deck** Flight and navigation displays, engine indicators and master caution. Observe real glazing in both directions. Seat interactions work from exterior entry prompts. Gear/access panels remain cosmetic unless the eventual airframe owns their actions.
- **Gun stations** One in-seat screen per station with aim and status. Ammo enters a visible hold/weapon slot through the standard vehicle menu. Slots accept the intended stackable shell item. A shared onboard console exposes the overall state, and a flight engineer can read it without taking the pilot controls.
- **Fit and remove** No deployable modules or walk-in cabin in the first build. Use existing repair/paint inventory, cargo and ammo interfaces. Service and paint on the ground, with prompts and benign slots marked for sorting.
- **Windows and light** Use the mesh glass pass in both directions and test in-world after adding a glass tint. Add actual warm cabin fixtures and powered instrument light. Measure light spill without filling the whole cabin with uniform brightness.

## Road-vehicle basics (if it drives on wheels)

Aircraft taxi only. Tune a gear-safe turning radius in the sandbox with the stock taxi/brake input, verify all three gear paths and show approach lights on the runway. Dedicated road brake/reverse lighting and horn are outside the aircraft's interface.

## Player checklist (before hand-over)

Status for the airframe build. Only offline model review has run so far.

| Area | Guide check | AC-130H check |
| --- | --- | --- |
| Interaction | Right-click visible fittings | Pending. Verify boarding and cockpit prompts from the ground. |
| Interaction | Fit and remove from the intended place | Pending. Use the existing parked service/paint and ammo menus. |
| Interaction | Input accepts the form players carry | Pending. Verify shell stacks and repair items. |
| Interaction | One interior function console | Pending. Pilot and engineer see common state. |
| Interaction | Module UI belongs on the module | No placeable modules. Station view belongs to its occupied seat. |
| Interaction | Prompts follow the player | Pending. Pilot sees real orbit binding, gunners see sensor/fire controls. |
| Interaction | Inventory Profiles Next sorting | Pending. Verify storage/weapon menu handling. |
| Sound | Installed blocks keep their sounds | No placeable blocks. Check actual gear, seat and weapon transitions. |
| Interaction | Inputs have accessible slots | Pending. Load and unload ammunition in standard slots. |
| Model | No flicker around model | Pending in-game. Offline front, both sides and top inspected. |
| Model | Block entity renderers | No onboard fitted blocks. |
| Model | Interior blocks don't protrude | No block placement. Verify occupants, instruments and barrel recoil stay clear. |
| Model | Tyre size | Checked proportions in offline side and front. Verify in-game gear stance. |
| Model | Tyres before floor | Parked ground datum recorded; check tyre contact and interior entry in-game. |
| Model | Live instruments | Pending. Power, speed, altitude, gear and engine failures update. |
| Model | See through glass both ways | Openings visible offline. Test translucent render pass in pack. |
| Model | Visible 3D source | Pending. Verify cockpit/cabin lamp meshes. |
| Model | Turning radius | Pending. Taxi and measure a full turn at low speed. |
| Lights | Tail/brake/reverse action | Road lights not applicable. Verify aircraft navigation and landing/taxi lights. |
| Lights | Working-state lights on posed parts | Pending. Verify a gear-mounted light only emits while in position if used. |
| Lights | Visible warm interior lamp | Pending. Check in cockpit at night. |
| Lights | Interior light comes from real fixtures | Pending. Lights extinguish when unpowered. |
| Camera | Whole aircraft and steady hard turn | Pending. Verify F5 frames the full span, and gun views track independent aim. |
| Sound | Recognisable real recordings | Pending source and listening review. |
| Sound | No voices in sound assets | Pending speech scan. |
| Sound | Long, varied loops | Pending 15–20 s idle/load and cockpit tracks. |
| Sound | Steady-only loops | Pending start/stop isolation. |
| Sound | Vanilla-like feature uses familiar cues | No fitted vanilla blocks. Check menu and reload cues. |
| Sound | Steady equipment quieter than engine | Pending cockpit and observer mix. |

## Tests

- **Focused game tests** `Ac130FlightClientGameTest` for takeoff, landing, gear transitions and orbit/manual takeover from seats 0 and 1. `Ac130GunnerClientGameTest` for all three seats, independent aim/TV/IR/zoom, correct left muzzle, game trajectory range and protection. Add only where real play exposes a bug or to pin a measurement.
- **Hitbox** Fit and audit against the posed mesh and boxes. Walk the wing/gear openings at a rotated heading, place a block at each strike point, test near misses, inspect F3+B, and check nacelle hit registration and real gear states.
- **Sound** Check OpenAL per seat, far handoff, rolling/friction, start and stop, each movable part, each weapon and ground flyby delay/Doppler. Record audio evidence when assets are ready.
- **Screenshots** First and third person, pilot and gunner, day and starry night, gear up/down, attack test against markers, fitted bounds and wreck. Offline evidence for this refit follows. [Orthographic views](review-orthographic.png) · [Port close-up](review-port-stations.png)
- **Pack runs** Use a disposable packed client through the team lock. Test Carry On, Iris/Photon and claim interactions in the full pack and isolate only the mod implicated by a failure with `-PpackExclude`.
- **Shared regressions** If shared flight, seat or audio code changes, run only the relevant covered classes. Begin with the existing bush-plane/A-10 flight or Mi-28 gun camera test depending on the touched path; no release suite here.
- **Sandbox** `AC130Airframe`, disposable copy with a long flat runway, visible taxi lines, safe markers, a few obstacle props near the threshold and a ground observer station. Keep dedicated space for 40-block wings and takeoff rolls. Test manual, crewed orbit and solo orbit, including cancellation/re-entry.

## Open questions for the user

- **Variant** Recommend the earlier H because the pinned model already has two six-barrel forward mounts. If a late H is preferred, blank the forward ports and keep seat 1 as a sensor operator. The historical bracket is covered in [RESEARCH.md](RESEARCH.md).
- **Gear** Recommend retractable gear driven from the existing aircraft state first. Keep automatic flaps initially; a manual gear binding is a later UX change only if play requires it.
- **Orbit** Recommend explicit selection and one context key; keep server-controlled flight while occupied and cancel on deliberate pilot flight input. Tune hold tolerances and valid game marker distance from play.
- **Audio and optics** TODO verify source rights and voice-free takes for T56 start/idle/load, choose whether the pinned 40/105 recordings are suitable, and confirm the exact lamp/emitter positions from clearer exterior references. No runtime asset registration or new sound assets in this brief/refit stage.
