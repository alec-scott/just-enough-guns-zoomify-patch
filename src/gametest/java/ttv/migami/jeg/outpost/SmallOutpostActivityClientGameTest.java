package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class SmallOutpostActivityClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        var failures = new ArrayList<String>();
        for (String name : List.of("field", "depot", "highland")) {
            try (var world = context.worldBuilder().create()) {
                var run = new Scenario(context, world.getServer(), name);
                run.exercise();
                System.out.println("SMALL " + name + " " + run.summary() + " failures=" + run.errors);
                if (!run.errors.isEmpty()) failures.add(name + run.errors);
            } catch (AssertionError e) {
                failures.add(name + " " + e);
                System.out.println("SMALL " + name + " aborted " + e);
            }
        }
        if (!failures.isEmpty()) throw new AssertionError(failures.toString());
    }

    private static final class Scenario {
        final ClientGameTestContext context;
        final TestServerContext server;
        final String name;
        final List<String> errors = new ArrayList<>();
        final Set<String> boarded = new HashSet<>(), moved = new HashSet<>(), crossed = new HashSet<>();
        Site site;
        Pillager patrol;
        VehicleEntity target, captured, parkedArmour;
        boolean exited, flank, recalled, contact, home;
        double gap = Double.MAX_VALUE;
        String positions;

        Scenario(ClientGameTestContext context, TestServerContext server, String name) {
            this.context = context;
            this.server = server;
            this.name = name;
        }

        void check(boolean ok, String label) {
            if (!ok && !errors.contains(label)) errors.add(label);
        }

        boolean until(int ticks, Predicate<ServerLevel> sample) {
            long start = server.computeOnServer(s -> s.overworld().getGameTime());
            do {
                context.waitTicks(3);
                if (server.computeOnServer(s -> sample.test(s.overworld()))) return true;
            } while (server.computeOnServer(s -> s.overworld().getGameTime()) - start < ticks);
            return false;
        }

        VehicleEntity asset(ServerLevel level, String key) {
            var id = site.assets.get(key);
            if (id == null) throw new AssertionError("unregistered slot " + key);
            if (!(level.getEntity(id) instanceof VehicleEntity v)) {
                throw new AssertionError("slot " + key + " UUID " + id + " has no live vehicle");
            }
            return v;
        }

        void exercise() {
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("weather clear");
            server.runCommand("tp @a 0.5 -60 0.5 180 0");
            context.waitTicks(50);
            String biome = switch (name) {
                case "field" -> "plains";
                case "depot" -> "forest";
                default -> "snowy_plains";
            };
            server.runCommand("fillbiome -8 -64 -48 8 -52 -32 minecraft:" + biome);
            server.runCommand("execute as @p at @s run jeg outpost demo " + name);
            server.runCommand("gamerule spawn_mobs true");
            context.waitTicks(80);
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("effect give @a minecraft:resistance infinite 5 true");
            server.runCommand("tick rate 100");
            server.runOnServer(s -> {
                var level = s.overworld();
                site = OutpostSites.get(level).loaded.stream().findFirst().orElseThrow(() -> new AssertionError("demo"));
                check(site.variant == List.of("", "field", "depot", "highland").indexOf(name), "variant");
                check(site.staffed && site.homes.size() == 8 && site.homes.keySet().stream()
                        .allMatch(id -> level.getEntity(id) instanceof Pillager p && p.isAlive()), "staff");
                System.out.println("SMALL homes " + name + " " + site.homes.values().stream()
                        .map(pos -> OutpostGuards.local(site, pos).toShortString()).toList());
                var west = asset(level, "pickup_west").getType();
                var east = asset(level, "pickup_east").getType();
                var pad = asset(level, "yx100").getType();
                check(switch (name) {
                    case "field" -> west == ModEntities.PICKUP_TOW.get() && east == ModEntities.PICKUP_HMG.get()
                            && pad == ModEntities.LAV150.get();
                    case "depot" -> west == ModEntities.PICKUP_ROCKET.get() && east == ModEntities.PICKUP_HMG.get()
                            && pad == ModEntities.LAV25.get();
                    default -> west == ModEntities.PICKUP_HMG.get() && east == ModEntities.PICKUP_TOW.get()
                            && pad == ModEntities.YX100.get();
                }, "regional fleet");
                System.out.println("SMALL " + name + " staff=" + site.homes.size() + " fleet=" + west + "," + east + "," + pad);
            });
            if (depart()) {
                boolean returned = until(3600, level -> {
                    var pos = OutpostGuards.local(site, patrol.blockPosition());
                    if (pos.getZ() >= 49 && Math.abs(pos.getX() - 24) <= 5) exited = true;
                    if (exited && (pos.getX() < 0 || pos.getX() > 47) && pos.getZ() <= 41) flank = true;
                    return OutpostPatrol.current(site, patrol) == null && patrol.isAlive()
                            && site.homes.get(patrol.getUUID()).closerToCenterThan(patrol.position(), 1.6);
                });
                check(exited && flank && returned, "wall trip");
                System.out.println("SMALL " + name + " exit=" + exited + " flank=" + flank + " returned=" + returned);
            }
            boolean away = depart() && until(600, level -> {
                var pos = OutpostGuards.local(site, patrol.blockPosition());
                return pos.getZ() >= 49 && Math.abs(pos.getX() - 24) >= 8;
            });
            check(away, "second exit");
            server.runOnServer(s -> threaten(s.overworld()));
            check(until(650, level -> observe(level) && !moved.isEmpty()), "gate response");
            server.runOnServer(s -> {
                var far = site.at(24, 1, 72);
                target.teleportTo(far.getX() + .5, far.getY(), far.getZ() + .5);
            });
            until(1800, level -> observe(level) && moved.size() == 3 && gap < 14 && recalled);
            until(100, level -> { observe(level); return false; });
            check(boarded.size() == 3 && moved.size() == 3, "fleet response");
            check(!crossed.isEmpty() && gap >= OutpostPursuit.GAP - 2 && gap < 14, "pursuit gap");
            check(recalled && !contact, "patrol conflict");
            System.out.println("SMALL chase " + name + " " + summary());
            server.runOnServer(s -> {
                var p = s.overworld().players().getFirst();
                p.stopRiding();
                p.setGameMode(GameType.CREATIVE);
                p.teleportTo(70.5, -60, 0.5);
                target.discard();
            });
            home = until(2400, level -> OutpostResponse.status(site).isEmpty() && OutpostDrivers.BAYS.stream().allMatch(b -> {
                var v = asset(level, b.key());
                return !v.isVehicle() && v.position().distanceTo(b.home(site)) <= 1.5;
            }));
            server.runOnServer(s -> {
                var level = s.overworld();
                for (var b : OutpostDrivers.BAYS) {
                    var v = asset(level, b.key());
                    if (b.key().equals("yx100")) parkedArmour = v;
                    System.out.println("SMALL park " + name + " " + b.key() + " pos="
                            + OutpostGuards.local(site, v.blockPosition()) + " occupied=" + v.isVehicle()
                            + " distance=" + v.position().distanceTo(b.home(site)) + OutpostResponse.status(site));
                }
            });
            check(home, "stand down and park");
            server.runCommand("tick rate 20");
            boolean westParked = server.computeOnServer(s -> {
                var bay = OutpostDrivers.BAYS.stream().filter(b -> b.key().equals("pickup_west")).findFirst().orElseThrow();
                var west = asset(s.overworld(), bay.key());
                return !west.isVehicle() && west.position().distanceTo(bay.home(site)) <= 1.5;
            });
            if (westParked) {
                boolean defended = "defended".equals(System.getenv("JEG_OUTPOST_CAPTURE_MODE"));
                System.out.println("SMALL " + name + " capture mode=" + (defended ? "defended" : "cleared"));
                if (!defended) clearDefenses();
                capture();
            } else {
                System.out.println("SMALL " + name + " capture skipped: west pickup did not park");
            }
        }

        void clearDefenses() {
            server.runOnServer(s -> {
                var level = s.overworld();
                var bay = site.at(29, 1, 29);
                level.players().getFirst().teleportTo(bay.getX() + 0.5, bay.getY() + 2, bay.getZ() + 0.5);
            });
            until(100, level -> {
                var id = site.assets.get("sentry");
                return id != null && (level.getEntity(id) instanceof VehicleEntity
                        || Boolean.FALSE.equals(site.lostAssets.get(id)));
            });
            server.runOnServer(s -> {
                var level = s.overworld();
                var player = level.players().getFirst();
                var damage = level.damageSources().playerAttack(player);
                var guards = site.homes.keySet().stream().map(level::getEntity)
                        .filter(Pillager.class::isInstance).map(Pillager.class::cast).filter(Pillager::isAlive).toList();
                for (var guard : guards) guard.hurtServer(level, damage, 1000F);
                var sentryId = site.assets.get("sentry");
                var sentry = sentryId == null ? null : level.getEntity(sentryId);
                System.out.println("SMALL " + name + " sentry before clearing uuid=" + sentryId
                        + " entity=" + sentry + " loss=" + site.lostAssets.get(sentryId)
                        + " wrecked=" + (sentry instanceof VehicleEntity v && v.isWrecked()));
                boolean sentryCleared;
                if (sentry instanceof VehicleEntity vehicle) {
                    if (!vehicle.isWrecked()) vehicle.hurtServer(level, damage, 1000000F);
                    sentryCleared = vehicle.isWrecked();
                } else {
                    sentryCleared = sentry == null && sentryId != null
                            && Boolean.FALSE.equals(site.lostAssets.get(sentryId));
                }
                System.out.println("SMALL " + name + " sentry after clearing uuid=" + sentryId
                        + " cleared=" + sentryCleared + " loss=" + site.lostAssets.get(sentryId));
                if (guards.stream().anyMatch(Pillager::isAlive) || !sentryCleared) {
                    throw new AssertionError("capture defenses could not be cleared");
                }
                System.out.println("SMALL " + name + " cleared " + guards.size() + " guards and the sentry");
            });
        }

        boolean depart() {
            patrol = null;
            server.runOnServer(s -> {
                var level = s.overworld();
                long now = level.getGameTime();
                OutpostPatrol.scan(level, site, now);
                OutpostPatrol.scan(level, site, now + 7201);
                for (var id : site.homes.keySet()) {
                    if (level.getEntity(id) instanceof Pillager p && OutpostPatrol.current(site, p) != null) {
                        check(patrol == null && !OutpostDrivers.assigned(site, p), "patrol selection");
                        patrol = p;
                    }
                }
            });
            check(patrol != null, "no patrol");
            return patrol != null;
        }

        void threaten(ServerLevel level) {
            var p = level.players().getFirst();
            var at = site.at(24, 1, 52);
            p.teleportTo(at.getX() + .5, at.getY(), at.getZ() + .5);
            target = ModEntities.PICKUP.get().create(level, EntitySpawnReason.COMMAND);
            target.snapTo(at, 0, 0);
            target.refreshDimensions();
            target.setInvulnerable(true);
            level.addFreshEntity(target);
            p.setGameMode(GameType.SURVIVAL);
            check(p.startRiding(target) && target.getControllingPassenger() == p, "Survival driver");
        }

        boolean observe(ServerLevel level) {
            var p = level.players().getFirst();
            check(p.isAlive() && !p.isCreative() && p.getVehicle() == target, "lost driver");
            if (patrol != null) {
                check(patrol.isAlive() && site.homes.size() == 8, "guard lost");
                recalled |= OutpostPatrol.current(site, patrol) == null && (OutpostDrivers.assigned(site, patrol)
                        || OutpostGuards.local(site, patrol.blockPosition()).getZ() < 47);
                check(!OutpostDrivers.assigned(site, patrol) || OutpostPatrol.current(site, patrol) == null, "double assignment");
            }
            var log = new StringBuilder();
            for (var b : OutpostDrivers.BAYS) {
                var v = asset(level, b.key());
                var local = OutpostGuards.local(site, v.blockPosition());
                log.append(b.key()).append("=").append(local.toShortString()).append(" ");
                if (patrol != null && !patrol.isPassenger() && v.getBoundingBox().intersects(patrol.getBoundingBox())) contact = true;
                if (!(v.getControllingPassenger() instanceof Pillager driver)) continue;
                for (var id : site.homes.keySet()) {
                    if (level.getEntity(id) instanceof Pillager g && !g.isPassenger()
                            && v.getBoundingBox().intersects(g.getBoundingBox())) {
                        String label = "guard overlap " + b.key();
                        if (!errors.contains(label)) System.out.println("SMALL " + name + " " + label + " at "
                                + local + " guard home=" + OutpostGuards.local(site, site.homes.get(id)));
                        check(false, label);
                    }
                }
                check(site.homes.containsKey(driver.getUUID()) && OutpostResponse.assigned(driver), "foreign driver");
                boarded.add(b.key());
                if (v.position().distanceTo(b.home(site)) > 4) moved.add(b.key());
                if (local.getZ() >= 46 && local.getZ() <= 49 && Math.abs(local.getX() - 24) <= 5) crossed.add(b.key());
                if (OutpostGuards.local(site, target.blockPosition()).getZ() >= 70 && crossed.contains(b.key())
                        && OutpostPursuit.outsideApron(site, v.blockPosition())) gap = Math.min(gap, v.distanceTo(target));
            }
            positions = log + OutpostResponse.status(site);
            return true;
        }

        void capture() {
            var start = server.computeOnServer(s -> {
                var level = s.overworld();
                var p = level.players().getFirst();
                captured = asset(level, "pickup_west");
                var pos = captured.position();
                captureSample(level, "before boarding", pos);
                p.teleportTo(pos.x + 2, pos.y, pos.z);
                p.setGameMode(GameType.SURVIVAL);
                if (!p.startRiding(captured) || captured.getControllingPassenger() != p) {
                    captureSample(level, "boarding failed", pos);
                    throw new AssertionError("capture seat");
                }
                return pos;
            });
            context.waitTicks(8);
            context.getInput().holdKey(o -> o.keyUp);
            boolean drove;
            try {
                context.waitTicks(3);
                server.runOnServer(s -> captureSample(s.overworld(), "first forward sample", start));
                Predicate<ServerLevel> droveAway = level ->
                        captured.getControllingPassenger() == level.players().getFirst()
                                && captured.position().distanceTo(start) > 8;
                drove = until(60, droveAway);
                if (!drove) {
                    server.runOnServer(s -> captureSample(s.overworld(), "after pickup startup", start));
                    drove = until(37, droveAway);
                }
            } finally {
                context.getInput().releaseKey(o -> o.keyUp);
            }
            check(drove, "player driving");
            server.runCommand("gamerule spawn_mobs true");
            var armourId = parkedArmour.getUUID();
            boolean needsArmourReload = server.computeOnServer(s -> {
                var level = s.overworld();
                var p = level.players().getFirst();
                p.stopRiding();
                p.setGameMode(GameType.CREATIVE);
                captureSample(level, "after driving", start);
                var bay = site.at(34, 1, 25);
                var reason = parkedArmour.getRemovalReason();
                var resolved = level.getEntity(armourId);
                var loss = site.lostAssets.get(armourId);
                System.out.println("SMALL " + name + " armour after driving uuid=" + armourId
                        + " resolved=" + resolved + " removal=" + reason + " loss=" + loss
                        + " lastChunk=" + parkedArmour.chunkPosition() + " bayLoaded=" + level.hasChunkAt(bay));
                if (resolved != null || loss != null
                        || (reason != null && reason != net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK)) return false;
                captureReadiness(level, "before reload return");
                var observer = site.at(20, 1, 25);
                p.teleportTo(observer.getX() + 0.5, observer.getY() + 10, observer.getZ() + 0.5);
                captureReadiness(level, "after reload return");
                return true;
            });
            var capturedId = captured.getUUID();
            if (needsArmourReload) {
                boolean reloaded = until(100, level -> level.getEntity(armourId) instanceof VehicleEntity
                        && level.getEntity(capturedId) instanceof VehicleEntity);
                server.runOnServer(s -> captureReadiness(s.overworld(), "after reload wait"));
                if (!reloaded) {
                    check(false, "capture fixture reload");
                    return;
                }
            }
            server.runOnServer(s -> {
                var level = s.overworld();
                if (!(level.getEntity(capturedId) instanceof VehicleEntity original)) {
                    check(false, "captured pickup unresolved");
                    return;
                }
                captured = original;
                boolean tookOwnership = Boolean.TRUE.equals(site.lostAssets.get(captured.getUUID()))
                        && !captured.entityTags().contains("jeg_outpost_vehicle");
                check(tookOwnership, "capture");
                if (!tookOwnership) return;
                if (!armourId.equals(site.assets.get("yx100"))
                        || !(level.getEntity(armourId) instanceof VehicleEntity wreck)) {
                    check(false, "parked armour unresolved or replaced before wreck");
                    return;
                }
                wreck.hurtServer(level, level.damageSources().generic(), 1000000F);
                check(wreck.isWrecked() && Boolean.FALSE.equals(site.lostAssets.get(wreck.getUUID())), "wreck");
                long due = site.replaceAfter;
                var repair = OutpostRepair.get(level);
                repair.service(level, site, due - 1);
                captureReadiness(level, "after pre-deadline service");
                check(due == level.getGameTime() + 6000 && asset(level, "pickup_west") == captured
                        && asset(level, "yx100") == wreck, "premature restock");
                var pad = site.at(34, 1, 25);
                var probe = wreck.getType().create(level, EntitySpawnReason.STRUCTURE);
                probe.snapTo(pad, site.rotation.ordinal() * 90F, 0);
                probe.refreshDimensions();
                double lift = pad.getY() - probe.getBoundingBox().minY;
                if (lift > 0) probe.setPos(probe.position().add(0, lift, 0));
                var box = probe.getBoundingBox();
                var armourOccupants = level.getEntities(wreck, box, e -> e.isAlive() && !e.isSpectator());
                var westBay = OutpostDrivers.BAYS.stream().filter(b -> b.key().equals("pickup_west")).findFirst().orElseThrow();
                var westBox = captured.getBoundingBox().move(westBay.home(site).subtract(captured.position()));
                var westOccupants = level.getEntities(captured, westBox, e -> e.isAlive() && !e.isSpectator());
                System.out.println("SMALL " + name + " before deadline pad occupants west=" + westOccupants
                        + " proposed=" + box + " armour=" + armourOccupants + " observer=" + level.players().getFirst().position());
                repair.service(level, site, due);
                long serviced = due;
                if (!armourOccupants.isEmpty() && armourOccupants.stream()
                        .allMatch(e -> e instanceof ItemEntity || e instanceof ExperienceOrb)) {
                    var westAtDue = asset(level, "pickup_west");
                    check(!westAtDue.getUUID().equals(capturedId) && westAtDue.isAlive() && !westAtDue.isWrecked(),
                            "clear pickup restocked at deadline");
                    check(armourId.equals(site.assets.get("yx100")) && site.lostAssets.containsKey(armourId)
                            && level.getEntity(armourId) == null && level.noCollision(probe, box)
                            && armourOccupants.stream().allMatch(e -> e.isAlive() && box.intersects(e.getBoundingBox()))
                            && level.getEntitiesOfClass(VehicleEntity.class, box, v -> v.getType() == wreck.getType()
                                    && v.isAlive() && !v.isWrecked()).isEmpty(), "armour safely deferred for loose drops");
                    armourOccupants.forEach(e -> e.discard());
                    repair.service(level, site, due + 19);
                    check(armourId.equals(site.assets.get("yx100")), "armour retry cadence");
                    serviced = due + 20;
                    repair.service(level, site, serviced);
                    check(asset(level, "pickup_west") == westAtDue, "pickup stable after armour retry");
                }
                System.out.println("SMALL " + name + " after deadline slots west=" + site.assets.get("pickup_west")
                        + " armour=" + site.assets.get("yx100"));
                captureReadiness(level, "after deadline service");
                var fresh = asset(level, "pickup_west");
                var armour = asset(level, "yx100");
                check(level.getEntity(captured.getUUID()) == captured && captured.isAlive() && !captured.isWrecked(),
                        "captured pickup retained");
                check(!fresh.getUUID().equals(capturedId) && fresh.getType() == captured.getType()
                        && fresh.isAlive() && !fresh.isWrecked()
                        && !armour.getUUID().equals(armourId) && armour.getType() == wreck.getType()
                        && armour.isAlive() && !armour.isWrecked(), "quiet restock");
                repair.service(level, site, serviced + 20);
                assertSingleReplacement(level, "pickup_west", fresh);
                assertSingleReplacement(level, "yx100", armour);
                check(level.getEntity(capturedId) == captured && captured.isAlive() && !captured.isWrecked(),
                        "captured pickup retained after retry");
                System.out.println("SMALL " + name + " restock deadline=" + due + " original=" + captured.getUUID()
                        + " originalHull=" + captured.vehicleHealth() + " replacement=" + fresh.getUUID());
            });
        }

        void assertSingleReplacement(ServerLevel level, String key, VehicleEntity replacement) {
            var live = level.getEntitiesOfClass(VehicleEntity.class, replacement.getBoundingBox(),
                    v -> v.getType() == replacement.getType() && v.isAlive() && !v.isWrecked());
            check(asset(level, key) == replacement && live.equals(List.of(replacement)),
                    "single stable replacement " + key + " found=" + live);
        }

        void captureReadiness(ServerLevel level, String stage) {
            for (var vehicle : List.of(captured, parkedArmour)) {
                var position = vehicle.blockPosition();
                System.out.println("SMALL " + name + " " + stage + " tick=" + level.getGameTime()
                        + " observer=" + level.players().getFirst().position() + " uuid=" + vehicle.getUUID()
                        + " chunk=" + vehicle.chunkPosition() + " blockReady=" + level.hasChunkAt(position)
                        + " entitiesReady=" + level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.pack(position))
                        + " resolved=" + (level.getEntity(vehicle.getUUID()) instanceof VehicleEntity));
            }
        }

        void captureSample(ServerLevel level, String stage, Vec3 start) {
            var slot = site.assets.get("pickup_west");
            var nearby = level.getEntities(captured, captured.getBoundingBox().inflate(2),
                    entity -> entity instanceof Pillager || entity instanceof VehicleEntity);
            System.out.println("SMALL " + name + " " + stage + " slot=" + slot
                    + " resolvesOriginal=" + (slot != null && level.getEntity(slot) == captured)
                    + " yaw=" + captured.getYRot() + " displacement=" + captured.position().subtract(start)
                    + " hull=" + captured.vehicleHealth() + " energy=" + captured.vehicleEnergy()
                    + " engineDamaged=" + captured.isEngineDamaged() + " startupHolding=" + captured.groundStartupHolding()
                    + " wrecked=" + captured.isWrecked() + " crew=" + captured.getPassengers()
                    + " clear=" + level.noCollision(captured, captured.getBoundingBox())
                    + " nearby=" + nearby.stream().map(entity -> entity.getType() + "@" + entity.position()).toList());
        }

        String summary() {
            return "boarded=" + boarded + " moved=" + moved + " crossed=" + crossed + " minGap=" + gap
                    + " recalled=" + recalled + " contact=" + contact + " home=" + home + " chase=" + positions;
        }
    }
}
