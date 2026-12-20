package ttv.migami.jeg.gametest;

import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;

/**
 * Pins the AC-130H gunner's ground lock (the A-10 pod's designate on the seek key) through a full scenic circle:
 * <ul>
 *     <li>with the sensor zoomed, the seek key locks the spot under the sight;</li>
 *     <li>at every quarter of the orbit the camera still looks at the locked spot (within {@value #VIEW_ERROR} blocks) and
 *     each gun's bore passes within {@value #GUN_ERROR} blocks of it, or the gun is flagged out of arc;</li>
 *     <li>the mouse does not move a locked view, the movement keys nudge the lock, and a second press releases it.</li>
 * </ul>
 */
public final class Ac130GunLockClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final double VIEW_ERROR = 3.0D;
    private static final double GUN_ERROR = 3.0D;
    private static final int ALTITUDE = 200;
    private static final double RING = 260.0D;
    private int planeId = -1;
    private BlockPos center;

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        StringBuilder report = new StringBuilder();
        int renderDistance = context.computeOnClient(mc -> mc.options.renderDistance().get());
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            // Far enough to see the circle's centre from the ring (260 blocks out) once the world is up.
            context.runOnClient(mc -> mc.options.renderDistance().set(Math.max(renderDistance, 20)));
            var server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("gamerule spawn_mobs false");
            this.planeId = server.computeOnServer(s -> {
                Ac130Entity plane = ModEntities.AC130.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                plane.snapTo(0.5D, -60.0D, 0.5D, 0.0F, 0.0F);
                plane.addEnergy(plane.maxVehicleEnergy());
                s.overworld().addFreshEntity(plane);
                plane.vehicleInventory().setItem(0, new ItemStack(ModItems.AMMO.get(Reference.id("small_shell")).get(), 64));
                return plane.getId();
            });
            context.waitTicks(20);
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                player.teleportTo(0.5D, -59.0D, 0.5D);
                player.startRiding(this.plane(s), true, true);
            });
            context.waitTicks(10);
            // Spool the engines on the ground and move to the guns. With nobody at the controls the server flies the
            // aircraft (a client-predicted pilot would undo the move), so it then goes on the ring at cruise, circling.
            context.getInput().holdKey(options -> options.keyUp);
            context.waitTicks(200);
            context.getInput().releaseKey(options -> options.keyUp);
            for (int press = 0; press < 6 && this.seat(server) != Ac130Entity.GUNNER_SEAT; press++) {
                context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
                context.waitTicks(4);
            }
            if (this.seat(server) != Ac130Entity.GUNNER_SEAT) failures.append("the player could not reach the gunner's seat\n");
            String start = server.computeOnServer(s -> {
                Ac130Entity plane = this.plane(s);
                // Heading south with the centre off the port wing (+X): a left orbit. Only the height changes, as a
                // long teleport can leave the crew behind.
                plane.setPos(plane.getX(), -60 + ALTITUDE + 0.5D, plane.getZ());
                this.center = BlockPos.containing(plane.getX() + RING, -60 + ALTITUDE, plane.getZ());
                plane.setYRot(0.0F);
                plane.setXRot(-3.0F);
                plane.setDeltaMovement(0.0D, 0.0D, 2.6D);
                plane.startScenicCircle(this.center);
                return String.format(Locale.ROOT, "start: throttle %.2f spool %.2f, circling %s", plane.jetThrottle(), plane.jetSpool(), this.center);
            });
            report.append(start).append('\n');
            context.waitTicks(80);
            String settled = server.computeOnServer(s -> {
                Ac130Entity plane = this.plane(s);
                Vec3 port = this.port(plane);
                Vec3 in = new Vec3(this.center.getX() + 0.5D - plane.getX(), 0.0D, this.center.getZ() + 0.5D - plane.getZ()).normalize();
                return String.format(Locale.ROOT, "settled: circling %s, %.0f blocks out, speed %.2f, roll %.1f, port-to-centre %.2f",
                        plane.scenicCenter(), Math.hypot(plane.getX() - this.center.getX(), plane.getZ() - this.center.getZ()),
                        plane.getDeltaMovement().length(), plane.roll(), port.x * in.x + port.z * in.z);
            });
            report.append(settled).append('\n');
            if (server.computeOnServer(s -> this.plane(s).scenicCenter() == null)) failures.append("the circle stopped at the handover\n");
            double portIn = server.computeOnServer(s -> {
                Ac130Entity plane = this.plane(s);
                Vec3 port = this.port(plane);
                Vec3 in = new Vec3(this.center.getX() + 0.5D - plane.getX(), 0.0D, this.center.getZ() + 0.5D - plane.getZ()).normalize();
                return port.x * in.x + port.z * in.z;
            });
            if (portIn < 0.5D) failures.append(String.format(Locale.ROOT, "the circle does not keep its centre off the port guns (%.2f)%n", portIn));

            Vec3 ground = new Vec3(this.center.getX() + 0.5D, -60.0D, this.center.getZ() + 0.5D);
            context.getInput().holdMouse(1);
            context.waitTicks(20);
            for (int i = 0; i < 3; i++) {
                this.lookAt(context, ground);
                context.waitTick();
            }
            String sight = server.computeOnServer(s -> {
                Ac130Entity plane = this.plane(s);
                Vec3 aim = plane.freshAimPoint(s.getPlayerList().getPlayers().getFirst());
                return aim == null ? "none" : String.format(Locale.ROOT, "%.1f %.1f %.1f, %.0f from the aircraft", aim.x, aim.y, aim.z, aim.distanceTo(plane.position()));
            });
            report.append("sight before the seek press: ").append(sight).append('\n');
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            context.waitTicks(6);
            Vec3 locked = server.computeOnServer(s -> this.plane(s).gunLockPoint(1.0F));
            if (locked == null) {
                failures.append("the seek key did not lock the zoomed sight\n");
                server.runOnServer(s -> this.plane(s).setGunLock(ground, -1));
                context.waitTicks(2);
                locked = ground;
            }
            Vec3 lock = locked;
            report.append(String.format(Locale.ROOT, "locked %.1f %.1f %.1f, %.1f blocks from the circle's centre%n",
                    lock.x, lock.y, lock.z, lock.distanceTo(ground)));

            double swept = 0.0D;
            double last = this.bearing(server);
            int quarter = 0;
            double startY = server.computeOnServer(s -> this.plane(s).getY());
            int ticks = 0;
            int outOfArc = 0;
            int clientOutOfArc = 0;
            double lowestElevation = 90.0D;
            double widestTraverse = 0.0D;
            double worstPortIn = 1.0D;
            this.sample(context, server, lock, 0, failures, report);
            for (int tick = 0; tick < 1100 && quarter < 4; tick++) {
                ticks++;
                double[] state = server.computeOnServer(s -> {
                    Ac130Entity plane = this.plane(s);
                    Vec3 port = this.port(plane);
                    Vec3 in = new Vec3(this.center.getX() + 0.5D - plane.getX(), 0.0D, this.center.getZ() + 0.5D - plane.getZ()).normalize();
                    return new double[]{port.x * in.x + port.z * in.z, plane.selectedAim(1.0F).outOfArc() ? 1 : 0};
                });
                worstPortIn = Math.min(worstPortIn, state[0]);
                if (state[1] > 0) outOfArc++;
                // The HUD reads the client's aircraft: its pose is the one drawn, so it must agree.
                double[] client = context.computeOnClient(mc -> {
                    if (!(mc.player.getVehicle() instanceof Ac130Entity plane)) return new double[]{1, 0, 0};
                    Ac130Entity.StationAim aim = plane.selectedAim(1.0F);
                    Ac130Entity.StationAim raw = this.rawAim(plane, lock);
                    return new double[]{aim.outOfArc() ? 1 : 0, raw.elevation(), raw.traverse()};
                });
                if (client[0] > 0) clientOutOfArc++;
                lowestElevation = Math.min(lowestElevation, client[1]);
                widestTraverse = Math.max(widestTraverse, Math.abs(client[2]));
                if (quarter == 2 && swept > 150.0D && swept < 175.0D) {
                    context.getInput().moveCursor(240.0D, 120.0D);
                }
                context.waitTick();
                double now = this.bearing(server);
                swept += Math.abs(wrap(now - last));
                last = now;
                if (swept >= (quarter + 1) * 90.0D) {
                    quarter++;
                    this.sample(context, server, lock, quarter * 90, failures, report);
                }
            }
            if (quarter < 4) failures.append(String.format(Locale.ROOT, "the orbit only swept %.0f degrees%n", swept));
            double endY = server.computeOnServer(s -> this.plane(s).getY());
            report.append(String.format(Locale.ROOT, "orbit: swept %.2f degrees in %.2f s, height %+.2f blocks; port-to-centre at worst %.2f; "
                    + "selected gun out of arc %d of %d ticks (client HUD %d); unclamped aim at worst elevation %.1f, traverse %.1f "
                    + "(arc %.0f..%.0f, +-%.0f)%n", swept, ticks / 20.0D, endY - startY, worstPortIn, outOfArc, ticks, clientOutOfArc,
                    lowestElevation, widestTraverse, Ac130Entity.MIN_ELEVATION, Ac130Entity.MAX_ELEVATION, Ac130Entity.MAX_TRAVERSE));
            if (worstPortIn < 0.9D) failures.append(String.format(Locale.ROOT, "the centre left the port beam (port-to-centre %.2f)%n", worstPortIn));
            if (outOfArc > 0) failures.append("the selected gun lost the lock out of its arc for ").append(outOfArc).append(" ticks\n");
            if (clientOutOfArc > 0) failures.append("the HUD showed OUT OF ARC for ").append(clientOutOfArc).append(" ticks\n");

            context.getInput().holdKey(options -> options.keyUp);
            context.waitTicks(10);
            context.getInput().releaseKey(options -> options.keyUp);
            context.waitTicks(2);
            Vec3 nudged = server.computeOnServer(s -> this.plane(s).gunLockPoint(1.0F));
            double moved = nudged == null ? 0.0D : nudged.subtract(lock).horizontalDistance();
            report.append(String.format(Locale.ROOT, "nudge: W for 10 ticks moved the lock %.2f blocks%n", moved));
            if (nudged == null || moved < 1.0D || moved > 15.0D) failures.append(String.format(Locale.ROOT, "the lock nudge moved it %.2f blocks%n", moved));
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            context.waitTicks(4);
            if (server.computeOnServer(s -> this.plane(s).hasGunLock())) failures.append("a second seek press did not release the lock\n");
            context.getInput().releaseMouse(1);
        } finally {
            context.runOnClient(mc -> mc.options.renderDistance().set(renderDistance));
        }
        LOGGER.info("Ac130GunLock report:\n{}", report);
        if (!failures.isEmpty()) {
            throw new AssertionError("Ac130GunLock failed:\n" + failures);
        }
        LOGGER.info("Ac130GunLockClientGameTest COMPLETE");
    }

    /** How far the camera's line of sight and each gun's bore pass from the locked spot, at this point of the orbit. */
    private void sample(ClientGameTestContext context, TestServerContext server, Vec3 lock, int degrees,
                        StringBuilder failures, StringBuilder report) {
        double[] view = context.computeOnClient(mc -> {
            var camera = mc.gameRenderer.getMainCamera();
            Vec3 from = camera.position();
            Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
            return new double[]{lock.subtract(from).cross(look).length(), from.distanceTo(lock)};
        });
        String guns = server.computeOnServer(s -> {
            Ac130Entity plane = this.plane(s);
            StringBuilder out = new StringBuilder();
            Vec3 held = plane.gunLockPoint(1.0F);
            out.append(held == null ? " NO LOCK" : String.format(Locale.ROOT, " lock drift %.2f", held.distanceTo(lock)));
            for (int station = Ac130Entity.STATION_20; station <= Ac130Entity.STATION_105; station++) {
                Ac130Entity.StationAim aim = plane.gunnerAim(station, 1.0F);
                Vec3 muzzle = plane.muzzle(plane.mount(station), aim, 1.0F);
                double off = lock.subtract(muzzle).cross(plane.worldBore(aim, 1.0F)).length();
                out.append(String.format(Locale.ROOT, "; gun %d %.2f%s", station, off, aim.outOfArc() ? " OUT OF ARC" : ""));
                if (!aim.outOfArc() && off > GUN_ERROR) out.append(" FAIL");
            }
            return out.toString();
        });
        double[] roll = context.computeOnClient(mc -> mc.player.getVehicle() instanceof Ac130Entity plane
                ? new double[]{plane.roll(), plane.getXRot()} : new double[]{0, 0});
        double serverRoll = server.computeOnServer(s -> (double) this.plane(s).roll());
        report.append(String.format(Locale.ROOT, "%3d deg: view %.2f blocks off at %.0f%s; roll client %.1f server %.1f, pitch %.1f%n",
                degrees, view[0], view[1], guns, roll[0], serverRoll, roll[1]));
        if (view[0] > VIEW_ERROR) failures.append(String.format(Locale.ROOT, "at %d degrees the view was %.2f blocks off the lock%n", degrees, view[0]));
        if (guns.contains("NO LOCK")) failures.append("the lock was lost by ").append(degrees).append(" degrees\n");
        if (guns.contains("FAIL")) failures.append("at ").append(degrees).append(" degrees a gun missed the lock:").append(guns).append('\n');
        if (guns.split("OUT OF ARC", -1).length - 1 == 3) {
            failures.append("at ").append(degrees).append(" degrees every gun was out of arc\n");
        }
    }

    /** The selected gun's aim at the lock before the mount clamps it (degrees, relative to the fuselage). */
    private Ac130Entity.StationAim rawAim(Ac130Entity plane, Vec3 lock) {
        Vec3 from = plane.worldPoint(plane.mount(plane.selectedStation()).trunnion(), 1.0F);
        Vector3d local = plane.poseRotation(1.0F).conjugate().transform(new Vector3d(lock.x - from.x, lock.y - from.y, lock.z - from.z).normalize());
        return new Ac130Entity.StationAim((float) Math.toDegrees(Math.asin(Math.max(-1.0D, Math.min(1.0D, local.y)))),
                (float) Math.toDegrees(Math.atan2(local.z, local.x)), false);
    }

    private void lookAt(ClientGameTestContext context, Vec3 target) {
        context.runOnClient(mc -> {
            Vec3 from = mc.gameRenderer.getMainCamera().position();
            Vec3 d = target.subtract(from).normalize();
            float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
            float pitch = (float) -Math.toDegrees(Math.asin(d.y));
            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.player.yRotO = yaw;
            mc.player.xRotO = pitch;
        });
    }

    private double bearing(TestServerContext server) {
        return server.computeOnServer(s -> {
            Ac130Entity plane = this.plane(s);
            return Math.toDegrees(Math.atan2(plane.getZ() - this.center.getZ() - 0.5D, plane.getX() - this.center.getX() - 0.5D));
        });
    }

    private static double wrap(double degrees) {
        return ((degrees % 360.0D) + 540.0D) % 360.0D - 180.0D;
    }

    /** The port beam, level. */
    private Vec3 port(Ac130Entity plane) {
        Vector3d port = plane.poseRotation(1.0F).transform(new Vector3d(1.0D, 0.0D, 0.0D));
        return new Vec3(port.x, 0.0D, port.z).normalize();
    }

    private int seat(TestServerContext server) {
        return server.computeOnServer(s -> this.plane(s).getSeatIndex(s.getPlayerList().getPlayers().getFirst()));
    }

    private Ac130Entity plane(MinecraftServer server) {
        return (Ac130Entity) server.overworld().getEntity(this.planeId);
    }
}
