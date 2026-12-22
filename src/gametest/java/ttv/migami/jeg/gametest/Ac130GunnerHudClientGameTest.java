package ttv.migami.jeg.vehicle.client.overlay;

import java.io.IOException;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.item.ItemStack;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class Ac130GunnerHudClientGameTest implements FabricClientGameTest {
    private static final int[] GUI_SCALES = {2, 3, 4};

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("time set noon");
            server.runCommand("summon jeg:a10 30 -60 20");
            server.runCommand("summon jeg:ac130 0 -60 20 {LoadedWeaponAmmo:[{WeaponSlot:0,LoadedAmmo:142},"
                    + "{WeaponSlot:1,LoadedAmmo:8},{WeaponSlot:2,LoadedAmmo:1}]}");
            world.getClientLevel().waitForChunksRender();
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.getWindow().setWindowed(1280, 960);
            });
            setScale(context, 3);
            server.runCommand("ride @p mount @e[type=jeg:a10,limit=1]");
            context.waitTicks(60);
            podFrame(context, "ac130_hud_a10_before");
            server.runCommand("ride @p dismount");
            server.runCommand("ride @p mount @e[type=jeg:ac130,limit=1]");
            context.waitTicks(16);
            assertGunnerView(context, false);
            if (context.computeOnClient(Ac130Sensor::showLockPrompt)) {
                throw new AssertionError("Lock prompt must not show in pilot seat");
            }
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
            context.waitTicks(16);
            assertGunnerView(context, true);
            if (context.computeOnClient(Ac130Sensor::showLockPrompt)) {
                throw new AssertionError("Lock prompt must not show unzoomed");
            }
            checkLockPromptStates(context, server);
            Vec3 point = context.computeOnClient(mc -> groundAhead(mc.gameRenderer.getMainCamera(), 0));
            Vec3 outsidePoint = context.computeOnClient(mc -> groundAhead(mc.gameRenderer.getMainCamera(), 1.1F));
            server.runCommand(String.format(java.util.Locale.ROOT,
                    "summon minecraft:cow %.1f -60 %.1f {NoAI:1b,Silent:1b,PersistenceRequired:1b}",
                    outsidePoint.x, outsidePoint.z));
            server.runCommand(String.format(java.util.Locale.ROOT,
                    "summon minecraft:cow %.1f -60 %.1f {NoAI:1b,Silent:1b,PersistenceRequired:1b}",
                    point.x + 2.0D, point.z));
            checkLiveBore(context, server);
            server.runOnServer(s -> ((Ac130Entity) s.getPlayerList().getPlayers().getFirst().getVehicle())
                    .vehicleInventory().setItem(0, new ItemStack(ModItems.AMMO.get(Reference.id("autocannon_shell")).get(), 16)));
            for (boolean night : new boolean[]{false, true}) {
                server.runCommand("time set " + (night ? "midnight" : "noon"));
                context.waitTicks(80);
                for (int scale : GUI_SCALES) {
                    setScale(context, scale);
                    if (scale == 4 && context.computeOnClient(mc -> mc.getWindow().getGuiScaledWidth()) != 320) {
                        throw new AssertionError("Expected 320 GUI units for compact sensor coverage");
                    }
                    String prefix = "ac130_hud_s" + scale + (night ? "_night" : "_day");
                    int slot = scale - 2;
                    if (!night && slot == 0) {
                        selectSlot(context, 1);
                        context.getInput().pressKey(options -> KeyBindings.RELOAD);
                        context.waitTicks(8);
                    }
                    selectSlot(context, slot);
                    if (scale == 3) {
                        clearLock(context, server);
                        context.getInput().holdMouse(1);
                        context.waitTicks(16);
                        capture(context, prefix + "_sensor_unlocked");
                        context.getInput().releaseMouse(1);
                        context.waitTicks(10);
                    }
                    seedLock(context, server, point);
                    if (!night && slot == 0) {
                        context.runOnClient(mc -> {
                            VehicleEntity aircraft = (VehicleEntity) mc.player.getVehicle();
                            if (aircraft.vehicleWeaponSlotAmmo(0) != 142 || aircraft.vehicleWeaponSlotAmmo(2) != 1
                                    || aircraft.vehicleWeaponSlotReloadTicks(1) <= 0) {
                                throw new AssertionError("Expected independently loaded slots and a background reload");
                            }
                        });
                    }
                    capture(context, prefix + "_first_person");
                    context.getInput().holdMouse(1);
                    context.waitTicks(16);
                    boolean compare = !night && scale == 3;
                    captureSensor(context, prefix + "_sensor_normal", Ac130Sensor.Mode.NORMAL, compare);
                    sensorMode(context, Ac130Sensor.Mode.TV);
                    if (scale >= 3) {
                        captureSensor(context, prefix + "_sensor_tv", Ac130Sensor.Mode.TV, compare);
                    }
                    sensorMode(context, Ac130Sensor.Mode.THERMAL);
                    if (compare) capture(context, prefix + "_thermal_track");
                    seedLock(context, server, outsidePoint);
                    if (!context.computeOnClient(Ac130Sensor::outOfArc)) {
                        throw new AssertionError("Expected the thermal lock to be outside the selected gun's arc");
                    }
                    captureSensor(context, prefix + "_sensor_thermal", Ac130Sensor.Mode.THERMAL, compare);
                    sensorMode(context, Ac130Sensor.Mode.NORMAL);
                    if (compare) capture(context, prefix + "_normal_restored");
                    context.getInput().releaseMouse(1);
                    context.waitTicks(12);
                }
            }
            server.runCommand("tp @e[type=jeg:a10,limit=1] 30 -60 -20");
            checkThermalCrowd(context, server, point);
            server.runCommand("tp @e[type=jeg:a10,limit=1] 30 -60 20");
            checkPassLifetime(context, server, point);
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
            context.waitTicks(12);
            assertGunnerView(context, false);
            if (!context.computeOnClient(mc -> mc.player.getVehicle() instanceof Ac130Entity vehicle
                    && vehicle.getSeatIndex(mc.player) == 0)) throw new AssertionError("Expected pilot after one switch");
            context.getInput().holdMouse(1);
            context.waitTicks(12);
            if (context.computeOnClient(Ac130Sensor::showLockPrompt)) {
                throw new AssertionError("Lock prompt must not show in non-gunner seats even while zoomed");
            }
            context.getInput().releaseMouse(1);
            context.waitTicks(8);
            server.runCommand("ride @p dismount");
            server.runCommand("time set noon");
            server.runCommand("ride @p mount @e[type=jeg:a10,limit=1]");
            setScale(context, 3);
            context.waitTicks(80);
            podFrame(context, "ac130_hud_a10_after");
        }
        context.waitTicks(5);
        if (context.computeOnClient(mc -> Ac130SensorPass.lifetime()[0]) != 0) {
            throw new AssertionError("The sensor kept its GPU copy after leaving the world");
        }
    }

    /**
     * Sixty mobs shut in a stone box, summoned first so they come first in entity order and nearer than the one cow in
     * the open at the lock: the thermal slots must still go to the visible cow (it glows), and the box stays cold.
     */
    private static void checkThermalCrowd(ClientGameTestContext context, TestServerContext server, Vec3 point) {
        server.runCommand("time set noon");
        server.runCommand("kill @e[type=minecraft:cow]");
        // Keep the pixel probes within client mob range and away from the center HUD markings.
        Vec3 origin = context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().position());
        Vec3 along = new Vec3(point.x - origin.x, 0, point.z - origin.z).normalize();
        Vec3 side = new Vec3(-along.z, 0, along.x);
        Vec3 near = new Vec3(origin.x, -60, origin.z).add(along.scale(44));
        seedLock(context, server, near);
        context.getInput().holdMouse(1);
        context.waitTicks(24);
        Vec3 eye = context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().position());
        Vec3 open = near.subtract(side.scale(3.8));
        // Uncrowded first: one cow, so no ranking and no line-of-sight checks, and it glows through the depth test alone.
        String openCow = String.format(java.util.Locale.ROOT,
                "summon minecraft:cow %.2f -60 %.2f {Rotation:[0f,0f],NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"jeg_hot\"]}", open.x, open.z);
        server.runCommand(openCow);
        cycleTo(context, Ac130Sensor.Mode.THERMAL);
        context.waitTicks(20);
        double sparseHot = thermalShares(context, open, null, "ac130_thermal_sparse")[0];
        int[] sparse = context.computeOnClient(mc -> Ac130SensorPass.lastSelection());
        long cows = context.computeOnClient(mc -> mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.cow.Cow.class,
                new net.minecraft.world.phys.AABB(open, open.add(0, 2, 0)).inflate(1)).stream().count());
        if (cows != 1 || sparse[0] != 1 || sparse[2] != 0 || sparse[3] != 0) {
            System.out.println("Client cows=" + cows + " eye=" + eye + " fixture=" + open + " pass="
                    + context.computeOnClient(mc -> Ac130SensorPass.status(Ac130Sensor.Mode.THERMAL)));
            throw new AssertionError("An uncrowded thermal view must not rank or ray-test: " + java.util.Arrays.toString(sparse));
        }
        if (sparseHot < 0.25) throw new AssertionError("The lone cow is not hot in thermal (" + sparseHot + ")");
        server.runCommand("kill @e[type=minecraft:cow]");
        context.waitTicks(50); // Let the death animation and smoke clear before reusing the same position.
        Vec3 box = near.subtract(along.scale(9)).add(side.scale(4.1));
        int bx = (int) Math.floor(box.x), bz = (int) Math.floor(box.z);
        server.runCommand(String.format(java.util.Locale.ROOT, "fill %d -60 %d %d -56 %d minecraft:stone hollow", bx - 3, bz - 3, bx + 3, bz + 3));
        for (int i = 0; i < 60; i++) {
            server.runCommand(String.format(java.util.Locale.ROOT,
                    "summon minecraft:cow %.2f -59 %.2f {NoAI:1b,Silent:1b,PersistenceRequired:1b}",
                    bx - 1.5D + (i % 5) * 0.9D, bz - 1.5D + (i / 5 % 5) * 0.9D));
        }
        server.runCommand(openCow);
        context.waitTicks(30);
        for (int i = 0; i < 20 && context.computeOnClient(mc -> Ac130SensorPass.lastSelection()[4]) < 61; i++) {
            context.waitTick();
        }
        int[] selection = context.computeOnClient(mc -> Ac130SensorPass.lastSelection());
        System.out.println("Thermal selection " + java.util.Arrays.toString(selection) + " eye=" + eye
                + " open=" + open + " box=" + box + " sparseHot=" + sparseHot);
        if (selection[4] < 61) throw new AssertionError("Incomplete sight cache before capture: " + selection[4]);
        if (selection[0] < Ac130SensorPass.LIMIT + 1) {
            throw new AssertionError("The crowd fixture put only " + selection[0] + " mobs in view");
        }
        if (selection[1] < 1) {
            throw new AssertionError("No visible mob got a thermal slot among " + selection[0] + " in view");
        }
        if (selection[3] != 1) throw new AssertionError("A crowded thermal view must rank its mobs");
        if (selection[2] > Ac130SensorPass.CHECKS_PER_FRAME) {
            throw new AssertionError("Line-of-sight checks exceeded the per-frame budget: " + selection[2]);
        }
        Vec3 wall = new Vec3(bx + 0.5, -58, bz + 0.5);
        double[] shares = thermalShares(context, open, wall, "ac130_thermal_crowd");
        double hot = shares[0], boxHot = shares[1];
        org.slf4j.LoggerFactory.getLogger("jeg-gametest").info(String.format(java.util.Locale.ROOT,
                "AC-130 thermal crowd: %d in view, %d visible in slots, %d sight checks; hot share at the open cow %.2f, at the box %.2f",
                selection[0], selection[1], selection[2], hot, boxHot));
        if (hot < 0.25) throw new AssertionError("The visible cow behind the crowd is not hot in thermal (" + hot + ")");
        if (boxHot > 0.05) throw new AssertionError("Mobs inside the stone box glow through it (" + boxHot + ")");
        int cached = context.computeOnClient(mc -> Ac130SensorPass.lastSelection()[4]);
        server.runCommand("kill @e[type=minecraft:cow]");
        context.waitTicks(130);
        int aged = context.computeOnClient(mc -> Ac130SensorPass.lastSelection()[4]);
        org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("AC-130 thermal sight cache: {} entries with the crowd, {} after 130 ticks without it", cached, aged);
        if (cached < 61 || aged != 0) throw new AssertionError("Cached sight entries did not age out: " + cached + " -> " + aged);
    }

    private static float[] thermalProbes(ClientGameTestContext context, Vec3 ground, Vec3 wall) {
        return context.computeOnClient(mc -> {
            var cows = mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.cow.Cow.class,
                    new net.minecraft.world.phys.AABB(ground, ground.add(0, 2, 0)).inflate(1));
            if (cows.size() != 1 || !cows.getFirst().isAlive()) throw new AssertionError("Expected one live open cow");
            var cow = cows.getFirst();
            var camera = mc.gameRenderer.getMainCamera();
            float[] out = new float[wall == null ? 2 : 4];
            project(mc, camera, cow.position().add(0, cow.getBbHeight() * 0.66, 0), out, 0);
            if (wall != null) project(mc, camera, wall, out, 2);
            return out;
        });
    }

    private static double[] thermalShares(ClientGameTestContext context, Vec3 ground, Vec3 wall, String name) {
        float[] at = thermalProbes(context, ground, wall);
        Path shot = capture(context, name);
        float[] after = thermalProbes(context, ground, wall);
        try {
            var image = ImageIO.read(shot.toFile());
            for (int i = 0; i < at.length; i++) {
                int size = i % 2 == 0 ? image.getWidth() : image.getHeight();
                if (Math.abs(at[i] - after[i]) * size > 1) throw new AssertionError("Unstable projection in " + name);
            }
            double hot = hotShare(image, at[0], at[1], 7);
            return wall == null ? new double[]{hot} : new double[]{hot, hotShare(image, at[2], at[3], 5)};
        } catch (IOException e) {
            throw new AssertionError("Cannot read " + shot, e);
        }
    }

    private static void injectSensorFailure() {
        try {
            var field = Ac130SensorPass.class.getDeclaredField("PASS");
            field.setAccessible(true);
            var pass = field.get(null);
            var fail = pass.getClass().getDeclaredMethod("fail", RuntimeException.class);
            fail.setAccessible(true);
            fail.invoke(pass, new IllegalStateException("test failure"));
            var release = Ac130SensorPass.class.getDeclaredMethod("release");
            release.setAccessible(true);
            release.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Could not inject sensor failure", e);
        }
    }

    /**
     * A failed pass says so on the HUD and comes back by itself; a reset frees and lazily rebuilds the GPU copy; a quick
     * mode toggle does not reallocate it; and it is released after the sensor has been idle for 30 s.
     */
    private static void checkPassLifetime(ClientGameTestContext context, TestServerContext server, Vec3 point) {
        cycleTo(context, Ac130Sensor.Mode.THERMAL);
        context.waitTicks(4);
        context.runOnClient(mc -> injectSensorFailure());
        context.waitTick();
        context.runOnClient(mc -> {
            if (Ac130SensorPass.status(Ac130Sensor.Mode.THERMAL) != Ac130SensorPass.Status.OFFLINE
                    || !Ac130Sensor.modeText(Ac130Sensor.Mode.THERMAL).endsWith("OFFLINE")) {
                throw new AssertionError("A failed sensor pass must show OFFLINE on the HUD");
            }
        });
        capture(context, "ac130_sensor_offline");
        for (int i = 0; i < 160 && context.computeOnClient(mc ->
                Ac130SensorPass.status(Ac130Sensor.Mode.THERMAL) != Ac130SensorPass.Status.READY); i++) context.waitTick();
        context.runOnClient(mc -> {
            if (Ac130SensorPass.status(Ac130Sensor.Mode.THERMAL) != Ac130SensorPass.Status.READY
                    || Ac130SensorPass.lifetime()[0] != 1) {
                throw new AssertionError("The sensor pass did not recover after its retry delay");
            }
        });
        int resets = context.computeOnClient(mc -> Ac130SensorPass.lifetime()[3]);
        context.runOnClient(mc -> Ac130SensorPass.reset());
        context.waitTicks(3);
        int[] afterReset = context.computeOnClient(mc -> Ac130SensorPass.lifetime());
        if (afterReset[3] != resets + 1 || afterReset[0] != 1) {
            throw new AssertionError("A reset must clear and lazily rebuild the sensor copy");
        }
        int allocations = afterReset[1];
        cycleTo(context, Ac130Sensor.Mode.NORMAL);
        cycleTo(context, Ac130Sensor.Mode.TV);
        cycleTo(context, Ac130Sensor.Mode.THERMAL);
        context.waitTicks(4);
        if (context.computeOnClient(mc -> Ac130SensorPass.lifetime()[1]) != allocations) {
            throw new AssertionError("A quick mode toggle reallocated the sensor copy");
        }
        context.runOnClient(mc -> mc.getWindow().setWindowed(1152, 864));
        context.waitTicks(12);
        int[] resized = context.computeOnClient(mc -> Ac130SensorPass.lifetime());
        if (resized[0] != 1 || resized[1] <= allocations || resized[2] <= afterReset[2]) {
            throw new AssertionError("Sensor did not replace its scene copy on resize");
        }
        context.runOnClient(mc -> mc.getWindow().setWindowed(1280, 960));
        context.waitTicks(12);
        cycleTo(context, Ac130Sensor.Mode.NORMAL);
        context.getInput().releaseMouse(1);
        context.waitTicks(610);
        if (context.computeOnClient(mc -> Ac130SensorPass.lifetime()[0]) != 0) {
            throw new AssertionError("The sensor kept its GPU copy after 30 s idle");
        }
    }

    private static void cycleTo(ClientGameTestContext context, Ac130Sensor.Mode wanted) {
        for (int i = 0; i < 3 && context.computeOnClient(Ac130Sensor::mode) != wanted; i++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_TOW);
            context.waitTicks(8);
        }
        if (context.computeOnClient(Ac130Sensor::mode) != wanted) throw new AssertionError("Expected sensor mode " + wanted);
    }

    /** Screen position of a world point in the last frame, as fractions of the window. */
    private static void project(net.minecraft.client.Minecraft mc, net.minecraft.client.Camera camera, Vec3 point, float[] out, int at) {
        Vector3f local = camera.rotation().conjugate(new org.joml.Quaternionf()).transform(point.subtract(camera.position()).toVector3f());
        if (!(local.z < 0)) throw new AssertionError("Thermal probe behind camera");
        float aspect = (float) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        float tanHalf = (float) Math.tan(Math.toRadians(camera.getFov() * 0.5D));
        out[at] = 0.5F + local.x / -local.z / (tanHalf * aspect) * 0.5F;
        out[at + 1] = 0.5F - local.y / -local.z / tanHalf * 0.5F;
    }

    /** Share of thermal-hot (near white) pixels in a square around a screen point. */
    private static double hotShare(java.awt.image.BufferedImage image, float fx, float fy, int radius) {
        int cx = Math.round(fx * image.getWidth()), cy = Math.round(fy * image.getHeight());
        int hot = 0, count = 0;
        for (int y = cy - radius; y <= cy + radius; y++) {
            for (int x = cx - radius; x <= cx + radius; x++) {
                if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
                    throw new AssertionError("Clipped thermal probe at " + cx + ", " + cy);
                }
                int rgb = image.getRGB(x, y);
                if ((rgb >> 16 & 255) > 190 && (rgb >> 8 & 255) > 190 && (rgb & 255) > 190) hot++;
                count++;
            }
        }
        return count == 0 ? 0 : hot / (double) count;
    }

    private static void checkLiveBore(ClientGameTestContext context, TestServerContext server) {
        selectSlot(context, 0);
        context.getInput().holdMouse(1);
        context.waitTicks(16);
        Vec3 withinArc = mountPoint(server, -6, 0);
        for (float[] angles : new float[][]{{-6, 31}, {-6, -31}, {16, 0}, {-51, 0}}) {
            seedLock(context, server, mountPoint(server, angles[0], angles[1]));
            Ac130Sensor.Bore outside = checkBore(context, true);
            if (angles[1] == 31) capture(context, "ac130_live_bore_outside");

            seedLock(context, server, withinArc);
            Ac130Sensor.Bore inside = checkBore(context, false);
            if (Math.hypot(outside.x() - inside.x(), outside.y() - inside.y()) < 0.05) {
                throw new AssertionError("The zoomed bore marker did not follow the change in aim");
            }
        }
        Ac130Sensor.Bore autocannon = checkBore(context, false);
        Vec3 eye = context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().position());
        capture(context, "ac130_live_bore_inside");
        selectSlot(context, 2);
        Ac130Sensor.Bore howitzer = checkBore(context, false);
        if (Math.hypot(autocannon.x() - howitzer.x(), autocannon.y() - howitzer.y()) < 0.01) {
            throw new AssertionError("The zoomed bore marker did not update after selecting the 105 mm");
        }
        Vec3 switchedEye = context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().position());
        if (switchedEye.distanceTo(eye) > 0.01) {
            throw new AssertionError("Weapon selection moved the shared sensor camera");
        }
        capture(context, "ac130_live_bore_105");
        context.getInput().releaseMouse(1);
        context.waitTicks(12);
    }

    private static Vec3 mountPoint(TestServerContext server, float elevation, float traverse) {
        return server.computeOnServer(s -> {
            Ac130Entity plane = (Ac130Entity) s.getPlayerList().getPlayers().getFirst().getVehicle();
            var aim = new Ac130Entity.StationAim(elevation, traverse, false);
            return plane.worldPoint(Ac130Entity.GUN_20_FORWARD.trunnion(), 1.0F)
                    .add(plane.worldBore(aim, 1.0F).scale(120));
        });
    }

    private static Ac130Sensor.Bore checkBore(ClientGameTestContext context, boolean outOfArc) {
        return context.computeOnClient(mc -> {
            Ac130Sensor.Bore bore = Ac130Sensor.bore(mc);
            if (!Ac130Sensor.active(mc) || !Ac130Sensor.zoomed() || bore.outOfArc() != outOfArc
                    || !Float.isFinite(bore.x()) || !Float.isFinite(bore.y())) {
                throw new AssertionError("Expected a live zoomed bore, out of arc=" + outOfArc + ", got " + bore);
            }
            return bore;
        });
    }

    private static Vec3 groundAhead(net.minecraft.client.Camera camera, float yaw) {
        Vector3f ahead = camera.rotation().transform(new Vector3f(0, 0, -120)).rotateY(yaw);
        Vec3 ground = camera.position().add(ahead.x, ahead.y, ahead.z);
        return new Vec3(ground.x, -60, ground.z);
    }

    private static void clearLock(ClientGameTestContext context, TestServerContext server) {
        server.runOnServer(s -> ((Ac130Entity) s.getPlayerList().getPlayers().getFirst().getVehicle()).clearGunLock());
        context.waitTicks(3);
    }

    private static void checkLockPromptStates(ClientGameTestContext context, TestServerContext server) {
        clearLock(context, server);
        context.getInput().holdMouse(1);
        context.waitTicks(16);
        context.runOnClient(mc -> {
            if (!Ac130Sensor.showLockPrompt(mc) || !"Lock target".equals(Ac130Sensor.lockActionLabel(mc).getString())) {
                throw new AssertionError("Expected zoomed unlocked prompt 'Lock target', got " + Ac130Sensor.lockActionLabel(mc).getString());
            }
            String defaultKey = HudKit.keyName(KeyBindings.VEHICLE_SEEK).getString();
            if (!defaultKey.equals(Ac130Sensor.lockKeyLabel().getString())) {
                throw new AssertionError("Expected VEHICLE_SEEK keycap '" + defaultKey + "'");
            }
            var saved = com.mojang.blaze3d.platform.InputConstants.getKey(KeyBindings.VEHICLE_SEEK.saveString());
            try {
                KeyBindings.VEHICLE_SEEK.setKey(com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM.getOrCreate(org.lwjgl.glfw.GLFW.GLFW_KEY_F));
                if (!HudKit.keyName(KeyBindings.VEHICLE_SEEK).getString().equals(Ac130Sensor.lockKeyLabel().getString())) {
                    throw new AssertionError("Lock keycap did not track rebound VEHICLE_SEEK key");
                }
            } finally {
                KeyBindings.VEHICLE_SEEK.setKey(saved);
            }
        });
        Vec3 lockPt = context.computeOnClient(mc -> groundAhead(mc.gameRenderer.getMainCamera(), 0));
        seedLock(context, server, lockPt);
        context.runOnClient(mc -> {
            if (!Ac130Sensor.showLockPrompt(mc) || !"Release lock".equals(Ac130Sensor.lockActionLabel(mc).getString())) {
                throw new AssertionError("Expected zoomed locked prompt 'Release lock', got " + Ac130Sensor.lockActionLabel(mc).getString());
            }
        });
        clearLock(context, server);
        context.getInput().releaseMouse(1);
        context.waitTicks(12);
    }

    private static void seedLock(ClientGameTestContext context, TestServerContext server, Vec3 point) {
        server.runOnServer(s -> {
            Ac130Entity plane = (Ac130Entity) s.getPlayerList().getPlayers().getFirst().getVehicle();
            plane.setGunLock(point, -1);
        });
        context.waitTicks(3);
        context.runOnClient(mc -> {
            Ac130Entity vehicle = (Ac130Entity) mc.player.getVehicle();
            Vec3 synced = vehicle.gunLockPoint(1);
            if (synced == null || synced.distanceTo(point) > 0.01 || vehicle.gunLockEntityId() != -1) {
                throw new AssertionError("Expected a synchronized HUD ground lock");
            }
        });
    }

    private static void setScale(ClientGameTestContext context, int scale) {
        context.runOnClient(mc -> {
            mc.options.guiScale().set(scale);
            mc.resizeGui();
        });
        context.waitTicks(5);
        if (context.computeOnClient(mc -> mc.getWindow().getGuiScale()) != scale) {
            throw new AssertionError("Expected GUI scale " + scale);
        }
    }

    private static void assertGunnerView(ClientGameTestContext context, boolean expected) {
        context.runOnClient(mc -> {
            if (!(mc.player.getVehicle() instanceof Ac130Entity vehicle)
                    || (vehicle.getSeatIndex(mc.player) == Ac130Entity.GUNNER_SEAT) != expected
                    || Ac130WeaponStrip.isGunnerView(mc, vehicle) != expected) {
                throw new AssertionError("Unexpected AC-130 gunner HUD visibility, expected " + expected);
            }
        });
    }

    private static void selectSlot(ClientGameTestContext context, int slot) {
        for (int attempt = 0; attempt < 3; attempt++) {
            boolean selected = context.computeOnClient(mc -> {
                VehicleEntity vehicle = (VehicleEntity) mc.player.getVehicle();
                int index = vehicle.vehicleWeaponIndexForDisplaySlot(mc.player, slot);
                if (index < 0) throw new AssertionError("AC-130 gunner cannot use display slot " + slot);
                return vehicle.selectedVehicleWeaponIndex(mc.player) == index;
            });
            if (selected) {
                return;
            }
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(8);
        }
        throw new AssertionError("Vehicle weapon switch did not reach AC-130 HUD slot " + slot);
    }

    private static void sensorMode(ClientGameTestContext context, Ac130Sensor.Mode expected) {
        context.getInput().pressKey(options -> KeyBindings.VEHICLE_TOW);
        context.waitTicks(8);
        if (context.computeOnClient(Ac130Sensor::mode) != expected) {
            throw new AssertionError("Expected AC-130 sensor mode " + expected);
        }
    }

    private static void podFrame(ClientGameTestContext context, String name) {
        context.getInput().holdMouse(1);
        context.waitTicks(20);
        context.runOnClient(mc -> {
            if (!(mc.player.getVehicle() instanceof VehicleEntity vehicle) || !vehicle.isA10Vehicle()
                    || !vehicle.isJetPodView(mc.player) || Ac130WeaponStrip.isGunnerView(mc, vehicle)) {
                throw new AssertionError("Expected an A-10 pod without the AC-130 selector");
            }
        });
        capture(context, name);
        context.getInput().releaseMouse(1);
        context.waitTicks(8);
    }

    private static void captureSensor(ClientGameTestContext context, String name, Ac130Sensor.Mode mode, boolean compare) {
        Path reference = capture(context, name);
        if (!compare) return;
        for (CameraType type : new CameraType[]{CameraType.THIRD_PERSON_BACK, CameraType.THIRD_PERSON_FRONT}) {
            context.getInput().releaseMouse(1);
            context.waitTicks(8);
            context.runOnClient(mc -> mc.options.setCameraType(type));
            context.waitTicks(5);
            context.getInput().holdMouse(1);
            context.waitTicks(16);
            context.runOnClient(mc -> {
                var camera = mc.gameRenderer.getMainCamera();
                if (mc.options.getCameraType() != type || camera.isDetached() || !Ac130Sensor.showLockPrompt(mc)
                        || Ac130Sensor.mode(mc) != mode || camera.getFov() > 30) {
                    throw new AssertionError("Missing sensor presentation in " + type + " " + mode);
                }
            });
            String suffix = type.isMirrored() ? "_front" : "_rear";
            Path actual = capture(context, name + suffix);
            context.getInput().releaseMouse(1);
            if (mode == Ac130Sensor.Mode.NORMAL) {
                context.waitTicks(2);
                context.runOnClient(mc -> {
                    if (!Ac130Sensor.zoomView(mc) || mc.gameRenderer.getMainCamera().isDetached()) {
                        throw new AssertionError("Left the sensor before release finished in " + type);
                    }
                });
                capture(context, name + suffix + "_releasing");
            }
            context.waitTicks(8);
            context.runOnClient(mc -> {
                if (mc.options.getCameraType() != type || !mc.gameRenderer.getMainCamera().isDetached()
                        || Ac130Sensor.active(mc) || Ac130Sensor.zoomed()) {
                    throw new AssertionError("Did not restore " + type);
                }
            });
            if (mode == Ac130Sensor.Mode.NORMAL) capture(context, name + suffix + "_released");
            compareFrames(reference, actual);
        }
        context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
        context.getInput().holdMouse(1);
        context.waitTicks(16);
    }

    private static void compareFrames(Path reference, Path actual) {
        try {
            var a = ImageIO.read(reference.toFile());
            var b = ImageIO.read(actual.toFile());
            int w = a.getWidth(), h = a.getHeight();
            if (w != b.getWidth() || h != b.getHeight()) throw new AssertionError("Sensor resolution changed");
            // Compare local regions so a missing HUD element cannot disappear into a frame-wide average.
            for (int row = 0; row < 6; row++) {
                for (int col = 0; col < 8; col++) {
                    int changed = 0, count = 0;
                    for (int y = row * h / 6; y < (row + 1) * h / 6; y++) {
                        for (int x = col * w / 8; x < (col + 1) * w / 8; x++) {
                            int p = a.getRGB(x, y), q = b.getRGB(x, y);
                            int diff = Math.abs((p & 255) - (q & 255)) + Math.abs((p >> 8 & 255) - (q >> 8 & 255))
                                    + Math.abs((p >> 16 & 255) - (q >> 16 & 255));
                            if (diff > 120) changed++;
                            count++;
                        }
                    }
                    if (changed > count * 0.06) throw new AssertionError(actual + " differs in tile "
                            + col + "," + row + " by " + changed + "/" + count + " pixels");
                }
            }
        } catch (IOException e) {
            throw new AssertionError("Cannot compare " + actual, e);
        }
    }

    private static Path capture(ClientGameTestContext context, String name) {
        context.runOnClient(mc -> {
            if (!IrisApi.getInstance().isShaderPackInUse()) throw new AssertionError("Expected Photon for " + name);
            mc.gui.getChat().clearMessages(true);
        });
        context.waitTick();
        return context.takeScreenshot(name);
    }

}
