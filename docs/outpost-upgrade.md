# Upgrading existing Pillager outposts

Enable the jeg:outposts data pack in the Overworld. Back up the world before migrating. On approach within 112 blocks the server checks one loaded candidate per second. It retries after 30 seconds and backs off to five minutes for persistent obstructions. Every footprint chunk and its entities must be loaded. References to other structures can require a second check while the server reads saved start metadata. Newly generated vanilla outposts bearing the saved jeg:intentional_vanilla marker stay vanilla. The upgrade never rerolls the generation chance.

Gamemasters can use these commands from within 112 blocks of the site center.

- `/jeg outpost upgrade preview` or `/jeg outpost upgrade status` checks the closest loaded candidate and pauses its automatic retry for one minute. Step away from the work area to avoid blocking placement.
- `/jeg outpost upgrade` runs the same checks and applies an eligible conversion. There is no force option.
- `/jeg outpost rebuild` remains the separate repair command. Upgrading does not clear defeat or outstanding repairs.

If preview says `Deferred: occupied at X, Y, Z`, an entity overlaps a block the upgrade would change. Check above and beside those coordinates too. A large animal can cover several blocks, and the reported block can be under its feet. Let wildlife move clear, collect loose items and step outside the planned yard before running preview again. Each preview reports the first obstruction it finds. A deferred preview leaves the site unchanged.

Automatic visits, local commands, queued upgrades and world sweeps use the same conversion checks. A saved, unmarked Pillager outpost start must still identify the watchtower, even if the whole tower is gone. Missing auxiliary blocks, fire damage and blast holes can qualify. Surviving pieces must match the expected materials and fixed block states. The regional selector chooses the new yard. The original structure start remains in place for discovery. Normal JEG systems use the new site record.

Preview does not roll loot. At the original chest position, a closed, unmodified single chest with the vanilla outpost loot table and no stored items transfers its table and seed once. Apply removes the source before installing the destination. A missing chest or a plain, fully emptied chest leaves the new chest empty. Remaining items, a viewer, a custom name, a lock, another loot table or other modified storage data block conversion.

Review the footprint before approaching with upgrades enabled. For vanilla towers, conversion looks for solid support within 16 blocks below the yard floor. It can fill dry gaps with dirt, level up to five blocks of natural terrain above the floor and clear vegetation inside the footprint. Mixed turf, rock layers and eroded crater edges must pass terrain checks. Underground ores can support fill and stay in place. Sand, red sand and gravel need stable backing within the same 16 blocks.

The planner can clear dry, nonpersistent leaves and logs with evidence of a rooted tree and matching crown. Persistent leaves, waterlogged foliage, isolated posts, stacked horizontal logs and beams joining two uprights block placement. Steep drops, suspected construction, machinery, conflicting structures or occupied edits can also prevent conversion. Minecraft does not record who removed blocks. Matching replacement blocks, a matching plain empty chest and landscaping indistinguishable from natural ground can pass the checks. Keep the pack disabled until you have inspected such sites in a copy.

Legacy yard_v1 maps to Field. Other JEG sites keep their variant and rotation. Existing roster and vehicle records stay with the site. Earlier templates live outside the generation pool in data/jeg/structure/outpost/upgrade. Their bell is at local (20, 1, 47) and the widened bell is at (17, 1, 47). The reference files came from the pre-widening outpost-rebuild workspace. SHA-256 follows.

| Template | SHA-256 |
| --- | --- |
| yard_airfield | 2D53B79EBC36F7CB0A4E1FE03BD8E52E4DC393B5FEC75292DECC439A316F03F0 |
| yard_depot | 88613C602C0A3CE1775FB94C2F85FDB24C135082E2CCE8843F12CB844242281F |
| yard_field | 7E6D59A1092B7202909D47C1D9DA17415254EC3D1ADA76D8B7A042FCD57F4538 |
| yard_highland | EC3DDE140BF5CE151387915619760EC9B9D291D2590950A4A57D6924A2CC4767 |

## Sweep integration

Use the server thread. Call `OutpostUpgrade.pauseVisits(level, true)` before acquiring any scan tickets. Release tickets before calling `pauseVisits(level, false)` in cleanup, including cancellation and failure. The pause is per level and has one owner. Automatic visits wait two game ticks for ticket updates and require FULL loading support across the footprint, including the start chunk. This excludes chunks that linger in cache after ticket removal. A normal player visit after a scan may still upgrade a site.

Load the vanilla start chunk or JEG site center chunk and its footprint before calling `OutpostUpgrade.evaluate(level, chunkPos, apply)`. Pass false to inspect. Read `Result.code()` for control flow and `Result.detail()` for display. Allow at most one site per tick. The asynchronous `queue(level, chunkPos)` requests an apply and returns whether it was queued. It does not acquire tickets or report completion.

| Code | Meaning |
| --- | --- |
| READY | Eligible preview |
| UPGRADED | Applied |
| CURRENT | Already widened, with all recorded conversion markers verified for converted sites |
| INTENTIONAL | Preserved new vanilla |
| ABSENT | No eligible loaded site at this key |
| UNLOADED | Missing chunk, pending entities or unresolved structure reference |
| DEFERRED | Temporary condition such as combat, occupancy or disabled pack |
| PROTECTED | Safety check failed, review detail |
| ERROR | Failure or recovery needed |

## Whole Overworld

Stop the server and back up the entire save, including entities, data and region files. Run the following as a gamemaster in the Overworld with `jeg:outposts` enabled.

1. Start `/jeg outpost upgrade all preview`. This checks sites without applying upgrades. Automatic visit conversions pause while the sweep runs. Ordinary game activity continues, so keep players away from sites and avoid concurrent manual upgrades.
2. Use `/jeg outpost upgrade all status` or `/jeg outpost upgrade all status 2` for the next five results. Locations are chunk X and Z. Multiply each by 16 for the northwest block. Bare `/jeg outpost upgrade all` also shows status. SCAN reports completed regions and the offset into the next 1,024 chunk slots. SITES counts candidates processed. A saved JEG center and a vanilla start can describe the same site, so the outcome counts can be lower.
3. After DONE, review any warnings and run `/jeg outpost upgrade all apply`. This performs a fresh scan and rechecks eligibility at conversion time. Repeat preview to review remaining issues.

Use `/jeg outpost upgrade all pause` to release the active ticket and allow ordinary visits again. Use `/jeg outpost upgrade all resume` to continue from the last saved checkpoint, including after a restart. If reads are still draining, retry shortly. A restart never launches a new sweep automatically. Use `/jeg outpost upgrade all cancel` to stop and permit a new run. Cancellation leaves completed conversions in place.

Discovery inspects existing Overworld region files, observed starts and the JEG registry. A sweep considers up to 32 chunk records at a time. A site needs an existing full 9 by 9 chunk square for temporary loading. Incomplete areas get loaded-only checks. UNLOADED means pending, including unresolved references or delayed entity loading. Retry after normal exploration or after resolving storage problems. For DEFERRED, clear occupancy or wait for combat to end. Allays occupying a cage can defer conversion indefinitely until moved clear of the edit area. Converted sites can receive their decor later on the first visit. Inspect PROTECTED locations individually. Preserve any ERROR journal and investigate offline. INTENTIONAL identifies the saved generation exemption. For a converted site, CURRENT requires the matching conversion identity in every changed chunk. Unloaded chunks give UNLOADED. A missing or conflicting marker gives ERROR and holds the site for offline review.

### Tested limits

The 26.1.2 pack test resumed discovery across 30 region files in a disposable save. Preview found four eligible sites. Apply converted four and repeat preview reported four current. An intentional vanilla site, storage with items, a player build and a record with unloaded terrain remained untouched. The sweeps generated no new full chunks. The longest observed apply tick was 39 ms in this run and 1,357 ms in an earlier run with other clients active. These measurements cover the whole tick and do not isolate upgrade work. Per-site validation, durable backup and edits still run on the server thread. Allow extra time on large saves and slower storage.

## Recovery

Before the first edit, the server creates a compressed NBT file in the world directory under `jeg-outpost-upgrades/v1-<packed origin>.nbt`. It records a list called `changes` containing packed `pos`, `before`, `after` and any old block entity under `entity`. An expanded vanilla journal records `depth` as 16. Earlier vanilla journals without this field keep their original six-block fingerprint range. Both ranges stop at the world minimum. For a JEG site it also stores the old `site` record. An unversioned site matching its before fingerprint can resume. An exact after match can recover registration alone. Mixed or modified states require offline review. A partial chunk restore can leave both loot chests present. A detected conflict blocks activation but leaves both chests in place. Keep players out until the save is reconciled.

Minecraft saves chunks, entities and the registry independently. If interrupted, stop the server and copy the world before inspecting it. Prefer restoring a consistent whole-world backup. For manual recovery in an offline copy, compare each affected position against both states and preserve any later player edits. Restore the old blocks and block entities together, including both chest positions. Restore the old site record or remove the newly registered vanilla conversion and reconcile its spawned assets and guards. Archive the upgrade file outside the save only after verifying recovery. There is no automatic rollback command.

## Interrupted saves and compatibility

Keep the complete world together with its `jeg-outpost-upgrades` directory. The site registry can save before the terrain. Each new conversion records the affected chunks and an identity derived from the origin, version and journal hashes. A persistent Fabric attachment stores that identity with each changed chunk. Sites can share a chunk. Later looting, damage and landscaping preserve the markers. Activation waits for the affected chunks to be loaded and verified. This covers terrain and block entities, without guaranteeing atomic saves of entities, POI or repair jobs.

Fresh JEG sites need no conversion journal. A current pre-marker registration with a journal stays inactive for review even if it looks complete. Removing old journals can make those registrations indistinguishable from fresh generation. Keep them in place. If registration was interrupted, existing exact-image checks still allow registration from an intact after image or retry from a verified original. A current registration with missing proof never triggers replay. Stop the server and preserve the save and journals before investigation. Restore a consistent whole-world backup or reconcile offline, checking both chest positions, entities and later player changes.

The pack's C2ME 0.4.0-alpha.0.65 defaults to the compatible serializer. Enabling `ioSystem.gcFreeChunkSerializer` can discard Fabric attachments and intentional vanilla start markers. Upgrade operations report ERROR when this serializer is active or its installed module cannot be verified. Keep the outpost pack disabled on previously affected saves until reviewed. Changing the serializer cannot recover erased exemptions. Restore a known-good backup or verify affected starts offline before enabling upgrades, including automatic visits.
