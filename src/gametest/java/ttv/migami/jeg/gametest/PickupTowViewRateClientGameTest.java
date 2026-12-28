package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.client.render.VanillaArmModels;
import ttv.migami.jeg.vehicle.client.TechnicalGunnerPose;
import ttv.migami.jeg.vehicle.client.VehicleClientState;
import ttv.migami.jeg.vehicle.client.VehicleInputHandler;
import ttv.migami.jeg.vehicle.client.VehiclePassengerRenderHandler;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Verifies that the TOW Technical ({@code jeg:pickup_tow}) gunner in seat 2 has their first-person and scoped
 * view turn rate matched to the actual slew-limited turret (2.0 deg/tick yaw, 1.5 deg/tick pitch) and stops,
 * including quick mouse sweeps, yaw wrap, and third-person handover, while preserving driver seat and other vehicles.
 */
public class PickupTowViewRateClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("time set noon");
            server.runCommand("gamemode creative @a");
            server.runCommand("tp @p 0.5 -60 0.5 0 0");
            server.runCommand("summon jeg:pickup_tow 0.5 -60 4.5 {Rotation:[0f,0f]}");
            context.waitTicks(10);

            server.runCommand("ride @p mount @e[type=jeg:pickup_tow,limit=1]");
            context.waitFor(mc -> mc.player.getVehicle() instanceof VehicleEntity);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            // Seat 0 -> 1 -> 2 (TOW turret operating seat).
            for (int i = 0; i < 2; i++) {
                context.getInput().pressKey(KeyBindings.VEHICLE_CHANGE_SEAT);
                context.waitTicks(4);
            }
            int seat = context.computeOnClient(mc -> ((VehicleEntity) mc.player.getVehicle()).getSeatIndex(mc.player));
            check(seat == 2, "expected seat 2 on pickup_tow, got " + seat);
            context.waitTicks(5);
            checkStandingPose(context);
            context.runOnClient(mc -> {
                mc.options.hideGui = true;
                mc.gui.getChat().clearMessages(true);
            });
            context.waitTicks(2);
            context.takeScreenshot("pickup_tow_operator_sight");
            context.runOnClient(mc -> mc.options.hideGui = false);

            // 1. Quick mouse sweep in ordinary first-person: camera must stay locked to turret and lead must be bounded.
            double[] quick = context.computeOnClient(mc -> {
                VehicleEntity v = (VehicleEntity) mc.player.getVehicle();
                float beforeYaw = mc.gameRenderer.getMainCamera().yRot();
                VehicleInputHandler.handleVehicleMouseTurn(mc, 800.0D, -400.0D, 0.05D);
                var camRot = v.cameraRotationFor(mc.player, 1.0F);
                float turretWorldYaw = v.getYRot() - v.turretYaw(1.0F);
                float turretPitch = v.turretPitch(1.0F);
                float playerLeadYaw = Math.abs(Mth.wrapDegrees(mc.player.getYRot() - turretWorldYaw));
                float playerLeadPitch = Math.abs(mc.player.getXRot() - turretPitch);
                float camErrYaw = Math.abs(Mth.wrapDegrees((float) camRot.x - turretWorldYaw));
                float camErrPitch = Math.abs((float) camRot.y - turretPitch);
                return new double[]{beforeYaw, camRot.x, turretWorldYaw, playerLeadYaw, playerLeadPitch, camErrYaw, camErrPitch};
            });
            LOG.info("[pickup-tow-view] quick sweep: camErrYaw={} camErrPitch={} leadYaw={} leadPitch={}",
                    fmt(quick[5]), fmt(quick[6]), fmt(quick[3]), fmt(quick[4]));
            check(quick[5] < 0.25D && quick[6] < 0.25D, "camera diverged from turret on quick sweep: yawErr=" + quick[5] + " pitchErr=" + quick[6]);
            check(quick[3] <= 13.6D && quick[4] <= 9.1D, "player lead exceeded braking window: yawLead=" + quick[3] + " pitchLead=" + quick[4]);

            // 2. Sustained 20-tick (1s) right sweep: camera follows turret at <= 94 deg/s (real rate 90 deg/s) and >= 55 deg/s.
            float startYaw = context.computeOnClient(mc -> {
                VehicleEntity v = (VehicleEntity) mc.player.getVehicle();
                return (float) v.cameraRotationFor(mc.player, 1.0F).x;
            });
            double maxCamErr = 0.0D;
            double maxStepYaw = 0.0D;
            float prevCamYaw = startYaw;
            for (int t = 0; t < 20; t++) {
                double[] step = context.computeOnClient(mc -> {
                    VehicleEntity v = (VehicleEntity) mc.player.getVehicle();
                    VehicleInputHandler.handleVehicleMouseTurn(mc, 160.0D, 0.0D, 0.05D);
                    var cam = v.cameraRotationFor(mc.player, 1.0F);
                    float twy = v.getYRot() - v.turretYaw(1.0F);
                    return new double[]{cam.x, Math.abs(Mth.wrapDegrees((float) cam.x - twy))};
                });
                maxCamErr = Math.max(maxCamErr, step[1]);
                maxStepYaw = Math.max(maxStepYaw, Math.abs(Mth.wrapDegrees((float) step[0] - prevCamYaw)));
                prevCamYaw = (float) step[0];
                context.waitTicks(1);
            }
            float sweptDeg = Mth.wrapDegrees(prevCamYaw - startYaw);
            LOG.info("[pickup-tow-view] 1s sweep: swept={} deg, maxStep={} deg/tick, maxCamErr={} deg",
                    fmt(sweptDeg), fmt(maxStepYaw), fmt(maxCamErr));
            check(sweptDeg >= 55.0F && sweptDeg <= 96.0F, "1s yaw sweep out of tuned turret rate range: " + sweptDeg);
            check(maxStepYaw <= 4.9D, "single-tick yaw step exceeded turret traverse_rate: " + maxStepYaw);
            check(maxCamErr < 0.5D, "camera diverged from turret during sweep: " + maxCamErr);
            checkStandingPose(context);

            // 3. Pitch stops (-20 .. +20 deg) and measured 40-deg stop-to-stop sweep time.
            for (int t = 0; t < 20; t++) {
                context.runOnClient(mc -> VehicleInputHandler.handleVehicleMouseTurn(mc, 0.0D, -140.0D, 0.05D));
                context.waitTicks(1);
            }
            double upPitch = context.computeOnClient(mc -> ((VehicleEntity) mc.player.getVehicle()).cameraRotationFor(mc.player, 1.0F).y);
            int downTicks = 0;
            double downPitch = upPitch;
            for (int t = 1; t <= 30; t++) {
                context.runOnClient(mc -> VehicleInputHandler.handleVehicleMouseTurn(mc, 0.0D, 140.0D, 0.05D));
                context.waitTicks(1);
                downPitch = context.computeOnClient(mc -> ((VehicleEntity) mc.player.getVehicle()).cameraRotationFor(mc.player, 1.0F).y);
                if (downTicks == 0 && downPitch >= 19.0D) {
                    downTicks = t;
                }
            }
            LOG.info("[pickup-tow-view] pitch stops: up={} deg, down={} deg, 40deg sweep={} ticks ({}s)",
                    fmt(upPitch), fmt(downPitch), downTicks, fmt(downTicks / 20.0D));
            check(upPitch >= -20.1D && upPitch <= -18.5D, "upward pitch stop mismatch: " + upPitch);
            check(downPitch <= 20.1D && downPitch >= 18.5D, "downward pitch stop mismatch: " + downPitch);
            check(downTicks > 0 && downTicks <= 24, "pitch sweep took too long: " + downTicks + " ticks");

            // 4. Scoped / zoomed view (keyUse held): camera stays locked to turret at turret rate.
            context.getInput().holdKey(options -> options.keyUse);
            context.waitTicks(3);
            boolean zoomed = context.computeOnClient(mc -> VehicleClientState.zoomDown());
            float scopeStart = context.computeOnClient(mc -> (float) ((VehicleEntity) mc.player.getVehicle()).cameraRotationFor(mc.player, 1.0F).x);
            double scopeMaxErr = 0.0D;
            for (int t = 0; t < 15; t++) {
                double err = context.computeOnClient(mc -> {
                    VehicleEntity v = (VehicleEntity) mc.player.getVehicle();
                    VehicleInputHandler.handleVehicleMouseTurn(mc, -160.0D, 0.0D, 0.05D);
                    var cam = v.cameraRotationFor(mc.player, 1.0F);
                    float twy = v.getYRot() - v.turretYaw(1.0F);
                    return Math.abs(Mth.wrapDegrees((float) cam.x - twy));
                });
                scopeMaxErr = Math.max(scopeMaxErr, err);
                context.waitTicks(1);
            }
            float scopeEnd = context.computeOnClient(mc -> (float) ((VehicleEntity) mc.player.getVehicle()).cameraRotationFor(mc.player, 1.0F).x);
            context.getInput().releaseKey(options -> options.keyUse);
            context.waitTicks(3);
            float scopeSwept = Math.abs(Mth.wrapDegrees(scopeEnd - scopeStart));
            LOG.info("[pickup-tow-view] scoped sweep: zoomed={} swept={} deg maxCamErr={} deg", zoomed, fmt(scopeSwept), fmt(scopeMaxErr));
            check(zoomed, "scoped zoom did not activate");
            check(scopeSwept >= 35.0F && scopeSwept <= 72.0F, "scoped sweep out of tuned turret rate range: " + scopeSwept);
            check(scopeMaxErr < 0.5D, "scoped camera diverged from turret: " + scopeMaxErr);

            // 5. Yaw wrap across +-180 deg.
            server.runCommand("tp @e[type=jeg:pickup_tow,limit=1] 0.5 -60 4.5 178 0");
            context.waitTicks(5);
            double maxWrapStep = 0.0D;
            float prevWrap = context.computeOnClient(mc -> (float) ((VehicleEntity) mc.player.getVehicle()).cameraRotationFor(mc.player, 1.0F).x);
            for (int t = 0; t < 15; t++) {
                float cur = context.computeOnClient(mc -> {
                    VehicleEntity v = (VehicleEntity) mc.player.getVehicle();
                    VehicleInputHandler.handleVehicleMouseTurn(mc, 120.0D, 0.0D, 0.05D);
                    return (float) v.cameraRotationFor(mc.player, 1.0F).x;
                });
                maxWrapStep = Math.max(maxWrapStep, Math.abs(Mth.wrapDegrees(cur - prevWrap)));
                prevWrap = cur;
                context.waitTicks(1);
            }
            LOG.info("[pickup-tow-view] yaw wrap maxStep={} deg/tick", fmt(maxWrapStep));
            check(maxWrapStep <= 5.2D, "yaw wrap jumped: " + maxWrapStep);

            // 6. Third-person free orbit & handover back to first-person.
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitTicks(2);
            float tpDelta = context.computeOnClient(mc -> {
                float before = mc.player.getYRot();
                VehicleInputHandler.handleVehicleMouseTurn(mc, 250.0D, 0.0D, 0.05D);
                return Math.abs(Mth.wrapDegrees(mc.player.getYRot() - before));
            });
            checkStandingPose(context);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            context.waitTicks(1);
            double handoverCamErr = context.computeOnClient(mc -> {
                VehicleEntity v = (VehicleEntity) mc.player.getVehicle();
                var cam = v.cameraRotationFor(mc.player, 1.0F);
                float twy = v.getYRot() - v.turretYaw(1.0F);
                return Math.abs(Mth.wrapDegrees((float) cam.x - twy));
            });
            check(tpDelta > 20.0F, "third-person view should turn freely, got " + tpDelta);
            check(handoverCamErr < 0.25D, "handover camera did not align with turret: " + handoverCamErr);
            context.waitFor(mc -> {
                VehicleEntity v = (VehicleEntity) mc.player.getVehicle();
                float twy = v.getYRot() - v.turretYaw(1.0F);
                return Math.abs(Mth.wrapDegrees(mc.player.getYRot() - twy)) < 1.0F;
            }, 20);
            LOG.info("[pickup-tow-view] third-person delta={} deg, handover camErr={} deg, player settled within 1 deg",
                    fmt(tpDelta), fmt(handoverCamErr));
            captureExterior(context);

            // 7. Driver seat (seat 0) of pickup_tow and pickup_hmg seat 2 remain unlocked.
            context.getInput().pressKey(KeyBindings.VEHICLE_CHANGE_SEAT);
            context.waitTicks(4);
            float driverDelta = context.computeOnClient(mc -> {
                var state = new AvatarRenderState();
                state.id = mc.player.getId();
                state.isPassenger = true;
                VehiclePassengerRenderHandler.standAtStation(state);
                check(state.isPassenger && TechnicalGunnerPose.station(mc.player) == null, "TOW driver must remain seated");
                float before = mc.player.getYRot();
                VehicleInputHandler.handleVehicleMouseTurn(mc, 200.0D, 0.0D, 0.05D);
                return Math.abs(Mth.wrapDegrees(mc.player.getYRot() - before));
            });
            LOG.info("[pickup-tow-view] driver seat quick sweep delta={} deg", fmt(driverDelta));
            check(driverDelta > 20.0F, "driver seat should not be turret-rate locked: " + driverDelta);

            server.runCommand("summon jeg:pickup_hmg 6.5 -60 4.5 {Rotation:[0f,0f]}");
            server.runCommand("ride @p dismount");
            context.waitTicks(3);
            server.runCommand("ride @p mount @e[type=jeg:pickup_hmg,limit=1]");
            context.waitTicks(5);
            for (int i = 0; i < 2; i++) {
                context.getInput().pressKey(KeyBindings.VEHICLE_CHANGE_SEAT);
                context.waitTicks(4);
            }
            boolean hmgLocked = context.computeOnClient(mc -> {
                VehicleEntity v = (VehicleEntity) mc.player.getVehicle();
                int idx = v.getSeatIndex(mc.player);
                return v.locksFirstPersonViewToTurret(mc.player, v.vehicleData().defaults().seats().get(idx));
            });
            check(!hmgLocked, "pickup_hmg must not be locked by pickup_tow turret rate clamp");
            LOG.info("[pickup-tow-view] COMPLETE");
        }
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    private static void captureExterior(ClientGameTestContext context) {
        int previousFov = context.computeOnClient(mc -> mc.options.fov().get());
        context.runOnClient(mc -> {
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.options.fov().set(62);
            mc.options.hideGui = true;
        });
        context.getInput().holdKey(options -> KeyBindings.VEHICLE_FREE_LOOK);
        try {
            context.waitFor(mc -> VehicleClientState.freeLookDown(), 20);
            context.runOnClient(mc -> {
                VehicleEntity vehicle = (VehicleEntity) mc.player.getVehicle();
                float launcherYaw = vehicle.getYRot() - vehicle.turretYaw(1.0F);
                mc.player.setYRot(launcherYaw - 105.0F);
                mc.player.setXRot(5.0F);
            });
            context.waitTicks(2);
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("pickup_tow_operator_exterior");
        } finally {
            context.getInput().releaseKey(options -> KeyBindings.VEHICLE_FREE_LOOK);
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.fov().set(previousFov);
                mc.options.hideGui = false;
            });
            context.waitTicks(2);
        }
    }

    private static void checkStandingPose(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            VehicleEntity vehicle = (VehicleEntity) mc.player.getVehicle();
            var state = new AvatarRenderState();
            state.id = mc.player.getId();
            state.isPassenger = true;
            VehiclePassengerRenderHandler.standAtStation(state);
            var model = VanillaArmModels.forPlayer(mc.player);
            model.setupAnim(state);
            float partialTick = TechnicalGunnerPose.partialTick();
            float launcherYaw = Mth.rotLerp(partialTick, vehicle.yRotO, vehicle.getYRot()) - vehicle.turretYaw(partialTick);
            check(!state.isPassenger && Math.abs(model.rightLeg.xRot) < 0.01F && Math.abs(model.leftLeg.xRot) < 0.01F,
                    "TOW operator must stand on straight legs");
            check(Math.abs(Mth.wrapDegrees(state.bodyRot - launcherYaw)) < 0.5F,
                    "TOW operator must face the launcher as it traverses");
            check(model.rightArm.xRot < -0.7F && model.leftArm.xRot < -0.7F, "TOW operator must reach for the controls");
            check(Math.abs(mc.player.getY() - vehicle.getY() - 0.62D) < 0.04D, "TOW operator's feet must remain on the bed");
        });
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            LOG.error("[pickup-tow-view] FAILED: {}", msg);
            throw new AssertionError(msg);
        }
    }
}
