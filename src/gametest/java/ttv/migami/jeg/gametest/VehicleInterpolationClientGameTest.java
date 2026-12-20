package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.registries.BuiltInRegistries;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

import java.util.ArrayList;
import java.util.List;

public class VehicleInterpolationClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            var kinds = List.of("ac130", "a10", "pickup");
            for (int i = 0; i < kinds.size(); i++) {
                world.getServer().runCommand("execute at @p run summon jeg:" + kinds.get(i)
                        + " ~" + (6 + i * 10) + " ~4 ~");
            }
            context.waitTicks(30);
            context.runOnClient(mc -> {
                var vehicles = mc.level.getEntitiesOfClass(VehicleEntity.class, mc.player.getBoundingBox().inflate(100));
                var failures = new ArrayList<String>();
                for (String kind : kinds) {
                    var vehicle = vehicles.stream().filter(v -> BuiltInRegistries.ENTITY_TYPE.getKey(v.getType())
                            .getPath().equals(kind)).findFirst().orElseThrow();
                    var pilot = new net.minecraft.client.player.RemotePlayer(mc.level,
                            new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "Interpolation"));
                    pilot.startRiding(vehicle, true, true);
                    if (vehicle.getControllingPassenger() != pilot) throw new AssertionError(kind + " has no remote driver");
                    double start = vehicle.getZ();
                    double previousStep = 0;
                    double max = 0;
                    int over = 0;
                    for (int tick = 0; tick < 48; tick++) {
                        if ((tick % 2 == 0 && tick % 8 != 4) || tick % 8 == 5) {
                            int serverTick = tick - tick % 2;
                            vehicle.syncAuthoritativeState(vehicle.getX(), vehicle.getY(), start + serverTick,
                                    0, 0, 1, 0, 0, 0, false);
                        }
                        double before = vehicle.getZ();
                        vehicle.getInterpolation().interpolate();
                        double step = vehicle.getZ() - before;
                        if (tick >= 16) {
                            // Mid-tick frames on either side of a frame exactly at the boundary.
                            double residual = Math.abs(step - previousStep) * .25;
                            max = Math.max(max, residual);
                            if (residual > .05) over++;
                        }
                        previousStep = step;
                        vehicle.tickCount++;
                    }
                    if (over > 0 || vehicle.getZ() - start < 40) {
                        failures.add(kind + " " + over + "/32 over threshold, max " + max + ", travel " + (vehicle.getZ() - start));
                    }
                    checkDiscontinuities(vehicle);
                    var fresh = (VehicleEntity) vehicle.getType().create(mc.level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                    fresh.setPos(vehicle.position());
                    double spawn = fresh.getZ();
                    for (int i = 0; i < 8; i++) fresh.getInterpolation().interpolate();
                    requirePosition(fresh, spawn, "fresh entity");
                }
                if (!failures.isEmpty()) throw new AssertionError(String.join(", ", failures));
            });
        }
    }

    private static void checkDiscontinuities(VehicleEntity vehicle) {
        double origin = vehicle.getZ();
        vehicle.syncAuthoritativeState(vehicle.getX(), vehicle.getY(), origin, 0, 0, 1, 0, 0, false);
        for (int i = 0; i < 12; i++) {
            vehicle.getInterpolation().interpolate();
            requirePosition(vehicle, origin + Math.min(i + 1, 5), "packet silence");
        }
        vehicle.syncAuthoritativeState(vehicle.getX(), vehicle.getY(), vehicle.getZ(), 0, 0, 1, 0, 0, false);
        vehicle.getInterpolation().interpolate();
        double stop = vehicle.getZ() - .5;
        vehicle.syncAuthoritativeState(vehicle.getX(), vehicle.getY(), stop, 0, 0, 0, 0, 0, false);
        for (int i = 0; i < 8; i++) {
            vehicle.getInterpolation().interpolate();
            requirePosition(vehicle, stop, "hard stop");
        }
        for (boolean force : List.of(false, true)) {
            vehicle.syncAuthoritativeState(vehicle.getX(), vehicle.getY(), vehicle.getZ(), 0, 0, 1, 0, 0, false);
            vehicle.getInterpolation().interpolate();
            double destination = vehicle.getZ() + 24;
            vehicle.syncAuthoritativeState(vehicle.getX(), vehicle.getY(), destination, 0, 0, 0, 0, 0, force);
            requirePosition(vehicle, destination, "teleport");
            if (Math.abs(vehicle.getPosition(0).z - destination) > 1.0E-6) throw new AssertionError("stale render origin");
            for (int i = 0; i < 8; i++) {
                vehicle.getInterpolation().interpolate();
                requirePosition(vehicle, destination, "after teleport");
            }
        }
    }

    private static void requirePosition(VehicleEntity vehicle, double expected, String phase) {
        if (Math.abs(vehicle.getZ() - expected) > 1.0E-6) {
            throw new AssertionError(phase + " expected " + expected + " got " + vehicle.getZ());
        }
    }
}
