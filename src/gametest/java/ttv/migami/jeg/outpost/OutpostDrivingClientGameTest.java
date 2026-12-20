package ttv.migami.jeg.outpost;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

/** A fresh dedicated world. No summoned drivers, vehicle position writes or synthetic driving inputs. */
public final class OutpostDrivingClientGameTest implements FabricClientGameTest {
    private static final BlockPos CENTER = new BlockPos(-1272, 86, -440);
    private static final String WEST = "pickup_west", EAST = "pickup_east", PAD = "yx100";
    private static Probe activeProbe;
    private static Exemption exemption;

    @Override
    public void runTest(ClientGameTestContext context) {
        // Observe the last step after entity movement but before OutpostDrivers can seat the guard.
        var beforeDispatch = Identifier.fromNamespaceAndPath("jeg", "test_before_dispatch");
        ServerTickEvents.END_LEVEL_TICK.addPhaseOrdering(beforeDispatch, Event.DEFAULT_PHASE);
        ServerTickEvents.END_LEVEL_TICK.register(beforeDispatch, level -> {
            var probe = activeProbe;
            if (probe == null || probe.driver.level() != level) return;
            if (!OutpostDrivers.assigned(site(level), probe.driver)) {
                probe.clearObstacle();
                activeProbe = null;
                return;
            }
            if (!probe.driver.isPassenger()) {
                probe.walked = Math.max(probe.walked, probe.driver.position().distanceTo(probe.walk));
            } else if (probe.crossing != Crossing.NONE && probe.failure == null) {
                try {
                    probe.observeCrossing(level);
                } catch (AssertionError error) {
                    probe.clearObstacle();
                    probe.failure = error;
                }
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (exemption != null) exemption.sample(server.overworld());
        });
        var props = new Properties();
        props.setProperty("server-ip", "127.0.0.1");
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            props.setProperty("server-port", Integer.toString(socket.getLocalPort()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        props.setProperty("level-name", "driving-" + UUID.randomUUID());
        props.setProperty("level-seed", "481924");
        props.setProperty("level-type", "minecraft:normal");
        props.setProperty("view-distance", "5");
        props.setProperty("simulation-distance", "5");
        props.setProperty("difficulty", "normal");
        try (var server = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> ui.setSeed("481924")).createServer(props);
             var world = server.connect()) {
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("weather clear");
            visit(context, server);
            var ids = server.computeOnServer(s -> {
                var level = s.overworld();
                Site site = site(level);
                check(OutpostRegion.of(level.getBiome(site.center)) == OutpostRegion.SNOW, "Not a snow site");
                check(site.homes.values().stream().anyMatch(p -> level.getBlockState(p).is(Blocks.SNOW)), "Missing snow");
                check(site.homes.size() == 8 && site.assets.size() == 4, "Incomplete roster");
                return Map.copyOf(site.assets);
            });
            if (Boolean.getBoolean("jeg.test.remainingFleets")) {
                remainingFleets(context, server);
                return;
            }
            try {
                if (Boolean.getBoolean("jeg.test.outpostInteractions")) {
                    interactions(context, server);
                    return;
                }
                snowSequence(context, server, ids);
            } catch (AssertionError | RuntimeException failure) {
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).loaded.stream().filter(v -> v.center.equals(CENTER)).findFirst();
                    LoggerFactory.getLogger("jeg-gametest").error("Snow regression failed tick={} guards={} drivers={}",
                            level.getGameTime(), site.map(v -> OutpostGuards.status(level, v)).orElse("unloaded"),
                            site.map(OutpostDrivers::status).orElse("unloaded"), failure);
                });
                throw failure;
            }
        } finally {
            exemption = null;
            activeProbe = null;
        }
    }

    private static void moveToBell(ServerLevel level) {
        var feet = site(level).at(21, 1, 46);
        level.players().getFirst().teleportTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
    }

    private static final String NEXT_ACTION = "JegCampNextAction";

    private static void interactions(ClientGameTestContext context, TestServerContext server) {
        server.runCommand("gamerule spawn_mobs false");
        var pickup = server.computeOnServer(s -> {
            var level = s.overworld();
            var visitor = ModEntities.PICKUP.get().create(level, EntitySpawnReason.COMMAND);
            check(visitor != null, "Missing visitor pickup");
            visitor.snapTo(site(level).at(22, 1, 34), site(level).rotation.ordinal() * 90F, 0);
            visitor.refreshDimensions();
            check(level.noCollision(visitor, visitor.getBoundingBox()) && level.addFreshEntity(visitor),
                    "Visitor pickup road occupied");
            return visitor;
        });
        context.waitTicks(10);
        record Arrival(long tick, float riderHealth) {}
        var arrival = server.computeOnServer(s -> {
            var level = s.overworld();
            var player = level.players().getFirst();
            check(pickup.onGround() && pickup.isAlive(), "Visitor pickup not settled");
            var site = site(level);
            long now = level.getGameTime();
            check(site.readyAt <= now && site.alertUntil <= now && OutpostDrivers.status(site).isEmpty()
                    && nextAction(level) == 0, "Camp not idle before arrival");
            player.setGameMode(GameType.SURVIVAL);
            check(player.startRiding(pickup) && pickup.getControllingPassenger() == player, "Visitor failed to board");
            LoggerFactory.getLogger("jeg-gametest").info("Survival arrival without bell tick={} readyAt={} pickup={} rider={}",
                    now, site.readyAt, pickup.vehicleHealth(), player.getHealth());
            return new Arrival(now, player.getHealth());
        });
        await(context, server, level -> !OutpostDrivers.status(site(level)).isEmpty(),
                "No automatic driver after Survival pickup arrival", 10);
        var trip = server.computeOnServer(s -> {
            var level = s.overworld();
            var player = level.players().getFirst();
            var site = site(level);
            long now = level.getGameTime();
            check(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && player.getVehicle() == pickup
                    && player.getHealth() == arrival.riderHealth() && site.alertUntil > now
                    && site.readyAt > site.alertUntil && nextAction(level) > now,
                    "Automatic dispatch missing occupied Survival contact or alarm");
            var probe = new Probe(level, WEST);
            LoggerFactory.getLogger("jeg-gametest").info("Automatic driver without bell tick={} elapsed={} driver={} alertUntil={} readyAt={} pickup={} rider={}",
                    now, now - arrival.tick(), probe.driver.getUUID(), site.alertUntil, site.readyAt, pickup.vehicleHealth(), player.getHealth());
            for (var id : site(level).homes.keySet()) {
                if (level.getEntity(id) instanceof Pillager guard && guard != probe.driver) guard.setNoAi(true);
            }
            vehicle(level, "sentry").getPersistentData().putLong(NEXT_ACTION, probe.alertUntil);
            return new Interaction(probe, pickup, player.getHealth());
        });
        boolean swing = false;
        boolean parked = false;
        for (int i = 0; i < 320 && !parked; i++) {
            context.waitTicks(2);
            swing |= context.computeOnClient(mc -> mc.level != null
                    && mc.level.getEntity(trip.driverId) instanceof Pillager guard && guard.swinging
                    && guard.getVehicle() != null && guard.getVehicle().getId() == trip.vehicleId);
            parked = server.computeOnServer(s -> trip.sample(s.overworld()));
        }
        check(parked && swing && trip.affected, "Mounted interaction parked=" + parked
                + " clientSwing=" + swing + " healthChange=" + trip.affected);
        server.runOnServer(s -> {
            var level = s.overworld();
            trip.probe.driver.setNoAi(true);
            level.players().getFirst().setGameMode(GameType.CREATIVE);
            vehicle(level, "sentry").getPersistentData().putLong(NEXT_ACTION, 0L);
            exemption = new Exemption(pickup, GameType.CREATIVE);
        });
        context.waitTicks(45);
        server.runOnServer(s -> {
            var level = s.overworld();
            var player = level.players().getFirst();
            exemption.finish(level);
            player.stopRiding();
            player.setGameMode(GameType.SPECTATOR);
            exemption = new Exemption(pickup, GameType.SPECTATOR);
        });
        context.waitTicks(45);
        var health = server.computeOnServer(s -> {
            var level = s.overworld();
            exemption.finish(level);
            exemption = null;
            var player = level.players().getFirst();
            player.setGameMode(GameType.SURVIVAL);
            check(player.startRiding(pickup), "Visitor did not reboard");
            return pickup.vehicleHealth();
        });
        await(context, server, level -> {
            var player = level.players().getFirst();
            check(!player.isCreative() && !player.isSpectator() && player.getVehicle() == pickup
                    && player.getHealth() == trip.riderHealth, "Sentry affected rider");
            check(OutpostDrivers.status(site(level)).isEmpty(), "Unexpected second drive");
            if (pickup.vehicleHealth() >= health) return false;
            check(nextAction(level) > level.getGameTime(), "Missing sentry action");
            LoggerFactory.getLogger("jeg-gametest").info("Sentry pickup health {} -> {} rider={} tick={}",
                    health, pickup.vehicleHealth(), player.getHealth(), level.getGameTime());
            return true;
        }, "No sentry health change on occupied pickup");
        server.runCommand("effect give @a minecraft:resistance 10 4 true");
        var emptyHealth = server.computeOnServer(s -> {
            var level = s.overworld();
            var player = level.players().getFirst();
            player.stopRiding();
            var road = site(level).at(29, 1, 32);
            player.teleportTo(road.getX() + 0.5, road.getY(), road.getZ() + 0.5);
            return pickup.vehicleHealth();
        });
        context.waitTicks(45);
        server.runOnServer(s -> {
            var level = s.overworld();
            check(nextAction(level) > level.getGameTime() && !pickup.isVehicle()
                    && pickup.vehicleHealth() == emptyHealth, "Empty pickup changed or no on-foot control");
            LoggerFactory.getLogger("jeg-gametest").info("On foot empty pickup={} tick={} nextAction={}",
                    emptyHealth, level.getGameTime(), nextAction(level));
        });
        LoggerFactory.getLogger("jeg-gametest").info("Outpost interactions passed mounted swing, parking, sentry and exemptions");
    }

    private static long nextAction(ServerLevel level) {
        return vehicle(level, "sentry").getPersistentData().getLongOr(NEXT_ACTION, 0L);
    }

    // Passive repair can raise HP during either window. Reject every downward step.
    private static final class Exemption {
        final VehicleEntity pickup;
        final GameType mode;
        final float initial;
        float previous;
        int ticks;
        String failure;

        Exemption(VehicleEntity pickup, GameType mode) {
            this.pickup = pickup;
            this.mode = mode;
            initial = previous = pickup.vehicleHealth();
        }

        void sample(ServerLevel level) {
            if (failure != null) return;
            var player = level.players().getFirst();
            boolean occupancy = mode == GameType.CREATIVE ? player.getVehicle() == pickup : !pickup.isVehicle();
            float hp = pickup.vehicleHealth();
            if (player.gameMode.getGameModeForPlayer() != mode || !occupancy || hp < previous || nextAction(level) != 0) {
                failure = "Exemption tick=" + level.getGameTime() + " mode=" + player.gameMode.getGameModeForPlayer()
                        + " passengers=" + pickup.getPassengers() + " HP=" + previous + " -> " + hp
                        + " nextAction=" + nextAction(level);
            }
            previous = hp;
            ticks++;
        }

        void finish(ServerLevel level) {
            LoggerFactory.getLogger("jeg-gametest").info("Exemption mode={} passengers={} HP={} -> {} nextAction={} ticks={}",
                    level.players().getFirst().gameMode.getGameModeForPlayer(), pickup.getPassengers().size(),
                    initial, pickup.vehicleHealth(), nextAction(level), ticks);
            check(ticks > 0, "No exemption samples");
            sample(level);
            if (failure != null) throw new AssertionError(failure);
        }
    }

    private static final class Interaction {
        final Probe probe;
        final VehicleEntity pickup;
        final int driverId, vehicleId;
        final float riderHealth, initialHealth;
        boolean affected;

        Interaction(Probe probe, VehicleEntity pickup, float riderHealth) {
            this.probe = probe;
            this.pickup = pickup;
            this.riderHealth = riderHealth;
            initialHealth = pickup.vehicleHealth();
            driverId = probe.driver.getId();
            vehicleId = probe.vehicle.getId();
        }

        boolean sample(ServerLevel level) {
            var player = level.players().getFirst();
            check(nextAction(level) == probe.alertUntil && level.getGameTime() < probe.alertUntil, "Sentry not isolated");
            check(!player.isCreative() && !player.isSpectator() && player.getVehicle() == pickup
                    && player.getHealth() == riderHealth, "Mounted interaction affected rider");
            if (!affected && pickup.vehicleHealth() < initialHealth) {
                check(probe.driver.getVehicle() == probe.vehicle && OutpostDrivers.assigned(site(level), probe.driver),
                        "Pickup health changed outside mounted run");
                affected = true;
                LoggerFactory.getLogger("jeg-gametest").info("Mounted guard {} pickup health {} -> {} rider={} tick={}",
                        driverId, initialHealth, pickup.vehicleHealth(), riderHealth, level.getGameTime());
            }
            return probe.sample(level, false);
        }
    }

    private static void snowSequence(ClientGameTestContext context, TestServerContext server, Map<String, UUID> ids) {
        server.runOnServer(s -> {
            var level = s.overworld();
            var west = vehicle(level, WEST);
            var east = vehicle(level, EAST);
            LoggerFactory.getLogger("jeg-gametest").info("Snow fleet tick={} west={} {} east={} {} pad={}",
                    level.getGameTime(), west.getType(), west.paint(), east.getType(), east.paint(), vehicle(level, PAD).getType());
            check(west.getType() == ModEntities.PICKUP_HMG.get() && east.getType() == ModEntities.PICKUP_TOW.get()
                    && west.paint() != null && east.paint() != null && west.paint() != east.paint()
                    && vehicle(level, PAD).getType() == ModEntities.YX100.get(), "Unexpected snow fleet or paint");
            moveToBell(level);
        });
        var westTrip = roundTrip(context, server, WEST);
        check(returnHome(context, server, westTrip), "Guards away after WEST");
        var eastTrip = roundTrip(context, server, EAST);
        check(returnHome(context, server, eastTrip), "Guards away after EAST");
        var padTrip = roundTrip(context, server, PAD);
        check(returnHome(context, server, padTrip), "Guards away after PAD");
        server.runOnServer(s -> {
            var level = s.overworld();
            LoggerFactory.getLogger("jeg-gametest").info("Snow three bells passed tick={} assets={}", level.getGameTime(), ids);
            blockedAndOccupied(level);
            moveToBell(level);
        });
        server.runOnServer(s -> ring(s.overworld(), WEST));
        await(context, server, level -> vehicle(level, WEST).getControllingPassenger() instanceof Pillager,
                "No driver before unload");
        server.runCommand("tp @a 0 170 0");
        await(context, server, level -> !level.hasChunkAt(CENTER) && level.getEntity(ids.get(WEST)) == null,
                "Yard did not unload");
        visit(context, server);
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = site(level);
            check(ids.equals(site.assets) && OutpostDrivers.status(site).isEmpty(), "Resume or replacement after unload");
            check(!vehicle(level, WEST).isVehicle(), "Driver remained after unload");
            for (var id : site.homes.keySet())
                check(level.getEntity(id) instanceof Pillager p && !p.isPassenger() && !p.isNoAi()
                        && !p.entityTags().contains("jeg_outpost_driving"), "Guard lost or still reserved");
        });
        survivalTakeover(context, server);
        LoggerFactory.getLogger("jeg-gametest").info("OutpostDrivingClientGameTest FULL PASS bell, blocked, occupied, unload/reload and Survival takeover assets={}", ids);
    }

    private static void survivalTakeover(ClientGameTestContext context, TestServerContext server) {
        await(context, server, level -> level.getGameTime() >= site(level).readyAt,
                "Post-reload cooldown did not expire", 500);
        server.runCommand("effect give @a minecraft:resistance 120 4 true");
        server.runOnServer(s -> {
            var level = s.overworld();
            moveToBell(level);
            // The next bay depends on the reloaded site's rotation through the fleet.
            startDrill(level, "takeover");
            check(site(level).homes.keySet().stream().anyMatch(id ->
                    level.getEntity(id) instanceof Pillager p && OutpostDrivers.inDrill(p)), "No active drill");
            level.players().getFirst().setGameMode(GameType.SURVIVAL);
        });
        await(context, server, level -> {
            var site = site(level);
            var player = level.players().getFirst();
            check(player.isAlive() && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL,
                    "Lost Survival visitor");
            if (site.homes.keySet().stream().anyMatch(id ->
                    level.getEntity(id) instanceof Pillager p && OutpostDrivers.inDrill(p))) return false;
            for (var bay : OutpostDrivers.BAYS) {
                var v = vehicle(level, bay.key());
                if (v.getControllingPassenger() instanceof Pillager p && OutpostResponse.assigned(p)
                        && OutpostResponse.status(site).contains(bay.key() + " PURSUE")) {
                    LoggerFactory.getLogger("jeg-gametest").info("Survival replaced drill tick={} bay={} driver={}",
                            level.getGameTime(), bay.key(), p.getUUID());
                    return true;
                }
            }
            return false;
        }, "Survival did not replace drill with mounted pursuit");
        server.runCommand("gamemode creative @a");
        await(context, server, level -> OutpostDrivers.status(site(level)).isEmpty()
                && OutpostDrivers.BAYS.stream().noneMatch(b -> vehicle(level, b.key()).isVehicle()),
                "Creative did not release pursuit", 10);
    }

    // -Djeg.test.remainingFleets=true selects only the models absent from the snow roster.
    private static void remainingFleets(ClientGameTestContext context, TestServerContext server) {
        record Fleet(String biome, EntityType<?> pad) {}
        // Set up once at the bell. Leave the player in place throughout all trips and returns.
        server.runOnServer(s -> moveToBell(s.overworld()));
        var failures = new java.util.ArrayList<String>();
        int tested = 0;
        boolean yieldTest = Boolean.getBoolean("jeg.test.yield");
        for (var fleet : List.of(new Fleet("savanna", ModEntities.TRUCK.get()),
                new Fleet("desert", ModEntities.LAV150.get()), new Fleet("stony_peaks", ModEntities.LAV25.get()),
                new Fleet("cherry_grove", ModEntities.LAVAD.get()))) {
            if (!fleet.biome().equals(System.getProperty("jeg.test.biome", fleet.biome()))) continue;
            if (yieldTest && fleet.pad() != ModEntities.LAV150.get() && fleet.pad() != ModEntities.LAV25.get()) continue;
            tested++;
            if (yieldTest && tested > 1) server.runCommand("gamerule spawn_mobs true");
            server.runCommand("fillbiome -1278 80 -446 -1266 92 -434 minecraft:" + fleet.biome());
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                for (var key : List.of(WEST, EAST, PAD)) {
                    vehicle(level, key).discard();
                    site.assets.remove(key);
                }
                OutpostVehicles.tick(level, site, false);
                LoggerFactory.getLogger("jeg-gametest").info("Initial {} slots {}", fleet.biome(), site.assets.keySet());
            });
            // Placement can defer an occupied bay. Allow the normal 200-tick retries.
            await(context, server, level -> {
                var assets = site(level).assets;
                return assets.size() == 4 && assets.values().stream().allMatch(id -> level.getEntity(id) != null);
            }, "Incomplete fleet after placement retries " + fleet.biome());
            server.runOnServer(s -> {
                var level = s.overworld();
                var west = vehicle(level, WEST);
                var east = vehicle(level, EAST);
                check(west.getType() != east.getType() && west.paint() != null && east.paint() != null
                        && west.paint() != east.paint(), "Pickup distinction " + fleet.biome());
                check(vehicle(level, PAD).getType() == fleet.pad(), "Unexpected pad " + fleet.biome());
                if (fleet.biome().equals("savanna"))
                    check(west.getType() == ModEntities.PICKUP_ROCKET.get(), "Unexpected west pickup");
                LoggerFactory.getLogger("jeg-gametest").info("Driving fleet {} west={} {} east={} {} pad={}",
                        fleet.biome(), west.getType(), west.paint(), east.getType(), east.paint(), fleet.pad());
            });
            if (yieldTest) server.runCommand("gamerule spawn_mobs false");
            context.waitTicks(20);
            if (fleet.biome().equals("savanna") && !Boolean.getBoolean("jeg.test.padsOnly")) {
                roundTrip(context, server, WEST);
                if (!returnHome(context, server)) failures.add("savanna pickup guard return");
            }
            if (yieldTest && fleet.pad() == ModEntities.LAV150.get()) {
                drivePad(context, server, Crossing.NONE);
                check(returnHome(context, server), "Clear LAV150 guard return");
            }
            var crossing = !yieldTest ? Crossing.NONE
                    : fleet.pad() == ModEntities.LAV150.get() ? Crossing.BACK : Crossing.OUT;
            try {
                drivePad(context, server, crossing);
            } catch (AssertionError error) {
                failures.add(fleet.biome() + " " + error.getMessage());
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = site(level);
                    var v = vehicle(level, PAD);
                    var delta = Vec3.atBottomCenterOf(site.at(34, 1, 32)).subtract(Vec3.atBottomCenterOf(site.at(34, 1, 25)));
                    var box = v.getBoundingBox().expandTowards(delta).inflate(0.12, 0, 0.12).deflate(0, 0.01, 0);
                    LoggerFactory.getLogger("jeg-gametest").error("Failed {} home={} pos={} box={} yaw={} rotation={} grounded={} clear={} entities={}",
                            fleet.biome(), site.at(34, 1, 25), v.position(), box, v.getYRot(), site.rotation,
                            v.onGround(), level.noBlockCollision(v, box), level.getEntities(v, box, e -> e.isAlive()), error);
                });
            }
            if (!returnHome(context, server)) failures.add(fleet.biome() + " pad guard return");
        }
        check(tested > 0, "Unknown fleet biome");
        check(failures.isEmpty(), failures.toString());
    }

    private enum Crossing { NONE, OUT, BACK }

    private static void drivePad(ClientGameTestContext context, TestServerContext server, Crossing crossing) {
        // Leave the pickups physically in place. Hide their keys only during bell dispatch
        // so the normal bay rotation skips the already covered models.
        var probe = server.computeOnServer(s -> {
            var level = s.overworld();
            var assets = site(level).assets;
            var west = assets.remove(WEST);
            var east = assets.remove(EAST);
            try {
                ring(level, PAD);
                var trip = new Probe(level, PAD);
                trip.crossing = crossing;
                return trip;
            } finally {
                assets.put(WEST, west);
                assets.put(EAST, east);
            }
        });
        await(context, server, probe::sample, "Route timed out " + crossing);
    }

    private static boolean returnHome(ClientGameTestContext context, TestServerContext server) {
        return returnHome(context, server, null);
    }

    private static boolean returnHome(ClientGameTestContext context, TestServerContext server, Probe trip) {
        var homes = server.computeOnServer(s -> Map.copyOf(site(s.overworld()).homes));
        await(context, server, level -> level.getGameTime() >= site(level).alertUntil, "Alarm did not expire");
        boolean fast = trip == null;
        if (!fast) {
            await(context, server, level -> level.getGameTime() >= site(level).readyAt, "Cooldown did not expire", 400);
        }
        for (int delay : fast ? new int[] {160, 200, 200} : new int[] {0, 100, 100}) {
            if (delay > 0) context.waitTicks(delay);
            if (server.computeOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                if (!fast) {
                    check(site.alertUntil == trip.alertUntil && site.readyAt == trip.readyAt
                            && level.getGameTime() >= trip.readyAt, "Alarm deadlines changed for " + trip.key);
                }
                long elapsed = level.getGameTime() - site.alertUntil;
                check(homes.size() == 8 && homes.equals(site.homes), "Guard roster changed");
                check(OutpostDrivers.status(site).isEmpty(), "Driver still assigned");
                boolean home = true;
                for (var entry : homes.entrySet()) {
                    var entity = level.getEntity(entry.getKey());
                    check(entity instanceof Pillager p && p.isAlive() && !p.isPassenger() && !p.isNoAi()
                            && !p.entityTags().contains("jeg_outpost_driving"), "Missing or reserved guard " + entry.getKey());
                    var guard = (Pillager) entity;
                    var post = entry.getValue();
                    if (post.closerThan(guard.blockPosition(), 2.5)) continue;
                    home = false;
                    var nav = guard.getNavigation();
                    var path = nav.getPath();
                    var nearby = level.getEntities(guard, guard.getBoundingBox().inflate(4), e -> e instanceof VehicleEntity)
                            .stream().map(v -> v.getType() + " at " + v.position() + " box=" + v.getBoundingBox()).toList();
                    LoggerFactory.getLogger("jeg-gametest").warn("Delayed guard={} tick={} ticksSinceExpiry={} post={} pos={} distance={} collision={} done={} next={} vehicles={}",
                            guard.getUUID(), level.getGameTime(), elapsed, post, guard.position(), guard.position().distanceTo(Vec3.atBottomCenterOf(post)),
                            guard.horizontalCollision, nav.isDone(), path == null || path.isDone() ? null : path.getNextNodePos(), nearby);
                }
                if (home) LoggerFactory.getLogger("jeg-gametest").info("All four guards home tick={} alertUntil={} readyAt={}",
                        level.getGameTime(), site.alertUntil, site.readyAt);
                return home;
            })) return true;
        }
        // Record failure for the final assertion while still testing the next clear lane.
        return false;
    }

    private static void visit(ClientGameTestContext context, TestServerContext server) {
        server.runCommand("tp @a -1290.5 86 -439.5 270 -7");
        await(context, server, level -> OutpostSites.get(level).loaded.stream().anyMatch(site ->
                site.center.equals(CENTER) && site.assets.size() == 4
                && site.assets.values().stream().allMatch(id -> level.getEntity(id) != null)), "Snow yard not ready");
        context.waitTicks(30);
    }

    private static void await(ClientGameTestContext context, TestServerContext server,
                              java.util.function.Predicate<ServerLevel> test, String message) {
        await(context, server, test, message, 160);
    }

    private static void await(ClientGameTestContext context, TestServerContext server,
                              java.util.function.Predicate<ServerLevel> test, String message, int attempts) {
        for (int i = 0; i < attempts; i++) {
            if (server.computeOnServer(s -> test.test(s.overworld()))) return;
            context.waitTicks(4);
        }
        throw new AssertionError(message);
    }

    private static Site site(ServerLevel level) {
        return OutpostSites.get(level).loaded.stream().filter(s -> s.center.equals(CENTER)).findFirst().orElseThrow();
    }

    private static VehicleEntity vehicle(ServerLevel level, String key) {
        return (VehicleEntity) level.getEntity(site(level).assets.get(key));
    }

    private static void ring(ServerLevel level, String key) {
        startDrill(level, key);
        var site = site(level);
        check(OutpostDrivers.status(site).contains(key + " WALK"), "Expected " + key + OutpostGuards.status(level, site));
    }

    private static void startDrill(ServerLevel level, String key) {
        var site = site(level);
        var player = level.players().getFirst();
        check(player.isAlive() && player.isCreative(), "Unexpected player mode");
        var bell = Outposts.bell(level, site);
        check(level.getBlockState(bell).is(Blocks.BELL), "No bell");
        check(player.getEyePosition().distanceTo(Vec3.atCenterOf(bell)) <= player.blockInteractionRange(),
                "Bell out of reach at " + player.position());
        long tick = level.getGameTime();
        check(site.alertUntil <= tick, "Previous muster still active");
        boolean fast = Boolean.getBoolean("jeg.test.remainingFleets");
        if (fast) {
            var v = vehicle(level, key);
            int x = key.equals(PAD) ? 34 : 6;
            var home = site.at(x, 1, key.equals(PAD) ? 25 : 40);
            var delta = Vec3.atBottomCenterOf(site.at(x, 1, key.equals(PAD) ? 32 : 33))
                    .subtract(Vec3.atBottomCenterOf(home));
            var box = v.getBoundingBox().expandTowards(delta).inflate(0.12, 0, 0.12).deflate(0, 0.01, 0);
            LoggerFactory.getLogger("jeg-gametest").info("Before bell {} home={} pos={} box={} yaw={} rotation={} grounded={} clear={} entities={}",
                    v.getType(), home, v.position(), box, v.getYRot(), site.rotation, v.onGround(),
                    level.noBlockCollision(v, box), level.getEntities(v, box, e -> e.isAlive()));
            check(v.onGround() && level.noBlockCollision(v, box) && level.getEntities(v, box, e -> e.isAlive()).isEmpty(),
                    "Lane obstructed before dispatch " + key);
            // Only the optional non-snow fleet sweep skips the remaining cooldown.
            site.readyAt = 0;
        } else {
            LoggerFactory.getLogger("jeg-gametest").info("Snow ring {} tick={} alertUntil={} readyAt={}",
                    key, tick, site.alertUntil, site.readyAt);
            check(tick >= site.readyAt, "Cooldown active");
        }
        player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(bell), Direction.NORTH, bell, false));
        check(site.alertUntil > level.getGameTime(), "Bell did not raise alarm");
        if (!fast) {
            LoggerFactory.getLogger("jeg-gametest").info("Snow deadlines {} tick={} alertUntil={} readyAt={}",
                    key, tick, site.alertUntil, site.readyAt);
            check(site.alertUntil == tick + 600 && site.readyAt == tick + 1800, "Unexpected alarm duration");
        }
        check(!OutpostGuards.alert(level, site), "Alarm retriggered");
    }

    private static Probe roundTrip(ClientGameTestContext context, TestServerContext server, String key) {
        var probe = server.computeOnServer(s -> {
            var level = s.overworld();
            ring(level, key);
            return new Probe(level, key);
        });
        await(context, server, probe::sample, "Route timed out " + key);
        return probe;
    }

    private static final class Probe {
        private static final double REACH = 1.8;
        final String key;
        final VehicleEntity vehicle;
        final Pillager driver;
        final Vec3 start, walk, axis;
        final boolean snow = !Boolean.getBoolean("jeg.test.remainingFleets");
        final long alertUntil, readyAt;
        final float health;
        double maxDistance, walked;
        final double hullDistance;
        final boolean withinReach;
        boolean boarded, forward, reverse, stopped;
        Crossing crossing = Crossing.NONE;
        ArmorStand obstacle;
        AssertionError failure;
        int brakeTicks;
        boolean resumed;
        double initialSpeed, minimumGap = Double.POSITIVE_INFINITY;

        Probe(ServerLevel level, String key) {
            this.key = key;
            vehicle = vehicle(level, key);
            var site = site(level);
            alertUntil = site.alertUntil;
            readyAt = site.readyAt;
            driver = site.homes.keySet().stream().map(level::getEntity).filter(Pillager.class::isInstance)
                    .map(Pillager.class::cast).filter(p -> OutpostDrivers.assigned(site, p)).findFirst().orElseThrow();
            start = vehicle.position();
            int x = WEST.equals(key) ? 6 : EAST.equals(key) ? 14 : 34;
            int z = PAD.equals(key) ? 25 : 40;
            var origin = Vec3.atBottomCenterOf(site.at(x, 1, z));
            axis = Vec3.atBottomCenterOf(site.at(x, 1, z + (PAD.equals(key) ? 1 : -1))).subtract(origin);
            if (snow) check(start.subtract(origin).horizontalDistance() < 0.1, "Wrong starting bay");
            walk = driver.position();
            check(!driver.isPassenger() && !vehicle.isVehicle(), "Already seated before approach");
            hullDistance = Math.sqrt(vehicle.getBoundingBox().distanceToSqr(walk));
            withinReach = hullDistance <= REACH && driver.hasLineOfSight(vehicle);
            health = vehicle.vehicleHealth();
            activeProbe = this;
        }

        void clearObstacle() {
            if (obstacle != null) obstacle.discard();
            obstacle = null;
        }

        // Before dispatch the input still holds the previous server tick's decision.
        void observeCrossing(ServerLevel level) {
            boolean back = crossing == Crossing.BACK;
            var command = input(vehicle);
            boolean throttle = back ? command.backward() : command.forward();
            double distance = vehicle.position().subtract(start).horizontalDistance();
            double speed = vehicle.getDeltaMovement().horizontalDistance();
            check(vehicle.getControllingPassenger() == driver && vehicle.getPassengers().size() == 1,
                    "Driver changed during crossing");
            if (brakeTicks == 12) {
                if (!resumed && throttle) {
                    resumed = true;
                    LoggerFactory.getLogger("jeg-gametest").info("Resumed {} {} at {}", vehicle.getType(), crossing, distance);
                }
                return;
            }
            if (obstacle == null) {
                if (!throttle || speed < 0.02 || (back ? distance > 5.9 : distance < 1)) return;
                initialSpeed = speed;
                obstacle = EntityType.ARMOR_STAND.create(level, EntitySpawnReason.COMMAND);
                check(obstacle != null, "No test stand");
                obstacle.snapTo(site(level).at(34, 1, back ? 25 : 34), 0, 0);
                check(level.noCollision(obstacle, obstacle.getBoundingBox()) && level.addFreshEntity(obstacle),
                        "Obstructed stand placement");
                return;
            }
            double gap = Math.sqrt(vehicle.getBoundingBox().distanceToSqr(obstacle.position())) - obstacle.getBbWidth() / 2;
            minimumGap = Math.min(minimumGap, gap);
            check(obstacle.isAlive() && gap > 0.5, "Contact with stand");
            check(command.brake() && !command.forward() && !command.backward(), "Missing brake tick " + brakeTicks);
            if (++brakeTicks == 12) {
                LoggerFactory.getLogger("jeg-gametest").info("Yield {} {} brakes={} speed={} to {} minGap={}",
                        vehicle.getType(), crossing, brakeTicks, initialSpeed, speed, minimumGap);
                clearObstacle();
                check(speed < initialSpeed, "No deceleration");
            }
        }

        boolean sample(ServerLevel level) {
            return sample(level, true);
        }

        boolean sample(ServerLevel level, boolean checkAuxiliary) {
            if (failure != null) throw failure;
            Site site = site(level);
            check(vehicle(level, key) == vehicle && level.getEntity(driver.getUUID()) == driver, "Replaced entity");
            check(vehicle.vehicleHealth() == health, "Vehicle damaged");
            double distance = vehicle.position().subtract(start).horizontalDistance();
            double progress = snow ? vehicle.position().subtract(start).dot(axis) : distance;
            maxDistance = Math.max(maxDistance, progress);
            check(distance < 7.3, "Outside yard lane");
            if (OutpostDrivers.assigned(site, driver)) {
                check(driver.getTarget() == null && !driver.isNoAi(), "Driver not reserved");
                if (driver.isPassenger()) {
                    check(vehicle.getControllingPassenger() == driver && vehicle.getPassengers().size() == 1, "Wrong driver");
                    boarded = true;
                    VehicleInput input = input(vehicle);
                    if (checkAuxiliary) check(!input.fire() && !input.seekTarget(), "Unexpected auxiliary input");
                    forward |= input.forward();
                    reverse |= input.backward();
                    stopped |= (snow ? progress >= 6.32 && progress <= 6.68 : distance > 5)
                            && input.brake() && vehicle.getDeltaMovement().horizontalDistance() < 0.005;
                }
                return false;
            }
            LoggerFactory.getLogger("jeg-gametest").info("OutpostDrivingClientGameTest {} model={} creative={} driver={} vehicle={} hullDistance={} withinReach={} boarded={} walk={} max={} parked={} forward={} reverse={} stop={}",
                    key, vehicle.getType(), level.players().getFirst().isCreative(), driver.getUUID(), vehicle.getUUID(),
                    hullDistance, withinReach, boarded, walked, maxDistance,
                    distance, forward, reverse, stopped);
            double required = hullDistance - REACH;
            check(withinReach || (required > 1 ? walked > 1 : walked > 0 && walked + 1e-6 >= required),
                    "Incomplete approach " + key + " walked=" + walked + " initial hull distance=" + hullDistance);
            check(boarded && forward && reverse && stopped && maxDistance > 5, "Incomplete drive " + key);
            check(crossing == Crossing.NONE || resumed, "No resume after crossing " + crossing);
            if (snow) check(maxDistance >= 6.32 && maxDistance <= 6.68, "Wrong stop position " + key);
            check(distance < (snow ? 0.18 : 0.45) && !driver.isPassenger() && !driver.isNoAi() && !vehicle.isVehicle()
                    && vehicle.getDeltaMovement().horizontalDistance() < 0.01
                    && (!checkAuxiliary || input(vehicle).equals(VehicleInput.EMPTY)),
                    "Not parked and released " + key);
            if (snow) LoggerFactory.getLogger("jeg-gametest").info("Snow parked and dismounted {} tick={} offset={} AI restored",
                    key, level.getGameTime(), distance);
            return true;
        }
    }

    private static VehicleInput input(VehicleEntity vehicle) {
        try {
            var field = VehicleEntity.class.getDeclaredField("input");
            field.setAccessible(true);
            return (VehicleInput) field.get(vehicle);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void blockedAndOccupied(ServerLevel level) {
        Site site = site(level);
        var player = level.players().getFirst();
        var west = vehicle(level, WEST);
        check(player.startRiding(west) && west.getControllingPassenger() == player, "Player could not drive");
        var east = site.at(14, 1, 34);
        var pad = site.at(34, 1, 31);
        var a = level.getBlockState(east);
        var b = level.getBlockState(pad);
        try {
            level.setBlock(east, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(pad, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            OutpostDrivers.dispatch(level, site);
            check(OutpostDrivers.status(site).isEmpty() && west.getControllingPassenger() == player, "Occupied or blocked bay taken");
        } finally {
            player.stopRiding();
            level.setBlock(east, a, Block.UPDATE_CLIENTS);
            level.setBlock(pad, b, Block.UPDATE_CLIENTS);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
