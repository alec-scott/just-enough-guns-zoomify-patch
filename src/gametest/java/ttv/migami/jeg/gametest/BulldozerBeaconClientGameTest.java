package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.client.render.AircraftLights;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The BD-40's amber beacon flashes on its roof dome (the player's report, 2026-12-08: the flash sat on the empty other
 * side of the cab roof from the dome). A crewed BD-40 at three yaws, shot at the peak of a pulse from an oblique overhead
 * view on each side of the cab, by night and by day.
 */
public class BulldozerBeaconClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;
    private static final float[] YAWS = {180.0F, 90.0F, 315.0F};

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamemode spectator @a");
            server.runCommand("time set midnight");
            server.runCommand("tp @a 0.5 -55 -6 0 30");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
            });
            context.waitTicks(10);
            String[] times = {"midnight", "noon"};
            for (String time : times) {
                server.runCommand("time set " + time);
                for (float yaw : YAWS) {
                    int id = this.spawn(server, yaw);
                    context.waitTicks(60);
                    // Over the cab's rear-left and rear-right corners (the dome is at the rear left), 3.5 blocks out.
                    for (int side = -1; side <= 1; side += 2) {
                        double rad = Math.toRadians(yaw);
                        // Vehicle forward (-Z in model) in world: MC yaw 0 faces +Z.
                        double fx = -Math.sin(rad), fz = Math.cos(rad);
                        double rx = -fz, rz = fx;
                        double cx = 0.5D + 0.9D * -fx, cz = 6.5D + 0.9D * -fz;
                        double ex = cx - 2.6D * fx + side * 2.6D * rx, ez = cz - 2.6D * fz + side * 2.6D * rz;
                        server.runCommand(String.format(java.util.Locale.ROOT, "tp @a %.2f %.2f %.2f facing %.2f %.2f %.2f",
                                ex, G + 6.4D, ez, cx, G + 3.0D, cz));
                        context.waitTicks(5);
                        this.waitForPulse(context, server, id);
                        context.takeScreenshot(String.format(java.util.Locale.ROOT, "bd40_beacon_%s_yaw%d_%s", time, (int) yaw,
                                side < 0 ? "left" : "right"));
                        server.runCommand("tick unfreeze");
                    }
                    server.runOnServer(s -> {
                        var e = s.overworld().getEntity(id);
                        if (e != null) {
                            e.getPassengers().forEach(p -> p.discard());
                            e.discard();
                        }
                    });
                    context.waitTicks(5);
                }
            }
        }
        LOGGER.info("[bd40-beacon] COMPLETE");
    }

    private int spawn(TestServerContext server, float yaw) {
        return server.computeOnServer(s -> {
            var level = s.overworld();
            VehicleEntity dozer = ModEntities.BULLDOZER.get().create(level, EntitySpawnReason.COMMAND);
            dozer.snapTo(0.5D, G, 6.5D, yaw, 0.0F);
            dozer.addEnergy(dozer.maxVehicleEnergy());
            level.addFreshEntity(dozer);
            var driver = EntityType.HUSK.create(level, EntitySpawnReason.COMMAND);
            driver.setNoAi(true);
            driver.setSilent(true);
            driver.snapTo(dozer.getX(), dozer.getY(), dozer.getZ(), 0, 0);
            level.addFreshEntity(driver);
            driver.addTag(ttv.migami.jeg.vehicle.ai.EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
            driver.startRiding(dozer, true, true);
            return dozer.getId();
        });
    }

    /** Freezes the game and steps it to the brightest tick of the beacon's 24-tick cycle; logs the level and position. */
    private void waitForPulse(ClientGameTestContext context, TestServerContext server, int id) {
        server.runCommand("tick freeze");
        context.waitTicks(2);
        float[] best = context.computeOnClient(mc -> {
            VehicleEntity dozer = (VehicleEntity) mc.level.getEntity(id);
            for (AircraftLights.PointLight light : AircraftLights.forVehicle(dozer).lights()) {
                if (light.kind() == AircraftLights.Kind.BEACON) {
                    long now = mc.level.getGameTime();
                    float top = -1;
                    int at = 0;
                    for (int k = 1; k <= 24; k++) {
                        float level = AircraftLights.flash(dozer, light, (now + k) / 20.0F, AircraftLights.seed(dozer));
                        if (level > top) {
                            top = level;
                            at = k;
                        }
                    }
                    return new float[]{at, top, light.x(), AircraftLights.isPowered(dozer) ? 1 : 0};
                }
            }
            return new float[]{0, 0, 0, 0};
        });
        server.runCommand("tick step " + (int) best[0]);
        context.waitTicks((int) best[0] + 4);
        LOGGER.info("[bd40-beacon] stepped {} to flash {} at render x {} powered {}", (int) best[0], best[1], best[2], best[3]);
        if (best[3] <= 0) {
            throw new AssertionError("the crewed BD-40 is not powered");
        }
        if (best[2] > 0) {
            throw new AssertionError("the BD-40 beacon is at render x " + best[2] + "; its dome is at -7.8");
        }
    }
}
