package ttv.migami.jeg.outpost;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/** Run with -PwithPack -PgameTests=OutpostPursuitSandbox for the fresh site.
 * On lane A, set JEG_TEST_DEPLETED_HIGHLAND=1 to also exercise the closed tick-6743 snapshot
 * staged at build/outpost-seasons-qa/depleted-6743. Never open the staged snapshot itself. */
public final class OutpostPursuitSandboxClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-pursuit-test");
    private static final BlockPos CENTER = new BlockPos(-1272, 86, -440);
    private static final List<String> BAYS = List.of("pickup_west", "pickup_east", "yx100");
    private static final List<UUID> LOCALS = List.of(UUID.fromString("3865b673-ae22-4cb4-9670-9a66a056b0f0"),
            UUID.fromString("e884d9db-95f8-4689-a2f5-585a0835dcb6"));
    private static final String NEXT = "JegCampNextAction";

    @Override
    public void runTest(ClientGameTestContext context) {
        LOG.info("OutpostPursuitSandboxClientGameTest starting");
        AssertionError savedFailure = null;
        boolean includeSaved = "1".equals(System.getenv("JEG_TEST_DEPLETED_HIGHLAND"));
        if (includeSaved) {
            try (var world = copy(context).open()) {
                depleted(context, world.getServer());
            } catch (AssertionError failure) {
                LOG.error("depleted=FAIL", failure);
                savedFailure = failure;
            }
            if (savedFailure == null) LOG.info("depleted=PASS");
        }
        if (includeSaved && "1".equals(System.getenv("JEG_TEST_DEPLETED_ONLY"))) {
            if (savedFailure != null) throw savedFailure;
            LOG.info("OutpostPursuitSandboxClientGameTest COMPLETE full=SKIPPED depleted=PASS");
            return;
        }
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> {
                    ui.setSeed("481924");
                    ui.setAllowCommands(true);
                }).create()) {
            fresh(context, world.getServer());
        } catch (AssertionError failure) {
            LOG.error("full=FAIL", failure);
            if (savedFailure != null) failure.addSuppressed(savedFailure);
            throw failure;
        }
        LOG.info("full=PASS");
        if (savedFailure != null) throw savedFailure;
        LOG.info("OutpostPursuitSandboxClientGameTest COMPLETE full=PASS depleted={}", includeSaved ? "PASS" : "SKIPPED");
    }

    // Fabric's dedicated builder erases level-name. Open only a unique copy in the test client's saves.
    private static TestWorldSaveImpl copy(ClientGameTestContext context) {
        Path source = Path.of("../../outpost-seasons-qa/depleted-6743").toAbsolutePath().normalize();
        check(Files.isRegularFile(source.resolve("level.dat")), "Missing requested Highland snapshot at " + source);
        Path dest = Path.of("saves", "Highland-" + UUID.randomUUID()).toAbsolutePath();
        UUID player = context.computeOnClient(mc -> mc.getUser().getProfileId());
        try (var entries = Files.walk(source)) {
            for (Path entry : entries.toList()) {
                check(!Files.isSymbolicLink(entry), "Unexpected fixture symlink");
                if (entry.getFileName().toString().equals("session.lock")) continue;
                Path target = dest.resolve(source.relativize(entry));
                if (Files.isDirectory(entry)) Files.createDirectories(target);
                else Files.copy(entry, target);
            }
            // Keep the two saved residents as the only candidates, including during world startup.
            Path rulesPath = dest.resolve("data/minecraft/game_rules.dat");
            var rules = NbtIo.readCompressed(rulesPath, NbtAccounter.unlimitedHeap());
            rules.getCompound("data").orElseThrow().putBoolean("minecraft:spawn_mobs", false);
            NbtIo.writeCompressed(rules, rulesPath);
            Path original = dest.resolve("players/data/16f7a425-542a-330a-9d3c-179e702ca112.dat");
            var data = NbtIo.readCompressed(original, NbtAccounter.unlimitedHeap());
            data.putIntArray("UUID", UUIDUtil.uuidToIntArray(player));
            Path adapted = original.resolveSibling(player + ".dat");
            if (!adapted.equals(original)) Files.move(original, adapted);
            NbtIo.writeCompressed(data, adapted);
            LOG.info("Disposable copy {} visitor {}", dest, player);
            return new TestWorldSaveImpl(context, dest);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void depleted(ClientGameTestContext context, TestServerContext server) {
        await(context, server, "saved residents", 100, level -> site(level) != null
                && LOCALS.stream().allMatch(id -> level.getEntity(id) instanceof Pillager)
                && asset(level, "pickup_west") != null && asset(level, "sentry") != null);
        var observation = server.computeOnServer(s -> {
            var level = s.overworld();
            var site = site(level);
            var player = level.players().getFirst();
            check(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                    && player.getVehicle() instanceof VehicleEntity, "Expected saved Survival rider");
            var ride = (VehicleEntity) player.getVehicle();
            check(ride.getUUID().toString().equals("ad6f6f07-ffaa-4f1c-8955-200c3f803331")
                    && ride.getControllingPassenger() == player && !site.assets.containsValue(ride.getUUID()),
                    "Personal vehicle missing or registered as camp asset");
            var west = asset(level, "pickup_west");
            check(!west.isWrecked() && west.position().distanceTo(new Vec3(-1287.42, 86, -457.5)) < 1
                    && site.homes.keySet().stream().noneMatch(id -> level.getEntity(id) instanceof Pillager)
                    && site.readyAt > level.getGameTime(), "Unexpected Highland roster, west position or cooldown");
            // Isolate the existing mounted interaction from the stationary camp effect.
            asset(level, "sentry").getPersistentData().putLong(NEXT, level.getGameTime() + 1200);
            LOG.info("Depleted tick={} readyAt={} locals={} west={} ride={}", level.getGameTime(),
                    site.readyAt, LOCALS, west.position(), ride.position());
            return new SavedRun(ride, west, player.getHealth());
        });
        context.runOnClient(mc -> {
            mc.gui.getChat().clearMessages(true);
            mc.player.setYRot(137);
            mc.player.setXRot(3);
        });
        boolean seen = false;
        for (int i = 0; i < 650; i += 2) {
            boolean done = server.computeOnServer(s -> observation.sample(s.overworld()));
            if (!seen && observation.driver != null && observation.swing) {
                int id = observation.driverId;
                seen = context.computeOnClient(mc -> mc.level.getEntity(id) instanceof Pillager p
                        && p.getUUID().equals(observation.driver) && p.swinging
                        && p.getVehicle() instanceof VehicleEntity v && v.getUUID().equals(observation.westId));
                if (seen) {
                    LOG.info("Client seated swing driver={} west={}", observation.driver, observation.westId);
                    context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
                    context.takeScreenshot("highland-west-swing");
                    if (!observation.handoff) server.runOnServer(s -> observation.withdrawWest(s.overworld()));
                }
            }
            if (done && seen) break;
            context.waitTicks(2);
        }
        LOG.info("Saved summary releases={} serverSwing={} clientSwing={} observedHpLoss={} travel={}",
                observation.releases, observation.swing, seen, observation.effect, observation.travel);
        check(observation.releases >= 1 && observation.handoff,
                "Missing fallback and independent west replacement after west release");
        check(observation.swing && seen, "No corroborated seated interaction");
        release(context, server, LOCALS);
    }

    private static final class SavedRun {
        final VehicleEntity ride, west;
        final float riderHealth;
        float previous;
        UUID driver;
        UUID released;
        final UUID westId;
        int releases, driverId;
        double travel;
        boolean effect, swing, withdrawn, handoff;
        long nextTrace;
        final Vec3 start;

        SavedRun(VehicleEntity ride, VehicleEntity west, float riderHealth) {
            this.ride = ride;
            this.west = west;
            westId = west.getUUID();
            LOG.info("Saved west={} engineDamaged={} subEngineDamaged={}", westId,
                    west.isEngineDamaged(), west.isSubEngineDamaged());
            this.riderHealth = riderHealth;
            previous = ride.vehicleHealth();
            start = west.position();
        }

        // Change only asset eligibility. The live AI must vacate the seat and find a replacement.
        void withdrawWest(ServerLevel level) {
            check(driver != null && level.getEntity(driver) == west.getControllingPassenger()
                    && west.removeTag("jeg_outpost_vehicle"), "Lost west before eligibility change");
            withdrawn = true;
            LOG.info("Withdrew west eligibility at tick {} driver={}", level.getGameTime(), driver);
        }

        boolean sample(ServerLevel level) {
            var player = level.players().getFirst();
            long tick = level.getGameTime();
            if (tick >= nextTrace) {
                nextTrace = tick + 20;
                LOG.info("Saved tick={} westTags={} ground={} speed={} ticking={} slung={} allied={}",
                        tick, west.entityTags(), west.onGround(), west.getDeltaMovement().horizontalDistance(),
                        level.isPositionEntityTicking(west.blockPosition()), west.isSlung(), west.isAlliedTo(player));
                LOG.info("Saved tick={} assignments=[{}] west={} hp={} wreck={} driver={} seats={} ride={} hp={} rider={}",
                        tick, OutpostDrivers.status(site(level)), west.position(), west.vehicleHealth(),
                        west.isWrecked(), west.getControllingPassenger(), west.getPassengers().size(),
                        ride.position(), ride.vehicleHealth(), ride.getControllingPassenger());
                for (UUID id : LOCALS) {
                    if (level.getEntity(id) instanceof Pillager p) {
                        var nav = p.getNavigation();
                        LOG.info("Saved tick={} local={} pos={} navDone={} navGoal={} target={} assigned={} hull={} sight={} seated={}",
                                tick, id, p.position(), nav.isDone(), nav.getTargetPos(), p.getTarget(),
                                OutpostDrivers.assigned(site(level), p),
                                Math.sqrt(west.getBoundingBox().distanceToSqr(p.position())),
                                p.hasLineOfSight(west), p.isPassenger());
                    }
                }
            }
            check(ride.getControllingPassenger() == player && player.getHealth() == riderHealth
                    && ride.getPassengers().size() == 1, "Personal seat or rider HP changed");
            for (UUID id : LOCALS) {
                check(level.getEntity(id) instanceof Pillager p && !p.entityTags().contains("jeg_outpost_guard")
                        && (!p.isPassenger() || p.getVehicle() == west), "Ordinary mob lost, retagged or in wrong seat");
            }
            check(asset(level, "sentry").getPersistentData().getLongOr(NEXT, 0L) > level.getGameTime(),
                    "Stationary effect no longer isolated");
            travel = Math.max(travel, start.distanceTo(west.position()));
            if (driver != null && (west.getControllingPassenger() == null
                    || !driver.equals(west.getControllingPassenger().getUUID()))) {
                var first = (Pillager) level.getEntity(driver);
                check(!first.isPassenger() && !OutpostDrivers.assigned(site(level), first)
                        && !OutpostDrivers.reserved(first, west) && !first.entityTags().contains("jeg_outpost_driving"),
                        "Outgoing west driver still seated, tagged or assigned");
                // The saved west engine is damaged. A natural stall can precede first contact.
                check(first.getTarget() == player && west.getPassengers().isEmpty(),
                        "Expected on-foot fallback after west release");
                if (withdrawn) {
                    check(west.addTag("jeg_outpost_vehicle"), "Could not restore west eligibility");
                    withdrawn = false;
                }
                releases++;
                LOG.info("West released {} tick={} unassigned fallback={} seats={} status={}",
                        driver, tick, first.getTarget() == player, west.getPassengers().size(), OutpostDrivers.status(site(level)));
                released = driver;
                driver = null;
            }
            check(west.getPassengers().isEmpty() || west.getControllingPassenger() instanceof Pillager,
                    "Unexpected west passenger");
            if (west.getControllingPassenger() instanceof Pillager p) {
                check(LOCALS.contains(p.getUUID()) && OutpostDrivers.assigned(site(level), p)
                        && OutpostResponse.reserved(p, west) && west.getPassengers().size() == 1, "Invalid west driver "
                                + p.getUUID() + " seats=" + west.getPassengers().size()
                                + " reserved=" + OutpostResponse.reserved(p, west));
                if (released != null) {
                    var first = (Pillager) level.getEntity(released);
                    check(!released.equals(p.getUUID()) && !first.isPassenger()
                            && !OutpostDrivers.assigned(site(level), first) && !OutpostDrivers.reserved(first, west),
                            "Overlapping or repeated west assignment");
                }
                if (driver == null) {
                    driver = p.getUUID();
                    driverId = p.getId();
                    LOG.info("West seat visible={} sight={} attack={}", OutpostVehicles.visible(level, site(level), p, player, 64),
                            p.hasLineOfSight(player), p.canAttack(player));
                    LOG.info("Ordinary west driver {} at tick {} attempt={}", driver, tick, released == null ? 1 : 2);
                }
                check(driver.equals(p.getUUID()), "Driver changed during measurement");
                handoff = released != null;
                if (p.swinging && !swing) LOG.info("Server seated swing driver={} tick={}", driver, tick);
                swing |= p.swinging;
                if (ride.vehicleHealth() < previous && p.swinging) {
                    effect = true;
                    LOG.info("Mounted swing tick={} vehicle HP {} -> {} rider HP {} west={}",
                            level.getGameTime(), previous, ride.vehicleHealth(), riderHealth, west.position());
                }
            }
            previous = ride.vehicleHealth();
            return handoff;
        }
    }

    private static void fresh(ClientGameTestContext context, TestServerContext server) {
        server.runCommand("gamemode creative @a");
        server.runCommand("difficulty normal");
        server.runCommand("tp @a -1290.5 86 -439.5");
        await(context, server, "generated Highland", 600, level -> site(level) != null
                && site(level).assets.size() == 4 && site(level).homes.size() == 8
                && site(level).homes.keySet().stream().allMatch(id -> level.getEntity(id) instanceof Pillager)
                && site(level).assets.values().stream().allMatch(id -> level.getEntity(id) != null));
        server.runCommand("gamerule spawn_mobs false");
        server.runCommand("effect give @a minecraft:resistance 120 4 true");
        context.waitTicks(30);
        var roster = server.computeOnServer(s -> {
            var level = s.overworld();
            var site = site(level);
            check(OutpostDrivers.status(site).isEmpty() && site.alertUntil <= level.getGameTime(),
                    "Creative arrival dispatched guards");
            var player = level.players().getFirst();
            move(level, 61);
            player.setGameMode(GameType.SURVIVAL);
            return List.copyOf(site.homes.keySet());
        });
        context.waitTicks(24);
        server.runOnServer(s -> {
            var level = s.overworld();
            var player = level.players().getFirst();
            check(OutpostDrivers.status(site(level)).isEmpty(), "Acquired distant player without alert");
            move(level, 34);
            LOG.info("Fresh Survival on foot tick={} target={}", level.getGameTime(), player.position());
        });
        await(context, server, "simultaneous seats and surplus hostile", 320, level -> {
            var site = site(level);
            Set<UUID> seated = new HashSet<>();
            for (String bay : BAYS) {
                var vehicle = asset(level, bay);
                if (vehicle.getControllingPassenger() instanceof Pillager p) {
                    check(seated.add(p.getUUID()) && roster.contains(p.getUUID()) && p.getVehicle() == vehicle
                            && vehicle.getPassengers().size() == 1 && OutpostDrivers.assigned(site, p),
                            "Duplicate or unexpected occupant in " + bay);
                }
            }
            var fallback = roster.stream().filter(id -> level.getEntity(id) instanceof Pillager p
                    && !p.isPassenger() && !OutpostDrivers.assigned(site, p) && p.getTarget() == level.players().getFirst())
                    .findFirst();
            if (seated.size() < 2 || fallback.isEmpty()) return false;
            for (String bay : BAYS) {
                var v = asset(level, bay);
                if (v.getControllingPassenger() instanceof Pillager p)
                    LOG.info("Concurrent {} vehicle={} driver={} passengers={}", bay, v.getUUID(), p.getUUID(), v.getPassengers().size());
            }
            LOG.info("On foot {} targeting {} {}", fallback.get(), level.players().getFirst().getUUID(), OutpostDrivers.status(site));
            return true;
        });

        // Observe motion toward the first destination, then require the SAME driver to turn
        // toward a different point on the gate road and close distance while the player stays there.
        var chase = new Chase();
        await(context, server, "pursuit after player moved", 420, chase::sample);
        release(context, server, roster);
        context.waitTicks(70);
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = site(level);
            var player = level.players().getFirst();
            var guard = (Pillager) level.getEntity(roster.getFirst());
            check(guard != null && guard.isAlive() && !guard.isPassenger(), "No released guard for contact");
            player.teleportTo(guard.getX() + 1, guard.getY(), guard.getZ());
            player.setGameMode(GameType.SURVIVAL);
            float before = guard.getHealth();
            player.attack(guard);
            check(guard.getHealth() < before && player.getUUID().equals(site.attacker)
                    && site.attackedUntil > level.getGameTime(), "Player contact did not register");
            move(level, 61);
            LOG.info("Player contact tick={} attacker={} until={}", level.getGameTime(), site.attacker, site.attackedUntil);
        });
        await(context, server, "response beyond ordinary approach radius", 80, level ->
                CENTER.distSqr(level.players().getFirst().blockPosition()) > 32 * 32
                        && !OutpostDrivers.status(site(level)).isEmpty());
        release(context, server, roster);
    }

    private static void move(ServerLevel level, int z) {
        var road = site(level).at(24, 1, z);
        level.players().getFirst().teleportTo(road.getX() + .5, road.getY(), road.getZ() + .5);
    }

    private static final class Chase {
        final java.util.Map<UUID, Vec3> pickupStarts = new java.util.HashMap<>();
        final java.util.Map<UUID, Vec3> starts = new java.util.HashMap<>();
        VehicleEntity vehicle;
        Pillager driver;
        Vec3 turn;
        float yaw;
        double error;
        long nextTrace;

        private void trace(ServerLevel level) {
            var player = level.players().getFirst();
            nextTrace = level.getGameTime() + 20;
            LOG.info("Chase tick={} target={} tracked={} status={}", level.getGameTime(), player.position(),
                    driver == null ? null : driver.getUUID(), OutpostDrivers.status(site(level)));
            for (String key : BAYS) {
                var v = asset(level, key);
                if (v == null) {
                    LOG.info("Chase {} unavailable", key);
                    continue;
                }
                var seat = v.getControllingPassenger();
                if (key.startsWith("pickup")) {
                    var origin = pickupStarts.computeIfAbsent(v.getUUID(), ignored -> v.position());
                    LOG.info("Pickup {} tick={} displacement={} vehicle={}", key, level.getGameTime(),
                            origin.distanceTo(v.position()), v.getUUID());
                }
                LOG.info("Chase {} pos={} yaw={} distance={} driver={} seats={} reserved={} ground={} speed={}",
                        key, v.position(), v.getYRot(), v.distanceTo(player), seat == null ? null : seat.getUUID(),
                        v.getPassengers().size(), seat instanceof Pillager p && OutpostResponse.reserved(p, v),
                        v.onGround(), v.getDeltaMovement().horizontalDistance());
            }
        }

        boolean sample(ServerLevel level) {
            var player = level.players().getFirst();
            check(player.isAlive() && !player.isPassenger(), "Lost on-foot target");
            if (level.getGameTime() >= nextTrace) trace(level);
            if (vehicle == null) {
                for (String key : BAYS) {
                    if (!key.equals("yx100")) continue; // Pickup movement cannot prove a tracked turn.
                    var v = asset(level, key);
                    if (!(v.getControllingPassenger() instanceof Pillager p)) continue;
                    if (!OutpostResponse.reserved(p, v)) continue;
                    Vec3 origin = starts.computeIfAbsent(v.getUUID(), ignored -> v.position());
                    double gain = origin.distanceTo(player.position()) - v.distanceTo(player);
                    if (gain < 1.5) continue;
                    var site = site(level);
                    Vec3 north = site.at(24, 1, 15).getBottomCenter();
                    Vec3 south = site.at(24, 1, 45).getBottomCenter();
                    boolean goNorth = error(v, north) > error(v, south);
                    if (error(v, goNorth ? north : south) < 35) continue;
                    vehicle = v;
                    driver = p;
                    turn = v.position();
                    yaw = v.getYRot();
                    move(level, goNorth ? 15 : 45);
                    trace(level);
                    error = error(v, player.position());
                    LOG.info("Redirect {} driver={} gain={} from={} yaw={} target={} bearing error={}",
                            key, p.getUUID(), gain, turn, yaw, player.position(), error);
                    break;
                }
                return false;
            }
            boolean connected = vehicle.getControllingPassenger() == driver && vehicle.getPassengers().size() == 1
                    && OutpostResponse.reserved(driver, vehicle);
            if (!connected) trace(level);
            check(connected, "Pursuit disconnected after target moved");
            double delta = Math.abs(Mth.wrapDegrees(vehicle.getYRot() - yaw));
            double remaining = error(vehicle, player.position());
            double gain = turn.distanceTo(player.position()) - vehicle.distanceTo(player);
            if (delta < 15 || error - remaining < 12 || gain < 2) return false;
            trace(level);
            LOG.info("Pursuit tick={} position={} yaw change={} bearing error={} distance closed={}",
                    level.getGameTime(), vehicle.position(), delta, remaining, gain);
            return true;
        }

        private static double error(VehicleEntity vehicle, Vec3 target) {
            var d = target.subtract(vehicle.position());
            return Math.abs(Mth.wrapDegrees(Math.toDegrees(Math.atan2(-d.x, d.z)) - vehicle.getYRot()));
        }
    }

    private static void release(ClientGameTestContext context, TestServerContext server, List<UUID> roster) {
        server.runOnServer(s -> s.overworld().players().getFirst().setGameMode(GameType.CREATIVE));
        await(context, server, "release", 40, level -> OutpostDrivers.status(site(level)).isEmpty()
                && roster.stream().allMatch(id -> level.getEntity(id) instanceof Pillager p && !p.isPassenger()
                        && !OutpostDrivers.assigned(site(level), p) && !p.entityTags().contains("jeg_outpost_driving")));
        server.runOnServer(s -> s.overworld().players().getFirst().setGameMode(GameType.SPECTATOR));
        context.waitTicks(25);
        server.runOnServer(s -> {
            var level = s.overworld();
            check(OutpostDrivers.status(site(level)).isEmpty(), "Spectator acquired");
            LOG.info("Released {} and ignored Spectator at tick {}", roster, level.getGameTime());
        });
    }

    private static Site site(ServerLevel level) {
        return OutpostSites.get(level).loaded.stream().filter(s -> s.center.equals(CENTER)).findFirst().orElse(null);
    }

    private static VehicleEntity asset(ServerLevel level, String key) {
        var id = site(level).assets.get(key);
        return id == null ? null : (VehicleEntity) level.getEntity(id);
    }

    private static void await(ClientGameTestContext context, TestServerContext server, String label,
                              int ticks, Predicate<ServerLevel> test) {
        for (int i = 0; i < ticks; i += 2) {
            if (server.computeOnServer(s -> test.test(s.overworld()))) return;
            context.waitTicks(2);
        }
        String detail = server.computeOnServer(s -> {
            var level = s.overworld();
            if (site(level) == null) return "site absent";
            for (String key : BAYS) {
                var v = asset(level, key);
                if (v != null) LOG.info("{} pos={} yaw={} driver={} wreck={}", key, v.position(),
                        v.getYRot(), v.getControllingPassenger(), v.isWrecked());
            }
            return OutpostGuards.status(level, site(level)) + " player=" + level.players().getFirst().position();
        });
        throw new AssertionError(label + " timed out: " + detail);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
