package ttv.migami.jeg.gametest;

import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.client.render.VehicleSlingPoints;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.ChinookSling;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Verifies that CH-47 sling lift points seat directly onto the carried vehicle's baked GeckoLib hull geometry
 * across diverse slingable vehicle models (pickup variants, LAV-150, LAV-25, PLZ-05, AH-6, bulldozer, speedboat),
 * and captures behind/side/yaw-swinging screenshots of the pickup plus a second model (AH-6).
 */
public class Ch47SlingSeatingClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("time set noon");
            server.runCommand("gamemode creative @a");
            server.runCommand("tp @p 0.5 -55 0.5 0 0");

            // 1. Quantitative hull-seating check across representative slingable vehicle models & pickup variants.
            String[] kinds = {
                    "pickup", "pickup_hmg", "pickup_tow", "pickup_rocket",
                    "lav150", "lav25", "plz05", "ah6", "bulldozer", "speedboat"
            };
            for (int i = 0; i < kinds.length; i++) {
                double x = (i - 4.5D) * 9.0D;
                server.runCommand(String.format(java.util.Locale.ROOT, "summon jeg:%s %.1f -60 12.0", kinds[i], x));
            }
            context.waitTicks(15);

            for (String kind : kinds) {
                double gap = context.computeOnClient(mc -> {
                    VehicleEntity target = findClientVehicle(mc, kind);
                    if (target == null) {
                        throw new AssertionError("Client missing vehicle " + kind);
                    }
                    List<Vec3> pts = VehicleSlingPoints.forVehicle(target);
                    double g = VehicleSlingPoints.maxHullSurfaceGap(target);
                    LOG.info("[ch47-sling-seating] {} liftPoints={} maxHullSurfaceGap={}m",
                            kind, pts, String.format(java.util.Locale.ROOT, "%.3f", g));
                    if (pts.size() != 4) {
                        throw new AssertionError(kind + " expected 4 lift points, got " + pts.size());
                    }
                    return g;
                });
                if (!Double.isFinite(gap) || gap > 0.05D) {
                    throw new AssertionError(kind + " sling lift points not seated on hull: maxHullSurfaceGap=" + gap);
                }
            }

            // 2. Hook and lift the exact pickup; capture behind, side, and yawed/swinging views.
            server.runCommand("kill @e[type=!minecraft:player]");
            server.runCommand("summon jeg:pickup 0.5 -60 10.5 {Rotation:[0f,0f]}");
            server.runCommand("summon jeg:ch47 0.5 -51.5 9.9 {Rotation:[0f,0f]}");
            context.waitTicks(15);
            server.runCommand("ride @p mount @e[type=jeg:ch47,limit=1]");
            context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
            context.waitTicks(10);

            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(70);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(5);
            if (server.computeOnServer(s -> chinook(s).sling().state()) != ChinookSling.CARRYING) {
                throw new AssertionError("CH-47 did not hook pickup");
            }
            context.getInput().holdKey(options -> options.keyJump);
            context.waitTicks(50);
            context.getInput().releaseKey(options -> options.keyJump);
            context.waitTicks(20);

            // Behind and side views while hovering.
            captureLoadViews(context, server, "ch47_sling_pickup_behind", "ch47_sling_pickup_side");

            // Re-board, yaw and accelerate forward so the pickup rotates and swings on the sling, then photograph.
            server.runCommand("gamemode creative @p");
            server.runCommand("ride @p mount @e[type=jeg:ch47,limit=1]");
            context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
            context.getInput().holdKey(options -> options.keyJump);
            context.waitTicks(20);
            context.getInput().releaseKey(options -> options.keyJump);
            context.getInput().holdKey(options -> options.keyUp);
            context.getInput().holdKey(options -> options.keyLeft);
            context.waitTicks(35);
            context.getInput().releaseKey(options -> options.keyLeft);
            context.getInput().releaseKey(options -> options.keyUp);

            captureSwingView(context, server, "ch47_sling_pickup_swing_yaw");

            // 3. Substantially different slingable model: AH-6 Little Bird helicopter.
            server.runCommand("gamemode creative @p");
            server.runCommand("kill @e[type=!minecraft:player]");
            server.runCommand("summon jeg:ch47 0.5 -51.5 9.9 {Rotation:[0f,0f]}");
            server.runCommand("ride @p mount @e[type=jeg:ch47,limit=1]");
            context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
            context.waitTicks(20);
            server.runCommand("summon jeg:ah6 0.5 -60 10.5 {Rotation:[0f,0f]}");
            context.waitTicks(20);

            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(70);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(5);
            if (server.computeOnServer(s -> chinook(s).sling().state()) != ChinookSling.CARRYING) {
                throw new AssertionError("CH-47 did not hook AH-6");
            }
            context.getInput().holdKey(options -> options.keyJump);
            context.waitTicks(50);
            context.getInput().releaseKey(options -> options.keyJump);
            context.waitTicks(20);

            captureLoadViews(context, server, "ch47_sling_ah6_behind", "ch47_sling_ah6_side");

            context.runOnClient(mc -> mc.options.hideGui = false);
            LOG.info("[ch47-sling-seating] COMPLETE");
        }
    }

    private static void captureLoadViews(ClientGameTestContext context, TestServerContext server, String behindName, String sideName) {
        server.runCommand("gamemode spectator @p");
        context.runOnClient(mc -> {
            mc.gui.getChat().clearMessages(true);
            mc.options.hideGui = true;
        });
        Vec3 pos = loadPos(server);
        // Behind and slightly above (matching player's reference angle)
        server.runCommand(String.format(java.util.Locale.ROOT, "tp @p %.2f %.2f %.2f 0 28",
                pos.x, pos.y + 4.4D, pos.z - 5.2D));
        context.waitTicks(3);
        context.takeScreenshot(behindName);

        pos = loadPos(server);
        // Side view
        server.runCommand(String.format(java.util.Locale.ROOT, "tp @p %.2f %.2f %.2f 90 12",
                pos.x + 6.0D, pos.y + 2.4D, pos.z));
        context.waitTicks(3);
        context.takeScreenshot(sideName);
    }

    private static void captureSwingView(ClientGameTestContext context, TestServerContext server, String name) {
        server.runCommand("gamemode spectator @p");
        context.runOnClient(mc -> {
            mc.gui.getChat().clearMessages(true);
            mc.options.hideGui = true;
        });
        double[] pose = server.computeOnServer(s -> {
            VehicleEntity load = chinook(s).sling().loadEntity();
            if (load == null) return new double[]{0, 0, 0, 0};
            return new double[]{load.getX(), load.getY(), load.getZ(), load.getYRot()};
        });
        double rad = Math.toRadians(pose[3]);
        // Position camera to the rear-right quarter relative to the yawed pickup
        double camX = pose[0] + Math.cos(rad) * 5.2D + Math.sin(rad) * 3.2D;
        double camZ = pose[2] + Math.sin(rad) * 5.2D - Math.cos(rad) * 3.2D;
        double dx = pose[0] - camX;
        double dz = pose[2] - camZ;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        server.runCommand(String.format(java.util.Locale.ROOT, "tp @p %.2f %.2f %.2f %.1f 20",
                camX, pose[1] + 3.6D, camZ, yaw));
        context.waitTicks(3);
        context.takeScreenshot(name);
    }

    private static Vec3 loadPos(TestServerContext server) {
        return server.computeOnServer(s -> {
            VehicleEntity load = chinook(s).sling().loadEntity();
            return load != null ? load.position() : Vec3.ZERO;
        });
    }

    private static ChinookEntity chinook(net.minecraft.server.MinecraftServer s) {
        return s.overworld().getEntitiesOfClass(ChinookEntity.class, new AABB(-256, -128, -256, 256, 320, 256)).getFirst();
    }

    private static VehicleEntity findClientVehicle(net.minecraft.client.Minecraft mc, String path) {
        for (var e : mc.level.entitiesForRendering()) {
            if (e instanceof VehicleEntity v && path.equals(v.vehicleDataId().getPath())) {
                return v;
            }
        }
        return null;
    }
}
