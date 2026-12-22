# Regional outpost generation contract

## Template inputs

The seven v2 core yards share gate, road, command floor, loot and rooftop sockets. Timber and canvas distinguish field and stockade, masonry and tiled roofs distinguish highland and kasbah, and industrial halls distinguish depot and polar. The airfield has a glazed control tower, hangar and separate lookouts. The coastal battery has a ready room and twin flank stairs. Rooftop fabric follows the local biome. Family accents use green terracotta for woodland, oxidized copper for depot, dark oak for highland, yellow for airfield, red for polar and cyan glazed terracotta for kasbah. A paired battery takes precedence with cyan trim.

New regional starts and their batteries use the v2 paths below. Saved .36 starts still resolve and repair against the corresponding unprefixed regional/ and cliff/ templates. Preserve the original four Field Camps, yard_v1 and all upgrade templates. The pool catalogs the four original Field Camps and nine v2 pieces. It excludes the nine historical regional pieces.

Run `python -B regional.py` from structure/ for the seven redesigned yards and battery, and `cliff.py` separately for the cliff. Use `build_field_camps.py --pool-only` for the catalog and `verify_yard_v1.py` to check membership and historical hashes. Supply the 26.1.2 client jar as the positional argument to regional.py and verify_yard_v1.py when needed.

Put rigid Java structure NBT in `src/main/resources/resourcepacks/outposts/data/jeg/structure/outpost/`. The pool is `src/main/resources/resourcepacks/outposts/data/minecraft/worldgen/template_pool/pillager_outpost/jeg_yards.json`. Each filename below is the path after `jeg:outpost/`, plus `.nbt`. Use local block coordinates, x east, y up, z south. Sizes and ranges below use x, y, z and inclusive endpoints. Save no entities. Use explicit air for clearance and structure void where natural terrain must survive. Keep old upgrade templates and identifiers unchanged.

| Saved variant | Template | Size | Site frame |
| --- | --- | --- | --- |
| 0 | yard_v1 | historical | unchanged |
| 1, 2, 3 | v2/regional/yard_field, v2/regional/yard_depot, v2/regional/yard_highland | 48 × 25 × 48 | origin at local zero |
| 4 | v2/regional/yard_airfield | 80 × 25 × 80 | core starts at template (16,0,32) |
| 5, 6, 7 | v2/regional/yard_polar, v2/regional/yard_kasbah, v2/regional/yard_stockade | 48 × 25 × 48 | same gameplay frame as field |
| 8 | v2/cliff/yard_cliff | 96 × 56 × 72 | origin at local zero, no core offset |
| optional second piece | v2/regional/coast_battery | 11 × 12 × 21 | independent origin and rotation |

`OutpostGenerationMixin` runs only after a valid vanilla overworld start. Pack off leaves vanilla untouched. The existing seeded 10% branch and its saved marker remain intact. Selection uses the world seed and original start chunk, a 5 × 5 noise survey at 20-block spacing, and worldgen rotation. Forest, jungle and badlands edge themes may replace the centre theme when they outnumber it and have at least five survey columns. No new start biomes. Missing or incorrectly sized optional assets fall back to a base yard or omit the battery. Never add a cliff or battery through migration, repair or demo placement. Keep the existing protected conversion and exemption checks for eligible legacy outposts including ruins.

## Shared Java interfaces

In `src/main/java/ttv/migami/jeg/outpost/`, use `OutpostSites.Site.variant` for the **placed** family. `site.profile.family()` is only the pre-fallback roll. Use `site.profile.version() == 0` for legacy sites and upgrades. Preserve their current logic. New profiles store `region()`, `relief()`, `dry()`, `seed()` and optional `battery()`. Use `pick(long salt, int count)` with independent stable salts for fleet, decor and role choices. Keep station IDs and guard home positions stable across replacement, reload and final stand. The current contract uses one physical template per family with seeded family, rotation, fleet and decor variation. No implicit mirror.

Use `site.at(x,y,z)` and `battery.at(x,y,z)`. Each equals world origin plus the local vector rotated around zero. Airfield site coordinates already include the core offset. Rotate local facing by the same rotation. Local south yaw 0 becomes 90, 180, -90 for clockwise 90, 180 and counterclockwise 90. Add 0.5 to world x and z after rotation for entity centres. Y values below are feet unless marked floor. Use `site.bounds()` for the main piece only. The battery is separate. Check its chunks independently before staffing or repairing it. Never stretch the main bounds across the gap.

## Ground and coast

For 48-grid families keep the gate, bell (17,1,47), lamp (24,5,45), tower, loot, posts, bays and lanes in the field frame. The original sentry is (29,1,29). The west roof flak at (7,9,41) and east sentry or flak at (40,9,41) face south. Keep the west road clear. Keep 4's existing pads and routes.

The battery faces local +z toward open ocean. Stone support y0..3, floor y4, ready room x2..8 z0..8 with guard (5,5,4), stairs z9..12 and gun deck y10. Slot `mk42_coast` at (5,11,14), south. No obstructions within eight blocks in the ±70° forward arc above the deck. Use flank access for guards. No runtime carving. Record the actual second piece transform, never infer it from the nearest water on reload.

## Cliff anchors

The searched pivot is local (48,1,36). The rock face is z36. Reserve z37..47 for constructed access. Natural apron tests cover z48..71. Main floor y0, open motor hall x33..63 z6..35, y1..10. Portal x36..59 z28..36 y1..9. Keep the entire x36..59 route south through the transition open. Reserve x0..95 z50..62 for a straight east-west strip with open ends and sky. Central gate x44..51 z71 and side gates x12..19 and x76..83 z71 have six clear blocks above the deck. Bell (43,1,70), lamp (53,5,70), switch (53,5,69). Tower x26..34 z37..45, door (30,1,45), loot (31,19,41), roof y23. Keep the tower out of the portal, gun arcs and strip.

| Stable slot | Centre | Clearance and route |
| --- | --- | --- |
| pickup_a, pickup_b | (36,1,20), (43,1,20) | five wide, z17..23, pickup_a via (39,26) and (39,37), merge from z41 toward x47.5 at z62 |
| pad_vehicle | (56,1,18) | x52..60 z14..22, six clear, south to z27 |
| truck | (49,1,10) | x47..51 z7..13, then x47..51 clear south |
| sentry_hall | (34,1,30) | x33..35 z29..31, south |
| ah6_a, ah6_b | (12,1,20), (25,1,20) | x6..31 z12..26 |
| mi28 | (76,1,19) | x65..87 z4..30 |
| mk42_w, mk42_e | (14,13,41), (82,13,41) | y12 ledges x8..20 and x76..88 z36..44, south ±70° |
| flak_w, flak_e, flak_t | (4,15,40), (91,15,40), (30,24,41) | five-wide ledges or tower roof, open above |

Helicopters lift vertically through fully excavated shafts y1..55. Leave divider x32 and the eastern divider x64. No horizontal indoor flight. Ready rooms x8..20 z30..35 and x76..88 z31..35 y12..15, with stair access behind the ledges. Keep casemate approach paths out of rotor columns. Guard homes (30,1,48), (66,1,48), (40,1,30), (56,1,30), (14,13,33), (82,13,33), (30,19,41). Keep the eight-post final-stand ceiling. Check live deployment against each vehicle's real hull before enabling the content.

## Terrain limits

The selector reads base-height noise and noise biomes. Cliff support preflight also reads base columns. Surface heights denote first air. A battery checks ocean-tagged biome, sea-level surface and depth at least three at four offshore points spanning 24 blocks. It needs all 231 foundation columns dry above sea and within three blocks of relief. Its independent rotation points toward those offshore samples. Only one battery can be attached. Do not install a generic module for any nearby pond.

The cliff coarse gate requires 30 blocks of survey relief. Test cardinal rotations at 16-block offsets within radius 32. The median of 60 dry apron samples is the feet height, at least sea + 2, with at most six blocks of total relief. At least 11 of 12 face samples rise 30 above the apron, none below 22. Nine must drop 18 by z48. The rock grid must rise 24 behind the face. Reject any finalist with insufficient remaining column budget. Reserve 3,223 columns for the finalist, within the 4,000-column search. Final support verification runs separately over 5,923 deck bearings. Reject fluid, overheight, missing contact and gaps deeper than OutpostTerrain.MAX_FILL. A saved foundation piece records the planned depths. During carving a temporary view of the chunk mask protects up to seven contiguous existing dry solid blocks starting at the first actual contact under each bearing. The original Blender mask and carving history remain authoritative elsewhere. Fresh placement rechecks contacts in its own chunk and fills only dry air with solid contact within the same six-block cap. Unexpected wet, non-solid or overdeep late contacts are logged and left untouched. No chunk can reverse placement in other chunks. The cliff command floor is polished deepslate at x30..34 y18 z39..43, outside the stairwell. Repair never adds below-deck supports.

These checks do not simulate caves, later trees, structure intersections, aircraft handling or a loaded vehicle's rotor sweep. The template must explicitly clear the shafts, portal, strip and transition to y55. Placement and flight tests must recheck actual block and vehicle clearance, including both runway ends beyond the template. The strip is a 96-block deck. Fixed-wing takeoff and landing remain unverified.

During fresh decoration the target chunk determines whether a dripstone pool would replace a dry cliff deck or its bearing. Leaves, snow and glow lichen from decoration are excluded from the shaft openings. No pruning runs at load, during repairs or on tick. Later snowfall is safe for flight only when the column has a single dry collisionless snow layer at deck level and clear air above it. Overhead blocks, deeper snow, unloaded columns and occupants still prevent use.

## Cliff traffic

West pilots approach past the hall sentry via (39,33) and (38,25) when coming from the apron. The doorway targets are (31,25) west and (65,25) east. The outer AH-6 pilot crosses the inner shaft via (16,25). Pilots wait for the entire shaft to clear within their walk deadline. The ground vehicle follows its bay lane to z41, merges toward x47.5 by z62 and stops at z66, clear of the gate pillars. A blocked advance can trigger a return. Reverse waits for the lane to clear within its own 1,100-tick deadline.

## Ownership and repair

Crew code must branch on `Outposts.CLIFF` before applying any 48-grid post, route or decor logic. Use `OutpostSites.deployed` and existing loss, quiet-period and defeat checks. Crew only verified working stations, with explicit Pillager orders for unmanned flak and sentries. Mk42 needs its own verified firing operator. Never infer one from ownership. Keep separate slots for secondary defences. Use the original placed family and piece transform for repair, including the airfield offset and independent battery. Protect player edits, loot and structure void. Never rebuild natural rock or cut new shafts during repair.
