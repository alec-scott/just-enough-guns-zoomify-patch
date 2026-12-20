# Pillager vehicle weapon damage

Every vehicle weapon fired by a pillager deals **50% of its normal entity damage exactly once**. At shot creation, capture `PillagerVehicleDamage.scale(operator)` using the actual firing seat. An explicit pillager crew order without a seated shooter uses `PillagerVehicleDamage.SCALE`. Players, other mobs, missing operators and autonomous fire keep full damage. Ignore vehicle tags, faction, nearby passengers and whoever occupies the seat at impact.

## Survival player damage

One Pillager attack can cost each player at most **6 health (3 hearts)**, including on Hard. Apply the vehicle factor first. Count difficulty-adjusted damage before armour, resistance and shield mitigation. A blocked component still spends budget. Weak hits keep their usual damage within the remaining budget. A player on 6 health or less can die.

Share one `PillagerPlayerDamage` instance across pellets, direct and splash hits, cluster children and delayed secondary blasts, even after dismount or capture. The attack limit survives the burst window. Separate attacks from the same shooter share another 6 health per victim over a rolling 10 server ticks. Later attacks and different shooters have independent allowances. Unmanned crew orders use the gun UUID for this window. Protected passengers retain the full hull redirect. Exposed passengers count against the player limit.

Use the actual operator at launch for every regional variant. Handheld JEG guns use the player limit without vehicle scaling. The simulated truck fallback keeps its 0.30 factor and shares the guard's burst budget on foot. Its direct hull path and real vanilla crossbows are unchanged. Suppress direct Pillager projectile ignition on players because later vanilla burn ticks lose the shooter. Environmental fire, falls and vehicle destruction can still cause separate damage.

## Who fires

- `OutpostVehicles.defendMounted` calls `VehicleEntity.outpostCrewEngage`. A pillager driver can work vacant stations on HMG, rocket and TOW pickups, LAV-150, LAV-25, LAV-AD and YX-100. The normal selector skips CM and GS. If engagement fails, including on an unarmed truck, the guard uses a separate simulated crossbow. Keep its 0.30 factor in `applyEvent` even though it reads sentry stats.
- `EnemyVehicleSpawnItem` creates pillagers for eggs and raids. `EnemyVehicleSpawner` can reuse a natural gunner of another species. `EnemyVehicleController` selects cannon or coax on LAV-150 and BMP-2, gun or rockets for the AH-6 pilot, and separate Mi-28 pilot (rockets, 9M120, 9M336) and gunner (gun, 9M120) controls. Outpost helicopters use the same controller with a solo pilot. Check each shooter independently.
- `OutpostVehicles.defend` and `flak` explicitly call `AutoDefenceEntity.orderPillagerCrewFire` on behalf of the Pillager crew of the unmanned gun. Only a gun-owned round fired under that active order qualifies. Generic `orderTarget` replaces the attribution even on the same target. Cancellation, expiry and player capture clear the order. Autonomous rounds remain independent even with an order pending.

## Firing routes and integration checks

| Entry | Weapons and damage paths |
| --- | --- |
| `VehicleEntity.tryFireVehicleWeapon` â†’ `BulletEntity` | Use the seat shooter. Apply the seat factor to stored damage and independently to blast damage. Yard block protection stays separate. Ordinary hits read `DATA_DAMAGE`, including MG, coax, HMG, RWS, helicopter and CH-47 door guns, GAU-12 and AC-130 gunner 20/40 mm. Preserve weapon tuning and falloff. |
| `AutoDefenceEntity` â†’ `fireUnmanned` | The weapon owns the bullet. The shared configuration applies one factor when `orderingRound` matches the active Pillager crew order. Include ordered flak direct, time, range and proximity hits. Preserve the proximity bonus. Autonomous sentry, flak, HPJ-11 and speedboat stay full. Manual shots use the seat route. |
| `BulletEntity.handleSpecialImpact` | AH-6/Mi-28 70/80 mm rockets, LAV/BMP 20/25/30 mm and A-10 GAU-8 can bypass stored damage. Check direct stats, manual radial damage and any vanilla explosion separately. Include mounted test rocket launchers while keeping handheld shots free of vehicle scaling. |
| `VehicleEntity.launchMissile` â†’ `VehicleMissileEntity` | Both TOW mounts, BMP-2, FIM-92, Mi-28 including Kh-39, and AGM-65D/G use the launcher shooter. Cover vehicle and living profile damage plus vanilla entity damage. Wire guidance and lock state do not determine damage. |
| `ShellGunEntity.fireShell` â†’ `ShellEntity` | YX-100, PLZ-05, Mk42, BL-132, howitzer, Type 63 and rocket pickup use the gun operator. Cover AP, HE, solid hits, proximity bursts, combined direct and splash, cluster bomblets and incendiary fragments. Shell terrain blasts use `blocksOnly`. Preserve smoke and ignition. |
| Other shell creators | AC-130 seat 1 fires 105 mm directly through `Ac130Entity.fireShell`. Mortar uses `MortarRoundEntity`, a shell with the loader as owner. Only players can load it today, including from outside. No pillager AI currently operates these two weapons. |
| `SecondaryBlasts.Pending` | Carry the parent's factor into delayed AC-130 and Maverick explosions. Mavericks can have a null damage source. Scale entity damage for damaging events only. |

## Adding a weapon

1. Trace the firing seat or order through every projectile factory. Keep the factor on the shot through dismount, owner loss, save/load where supported, and any delayed or child events. Children inherit the original factor even when the owner is gone.
2. Apply it once per independent damage amount. Never multiply an already scaled amount again. Preserve thresholds, blast power, radius, block resistance, terrain, knockback, visuals, reload and vehicle HP. Leave ramming, wrecks and ambient fire alone.
3. Compare identical hits for a pillager, player on a tagged vehicle, other mob and autonomous mount. Check direct, splash and children against living and vehicle targets. A normal 20 becomes 10 for a pillager and stays 20 for the controls.

## Focused pack regression

Run from an isolated project copy in lane B with Java 25 and the Gradle lock. The environment settings select the damage comparisons inside the two larger tests.

```powershell
$env:JEG_DAMAGE_BASELINE=$null
$env:JEG_YX100_ONLY='1'
$env:JAVA_TOOL_OPTIONS='-Djeg.outpostHeliDamageOnly=true'
.\gradlew.bat runClientGameTest -Plane=b -PwithPack '-PgameTests=PillagerPlayerDamage,OutpostHelicopterSortie,OutpostWeapons,SecondaryCrewDamage' '-Pminecraft_version=26.1.2' '-Pfabric_version=0.155.3+26.1.2' '-Ploader_version=0.20.1' --project-cache-dir .gradle-lanes/b
```

- `PillagerPlayerDamage` forces hits on Hard survival players, clears immunity between repeated impacts and checks mitigation, simulated truck fire, generic orders, capture and in-flight operator swaps.
- Run `OutpostConvertedAssets` separately for the converted-site lifecycle. It configures sentry and flak rounds with and without an order and inspects player rounds fired after capture. Expected ordered / autonomous / player damage is 4 / 8 / 8 and 3 / 6 / 6 respectively. These values precede impact and fuze bonuses.
- `OutpostWeapons` compares mounted YX-100 and Mk42 fire at forced centre impacts, plus coax configuration and child damage.
- `OutpostHelicopterSortie` compares server-triggered launch settings for yard, raid and player crews, including a TOW control. Each fired rocket is forced through its entity impact handler after dismount. An unregistered target records the direct damage call separately from area damage for comparison with the launch value. Fresh projectiles replay the player and yard settings against shielded and exposed pigs and a LAV-25. Health loss combines all blast calls. The 80 mm vehicle check places the LAV-25 nine blocks away at the custom splash cutoff.
- `SecondaryCrewDamage` invokes AC-130 and Maverick D/G scheduling directly and measures near and far damage after dismount. It checks the policy for a vindicator and no operator. It does not fly an aircraft sortie.
