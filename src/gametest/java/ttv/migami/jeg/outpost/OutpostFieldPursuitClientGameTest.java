package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * A Survival player sits in a pickup on open ground beyond the gate and the apron. The crews must leave by the gate,
 * follow over open ground and close on it. The player is then made Creative and moved out of reach, and every crew
 * vehicle must drive home on its own and park in its bay.
 */
public final class OutpostFieldPursuitClientGameTest implements FabricClientGameTest {
    private double bestGap, farthestSouth, lastGap;
    private boolean sawField, sawFieldReturn, closing;

    @Override
    public void runTest(ClientGameTestContext context) {
        var failures = new ArrayList<String>();
        for (String variant : new String[]{"field", "airfield"}) {
            if (System.getProperty("jeg.field.only") == null) try (var world = context.worldBuilder().create()) {
                var server = world.getServer();
                server.runCommand("gamemode creative @a");
                server.runCommand("difficulty normal");
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("forceload add -96 -144 143 79");
                server.runCommand("time set noon");
                server.runCommand("tp @a 0.5 -60 0.5 180 0");
                context.waitTicks(40);
                server.runCommand("execute as @p at @s run jeg outpost demo " + variant);
                server.runCommand("gamerule spawn_mobs true");
                context.waitTicks(40);
                server.runCommand("gamerule spawn_mobs false");
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var pickup = ModEntities.PICKUP.get().create(level, EntitySpawnReason.COMMAND);
                    pickup.snapTo(new BlockPos(-30, -60, 12), 270F, 0);
                    pickup.refreshDimensions();
                    level.addFreshEntity(pickup);
                });
                context.waitTicks(10);
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var player = level.players().getFirst();
                    player.setGameMode(GameType.SURVIVAL);
                    var pickup = level.getEntitiesOfClass(VehicleEntity.class, new AABB(-34, -64, 8, -26, -56, 16)).getFirst();
                    if (!player.startRiding(pickup)) throw new AssertionError("could not board");
                    pickup.setInvulnerable(true);
                });
                server.runCommand("effect give @a minecraft:resistance infinite 5 true");
                server.runCommand("effect give @a minecraft:regeneration infinite 5 true");
                bestGap = lastGap = Double.MAX_VALUE;
                farthestSouth = -1000;
                sawField = sawFieldReturn = closing = false;
                for (int t = 0; t < 2400 && !(closing && sawField && bestGap < 14); t += 20) {
                    context.waitTicks(20);
                    sample(server, variant, t);
                }
                boolean closed = closing && sawField && bestGap < 14;
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var player = level.players().getFirst();
                    var ride = player.getVehicle();
                    player.stopRiding();
                    player.setGameMode(GameType.CREATIVE);
                    player.teleportTo(100.5, -60, 12.5);
                    if (ride != null) ride.discard();
                });
                for (int t = 0; t < 400; t += 20) {
                    context.waitTicks(20);
                    sample(server, variant, 5000 + t);
                }
                for (int t = 0; t < 1800 && !server.computeOnServer(s -> homeAndParked(s.overworld())); t += 20) {
                    context.waitTicks(20);
                    if (t % 100 == 0) sample(server, variant, 7000 + t);
                }
                boolean home = server.computeOnServer(s -> homeAndParked(s.overworld()));
                boolean departed = false;
                if (home) {
                    server.runOnServer(s -> {
                        var level = s.overworld();
                        var player = level.players().getFirst();
                        player.teleportTo(-29.5, -60, 12.5);
                        var pickup = ModEntities.PICKUP.get().create(level, EntitySpawnReason.COMMAND);
                        pickup.snapTo(new BlockPos(-30, -60, 12), 270F, 0);
                        pickup.refreshDimensions();
                        level.addFreshEntity(pickup);
                        pickup.setInvulnerable(true);
                        player.setGameMode(GameType.SURVIVAL);
                        player.startRiding(pickup);
                    });
                    for (int t = 0; t < 1200 && !departed; t += 20) {
                        context.waitTicks(20);
                        departed = server.computeOnServer(s -> {
                            var level = s.overworld();
                            var site = site(level);
                            for (var bay : OutpostDrivers.BAYS) {
                                var id = site.assets.get(bay.key());
                                if (id != null && level.getEntity(id) instanceof VehicleEntity v && v.isVehicle()
                                        && OutpostPursuit.outsideApron(site, v.blockPosition())) return true;
                            }
                            return false;
                        });
                    }
                }
                LoggerFactory.getLogger("jeg-gametest").info("FIELD RESULT {} closed={} bestGap={} farthestSouth={} sawField={} sawFieldReturn={} home={} departed={}",
                        variant, closed, String.format(Locale.ROOT, "%.1f", bestGap),
                        String.format(Locale.ROOT, "%.1f", farthestSouth), sawField, sawFieldReturn, home, departed);
                if (!closed || !home || !departed) failures.add(variant + " closed=" + closed + " field=" + sawField + " home=" + home + " departed=" + departed
                        + " bestGap=" + bestGap + " south=" + farthestSouth);
            }
            try (var world = context.worldBuilder().create()) {
                var server = world.getServer();
                server.runCommand("gamemode creative @a");
                server.runCommand("difficulty normal");
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("forceload add -96 -144 143 79");
                server.runCommand("time set noon");
                server.runCommand("tp @a 0.5 -60 0.5 180 0");
                context.waitTicks(40);
                server.runCommand("execute as @p at @s run jeg outpost demo " + variant);
                server.runCommand("gamerule spawn_mobs true");
                context.waitTicks(40);
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("effect give @a minecraft:resistance infinite 5 true");
                if ("creative".equals(System.getProperty("jeg.field.only"))) {
                    if (!creativeIgnored(context, server, variant)) failures.add(variant + " crew left for a Creative player");
                } else if (!transition(context, server, variant)) failures.add(variant + " apron transition failed");
            }
        }
        if (!failures.isEmpty()) throw new AssertionError(failures.toString());
    }

    /**
     * The Survival player parks in the gate approach (local z 52) until a crew is driving toward it, then drives on to open
     * ground (z 72). A crew that began its chase inside the yard must follow through the gate and past the apron.
     */
    private boolean transition(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                               String variant) {
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = site(level);
            var player = level.players().getFirst();
            player.stopRiding();
            player.setGameMode(GameType.CREATIVE);
            BlockPos at = site.at(24, 1, 52);
            player.teleportTo(at.getX() + .5, -60, at.getZ() + .5);
            var pickup = ModEntities.PICKUP.get().create(level, EntitySpawnReason.COMMAND);
            pickup.snapTo(new BlockPos(at.getX(), -60, at.getZ()), 0F, 0);
            pickup.refreshDimensions();
            level.addFreshEntity(pickup);
            pickup.setInvulnerable(true);
            player.setGameMode(GameType.SURVIVAL);
            player.startRiding(pickup);
        });
        boolean engaged = false;
        for (int t = 0; t < 600 && !engaged; t += 20) {
            context.waitTicks(20);
            engaged = server.computeOnServer(s -> crewDriving(s.overworld()));
        }
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = site(level);
            var ride = level.players().getFirst().getRootVehicle();
            BlockPos at = site.at(24, 1, 72);
            ride.teleportTo(at.getX() + .5, -60, at.getZ() + .5);
        });
        boolean followed = false;
        for (int t = 0; t < 1200 && !followed; t += 20) {
            context.waitTicks(20);
            followed = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                for (var bay : OutpostDrivers.BAYS) {
                    var id = site.assets.get(bay.key());
                    if (id != null && level.getEntity(id) instanceof VehicleEntity v && v.isVehicle()
                            && OutpostPursuit.outsideApron(site, v.blockPosition())) return true;
                }
                return false;
            });
            if (t % 100 == 0) sample(server, variant, 9000 + t);
        }
        LoggerFactory.getLogger("jeg-gametest").info("FIELD TRANSITION {} engaged={} followed={}", variant, engaged, followed);
        return engaged && followed;
    }

    /** Negative control: a Creative player in a pickup just beyond the gate draws no vehicle out. */
    private boolean creativeIgnored(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
                                    String variant) {
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = site(level);
            var player = level.players().getFirst();
            BlockPos at = site.at(24, 1, 58);
            player.teleportTo(at.getX() + .5, -60, at.getZ() + .5);
            var pickup = ModEntities.PICKUP.get().create(level, EntitySpawnReason.COMMAND);
            pickup.snapTo(new BlockPos(at.getX(), -60, at.getZ()), 0F, 0);
            pickup.refreshDimensions();
            level.addFreshEntity(pickup);
            player.startRiding(pickup);
        });
        boolean moved = false;
        for (int t = 0; t < 600 && !moved; t += 20) {
            context.waitTicks(20);
            moved = server.computeOnServer(s -> crewDriving(s.overworld()));
        }
        LoggerFactory.getLogger("jeg-gametest").info("FIELD CREATIVE {} crewMoved={}", variant, moved);
        return !moved;
    }

    private static boolean crewDriving(ServerLevel level) {
        Site site = site(level);
        for (var bay : OutpostDrivers.BAYS) {
            var id = site.assets.get(bay.key());
            if (id != null && level.getEntity(id) instanceof VehicleEntity v && v.isVehicle()
                    && v.position().distanceTo(bay.home(site)) > 6) return true;
        }
        return false;
    }

    private static Site site(ServerLevel level) {
        Site site = OutpostSites.get(level).all.get(new BlockPos(-24, -61, -64));
        if (site == null || !site.staffed) throw new AssertionError("demo missing");
        return site;
    }

    private void sample(net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server, String variant, int tick) {
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = site(level);
            if (level.players().isEmpty()) throw new AssertionError("player died or left at tick " + tick);
            var player = level.players().getFirst();
            var line = new StringBuilder();
            double gap = Double.MAX_VALUE;
            for (var bay : OutpostDrivers.BAYS) {
                var id = site.assets.get(bay.key());
                if (id == null || !(level.getEntity(id) instanceof VehicleEntity vehicle)) continue;
                double x = vehicle.getX() - site.origin.getX(), z = vehicle.getZ() - site.origin.getZ();
                String status = OutpostResponse.routeStatus(vehicle);
                line.append(String.format(Locale.ROOT, " %s %.1f,%.1f %s", bay.key(), x, z, status));
                if (status.contains("field-return")) sawFieldReturn = true;
                else if (status.contains(" field")) sawField = true;
                if (vehicle.isVehicle() && vehicle.getZ() > -4) {
                    farthestSouth = Math.max(farthestSouth, vehicle.getZ());
                    gap = Math.min(gap, vehicle.distanceTo(player.getRootVehicle()));
                }
            }
            if (gap < Double.MAX_VALUE) {
                bestGap = Math.min(bestGap, gap);
                if (lastGap < Double.MAX_VALUE && lastGap - gap >= 2 && status(site)) closing = true;
                lastGap = gap;
            }
            LoggerFactory.getLogger("jeg-gametest").info("FIELD {} {} player={},{} gap={}{}", variant, tick,
                    String.format(Locale.ROOT, "%.1f", player.getX()), String.format(Locale.ROOT, "%.1f", player.getZ()),
                    String.format(Locale.ROOT, "%.1f", gap), line);
        });
    }

    private static boolean status(Site site) {
        return !OutpostResponse.status(site).isEmpty();
    }

    private static boolean homeAndParked(ServerLevel level) {
        Site site = site(level);
        if (!OutpostResponse.status(site).isEmpty()) return false;
        for (var bay : OutpostDrivers.BAYS) {
            var id = site.assets.get(bay.key());
            if (id == null || !(level.getEntity(id) instanceof VehicleEntity vehicle)) return false;
            if (vehicle.isVehicle() || vehicle.position().distanceTo(bay.home(site)) > 1.5) return false;
        }
        return true;
    }
}
