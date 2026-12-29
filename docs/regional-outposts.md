# Regional Pillager outposts

Enable `jeg:outposts` in the Overworld and explore **new terrain** to find the regional military sites. A biome changes the odds of finding each design. Two camps in the same forest can have different layouts, vehicles and weapons. Returning to a site or reloading the world keeps its saved choices.

> **Cliff airbases on the archived Tectonic and Terralith pack**
>
> We found no naturally generated cliff airbase among 2,102 eligible military starts across four seeds. A separate check of 154,032 positions and rotations at 12 selected locations found no safe fit. Other locations may work, but players should not count on finding a cliff airbase in this pack. Where the mountain fails the safety checks, generation keeps the usual fallback. Ordinary airfields and coastal batteries were found.

| Site | What to look for | What to expect on approach |
| --- | --- | --- |
| Field camp | Camouflage in wooded terrain | Woodland guards carry Sub-Sonic Rifles and Custom SMGs. Watch for shotguns near the entrance. |
| Depot | A supply yard, common in hot regions | Assault and Service Rifles, with a chance of one LMG specialist. |
| Highland | A fortified gate, sometimes with a mountain beacon | Infantry and Semi Auto Rifles with a bolt-action marksman. |
| Polar | A white installation in cold country | Rifle posts cover the approaches. Close guards carry compact weapons. |
| Kasbah | A walled desert or badlands compound | Shotguns and SMGs cover entrances while assault rifles cover open ground. |
| Stockade | A palisade in woodland or savanna | A mix of suppressed rifles, SMGs and close-range guards. |
| Airfield | Open, dry terrain with room for flight operations | Compact crew weapons, shotgun guards and rifle posts around the perimeter. |
| Cliff airbase | A runway and hangars cut into a suitable mountainside | Look up for aircraft and watch the two Mk42 gun positions. Riflemen cover the exterior and close-range guards cover the tunnels. |

On the plains, expect more Service and Burst Rifles. The regional yards have rooftop flak and either a sentry or another flak position. On the coast, check the shoreline for a separate gun battery before heading for the main gate. The gate may open onto a steep bank.

### Flying toward an outpost

Flying a JEG plane or helicopter can wake a registered regional yard on the server within 288 blocks of its bounds, including altitude. The aircraft must also be less than 384 blocks from the site center. This applies in any direction and excludes spectators. Separate coastal batteries keep their own activation ranges.

Outside Peaceful, an undefeated, operational yard can ready its roof crews before ground patrols activate if the server is already simulating the gun and its crew position. Crewed flak needs a hostile aircraft within 192 blocks of the gun, a loaded firing path and a clear line of sight.

While airborne in a JEG plane or helicopter, you can see uniformed Pillagers up to 192 blocks away if the server is already tracking them for you. Fog and terrain can still hide them. With LSS 0.19.0 on your client, terrain in your direction of travel can get higher priority as you fly. This only affects terrain already in a request batch, within streaming distance and available from the server. There is no guaranteed sighting range, so you may come within flak range before the roof appears. Global view and simulation distances stay unchanged.

A crewed Mk42 can target a Survival player on foot or in a vehicle, including a boat. Its targeting range is 14 to 160 blocks from the gun, counting elevation. It needs a clear view and a firing solution within its arc. An empty boat draws no fire on its own. A shell can hurt the rider even when the boat survives. Pillager-fired Mk42 shells use half the damage scale of the same round fired by a player.

If every landing route stays blocked, a returning helicopter can hold overhead indefinitely. It checks again every eight ticks. Keep the approach, shaft and landing pad clear.

## Recognizing the garrison

Each military site has a uniform style. Field guards wear camouflage, airfield crews wear flight harnesses and cliff crews have orange shoulder panels. The site's saved region determines the colors. A snowy field camp and a desert field camp share the same cut but use white and sand camouflage respectively.

Even two taiga posts can look different. On seed `875137` in the archived pack, an inland field camp had earth-toned walls and a coastal polar base had white buildings with red accents. The polar guards wore green camouflage with white trim and coastal insignia. At a staged polar base in snowy plains, the uniforms were mostly white. The taiga base's gate was clear, but the ground dropped steeply to the water just beyond it. Scout the bank before driving out.

Look at the sleeves and back for the unit badge. Sites with a separate coastal battery use naval insignia. Guards, operators, reinforcements and final-stand defenders wear their own site's colors even when they leave the yard. Clothing is cosmetic and adds no armor. Ordinary vanilla Pillagers keep their usual outfits.

## Existing worlds

Back up the world before enabling migration. Existing military sites retain their saved layouts. New coastal batteries and cliff hangars require newly generated terrain. The runway needs a clear approach and the hangars need enough rock behind the entrance.

To repair a military site, move people and vehicles out of the damaged area and use `/jeg outpost rebuild`. Repairs follow the saved design. They can fill gaps or replace fire and leave solid blocks in place. Keep the area loaded while repairs wait for nearby entities to load and the space to clear.

With the pack enabled, an eligible older vanilla watchtower or ruin can convert automatically when a player comes within 112 blocks. For a survey before visiting, use `/jeg outpost upgrade all preview`. During the survey, automatic conversions pause. For a nearby site, `/jeg outpost upgrade preview` checks the closest loaded candidate and pauses its automatic retry for one minute. Ordinary upgrades can cross some natural streambanks and lake edges. If a swimmer blocks the work, let it clear the area and preview again. Player construction and incomplete chunk loading can also block conversion. See [the upgrade guide](outpost-upgrade.md) for protection rules and recovery.

The 10% of new starts deliberately kept vanilla and recorded exemptions stay vanilla across visits. Unconverted sites keep ordinary Pillager spawning. Turning off the data pack keeps new generation vanilla. Existing military guards shed their uniforms while `jeg:outposts` is off and wear their site's colors again when it returns. Disabling the pack leaves existing buildings in place.
