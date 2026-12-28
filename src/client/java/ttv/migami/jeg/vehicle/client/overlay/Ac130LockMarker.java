package ttv.migami.jeg.vehicle.client.overlay;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class Ac130LockMarker {
    private Ac130LockMarker() {}

    static void render(GuiGraphicsExtractor g, Minecraft mc, VehicleEntity vehicle, int width, int height, boolean outside, boolean sensor) {
        if (sensor) return;
        var camera = mc.gameRenderer.getMainCamera();
        float partialTick = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
        Vec3 point = ((Ac130Entity) vehicle).gunLockPoint(partialTick);
        if (point != null) {
            Vec3 offset = point.subtract(camera.position());
            Vector3f local = camera.rotation().conjugate(new Quaternionf()).transform(offset.toVector3f());
            if (local.z < -0.5F) {
                if (!vehicle.isJetPodView(mc.player)) {
                    float yaw = Mth.wrapDegrees(camera.yRot() - vehicle.renderYaw(partialTick));
                    float rollFactor = (90F - Math.abs(yaw)) / 90F;
                    float pitchFactor = (Math.abs(yaw) <= 90F ? yaw : Math.copySign(180F - Math.abs(yaw), yaw)) / 90F;
                    float roll = rollFactor * vehicle.cameraRoll(partialTick);
                    if (!vehicle.keepsCameraLevel()) {
                        roll -= pitchFactor * vehicle.cameraPitch(partialTick);
                    }
                    local.rotateZ(roll * Mth.DEG_TO_RAD);
                }
                float focalLength = height * 0.5F / (float) Math.tan(Math.toRadians(camera.getFov() * 0.5D));
                int x = Math.round(width * 0.5F + local.x / -local.z * focalLength);
                int y = Math.round(height * 0.5F - local.y / -local.z * focalLength);
                if (x >= 0 && x < width && y >= 0 && y < height) {
                    plate(g, mc, "TRACK  " + Math.round(offset.length()) + " m", x, y + 14,
                            outside ? HudKit.BAD : HudKit.INFO);
                }
            }
        }
        if (outside) {
            drawWarning(g, mc, width, height);
        }
    }

    private static void drawWarning(GuiGraphicsExtractor g, Minecraft mc, int width, int height) {
        plate(g, mc, "OUT OF ARC", width / 2, height / 2 + 38, HudKit.BAD);
    }

    private static void plate(GuiGraphicsExtractor g, Minecraft mc, String text, int x, int y, int tint) {
        var label = Component.literal(text);
        int width = HudKit.width(mc.font, label) + 10;
        HudKit.panel(g, x - width / 2, y, width, 12);
        HudKit.centred(g, mc.font, label, x, y + 4, tint);
    }

    static void ring(GuiGraphicsExtractor g, int x, int y, int radius, float progress, int tint, int dots) {
        int lit = Mth.ceil(progress * dots);
        for (int i = 0; i < dots; i++) {
            double angle = i * 2 * Math.PI / dots;
            int px = x + (int) Math.round(radius * Math.sin(angle)) - 1;
            int py = y - (int) Math.round(radius * Math.cos(angle)) - 1;
            HudKit.dot(g, px, py, i < lit ? tint : HudKit.MUTED);
        }
    }
}
