package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.client.VehicleFeel;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Captures pickup truck (all 4 variants) front, side, and rear lamp/lens alignment under Photon:
 * parked (idle, braking, reversing) and moving/turning/braking with active body suspension roll/pitch.
 */
public class PickupLightsVerifyClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("weather clear");
            server.runCommand("time set midnight");
            server.runCommand("gamemode spectator @a");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
                mc.gui.getChat().clearMessages(true);
            });

            Object[][] variants = {
                    {"pickup", ModEntities.PICKUP.get()},
                    {"pickup_hmg", ModEntities.PICKUP_HMG.get()},
                    {"pickup_rocket", ModEntities.PICKUP_ROCKET.get()},
                    {"pickup_tow", ModEntities.PICKUP_TOW.get()}
            };

            for (Object[] entry : variants) {
                String name = (String) entry[0];
                @SuppressWarnings("unchecked")
                EntityType<? extends VehicleEntity> type = (EntityType<? extends VehicleEntity>) entry[1];
                int id = spawnCrewed(server, type, 0.5D, G, 0.5D, 180.0F);
                context.waitTicks(15);

                // Front view (vehicle faces -Z because yaw=180)
                lookAt(context, server, new Vec3(0.5D, G + 1.0D, -7.0D), new Vec3(0.5D, G + 0.85D, -2.5D));
                context.waitTicks(10);
                context.takeScreenshot("pickup_lights_" + name + "_front_parked");

                // Side three-quarter front view
                lookAt(context, server, new Vec3(4.5D, G + 1.1D, -4.8D), new Vec3(0.5D, G + 0.85D, -1.0D));
                context.waitTicks(8);
                context.takeScreenshot("pickup_lights_" + name + "_side_parked");

                // Rear view (idle)
                lookAt(context, server, new Vec3(0.5D, G + 1.0D, 6.8D), new Vec3(0.5D, G + 0.85D, 2.0D));
                context.waitTicks(8);
                context.takeScreenshot("pickup_lights_" + name + "_rear_idle");

                if (name.equals("pickup")) {
                    captureBrakeAndMoving(context, server, id, name);
                }

                // Reversing shot from rear
                server.runOnServer(s -> s.overworld().getEntity(id).snapTo(0.5D, G, 0.5D, 180.0F, 0.0F));
                lookAt(context, server, new Vec3(0.5D, G + 1.0D, 6.8D), new Vec3(0.5D, G + 0.85D, 2.0D));
                for (int t = 0; t < 12; t++) {
                    server.runOnServer(s -> {
                        var v = s.overworld().getEntity(id);
                        v.snapTo(v.getX(), G, v.getZ() + 0.10D, 180.0F, 0.0F);
                    });
                    context.waitTick();
                }
                context.takeScreenshot("pickup_lights_" + name + "_rear_reverse");

                server.runOnServer(s -> {
                    var v = s.overworld().getEntity(id);
                    if (v != null) {
                        v.getPassengers().forEach(p -> p.discard());
                        v.discard();
                    }
                });
                context.waitTicks(5);
            }

            context.runOnClient(mc -> mc.options.hideGui = false);
        }
        LOG.info("[pickup-lights] COMPLETE");
    }

    private static void captureBrakeAndMoving(ClientGameTestContext context, TestServerContext server, int id, String name) {
        // Hard forward drive, then turn + brake to trigger strong VehicleFeel body roll + brake dive
        double x = 0.5D, z = 0.5D;
        float yaw = 180.0F;
        for (int t = 0; t < 26; t++) {
            double speed = t < 16 ? 0.55D : Math.max(0.05D, 0.55D - (t - 16) * 0.09D);
            if (t >= 8) {
                yaw += 4.5F;
            }
            double rad = Math.toRadians(yaw);
            x += -Math.sin(rad) * speed;
            z += Math.cos(rad) * speed;
            double fx = x, fz = z;
            float fyaw = yaw;
            server.runOnServer(s -> s.overworld().getEntity(id).snapTo(fx, G, fz, fyaw, 0.0F));
            context.waitTick();
            if (t == 18) {
                Vec3 pos = new Vec3(fx, G, fz);
                Vec3 forward = new Vec3(-Math.sin(rad), 0.0D, Math.cos(rad));
                Vec3 right = new Vec3(-Math.cos(rad), 0.0D, -Math.sin(rad));
                lookAt(context, server, pos.add(forward.scale(5.6D)).add(right.scale(2.4D)).add(0.0D, 1.05D, 0.0D),
                        pos.add(forward.scale(2.2D)).add(0.0D, 0.85D, 0.0D));
            } else if (t == 19) {
                float[] feel = context.computeOnClient(mc -> {
                    VehicleEntity v = (VehicleEntity) mc.level.getEntity(id);
                    return new float[] {VehicleFeel.pitch(v, 0.0F), VehicleFeel.roll(v, 0.0F), VehicleFeel.lift(v, 0.0F)};
                });
                LOG.info("[pickup-lights] moving {} front t={} feel pitch={} roll={} lift={}", name, t, feel[0], feel[1], feel[2]);
                context.takeScreenshot("pickup_lights_" + name + "_moving_front");

                Vec3 pos = new Vec3(fx, G, fz);
                Vec3 forward = new Vec3(-Math.sin(rad), 0.0D, Math.cos(rad));
                Vec3 right = new Vec3(-Math.cos(rad), 0.0D, -Math.sin(rad));
                lookAt(context, server, pos.add(forward.scale(-4.8D)).add(right.scale(2.2D)).add(0.0D, 1.05D, 0.0D),
                        pos.add(forward.scale(-1.5D)).add(0.0D, 0.85D, 0.0D));
            } else if (t == 21) {
                float[] feel = context.computeOnClient(mc -> {
                    VehicleEntity v = (VehicleEntity) mc.level.getEntity(id);
                    return new float[] {VehicleFeel.pitch(v, 0.0F), VehicleFeel.roll(v, 0.0F), VehicleFeel.lift(v, 0.0F)};
                });
                LOG.info("[pickup-lights] moving {} rear t={} feel pitch={} roll={} lift={}", name, t, feel[0], feel[1], feel[2]);
                context.takeScreenshot("pickup_lights_" + name + "_moving_rear");
                break;
            }
        }
    }

    private static int spawnCrewed(TestServerContext server, EntityType<? extends VehicleEntity> type, double x, double y, double z, float yaw) {
        return server.computeOnServer(s -> {
            var level = s.overworld();
            VehicleEntity vehicle = type.create(level, EntitySpawnReason.COMMAND);
            vehicle.snapTo(x, y, z, yaw, 0.0F);
            vehicle.addEnergy(vehicle.maxVehicleEnergy());
            level.addFreshEntity(vehicle);
            var driver = EntityType.HUSK.create(level, EntitySpawnReason.COMMAND);
            driver.setNoAi(true);
            driver.setSilent(true);
            driver.snapTo(x, y, z, 0, 0);
            level.addFreshEntity(driver);
            driver.addTag(ttv.migami.jeg.vehicle.ai.EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
            driver.startRiding(vehicle, true, true);
            return vehicle.getId();
        });
    }

    private static void lookAt(ClientGameTestContext context, TestServerContext server, Vec3 cam, Vec3 target) {
        Vec3 d = target.subtract(cam);
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        server.runCommand(String.format(java.util.Locale.ROOT, "tp @a %.3f %.3f %.3f %.2f %.2f",
                cam.x, cam.y - 1.62D, cam.z, yaw, pitch));
        context.runOnClient(mc -> {
            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.player.yRotO = yaw;
            mc.player.xRotO = pitch;
            mc.gui.getChat().clearMessages(true);
        });
    }
}
