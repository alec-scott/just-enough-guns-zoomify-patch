package ttv.migami.jeg.gametest;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.client.render.BulletTrailRenderer;
import ttv.migami.jeg.vehicle.projectile.SecondaryBlasts;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;

/**
 * Pins the AC-130H gun stations' numbers (design/ac130/BRIEF.md, Weapons; REVIEW-brief.md change 2):
 * <ul>
 *     <li>in the default left orbit (radius 128, height 96, 30 degrees of bank) the marked point lies inside every
 *     station's arc, near its centre, and the mounts clamp to -45..+10 elevation and +/-25 traverse;</li>
 *     <li>one gunner (seat 1) selects each gun with the weapon key; its round leaves the muzzle along the clamped bore and
 *     flies at least the gun's range (20 mm 400, 40 mm 600, 105 mm 800 blocks), and no other gun fires;</li>
 *     <li>each gun keeps its own magazine and reload: the 40 mm fires straight after the 105 mm while the 105 mm reloads,
 *     the 105 mm stays silent until its reload ends, and the 20 mm's belt is untouched by both.</li>
 * </ul>
 */
public final class Ac130GunnerClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final double ORBIT_RADIUS = 128.0D;
    private static final double ORBIT_HEIGHT = 96.0D;
    private static final float ORBIT_BANK = 30.0F;
    private int planeId = -1;

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        StringBuilder report = new StringBuilder();
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            var server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("gamerule spawn_mobs false");
            this.planeId = server.computeOnServer(s -> {
                Ac130Entity plane = ModEntities.AC130.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                plane.snapTo(0.5D, -60.0D, 0.5D, 0.0F, 0.0F);
                plane.addEnergy(plane.maxVehicleEnergy());
                s.overworld().addFreshEntity(plane);
                plane.vehicleInventory().setItem(0, new ItemStack(ModItems.AMMO.get(Reference.id("small_shell")).get(), 64));
                plane.vehicleInventory().setItem(1, new ItemStack(ModItems.AMMO.get(Reference.id("autocannon_shell")).get(), 64));
                plane.vehicleInventory().setItem(2, new ItemStack(ModItems.SHELL_105MM_HE.get(), 8));
                return plane.getId();
            });
            context.waitTicks(20);
            this.checkOrbitArcs(server, failures, report);

            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                player.teleportTo(0.5D, -59.0D, 0.5D);
                player.startRiding(this.plane(s), true, true);
            });
            context.waitTicks(20);
            this.reachSeat(context, server, Ac130Entity.GUNNER_SEAT, failures);
            double[][] cases = {
                    {Ac130Entity.STATION_20, Ac130Entity.RANGE_20, 2.0D},
                    {Ac130Entity.STATION_40, Ac130Entity.RANGE_40, 2.0D},
                    {Ac130Entity.STATION_105, Ac130Entity.RANGE_105, 5.0D}};
            for (double[] station : cases) {
                this.fireStation(context, server, (int) station[0], station[1], (float) station[2], failures, report);
            }
            this.checkSeparateGuns(context, server, failures, report);
            this.checkImpact(context, server);
        }
        LOGGER.info("Ac130Gunner report:\n{}", report);
        if (!failures.isEmpty()) {
            throw new AssertionError("Ac130Gunner failed:\n" + failures);
        }
        LOGGER.info("Ac130GunnerClientGameTest COMPLETE");
    }

    private void checkImpact(ClientGameTestContext context, TestServerContext server) {
        server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().stopRiding());
        server.runCommand("forceload add -16 -32 144 32");
        server.runCommand("gamemode creative @a");
        server.runCommand("tp @a 112.5 12 -4.5 0 90");
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
        });
        context.runOnClient(mc -> mc.player.getAbilities().flying = true);
        var aim = new Ac130Entity.StationAim(-36.0F, 0.0F, false);
        context.waitTicks(60);
        context.runOnClient(mc -> mc.options.hideGui = true);
        server.runOnServer(s -> {
            var level = s.overworld();
            Ac130Entity plane = this.plane(s);
            plane.snapTo(0.5D, 18.0D, 0.5D, 0.0F, 0.0F);
            var shell = new ShellEntity(ModEntities.CANNON_SHELL.get(), level, s.getPlayerList().getPlayers().getFirst(),
                    plane, plane.muzzle(Ac130Entity.GUN_105, aim, 1.0F), plane.worldBore(aim, 1.0F).scale(24.7D),
                    Ac130Entity.BALLISTICS_105, Ac130Entity.HE_105);
            LOGGER.info("105 test launch {} motion {}", shell.position(), shell.getDeltaMovement());
            if (!level.addFreshEntity(shell)) throw new AssertionError("105 test shell spawn failed");
        });
        final int flashes = 4;
        int expected = flashes;
        for (int tick = 0; tick < 65 && expected >= 0; tick++) {
            context.waitTick();
            int pending = server.computeOnServer(s -> SecondaryBlasts.pending());
            if (pending == expected || (expected < flashes && pending < expected)) {
                expected = pending - 1;
                capture(context, "impact_" + (flashes - pending));
            } else if (expected == flashes && tick >= 2 && tick <= 5) {
                capture(context, "approach_" + tick);
            }
        }
        context.runOnClient(mc -> mc.options.hideGui = false);
        server.runCommand("forceload remove -16 -32 144 32");
        if (expected >= 0) throw new AssertionError("Missing staged 105 mm blasts, expected pending count " + expected);
    }

    private static void capture(ClientGameTestContext context, String phase) {
        context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
        context.takeScreenshot("ac130_105_" + phase);
    }

    /** Banks the parked aircraft into the default orbit's attitude and checks where the marked point sits in each arc. */
    private void checkOrbitArcs(TestServerContext server, StringBuilder failures, StringBuilder report) {
        String result = server.computeOnServer(s -> {
            Ac130Entity plane = this.plane(s);
            StringBuilder out = new StringBuilder();
            float bank = ORBIT_BANK;
            plane.setRoll(bank);
            if (port(plane).y > 0.0D) {
                bank = -ORBIT_BANK;
                plane.setRoll(bank);
            }
            Vec3 port = port(plane);
            Vec3 level = new Vec3(port.x, 0.0D, port.z).normalize();
            Vec3 marked = plane.position().add(level.scale(ORBIT_RADIUS)).add(0.0D, -ORBIT_HEIGHT, 0.0D);
            for (int station = Ac130Entity.STATION_20; station <= Ac130Entity.STATION_105; station++) {
                Vec3 muzzle = plane.muzzle(plane.mount(station), new Ac130Entity.StationAim(0.0F, 0.0F, false), 1.0F);
                Ac130Entity.StationAim aim = plane.stationAim(marked.subtract(muzzle), 1.0F);
                out.append(String.format(Locale.ROOT, "station %d: marked point at elevation %.2f, traverse %.2f%s%n",
                        station, aim.elevation(), aim.traverse(), aim.outOfArc() ? " OUT OF ARC" : ""));
                float centre = (Ac130Entity.MIN_ELEVATION + Ac130Entity.MAX_ELEVATION) / 2.0F;
                if (aim.outOfArc() || aim.elevation() < centre - 12.0F || aim.elevation() > centre + 15.0F
                        || Math.abs(aim.traverse()) > 3.0F) {
                    out.append("FAIL station ").append(station).append(" does not hold the marked point near its arc centre\n");
                }
            }
            Ac130Entity.StationAim down = plane.stationAim(new Vec3(0.0D, -1.0D, 0.0D), 1.0F);
            Ac130Entity.StationAim ahead = plane.stationAim(plane.worldBore(new Ac130Entity.StationAim(0.0F, 89.0F, false), 1.0F), 1.0F);
            out.append(String.format(Locale.ROOT, "straight down clamps to %.1f / %.1f (%s); dead ahead to %.1f / %.1f (%s)%n",
                    down.elevation(), down.traverse(), down.outOfArc(), ahead.elevation(), ahead.traverse(), ahead.outOfArc()));
            if (!down.outOfArc() || Math.abs(down.elevation() - Ac130Entity.MIN_ELEVATION) > 0.01F
                    || !ahead.outOfArc() || Math.abs(ahead.traverse() - Ac130Entity.MAX_TRAVERSE) > 0.01F) {
                out.append("FAIL the mounts do not clamp to -45..+10 and +/-25\n");
            }
            plane.setRoll(0.0F);
            return out.toString();
        });
        report.append(result);
        result.lines().filter(line -> line.startsWith("FAIL")).forEach(line -> failures.append(line).append('\n'));
    }

    private static Vec3 port(Ac130Entity plane) {
        Vector3d port = plane.poseRotation(1.0F).transform(new Vector3d(1.0D, 0.0D, 0.0D));
        return new Vec3(port.x, port.y, port.z);
    }

    private static void checkPerspectives(ClientGameTestContext context, int station) {
        context.runOnClient(mc -> {
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.player.yRotO = mc.player.getVehicle().getYRot() - 90.0F;
            mc.player.setYRot(mc.player.yRotO);
            mc.player.xRotO = 12.0F;
            mc.player.setXRot(mc.player.xRotO);
        });
        context.waitTicks(10);
        for (CameraType type : new CameraType[]{CameraType.THIRD_PERSON_BACK, CameraType.THIRD_PERSON_FRONT, CameraType.FIRST_PERSON}) {
            context.getInput().pressKey(options -> options.keyTogglePerspective);
            context.waitTicks(5);
            Vec3 before = checkCamera(context, station, type);
            if (!type.isFirstPerson()) {
                context.runOnClient(mc -> mc.player.turn(type.isMirrored() ? -160 : 160, type.isMirrored() ? -80 : 80));
                context.waitTicks(4);
                if (checkCamera(context, station, type).distanceTo(before) < 0.04D) {
                    throw new AssertionError("AC-130 gunner view stuck in " + type);
                }
            }
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("ac130_pov_" + station + "_" + type.name().toLowerCase(Locale.ROOT));
            if (station == Ac130Entity.STATION_20 && !type.isFirstPerson()) {
                context.getInput().holdMouse(1);
                context.waitTicks(14);
                context.runOnClient(mc -> {
                    var plane = (Ac130Entity) mc.player.getVehicle();
                    var camera = mc.gameRenderer.getMainCamera();
                    float partial = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
                    if (camera.position().distanceTo(plane.worldPoint(Ac130Entity.SENSOR_EYE, partial)) > 0.1D
                            || camera.getFov() > 30.0F) {
                        throw new AssertionError("F5 zoom missed shared sensor in " + type);
                    }
                });
                context.getInput().releaseMouse(1);
                context.waitTicks(10);
                checkCamera(context, station, type);
            }
        }
    }

    private static Vec3 checkCamera(ClientGameTestContext context, int station, CameraType type) {
        return context.computeOnClient(mc -> {
            var plane = (Ac130Entity) mc.player.getVehicle();
            var camera = mc.gameRenderer.getMainCamera();
            float partial = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
            Vec3 eye = plane.worldPoint(Ac130Entity.eye(station), partial);
            Vec3 offset = camera.position().subtract(eye);
            if (mc.options.getCameraType() != type || plane.selectedStation() != station) {
                throw new AssertionError("Unexpected gunner perspective or station");
            }
            if (type.isFirstPerson()) {
                if (offset.length() > 0.1D) throw new AssertionError("F5 did not return to port " + station);
            } else if (!type.isMirrored()) {
                Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
                if (look.dot(mc.player.getViewVector(partial)) < 0.999D || offset.length() < 2.0D) {
                    throw new AssertionError("Rear F5 failed to follow gunner look outside port " + station);
                }
            } else {
                Vec3 focus = plane.worldPoint(Ac130Entity.eye(station).add(0.6D, -0.3D, 0), partial);
                Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
                Vector3d local = plane.poseRotation(partial).transformInverse(new Vector3d(offset.x, offset.y, offset.z));
                if (local.x < 3 || local.z < 0.1D
                        || look.dot(focus.subtract(camera.position()).normalize()) < 0.995D) {
                    throw new AssertionError("Gunner camera missed port " + station + " in " + type + " at " + local);
                }
            }
            return Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        });
    }

    private void fireStation(ClientGameTestContext context, TestServerContext server, int station, double range, float elevation,
                             StringBuilder failures, StringBuilder report) {
        this.select(context, server, station, failures);
        checkPerspectives(context, station);
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.waitTicks(station == Ac130Entity.STATION_20 ? 260 : 170);
        Ac130Entity.StationAim wanted = new Ac130Entity.StationAim(elevation, 0.0F, false);
        double[] aim = server.computeOnServer(s -> {
            Ac130Entity plane = this.plane(s);
            Vec3 bore = plane.worldBore(wanted, 1.0F);
            return new double[]{bore.x, bore.y, bore.z};
        });
        Vec3 bore = new Vec3(aim[0], aim[1], aim[2]);
        context.runOnClient(mc -> {
            float yaw = (float) Math.toDegrees(Math.atan2(-bore.x, bore.z));
            float pitch = (float) -Math.toDegrees(Math.asin(bore.y));
            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.player.yRotO = yaw;
            mc.player.xRotO = pitch;
        });
        context.waitTicks(5);
        int[] all = this.allShots(server);
        int before = all[station - 1];
        Map<Integer, double[]> tracked = new HashMap<>();
        context.getInput().holdKey(options -> options.keyAttack);
        boolean sawFarTracer = false;
        for (int tick = 0; tick < 70; tick++) {
            if (tick == (station == Ac130Entity.STATION_20 ? 6 : 2)) {
                context.getInput().releaseKey(options -> options.keyAttack);
            }
            context.waitTick();
            server.runOnServer(s -> this.track(s, station, wanted, tracked));
            if (station == Ac130Entity.STATION_105 && !sawFarTracer) {
                sawFarTracer = context.computeOnClient(mc -> tracked.entrySet().stream()
                        .anyMatch(e -> e.getValue()[0] > 300 && BulletTrailRenderer.hasTrail(e.getKey())));
            }
        }
        context.getInput().releaseKey(options -> options.keyAttack);
        if (station == Ac130Entity.STATION_105 && !sawFarTracer) failures.append("Missing distant 105 mm tracer\n");
        int[] after = this.allShots(server);
        int fired = after[station - 1] - before;
        for (int other = Ac130Entity.STATION_20; other <= Ac130Entity.STATION_105; other++) {
            if (other != station && after[other - 1] != all[other - 1]) {
                failures.append("station ").append(other).append(" fired while station ").append(station).append(" was selected\n");
            }
        }
        double farthest = tracked.values().stream().mapToDouble(r -> r[0]).max().orElse(0.0D);
        double offBore = tracked.values().stream().mapToDouble(r -> r[1]).max().orElse(99.0D);
        report.append(String.format(Locale.ROOT, "station %d: %d rounds, %d tracked, farthest %.0f blocks from the muzzle, "
                + "worst start %.2f blocks off the bore%n", station, fired, tracked.size(), farthest, offBore));
        if (fired < 1 || tracked.isEmpty()) failures.append("station ").append(station).append(" did not fire\n");
        if (farthest < range) failures.append(String.format(Locale.ROOT, "station %d's rounds stopped at %.0f, short of %.0f%n", station, farthest, range));
        if (offBore > 0.6D) failures.append(String.format(Locale.ROOT, "station %d's round left %.2f blocks off its bore%n", station, offBore));
    }

    /** For each new round: the farthest it got from where it was first seen, and how far that first sighting sat off the bore. */
    private void track(MinecraftServer s, int station, Ac130Entity.StationAim wanted, Map<Integer, double[]> tracked) {
        Ac130Entity plane = this.plane(s);
        Vec3 muzzle = plane.muzzle(station == Ac130Entity.STATION_20 ? Ac130Entity.GUN_20_FORWARD : plane.mount(station), wanted, 1.0F);
        Vec3 bore = plane.worldBore(wanted, 1.0F);
        for (Entity entity : s.overworld().getAllEntities()) {
            if (!(entity instanceof BulletEntity) && !(entity instanceof ShellEntity)) continue;
            double[] row = tracked.get(entity.getId());
            if (row == null) {
                if (entity.position().distanceTo(muzzle) > 60.0D) continue;
                if (entity instanceof ShellEntity shell && station == Ac130Entity.STATION_105
                        && (shell.warhead() != Ac130Entity.HE_105 || shell.warhead().blastDamage() < 400.0F)) {
                    throw new AssertionError("105 mm did not use the stronger AC-130 impact");
                }
                Vec3 along = entity.position().subtract(muzzle);
                Vec3 nearestAft = station == Ac130Entity.STATION_20
                        ? entity.position().subtract(plane.muzzle(Ac130Entity.GUN_20_AFT, wanted, 1.0F)) : along;
                double off = Math.min(along.cross(bore).length(), nearestAft.cross(bore).length());
                tracked.put(entity.getId(), new double[]{0.0D, off, entity.getX(), entity.getY(), entity.getZ()});
                continue;
            }
            row[0] = Math.max(row[0], entity.position().distanceTo(muzzle));
        }
    }

    /**
     * The 105 mm fires its one round, the gunner switches straight to the 40 mm and fires it during the 105 mm's reload,
     * then switches back: the 105 mm must stay silent until its own reload ends. The 20 mm's belt is not touched.
     */
    private void checkSeparateGuns(ClientGameTestContext context, TestServerContext server, StringBuilder failures, StringBuilder report) {
        this.select(context, server, Ac130Entity.STATION_40, failures);
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.waitTicks(120);
        this.select(context, server, Ac130Entity.STATION_105, failures);
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.waitTicks(170);
        int[] ammo = this.slotAmmo(server);
        int[] shots = this.allShots(server);
        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(3);
        context.getInput().releaseKey(options -> options.keyAttack);
        int reload105 = server.computeOnServer(s -> this.plane(s).vehicleWeaponSlotReloadTicks(Ac130Entity.STATION_105 - 1));
        this.select(context, server, Ac130Entity.STATION_40, failures);
        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(3);
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(2);
        int[] mid = this.allShots(server);
        int[] midAmmo = this.slotAmmo(server);
        this.select(context, server, Ac130Entity.STATION_105, failures);
        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(10);
        context.getInput().releaseKey(options -> options.keyAttack);
        int[] end = this.allShots(server);
        int[] endAmmo = this.slotAmmo(server);
        int fired105 = mid[2] - shots[2];
        int fired40 = mid[1] - shots[1];
        int refired105 = end[2] - mid[2];
        report.append(String.format(Locale.ROOT, "separate guns: ammo before %d/%d/%d, after the 105 and 40 %d/%d/%d, at the end %d/%d/%d; "
                        + "105 mm fired %d (reload %d ticks), 40 mm fired %d during it, 105 mm refired %d while reloading%n",
                ammo[0], ammo[1], ammo[2], midAmmo[0], midAmmo[1], midAmmo[2], endAmmo[0], endAmmo[1], endAmmo[2],
                fired105, reload105, fired40, refired105));
        if (fired105 != 1) failures.append("the 105 mm fired ").append(fired105).append(" rounds from a one-round breech\n");
        if (reload105 <= 0) failures.append("the 105 mm did not start its reload after firing\n");
        if (fired40 < 1) failures.append("the 40 mm could not fire during the 105 mm's reload\n");
        if (refired105 != 0) failures.append("the 105 mm fired again during its reload\n");
        if (midAmmo[1] != ammo[1] - fired40) failures.append("the 40 mm's magazine did not drop by its own rounds\n");
        if (end[0] != shots[0] || endAmmo[0] != ammo[0]) failures.append("the 20 mm's belt changed while it was not selected\n");
    }

    /** Steps the gunner's weapon key until the station's gun is selected. */
    private void select(ClientGameTestContext context, TestServerContext server, int station, StringBuilder failures) {
        for (int press = 0; press < 4 && this.selected(server) != station; press++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(4);
        }
        if (this.selected(server) != station) failures.append("the weapon key could not select station ").append(station).append('\n');
    }

    private int selected(TestServerContext server) {
        return server.computeOnServer(s -> this.plane(s).selectedStation());
    }

    private int[] allShots(TestServerContext server) {
        return server.computeOnServer(s -> {
            Ac130Entity plane = this.plane(s);
            return new int[]{plane.shots(Ac130Entity.STATION_20), plane.shots(Ac130Entity.STATION_40), plane.shots(Ac130Entity.STATION_105)};
        });
    }

    /** Rounds loaded per slot; the weapons are listed 20, 40, 105 mm in ac130.json. */
    private int[] slotAmmo(TestServerContext server) {
        return server.computeOnServer(s -> {
            Ac130Entity plane = this.plane(s);
            return new int[]{plane.vehicleWeaponSlotAmmo(0), plane.vehicleWeaponSlotAmmo(1), plane.vehicleWeaponSlotAmmo(2)};
        });
    }

    private void reachSeat(ClientGameTestContext context, TestServerContext server, int seat, StringBuilder failures) {
        for (int press = 0; press < 6 && this.seat(server) != seat; press++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
            context.waitTicks(10);
        }
        if (this.seat(server) != seat) failures.append("the player could not reach seat ").append(seat).append('\n');
    }

    private int seat(TestServerContext server) {
        return server.computeOnServer(s -> this.plane(s).getSeatIndex(s.getPlayerList().getPlayers().getFirst()));
    }

    private Ac130Entity plane(MinecraftServer server) {
        return (Ac130Entity) server.overworld().getEntity(this.planeId);
    }
}
