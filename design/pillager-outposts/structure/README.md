# yard_v1 structure tools

`jeg:outpost/yard_v1` is the 48 × 48 rigid start for the selectable `jeg:outposts` data pack. Everything here runs
offline with Python 3.12 (`-I`); none of it starts the game.

| File | Use |
|---|---|
| `build_yard_v1.py` | Generates the template into `src/main/resources/resourcepacks/outposts/data/jeg/structure/outpost/yard_v1.nbt` and the layout manifest `yard_v1.layout.json`. Deterministic: the same script gives the same bytes. |
| `verify_yard_v1.py` | Checks the template and pack against the contract (below) and validates every block state against the 26.1.2 client jar's blockstate files. Pass the jar path if it is not in the Loom cache. |
| `interior.py` | Field-camp art inside the walls (x 2..45, z 2..44, minus the gate pillar cells; the tower roof rim may reach z 1 above y 15): command tower, camo tents, container depot, generator, grated pen, briefing pad, motor-pool bays, maintenance shed, painted roads. `apply(globals())` is called by the build. |
| `checkpoint.py` | Field-camp art for the perimeter and the south checkpoint gate: concrete and grille fence panels with piers, the gatehouse wings, observation slits, masts, the alert lamp header and the bell. Runs after `interior.apply`. |
| `preview_yard_v1.py` | Writes `<template>_plan.png` (top-down), `_south.png` and `_east.png` (elevations) for all four templates. Needs Pillow. |
| `nbt.py` | Minimal gzip NBT reader and writer used by the scripts. |
| `build_field_camps.py` | Builds four natural starts and the start pool, including the expansion in `airfield.py`. |
| `camps.py` | The per-variant geometry and the shared vehicle and sentry reservations. |
| `build_decor.py` | Biome decor scenes, their 36-combination validation and the generated `OutpostDecor.java`. |

The build writes the v1 base layout first, then `interior.apply(globals())` and `checkpoint.apply(globals())` replace
the art (the field camp, layout manifest `interior: field_camp_v2`) just before the palette is serialised. Outposts
already placed in a world keep the blocks they were generated with; only new placements use the new template.

## Field Camp starts (natural generation)

The `minecraft:pillager_outpost/base_plates` pool gives equal weight to four rigid starts,
`jeg:outpost/yard_field` (variant 1), `jeg:outpost/yard_depot` (2), `jeg:outpost/yard_highland` (3) and
`jeg:outpost/yard_airfield` (4).
`jeg:outpost/yard_v1` (variant 0) is legacy: it stays in the pack byte-identical (md5 pinned by the verifier) so saved
structures that reference it still load, but it is no longer in the pool.

| Start | Floor plan and silhouette |
|---|---|
| `yard_field` | Forward camp: hooped camo tents, a hip-roofed command marquee where the depot was, paired canvas ridges over the motor pool, a sandbag supply island, a stepped canvas roof and sandbag parapet on the tower, HESCO-style gate wings. |
| `yard_depot` | Logistics depot: stacked shipping containers (barracks and stores inside) under a gantry crane, a container module on the depot roof, a steel supply island, slit windows and a crane jib on the tower, stacked-container gate wings. |
| `yard_highland` | Alpine post: a stone and timber barracks under a steep tiled gable, an A-frame storage hall, a timber supply island, a pitched roof on the shed, a stone and timber tower under a tiled hip roof, gabled stone gate wings, stonier ground. |
| `yard_airfield` | Highland core with twin landing decks, an inset taxiway, two entrance booths and elevated glass lookouts. |

The airfield spans 80 × 25 × 80. Add (16, 0, 32) to each core-relative manifest position before rotating
the whole template. Side openings at z 14–17 and 32–35 join the core loop. The 21 × 21 landing zones
at (8, 1, −16) and (40, 1, −16) clear through y 24. The rigid piece uses vanilla surface projection
and terrain adaptation. The template supplies the floor at y 0 and does not fill ravines below it.

The four current starts keep the original housing and core coordinates. Field has 12 beds, Depot 4,
Highland and Airfield 6 each. The standard footprint remains 48 ? 25 ? 48. Only the legacy start
uses the narrower checkpoint described at the end of this document.

| Core-relative area | Inclusive block bounds | Clear height |
|---|---|---|
| South gate, axis x 24 | x 18?29, z 39?47 | 4 |
| Spine to tower forecourt | x 18?27, z 13?38 | 4 |
| Loop | x 2?9 and 38?45, z 13?20 and 31?38 | 4 |
| Turning squares | x 16?29, z 13?26 and 31?44 | 4 |
| Airfield side gates | x ?13 to ?4 and 51?60, z 47 | 6 |
| Airfield lookout bends | x ?9 to ?2 and 49?56, z ?4 to 12 | 6 |
| Airfield turning squares | x ?13 to 0 and 47?60, z 9?22 | 6 |

The seven v3 regional starts keep the north turn and move the south turn to x 14..27,
z 25..38, clear of the sentry and the pickup post at (17, 39). The gate stays 12 blocks wide.

The bell stands at (17, 1, 47), beside the west jamb. The lamp and its switch stay at (24, 5, 45)
and (24, 5, 44). Airfield booth doors face north at x ?2 and 49. Biome stalls face outward
from the western island. Regenerate OutpostDecor.java with build_decor.py for these starts.
Use --landmarks-only to check decor without writing Java. Use --templates-only with both
build_field_camps.py and preview_yard_v1.py to skip writing the pool and legacy previews.

All four reserve the following spaces on solid floors.

- Pickup bays centred (6, 1, 40) and (14, 1, 40), facing north: x 4..8 and 12..16, z 37..43, y 1..4.
- Tank pad centred (34, 1, 25), facing south, in place of the old briefing pad: x 30..38, z 21..29, y 1..6, marked in
  the floor (white outline, yellow corners, an arrow pointing south).
- JEG sentry at (29, 1, 29), facing south, on a dark ground-level plinth: x 28..30, z 28..30, y 1..4.

`build_field_camps.py` runs `build_yard_v1.py` as a base in a fresh namespace for each start (so every variant
inherits `interior.py` and `checkpoint.py`), then `camps.apply(g, variant)`, then the shared serialiser, and writes the
pool. Manifests are `yard_<variant>.layout.json` with `variant`, `start`, `bays`, `sentry` and `vehicle_spots`.

`verify_yard_v1.py` checks all five templates in all four rotations (positions and directional block states turned
as a rigid piece is placed), the pool and the pack file list. Regenerate with:

```
python -I design/pillager-outposts/structure/build_field_camps.py
python -I design/pillager-outposts/structure/verify_yard_v1.py
python -I design/pillager-outposts/structure/preview_yard_v1.py
```

## Biome decor (OutpostDecor.java)

`build_decor.py` designs five small outdoor scenes per `OutpostRegion` (entry, accent, two yard pieces, a lane-side
piece), places them in each variant's own slots (yard pockets and the apron outside the gate, all template air and
off every route and reserved space), validates all 36 region x variant plans against the template NBTs and the full
contract in four rotations, and generates `src/main/java/ttv/migami/jeg/outpost/OutpostDecor.java` plus
`decor_landmarks.md` (slot and campfire coordinates for QA). Edit the script, never the generated Java.

## Legacy yard_v1 contract (template local coordinates: x east, y up, z south)

- Size 48 × 25 × 48. Floor blocks at y = 0 across the whole footprint; feet at y = 1. Data version 4790 (26.1.2).
- Centre (24, 1, 24). The gate opens south through the wall at z = 45, x 21–27, 4 blocks high. The lane x 21–27 is
  clear from z 47 north to the tower door at (24, 1, 11).
- Guard feet (19, 1, 34), (29, 1, 34), (16, 1, 19), (32, 1, 19) are clear standing spots.
- Alert lamp: unlit `redstone_lamp` at (24, 5, 45); the switch cell (24, 5, 44) is air.
- Alert bell: a free-standing floor `bell` at (20, 1, 47) on polished andesite, facing south, rung from (20, 1, 48) on the approach, just left of the gate.
- One chest, `minecraft:chests/pillager_outpost`, on the tower deck at (25, 16, 6). It is reached on foot from the apron
  through the gate and up three five-step `polished_andesite_stairs` flights with no full-block jumps.
- Yard loop roads (north z 13–18, south z 31–36, west x 2–7, east x 40–45) and the three bays in the manifest are clear
  to 4 blocks.
- No entities, command blocks, structure blocks, jigsaws or spawners. Block entities: 16 bed halves (8 beds), 29 barrels, 1 bell, 1
  blast furnace, 10 ominous banners (8 wall, 2 standing) and the chest.
- Every wall banner, wall torch, lantern, standing banner and the bell has its supporting block. The floor has no falling blocks (tuff stands in for gravel).
- The pool element is `minecraft:single_pool_element`, so template air clears terrain inside the footprint up to y 12.
  Positions not written are structure void, so hills above y 12 are left alone outside the buildings.

The manifest (`yard_v1.layout.json`, layout version 1) lists the bays, route nodes, tower bounds and building boxes in the
same frame. The Java side rotates and translates it with the placed start piece.

## Regional yards

Run `python -B design/pillager-outposts/structure/regional3.py` from the project root.
It validates the pool, command floor, access and guard posts before publishing seven
`v3/regional` templates and `biome_skin.json`. Repeat the command and compare SHA-256
digests of all eight outputs to check reproducibility. Edit architecture and palettes
in `structure/v3/`. Keep `regional.py` and the sibling architecture modules for
historical v2 regeneration in a scratch copy.

Saved starts select the repair plan by template ID. Land yards use their original
version, the current cliff stays v2 and a battery records its own template ID.
The skin uses explicit template coordinates before rotation, including the airfield
offset. Only matching baseline states may change. PLAINS and OTHER retain the template.
