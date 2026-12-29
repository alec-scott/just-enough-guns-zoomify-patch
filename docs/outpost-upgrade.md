# Upgrading existing Pillager outposts

Enable the jeg:outposts data pack in the Overworld. Back up the world before migrating. When a player comes within 112 blocks of a site center, the server can queue an automatic check. It handles up to one candidate per second at normal speed. Most delays start at 30 seconds. Repeated terrain obstructions can extend the wait to five minutes. Every footprint chunk and its entities must be loaded. References to other structures can require a second check while the server reads saved start metadata. Newly generated vanilla outposts bearing the saved jeg:intentional_vanilla marker stay vanilla. The upgrade never rerolls the generation chance.

Gamemasters (permission level 2) can use these commands from within 112 blocks of the site center.

- `/jeg outpost upgrade preview` or `/jeg outpost upgrade status` checks the closest loaded candidate and pauses its automatic retry for one minute. Step away from the work area to avoid blocking placement.
- `/jeg outpost upgrade` runs the same checks and applies an eligible conversion.
- `/jeg outpost rebuild` remains the separate repair command. Upgrading does not clear defeat or outstanding repairs.

Vanilla tower upgrades automatically move ordinary loose drops and XP orbs that would obstruct construction to separate safe spots outside the yard. This also works during automatic visits. Preview reports planned moves without performing them. A thrown item must be at least 1,200 ticks old (one minute at normal speed) and available for pickup. It keeps its thrower, age and contents. Named or owned items, vehicles and other protected occupants still block unsafe edits. If preview says `Deferred: occupied at X, Y, Z`, check above and beside those coordinates. Each preview reports the first obstruction it finds.

### Captive Allays

When JEG finds captive Allays inside intact vanilla outpost cages, it builds a roofed pen with iron bars and a dark oak door beside the yard road. Open the door to release them. Normal and forced conversions move the same Allays and preserve their identities. Preview reports the number of captives. The upgrade does not spawn new Allays or add an empty cage to a yard without captives. Existing upgraded yards remain unchanged.

JEG checks the saved Allay cage and the blocks still standing. The two-by-two interior needs a solid floor, a dark oak fence roof and three intact layers of dark oak fencing with log corners. JEG skips Allays outside the enclosure or in a breached cage. It also skips named, bonded, dancing or leashed Allays and those carrying items or holding a lead. Move pets clear beforehand. If another mob or a protected object occupies the proposed enclosure, including the walls and roof, conversion waits. A pen can hold up to twelve captives. The journal records their IDs and positions in `allayMoves`. Registration recovery verifies the recorded group and checks that every captive is still in the pen. It never repeats the move.

### Other mobs

Once occupancy checks pass, every upgrade path tries to move mobs threatened by new solid blocks to safety just before placement. It checks the mob's surroundings first, then continues out to 12 blocks from the mob, looking for loaded, dry, supported ground with room for the whole mob and no other entity in the way. Trapped mobs take turns, and each upgrade stops after 8,192 landing checks in total.

This rescue is best effort. A mob can stay inside a new block and suffocate if every spot is taken or the checks run out. Ridden, riding and leashed mobs, mobs holding a leash, and very large mobs are left where they are. The upgrade still proceeds. Rescued mobs are not listed in the journal. Move valuable animals clear beforehand. The rescue never moves players. A non-spectator inside a vanilla yard blocks even a forced upgrade. Active combat and repair records still prevent conversion.

### Site and terrain checks

Automatic visits, standard local commands, queued upgrades and world sweeps use the same conversion checks. A saved, unmarked Pillager outpost start must still identify the watchtower, even if the whole tower is gone. Missing auxiliary blocks, fire damage and blast holes can qualify. Surviving pieces must match the expected materials and fixed block states. The regional selector chooses the new yard. The original structure start remains in place for discovery. Normal JEG systems use the new site record.

Preview does not roll loot. At the original chest position, a closed, unmodified single chest with the vanilla outpost loot table and no stored items transfers its table and seed once. Apply removes the source before installing the destination. A missing chest or a plain, fully emptied chest leaves the new chest empty. Remaining items, a viewer, a custom name, a lock, another loot table or other modified storage data block conversion.

Review the footprint before approaching with upgrades enabled. For vanilla towers, conversion checks up to 16 blocks below the yard floor for support. It can fill dry gaps with dirt and usually levels natural terrain up to five blocks above the floor. At six blocks above the floor, the ordinary soil rules allow only a grass block capping a supported hillside that passes the world generator checks. Mixed turf, rock layers and eroded crater edges must pass terrain checks. Buried ores can support fill. The floor can cut through coal or copper ore under dirt and grass in a natural rock layer.

Ordinary upgrades accept flush dirt over earth even across larger patches. They can fill a one-block hollow under an eroded earth lip next to an open crater. The two-by-two allowance still applies to one-block raised bumps on dirt. Larger raised pads, pillars and terraces face the full terrain checks. These rules apply to automatic visits, queues, standard commands and sweeps.

For underground structures JEG checks individual pieces, so empty space between tunnels no longer disqualifies an entire yard. A Better Mineshafts entrance search area can also be ignored when its saved data shows no tunnel, its centre is outside the yard and its base lies below the foundation. Real overlapping pieces and unresolved references still block conversion.

JEG can clear dry, nonpersistent leaves and recognizable natural trees, including short branches, pointed spruce crowns and some fallen dark oaks. Persistent or waterlogged leaves, isolated posts and beams between uprights can block placement.

### Streambanks and lakes

Ordinary upgrades can handle both kinds of shoreline without force.

- In Terralith's forested and temperate highlands, JEG can fill up to three blocks of still water over gravel or clay on a supported, mixed streambank. It can also clear a tapering stone outcrop up to seven blocks above the floor.
- At a natural lake, look for open, still water at yard floor level or one block below. JEG checks for nearby water in the world generator and a natural bed within the 16-block foundation depth. It can replace hanging sand or gravel, seal the water with dirt just below the floor and leave deeper water underneath.
- Flowing water, water reaching the bottom of the scan and built-up banks can block the lake check. A rectangular surface of two or more blocks counts as a pool if it fits entirely inside the yard. A straight edge where the lake continues outside the yard can qualify.

If preview reports `occupied water`, a mob overlaps a water block that would change. `occupied by swimmer` means a new block would collide with an aquatic mob or a mob in water. Ordinary and forced conversions both stop before building. A fish in untouched water clear of the new blocks can stay. Let the mob swim clear or move it to suitable water, then run `/jeg outpost upgrade preview` again from outside the yard. A site blocked by occupancy becomes eligible for another automatic check after 600 ticks (30 seconds at normal speed). Local preview or status resets that wait to 1,200 ticks while the site stays loaded.

Steep drops, suspected construction, machinery, conflicting structures or occupied edits can also prevent conversion. Minecraft does not record who removed blocks. Matching replacement blocks and a matching plain empty chest can pass the checks. Stone added to an outcrop or a path that blends into a bank can look like natural ground. Neither `Ready` nor the block change count tells you whether the upgrade will overwrite your landscaping. Inspect built sites in a copy of the world before enabling automatic upgrades.

### Sails and Airships cannons

Sails and Airships adds up to four cannons to the upper railing when a vanilla outpost generates. Ordinary and forced upgrades check all these conditions before replacing one.

- It sits in one of the four railing gaps, faces outward, has a dark oak fence on each side and a dark oak log below.
- It carries the mod's outpost mark. Its saved operator area matches the stock tower or its base plate.
- It is empty, unloaded and unpowered. It has no custom name or other added data.
- It has never fired or at least 1,200 game ticks have passed since its last shot.

The journal keeps the full original block data of each replaced cannon. The new yard does not put the cannons back.

A cannon that fails these checks blocks replacement even with force. In a railing gap it reports `Deferred: protected cannon at X, Y, Z`. Elsewhere, look for a terrain or obstruction warning at the cannon's position.

Pillagers fire these cannons automatically. The mod records player and pillager shots the same way, so a player-fired cannon can also qualify after the cooldown. Damaged railings leave a cannon protected.

After a recent shot, wait one minute at normal speed without further fire and preview again. If the cannon still blocks the upgrade, go to the reported position and open the cannon with an empty hand. Check for gunpowder, cannonballs, redstone and nearby building, and ask players who use the area whether it is theirs. Leave the site as it is if ownership is unclear. If it is confirmed as unclaimed, back up the world, take out and keep any contents, then pick up that one cannon and run preview again. Each preview reports one obstruction, so repeat the inspection for the next cannon.

## Forcing a single vanilla conversion

Force needs admin permission, level 3 or higher in Minecraft 26.1.2. Gamemasters at level 2 cannot run it. Administrators can target the closest loaded candidate within 112 blocks in the Overworld. Stand outside the footprint. Back up the entire world and inspect the terrain first. Minecraft cannot distinguish player-placed dirt from identical natural soil. Both ordinary and forced upgrades can remove landscaping.

- `/jeg outpost upgrade force preview` pauses automatic retries for this site for one minute. A ready plan reports the number of soil edits covered by force and the relocation totals. Preview writes no journal, changes no blocks and moves no entities.
- `/jeg outpost upgrade force` selects the nearest candidate again, rechecks the plan and applies it immediately. Preview is optional. There is no automatic or whole-world force mode. Legacy JEG yards keep their ordinary rules.

Force can clear raised or disconnected dirt, grass blocks, coarse dirt, rooted dirt and podzol from floor level through five blocks above it, including soil filling holes in the original tower. Higher up, only isolated plain dirt qualifies for this exception, within the planned clearance through block 25. The 16-block support limit still applies. The same tree, shoreline, water occupancy, storage, loot and cannon checks apply. Force can still remove player landscaping. It cannot override combat, intentional vanilla generation, repair records, conflicting journals, overlapping sites or missing chunks.

Both modes use the same relocation rules. If any required move lacks a safe loaded destination, clear the obstruction and try again. If a move fails partway, the server attempts to return the drops and orbs already moved before any blocks change. A message with `unconfirmed returns` above 0 means some could not go back. Check the positions under `forceMoves` in the journal before retrying. The field retains its original name in both modes.

## Legacy upgrades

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

Discovery inspects existing Overworld region files, observed starts and the JEG registry. A sweep considers up to 32 chunk records at a time. A site needs an existing full 9 by 9 chunk square for temporary loading. Incomplete areas get loaded-only checks. UNLOADED means pending, including unresolved references or delayed entity loading. Retry after normal exploration or after resolving storage problems. For DEFERRED, clear occupancy or wait for combat to end. Converted sites can receive their decor later on the first visit. Inspect PROTECTED locations individually. Preserve any ERROR journal and investigate offline. INTENTIONAL identifies the saved generation exemption. For a converted site, CURRENT requires the matching conversion identity in every changed chunk. Unloaded chunks give UNLOADED. A missing or conflicting marker gives ERROR and holds the site for offline review.

### Tested limits

The 26.1.2 pack test resumed discovery across 30 region files in a disposable save. Preview found four eligible sites. Apply converted four and repeat preview reported four current. An intentional vanilla site, storage with items, a player build and a record with unloaded terrain remained untouched. The sweeps generated no new full chunks. The longest observed apply tick was 39 ms in this run and 1,357 ms in an earlier run with other clients active. These measurements cover the whole tick and do not isolate upgrade work. Per-site validation, durable backup and edits still run on the server thread. Allow extra time on large saves and slower storage.

## Recovery

Before the first edit, the server creates a compressed NBT file in the world directory under `jeg-outpost-upgrades/v1-<packed origin>.nbt`. It records a list called `changes` containing packed `pos`, `before`, `after` and any old block entity under `entity`. An expanded vanilla journal records `depth` as 16. Earlier vanilla journals without this field keep their original six-block fingerprint range. Both ranges stop at the world minimum. For a JEG site it also stores the old `site` record. An unversioned site matching its before fingerprint can resume. An exact after match can recover registration alone. For a missing vanilla conversion record, recovery stops if a nearby vehicle or a tagged JEG pillager without a roster entry could duplicate assets. Guards registered elsewhere and ordinary bystanders do not prevent registration. Mixed or modified states require offline review. A partial chunk restore can leave both loot chests present. A detected conflict blocks activation but leaves both chests in place. Keep players out until the save is reconciled.

When drops or experience orbs must move, the server syncs the journal before moving entities and moves them before editing blocks. The optional `forceMoves` list records each required move's entity UUID, type, source and destination. Best-effort mob adjustments are outside this list. On an intact original, the new plan must match the recorded moves exactly, otherwise the retry stops with `relocation plan changed` before moving anything. Registration recovery never replays moves. If interrupted, check the actual entities against the journal offline. There is no automatic rollback of a conversion.

Automatic camp scenery after registration can add props outside the upgrade journal's `changes` list. The journal alone cannot undo them. For full recovery, restore a consistent pre-upgrade whole-world backup. When reconciling an offline copy, compare scenery separately with that backup, preserve player edits, and do not indiscriminately delete or replay anything.

Minecraft saves chunks, entities and the registry independently. If interrupted, stop the server and copy the world before inspecting it. Prefer restoring a consistent whole-world backup. For manual recovery in an offline copy, compare each affected position against both states and preserve any later player edits. Restore the old blocks and block entities together, including both chest positions. Restore the old site record or remove the newly registered vanilla conversion and reconcile its spawned assets and guards. Archive the upgrade file outside the save only after verifying recovery. There is no automatic rollback command.

## Interrupted saves and compatibility

Keep the complete world together with its `jeg-outpost-upgrades` directory. The site registry can save before the terrain. Each new conversion records the affected chunks and an identity derived from the origin, version and journal hashes. A persistent Fabric attachment stores that identity with each changed chunk. Sites can share a chunk. Later looting, damage and landscaping preserve the markers. Activation waits for the affected chunks to be loaded and verified. This covers terrain and block entities, without guaranteeing atomic saves of entities, POI or repair jobs.

Fresh JEG sites need no conversion journal. A current pre-marker registration with a journal stays inactive for review even if it looks complete. Removing old journals can make those registrations indistinguishable from fresh generation. Keep them in place. If registration was interrupted, existing exact-image checks still allow registration from an intact after image or retry from a verified original. A current registration with missing proof never triggers replay. Stop the server and preserve the save and journals before investigation. Restore a consistent whole-world backup or reconcile offline, checking both chest positions, entities and later player changes.

The pack's C2ME 0.4.0-alpha.0.65 defaults to the compatible serializer. Enabling `ioSystem.gcFreeChunkSerializer` can discard Fabric attachments and intentional vanilla start markers. Upgrade operations report ERROR when this serializer is active or its installed module cannot be verified. Keep the outpost pack disabled on previously affected saves until reviewed. Changing the serializer cannot recover erased exemptions. Restore a known-good backup or verify affected starts offline before enabling upgrades, including automatic visits.
