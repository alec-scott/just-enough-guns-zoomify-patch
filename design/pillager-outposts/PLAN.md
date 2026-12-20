# Pillager outposts as small military bases

**Implementation plan for JEG on Minecraft Java 26.1.2 · Fabric API 0.155.3+26.1.2 · 14 December 2026**

Build a small, recognisable pillager compound at vanilla outpost locations. Keep the original structure ID. Put the buildings in a data pack and the encounter logic in JEG's server code. Convert older outposts only after previewing each site on a copy of the save.

This is a design and verification plan. No feature, command, structure, or world conversion described below has been installed. The two 30% values are requested settings. Counts, dimensions, timers and performance targets are proposed defaults for the first playtest.

## 1. What the player sees

A banner-topped watchtower marks the outpost. A broken stone-and-timber perimeter, vehicle gate, small barracks, workshop, canvas shelter and supplies make it readable from the ground and from the air. Keep the familiar pillager banners, one vanilla outpost loot roll and an occasional allay cage. Vary the palette and roof details for plains, dry and snowy sites. Avoid dense block entities and always-on particle effects.

Use a **48 × 48 block** footprint. First build one complete layout, test it in all four rotations, then add a mirrored layout with different façades. This sketch is a block-art composition. Keep the marked loop wide enough for the largest game model's swept collision box.

```text
┌────────────────────────────────────────────┐
│  Canvas bunks    Watchtower     Store      │
│  ┌────────────── yard loop ─────────────┐  │
│  │                                      │  │
│  │   Allay yard       Banner courtyard  │  │
│  │                                      │  │
│  └──────────────────────────────────────┘  │
│  Pickup bays      Gate         Workshop    │
└────────────────────────────────────────────┘
```

| Feature | First playable version |
|---|---|
| Pillagers | Eight at normal strength and up to twelve during an alert, including vehicle crews. Every on-foot defender has a tested JEG loadout drawn from a weighted pool of three or more visual variants. |
| Pickups | Two mounted pickup bays with distinct paint and silhouettes. Both trucks can drive. Alternate the patrolling truck so at most one pickup is moving at a time. |
| Tanks | One usable tank per small site, with a second bay in the larger variant. At most one active tank per site. Use existing pillagers as crew. |
| Fixed defenses | One active, visibly animated game turret per site. Offer ground and anti-air variants. The air variant only considers an occupied, airborne JEG aircraft piloted by an eligible player within the encounter. |
| Feedback | A short horn and banner or lamp change announce an alert. A second cue signals return to normal. Include subtitles and independent sound-volume control. |

## 2. Replace newly generated outposts

I checked the installed 26.1.2 game data and matching public files. The [outpost definition](https://mcasset.cloud/26.1.2/data/minecraft/worldgen/structure/pillager_outpost.json) uses a jigsaw start pool, a surface projection and a pillager-only monster override over its full bounding box. The [start pool](https://raw.githubusercontent.com/misode/mcmeta/26.1.2-data/data/minecraft/worldgen/template_pool/pillager_outpost/base_plates.json) currently has one rigid start. The [placement set](https://mcasset.cloud/26.1.2/data/minecraft/worldgen/structure_set/pillager_outposts.json) keeps 32-chunk spacing, 8-chunk separation, frequency 0.2 and a 10-chunk village exclusion. Keep the [biome tag](https://mcasset.cloud/26.1.2/data/minecraft/tags/worldgen/biome/has_structure/pillager_outpost.json) intact.

1. Ship a built-in, selectable server data pack under `src/main/resources/resourcepacks/outposts/`. Register `jeg:outposts` with Fabric v1 `ResourceLoader.registerBuiltinPack` in `FabricEntrypoint`. Give this pack its own `pack.mcmeta` for data format 101.1, verified in the local 26.1.2 `version.json`. Enable it for the target pack after staging. Check the effective pool at server start. A conflicting pack must generate a clear warning and leave foreign sites alone.
2. Override only `data/minecraft/worldgen/template_pool/pillager_outpost/base_plates.json` in that pack. Keep `minecraft:empty` as fallback. For staging, weight vanilla 3 and the new rigid start 1. For the requested full replacement, remove the vanilla entry and give the JEG starts all the weight. Restart the test server for each worldgen change.
3. Author original, entity-free structure templates under `data/jeg/structure/outpost/`. Use `jeg:outpost/yard_v1` as the start. Include the core footprint, roads, perimeter, tower and bays in the guaranteed root. Reserve jigsaw connectors for optional exterior pieces with empty terminators. Put their pools in `data/jeg/worldgen/template_pool/outpost/`. Keep the core inside the vanilla 80-block distance limit. Use processors and supports for uneven terrain. Test every grade before making a bay drivable.
4. Keep a versioned layout manifest with local bay positions, NPC home points, route nodes, clearances and tower bounds. Rotate and translate it using the placed start piece. Bake no mobs, live vehicles, command blocks or repeating tickers into NBT. Mark a bad or obstructed route unavailable and keep the building playable on foot.
5. Preserve `minecraft:pillager_outpost`, its existing placement set, loot table and `/locate structure minecraft:pillager_outpost`. During staging, locate may return either variant. Test natural generation on fixed seeds. A manually placed structure alone cannot prove spacing, structure metadata, or spawning.

## 3. Site identity and persistence

Create `src/main/java/ttv/migami/jeg/outpost/` with `OutpostManager`, `OutpostSite`, `OutpostLayout`, `OutpostSpawnPolicy`, `OutpostBrain`, `OutpostVehicles`, `OutpostBalance` and `OutpostCommands`. These are proposed classes. Keep the client limited to rendering and sound.

- On Fabric server chunk load, queue the loaded chunk's `getAllStarts()` for inspection on the server thread. Inspect only valid vanilla outpost starts. Read `StructureStart.getPieces()` and the root `PoolElementStructurePiece` position, rotation and serialized element location. Recognise only a known `jeg:outpost/` root or an explicit migrated-site record. Confirm the location codec with a generated fixture. Never infer ownership from nearby pillagers or a tower-shaped build.
- Use dimension plus vanilla start-chunk coordinates as the stable key. Persist layout version, rotation, footprint, owner UUIDs, bay states, casualty timers, last alert, cooldown and conversion provenance using a versioned level codec. Follow [Fabric's persistent attachment pattern](https://docs.fabricmc.net/develop/serialization/data-attachments) and the project's `GunEvents.VEHICLE_RETURN` registration pattern. Use server-only data. Replace dirty values through the attachment API so changes save.
- Index site bounds by chunk. Reconcile tagged UUIDs on entity load and departure. Distinguish unload from death. A missing entity in an unloaded chunk still owns its slot. Never respawn on a timeout alone. Clear runtime references on level close. Do not load neighboring chunks or create tickets to run an encounter.
- Tick active sites from the existing `FabricEntrypoint` lifecycle. Reuse its entity loop and the once-per-second cadence in `event/FactionEventTicker.java`. Do not add another world-wide entity scan. Only wake fully loaded, entity-ticking sites near an eligible player.

## 4. Give local pillagers priority without flooding the server

The vanilla override is a useful starting point. It chooses pillagers for eligible monster spawns inside the structure bounds. It does not reserve capacity, force daytime spawns, affect the surrounding area or bypass light rules. In 26.1.2, `NaturalSpawner.spawnForChunk` checks local capacity and passes accounting callbacks to `spawnCategoryForChunk`. The global check occurs earlier. Preserve both.

1. At most once per second, flag an active site with open roster slots. Take the first **already eligible** monster attempt in a loaded site chunk. Change only its random starting position to an eligible floor cell in the site, then let the normal six-argument `spawnCategoryForPosition` path handle it. Retain the original predicate and callback. Never use the debug overload that skips accounting. Do not add a second attempt after failure.
2. In a configurable 40-block horizontal radius and within eight blocks of the site's ground height, give pillagers the first choice while the site has vacancies. Use a narrowly scoped `NaturalSpawner.mobsAt` return hook so selection and subsequent membership checks agree. Apply only to ordinary surface monster attempts at recognised sites. Keep the vanilla list outside that envelope, underground, or when no candidate is suitable. Exclude spawners, raids, patrols, special events and other dimensions. An operator can disable the hook if another spawn mod owns the same policy.
3. Within the compound, check the cap at the final candidate position, since one attempt may produce several mobs. Reserve a slot immediately before admitting a natural pillager, release it on rejection and reconcile on load. Count existing site defenders, riders, unloaded reservations and nearby unclaimed natural pillagers once. Do not recruit unrelated raid, patrol, command, named or player-owned mobs. At capacity, suppress further ordinary site pillagers through the scoped candidate test. Let the vanilla list resume in the outer band. Leave unrelated mobs alive.
4. Provide a small initial watch for daylight visits. Schedule up to four crew-ready pillagers as a **one-time structure encounter** only in a new or explicitly converted compound. Check difficulty, mob spawning rule, safe space, a per-site slot and an available local and global monster budget. Defer on missing budget or mod veto. Account for these mobs in the same budget even when persistence would exclude them from vanilla counts. Do not repeatedly refill a cleared site from this route.
5. Disable the manager on Peaceful. With mob spawning disabled, admit no new defenders or replacement crews. After a clear, wait one full Minecraft day before replenishing from normal eligible attempts. Keep previously taken loot, destroyed vehicles and broken terrain in their existing state. Roll the optional allay encounter once per cage, tracked separately from hostile capacity.

### Integrate the existing JEG mob code

- `mixin/PillagerFinalizeSpawnMixin.java` schedules `event/GunEvents.handlePillagerFinalize` on the next tick. `faction/GunnerMobSpawner.onEntityJoinWorld` can also convert natural mobs and substitute an enemy vehicle. Claim a site spawn **before** these paths run, stamp its site and role and make both paths skip their random conversion for that claim. Leave global conversion settings alone.
- Store a loadout key per defender so reloads never reroll it. Validate the data-driven pool against registered items, with a vanilla pillager fallback if the pack is missing. Reuse `GunnerMobSpawner.reassessWeaponGoal` and the existing `GunAttackGoal` only after verifying there is exactly one suitable goal. Pause incompatible vanilla chase and raid behavior for site-owned mobs. Keep normal pillagers, raids and wandering patrols unchanged.
- Preserve the assigned loadout while a mob is a driver. `EnemyVehicleController.configureCrew` clears both hands and disables walking AI, so keep the loadout as role data while seated. Restore it and normal movement only once on a legitimate dismount. Use existing progression and drop rules to avoid duplicate inventory rewards.

## 5. Defensive behavior and the horde response

Use one shared `OutpostBrain` per site. Measure horizontal distances from the fixed site origin. A defender's current position must never move the boundary. A valid player is alive, connected, in the same dimension, in Survival or Adventure, and eligible under team and friendly rules.

| State | Proposed rule | Exit |
|---|---|---|
| Dormant | No eligible player within 96 blocks. Store only site data and unloaded ownership. | Wake within 96 blocks when required chunks tick. |
| Guard | Walk short home routes. Patrol with one pickup when clear. Initial defense requires a visible player inside 32 blocks. | Accepted player damage to a site member or owned vehicle starts Frenzy immediately, even before first detection. |
| Frenzy | Play one cue, alert the group and choose the closest eligible player to the site within 64 blocks. Recheck every 10 ticks. Use existing defenders first. Allow up to four extra natural admissions within the 12-member cap. | After 30 seconds or five seconds without an eligible player, enter Return. No per-hit timer resets. |
| Return | Clear stale targets, stop pursuit, walk back and park vehicles. Apply a 60-second alert cooldown while normal local defense remains possible. | Resume Guard at home. Suspend after 20 seconds with nobody inside 112 blocks. |
| Cleared | No living or unresolved roster members. Persist the clear time and prevent instant repopulation. | Resume eligible natural admission after 24,000 game ticks. |

- Trigger the group alert from accepted server damage. Use `ServerLivingEntityEvents.AFTER_DAMAGE` for survivors, `AFTER_DEATH` for a lethal first hit and the accepted vehicle damage path for non-living JEG entities. Deduplicate using site, cause and tick. Ignore cancelled damage, accidents, friendly hits and damage attributable only to another mob. If the responsible player is outside the area, alert locally and choose the nearest eligible player inside it, as requested. If nobody qualifies, nobody is chased.
- In Guard, disengage beyond 48 blocks. In Frenzy the hard boundary is 64. Reject out-of-zone actions immediately, cancel pursuit and clear both mob and vehicle target memory. The fixed turret stays at its site. Drive only on valid, loaded route segments and return before leaving the permitted area. A vanished player, dimension change or portal never causes pursuit across worlds. Test with two players on opposite sides of the boundary.
- Reuse the group tick, nearest-player filtering and recovery ideas in `faction/patrol/PatrolEncounterManager` and `faction/GroupedGunnerRecovery`. Register a distinct site context, so a patrol cannot adopt, relocate or reset the garrison. Keep alert time as an absolute game tick across saves.
- The project names [Undead Nights](https://modrinth.com/mod/undead-nights) in [the fleet plan](../FLEET_PLAN.md). I found no verified, shared pillager alert API in this workspace. Implement the requested group frenzy inside JEG. If the deployed pack exposes a supported horde event, use a separate optional adapter to share the local alert and budget. Never start a global zombie night from a base hit. Test with the actual server mods before claiming interoperability.

## 6. Vehicle and turret behavior

The current code can host NPC crew, but its generic ground controller assumes one rider. `EnemyVehicleSpawner.vehicleType` also defaults unrecognised IDs to the LAV. The base needs explicit profiles.

| Component | What to reuse | New work |
|---|---|---|
| Mounted pickup | `ModEntities.PICKUP_HMG`, `data/jeg/vehicles/pickup_hmg.json` | The pickup has three seats. Use NPC seat 0 for driving and seat 2 for the rear role. The plain pickup has a different layout. Test both occupants across reload and driver loss. |
| Tank | `ModEntities.YX100`, `data/jeg/vehicles/yx100.json` | Give the four-seat entity an explicit driver profile. Keep secondary roles disabled until ownership and seat checks pass. |
| Turret | Existing JEG sentry appearance and stationary animation | Create a separate site-owned controller for ground or aircraft encounters. Keep player-owned `SentryEntity` and `AutoDefenceEntity` behavior intact. Respect the same zone and balance limits. |

Use `EnemyVehicleSpawnItem.spawnVehicle` with an explicit entity type, ID and existing eligible crew. In a single server-side transaction, reserve the bay, synchronise seat assignments, confirm each rider and save vehicle and crew UUIDs. On failure, undo only newly created entities and restore existing defenders. Do not create free replacement crews.

Branch for a valid site profile in `EnemyVehicleController.tickVehicle` before ordinary patrol and its single-driver assumptions. Use `VehicleEntity.setAiVehicleInput` and a small graph of author-defined game waypoints, transformed with the template. Use measured model clearances, stop for blocked lanes, retry a different valid segment once and park if the route remains blocked. Do not flatten player builds or teleport through obstacles. Include reverse parking and two vehicles meeting in tests.

For inactive bays, render a static block-built prop or an inert saved display. Only replace the matching, intact prop with a live vehicle when its state and ownership agree. A destroyed, occupied, claimed or unloaded vehicle can never be duplicated by reactivation. Disable a turret when its own block is removed. Reconcile ownership after crashes before creating entities.

## 7. Make the 30% settings testable

Apply these defaults to **base-owned AI vehicles and base turrets**. Player vehicles, unrelated enemy factions and on-foot defenders keep their existing balance. Keep the scope configurable. Both numbers are separate controls.

| Setting | Rule | Acceptance check |
|---|---|---|
| `vehicleHitChance = 0.30` | One server-side roll per eligible game attack against the chosen target. An eligible action already has an in-zone target, a clear line of sight and a valid game cooldown. Consume the action even on a miss. A failed roll produces cosmetic feedback only. | Fixed seeds over 10,000 unobstructed actions should yield 29–31% successful rolls. Test the boundary values 0.299 and 0.300. Log actual hits separately. |
| `vehicleDamageScale = 0.30` | Tag each eligible AI action with its origin and unique ID. Multiply the normal game damage once before armor and other mitigation, including linked, delayed and area events. Never reapply the multiplier to an already scaled event. | The same 10-point event becomes 3 before armor for base AI and stays 10 for a player. Confirm a delayed event remains 3 after a seat change or reload. |

Use a dedicated game outcome policy to make the roll authoritative. Do not apply another random miss through the normal NPC spread system. World collision, invalid targets and players leaving the zone can still reduce measured hits. Count these separately. A missed action must never create a damaging secondary event. Keep world damage by base AI off by default. Scale incoming damage to players, mobs and vehicle health consistently. Leave damage **received by** an NPC vehicle unchanged.

The existing `FabricEntrypoint` registration for `ServerLivingEntityEvents.ALLOW_DAMAGE` returns a boolean. It can reject an event but cannot implement a numeric multiplier. Apply the scale at JEG's server damage creation boundary and pass an immutable origin through the event chain. Require a test for each supported profile before enabling it. The expected raw damage across eligible actions is about **9%** of a guaranteed normal hit (0.30 × 0.30). Keep both requested values for the first playtest and report the result.

## 8. Convert already generated outposts safely

The pool replacement changes future world generation. A saved structure start contains its original pieces, so installing the pack cannot rebuild a tower that already exists. Avoid deleting or regenerating regions. Implement an **opt-in, operator-only conversion tool** and test it on an offline clone before scheduling work on any live save.

These command forms are proposed for the conversion tool.

| Command | Behavior |
|---|---|
| `/jeg outpost scan <radiusChunks>` | Read saved start metadata for vanilla outposts in the selected area. Use an offline saved-chunk index for unloaded regions. Generate no chunks. Classify as new, legacy, converted, partial, modified or conflicted. |
| `/jeg outpost preview <siteId>` | Overlay the footprint and show every proposed block change, containers, terrain conflicts, affected chunks and reasons for skips. Produce a revision hash. |
| `/jeg outpost convert <siteId> <revisionHash>` | Require operator permission, a verified backup and unchanged preview hash. Apply exactly the reviewed plan in maintenance mode with players outside the area. |
| `/jeg outpost rollback <siteId> <snapshotId>` | Compare current state with the recorded post-conversion state. Restore the saved site and remove only entities created by that conversion. Stop for human review if subsequent changes would be lost. |

1. Resolve the original piece locations and rotations. Reconstruct the legacy footprint from the matching vanilla templates. Check the entire new footprint plus its border, every affected chunk, block entities, inventories, named mobs, claims, other structures, roads, portals, redstone, scheduled updates and protected blocks. Reject partial generation, unknown templates, missing claim data on a protected server or uncertain provenance. Never infer that a build is disposable from block type alone.
2. Prefer placing the replacement around an unmodified tower when its alignment fits. For a full replacement, remove only verified original template blocks. Do not overwrite a modified site automatically. Offer a **behavior-only** registration for retained player builds, with vehicle bays disabled until separately surveyed. Never add a second loot roll or respawn an emptied cage.
3. Take a full save backup and a per-site journal with before-images and expected after-images. Preload only the approved, already-generated chunks during conversion. Lock the site, suspend admission and verify the preview again. Apply a bounded block batch each tick, then update neighbors, fluids, heightmaps, lighting and affected client chunks. Validate support and exits before marking complete.
4. Keep the original vanilla start and references for discovery. Record the converted footprint and rotation in JEG's site index. Use the index for expanded spawn and behavior bounds. The old vanilla structure box still exists, so test both its edges and the extra area. Never rewrite partial worldgen references or assume the old bounds expand on their own.
5. Journal a state transition from planned to applying to verified to committed. On restart, keep an interrupted site disabled until the journal has been reconciled. A second conversion of an already committed revision is a no-op. Verify rollback on a clone by comparing block states, block-entity data, loot and ownership, then re-open the world and test locate again.

## 9. Keep the encounter inexpensive

- Limit a site to twelve defenders including drivers, two moving vehicles and one active turret. Start with a dimension cap of three fully active sites and four moving vehicles. Give overflow sites a fair, rotating share. Group players at one site under one budget.
- Keep idle visual props free of pathfinding and continuous sound. Cache route validation by affected blocks. Update the shared player list every ten ticks, stagger decisions across sites and recheck action eligibility on the server. Never calculate a route for each vehicle every tick.
- Maintain a shallow per-chunk site lookup. Admission work should exit immediately in worlds with the feature disabled or with no nearby site. Spawn, unload, death and return operations must be idempotent. Reuse existing entity tracking and interpolation, sending a small site state update only when the alert, occupancy or appearance changes.
- Compare against an ordinary outpost on the same seed, route, view distance and machine. Use identical lighting, weather and camera positions in Photon and plain Fabric. Measure median and p95/p99 frame time, server milliseconds per tick, allocation, loaded entities, tickets and network traffic. Test one player, two clients split across a boundary and ten players at one and three sites.
- Proposed release goals are no extra chunk tickets, zero AI work for absent sites, at most 1 ms additional p95 server tick cost for one full site and 3 ms for three sites, and at most 10% extra median client frame time for one active site. Record actual p99 values and investigate spikes. These limits are targets awaiting measurement. Reduce concurrent vehicle activity before reducing visible detail.

## 10. Implementation and release sequence

| Stage | Deliverable | Gate before moving on |
|---|---|---|
| 1. Structure prototype | One original template, one feature pack and a disabled encounter controller. | Compare the same seeds in vanilla and JEG. Verify locate, spacing, village exclusion, all rotations, biome variants, slopes, chunk borders, working loot and no duplicates. |
| 2. Site and roster | Versioned site data, ownership, natural priority, loadouts, daylight watch and clear cooldown. | Save and reopen. Test repeated crossings, full mob caps, Peaceful, disabled spawning, dark caves, remote farms, village raids, pack conflicts and no double equipment. |
| 3. Horde behavior | Shared alert, nearest eligible player, return and cooldown. | Verify first-hit and lethal-first-hit cases, two players, unrelated mob damage, boundaries at 32/48/64 blocks, dimension changes, disconnection and restart during an alert. Run with the deployed horde and spawn-control mods. |
| 4. Vehicles and fixed defenses | One pickup, then the second pickup, tank and turret variants. | Prove role assignment, blocked-route parking, terrain clearance, death, unload, remount, rollback, no duplicate crew, no inactive movement and correct aircraft eligibility. |
| 5. Balance and performance | Deterministic game outcome tests and repeated frame/tick captures. | Verify both 30% settings independently, no inherited player penalties and the measured budgets above. Compare with [the AC-130 performance method](../ac130/IMPLEMENTATION_STATUS.md). |
| 6. Existing saves | Read-only inventory, preview, conversion, recovery and rollback on cloned saves. | A modified or claimed tower is skipped, a second conversion makes zero changes, and a simulated interrupted conversion can be reversed without losing player items. |
| 7. Rollout | Separate toggles for generation, encounter AI, replacement spawns, vehicle AI, turret AI and conversion. | Stage 25% new-base weight, review telemetry, then switch to 100% for future generation. Existing-world conversions remain separately approved. |

Add dedicated Fabric tests in `src/gametest/java/ttv/migami/jeg/gametest/` and register them in the game-test source set. Reuse the existing enemy vehicle raid and server cost fixtures where applicable. Test an integrated world and a dedicated server with two real clients. Make the first deliverable a single walkable base and a repeatable test scene, then add the systems one stage at a time. For rollback, disable the encounter first and reconcile site-owned entities before disabling the pack. Retain the templates and compatibility reader for saves that still reference them.

### Evidence and limits

I checked the installed 26.1.2 data and mapped sources for `NaturalSpawner`, `ServerChunkCache`, `StructureStart`, `JigsawPlacement` and `PoolElementStructurePiece`, plus the repository classes named above. The current JEG worldgen resources define the sky ship armada. No direct outpost replacement was found in the inspected client pack. Inspect the actual dedicated server's enabled data packs, mod versions, spawn rules and claims before any rollout. A client pack scan cannot establish server compatibility.

The [Fabric 26.1.2 porting guide](https://github.com/FabricMC/fabric-docs/blob/main/versions/26.1.2/develop/porting/fabric-api.md) describes the level lifecycle names used here. The source references above are design inputs. No generated base, migration, AI behavior or performance result is claimed as tested.
