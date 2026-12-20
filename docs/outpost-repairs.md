# Pillager outpost repairs

Field, depot, highland and airfield outposts repair themselves while loaded in the Overworld with outposts enabled. Only registered JEG military sites participate. Legacy yards and ordinary Minecraft outposts are unaffected. No surviving crew is required.

## Stopping repairs

On approach within 88 blocks of the site centre, the action bar gives the centre coordinates and remaining strength of the tower command floor. Break all 25 blocks in that 5 by 5 floor under the glazed room, including the ochre froglight. Losing the last block clears the repair queue and stops repairs, ordinary staffing, vehicle replacements and natural pillager spawning inside that yard. Replacing floor blocks by hand cannot restart it. An authorized [outpost rebuild](outpost-rebuild.md) can reactivate it. A partially destroyed floor can recover. A missing core chunk defers the decision until the whole floor can be checked.

## Guard and crew replacements

An operational base can refill confirmed losses repeatedly after 6,000 quiet ticks (five minutes at 20 TPS). Field, Depot and Highland have eight regular posts each. Airfield has twelve. Natural pillager spawning continues separately and does not count toward this roster. An unloaded guard keeps its post. A replacement joins the garrison and can crew a vehicle when an alarm sounds.

Personnel share the vehicle replacement clock below. Recruitment needs an active yard, a living non-spectator nearby and a safe post or fallback position. Peaceful and disabled mob spawning prevent recruitment. Blocked posts get up to six attempts spaced 100 ticks apart per quiet period. New activity resets the retry budget.

## Final stand

When the command floor falls, surviving defenders can still fight. The base gets one counterattack of up to 24 **additional** armed pillagers, or 36 at an Airfield. They fight on foot and can board available vehicles, including Airfield helicopters. Clearing the garrison first does not prevent the counterattack.

Up to four arrive every ten ticks during a 160-tick window (eight seconds at 20 TPS). The yard must be active and have safe positions and an eligible attacker in range. Creative, spectator and invisible players do not qualify. Leaving the area can reduce the wave. Peaceful or disabled mob spawning at defeat prevents it.

The remaining budget and deadline survive saves. Reloading cannot restart the wave, and older defeated bases get no retroactive attack.

## Watching recovery

Damage restarts a 600-tick quiet period (30 seconds at 20 TPS). Alerts and recent attacks can extend the wait. While work remains, nearby players get a countdown or queue count every ten seconds. Each ready base restores one block every two or three ticks, up to four per half second. Each placement has sound and particles. Within 64 blocks, a temporary builder moves and swings when there is nearby solid footing. It cannot fight, drop items or restart the vehicle timer. It disappears after ten idle ticks. For a tour, blast the yard and dig into nearby dirt, then let the alert expire. Leave the command floor intact until the recovery demonstration is complete.

## Replacing vehicles and weapons

Each base waits 6,000 server game ticks (five minutes at 20 TPS) after its latest confirmed loss or local activity. The deadline survives saves and advances while the server ticks, even away from the site. Check pending slots and remaining seconds with `/jeg outpost status`. At zero the next ten-tick service can deploy. Blocked pads retry every 20 ticks. The command floor must survive, the area must be loaded and ticking, and mob spawning must be allowed outside Peaceful.

Bell alerts (including `/jeg outpost alert`), tracked block damage, guard and vehicle hits, combat contacts and further losses restart that site's wait. Ordinary automatic repairs do not. Visible living survival or adventure players within 64 blocks also keep the yard busy. Airborne approaches count within 128 blocks or within 192 blocks of either airfield flak station. Observe in creative or spectator mode to let the timer run.

Taking control of a sentry or flak gun captures it. For ground vehicles and helicopters, drive or fly at least four blocks from the boarding point in one trip. Captured assets stay with the player. Move them clear of the original pad to allow deployment. Only an unoccupied, unattached wreck belonging to the lost slot can be cleared from that pad. Replacements use the original fleet layout and paint.

A vehicle away on patrol or missing from loaded chunks keeps its slot. Older saves can recover loaded wrecks and captured guns. Losses that left no evidence before installation cannot be inferred safely. Destroying the command floor cancels replacements alongside block repairs.

## Scope and protection

- Only observed damage to indexed sites is queued. Existing craters from before installation are not reconstructed. The server saves pending states, resume times and permanent losses by site origin in jeg:outpost_repairs.
- Within the template only approved materials matching the original block at that position qualify. Outside its volume, common natural ground qualifies up to 24 blocks beyond each horizontal edge, from 12 below to 6 above yard level. The corners are included. Airfield bounds include the runway.
- Only air and fire can be filled. Solid replacements, water and containers cancel that position. Block repairs never regenerate block entities or loot. Unsupported blocks and positions occupied by pickable entities or vehicles wait. Loose drops do not block work.
- A replacement made of the same material as the template, or natural ground placed by a player in the terrain band, cannot be distinguished by ownership once broken. Mining eligible material also starts repairs.
- Each base retains up to 16,384 positions plus priority for command damage. The service checks chunk availability before reading the floor or working at a position. It does not request chunk tickets. Changes bypassing server block notifications are outside damage tracking.

## Clock regression

The long test requires the environment variable `JEG_OUTPOST_CLOCK=1` and `-PgameTests=OutpostRespawnClock -PwithPack`. It sprints through 6,000 ticks in a disposable world and observes another 30 ticks at normal speed. The regular builder test checks that automatic repairs leave a pending replacement deadline unchanged.
