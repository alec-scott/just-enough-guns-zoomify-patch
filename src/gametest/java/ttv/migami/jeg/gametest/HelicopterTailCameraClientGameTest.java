package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The reversed third-person view in a helicopter is an action camera on the tail boom looking back at the cabin. It must
 * sit behind the hull, face forward along it, and bank with the airframe. The CH-47 has a front chase view instead.
 */
public class HelicopterTailCameraClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            this.chinookPerspectives(context, server, 0, 0);
            server.runCommand("ride @p dismount");
            this.chinookPerspectives(context, server, 100, 90);
            this.fly(context, server, "ah6", 0);
            this.fly(context, server, "mi28", 300);
        }
    }

    private void chinookPerspectives(ClientGameTestContext context, TestServerContext server, int x, int heading) {
        server.runCommand("tp @p " + (x + 0.5D) + " -40 0.5 " + heading + " 0");
        server.runCommand("summon jeg:ch47 " + (x + 0.5D) + " -40 10.5");
        String chinook = "@e[type=jeg:ch47,sort=nearest,limit=1]";
        server.runCommand("rotate " + chinook + " " + heading + " 0");
        context.waitTicks(10);
        server.runCommand("ride @p mount " + chinook);
        context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
        context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
        context.waitTicks(10);
        context.getInput().pressKey(options -> options.keyTogglePerspective);
        context.waitTicks(10);
        this.checkChinookPerspective(context, CameraType.THIRD_PERSON_BACK, heading);
        context.getInput().pressKey(options -> options.keyTogglePerspective);
        context.waitTicks(10);
        this.checkChinookPerspective(context, CameraType.THIRD_PERSON_FRONT, heading);
        context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
        context.takeScreenshot("ch47_f5_front_" + heading);
        context.getInput().pressKey(options -> options.keyTogglePerspective);
        context.waitTicks(10);
        this.checkChinookPerspective(context, CameraType.FIRST_PERSON, heading);
    }

    private void checkChinookPerspective(ClientGameTestContext context, CameraType expected, int heading) {
        context.runOnClient(mc -> {
            ChinookEntity chinook = (ChinookEntity) mc.player.getVehicle();
            var camera = mc.gameRenderer.getMainCamera();
            float yaw = chinook.getYRot();
            Vec3 forward = Vec3.directionFromRotation(0.0F, yaw);
            if (forward.dot(Vec3.directionFromRotation(0.0F, heading)) < 0.99D) {
                throw new AssertionError("CH-47 yaw " + yaw + " did not match test heading " + heading);
            }
            double longitudinal = camera.position().subtract(chinook.position()).dot(forward);
            double facing = new Vec3(camera.forwardVector()).dot(forward);
            boolean correct = switch (expected) {
                case FIRST_PERSON -> longitudinal > 2.0D && longitudinal < 10.0D && facing > 0.85D;
                case THIRD_PERSON_BACK -> longitudinal < -15.0D && facing > 0.85D;
                case THIRD_PERSON_FRONT -> longitudinal > 15.0D && facing < -0.85D;
            };
            LOGGER.info("[ch47-f5] yaw {}: {} selected {}, longitudinal {} m, facing dot {}",
                    yaw, expected, mc.options.getCameraType(), longitudinal, facing);
            if (mc.options.getCameraType() != expected || !correct) {
                throw new AssertionError("CH-47 F5 camera is misplaced in " + expected);
            }
        });
    }

    private void fly(ClientGameTestContext context, TestServerContext server, String id, int x) {
        server.runCommand("ride @p dismount");
        server.runCommand("tp @p " + x + " -60 0 0 0");
        server.runCommand("execute as @p at @s run summon jeg:" + id + " ~ ~ ~5 {Rotation:[0f,0f]}");
        context.waitTicks(5);
        server.runCommand("ride @p mount @e[type=jeg:" + id + ",sort=nearest,limit=1]");
        context.waitFor(mc -> mc.player.getVehicle() instanceof VehicleEntity);
        context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
        context.waitTicks(20);
        context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
        context.takeScreenshot("tailcam_" + id + "_parked");
        String parked = this.check(context, id, "parked");

        int duration = context.computeOnClient(mc -> ((VehicleEntity) mc.player.getVehicle()).helicopterStartupTicks());
        context.getInput().holdKey(options -> options.keyJump);
        context.waitTicks(duration + 40);
        context.getInput().holdKey(options -> options.keyLeft);
        context.waitTicks(12);
        context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
        context.takeScreenshot("tailcam_" + id + "_banking");
        String banking = this.check(context, id, "banking");
        context.getInput().releaseKey(options -> options.keyLeft);
        context.getInput().releaseKey(options -> options.keyJump);
        context.waitTicks(10);
        LOGGER.info("[tail-cam] {} parked: {} | banking: {}", id, parked, banking);
    }

    private String check(ClientGameTestContext context, String id, String label) {
        return context.computeOnClient(mc -> {
            VehicleEntity vehicle = (VehicleEntity) mc.player.getVehicle();
            var camera = mc.gameRenderer.getMainCamera();
            Vec3 forward = Vec3.directionFromRotation(0.0F, vehicle.getYRot());
            Vec3 offset = camera.position().subtract(vehicle.position());
            Vec3 look = new Vec3(camera.forwardVector());
            double behind = offset.dot(forward);
            String result = String.format("behind=%.2f lookForward=%.2f roll=%.1f camRoll=%.1f fov=%.1f",
                    behind, look.dot(forward), vehicle.roll(1.0F), Math.toDegrees(Math.asin(Math.max(-1.0D, Math.min(1.0D, -camera.leftVector().y())))),
                    mc.options.fov().get() * 1.0D);
            if (behind > -1.5D || look.dot(forward) < 0.85D) {
                throw new AssertionError(id + " " + label + ": the tail camera must sit behind the cabin looking forward along the boom: " + result);
            }
            return result;
        });
    }
}
