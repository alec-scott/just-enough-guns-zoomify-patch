# Regional and cliff outposts: design and interface plan

Design only. No runtime file, template, save or pack was edited, and nothing was launched. Every "measured" figure below was read from the repo or from the 26.1.2 server jar (`build/ac130-flaps/g/caches/fabric-loom/26.1.2/minecraft-extracted_server.jar`). Anything marked **UNMEASURED** needs the scan in section 9 before it is relied on. Proposed numbers are labelled *proposed*.

## 1. What exists now (read from code)

| Item | Fact | Where |
|---|---|---|
| Vanilla start rules | Biomes: desert, plains, savanna, snowy_plains, taiga, `#is_mountain`, grove. `max_distance_from_center` 80, `project_start_to_heightmap WORLD_SURFACE_WG`, `terrain_adaptation beard_thin`, spacing 32 / separation 8 / frequency 0.2, 10-chunk village exclusion. | server jar `worldgen/structure/pillager_outpost.json`, `structure_set/pillager_outposts.json`, tag `has_structure/pillager_outpost.json` |
| Start replacement | `Structure.generate` is wrapped in `OutpostGenerationMixin`. Unless the 1-in-10 vanilla hash hits, `OutpostGeneration.yard()` builds ONE rigid `PoolElementStructurePiece` from a chosen `jeg:outpost/yard_*` template, random rotation, centred on the vanilla start. | `mixin/OutpostGenerationMixin.java:23-37`, `outpost/OutpostGeneration.java:95-108` |
| Vanilla preserved | 10 % of starts (`floorMod(site(seed,x,z),10)==9`) keep the vanilla generator and save `jeg:intentional_vanilla`. Pack disabled = vanilla. | `OutpostGeneration.java:55-57`, `OutpostGenerationStartMixin.java` |
| Variant choice | Pure function of seed, start position and `getBaseHeight` samples (5x5 grid, 20-block step, so ±40). Airfield: dry, relief ≤5, 30 %. Highland: elevation ≥32 or relief ≥14 or MOUNTAIN. Else Depot (75/50/25 % by region) or Field. No world state, so it is chunk-order independent and stable. | `OutpostGeneration.java:59-90` |
| Templates | `yard_field/depot/highland` 48x25x48. `yard_airfield` 80x25x80, core offset (16,0,32). `yard_v1` legacy, out of pool. Floor y0, feet y1, template air clears terrain to y12. | `design/pillager-outposts/structure/README.md`, `Outposts.demo` size check, `layout.json` |
| Hard-coded frame | centre (24,1,24); lamp (24,5,45); bell (17,1,47) (old (20,1,47)); guard posts (19,34),(29,34),(16,19),(32,19) plus (11,15),(37,15),(11,33),(37,33), airfield +(6,-2),(42,-2),(-6,16),(54,16); bounds 48x25x48 (airfield (-16,0,-32)..(63,24,47)). | `OutpostSites.java:131-134,150-155`, `OutpostGuards.java:145-153`, `Outposts.java:143-146` |
| Site save | `outpost_sites_v1`. Codec stores origin, rotation, roster, assets map(key->UUID), `variant` (`intRange(0, 4)`), `layoutVersion`, conversion data. Every field added later was `optionalFieldOf`. | `OutpostSites.java:34-55` |
| Discovery | On chunk load, only `start.getPieces().getFirst()` is inspected; its template id is looked up in `YARDS`. Extra pieces after the first are ignored. | `Outposts.java:131-147` |
| Region | `OutpostRegion.of(biome)` at the site centre, evaluated at install/deploy time (biome is fixed, so it is stable). 12 values. | `OutpostRegion.java` |
| Fleet | Per region: pickup west, pickup east, one "pad" vehicle at (34,1,25), sentry at (29,1,29), colours. Airfield adds `truck_west` (-8,28), east Yx100 (56,28), AH-6 (8,-16) and Mi-28 (40,-16) pads, flak (-12,12,2) and (60,12,2). Asset slots: 4, airfield 10. | `OutpostVehicles.java:46-135`, `OutpostDrivers.java:75-82` |

### Finding: three regions can never occur at a natural start
`OutpostRegion` has BADLANDS, JUNGLE and FOREST, but the vanilla tag contains none of them (`#is_mountain` has no badlands, jungle or forest members). Their fleets and decor are reachable only through migrated or oddly placed sites. Reachable at natural starts: DESERT, PLAINS, SAVANNA, SNOW (snowy_plains, grove, snowy_slopes, frozen/jagged peaks), TAIGA, MEADOW, CHERRY (cherry_grove), MOUNTAIN (stony_peaks and other `is_mountain` members). *Check `is_mountain` membership against the jar before final wording.*

### Finding: the sea is never in the start biome
No ocean, beach or river biome is in the tag. A site can only have "nearby sea" when an eligible inland biome borders water within the scan radius. How often is **UNMEASURED** (section 9).

## 2. Interface plan: replace hard-coded coordinates with a layout record

Every new family needs its own frame. The cheapest change that keeps all existing behaviour: a `OutpostLayout` record per family, filled with today's constants for variants 0-4, read through `site.layout()`.

```java
record OutpostLayout(
    String id,                 // "field", "polar", "cliff" ...
    Vec3i size,                // 48,25,48 | 96,56,72
    BlockPos coreOffset,       // airfield (16,0,32); added before rotation
    BlockPos centre, BlockPos lamp, BlockPos bell,
    List<BlockPos> posts,      // guard homes (feet)
    List<Slot> slots,          // vehicles and guns, see 3
    List<Pad> helipads,
    List<Arc> arcs,            // fire arcs, see 6
    List<Route> routes,        // polylines for OutpostPursuit/RouteSearch
    boolean upgradeable)       // may OutpostUpgrade convert an old vanilla start into this?
```

Call sites to move onto it (each currently branches on `variant == AIRFIELD` or uses literals):
`OutpostSites.Site` ctor and `bounds()`; `Outposts.AIRFIELD_CORE`, `bell()`, `demo` width check, the discover mapping; `OutpostGuards.posts`; `OutpostVehicles.deployFleet/deployGuns/tick(slots)`; `OutpostDrivers.BAYS`; `OutpostHelicopter.PADS`; `OutpostFinalStand` (`+4` airfield offset, `renewAlert`); `OutpostRepairPlan` width; `OutpostUpgradePlan` base offset, bell and template name; `OutpostScenery` (`variant==AIRFIELD ? 3`); `Site.CODEC` `intRange(0, AIRFIELD)`.

Manifests already exist in JSON per variant (`yard_*.layout.json`); generate `OutpostLayout` tables from them in the build step, as `OutpostDecor.java` already is generated. No manifest parsing at runtime.

Persisted additions (all `optionalFieldOf`, so old saves load unchanged): `look` (string skin id), `flip` (bool), `modules` (list of {kind, origin, rotation, assets}). `variant` int range widens. **No downgrade path**: a world that has saved a variant above 4 cannot be loaded by the earlier jar (codec error). State this in the release notes.

## 3. Real vehicle roles that the code supports today

Crew model: ONE Pillager driver per vehicle, boarded by `VehicleEntity.boardOutpostDriver` (needs tag `jeg_outpost_vehicle`, a reservation by `OutpostDrivers`/`OutpostResponse`, within 2 blocks). It fires the vehicle's own weapons for that seat through `outpostCrewEngage` (picks weapon by target, aim error 2.5°, reloads on demand). No second seat is crewed by outposts today. The 30 % hit chance and 30 % damage scale in `OutpostVehicles` apply to the yard crossbow/sentry path.

| Class | Vehicles (seats, health, hull OBB half-extent) | Outpost status |
|---|---|---|
| A. Crewed ground, driver seat | `pickup_hmg` 3 seats, 150 hp, hw 1.15 hd 1.45; `pickup_tow` 3, 150; `pickup_rocket` 2, 150; `truck` 2, 280 (unarmed: guard shoots a crossbow); `lav150` 6, 270; `lav25` 9, 300 hw 1.26 hd 3.20; `lavad` 3, 300; `yx100` 4, 600 hw 1.84 hd 3.48 | In `Fleet` today. Pads: pickup bay 5x7x4, tank pad 9x9x6. |
| B. Unmanned auto-defence | `flak` (220 hp, hits aircraft only, range 192, min height 4); `sentry` (80 hp, 4-round bursts every 30 ticks, 64 radius); `hpj11` (300 hp, extends `AutoDefenceEntity`, no outpost wiring); `speedboat` (extends `AutoDefenceEntity`, 6 seats, 200 hp, no outpost wiring) | flak and sentry wired through `OUTPOST_TAG`. hpj11 and speedboat would need the same tag and `orderTarget` call. |
| C. Crewed shell gun | `mk42` (1 seat, 350 hp, OBB hw 1.98 so a 4x4 footprint, gunhouse about 4.1x4.8x3.6, muzzle at rest (0, 2.16, 6.94), elevation -15..85, 40 rds/min, 20-round drum, HE/AP/cluster/incendiary); `bl132` (400 hp, hw 2.82) | **Not outpost-ready.** `Mk42Entity` extends `ShellGunEntity extends VehicleEntity`, not `AutoDefenceEntity`: no `orderTarget`, no `OUTPOST_TAG`, not in `OutpostVehicles`. Can the yard-driver path lay a shell gun? **UNPROVEN**; needs a spike (4.2). |
| D. Air sortie | `ah6` 72 hp, `mi28` 110 hp (one pilot; `EnemyVehicleController` flies it `solo` when the controller is a Pillager) | Airfield only: pads r6 and r9, 17-block collision-free column checked at deploy (`OutpostVehicles.place`). |
| E. Not supported | `ch47`, `a10`, `tom6`, `ac130` (no AI controller kind); `bmp2` (raid only); `plz05`, `howitzer`, `mortar`, `tow`, `type63`, `bulldozer` | Do not place. |

"Fully operable" in this plan therefore means classes A, B, D now, and C after the spike. Multi-seat gunner roles (rear HMG on a pickup, LAV turret gunner) need a seat map extension in `OutpostDrivers`; recommended as later work, not part of this patch.

### 3.1 Motor-pool by family (proposed; only class A/B/D types)

| Region group | Slot P1 / P2 (pickup bays) | Pad vehicle | Sentry/flak |
|---|---|---|---|
| Woodland guerrilla (PLAINS, MEADOW, CHERRY, TAIGA) | `pickup_hmg` / `pickup_rocket`, olive, camo paint | `lav25` or `yx100` (hash) | sentry + 1 flak on the tower deck |
| Arid (DESERT, SAVANNA) | `pickup_tow` / `pickup_hmg`, sand and tan | `lav150` or `truck` | sentry + 1 flak |
| Polar (SNOW) | `pickup_hmg` / `pickup_tow`, white and light blue | `yx100` | sentry + 2 flak |
| Highland, Airfield | existing | existing | existing |
| Cliff airbase | see 7 | 1 tank + 1 LAV + 2 pickups + truck | 3 flak, 1 sentry, 2 Mk42 |

Per-family selection of the two pickup types and the pad vehicle is by `mix(site hash)` so two outposts in the same region differ, and a given outpost always gets the same fleet (the fleet is stored in `Site.assets` once deployed; replacements use the same slot key and type).

## 4. Regional families

Shared rule: every 48-grid family keeps the gameplay frame of section 1 (gate, tower door and chest, posts, lamp, bell, bays, sentry plinth, routes). That is what keeps `OutpostGuards`, `OutpostFinalStand`, `OutpostRepair`, `OutpostUpgradePlan` and every existing test valid without edits. Variety comes from silhouette and materials, not from moving the frame.

| Id | Variant int | Region weights | Silhouette and palette | New work |
|---|---|---|---|---|
| `field` | 1 (exists) | PLAINS, MEADOW, CHERRY, TAIGA, OTHER | hooped camo tents, hip-roof command marquee, canvas ridges, sandbags. Camo is already mixed green wool and terracotta. | `look` skins: woodland (green/brown), cherry (pink-tinted leaves only in decor, keep camo), taiga (dark, spruce) |
| `depot` | 2 (exists) | DESERT, SAVANNA, BADLANDS | stacked containers, gantry crane | skins: sand, ochre |
| `highland` | 3 (exists) | MOUNTAIN | stone and timber gable | keep |
| `airfield` | 4 (exists) | flat dry any | twin deck | keep |
| `polar` | 5 (new) | SNOW, high TAIGA | sealed modular base: white and light-grey concrete, packed-ice trim, a radome on the tower, snow-berm wall (white concrete powder is forbidden: it falls), blue-lit corridors, heated vehicle shed with closed door frames | one 48x25x48 template, same frame |
| `kasbah` | 6 (new) | DESERT | mud-brick and sandstone fort, round corner towers, shaded courtyard | one template, same frame |
| `stockade` | 7 (new) | SAVANNA, PLAINS (low weight) | acacia/oak palisade, thatched roofs, watch platforms, trench | one template, same frame |
| `cliff` | 8 (new) | steep terrain only | section 7 | large template plus manifest |
| coast kit | module | any family when sea is near | section 6 | module templates |

Note: an earlier build note bans "snow blocks" in templates; I did not find the reason. Confirm before using `snow_block` or `powder_snow` in `polar` (powder snow is a hazard; use white concrete, quartz, packed ice).

### 4.1 Selection (replaces `choose`)
```
roll = floorMod(site(seed,x,z), 100)                 // stable, existing hash
if vanilla(seed,cx,cz) -> vanilla (unchanged)
if cliffEligible(...)  and roll2 < 55 -> cliff        // 6.3
if dry && relief<=5 && roll<30 -> airfield
else family by region weight table (below), look = mix(hash)%looks, flip = mix2(hash)&1
```
Region weight table (proposed, percent): PLAINS field 45 stockade 25 depot 15 highland 15; MEADOW/CHERRY field 55 highland 30 stockade 15; TAIGA field 45 polar 25 highland 30; SNOW polar 55 highland 30 field 15; DESERT kasbah 45 depot 40 field 15; SAVANNA stockade 40 depot 35 field 25; MOUNTAIN highland 70 polar 15 field 15.

### 4.2 Variation inside one region
Four independent stable axes, all derived from the one seed hash and saved: family (template id in the start piece), `look` (a template per skin, so no runtime recolour; it is also written into `Site.look` for decor/paint), `flip` (a pre-mirrored template `<family>_m`, since a rigid pool piece cannot be mirrored), rotation (existing, from `context.random()`, saved in the piece). Plus the existing five decor scenes per region and the fleet permutations of 3.1. For TAIGA that is 3 families x 2 looks x 2 flips x 4 rotations before decor, not counting fleet. Reload re-reads the template id and Site; nothing is re-rolled.

## 5. Terrain, size and rotation

* 48-grid families: unchanged behaviour. Floor at y0, air to y12, hills above y12 are left alone (structure void), `beard_thin` adaptation from the structure JSON. Relief is not checked for these today beyond the variant choice; the upgrade path fills only shallow holes.
* Rotation: `Rotation.getRandom`; local to world is `origin + local.rotate(rotation)`. For non-square footprints (cliff 96x72) store the rotated bounds in the layout's `bounds()`; do not assume square.
* Footprint limit: pieces must stay within ±80 of the start centre (`max_distance_from_center`). The cliff piece's half-width is 48 on x and 36 on z, so its centre may move at most 32 horizontally in the worst orientation. Extra pieces are appended to the same `GenerationStub`, not generated by jigsaw.

## 6. Coast kit: crewed naval cannons

### 6.1 Detection (deterministic, pure noise)
From the site centre, 16 azimuths (22.5°), radius 24 to 128 step 8. A cell is *water* when `getBaseHeight(WORLD_SURFACE_WG)` is above `getBaseHeight(OCEAN_FLOOR_WG)` and the surface is at sea level (`getSeaLevel()`). A *shore cell* is the last land column before water with height ≥ sea level + 3. Choose up to 2 batteries on the two nearest shore cells at least 40 blocks apart.
Cost bound: 16 x 14 radii = 224 column samples per outpost, plus a 12x17 relief check on 2 candidates. Within the generation budget used by `variant()` (25 columns today).

### 6.2 Battery module (proposed, local frame x east, y up, z south = seaward)
Size 11 (x) x 12 (y) x 21 (z). Floor at y4 over a 4-block pier of stone columns (y0-3) so the module stands on uneven shore; relief across the footprint must be ≤ 3, otherwise skip this shore cell.

| Local | Content |
|---|---|
| ready room x 2..8, z 0..8, y5..8 | ammo racks (barrels, existing), a guard post (feet (5,5,4)), door north at (5,5,0) toward the outpost |
| stairs x 5, z 9..12 | up to the gun deck at y10 |
| gun deck x 1..9, z 10..20, y10 | solid floor 9x11 |
| Mk42 centre (5,11,14), yaw south | 4x4 hull footprint x 3..6, z 12..15 |
| parapet | only on the flanks and rear: x 0 and 10, z 10..13, and the rear z 10 wall, up to y12 |
| firing arc | **no block above y10 inside 8 blocks of the gun centre in the sector within 70° of south** (barrel tip is 6.9 ahead and drops about 1.8 at -15°). 140° total. Bunker mass behind is free. |

Real-world match: a 5"/54 mount sits on a deck with a ready-service room below; the layout keeps magazine and gun house separated.

### 6.3 Guns and crew
* One Mk42 per module. Pillager gunner(s) for the mount: one on the seat, reserve post in the ready room.
* Targets (proposed): hostile players riding a `BOAT` or any vehicle that is on or over water within 160 blocks, plus the site's usual hostile-player filter. Not aircraft over land; flak owns those.
* Ballistics: use `Mk42Entity.BALLISTICS` (15 b/t, g 0.06): at 160 blocks flight time ≈11 ticks, drop ≈3.6 blocks; lead from `ShellBallistics` that the HUD already uses.
* Policy: same 30 % hit chance and 30 % damage scale as other outpost weapons (`OutpostVehicles.HIT_CHANCE/DAMAGE_SCALE`). Mk42 HE is 250 direct, 120 splash: must be scaled at `ShellEntity` damage creation, and block damage by outpost shells should be off. **Check what `ShellEntity` does to blocks today.** Rate limit: one burst of 3 per 6 s.
* **Spike (blocking):** run one Mk42 with a yard Pillager in seat 0 in a disposable world: does `boardOutpostDriver` accept an artillery vehicle, does `outpostCrewEngage` slew mount (turret yaw/pitch, 40 deg/s train) and fire a shell on its own, and does it lead a moving boat. If not, add `OutpostGun` (a small controller that sets `setAiTurretAim` and the weapon control directly, with the `OUTPOST_TAG` owner check as in flak). Do not make Mk42 an `AutoDefenceEntity`; it would change the player-owned mount.

## 7. Cliff airbase

### 7.1 Eligibility (all must hold; evaluated with pure `getBaseHeight`)
Candidate search: centres on a 16-block lattice within 32 blocks of the vanilla start centre, 8 facings (rotations by 90° and the two mirrored variants of the template), coarse to fine (coarse relief ≥ 30 over the existing 5x5 grid gates the whole search; at most 4,000 column samples, about 100 ms; one search per outpost start at generation only).

For each candidate (local frame below, `h0` = median apron height):
1. Apron x 0..95, z 36..71: samples every 8 blocks (12x5=60): max-min ≤ 6, all dry, `h0` ≥ sea+2.
2. Face line z=36 (12 samples): surface ≥ h0+30 on ≥ 11 of 12, with no sample below h0+22.
3. Rock mass x 8..87, z 0..35 (60 samples): surface ≥ h0+24 everywhere (hangar ceiling y16 plus 8 of roof).
4. Drop: surface at z=36 minus surface at z=48 ≥ 18 on ≥ 9 of 12 columns (slope ≥ 56°).
5. Biome at piece centre in `#has_structure/pillager_outpost`; not river.
6. Footprint within ±80 of the start centre.

If several candidates pass, take the lowest total relief; ties go to the lowest hash. If none pass, the start uses highland or airfield exactly as today (**fallback is the existing behaviour**). Players never see a partial cliff.

### 7.2 Feasibility among vanilla starts: **UNMEASURED**
Qualitative: only starts whose biome is `#is_mountain` or grove can have a face this tall (that tag is a minority of outpost starts), and 26.1 noise terrain rarely gives a ≥30 block drop in ≤12 blocks with a ≥6-relief apron below it. I do not know the hit rate. The bounded shift of ≤32 blocks raises it but also lets the piece leave the start's own biome and cross chunk-loaded structure neighbours. Required measurement (section 9): count of qualifying starts in N seeds, with and without the 32-block shift. Decision rule: if fewer than ~1 qualifying start in 40 mountain starts, make `cliff` a mountain-only ~30 % choice and accept that most worlds will see it rarely; do not lower the eligibility thresholds.

### 7.3 Local coordinate map (proposed; template 96 x 56 x 72; frame x east, y up, z south; rotation about the origin; face plane z=36; y0 = apron deck, feet y1; rock behind is template structure void unless noted)

| Zone | Bounds (x, y, z, inclusive) | Notes |
|---|---|---|
| Apron deck | 0..95, 0, 36..71 | built floor, edge wall y1 at z=71, 2 gates 8 wide at x 12..19 and 76..83 (z 71), clear 6 high |
| Main portal | 36..59, 1..9, 28..36 | 24 wide, arch top y9, doors as piers; tank hull hw 1.84 passes with 2-block margin |
| Motor hall | 30..65, 1..10, 6..35 | ground vehicle hall, lane x 33..62, z 24..36 |
| Pickup bay A | pos (35,1,20) min (33,1,17) max (37,4,23) entry (35,1,26), facing south | same as yard bay shape |
| Pickup bay B | pos (43,1,20) min (41,1,17) max (45,4,23) entry (43,1,26) | |
| Pad vehicle (tank/LAV) | pos (56,1,18) min (52,1,14) max (60,6,22) entry (56,1,27) | 9x9x6 as the tank pad |
| Truck bay | pos (47,1,10) facing south, min (45,1,7) max (49,4,13) | enters the lane x 33..62 |
| Hall sentry | pos (31,1,30) min (30,1,29) max (32,4,31), faces south | covers the portal |
| Heli notch W | x 6..33, z 12..36, open sky, floor y0 | two AH-6 pads centred (13,1,26) and (26,1,26) (r6 square, 13 apart, no overlap). Keep column to y+17 empty. Rock walls only on x 6, 33, and z 12. |
| Heli notch E | x 65..87, z 15..36, open sky, floor y0 | Mi-28 pad centre (76,1,27), r9 (x 67..85, z 18..36), column to y+17 empty |
| Control tower | x 44..52, z 40..48, y0..22 | glass cab y18..22; deck loot chest (49,19,44); door south (48,1,48); stairs inside |
| Gate/bell/lamp | gate x 44..51, z 71; bell (43,1,73) west of gate; lamp (48,5,70) with air switch (48,5,69) | keep one bell/lamp/chest so `OutpostGuards`, repair and loot rules still apply |
| Mk42 casemate W | gun (14,13,41) on ledge x 8..20, y12, z 36..44; arc 70° either side of south | access: shaft x 10..12, z 30..35 from the motor hall; parapet flanks only |
| Mk42 casemate E | gun (82,13,41) on ledge x 76..88, y12, z 36..44 | mirror of W |
| Flak 1/2 | (4,15,40) and (91,15,40) on face ledges 5x5 | roof-top flak is impossible: rock height varies; ledges are template-fixed |
| Flak 3 | (48,24,40) on the control tower roof (tower cab roof y23) | covers the aprons |
| Ready rooms | x 8..20, z 24..35, y12..15 under each Mk42 casemate | barrels, bunks, post |
| Guard posts | apron (30,1,56), (66,1,56); hall (40,1,30), (56,1,30); casemates (14,13,39), (82,13,39); tower deck (48,19,44) | 7, plus 2 in ready rooms |

Vehicle assets (12): `pickup_a`, `pickup_b`, `pad_vehicle` (yx100 or lav25), `truck`, `sentry`, `ah6_a`, `ah6_b`, `mi28`, `flak_w`, `flak_e`, `flak_t`, plus Mk42 `mk42_w`, `mk42_e` once spiked (13 with both guns). `OutpostVehicles.tick` slot count becomes `layout.slots().size()`.

### 7.4 Routes and arcs
* Ground route (for `OutpostPursuit`/`OutpostRouteSearch`): bay entries -> lane x 33..62 z 24..36 -> portal x 36..59 -> apron -> gate (12..19, 71) or (76..83, 71) -> outside. Min lane width 24 (portal), 8 (gates). Gates are narrower than the portal: the tank (hull width 3.7) needs ≥6, and the existing yard gate is 7 (x 21..27).
* Heli routes: up through the open notch only; no horizontal indoor flight.
* Arcs (layout `arcs`): sentry 360° from its plinth with a 64-block limit; flak: up-hemisphere 192 blocks; Mk42 casemates: ±70° of south, elevation -15..85, depth limited to 160 (naval) or the same 64-block outpost radius for players on foot (no shelling players on foot beyond that; keep the existing 64-block responsive rule).
* Roof and rock: no template content above y24 on the rock side, so the existing aircraft "rotor strike" checks at pad time do not hit rock; the cliff top is left natural.

## 8. Generation pool, persistence, migration and pending changes

1. **Pool**: `jeg_yards.json` today lists 4 rigid elements. Add the new ids; the mixin picks the element by template id (`yard()` filters `getTemplates()` by `SinglePoolElement` location), so the pool entries only have to exist. The cliff and its modules are NOT pool starts: the mixin builds the cliff piece directly (it needs the searched origin and rotation) and appends module pieces to the same builder.
2. **Reload**: piece list is saved in the structure start (template ids, positions, rotations). `Site` registers from `getPieces().getFirst()`. Rule: **the start piece is always the base**; modules after it are read for `Site.modules`. Nothing re-searches at load.
3. **Preservation**: intentional-vanilla marker, pack-disabled vanilla and the 1-in-10 hash stay exactly as they are. New code must not run when `OutpostGeneration.pool()` is null.
4. **Upgrade/migration** (`OutpostUpgrade.VERSION = 1`, `OutpostUpgradePlan`, world scan): `OutpostGeneration.variant(level, center)` is used by `OutpostUpgrade.java:156`. Give it a `fresh` flag. For upgrade, return only layouts with `upgradeable=true` (field, depot, highland, polar, kasbah, stockade, airfield if flat). Never cliff or coast modules for an old start (they need carving). Add a `generationVersion` constant so later weight changes do not retroactively change what an un-upgraded old start becomes. Add new template hashes to the upgrade verifier table and keep `docs/outpost-upgrade.md` in step.
5. **Final stand** (`OutpostFinalStand`): wave size is `3 * posts(site).size()` spawned in bursts of 4 over 160 ticks; larger layouts have more posts, so cap `posts` used for waves at 8 (proposed) or the cliff would spawn 27+ pillagers. The airfield-only `+4` offset and `OutpostHelicopter.renewAlert` become `layout.helipads()` driven. Pending final-stand edits by other tasks touch `OutpostGuards.spawn` and `Job`; keep new layout reads behind `site.layout()` so those edits merge.
6. **Open decision (needs the lead)**: the user wants ordinary vanilla outposts to keep vanilla behaviour. The current migration automatically converts approached unmarked vanilla starts (`docs/outpost-upgrade.md`, visits retry every 30 s). If automatic visits stay default-on, existing worlds' vanilla outposts do NOT stay vanilla. Recommend a config `autoUpgrade` default **off for worlds that existed before the pack**, with `/jeg outpost upgrade` as the opt-in. I have not changed this.

## 9. Verification plan (not run)

Offline: extend `verify_yard_v1.py` per family (frame contract, four rotations, state validity against the client jar blockstates), with new sections for the cliff manifest (bays inside hall bounds, arcs clear of template blocks, pad columns empty to y+17).

Disposable worlds, one JVM each, no player install:
1. Scan: a game test (dedicated server, no client) that, for 12 fixed seeds x every vanilla pillager start found by `locate`, runs the section 7.1 and 6.1 searches with real `ChunkGenerator.getBaseHeight`. Output: counts of qualifying cliff starts (unshifted and shifted), qualifying shore starts, mean search samples, p95 time. Passes if samples ≤ 4,000.
2. Generation equality: same seed with pack disabled equals vanilla; with pack on the 10 % vanilla branch is unchanged (existing `OutpostGenerationClientGameTest`).
3. Reload: save, reopen, compare piece ids/positions and `Site` (variant, look, flip, modules, assets).
4. Mk42 spike (6.3), then per class: driving/engaging tests like `OutpostDrivingClientGameTest` with the new bays.
5. Play-test with mcpfabric: walk each family, ride out of the cliff portal, watch heli takeoff from the notch, fire at a boat from the casemate. Run with `-PwithPack`.
6. Run through `team_run_check`; real Gradle exit code and COMPLETE markers. Test only the changed classes (project rule).

## 10. Unresolved

* Cliff hit rate and coast hit rate (section 9.1).
* Mk42 crew path (6.3 spike).
* `ShellEntity` block damage and damage-scale hook for outpost shells.
* Auto-upgrade default (8.6).
* Why snow blocks were excluded from templates.
* `is_mountain` exact membership.
* Whether extra, far-away module pieces generate cleanly when their chunk is not the start chunk (they should: bounding boxes are saved with the start; verify in step 3).
* Multi-seat crews (gunner roles) are explicitly out of scope.
* On-foot firing of bolt action, subsonic, infantry rifle and custom SMG is unverified (section 11.5).

## 11. Garrison loadouts by region, family and post

### 11.1 What is real today
* `OutpostGuards.LOADOUTS` is `combat_pistol, service_rifle, custom_smg, pump_shotgun`. A guard gets `LOADOUTS[(slot + variant - 1) % 4]` (`OutpostGuards.java:48,174`). Garrisons differ only by an offset, not by region or post.
* `equip()` calls `GunnerMobSpawner.reassessWeaponGoal`, which adds a `GunAttackGoal` with a random `AIType`, a random stop range (7 or 20) and a random difficulty 1-4 from the mob's own RNG (`GunnerMobSpawner.java:304-320`). Skill and range are random per guard, not per post, and are re-rolled on reload because goals are not saved. Regional differences must be set on this goal, not only on the item.
* The vanilla-pillager pool `GunEvents.DEFAULT_PILLAGER_GUNS` (10 guns): `assault_rifle, burst_rifle, service_rifle, light_machine_gun, semi_auto_rifle, combat_rifle, infantry_rifle, pump_shotgun, repeating_shotgun, minigun`. Not in any AI pool I found: `bolt_action_rifle`, `subsonic_rifle`, `semi_auto_pistol`. `custom_smg` and `combat_pistol` are used only by this outpost list.
* `OutpostWeaponsClientGameTest` proves live firing for vehicle weapons only. I found no test of on-foot guards firing bolt action, subsonic, infantry or custom SMG. I fired nothing (read-only, no launch). Every gun below is "AI-capable by code path, live firing UNVERIFIED" until 11.5 passes. `GunAttackGoal` decrements `GUN_AMMO` and fires any `GunItem`, with only `grenade_launcher` special-cased (`GunAttackGoal.java:3059-3075`); manual-action guns may need reload handling.

### 11.2 Posts and roles (from `OutpostGuards.posts`, 48-grid frame)
| Role | Local posts (feet) | Behaviour |
|---|---|---|
| GATE | (19,1,34) (29,1,34) | close, stop 7 |
| YARD | (16,1,19) (32,1,19) | mid, stop 12 |
| CORNER | (11,1,15) (37,1,15) (11,1,33) (37,1,33) | cross-yard cover, stop 12 |
| TOWER (new post on the tower deck near the chest at (25,16,6)) | one marksman, stop 20, holds position |
| PAD (airfield) | (6,1,-2) (42,1,-2) | compact, close |
| SIDE (airfield) | (-6,1,16) (54,1,16) | second gate pair |
| RESPONDER (final stand) | any post | close or mid, no specialists |
| INTERIOR (cliff halls, bunkers) | (40,1,30) (56,1,30), ready rooms | close |
| PIER (coast module gun deck) | (2,11,12) (8,11,12) | close |

Vehicle crews fire the vehicle's own weapons, so their hand gun only matters as role data.

### 11.3 Matrix (proposed; rows with two guns are picked by seed per guard)
Specialists: LMG is `light_machine_gun`; marksman is `infantry_rifle` or `bolt_action_rifle`. Never `minigun` or `rocket_launcher`. `equip` bypasses `GunnerProgression.selectGun`, so the global rocket and tier rolls cannot add one. Limits per site: LMG at most 1, marksmen at most 2 (cliff and airfield 3), at most 1 of each type among any 8 posts.

| Family (typical region) | GATE | YARD | CORNER | TOWER | RESPONDER |
|---|---|---|---|---|---|
| `field` woodland (PLAINS, MEADOW, TAIGA) | custom_smg / pump_shotgun | subsonic_rifle / custom_smg | custom_smg / repeating_shotgun | subsonic_rifle | pump_shotgun / custom_smg |
| `field` snowy | combat_rifle / service_rifle | service_rifle / burst_rifle | semi_auto_rifle | bolt_action_rifle | combat_rifle |
| `polar` | service_rifle / combat_rifle | infantry_rifle / service_rifle | combat_rifle | bolt_action_rifle (infantry fallback) | burst_rifle |
| `depot` arid (DESERT, SAVANNA) | assault_rifle | assault_rifle / burst_rifle | assault_rifle / LMG (one per site) | semi_auto_rifle | assault_rifle |
| `kasbah` (DESERT) | pump_shotgun / combat_rifle | assault_rifle | semi_auto_rifle / assault_rifle | infantry_rifle | repeating_shotgun |
| `stockade` (SAVANNA, PLAINS) | service_rifle / burst_rifle | service_rifle / burst_rifle | burst_rifle | semi_auto_rifle | service_rifle |
| `highland` (MOUNTAIN) | combat_rifle / infantry_rifle | infantry_rifle / service_rifle | combat_rifle | bolt_action_rifle | combat_rifle |
| `airfield` | combat_pistol / custom_smg | custom_smg | custom_smg / combat_pistol | semi_auto_rifle | custom_smg; PAD and SIDE: pump_shotgun (hangar security) |
| `cliff` exterior | semi_auto_rifle | infantry_rifle / bolt_action_rifle | service_rifle | infantry_rifle | combat_rifle |
| `cliff` tunnels and halls | pump_shotgun / custom_smg | repeating_shotgun | custom_smg | n/a | pump_shotgun |
| coast module outer guards | semi_auto_rifle | n/a | n/a | n/a | semi_auto_rifle |
| coast pier guards | combat_pistol / pump_shotgun / custom_smg | n/a | n/a | n/a | n/a |

Same biome, different family stays distinct: plains `field` is subsonic and SMG, plains `stockade` is service and burst rifles, plains `highland` is combat and infantry rifles. A taiga `field` and a taiga `polar` differ in class (SMG and shotgun against bolt and infantry marksmen).

### 11.4 Seed diversity and persistence
* Per guard: `floorMod(mix(siteHash ^ postIndex), row.size())` over the row for (family, look, role). Different sites of one family differ; one guard always gets the same gun. A replacement keeps its post index and so its role.
* Save the key as an entity tag `jeg_outpost_loadout:<gunId>` (no new save format) so reload and responder re-equip never re-roll. Legacy `variant 0` (crossbow) is untouched.
* Role sets behaviour through a new overload `GunnerMobSpawner.reassessWeaponGoal(mob, aiType, stopRange, difficulty)`: GATE, INTERIOR, PIER, RESPONDER stop 7 difficulty 2; YARD, CORNER stop 12 difficulty 2-3; TOWER and marksmen stop 20 difficulty 3. The existing overload used by vanilla, patrols and raids stays as is.
* Final stand (`OutpostFinalStand.service`) spawns on `posts(site)`; pass the role so responders use the RESPONDER column. Their wave slot must stop indexing `LOADOUTS`.
* Vanilla untouched: only `OutpostGuards.spawn` with `site.variant > 0` changes. Vanilla pillagers, `GunnerMobSpawner` conversions, raids, patrols, the intentional-vanilla 10 % and `GunEvents` pools stay as they are. No damage, tier or aggression config change.

### 11.5 Required live check before shipping
For each gun in the matrix, one disposable-world test (extend `OutpostGarrisonClientGameTest`): a guard at a post with that gun and a hostile player at 6, 12 and 24 blocks. Require a shot within 10 s, ammo falling, a magazine reload completing, and the role's stop range. Prove bolt action, subsonic, infantry and custom SMG first; if `bolt_action_rifle` does not fire or reload, replace it with `infantry_rifle` in the matrix. Then play one gate guard and one tower guard per family through mcpfabric.
