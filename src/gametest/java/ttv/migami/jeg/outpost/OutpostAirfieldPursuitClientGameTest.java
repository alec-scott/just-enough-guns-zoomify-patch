package ttv.migami.jeg.outpost;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class OutpostAirfieldPursuitClientGameTest implements FabricClientGameTest {
    private final int[] exit = new int[3];
    private final boolean[] parked = new boolean[3];
    private final double[] closest = new double[3];
    private final float[] yawError = new float[3];
    private long start;
    private int nextLog;
    private Map<String, UUID> assets;

    @Override
    public void runTest(ClientGameTestContext context) {
        eastTank(context);
        if (Boolean.getBoolean("jeg.eastTankOnly")) return;
        var failures = new java.util.ArrayList<String>();
        for (String name : new String[]{"airfield", "field"}) {
            try (var world = context.worldBuilder().create()) {
                var server = world.getServer();
                server.runCommand("gamemode creative @a");
                server.runCommand("difficulty normal");
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("forceload add -48 -112 48 32");
                server.runCommand("time set noon");
                server.runCommand("effect give @a minecraft:resistance infinite 255 true");
                server.runCommand("tp @a 0.5 -60 0.5 180 0");
                context.waitTicks(40);
                server.runCommand("execute as @p at @s run jeg outpost demo " + name);
                server.runCommand("gamerule spawn_mobs true");
                context.waitTicks(40);
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("tp @a 15.5 -60 -2.5 180 0");
                assets = server.computeOnServer(s -> Map.copyOf(site(s.overworld()).assets));
                server.runCommand("gamemode survival @a");
                server.runCommand("execute as @p at @s run jeg outpost alert");
                Arrays.fill(exit, -1);
                Arrays.fill(closest, Double.POSITIVE_INFINITY);
                Arrays.fill(parked, false);
                nextLog = 0;
                start = server.computeOnServer(s -> s.overworld().getGameTime());
                while (server.computeOnServer(s -> sample(s.overworld(), false))) context.waitTicks(10);
                if (!Arrays.stream(exit).allMatch(t -> t >= 0 && t <= 600) || Arrays.stream(closest).anyMatch(d -> d > 24))
                    failures.add(name + " exit ticks " + Arrays.toString(exit) + " distances " + Arrays.toString(closest));
                server.runCommand("tp @a 0.5 -60 30.5");
                nextLog = 0;
                start = server.computeOnServer(s -> s.overworld().getGameTime());
                while (server.computeOnServer(s -> sample(s.overworld(), true))) context.waitTicks(10);
                server.runOnServer(s -> assets.forEach((key, id) -> {
                    var entity = s.overworld().getEntity(id);
                    check(id.equals(site(s.overworld()).assets.get(key)) && entity != null && entity.isAlive()
                            && (!(entity instanceof VehicleEntity vehicle) || !vehicle.isWrecked()), "lost asset " + key);
                }));
                if (!(parked[0] && parked[1] && parked[2])) failures.add(name + " parked " + Arrays.toString(parked));
                LoggerFactory.getLogger("jeg-gametest").info("YARD RESULT {} exit={} closest={} parked={} yawError={}",
                        name, Arrays.toString(exit), Arrays.toString(closest), Arrays.toString(parked), Arrays.toString(yawError));
                if (name.equals("field")) clearTowShot(context, server, assets.get("pickup_west"));
            }
        }
        check(failures.isEmpty(), failures.toString());
    }

    private static void clearTowShot(ClientGameTestContext context, TestServerContext server, UUID id) {
        int before = server.computeOnServer(s -> {
            var tow = (VehicleEntity) s.overworld().getEntity(id);
            check(tow.getType() == ModEntities.PICKUP_TOW.get(), "west TOW missing");
            return tow.outpostCrewShots();
        });
        server.runCommand("tp @a -17.5 -60 -33.5 0 0");
        for (int ticks = 0; ticks < 300; ticks += 5) {
            context.waitTicks(5);
            if (server.computeOnServer(s -> {
                var tow = (VehicleEntity) s.overworld().getEntity(id);
                if (tow.outpostCrewShots() <= before) return false;
                check(tow.getPassengers().size() == 1 && tow.getControllingPassenger() instanceof Pillager driver
                        && driver.isAlive(), "unsafe TOW crew");
                LoggerFactory.getLogger("jeg-gametest").info("TOW clear shot {} -> {} at {}", before,
                        tow.outpostCrewShots(), tow.position());
                return true;
            })) return;
        }
        throw new AssertionError("west TOW failed to fire down clear lane");
    }

    private static void eastTank(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("forceload add -48 -112 64 48");
            server.runCommand("time set noon");
            server.runCommand("effect give @a minecraft:resistance infinite 4 true");
            server.runCommand("tp @a 0.5 -60 0.5 180 0");
            context.waitTicks(40);
            server.runCommand("execute as @p at @s run jeg outpost demo airfield");
            server.runCommand("gamerule spawn_mobs true");
            context.waitTicks(40);
            server.runCommand("gamerule spawn_mobs false");
            var assets = server.computeOnServer(s -> Map.copyOf(site(s.overworld()).assets));
            var id = assets.get("truck_east");
            server.runOnServer(s -> {
                var level = s.overworld();
                var tank = (VehicleEntity) level.getEntity(id);
                check(tank != null && tank.getType() == ModEntities.YX100.get() && !tank.isVehicle()
                        && tank.vehicleEnergy() > 0 && tank.vehicleEnergy() == tank.maxVehicleEnergy()
                        && tank.vehicleWeaponSlotAmmo(0) > 0 && tank.vehicleWeaponSlotAmmo(1) > 0
                        && tank.position().distanceTo(site(level).at(56, 1, 28).getBottomCenter()) < .5,
                        "east tank deployment");
            });
            server.runCommand("tp @a 32.5 -60 1.5 180 0");
            server.runCommand("gamemode survival @a");
            for (boolean returning : new boolean[]{false, true}) {
                if (returning) server.runCommand("tp @a 0.5 -60 33.5");
                long start = server.computeOnServer(s -> s.overworld().getGameTime());
                int nextLog = 0;
                while (true) {
                    int logAt = nextLog;
                    int elapsed = server.computeOnServer(s -> {
                        var level = s.overworld();
                        var tank = (VehicleEntity) level.getEntity(id);
                        var site = site(level);
                        check(assets.equals(site.assets) && tank != null && !tank.isWrecked(), "lost fleet");
                        var player = level.players().getFirst();
                        var pad = site.at(56, 1, 28).getBottomCenter();
                        int ticks = (int) (level.getGameTime() - start);
                        check(!tank.getBoundingBox().intersects(player.getBoundingBox()), "tank hit player");
                        if (tank.isVehicle()) check(tank.getControllingPassenger() instanceof Pillager, "driver");
                        boolean done = returning ? !tank.isVehicle() && tank.position().distanceTo(pad) < 1.5
                                && tank.getDeltaMovement().horizontalDistance() < .05
                                : tank.isVehicle() && tank.getZ() - site.origin.getZ() > 48
                                && tank.distanceTo(player) < 16 && tank.outpostCrewShots() > 0;
                        if (done || ticks >= logAt) LoggerFactory.getLogger("jeg-gametest").info(
                                "TANK {} ticks={} pos={} yaw={} turret={} shots={} done={} {}",
                                returning ? "IN" : "OUT", ticks, tank.position(), tank.getYRot(), tank.turretYaw(),
                                tank.outpostCrewShots(), done, OutpostResponse.routeStatus(tank));
                        check(!returning || tank.isVehicle() || tank.position().distanceTo(pad) < 1.5,
                                "tank abandoned at " + tank.position());
                        check(ticks <= (returning ? 900 : 600), "east tank " + (returning ? "return" : "departure"));
                        return done ? -1 : ticks;
                    });
                    if (elapsed < 0) break;
                    if (elapsed >= nextLog) nextLog += returning && elapsed < 30 ? 10 : 60;
                    context.waitTicks(5);
                }
            }
            server.runCommand("gamemode creative @a");
            server.runCommand("forceload remove -48 -112 64 48");
            server.runCommand("tp @a 800 -60 800");
            awaitTank(context, server, id, false);
            server.runCommand("tp @a 35.5 -60 -35.5 0 0");
            awaitTank(context, server, id, true);
            context.waitTicks(10);
            server.runOnServer(s -> {
                var level = s.overworld();
                var tank = (VehicleEntity) level.getEntity(id);
                var player = level.players().getFirst();
                check(assets.equals(site(level).assets) && !tank.isVehicle() && tank.getType() == ModEntities.YX100.get()
                        && tank.entityTags().contains("jeg_outpost_vehicle") && tank.vehicleEnergy() > 0
                        && tank.vehicleWeaponSlotAmmo(0) > 0 && tank.vehicleWeaponSlotAmmo(1) > 0,
                        "east tank reloaded");
                player.setGameMode(GameType.SURVIVAL);
                tank.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
                check(tank.getControllingPassenger() == player, "east tank player driver");
            });
            context.waitFor(mc -> mc.player.getVehicle() instanceof VehicleEntity v && v.getUUID().equals(id));
            context.getInput().holdKey(options -> options.keyUp);
            try {
                for (int i = 0; i < 40; i++) {
                    context.waitTicks(5);
                    if (server.computeOnServer(s -> site(s.overworld()).lostAssets.containsKey(id))) break;
                }
            } finally {
                context.getInput().releaseKey(options -> options.keyUp);
            }
            server.runOnServer(s -> {
                var level = s.overworld();
                var tank = (VehicleEntity) level.getEntity(id);
                check(tank.getControllingPassenger() == level.players().getFirst()
                        && Boolean.TRUE.equals(site(level).lostAssets.get(id))
                        && !tank.entityTags().contains("jeg_outpost_vehicle"), "east tank player drive");
                LoggerFactory.getLogger("jeg-gametest").info("TANK PLAYER captured pos={} energy={}", tank.position(), tank.vehicleEnergy());
            });
        }
    }

    private static void awaitTank(ClientGameTestContext context, TestServerContext server, UUID id, boolean loaded) {
        for (int i = 0; i < 160; i++) {
            if (server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                check(id.equals(site(level).assets.get("truck_east")) && !site(level).lostAssets.containsKey(id),
                        "tank slot changed");
                var entity = level.getEntity(id);
                return loaded ? entity instanceof VehicleEntity tank && tank.onGround() : entity == null;
            })) {
                LoggerFactory.getLogger("jeg-gametest").info("TANK loaded={} id={}", loaded, id);
                return;
            }
            context.waitTicks(4);
        }
        throw new AssertionError("tank chunk load state " + loaded);
    }

    private static Site site(ServerLevel level) {
        Site site = OutpostSites.get(level).all.get(new BlockPos(-24, -61, -64));
        check(site != null && site.staffed, "demo missing");
        return site;
    }

    private boolean sample(ServerLevel level, boolean returning) {
        Site site = site(level);
        int ticks = (int) (level.getGameTime() - start);
        StringBuilder line = new StringBuilder();
        int shots = 0;
        int i = 0;
        for (var bay : OutpostDrivers.BAYS) {
            var id = site.assets.get(bay.key());
            check(id != null && level.getEntity(id) instanceof VehicleEntity, "missing " + bay.key());
            var vehicle = (VehicleEntity) level.getEntity(id);
            check(vehicle.isAlive() && !vehicle.isWrecked(), "lost " + bay.key());
            double x = vehicle.getX() - site.origin.getX(), z = vehicle.getZ() - site.origin.getZ();
            line.append(String.format(Locale.ROOT, " %s %.1f,%.1f @%.0f", bay.key(), x, z, vehicle.getYRot()));
            int crew = vehicle.getPassengers().size();
            check(crew == 0 || crew == 1 && vehicle.getControllingPassenger() instanceof Pillager driver
                    && driver.isAlive(), "unsafe crew " + bay.key());
            shots += vehicle.outpostCrewShots();
            line.append(" crew=").append(crew).append(" shots=").append(vehicle.outpostCrewShots())
                    .append(" ").append(OutpostResponse.routeStatus(vehicle));
            if (!returning) {
                if (z >= 48 && exit[i] < 0 && vehicle.isVehicle()) {
                    check(x >= 21 && x <= 28, "missed south gate " + bay.key());
                    exit[i] = ticks;
                }
                closest[i] = Math.min(closest[i], vehicle.distanceTo(level.players().getFirst()));
                check(exit[i] < 0 || crew == 1, "released before recall " + line);
            } else {
                float parkedYaw = site.rotation.ordinal() * 90F + (bay.direction() < 0 ? 180F : 0F);
                yawError[i] = Math.abs(Mth.wrapDegrees(vehicle.getYRot() - parkedYaw));
                parked[i] = !vehicle.isVehicle() && vehicle.position().distanceTo(bay.home(site)) <= 1 && yawError[i] <= 10
                        && vehicle.getDeltaMovement().horizontalDistance() < .05;
            }
            i++;
        }
        boolean more = returning ? ticks < 1310 && !(parked[0] && parked[1] && parked[2])
                && (ticks < 20 || !OutpostResponse.status(site).isEmpty())
                : ticks < 600 && (Arrays.stream(closest).anyMatch(d -> d > 24) || Arrays.stream(exit).anyMatch(t -> t < 0));
        if (ticks >= nextLog || !more) {
            LoggerFactory.getLogger("jeg-gametest").info("YARD {} {} {}", returning ? "IN" : "OUT", ticks, line);
            nextLog += 50;
        }
        if (!returning && !more) check(shots > 0, "convoy never fired " + line);
        return more;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
