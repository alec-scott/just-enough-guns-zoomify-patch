package ttv.migami.jeg.vehicle.client.overlay;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class Ac130LockMarker {
    private static final int SHADOW = 0xD0101417;
    private static final int SNAP_MILLIS = 220;
    private static java.util.UUID trackedVehicle;
    private static long lockTime;

    private Ac130LockMarker() {}

    static void render(GuiGraphicsExtractor g, Minecraft mc, VehicleEntity vehicle, int width, int height, boolean outside, boolean sensor) {
        var camera = mc.gameRenderer.getMainCamera();
        float partialTick = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
        Vec3 point = ((Ac130Entity) vehicle).gunLockPoint(partialTick);
        if (point == null) {
            trackedVehicle = null;
        } else if (!vehicle.getUUID().equals(trackedVehicle)) {
            trackedVehicle = vehicle.getUUID();
            lockTime = Util.getMillis();
        }
        if (point != null) {
            Vec3 offset = point.subtract(camera.position());
            Vector3f local = camera.rotation().conjugate(new Quaternionf()).transform(offset.toVector3f());
            if (local.z < -0.5F) {
                if (!sensor && !vehicle.isJetPodView(mc.player)) {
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
                    float ease = 1 - Mth.clamp((Util.getMillis() - lockTime) / (float) SNAP_MILLIS, 0, 1);
                    draw(g, mc, x, y, 10 + Math.round(8 * ease * ease), offset.length(), outside, sensor);
                }
            }
        }
        if (outside && !sensor) {
            drawWarning(g, mc, width, height);
        }
    }

    private static void drawWarning(GuiGraphicsExtractor g, Minecraft mc, int width, int height) {
        plate(g, mc, "OUT OF ARC", width / 2, height / 2 + 38, HudKit.BAD);
    }

    private static void draw(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int radius, double metres, boolean outside, boolean sensor) {
        int tint = outside ? HudKit.BAD : HudKit.INFO;
        if (sensor) tint = outside ? Ac130Sensor.WARNING : Ac130Sensor.SELECTED;
        for (int dx : new int[]{-1, 1}) {
            for (int dy : new int[]{-1, 1}) {
                int edgeX = x + dx * radius;
                int edgeY = y + dy * radius;
                line(g, edgeX, edgeY, edgeX - dx * 5, edgeY, tint);
                line(g, edgeX, edgeY, edgeX, edgeY - dy * 5, tint);
            }
        }
        if (!sensor) plate(g, mc, "TRACK  " + Math.round(metres) + " m", x, y + 14, tint);
    }

    private static void plate(GuiGraphicsExtractor g, Minecraft mc, String text, int x, int y, int tint) {
        var label = Component.literal(text);
        int width = HudKit.width(mc.font, label) + 10;
        HudKit.panel(g, x - width / 2, y, width, 12);
        HudKit.centred(g, mc.font, label, x, y + 4, tint);
    }

    private static void line(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int tint) {
        int left = Math.min(x1, x2), right = Math.max(x1, x2) + 1;
        int top = Math.min(y1, y2), bottom = Math.max(y1, y2) + 1;
        g.fill(left - 1, top - 1, right + 1, bottom + 1, SHADOW);
        g.fill(left, top, right, bottom, tint);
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
