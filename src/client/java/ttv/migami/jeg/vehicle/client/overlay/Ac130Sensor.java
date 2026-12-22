package ttv.migami.jeg.vehicle.client.overlay;

import java.util.Locale;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.client.ShellGunAim;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class Ac130Sensor {
    enum Mode { NORMAL, TV, THERMAL }

    private static final double RANGE_RAY_LIMIT = 512.0D;
    private static final Component LOCK_TARGET = Component.literal("Lock target");
    private static final Component RELEASE_LOCK = Component.literal("Release lock");

    private static VehicleEntity current;
    private static int seat = -1;
    private static Mode mode = Mode.NORMAL;
    private static float previousZoom, zoom;
    private static final Bore CENTERED = new Bore(0.5F, 0.5F, false);

    private Ac130Sensor() {}

    public static void disconnect() {
        current = null;
        seat = -1;
        mode = Mode.NORMAL;
        previousZoom = zoom = 0;
        Ac130Entity.setClientSensorZoom(false);
        Ac130SensorPass.disconnect();
    }

    public static void tick(Minecraft mc, VehicleEntity vehicle, boolean toggle) {
        int index = vehicle == null ? -1 : vehicle.getSeatIndex(mc.player);
        if (vehicle != null && !vehicle.isPortCrewStation(index)) {
            vehicle = null;
            index = -1;
        }
        if (current != vehicle || seat != index) {
            if (current != null) Ac130SensorPass.reset();
            current = vehicle;
            seat = index;
            mode = Mode.NORMAL;
            previousZoom = zoom = 0;
        }
        if (vehicle == null) {
            Ac130Entity.setClientSensorZoom(false);
            Ac130SensorPass.tick(mc, false);
            return;
        }
        if (toggle && mc.screen == null) mode = switch (mode) {
            case NORMAL -> Mode.TV;
            case TV -> Mode.THERMAL;
            case THERMAL -> Mode.NORMAL;
        };
        previousZoom = zoom;
        zoom = Mth.clamp(zoom + (mc.screen == null && mc.options.keyUse.isDown() ? 0.1F : -0.2F), 0, 1);
        Ac130Entity.setClientSensorZoom(zoomed() && seat == Ac130Entity.GUNNER_SEAT);
        Ac130SensorPass.tick(mc, mode(mc) != Mode.NORMAL);
    }

    /** The mode as shown: the image the pass can actually give, so a failed TV/thermal pass is not passed off as live. */
    static String modeText(Mode mode) {
        return switch (Ac130SensorPass.status(mode)) {
            case READY -> mode.name();
            case LIMITED -> mode.name() + " NO HEAT";
            case OFFLINE -> mode.name() + " OFFLINE";
        };
    }

    /** Keep the same eye through the last interpolated frame of release. */
    public static boolean zoomed() {
        return current != null && (zoom > 0 || previousZoom > 0);
    }

    private static boolean seated(Minecraft mc) {
        return current != null && mc.player != null && mc.player.getVehicle() == current
                && current.getSeatIndex(mc.player) == seat;
    }

    public static boolean zoomView(Minecraft mc) {
        return zoomed() && current instanceof Ac130Entity && seat == Ac130Entity.GUNNER_SEAT
                && seated(mc) && mc.getCameraEntity() == mc.player;
    }

    static boolean active(Minecraft mc) {
        return zoomView(mc) || seated(mc) && mc.options.getCameraType().isFirstPerson();
    }

    static Mode mode(Minecraft mc) {
        return active(mc) && mc.getCameraEntity() == mc.player ? mode : Mode.NORMAL;
    }

    private static float zoomBlend(Minecraft mc) {
        float t = Mth.lerp(mc.getDeltaTracker().getGameTimeDeltaPartialTick(false), previousZoom, zoom);
        return t * t * (3 - 2 * t);
    }

    private static float magnification(Minecraft mc) {
        return 1 + 5 * zoomBlend(mc);
    }

    public static float fov(Minecraft mc, float base) {
        if (!zoomView(mc)) return base;
        return (float) Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(base * 0.5)) / magnification(mc)));
    }

    /** The selected gun cannot reach where the gunner looks or the lock is; valid unzoomed too. */
    public static boolean outOfArc(Minecraft mc) {
        if (mc.player == null || !(mc.player.getVehicle() instanceof Ac130Entity plane)
                || plane.getSeatIndex(mc.player) != Ac130Entity.GUNNER_SEAT) return false;
        var camera = mc.gameRenderer.getMainCamera();
        float partialTick = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
        return plane.selectedAim(partialTick).outOfArc();
    }

    public static boolean showLockPrompt(Minecraft mc) {
        return zoomView(mc) && Ac130WeaponStrip.isGunnerView(mc, current);
    }

    /** Keycap text for the actual {@link KeyBindings#VEHICLE_SEEK} binding. */
    public static Component lockKeyLabel() {
        return HudKit.keyName(KeyBindings.VEHICLE_SEEK);
    }

    /** Action label shown next to the seek keycap, following live lock state. */
    public static Component lockActionLabel(Minecraft mc) {
        boolean locked = current instanceof Ac130Entity plane && plane.hasGunLock();
        return locked ? RELEASE_LOCK : LOCK_TARGET;
    }

    /** Normalised viewport coordinates and arc status for the selected gun. */
    record Bore(float x, float y, boolean outOfArc) {}

    private static final ArcOutline ARC = new ArcOutline();

    static Ac130Entity.StationAim renderArc(GuiGraphicsExtractor g, Minecraft mc, Ac130Entity plane, int width, int height) {
        Camera camera = mc.gameRenderer.getMainCamera();
        float tick = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
        int station = plane.selectedStation();
        var aim = plane.gunnerAim(station, tick);
        boolean edge = Math.abs(aim.traverse()) >= Ac130Entity.MAX_TRAVERSE
                || aim.elevation() <= Ac130Entity.MIN_ELEVATION || aim.elevation() >= Ac130Entity.MAX_ELEVATION;
        int colour = edge ? HudKit.fade(WARNING, .68F) : HudKit.fade(SELECTED, .45F);
        ARC.draw(g, mc, plane, station, camera, tick, width, height, colour);
        return aim;
    }

    private static final class ArcOutline {
        private static final int STEPS = 32;
        private final Vector3d[] directions = new Vector3d[4 * STEPS];
        private final Quaterniond view = new Quaterniond();
        private final Vector3d offset = new Vector3d();
        private final Vector3d point = new Vector3d();

        ArcOutline() {
            float low = Ac130Entity.MIN_ELEVATION, high = Ac130Entity.MAX_ELEVATION;
            float side = Ac130Entity.MAX_TRAVERSE;
            for (int i = 0; i < STEPS; i++) {
                float t = (float) i / STEPS;
                directions[i] = direction(low, Mth.lerp(t, -side, side));
                directions[STEPS + i] = direction(Mth.lerp(t, low, high), side);
                directions[2 * STEPS + i] = direction(high, Mth.lerp(t, side, -side));
                directions[3 * STEPS + i] = direction(Mth.lerp(t, high, low), -side);
            }
        }

        private static Vector3d direction(float elevation, float traverse) {
            Vec3 ray = Ac130Entity.localBore(new Ac130Entity.StationAim(elevation, traverse, false));
            return new Vector3d(ray.x, ray.y, ray.z);
        }

        void draw(GuiGraphicsExtractor g, Minecraft mc, Ac130Entity plane, int station, Camera camera,
                  float tick, int width, int height, int colour) {
            Vec3 eye = camera.position();
            Vec3 lock = plane.gunLockPoint(tick);
            double radius = lock == null ? Ac130Entity.range(station) : eye.distanceTo(lock);
            Vec3 mount = Ac130Entity.restMount(station).trunnion();
            Vec3 origin = zoomView(mc) ? Ac130Entity.SENSOR_EYE : plane.gunnerEye(tick);
            offset.set(mount.x - origin.x, mount.y - origin.y, mount.z - origin.z);
            double span = radius * radius - offset.lengthSquared();
            if (span <= 0) return;

            view.set(camera.rotation()).conjugate().mul(plane.poseRotation(tick));
            // VehicleGameRendererMixin adds this roll outside the camera quaternion in first person.
            if (!zoomView(mc) && !plane.isJetPodView(mc.player) && !camera.isDetached()) {
                float yaw = Mth.wrapDegrees(camera.yRot() - plane.renderYaw(tick));
                float roll = (90 - Math.abs(yaw)) / 90 * plane.cameraRoll(tick);
                if (!plane.keepsCameraLevel()) {
                    roll -= Math.copySign(Math.min(Math.abs(yaw), 180 - Math.abs(yaw)), yaw) / 90 * plane.cameraPitch(tick);
                }
                view.rotateLocalZ(Math.toRadians(roll));
            }

            double fy = 1 / Math.tan(Math.toRadians(camera.getFov() * .5));
            double fx = fy * mc.getWindow().getHeight() / Math.max(1, mc.getWindow().getWidth());
            double x = 0, y = 0, z = 0;
            for (int i = 0; i <= directions.length; i++) {
                Vector3d ray = directions[i % directions.length];
                // Intersect each mount ray with the eye-centred sphere used by gunnerAim.
                double dot = offset.dot(ray);
                double distance = Math.sqrt(dot * dot + span) - dot;
                view.transform(point.set(offset).fma(distance, ray));
                double nx = point.x * fx, ny = -point.y * fy, nz = -point.z;
                if (i > 0) segment(g, width, height, x, y, z, nx, ny, nz, colour);
                x = nx;
                y = ny;
                z = nz;
            }
        }

        private static void segment(GuiGraphicsExtractor g, int width, int height, double x, double y, double z,
                                    double u, double v, double w, int colour) {
            // Clip against the four viewport planes before dividing by depth.
            double start = 0, end = 1;
            for (int i = 0; i < 4; i++) {
                double a = z + (i == 0 ? x : i == 1 ? -x : i == 2 ? y : -y);
                double b = w + (i == 0 ? u : i == 1 ? -u : i == 2 ? v : -v);
                if (a < 0 && b < 0) return;
                if (a < 0) start = Math.max(start, a / (a - b));
                if (b < 0) end = Math.min(end, a / (a - b));
            }
            double near = Mth.lerp(start, z, w), far = Mth.lerp(end, z, w);
            if (start >= end || near <= 0 || far <= 0) return;
            float left = (float) ((1 + Mth.lerp(start, x, u) / near) * width * .5);
            float top = (float) ((1 + Mth.lerp(start, y, v) / near) * height * .5);
            float dx = (float) ((1 + Mth.lerp(end, x, u) / far) * width * .5) - left;
            float dy = (float) ((1 + Mth.lerp(end, y, v) / far) * height * .5) - top;
            float length = Mth.sqrt(dx * dx + dy * dy);
            if (length < .01F) return;
            var pose = g.pose();
            pose.pushMatrix();
            pose.translate(left, top);
            pose.rotate((float) Math.atan2(dy, dx));
            pose.scale(length, 1);
            pose.translate(0, -.5F);
            g.fill(0, 0, 1, 1, colour);
            pose.popMatrix();
        }
    }

    static Bore bore(Minecraft mc) {
        if (!(current instanceof Ac130Entity plane) || seat != Ac130Entity.GUNNER_SEAT) return CENTERED;
        var camera = mc.gameRenderer.getMainCamera();
        return bore(mc, plane, plane.selectedAim(camera.getCameraEntityPartialTicks(mc.getDeltaTracker())));
    }

    private static Bore bore(Minecraft mc, Ac130Entity plane, Ac130Entity.StationAim aim) {
        // Zoom can hide the airframe, so sample the gun and camera while drawing the HUD.
        var camera = mc.gameRenderer.getMainCamera();
        float partialTick = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
        int station = plane.selectedStation();
        // For the 105 mm, mark the predicted impact to account for shell drop.
        Vec3 point = station == Ac130Entity.STATION_105
                ? ShellGunAim.predict(plane, aim, partialTick).impact()
                : plane.muzzle(plane.mount(station), aim, partialTick)
                        .add(plane.worldBore(aim, partialTick).scale(Ac130Entity.range(station)));
        Vector3f local = camera.rotation().conjugate(new Quaternionf())
                .transform(point.subtract(camera.position()).toVector3f());
        if (local.z >= -0.5F) return new Bore(0.5F, 0.5F, aim.outOfArc());
        float aspect = (float) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        float tanHalf = (float) Math.tan(Math.toRadians(camera.getFov() * 0.5D));
        return new Bore(0.5F + local.x / -local.z / (tanHalf * aspect) * 0.5F,
                0.5F - local.y / -local.z / tanHalf * 0.5F, aim.outOfArc());
    }

    static void render(GuiGraphicsExtractor g, Minecraft mc, int width, int height) {
        Font font = mc.font;
        Camera camera = mc.gameRenderer.getMainCamera();
        Mode activeMode = mode(mc);
        boolean gunner = showLockPrompt(mc);
        boolean locked = gunner && current instanceof Ac130Entity plane && plane.hasGunLock();
        float blend = 0.35F + 0.65F * zoomBlend(mc);
        if (gunner && current instanceof Ac130Entity plane) {
            Bore bore = bore(mc, plane, renderArc(g, mc, plane, width, height));
            renderViewfinder(g, mc, camera, width, height, activeMode, locked, bore, blend);
            return;
        }

        Bore bore = bore(mc);
        int frameTint = activeMode == Mode.NORMAL ? HudKit.INFO : HudKit.TEXT;

        renderOpticalViewport(g, width, height, frameTint, blend);
        int headerHalf = renderTopBar(g, font, mc, camera, width, activeMode, gunner, locked);
        renderFrameGuides(g, width, height, headerHalf, frameTint, blend);
        renderTelemetryRails(g, font, mc, camera, width, height, bore.outOfArc(), locked, frameTint, blend);
        renderOpticalReticle(g, width / 2, height / 2, locked, frameTint, blend);

        int boreTint = bore.outOfArc() ? HudKit.BAD : HudKit.INFO;
        int bx = Mth.clamp(Math.round(bore.x() * width), 8, width - 8);
        int by = Mth.clamp(Math.round(bore.y() * height), 8, height - 8);
        HudKit.icon(g, HudKit.ICON_TARGET, bx - 3, by - 2, boreTint);
    }

    static final int INK = 0xFFFFFFFF;
    static final int SELECTED = 0xFF8BFFDA;
    static final int WARNING = 0xFFFFB556;
    static final int EDGE = 10;

    static int labelWidth(Font font, String text) {
        return Math.round(font.width(HudKit.hud(text)) * .92F);
    }

    static void label(GuiGraphicsExtractor g, Font font, String text, int x, int y, int colour) {
        var value = HudKit.hud(text);
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(.92F, 1.25F);
        g.text(font, value, 0, 1, 0xB0000000, false);
        g.text(font, value, 0, 0, colour, false);
        pose.popMatrix();
    }

    private static void graticule(GuiGraphicsExtractor g, int width, int height, float blend) {
        int line = HudKit.fade(INK, .92F * blend);
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(width * .5F, height * .5F);
        pose.scale(.5F, .5F);
        int step = Math.round(Math.min(width * .13F, height * .15F));
        for (int side = -1; side <= 1; side += 2) {
            shadowLine(g, side * 22, 0, side * step * 4, 0, line);
            shadowLine(g, 0, side * 22, 0, side * step * 4, line);
            for (int i = 1; i <= 4; i++) {
                int d = side * i * step;
                int tick = i == 4 ? 11 : i == 2 ? 6 : 4;
                shadowLine(g, d, -tick, d, tick, line);
                shadowLine(g, -tick, d, tick, d, line);
            }
        }
        pose.popMatrix();
    }

    private static void renderViewfinder(GuiGraphicsExtractor g, Minecraft mc, Camera camera, int width, int height,
                                         Mode mode, boolean locked, Bore bore, float blend) {
        Font font = mc.font;
        int right = width - EDGE, bottom = height - EDGE - 8;
        int cx = width / 2, cy = height / 2;
        graticule(g, width, height, blend);
        boolean ready = Ac130SensorPass.status(mode) == Ac130SensorPass.Status.READY;
        String channel = mode == Mode.THERMAL && ready ? "THERMAL  WHOT" : modeText(mode);
        label(g, font, "[" + HudKit.keyName(KeyBindings.VEHICLE_TOW).getString() + "]  " + channel,
                EDGE, EDGE, ready ? INK : WARNING);
        label(g, font, String.format(Locale.ROOT, "%s   %.1fx", locked ? "TRACK" : "MAN", magnification(mc)),
                EDGE, EDGE + 13, INK);
        int heading = Math.floorMod(Math.round(camera.yRot() + 180), 360);
        String bearing = String.format(Locale.ROOT, "AZ  %03d°    EL  %+03d°", heading, Math.round(-camera.xRot()));
        label(g, font, bearing, right - labelWidth(font, bearing), EDGE, INK);
        double metres = sampleSlantRange(mc, camera);
        String range = "RNG  " + (metres < 0 ? "---" : Math.round(metres) + " m");
        label(g, font, range, right - labelWidth(font, range), EDGE + 13, INK);
        String prompt = "[" + lockKeyLabel().getString() + "]  " + lockActionLabel(mc).getString();
        label(g, font, prompt, right - labelWidth(font, prompt), bottom, INK);
        if (bore.outOfArc()) {
            String warning = "OUT OF ARC";
            label(g, font, warning, cx - labelWidth(font, warning) / 2, bottom - 13, WARNING);
        }
        Ac130WeaponStrip.renderSensor(g, mc, current, width, height, bore.outOfArc());
        int bx = Mth.clamp(Math.round(bore.x() * width), 8, width - 8);
        int by = Mth.clamp(Math.round(bore.y() * height), 8, height - 8);
        HudKit.icon(g, HudKit.ICON_TARGET, bx - 2, by - 1, 0xFF051014);
        HudKit.icon(g, HudKit.ICON_TARGET, bx - 3, by - 2, bore.outOfArc() ? WARNING : INK);
    }

    private static void renderOpticalViewport(GuiGraphicsExtractor g, int width, int height, int frameTint, float blend) {
        int edgeH = Math.min(34, Math.max(16, height / 9));
        int clearBg = HudKit.fade(HudKit.BG, 0.0F);
        g.fillGradient(0, 0, width, edgeH, HudKit.fade(HudKit.BG, 0.39F * blend), clearBg);
        g.fillGradient(0, height - edgeH, width, height, clearBg, HudKit.fade(HudKit.BG, 0.44F * blend));

        int fx = 16;
        int ft = 15;
        int fb = height - 15;
        int arm = 16;
        int corner = HudKit.fade(frameTint, 0.84F * blend);
        cornerBracket(g, fx, ft, arm, 1, 1, corner);
        cornerBracket(g, width - fx - 1, ft, arm, -1, 1, corner);
        cornerBracket(g, fx, fb, arm, 1, -1, corner);
        cornerBracket(g, width - fx - 1, fb, arm, -1, -1, corner);
    }

    private static void renderFrameGuides(GuiGraphicsExtractor g, int width, int height, int headerHalf, int frameTint, float blend) {
        int cx = width / 2;
        int fx = 16;
        int ft = 15;
        int fb = height - 15;
        int guide = HudKit.fade(frameTint, 0.16F * blend);
        int topStop = cx - headerHalf - 8;
        if (topStop > fx + 20) {
            g.fill(fx + 18, ft, topStop, ft + 1, guide);
            g.fill(cx + headerHalf + 8, ft, width - fx - 18, ft + 1, guide);
        }
        int bottomStop = cx - 114;
        if (bottomStop > fx + 20) {
            g.fill(fx + 18, fb, bottomStop, fb + 1, guide);
            g.fill(cx + 114, fb, width - fx - 18, fb + 1, guide);
        }
    }

    private static int renderTopBar(GuiGraphicsExtractor g, Font font, Minecraft mc, Camera camera, int width,
                                    Mode activeMode, boolean gunner, boolean locked) {
        int cx = width / 2;
        int top = HudKit.MARGIN;
        Component stationLabel = Component.literal(gunner ? "EO/IR" : "OBS 0" + seat);
        int stationW = Math.max(26, HudKit.width(font, stationLabel));
        Component modeKey = HudKit.keyName(KeyBindings.VEHICLE_TOW);
        int modeKeyW = HudKit.keyWidth(font, modeKey);
        int modeTextW = Math.max(HudKit.width(font, Component.literal("NORMAL")),
                HudKit.width(font, Component.literal(modeText(activeMode))));
        int hdgTextW = Math.max(20, HudKit.width(font, Component.literal("360°")));
        int zoomTextW = Math.max(19, HudKit.width(font, Component.literal("6.0x")));

        int colStation = 13 + stationW + 6;
        int colMode = 6 + modeKeyW + 4 + modeTextW + 6;
        int colHdg = 6 + 9 + hdgTextW + 6;
        int colZoom = 6 + zoomTextW + 6;
        int barW = colStation + colMode + colHdg + colZoom;
        int left = cx - barW / 2;

        HudKit.panel(g, left, top, barW, 17);
        int statusTint = locked ? HudKit.ACCENT : HudKit.INFO;
        g.fill(left + 3, top, left + barW - 3, top + 1, HudKit.fade(statusTint, 0.38F));

        HudKit.dot(g, left + 6, top + 6, statusTint);
        HudKit.text(g, font, stationLabel, left + 13, top + 6, HudKit.MUTED);

        int div1 = left + colStation;
        g.fill(div1, top + 4, div1 + 1, top + 13, HudKit.DIVIDER);
        int kw = HudKit.keycap(g, font, modeKey, div1 + 6, top + 6, 1.0F);
        int modeTint = Ac130SensorPass.status(activeMode) != Ac130SensorPass.Status.READY ? WARNING
                : activeMode == Mode.THERMAL ? HudKit.ACCENT : HudKit.INFO;
        HudKit.text(g, font, modeText(activeMode), div1 + 10 + kw, top + 6, modeTint);

        int div2 = div1 + colMode;
        g.fill(div2, top + 4, div2 + 1, top + 13, HudKit.DIVIDER);
        float yaw = camera.yRot();
        int heading = Math.floorMod(Math.round(yaw + 180.0F), 360);
        HudKit.icon(g, HudKit.ICON_COMPASS, div2 + 6, top + 6, HudKit.MUTED);
        HudKit.rightAligned(g, font, Component.literal(String.format(Locale.ROOT, "%03d°", heading)),
                div2 + colHdg - 6, top + 6, HudKit.TEXT);

        int div3 = div2 + colHdg;
        g.fill(div3, top + 4, div3 + 1, top + 13, HudKit.DIVIDER);
        HudKit.rightAligned(g, font, Component.literal(String.format(java.util.Locale.ROOT, "%.1fx", magnification(mc))),
                left + barW - 6, top + 6, HudKit.TEXT);

        renderHeadingTicks(g, cx, top + 19, yaw, statusTint);
        return barW / 2;
    }

    private static void renderHeadingTicks(GuiGraphicsExtractor g, int cx, int y, float yaw, int accent) {
        int half = 72;
        float span = 40.0F;
        float heading = Mth.positiveModulo(yaw + 180.0F, 360.0F);
        int first = Mth.ceil((heading - span) / 5.0F) * 5;
        for (int mark = first; mark <= heading + span; mark += 5) {
            float offset = (mark - heading) / span;
            int x = cx + Math.round(offset * half);
            float edgeFade = Mth.clamp(1.25F - Math.abs(offset) * 1.15F, 0.0F, 1.0F);
            if (edgeFade <= 0.08F) continue;
            boolean major = Math.floorMod(mark, 15) == 0;
            int len = major ? 4 : 2;
            shadowLine(g, x, y, x, y + len - 1, HudKit.fade(HudKit.TEXT, (major ? 0.58F : 0.34F) * edgeFade));
        }
        shadowLine(g, cx, y + 5, cx, y + 6, HudKit.fade(accent, 0.85F));
    }

    private static void renderTelemetryRails(GuiGraphicsExtractor g, Font font, Minecraft mc, Camera camera,
                                             int width, int height, boolean outOfArc, boolean locked,
                                             int frameTint, float blend) {
        if (width < 340 || height < 190) return;
        int cy = height / 2;
        int leftX = 20;
        int rightX = width - 21;
        int tickTint = HudKit.fade(frameTint, 0.52F * blend);

        for (int step = -2; step <= 2; step++) {
            int ty = cy + step * 12;
            int len = (step == 0) ? 5 : (Math.abs(step) == 2 ? 4 : 2);
            shadowLine(g, leftX, ty, leftX + len, ty, tickTint);
            shadowLine(g, rightX - len, ty, rightX, ty, tickTint);
        }

        float elevation = -camera.xRot();
        float normEl = Mth.clamp((elevation - Ac130Entity.MIN_ELEVATION)
                / (Ac130Entity.MAX_ELEVATION - Ac130Entity.MIN_ELEVATION), 0.0F, 1.0F);
        int caretY = cy + 24 - Math.round(normEl * 48.0F);
        int elTint = outOfArc ? HudKit.BAD : HudKit.INFO;
        shadowLine(g, leftX + 6, caretY, leftX + 8, caretY, elTint);

        int railBg = HudKit.fade(HudKit.BG, 0.84F);
        int elBoxX = leftX + 11;
        HudKit.panel(g, elBoxX, cy - 6, 40, 13, railBg);
        HudKit.text(g, font, "EL", elBoxX + 4, cy - 2, HudKit.MUTED);
        HudKit.rightAligned(g, font, Component.literal(String.format(Locale.ROOT, "%+03d°", Math.round(elevation))),
                elBoxX + 36, cy - 2, outOfArc ? HudKit.BAD : HudKit.TEXT);

        double range = sampleSlantRange(mc, camera);
        int rngBoxW = 48;
        int rngBoxX = rightX - 10 - rngBoxW;
        HudKit.panel(g, rngBoxX, cy - 6, rngBoxW, 13, railBg);
        HudKit.text(g, font, "RNG", rngBoxX + 4, cy - 2, HudKit.MUTED);
        String rngText = range >= 0.0D ? Math.round(range) + "m" : "---";
        HudKit.rightAligned(g, font, Component.literal(rngText), rngBoxX + rngBoxW - 4, cy - 2,
                locked ? HudKit.ACCENT : HudKit.TEXT);
    }

    private static double sampleSlantRange(Minecraft mc, Camera camera) {
        float partialTick = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
        Vec3 eye = camera.position();
        if (current instanceof Ac130Entity plane && plane.hasGunLock()) {
            Vec3 lockedPoint = plane.gunLockPoint(partialTick);
            if (lockedPoint != null) {
                return eye.distanceTo(lockedPoint);
            }
        }
        if (mc.level == null || mc.player == null) return -1.0D;
        Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        BlockHitResult hit = mc.level.clip(new ClipContext(eye, eye.add(look.scale(RANGE_RAY_LIMIT)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        if (hit.getType() != HitResult.Type.MISS) {
            return eye.distanceTo(hit.getLocation());
        }
        if (current != null && look.y < -0.02D) {
            double agl = current.onGround() ? 0.0D : current.exactAltitudeAboveGround();
            double est = agl / -look.y;
            if (est > 0.0D && est <= Ac130Entity.LOCK_MAX_RANGE) return est;
        }
        return -1.0D;
    }

    private static void renderOpticalReticle(GuiGraphicsExtractor g, int cx, int cy, boolean locked,
                                             int frameTint, float blend) {
        float alpha = (locked ? 0.48F : 0.78F) * blend;
        int armTint = HudKit.fade(frameTint, alpha);
        int gateTint = HudKit.fade(frameTint, 0.36F * blend);
        int gap = 18;
        int arm = 13;

        shadowLine(g, cx - gap - arm, cy, cx - gap, cy, armTint);
        shadowLine(g, cx + gap, cy, cx + gap + arm, cy, armTint);
        shadowLine(g, cx - gap - 7, cy - 1, cx - gap - 7, cy + 1, armTint);
        shadowLine(g, cx + gap + 7, cy - 1, cx + gap + 7, cy + 1, armTint);

        shadowLine(g, cx, cy - gap - arm, cx, cy - gap, armTint);
        shadowLine(g, cx - 1, cy - gap - 7, cx + 1, cy - gap - 7, armTint);
        if (!locked) {
            shadowLine(g, cx, cy + gap, cx, cy + gap + arm - 2, armTint);
            shadowLine(g, cx - 1, cy + gap + 6, cx + 1, cy + gap + 6, armTint);
            shadowLine(g, cx, cy, cx, cy, HudKit.fade(HudKit.TEXT, 0.82F * blend));
        }

        int gx = 38;
        int gy = 26;
        cornerBracket(g, cx - gx, cy - gy, 4, 1, 1, gateTint);
        cornerBracket(g, cx + gx, cy - gy, 4, -1, 1, gateTint);
        cornerBracket(g, cx - gx, cy + gy, 4, 1, -1, gateTint);
        cornerBracket(g, cx + gx, cy + gy, 4, -1, -1, gateTint);
    }

    private static void cornerBracket(GuiGraphicsExtractor g, int x, int y, int length, int dx, int dy, int colour) {
        int hx0 = dx > 0 ? x : x - length + 1;
        int vy0 = dy > 0 ? y : y - length + 1;
        shadowLine(g, hx0, y, hx0 + length - 1, y, colour);
        shadowLine(g, x, vy0, x, vy0 + length - 1, colour);
    }

    static void shadowLine(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int colour) {
        int left = Math.min(x0, x1);
        int right = Math.max(x0, x1) + 1;
        int top = Math.min(y0, y1);
        int bottom = Math.max(y0, y1) + 1;
        float a = (colour >>> 24) / 255.0F;
        g.fill(left + 1, top + 1, right + 1, bottom + 1, HudKit.fade(HudKit.BG, a * 0.90F));
        g.fill(left, top, right, bottom, colour);
    }
}
