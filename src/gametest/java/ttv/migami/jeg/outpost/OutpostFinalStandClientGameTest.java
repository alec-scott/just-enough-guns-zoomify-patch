package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import ttv.migami.jeg.outpost.OutpostSites.Site;

/**
 * Guard and pilot losses, repeated restocking, the one-shot final stand and defeat persistence at the registered
 * military yards. Everything is judged from world state (living, armed, tagged Pillagers in and around the site,
 * site.homes, site.assets, OutpostRepair.defeated), so it needs no production API beyond what already exists.
 * The repair service receives explicit game times at the quiet boundary. Movement and combat use real ticks.
 *
 * Criteria (shared with the production and natural-spawn owners):
 * - restock: confirmed deaths are replaced only after 6000 quiet ticks, never above the normal roster, never during
 *   an alert or attack window, never twice for one death, and never for personnel that merely unloaded;
 * - final stand: on the defeat transition one burst of NEW armed pillagers appears, bounded by
 *   half to full strength per yard (24 ground, 36 airfield), completes inside
 *   {@link #BURST_TICKS}, engages the player, and never repeats after reload or service;
 * - after defeat: no new normal roster, no new vehicles, no wave for old defeats, Peaceful or spawn_mobs off;
 * - /jeg outpost rebuild reactivates the yard for a new cycle.
 */
public final class OutpostFinalStandClientGameTest implements FabricClientGameTest {
    static final int QUIET = 6000;
    static final int BURST_TICKS = 400;
    static final int WAVE_WINDOW = 160;
    static final int GROUND_MAX = 24, AIRFIELD_MAX = 36;
    static final double WAVE_MIN = .5;

    /** Counts overworld ticks and records the peak head-count of each tracked yard on every tick. */
    private static final class Track {
        long elapsed;
        boolean armed;
        Site intruderYard;
        boolean secondAlarm;
        final Set<UUID> recruits = new HashSet<>();
        final Set<UUID> engaged = new HashSet<>();
        final java.util.Map<Site, Integer> peakGuards = new java.util.HashMap<>();
        final java.util.Map<Site, Integer> liveNow = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.Map<Site, Integer> pilotsNow = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.Map<Site, Integer> peakWave = new java.util.HashMap<>();
        final java.util.Map<Site, Set<UUID>> everSeen = new java.util.HashMap<>();
        final java.util.Map<Site, Set<UUID>> baseline = new java.util.HashMap<>();
        final java.util.Map<Site, Set<UUID>> otherYards = new java.util.HashMap<>();
        Site observing;
        long started;
        final java.util.Map<UUID, Pillager> observed = new java.util.LinkedHashMap<>();
        final java.util.Map<Site, Long> lastNewSpawn = new java.util.HashMap<>();
        final java.util.Map<Site, Long> firstNewSpawn = new java.util.HashMap<>();
    }

    private static final Set<Site> targeting = new java.util.HashSet<>(), boarded = new java.util.HashSet<>();
    private static final Track TRACK = new Track();

    @Override
    public void runTest(ClientGameTestContext context) {
        // Long game-time waits are bounded by the render thread, so draw as little as possible. This only touches
        // the private test run's Iris state, never a player's settings.
        context.runOnClient(mc -> {
            try {
                Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                Object config = api.getMethod("getConfig").invoke(api.getMethod("getInstance").invoke(null));
                config.getClass().getMethod("setShadersEnabledAndApply", boolean.class).invoke(config, false);
                System.out.println("FINAL STAND progress: shaders off for the long waits");
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.out.println("FINAL STAND progress: could not turn shaders off: " + e);
            }
        });
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("gamerule spawn_mobs true");
            server.runOnServer(s -> {
                var level = s.overworld();
                OutpostRepairClientGameTest.place(level);
                ServerLivingEntityEvents.AFTER_DEATH.register((victim, source) -> {
                    if (victim.level() != level || TRACK.observing == null || !(victim instanceof Pillager p)
                            || !p.entityTags().contains(OutpostFinalStand.MARK)) return;
                    System.out.println("WAVE death t=" + (level.getGameTime() - TRACK.started)
                            + " id=" + p.getUUID() + " pos=" + p.position() + " cause=" + source.getMsgId()
                            + " attacker=" + actor(level, source.getEntity()) + " direct=" + actor(level, source.getDirectEntity()));
                });
                ServerTickEvents.END_LEVEL_TICK.register(current -> {
                    if (!TRACK.armed || current != level) return;
                    TRACK.elapsed++;
                    if (TRACK.observing != null) {
                        long elapsed = level.getGameTime() - TRACK.started;
                        for (var id : TRACK.observing.responders) {
                            if (level.getEntity(id) instanceof Pillager p) TRACK.observed.putIfAbsent(id, p);
                        }
                        if (elapsed % 40 == 0) {
                            long armed = TRACK.observed.values().stream().filter(p -> p.isAlive() && !p.getMainHandItem().isEmpty()).count();
                            System.out.println("WAVE t=" + elapsed + " yard=" + TRACK.observing.variant + " tracked="
                                    + TRACK.observed.size() + " armedAlive=" + armed);
                            for (var other : OutpostSites.get(level).all.values()) {
                                if (other == TRACK.observing) continue;
                                other.assets.forEach((key, id) -> {
                                    var vehicle = level.getEntity(id);
                                    if (vehicle != null && TRACK.observing.bounds().inflate(96, 48, 96).contains(vehicle.position()))
                                        System.out.println("WAVE visiting asset t=" + elapsed + " originYard=" + other.variant
                                                + " key=" + key + " " + actor(level, vehicle));
                                });
                            }
                        }
                    }
                    // The fixtures are stacked. A shell can open a hole to the next yard and end contact.
                    var yard = TRACK.intruderYard;
                    if (yard != null && !level.players().isEmpty()) {
                        var player = level.players().getFirst();
                        for (var id : TRACK.recruits) {
                            if (!(level.getEntity(id) instanceof Pillager p) || !p.isAlive() || player.isCreative()) continue;
                            // OutpostResponse clears the infantry target when assigning a driver.
                            boolean driving = OutpostResponse.assigned(p) && p.getVehicle() != null
                                    && p.getVehicle().isAlive() && yard.assets.containsValue(p.getVehicle().getUUID());
                            if (TRACK.elapsed % 40 == 0 && !TRACK.engaged.contains(id)) {
                                System.out.println("FINAL STAND observe " + id + " pos=" + p.blockPosition()
                                        + " player=" + player.blockPosition() + " sight=" + OutpostGuards.inSight(level, yard, p, player)
                                        + " tick=" + level.getGameTime() + " alertUntil=" + yard.alertUntil
                                        + " driving=" + driving + " assigned=" + OutpostResponse.assigned(p) + " target=" + p.getTarget());
                            }
                            if ((p.getTarget() == player || p.getLastHurtMob() == player)
                                    && TRACK.engaged.add(id)) {
                                System.out.println("FINAL STAND recruit " + id + " tick=" + level.getGameTime()
                                        + " hp=" + p.getHealth() + " driving=" + driving + " target=" + p.getTarget());
                            }
                        }
                        if (TRACK.secondAlarm && TRACK.elapsed % 20 == 0) {
                            System.out.println("FINAL STAND second alarm tick=" + level.getGameTime()
                                    + " player=" + player.blockPosition() + " hp=" + player.getHealth()
                                    + " vacancies=" + yard.vacancies + " homes=" + yard.homes
                                    + " " + heliState(level, yard) + " " + groundUnits(level, yard));
                        }
                        if (player.isCreative()) TRACK.intruderYard = null;
                        else if (!yard.center.above(8).closerToCenterThan(player.position(), 5)) {
                            System.out.println("FINAL STAND intruder displaced yard=" + yard.variant + " tick="
                                    + level.getGameTime() + " pos=" + player.blockPosition() + " hp=" + player.getHealth());
                            positionIntruder(level, yard);
                        }
                    }
                    for (var site : OutpostSites.get(level).all.values()) {
                        if (site.variant == 0) continue;
                        int liveCount = living(level, site, true).size();
                        TRACK.liveNow.put(site, site.expandedRoster ? liveCount : -1);
                        TRACK.pilotsNow.put(site, pilots(level, site));
                        TRACK.peakGuards.merge(site, liveCount, Math::max);
                        var seen = TRACK.everSeen.computeIfAbsent(site, k -> new HashSet<>());
                        var base = TRACK.baseline.getOrDefault(site, Set.of());
                        int fresh = 0;
                        for (var p : around(level, site, 96)) {
                            if (base.contains(p.getUUID())) continue;
                            if (site.responders.contains(p.getUUID()) && p.isAlive() && p.entityTags().contains(OutpostFinalStand.MARK)
                                    && !p.getMainHandItem().isEmpty()) {
                                if (!p.isPassenger() && p.getTarget() instanceof net.minecraft.server.level.ServerPlayer target
                                        && target.isAlive() && !target.isCreative() && !target.isSpectator() && targeting.add(site))
                                    System.out.println("GATE FOOT yard=" + site.variant + " fresh=" + p.getUUID() + " target=" + target.getUUID());
                                var ride = p.getVehicle();
                                if (ride != null && ride.isAlive() && site.assets.containsValue(ride.getUUID())
                                        && ride.getPassengers().contains(p) && boarded.add(site))
                                    System.out.println("GATE BOARD yard=" + site.variant + " fresh=" + p.getUUID() + " vehicle=" + ride);
                            }
                            fresh++;
                            if (seen.add(p.getUUID())) {
                                System.out.println("FINAL STAND seen yard=" + site.variant + " tick=" + level.getGameTime()
                                        + " id=" + p.getUUID() + " pos=" + p.blockPosition() + " age=" + p.tickCount
                                        + " tags=" + p.entityTags() + " riding=" + p.getVehicle());
                                TRACK.firstNewSpawn.putIfAbsent(site, TRACK.elapsed);
                                TRACK.lastNewSpawn.put(site, TRACK.elapsed);
                            }
                        }
                        TRACK.peakWave.merge(site, fresh, Math::max);
                    }
                });
            });
            context.waitTicks(60);
            server.runCommand("difficulty normal");
            context.waitTicks(800);
            server.runOnServer(s -> {
                var level = s.overworld();
                var player = level.players().getFirst();
                player.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 1_000_000, 4));
                TRACK.armed = true;
            });
            var level = new ServerLevel[1];
            server.runOnServer(s -> level[0] = s.overworld());
            Site[] sites = new Site[4];
            server.runOnServer(s -> {
                for (var site : OutpostSites.get(s.overworld()).loaded) sites[site.variant - 1] = site;
            });
            // Yard 1 = field (ground), 4 = airfield. Yards 2 and 3 are the peaceful and spawn-rule controls.
            restock(context, server, sites[0]);
            restock(context, server, sites[3]);
            pilotPhase(context, server, sites[3]);
            finalStand(context, server, sites[0], false);
            finalStand(context, server, sites[3], false);
            controls(context, server, sites[1], sites[2]);
            System.out.println("FINAL STAND PASS restock x2 on field and airfield, one-shot wave, persistence, controls");
        }
    }

    // ---------------------------------------------------------------- restock

    private static void restock(ClientGameTestContext context, TestServerContext server, Site site) {
        boolean airfield = site.variant == Outposts.AIRFIELD;
        String tag = "restock " + Outposts.variantName(site.variant);
        int[] normal = new int[1];
        Set<UUID> originalRoster = new HashSet<>();
        List<UUID> dead = new ArrayList<>();
        // Yards are stacked 65 blocks apart; staffing only runs with a player in range, so move there and let it finish.
        server.runOnServer(s -> near(s.overworld(), site, true));
        context.waitFor(mc -> TRACK.liveNow.getOrDefault(site, -1) >= (airfield ? 12 : 8), 2400);
        server.runOnServer(s -> {
            var level = s.overworld();
            near(level, site, true);
            normal[0] = living(level, site, true).size();
            check(normal[0] == (airfield ? 12 : 8), tag + " normal roster " + normal[0]);
            originalRoster.addAll(site.homes.keySet());
            TRACK.baseline.put(site, ids(around(level, site, 96)));
            TRACK.peakGuards.put(site, normal[0]);
            site.alertUntil = 0;
            site.readyAt = 0;
            site.attackedUntil = 0;
        });
        for (int round = 1; round <= 2; round++) {
            String where = tag + " round " + round;
            int[] killed = new int[1];
            long[] start = new long[1];
            server.runOnServer(s -> {
                var level = s.overworld();
                // Exercise six distinct posts over the two rounds, including the central infantry.
                var victims = living(level, site, true).stream().filter(p -> originalRoster.contains(p.getUUID()))
                        .sorted(java.util.Comparator.comparingDouble(p -> site.center.distSqr(site.homes.get(p.getUUID()))))
                        .toList();
                check(victims.size() >= 3, where + " fewer than three original guards");
                killed[0] = Math.min(3, victims.size());
                for (int i = 0; i < killed[0]; i++) {
                    var guard = victims.get(i);
                    dead.add(guard.getUUID());
                    guard.hurtServer(level, level.damageSources().generic(), 1000F);
                    check(!guard.isAlive(), where + " death not confirmed");
                }
                start[0] = TRACK.elapsed;
                TRACK.peakGuards.put(site, living(level, site, true).size());
            });
            context.waitTicks(10);
            server.runOnServer(s -> {
                long left = site.replaceAfter - s.overworld().getGameTime();
                check(left >= QUIET - 60 && left <= QUIET, where + " quiet deadline is " + left + " ticks, expected "
                        + QUIET + " (vacancies " + site.vacancies.size() + ")");
            });
            sprint(context, server, site, QUIET - 100);
            server.runOnServer(s -> check(living(s.overworld(), site, true).size() < normal[0],
                    where + " restocked before the quiet delay: " + living(s.overworld(), site, true).size()
                            + " of " + normal[0]));
            sprint(context, server, site, QUIET + 400);
            server.runOnServer(s -> {
                var level = s.overworld();
                var now = living(level, site, true);
                check(now.size() == normal[0], where + " not restored to " + normal[0] + " (" + now.size() + ")");
                check(TRACK.peakGuards.get(site) <= normal[0], where + " exceeded regular strength "
                        + TRACK.peakGuards.get(site) + " > " + normal[0]);
                for (var guard : now) {
                    check(!dead.contains(guard.getUUID()), where + " a dead guard is back");
                    check(!guard.getMainHandItem().isEmpty(), where + " unarmed recruit " + guard.getUUID());
                    check(site.bounds().inflate(8, 8, 8).contains(guard.position()), where + " recruit outside yard");
                }
                dead.clear();
            });
        }
        // Active combat: a death starts the quiet delay (original deadline); fighting that continues renews it, so the
        // original deadline must not restock, nothing restocks while combat lasts, and only a full quiet interval after
        // the last activity does.
        long[] original = new long[1], renewed = new long[1];
        int[] before = new int[1];
        server.runOnServer(s -> {
            var level = s.overworld();
            living(level, site, true).getFirst().hurtServer(level, level.damageSources().generic(), 1000F);
            before[0] = living(level, site, true).size();
        });
        context.waitTicks(10);
        server.runOnServer(s -> original[0] = site.replaceAfter);
        context.waitTicks(600);
        server.runOnServer(s -> {
            var level = s.overworld();
            site.attackedUntil = level.getGameTime() + 1200;
            site.alertUntil = site.attackedUntil;
            site.readyAt = site.attackedUntil;
            OutpostReplacements.activity(level, site);
            renewed[0] = site.replaceAfter;
            check(renewed[0] == level.getGameTime() + QUIET && renewed[0] > original[0],
                    tag + " renewed activity did not restart the quiet delay: " + original[0] + " -> " + renewed[0]);
        });
        clockAt(context, server, site, () -> original[0] + 1);
        server.runOnServer(s -> check(living(s.overworld(), site, true).size() == before[0],
                tag + " restocked at the original deadline after renewed activity or during combat: "
                        + living(s.overworld(), site, true).size() + " vs " + before[0]));
        server.runOnServer(s -> { site.attackedUntil = 0; site.alertUntil = 0; site.readyAt = 0; });
        clockAt(context, server, site, () -> renewed[0] - 1);
        server.runOnServer(s -> check(living(s.overworld(), site, true).size() == before[0], tag + " restocked before the renewed deadline " + renewed[0]));
        // Responders dispatched during the fight keep the yard engaged for a while; follow replaceAfter until it stops moving.
        long[] seen = {renewed[0]};
        int[] stable = {0};
        for (int i = 0; i < 20 && stable[0] < 2; i++) {
            context.waitTicks(40);
            server.runOnServer(s -> {
                if (site.replaceAfter == seen[0]) stable[0]++;
                else { stable[0] = 0; seen[0] = site.replaceAfter; }
            });
        }
        check(stable[0] >= 2, tag + " the yard never went quiet; replaceAfter kept moving (last " + seen[0] + ")");
        renewed[0] = seen[0];
        System.out.println("FINAL STAND " + tag + " last activity moved the deadline " + (renewed[0] - 0) + " (set at renewal; recaptured after combat cleared)");
        clockAt(context, server, site, () -> renewed[0] - 1);
        server.runOnServer(s -> check(living(s.overworld(), site, true).size() == before[0],
                tag + " restocked a tick before the renewed deadline " + renewed[0]));
        clockAt(context, server, site, () -> renewed[0] + 5);
        server.runOnServer(s -> check(living(s.overworld(), site, true).size() == normal[0],
                tag + " never restocked after the renewed quiet interval " + living(s.overworld(), site, true).size()
                        + " of " + normal[0] + " now=" + s.overworld().getGameTime() + " renewed=" + renewed[0] + " replaceAfter=" + site.replaceAfter
                        + " alertUntil=" + site.alertUntil + " attackedUntil=" + site.attackedUntil + " vacancies=" + site.vacancies.size()
                        + " nextStaff=" + site.nextStaffAttempt + " recruitAttempts=" + site.recruitAttempts + " staffed=" + site.staffed));
        // A guard that merely unloads is not a loss, and a reload never adds a duplicate.
        server.runOnServer(s -> {
            var level = s.overworld();
            // Keep the recruits in the yard for the following combat check.
            for (var guard : living(level, site, true).stream()
                    .sorted(java.util.Comparator.comparing(p -> !originalRoster.contains(p.getUUID())))
                    .limit(2).toList()) guard.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            TRACK.peakGuards.put(site, 0);
            TRACK.everSeen.remove(site);
            TRACK.baseline.put(site, ids(around(level, site, 96)));
        });
        sprint(context, server, site, QUIET + 600);
        server.runOnServer(s -> {
            var level = s.overworld();
            check(living(level, site, true).size() <= normal[0] - 2 + 0,
                    tag + " unloaded personnel were duplicated " + living(level, site, true).size());
            check(!TRACK.everSeen.containsKey(site) || TRACK.everSeen.get(site).stream().noneMatch(id -> !site.homes.containsKey(id)
                    && level.getEntity(id) instanceof Pillager p && p.entityTags().contains(OutpostGuards.MARK)),
                    tag + " unregistered duplicate guard appeared");
        });
        // New recruits actually fight: a survival intruder in sight draws fire from a restocked guard.
        server.runOnServer(s -> {
            var level = s.overworld();
            var victims = living(level, site, true);
            victims.getFirst().hurtServer(level, level.damageSources().generic(), 1000F);
            near(level, site, false);
            site.alertUntil = 0;
            site.readyAt = 0;
            site.attackedUntil = 0;
        });
        sprint(context, server, site, QUIET + 100);
        server.runOnServer(s -> {
            var level = s.overworld();
            TRACK.engaged.clear();
            TRACK.recruits.clear();
            TRACK.recruits.addAll(ids(living(level, site, true)));
            TRACK.recruits.removeAll(originalRoster);
            check(!TRACK.recruits.isEmpty(), tag + " no live recruits for combat");
            positionIntruder(level, site);
        });
        context.waitTicks(200);
        server.runOnServer(s -> {
            var level = s.overworld();
            var player = level.players().getFirst();
            long engaged = living(level, site, true).stream().filter(g -> g.getTarget() == player
                    || g.getLastHurtMob() == player || g.isUsingItem()).count();
            check(engaged > 0, tag + " restocked guards are not engaging the intruder");
            check(!TRACK.engaged.isEmpty(), tag + " no recruit targeted or hit the player " + TRACK.recruits
                    + " response=" + OutpostResponse.status(site));
            System.out.println("FINAL STAND " + tag + " engaged recruits=" + TRACK.engaged.size() + " normal=" + normal[0]);
            TRACK.recruits.clear();
            player.setGameMode(GameType.CREATIVE);
            near(level, site, true);
        });
    }

    private static String describe(ServerLevel level, Site site, net.minecraft.core.BlockPos pos) {
        return pos.toShortString() + " inBounds=" + site.bounds().contains(pos.getCenter()) + " suppressed="
                + OutpostSpawning.suppressed(level, pos) + " NATURAL=" + natural(level, pos) + " PATROL="
                + net.minecraft.world.entity.SpawnPlacements.checkSpawnRules(net.minecraft.world.entity.EntityType.PILLAGER, level,
                net.minecraft.world.entity.EntitySpawnReason.PATROL, pos, level.getRandom())
                + " difficulty=" + level.getDifficulty() + " blockLight=" + level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos)
                + " skyLight=" + level.getBrightness(net.minecraft.world.level.LightLayer.SKY, pos) + " floor=" + level.getBlockState(pos.below())
                + " bounds=" + site.bounds() + " defeated=" + OutpostRepair.get(level).defeated(site);
    }

    private static boolean natural(ServerLevel level, net.minecraft.core.BlockPos pos) {
        return net.minecraft.world.entity.SpawnPlacements.checkSpawnRules(net.minecraft.world.entity.EntityType.PILLAGER,
                level, net.minecraft.world.entity.EntitySpawnReason.NATURAL, pos, level.getRandom());
    }

    private static void positionIntruder(ServerLevel level, Site site) {
        var player = level.players().getFirst();
        var perch = site.center.above(8);
        level.setBlockAndUpdate(perch.below(), Blocks.BEDROCK.defaultBlockState());
        player.setDeltaMovement(0, 0, 0);
        player.teleportTo(perch.getX() + .5, perch.getY(), perch.getZ() + .5);
        player.setGameMode(GameType.SURVIVAL);
        TRACK.intruderYard = site;
    }

    /** Helicopters only crew up on a real alarm against a survival intruder; kill a seated pilot, then go quiet. */
    private static void pilotPhase(ClientGameTestContext context, TestServerContext server, Site site) {
        String tag = "pilot " + Outposts.variantName(site.variant);
        List<UUID> dead = new ArrayList<>();
        server.runOnServer(s -> {
            var level = s.overworld();
            positionIntruder(level, site);
            site.readyAt = 0;
            check(OutpostGuards.alert(level, site), tag + " alarm refused");
        });
        context.waitFor(mc -> TRACK.pilotsNow.getOrDefault(site, 0) > 0, 1200);
        context.waitTicks(100);
        int[] full = {0};
        String[] killedPad = {"none"};
        server.runOnServer(s -> full[0] = pilots(s.overworld(), site));
        server.runOnServer(s -> {
            var level = s.overworld();
            System.out.println("FINAL STAND " + tag + " before kill: " + heliState(level, site));
            killedPad[0] = killPilot(level, site, dead, tag);
            System.out.println("FINAL STAND " + tag + " killed pilot on pad " + killedPad[0] + ": " + heliState(level, site));
            check(!dead.isEmpty(), tag + " no pilot seated after the alarm");
            level.players().getFirst().setGameMode(GameType.CREATIVE);
        });
        // Real disengagement: clear the fight, wait until the quiet deadline stops moving, then pass it exactly.
        // The creative player is moved out of the intruder radius (still inside staffing range) so nothing re-raises the alarm.
        server.runOnServer(s -> {
            site.alertUntil = 0; site.attackedUntil = 0; site.readyAt = 0;
            var p = s.overworld().players().getFirst();
            p.teleportTo(site.center.getX() + .5, site.center.getY() + 2, site.center.getZ() + .5); // creative at the centre: simulated, not an intruder
        });
        long[] seen = {0};
        int[] stable = {0};
        String[] last = {""};
        // A returning ground vehicle holds the yard engaged for up to ~3040 ticks by design (OutpostResponse return window),
        // so wait up to 3600 ticks, and only count a sample as quiet once no response run is ACTIVE.
        for (int i = 0; i < 90 && stable[0] < 3; i++) {
            context.waitTicks(40);
            server.runOnServer(s -> {
                last[0] = timers(s.overworld(), site) + " vacancies=" + site.vacancies;
                System.out.println("FINAL STAND " + tag + " quiet sample " + (stable[0]) + " now=" + s.overworld().getGameTime() + " " + last[0]
                        + " players=" + s.overworld().players().size() + " responders=" + site.responders.size()
                        + " response=" + OutpostResponse.status(site) + " " + groundUnits(s.overworld(), site));
                if (site.replaceAfter == seen[0] && OutpostResponse.status(site).isEmpty()) stable[0]++;
                else { stable[0] = 0; seen[0] = site.replaceAfter; }
            });
        }
        check(stable[0] >= 3, tag + " the yard never went quiet (replaceAfter " + seen[0] + ") " + last[0]);
        int[] vacanciesBefore = new int[1];
        server.runOnServer(s -> vacanciesBefore[0] = site.vacancies.size());
        clockAt(context, server, site, () -> seen[0] - 1);
        server.runOnServer(s -> check(site.vacancies.size() >= Math.min(1, vacanciesBefore[0]) || vacanciesBefore[0] == 0,
                tag + " vacancy refilled before the deadline"));
        clockAt(context, server, site, () -> seen[0] + 5);
        // Replacement first, with no alarm (an alarm re-arms the quiet delay): a recruit must actually fill the vacancy.
        int[] homesBefore = new int[1];
        server.runOnServer(s -> {
            homesBefore[0] = site.homes.size();
            // The synthetic clock left nextStaffAttempt far ahead of real game time; real staffing could not run until it passed.
            site.nextStaffAttempt = 0;
        });
        int[] vac = {0};
        for (int i = 0; i < 40 && vacanciesBefore[0] > 0; i++) {
            context.waitTicks(40);
            server.runOnServer(s -> vac[0] = site.vacancies.size());
            if (vac[0] == 0) break;
        }
        server.runOnServer(s -> {
            System.out.println("FINAL STAND " + tag + " replacement: vacancies " + vacanciesBefore[0] + " -> " + site.vacancies.size()
                    + " homes " + homesBefore[0] + " -> " + site.homes.size() + " response=" + OutpostResponse.status(site));
            check(site.vacancies.isEmpty(), tag + " vacancy not filled by a recruit after the quiet delay " + site.vacancies);
        });
        // A filled vacancy is not yet a pilot in a seat: helicopters only crew up on a real alarm against a survival intruder.
        server.runOnServer(s -> {
            var level = s.overworld();
            positionIntruder(level, site);
            site.readyAt = 0;
            System.out.println("FINAL STAND " + tag + " before next alarm: " + timers(level, site) + " vacancies=" + site.vacancies);
            check(OutpostGuards.alert(level, site), tag + " second alarm refused");
            TRACK.secondAlarm = true;
        });
        try {
            context.waitFor(mc -> TRACK.pilotsNow.getOrDefault(site, 0) >= full[0], 1600);
        } catch (AssertionError timeout) {
            server.runOnServer(s -> System.out.println("FINAL STAND " + tag + " SEAT TIMEOUT full=" + full[0] + " killedPad=" + killedPad[0]
                    + " " + heliState(s.overworld(), site) + " " + timers(s.overworld(), site)));
            throw timeout;
        }
        server.runOnServer(s -> {
            var level = s.overworld();
            TRACK.secondAlarm = false;
            check(pilots(level, site) >= full[0], tag + " pilot seats not refilled: " + pilots(level, site) + " of " + full[0]
                    + " " + timers(level, site) + " vacancies=" + site.vacancies);
            check(living(level, site, true).stream().noneMatch(p -> dead.contains(p.getUUID())), tag + " dead pilot is back");
            check(site.vacancies.isEmpty(), tag + " vacancies left " + site.vacancies);
            level.players().getFirst().setGameMode(GameType.CREATIVE);
            System.out.println("FINAL STAND " + tag + " seated pilots after refill: " + pilots(level, site) + " (full " + full[0] + ")");
        });
    }

    /** Position, motion and route state of every ground unit and helicopter, to tell a slow return from a stuck one. */
    private static String groundUnits(ServerLevel level, Site site) {
        var sb = new StringBuilder();
        for (var entry : site.assets.entrySet()) {
            var e = level.getEntity(entry.getValue());
            if (e instanceof ttv.migami.jeg.vehicle.entity.base.VehicleEntity v) {
                String route = OutpostResponse.routeStatus(v);
                if (!"released".equals(route)) sb.append("{").append(entry.getKey()).append(" pos=").append(v.blockPosition().toShortString())
                        .append(" speed=").append(String.format("%.3f", v.getDeltaMovement().horizontalDistance()))
                        .append(" riders=").append(v.getPassengers().size()).append(" route=").append(route).append("} ");
            }
        }
        return sb.toString();
    }

    private static ServerLevel level0(net.minecraft.server.MinecraftServer s) { return s.overworld(); }

    private static String heliState(ServerLevel level, Site site) {
        var sb = new StringBuilder();
        for (var key : new String[]{"helipad_west", "helipad_east"}) {
            var id = site.assets.get(key);
            var e = id == null ? null : level.getEntity(id);
            sb.append("[").append(key).append(" id=").append(id).append(" entity=").append(e == null ? "none"
                    : "alive=" + e.isAlive() + " pos=" + e.blockPosition().toShortString() + " onGround=" + e.onGround()
                    + " riders=" + e.getPassengers().size()).append(" lost=").append(id != null && site.lostAssets.containsKey(id))
                    .append(" center=").append(site.center.toShortString()).append("] ");
        }
        return sb.append("response=").append(OutpostResponse.status(site)).toString();
    }

    private static String killPilot(ServerLevel level, Site site, List<UUID> dead, String where) {
        for (var key : new String[]{"helipad_west", "helipad_east"}) {
            var id = site.assets.get(key);
            if (id != null && level.getEntity(id) != null) {
                for (var rider : level.getEntity(id).getPassengers()) {
                    if (rider instanceof Pillager pilot && pilot.isAlive()) {
                        dead.add(pilot.getUUID());
                        pilot.kill(level); // seated pilots are shielded from generic damage by the vehicle passenger handler
                        check(!pilot.isAlive(), where + " pilot death not confirmed");
                        return key;
                    }
                }
            }
        }
        return "none";
    }

    private static int pilots(ServerLevel level, Site site) {
        int count = 0;
        for (var key : new String[]{"helipad_west", "helipad_east"}) {
            var id = site.assets.get(key);
            if (id != null && level.getEntity(id) != null) {
                for (var rider : level.getEntity(id).getPassengers()) if (rider instanceof Pillager p && p.isAlive()) count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------- final stand

    private static String actor(ServerLevel level, Entity entity) {
        if (entity == null) return "-";
        var owner = OutpostSites.get(level).guards.get(entity.getUUID());
        return entity + " uuid=" + entity.getUUID() + " yard=" + (owner == null ? "-" : owner.variant)
                + " wave=" + entity.entityTags().contains(OutpostFinalStand.MARK);
    }

    private static void finalStand(ClientGameTestContext context, TestServerContext server, Site site, boolean unused) {
        boolean airfield = site.variant == Outposts.AIRFIELD;
        String tag = "final stand " + Outposts.variantName(site.variant);
        int max = airfield ? AIRFIELD_MAX : GROUND_MAX;
        int[] roster = new int[1];
        java.util.Map<String, UUID> assets = new java.util.HashMap<>();
        int[] homes = new int[1];
        server.runOnServer(s -> {
            var level = s.overworld();
            near(level, site, true);
            var repair = OutpostRepair.get(level);
            check(!repair.defeated(site), tag + " already defeated");
            snapshotOtherYards(level, site);
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), "time set midnight");
            var probe = site.at(airfield ? 63 : 47, 1, 47);
            level.setBlock(probe, Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
            level.setBlock(probe.above(), Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
            level.setBlock(probe.below(), Blocks.STONE.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
            System.out.println("FINAL STAND natural probe " + tag + " before: " + describe(level, site, probe));
            check(!OutpostSpawning.suppressed(level, probe) && site.bounds().contains(probe.getCenter()),
                    tag + " operational yard suppresses natural pillagers at " + describe(level, site, probe));
            if (!airfield) {
                for (var id : List.copyOf(site.homes.keySet())) {
                    if (level.getEntity(id) instanceof Pillager guard && guard.isAlive()) {
                        guard.stopRiding();
                        guard.kill(level);
                        check(!guard.isAlive(), tag + " could not clear " + id);
                    }
                }
                check(living(level, site, true).isEmpty(), tag + " defenders survived pre-defeat clearance");
            }
            roster[0] = living(level, site, true).size();
            System.out.println("FINAL STAND " + tag + " live roster=" + roster[0] + " homes=" + site.homes.size()
                    + " other-yard guards=" + TRACK.otherYards.get(site).size());
            assets.putAll(site.assets);
            homes[0] = site.homes.size();
            TRACK.baseline.put(site, ids(around(level, site, 96)));
            TRACK.everSeen.remove(site);
            TRACK.peakWave.put(site, 0);
            TRACK.firstNewSpawn.remove(site);
            TRACK.lastNewSpawn.remove(site);
            positionIntruder(level, site);
            TRACK.observing = site;
            TRACK.observed.clear();
            TRACK.started = level.getGameTime();
            // Destroy the real command floor, even though the yard was already cleared and damaged before.
            for (int x = 22; x <= 26; x++) for (int z = 5; z <= 9; z++) level.removeBlock(site.at(x, 10, z), false);
            level.setBlockAndUpdate(site.at(24, 10, 8), Blocks.AIR.defaultBlockState());
            repair.service(level, site, level.getGameTime());
            check(repair.defeated(site), tag + " floor destroyed but yard not defeated");
            System.out.println("FINAL STAND natural probe " + tag + " defeated: " + describe(level, site, probe));
            check(OutpostSpawning.suppressed(level, probe) && !natural(level, probe),
                    tag + " defeated yard still allows natural pillagers at " + describe(level, site, probe));
        });
        context.waitTicks(WAVE_WINDOW);
        server.runOnServer(s -> {
            var level = s.overworld();
            var attackers = around(level, site, 96).stream()
                    .filter(p -> !TRACK.baseline.get(site).contains(p.getUUID())).toList();
            System.out.println("WAVE window yard=" + site.variant + " t=" + (level.getGameTime() - TRACK.started)
                    + " local=" + attackers.size() + " total=" + TRACK.everSeen.get(site).size());
            check(attackers.size() >= Math.ceil(max * WAVE_MIN) && TRACK.everSeen.get(site).size() <= max,
                    tag + " strength outside budget at wave completion " + attackers.size());
            check(attackers.stream().allMatch(p -> !p.getMainHandItem().isEmpty()
                    && p.entityTags().contains(OutpostFinalStand.MARK) && p.entityTags().contains(OutpostGuards.MARK)),
                    tag + " unarmed or unmarked at wave completion");
        });
        context.waitTicks(BURST_TICKS - WAVE_WINDOW);
        int[] wave = new int[1];
        server.runOnServer(s -> {
            var level = s.overworld();
            var player = level.players().getFirst();
            wave[0] = TRACK.peakWave.getOrDefault(site, 0);
            TRACK.observing = null;
            TRACK.observed.forEach((id,p) -> System.out.println("WAVE final t=" + (level.getGameTime() - TRACK.started)
                    + " id=" + id + " pos=" + p.position() + " hp=" + p.getHealth() + " removal=" + p.getRemovalReason()
                    + " ride=" + p.getVehicle() + " main=" + p.getMainHandItem()));
            TRACK.observed.clear();
            int lo = (int) Math.ceil(max * WAVE_MIN);
            check(wave[0] >= lo && wave[0] <= max + roster[0],
                    tag + " wave size " + wave[0] + " outside " + lo + ".." + (max + roster[0]) + " (extras plus roster)");
            var fresh = around(level, site, 96).stream()
                    .filter(p -> !TRACK.baseline.get(site).contains(p.getUUID())).toList();
            check(fresh.size() >= lo, tag + " living attackers " + fresh.size() + " < " + lo);
            check(fresh.stream().allMatch(p -> !p.getMainHandItem().isEmpty()), tag + " unarmed attacker");
            check(!airfield || boarded.contains(site), tag + " no fresh airfield rider");
            check(targeting.contains(site),
                    tag + " attackers are not engaging the player");
            check(TRACK.lastNewSpawn.get(site) - TRACK.firstNewSpawn.get(site) <= BURST_TICKS,
                    tag + " not a short burst " + (TRACK.lastNewSpawn.get(site) - TRACK.firstNewSpawn.get(site)));
            check(site.assets.equals(assets) && site.homes.size() <= homes[0] + max, tag + " fleet changed or roster grew beyond the wave");
            check(fresh.stream().allMatch(p -> p.entityTags().contains(OutpostFinalStand.MARK)
                    && p.entityTags().contains(OutpostGuards.MARK)), tag + " wave members lack the final-stand and guard tags");
            if (airfield) {
                int crewed = 0;
                for (var id : site.assets.values()) {
                    var entity = level.getEntity(id);
                    if (entity != null) for (var rider : entity.getPassengers()) if (fresh.contains(rider)) crewed++;
                }
                System.out.println("FINAL STAND airfield attackers crewing available vehicles: " + crewed);
            }
            System.out.println("FINAL STAND " + site.variant + " wave " + wave[0] + " living " + fresh.size());
            player.setGameMode(GameType.CREATIVE);
        });
        // Restore the exhausted job through its save codec before advancing service.
        server.runOnServer(s -> {
            var level = s.overworld();
            var track = TRACK.everSeen.get(site).size();
            level.players().getFirst().setGameMode(GameType.CREATIVE);
            // A returning pilot can be above the search box at cleanup. Follow the actual wave UUIDs.
            check(track <= max, tag + " exceeded the total wave budget " + track);
            for (var id : TRACK.everSeen.get(site)) {
                if (!(level.getEntity(id) instanceof Pillager p) || !p.isAlive()) continue;
                check(p.entityTags().contains(OutpostFinalStand.MARK), tag + " unexpected non-wave arrival " + id);
                p.stopRiding();
                p.kill(level);
                check(!p.isAlive(), tag + " wave cleanup failed " + id);
            }
            // Test-only removal: seated guards are shielded from generic damage, so stand them up and kill directly.
            for (var guard : living(level, site, true)) { guard.stopRiding(); guard.kill(level); }
            var survivors = living(level, site, true);
            check(survivors.isEmpty(), tag + " cleanup left " + survivors.size() + " guards: "
                    + survivors.stream().map(g -> g.getUUID() + " riding=" + (g.getVehicle() != null) + " removed=" + g.isRemoved()).toList());
            TRACK.peakWave.put(site, 0);
            TRACK.baseline.put(site, ids(around(level, site, 96)));
            System.out.println("FINAL STAND cleanup yard=" + site.variant + " tick=" + level.getGameTime()
                    + " previous=" + TRACK.everSeen.get(site) + " baseline=" + TRACK.baseline.get(site));
            TRACK.everSeen.put(site, new HashSet<>());
            check(track >= (int) Math.ceil(max * WAVE_MIN), tag + " tracker");
            var jobs = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs;
            var ops = net.minecraft.nbt.NbtOps.INSTANCE;
            var codec = OutpostRepairData.Job.CODEC;
            var saved = codec.encodeStart(ops, jobs.get(site.origin)).getOrThrow();
            var restored = codec.parse(ops, saved).getOrThrow();
            check(restored.lost && restored.waveRemaining == 0, tag + " wave still pending on reload");
            jobs.put(site.origin, restored);
        });
        sprint(context, server, site, QUIET * 2 + 200);
        server.runOnServer(s -> {
            var level = s.overworld();
            for (int i = 0; i < 5; i++) OutpostRepair.get(level).service(level, site, level.getGameTime() + i);
            check(OutpostRepair.get(level).defeated(site), tag + " defeat lost");
            var leftovers = new StringBuilder();
            for (var g : living(level, site, true)) leftovers.append(" | ").append(g.getUUID()).append(" tags=").append(g.entityTags())
                    .append(" riding=").append(g.getVehicle() != null).append(" home=").append(site.homes.containsKey(g.getUUID()))
                    .append(" age=").append(g.tickCount).append(" pos=").append(g.blockPosition().toShortString())
                    .append(" baseline=").append(TRACK.baseline.get(site).contains(g.getUUID()));
            for (var id : TRACK.everSeen.get(site)) {
                var e = level.getEntity(id);
                leftovers.append(" | NEW ").append(id).append(e == null ? " gone" : " type=" + e.getType() + " alive=" + e.isAlive()
                        + " tags=" + e.entityTags() + " pos=" + e.blockPosition().toShortString() + " age=" + e.tickCount
                        + " riding=" + (e.getVehicle() != null)
                        + (e.getVehicle() == null ? "" : " vehicle=" + e.getVehicle().getType() + "/" + e.getVehicle().getUUID()
                        + " assetKey=" + site.assets.entrySet().stream().filter(a -> a.getValue().equals(e.getVehicle().getUUID()))
                        .map(java.util.Map.Entry::getKey).findFirst().orElse("none")
                        + " lostVehicle=" + site.lostAssets.containsKey(e.getVehicle().getUUID()))
                        + " home=" + site.homes.containsKey(id) + " responder=" + site.responders.contains(id)
                        + " inGuards=" + OutpostSites.get(level).guards.containsKey(id)
                        + " nowTick=" + level.getGameTime() + " lostAssets=" + site.lostAssets.size()
                        + " vacancies=" + site.vacancies.size() + " response=" + OutpostResponse.status(site));
            }
            check(TRACK.everSeen.get(site).isEmpty() && living(level, site, true).isEmpty(),
                    tag + " replayed or restocked after defeat: " + TRACK.everSeen.get(site).size() + " new, "
                            + living(level, site, true).size() + " guards" + leftovers);
            check(site.assets.equals(assets) && site.lostAssets.isEmpty(), tag + " vehicles respawned after defeat");
            var json = Site.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, site).getOrThrow();
            check(Site.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, json).getOrThrow().homes.size()
                    <= homes[0] + max, tag + " roster persisted larger than normal plus wave");
        });
        // Rebuild reactivates the yard for a new cycle: staffing resumes and it can be defeated again.
        server.runOnServer(s -> {
            var level = s.overworld();
            var player = level.players().getFirst();
            player.teleportTo(site.center.getX() + .5, site.center.getY() + 2, site.center.getZ() + .5);
            player.setGameMode(GameType.CREATIVE);
            // Rebuild selects by command source position. The server spawn need not be near the player.
            var source = s.createCommandSourceStack().withEntity(player).withPosition(site.center.getCenter());
            var fallback = net.minecraft.core.BlockPos.containing(s.createCommandSourceStack().getPosition());
            System.out.println("FINAL STAND " + tag + " origin=" + site.origin + " defaultSource=" + fallback
                    + " defaultCandidates=" + OutpostSites.get(level).all.values().stream()
                    .filter(y -> y.variant != 0 && y.near(fallback)).map(y -> y.origin).toList());
            try {
                int changed = source.dispatcher().execute("jeg outpost rebuild", source);
                var repair = OutpostRepair.get(level);
                int strength = OutpostRepair.strength(level, site);
                System.out.println("FINAL STAND " + tag + " rebuild source=" + source.getPosition()
                        + " changed=" + changed + " strength=" + strength + " lost=" + repair.defeated(site));
                check(changed == 1 && !repair.defeated(site) && strength > 0, tag + " command failed to revive this yard");
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                throw new AssertionError(tag + " rebuild command rejected", e);
            }
        });
        context.waitTicks(40);
        server.runOnServer(s -> {
            var level = s.overworld();
            check(!OutpostRepair.get(level).defeated(site) && OutpostRepair.strength(level, site) > 0,
                    tag + " lost again 40 ticks after rebuild, strength=" + OutpostRepair.strength(level, site));
            var rebuiltProbe = site.at(airfield ? 63 : 47, 1, 47);
            System.out.println("FINAL STAND natural probe " + tag + " rebuilt: " + describe(level, site, rebuiltProbe));
            check(!OutpostSpawning.suppressed(level, rebuiltProbe), tag + " rebuilt yard still suppresses natural pillagers at "
                    + describe(level, site, rebuiltProbe));
            snapshotOtherYards(level, site);
            TRACK.baseline.put(site, ids(around(level, site, 96)));
            TRACK.everSeen.put(site, new HashSet<>());
            TRACK.peakWave.put(site, 0);
            TRACK.firstNewSpawn.remove(site);
            TRACK.lastNewSpawn.remove(site);
            // The wave needs an eligible survival player nearby (as in the first defeat).
            positionIntruder(level, site);
            for (int x = 22; x <= 26; x++) for (int z = 5; z <= 9; z++) level.removeBlock(site.at(x, 10, z), false);
            OutpostRepair.get(level).service(level, site, level.getGameTime());
            check(OutpostRepair.get(level).defeated(site), tag + " second defeat not recorded");
        });
        context.waitTicks(BURST_TICKS);
        server.runOnServer(s -> {
            int second = TRACK.peakWave.getOrDefault(site, 0);
            level0(s).players().getFirst().setGameMode(GameType.CREATIVE);
            check(second >= (int) Math.ceil(max * WAVE_MIN), tag + " a new cycle did not launch its own wave: " + second);
            check(TRACK.everSeen.get(site).size() <= max, tag + " rebuilt wave exceeded budget");
            System.out.println("FINAL STAND " + tag + " rebuilt wave=" + second);
        });
        System.out.println("FINAL STAND " + tag + " PASS first wave " + wave[0]);
    }

    // ---------------------------------------------------------------- controls

    private static void controls(ClientGameTestContext context, TestServerContext server, Site peaceful, Site noSpawns) {
        for (int control = 0; control < 2; control++) {
            Site site = control == 0 ? peaceful : noSpawns;
            String tag = "control " + (control == 0 ? "peaceful" : "spawn_mobs off");
            if (control == 0) server.runCommand("difficulty peaceful");
            else {
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("difficulty normal");
            }
            server.runOnServer(s -> {
                var level = s.overworld();
                boolean peacefulMode = level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL;
                boolean spawning = level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS);
                check(peacefulMode == (site == peaceful) && spawning == (site == peaceful), tag + " incorrect controls");
                positionIntruder(level, site);
                check(OutpostFinalStand.inRange(site, level.players().getFirst()), tag + " no eligible intruder");
                snapshotOtherYards(level, site);
                TRACK.baseline.put(site, ids(around(level, site, 96)));
                TRACK.everSeen.put(site, new HashSet<>());
                for (int x = 22; x <= 26; x++) for (int z = 5; z <= 9; z++) level.removeBlock(site.at(x, 10, z), false);
                OutpostRepair.get(level).service(level, site, level.getGameTime());
                check(OutpostRepair.get(level).defeated(site), tag + " defeat not recorded");
                check(level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs.get(site.origin).waveRemaining == 0,
                        tag + " scheduled a wave");
                System.out.println("FINAL STAND " + tag + " difficulty=" + level.getDifficulty() + " spawn_mobs=" + spawning);
            });
            sprint(context, server, site, 600);
            server.runOnServer(s -> check(TRACK.everSeen.get(site).isEmpty(), tag + " launched a wave: "
                    + TRACK.everSeen.get(site).size()));
        }
        // Old defeats: back to normal rules, the earlier losses stay defeated and no retroactive wave appears.
        server.runCommand("difficulty normal");
        server.runCommand("gamerule spawn_mobs true");
        sprint(context, server, null, QUIET + 600);
        server.runOnServer(s -> {
            var level = s.overworld();
            for (var site : new Site[]{peaceful, noSpawns}) {
                check(OutpostRepair.get(level).defeated(site), "old defeat forgotten at " + site.variant);
                check(TRACK.everSeen.get(site).isEmpty(), "retroactive wave at old defeat " + site.variant);
            }
            // Vanilla control: a plain unregistered stretch of the world never gains guards or a wave.
            var player = level.players().getFirst();
            int stray = (int) level.getEntitiesOfClass(Pillager.class, player.getBoundingBox().inflate(48, 48, 48),
                    p -> p.entityTags().contains(OutpostGuards.MARK) && OutpostSites.get(level).all.values().stream()
                            .noneMatch(site -> site.bounds().inflate(96).contains(p.position()))).size();
            check(stray == 0, "vanilla surroundings gained " + stray + " JEG guards");
            player.setGameMode(GameType.CREATIVE);
            TRACK.armed = false;
        });
    }

    // ----------------------------------------------------------------- helpers

    private static void near(ServerLevel level, Site site, boolean creative) {
        var player = level.players().getFirst();
        player.teleportTo(site.center.getX() + .5, site.center.getY() + 20, site.center.getZ() + .5);
        if (creative) player.setGameMode(GameType.CREATIVE);
    }

    // Guards can fall from the stacked airfield into another fixture. Keep unregistered arrivals visible.
    private static void snapshotOtherYards(ServerLevel level, Site site) {
        var known = new HashSet<UUID>();
        OutpostSites.get(level).guards.forEach((id, owner) -> {
            if (owner != site && owner.homes.containsKey(id) && level.getEntity(id) instanceof Pillager p && p.isAlive())
                known.add(id);
        });
        TRACK.otherYards.put(site, known);
    }

    private static boolean belongsToOtherYard(Site site, Pillager guard) {
        UUID id = guard.getUUID();
        return TRACK.otherYards.getOrDefault(site, Set.of()).contains(id)
                && !site.homes.containsKey(id) && !site.responders.contains(id);
    }

    private static List<Pillager> around(ServerLevel level, Site site, int margin) {
        return level.getEntitiesOfClass(Pillager.class, site.bounds().inflate(margin, 12, margin),
                p -> p.isAlive() && !belongsToOtherYard(site, p));
    }

    /** Living, tagged guards and crews of the yard, including those riding its vehicles. */
    private static List<Pillager> living(ServerLevel level, Site site, boolean tagged) {
        return level.getEntitiesOfClass(Pillager.class, site.bounds().inflate(8, 8, 8),
                p -> p.isAlive() && !belongsToOtherYard(site, p) && !p.entityTags().contains(OutpostFinalStand.MARK)
                        && (!tagged || p.entityTags().contains(OutpostGuards.MARK)));
    }

    private static Set<UUID> ids(List<Pillager> list) {
        var set = new HashSet<UUID>();
        for (var p : list) set.add(p.getUUID());
        return set;
    }

    /**
     * Runs the real services ONCE at an exact absolute game time for one yard (all yards when {@code only} is null),
     * logging the timers immediately before and after, then waits real ticks for spawns to land. Nothing is persisted.
     */
    private static void clockAt(ClientGameTestContext context, TestServerContext server, Site only,
                                java.util.function.Supplier<Long> now) {
        server.runOnServer(s -> {
            var level = s.overworld();
            long at = now.get();
            for (var site : List.copyOf(OutpostSites.get(level).loaded)) {
                if (site.variant == 0 || only != null && site != only) continue;
                String before = timers(level, site);
                OutpostRepair.get(level).service(level, site, at);
                System.out.println("FINAL STAND clock yard " + site.variant + " at " + at + " (real " + level.getGameTime()
                        + ")\n    before " + before + "\n    after  " + timers(level, site));
            }
        });
        context.waitTicks(80);
        if (only != null) server.runOnServer(s -> System.out.println("FINAL STAND clock yard " + only.variant
                + " after 80 real ticks " + timers(s.overworld(), only)));
    }

    private static String timers(ServerLevel level, Site site) {
        return "replaceAfter=" + site.replaceAfter + " nextStaff=" + site.nextStaffAttempt + " nextReplace="
                + site.nextReplacementAttempt + " vacancies=" + site.vacancies.size() + " recruitAttempts="
                + site.recruitAttempts + " alertUntil=" + site.alertUntil + " attackedUntil=" + site.attackedUntil
                + " guards=" + living(level, site, true).size() + " staffed=" + site.staffed;
    }

    /** Same, relative to the current game time: "now + ticks" for scenarios with no renewed activity. */
    private static void sprint(ClientGameTestContext context, TestServerContext server, Site only, int ticks) {
        System.out.println("FINAL STAND progress: clock +" + ticks + " ticks");
        long[] base = new long[1];
        server.runOnServer(s -> base[0] = s.overworld().getGameTime());
        clockAt(context, server, only, () -> base[0] + ticks);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
