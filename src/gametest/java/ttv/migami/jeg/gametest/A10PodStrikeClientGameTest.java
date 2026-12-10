package ttv.migami.jeg.gametest;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;

/**
 * The A-10's targeting pod as the missiles' sight. Parked, zoomed in, the pilot looks off to the side with the pod and
 * holds fire: the hold lock builds on what the pod is on (the ring shows, nothing leaves before the lock time), and the
 * Maverick then goes to it (an iron golem well off the nose); one locked on bare ground goes to that spot, and stays on
 * it when the pod swings away after launch (fire and forget). The gun, fired with the pod still looking aside, goes down the nose, at its marker. Also: the jet's
 * inventory has five rows, and a look through the third view's wing camera.
 */
public class A10PodStrikeClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder report = new StringBuilder("a10 pod strike report\n");
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("tp @a 0 -60 0 0 0");
            server.runCommand("forceload add -96 -16 96 160");
            context.waitTicks(5);
            server.runCommand("summon jeg:a10 0 -60 0 {Rotation:[0f,0f]}");
            context.waitTicks(5);
            server.runCommand("ride @p mount @e[type=jeg:a10,limit=1,sort=nearest]");
            context.waitFor(mc -> vehicle(mc) != null);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            server.runOnServer(minecraftServer -> {
                if (minecraftServer.getPlayerList().getPlayers().getFirst().getVehicle() instanceof VehicleEntity jet) {
                    jet.addAmmoForAi(Reference.id("rifle_ammo"), 300);
                    jet.addAmmoForAi(Reference.id("medium_anti_ground_missile"), 4);
                    jet.reloadAiVehicleWeapons();
                }
            });
            context.waitTicks(40);

            int slots = context.computeOnClient(mc -> vehicle(mc).vehicleData().defaults().containerType().slots());
            report.append("inventory: ").append(slots).append(" slots").append(System.lineSeparator());
            if (slots != 45) {
                failures.append("the A-10's inventory has ").append(slots).append(" slots, not five rows (45)").append(System.lineSeparator());
            }

            // A golem 60 blocks ahead and 25 to the right: 23 degrees off the nose.
            Vec3 golemAt = new Vec3(-25.5D, -60.0D, 60.5D);
            context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("a10_lock_on_prompt");
            this.checkPodSeek(context, server, golemAt, report, failures);
            this.checkPodVehicleLock(context, server, report, failures);
            UUID golem = server.computeOnServer(minecraftServer -> {
                var entity = EntityType.IRON_GOLEM.create(minecraftServer.overworld(), EntitySpawnReason.COMMAND);
                entity.setNoAi(true);
                entity.snapTo(golemAt.x, golemAt.y, golemAt.z, 0.0F, 0.0F);
                minecraftServer.overworld().addFreshEntity(entity);
                return entity.getUUID();
            });
            context.waitTicks(5);
            Vec3 struck = this.podShot(context, server, golemAt.add(0.0D, 1.4D, 0.0D), null);
            this.checkPodLock("pod on the golem", report, failures);
            boolean golemHit = server.computeOnServer(minecraftServer ->
                    !(minecraftServer.overworld().getEntity(golem) instanceof LivingEntity living) || !living.isAlive() || living.getHealth() < living.getMaxHealth());
            report.append(String.format(Locale.ROOT, "pod on the golem: missile ended %.1f blocks from it, golem hit %s%n",
                    struck == null ? -1.0D : struck.distanceTo(golemAt), golemHit));
            if (struck == null || struck.distanceTo(golemAt) > 6.0D || !golemHit) {
                failures.append("a Maverick fired with the pod on a golem 23 degrees off the nose did not hit it").append(System.lineSeparator());
            }

            // Bare ground 70 ahead and 30 to the left.
            Vec3 spot = new Vec3(30.5D, -60.0D, 70.5D);
            context.waitTicks(80);
            Vec3 landed = this.podShot(context, server, spot, null);
            this.checkPodLock("pod on bare ground", report, failures);
            // The Maverick's warhead cooks off after it: smaller blasts around the crater over the next second or so.
            int secondaries = server.computeOnServer(minecraftServer -> ttv.migami.jeg.vehicle.projectile.SecondaryBlasts.pending());
            context.waitTicks(8);
            context.takeScreenshot("a10_secondary_blasts");
            context.waitTicks(40);
            int left = server.computeOnServer(minecraftServer -> ttv.migami.jeg.vehicle.projectile.SecondaryBlasts.pending());
            // And the heavier AGM-65G's: more of them, bigger, further out.
            int heavy = server.computeOnServer(minecraftServer -> {
                ttv.migami.jeg.vehicle.projectile.SecondaryBlasts.afterImpact(minecraftServer.overworld(), Reference.id("vehicle_agm65g_missile"),
                        new Vec3(-30.5D, -60.0D, 70.5D), net.minecraft.util.RandomSource.create(3L));
                return ttv.migami.jeg.vehicle.projectile.SecondaryBlasts.pending();
            });
            context.waitTicks(12);
            context.takeScreenshot("a10_secondary_blasts_heavy");
            context.waitTicks(40);
            int heavyLeft = server.computeOnServer(minecraftServer -> ttv.migami.jeg.vehicle.projectile.SecondaryBlasts.pending());
            report.append(String.format(Locale.ROOT, "secondary blasts: AGM-65D %d after impact (%d left 2.4 s on), AGM-65G %d (%d left)%n",
                    secondaries, left, heavy, heavyLeft));
            if (secondaries < 3 || left != 0 || heavy < 5 || heavyLeft != 0) {
                failures.append("the Mavericks' secondary blasts did not all go off after the impact").append(System.lineSeparator());
            }
            report.append(String.format(Locale.ROOT, "pod on bare ground: missile ended %.1f blocks from the spot%n", landed == null ? -1.0D : landed.distanceTo(spot)));
            if (landed == null || landed.distanceTo(spot) > 4.0D) {
                failures.append("a Maverick fired with the pod on bare ground did not go to that spot").append(System.lineSeparator());
            }

            // Fired at one spot, then the pod swung to another while it flies: a missile from a lock is fire-and-forget, so
            // it keeps to the locked spot (before 2026-12-02 the pod steered it after launch).
            Vec3 first = new Vec3(-20.5D, -60.0D, 90.5D);
            Vec3 second = new Vec3(15.5D, -60.0D, 85.5D);
            context.waitTicks(140);
            Vec3 followed = this.podShot(context, server, first, second);
            this.checkPodLock("pod swung after launch", report, failures);
            report.append(String.format(Locale.ROOT, "pod swung after launch: missile ended %.1f blocks from the locked spot (%.1f from the new one)%n",
                    followed == null ? -1.0D : followed.distanceTo(first), followed == null ? -1.0D : followed.distanceTo(second)));
            if (followed == null || followed.distanceTo(first) > 5.0D) {
                failures.append("a Maverick launched from a pod lock did not keep to the locked spot after the pod swung away").append(System.lineSeparator());
            }

            // The gun, with the pod still looking aside: down the nose.
            context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(3);
            context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);
            context.getInput().holdMouse(1);
            for (int tick = 0; tick < 10; tick++) {
                this.lookAt(context, spot);
                context.waitTick();
            }
            context.getInput().holdKey(options -> options.keyAttack);
            context.waitTicks(6);
            double along = server.computeOnServer(minecraftServer -> {
                var player = minecraftServer.getPlayerList().getPlayers().getFirst();
                if (!(player.getVehicle() instanceof VehicleEntity jet)) {
                    return -2.0D;
                }
                org.joml.Vector3d nose = jet.poseRotation(1.0F).transform(new org.joml.Vector3d(0.0D, 0.0D, 1.0D));
                double worst = 2.0D;
                for (BulletEntity bullet : player.level().getEntitiesOfClass(BulletEntity.class, jet.getBoundingBox().inflate(200.0D))) {
                    Vec3 v = bullet.getDeltaMovement().normalize();
                    worst = Math.min(worst, v.x * nose.x + v.y * nose.y + v.z * nose.z);
                }
                return worst;
            });
            context.getInput().releaseKey(options -> options.keyAttack);
            context.getInput().releaseMouse(1);
            report.append(String.format(Locale.ROOT, "gun with the pod looking aside: rounds along the nose, least cos %.3f%n", along));
            if (along < 0.99D) {
                failures.append("the gun did not fire down the nose while the pod looked aside (cos ").append(along).append(")").append(System.lineSeparator());
            }

            // The third view: the camera on the left wing.
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
            context.waitTicks(5);
            context.takeScreenshot("a10_wing_camera");
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            this.checkFlightSeek(context, server, report, failures);
        }
        LOGGER.info("{}", report);
        if (failures.length() > 0) {
            throw new AssertionError(failures.toString() + report);
        }
    }

    private void checkPodVehicleLock(ClientGameTestContext context, TestServerContext server, StringBuilder report, StringBuilder failures) {
        int id = server.computeOnServer(s -> {
            var tank = ModEntities.BMP2.get().create(s.overworld(), EntitySpawnReason.COMMAND);
            tank.snapTo(12.5D, -60.0D, 110.5D, 0.0F, 0.0F);
            s.overworld().addFreshEntity(tank);
            return tank.getId();
        });
        context.waitTicks(10);
        Vec3 beside = server.computeOnServer(s -> {
            var box = s.overworld().getEntity(id).getBoundingBox();
            return new Vec3(box.maxX + 0.45D, box.getCenter().y, box.minZ);
        });
        int nearLock = this.podLockAt(context, beside);
        int groundLock = this.podLockAt(context, new Vec3(23.5D, -60.0D, 112.5D));
        server.runCommand("fill 7 -60 105 18 -54 105 minecraft:stone");
        context.waitTicks(6);
        int behindWall = this.podLockAt(context, beside);
        server.runCommand("fill 7 -60 105 18 -54 105 minecraft:air");
        server.runOnServer(s -> s.overworld().getEntity(id).discard());
        report.append(String.format(Locale.ROOT, "pod aim beside hull: %d (vehicle %d), empty ground: %d, wall: %d%n",
                nearLock, id, groundLock, behindWall));
        if (nearLock != id || groundLock != -1 || behindWall != -1) {
            failures.append("pod hold lock did not distinguish a nearby vehicle, bare ground and a blocked vehicle\n");
        }
    }

    private int podLockAt(ClientGameTestContext context, Vec3 point) {
        context.getInput().holdMouse(1);
        for (int tick = 0; tick < 12; tick++) {
            this.lookAt(context, point);
            context.waitTick();
        }
        context.getInput().holdKey(options -> options.keyAttack);
        for (int tick = 0; tick < 8; tick++) {
            this.lookAt(context, point);
            context.waitTick();
        }
        int result = context.computeOnClient(mc -> {
            var jet = vehicle(mc);
            return jet.holdLockProgress() > 0 ? jet.holdLockTargetId() : -2;
        });
        context.getInput().releaseKey(options -> options.keyAttack);
        context.getInput().releaseMouse(1);
        context.waitTicks(4);
        return result;
    }

    /** Zoomed in, the pod held on a point, a missile fired (the pod moved to {@code then} 6 ticks later); where it ended. */
    private Vec3 podShot(ClientGameTestContext context, TestServerContext server, Vec3 point, Vec3 then) {
        context.getInput().holdMouse(1);
        for (int tick = 0; tick < 15; tick++) {
            this.lookAt(context, point);
            context.waitTick();
        }
        context.takeScreenshot("a10_pod_designating");
        Map<Integer, Vec3> last = new HashMap<>();
        // Fire is held through the lock (the user, 2026-12-02: the pod's view locks as the cockpit does), let go at launch.
        context.getInput().holdKey(options -> options.keyAttack);
        Vec3 ended = null;
        int launchTick = -1;
        boolean ringSeen = false;
        for (int tick = 0; tick < 160; tick++) {
            this.lookAt(context, then != null && launchTick >= 0 && tick >= launchTick + 6 ? then : point);
            if (launchTick < 0 && tick == 10) {
                context.takeScreenshot("a10_pod_locking");
            }
            if (launchTick < 0) {
                ringSeen |= context.computeOnClient(mc -> vehicle(mc).holdLockProgress() > 0);
            }
            Map<Integer, Vec3> now = server.computeOnServer(minecraftServer -> {
                Map<Integer, Vec3> found = new HashMap<>();
                var player = minecraftServer.getPlayerList().getPlayers().getFirst();
                for (VehicleMissileEntity missile : player.level().getEntitiesOfClass(VehicleMissileEntity.class, player.getBoundingBox().inflate(300.0D))) {
                    found.put(missile.getId(), missile.position());
                }
                return found;
            });
            for (var entry : last.entrySet()) {
                if (!now.containsKey(entry.getKey())) {
                    ended = entry.getValue();
                }
            }
            last = now;
            if (launchTick < 0 && !now.isEmpty()) {
                launchTick = tick;
                context.getInput().releaseKey(options -> options.keyAttack);
            }
            if (ended != null) {
                break;
            }
            context.waitTick();
        }
        if (launchTick < 0) {
            context.getInput().releaseKey(options -> options.keyAttack);
        }
        context.getInput().releaseMouse(1);
        this.lastLaunchTick = launchTick;
        this.lastRingSeen = ringSeen;
        return ended;
    }

    /** The last podShot's launch, in ticks after fire was pressed (-1: none), and whether the lock ring showed before it. */
    private int lastLaunchTick;
    private boolean lastRingSeen;

    /** A pod shot must lock first, as from the cockpit: the ring builds and nothing leaves before the lock time. */
    private void checkPodLock(String label, StringBuilder report, StringBuilder failures) {
        report.append(String.format(Locale.ROOT, "%s: launched %d ticks after fire was pressed, lock ring seen %s%n",
                label, this.lastLaunchTick, this.lastRingSeen));
        // The AGM-65 locks in 20 ticks; a few ticks of slack for the client and server ticking apart.
        if (this.lastLaunchTick < 16 || !this.lastRingSeen) {
            failures.append(label).append(": the pod's view must build the hold lock before launching (launched at tick ")
                    .append(this.lastLaunchTick).append(", ring seen ").append(this.lastRingSeen).append(')').append(System.lineSeparator());
        }
    }

    private void checkPodSeek(ClientGameTestContext context, TestServerContext server, Vec3 targetPos,
                              StringBuilder report, StringBuilder failures) {
        int tankId = server.computeOnServer(s -> {
            VehicleEntity tank = ModEntities.BMP2.get().create(s.overworld(), EntitySpawnReason.COMMAND);
            tank.snapTo(targetPos.x, targetPos.y, targetPos.z, 0.0F, 0.0F);
            s.overworld().addFreshEntity(tank);
            return tank.getId();
        });
        Vec3 besideTank = targetPos.add(3.0D, -0.05D, 0.0D);
        Vec3 tankAim = targetPos.add(0.0D, 1.0D, 0.0D);
        context.getInput().holdMouse(1);
        try {
            this.aimSeek(context, besideTank);
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            this.checkSeek(context, "ground beside BMP-2", besideTank, -1, besideTank, report, failures);
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            this.checkSeek(context, "ground cancelled", besideTank, -1, null, report, failures);
            this.aimSeek(context, tankAim);
            context.getInput().holdKey(KeyBindings.VEHICLE_SEEK);
            this.checkSeek(context, "visible BMP-2", tankAim, tankId, tankAim, report, failures);
            server.runCommand("fill -23 -60 47 -18 -55 47 stone");
            this.checkSeek(context, "BMP-2 behind wall", tankAim, -1, null, report, failures);
            context.getInput().releaseKey(KeyBindings.VEHICLE_SEEK);
            context.waitTicks(3);
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            this.checkSeek(context, "wall designated", tankAim, -1, new Vec3(-19.5D, -58.5D, 47.0D), report, failures);
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            context.waitTicks(3);
            server.runCommand("fill -23 -60 47 -18 -55 47 air");
            this.checkSeek(context, "empty sky", tankAim.add(0.0D, 50.0D, 0.0D), -1, null, report, failures);
        } finally {
            server.runOnServer(s -> s.overworld().getEntity(tankId).discard());
            context.getInput().releaseKey(KeyBindings.VEHICLE_SEEK);
            context.getInput().releaseMouse(1);
            context.waitTicks(8);
        }
    }

    private void aimSeek(ClientGameTestContext context, Vec3 aim) {
        for (int tick = 0; tick < 12; tick++) {
            this.lookAt(context, aim);
            context.waitTick();
        }
    }

    private void checkSeek(ClientGameTestContext context, String scene, Vec3 aim, int target, Vec3 expectedPoint,
                           StringBuilder report, StringBuilder failures) {
        this.aimSeek(context, aim);
        String actual = context.computeOnClient(mc -> {
            VehicleEntity jet = vehicle(mc);
            return jet.hasMissileLock() + "/" + jet.missileLockTargetId();
        });
        Vec3 point = context.computeOnClient(mc -> vehicle(mc).scopeSeekPoint());
        String expected = (expectedPoint != null) + "/" + target;
        report.append("pod seek ").append(scene).append(' ').append(actual).append(" at ").append(point).append(System.lineSeparator());
        double pointTolerance = target >= 0 ? 4.0D : 1.8D;
        boolean pointMatches = expectedPoint == null ? point == null : point != null && point.distanceTo(expectedPoint) < pointTolerance;
        if (!actual.equals(expected) || !pointMatches) {
            failures.append("pod seek ").append(scene).append(" expected ").append(expected).append(" at ").append(expectedPoint)
                    .append(", got ").append(actual).append(" at ").append(point).append(System.lineSeparator());
        }
    }

    private void checkFlightSeek(ClientGameTestContext context, TestServerContext server,
                                 StringBuilder report, StringBuilder failures) {
        server.runCommand("fill 17 -61 74 24 -61 84 yellow_concrete");
        context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
        context.waitTicks(5);
        server.runOnServer(s -> {
            var jet = (VehicleEntity) s.getPlayerList().getPlayers().getFirst().getVehicle();
            jet.snapTo(0.5D, -8.0D, -10.5D, 0.0F, 0.0F);
            jet.setDeltaMovement(0.0D, 0.0D, 1.5D);
        });
        context.getInput().holdKey(options -> options.keyUp);
        context.getInput().holdMouse(1);
        try {
            Vec3 ground = new Vec3(20.5D, -60.0D, 78.5D);
            context.waitTicks(5);
            for (int tick = 0; tick < 5; tick++) {
                this.lookAt(context, ground);
                context.waitTick();
            }
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            context.waitTicks(5);
            Vec3 acquired = context.computeOnClient(mc -> vehicle(mc).scopeSeekPoint());
            Vec3 start = context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().position());
            report.append("flight seek acquired ").append(acquired).append(" from ").append(start).append('\n');
            if (acquired == null || acquired.distanceTo(ground) > 5.0D) {
                failures.append("flight seek did not acquire the ground mark\n");
                return;
            }
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("a10_flight_seek_acquired");
            for (int tick = 8; tick <= 24; tick += 8) {
                context.waitTicks(8);
                Vec3 authoritative = server.computeOnServer(s ->
                        ((VehicleEntity) s.getPlayerList().getPlayers().getFirst().getVehicle()).scopeSeekPoint());
                context.runOnClient(mc -> {
                    var camera = mc.gameRenderer.getMainCamera();
                    Vec3 eye = camera.position();
                    Vec3 direction = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
                    Vec3 delta = acquired.subtract(eye);
                    double crosshairError = direction.cross(delta).length();
                    Vec3 displayed = vehicle(mc).scopeSeekPoint();
                    report.append(String.format(Locale.ROOT,
                            "flight seek from %s: server %s, HUD %s, crosshair error %.2f blocks%n",
                            eye, authoritative, displayed, crosshairError));
                    if (authoritative == null || authoritative.distanceTo(acquired) > 0.25D
                            || displayed == null || displayed.distanceTo(acquired) > 0.25D
                            || direction.dot(delta) <= 0.0D || crosshairError > 0.5D) {
                        failures.append("flight seek drifted from its acquired ground mark\n");
                    }
                });
            }
            double travelled = context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().position().distanceTo(start));
            if (travelled < 10.0D) {
                failures.append("flight seek check did not travel ten blocks\n");
            }
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("a10_flight_seek_travelled");
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            this.checkSeek(context, "cancelled in flight", ground, -1, null, report, failures);
            Vec3 next = new Vec3(34.5D, -60.0D, 105.5D);
            for (int tick = 0; tick < 5; tick++) {
                this.lookAt(context, next);
                context.waitTick();
            }
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            context.waitTicks(5);
            Vec3 reacquired = context.computeOnClient(mc -> vehicle(mc).scopeSeekPoint());
            report.append("flight seek reacquired ").append(reacquired).append('\n');
            if (reacquired == null || reacquired.distanceTo(next) > 5.0D) {
                failures.append("flight seek did not acquire the second ground mark\n");
            }
            context.getInput().pressKey(KeyBindings.VEHICLE_SEEK);
            context.getInput().releaseMouse(1);
            context.waitTicks(4);
            server.runOnServer(s -> {
                var jet = (VehicleEntity) s.getPlayerList().getPlayers().getFirst().getVehicle();
                jet.snapTo(0.5D, -22.0D, -30.5D, 0.0F, 0.0F);
                jet.setDeltaMovement(0.0D, 0.0D, 1.8D);
            });
            for (int tick = 0; tick < 35 && context.computeOnClient(mc -> mc.gameRenderer.getMainCamera().xRot()) < 24.0F; tick++) {
                context.getInput().moveCursor(0.0D, 28.0D);
                context.waitTick();
            }
            context.waitTicks(6);
            Vec3 cockpitMark = context.computeOnClient(mc -> {
                var camera = mc.gameRenderer.getMainCamera();
                Vec3 eye = camera.position();
                Vec3 view = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
                double range = (-60.0D - eye.y) / view.y;
                return range >= 10.0D && range < 120.0D ? eye.add(view.scale(range)) : null;
            });
            context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.getKey(KeyBindings.VEHICLE_SEEK.saveString()));
            context.waitTicks(5);
            Vec3 cockpitLock = context.computeOnClient(mc -> vehicle(mc).scopeSeekPoint());
            report.append("flight cockpit aim ").append(cockpitMark).append(", tap locked ").append(cockpitLock).append('\n');
            if (cockpitMark == null || cockpitLock == null || cockpitMark.distanceTo(cockpitLock) > 12.0D) {
                failures.append("cockpit seek did not acquire ground under the nose\n");
            }
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("a10_cockpit_ground_tap");
        } finally {
            context.getInput().releaseKey(KeyBindings.VEHICLE_SEEK);
            context.getInput().releaseMouse(1);
            context.getInput().releaseKey(options -> options.keyUp);
        }
    }

    /** Turns the player's view (the pod, while zoomed) to look at a point from the camera. */
    private void lookAt(ClientGameTestContext context, Vec3 point) {
        context.runOnClient(mc -> {
            Vec3 eye = mc.gameRenderer.getMainCamera().position();
            Vec3 to = point.subtract(eye);
            float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(to.y, to.horizontalDistance()));
            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.player.yRotO = yaw;
            mc.player.xRotO = pitch;
        });
    }

    private static VehicleEntity vehicle(Minecraft mc) {
        return mc.player != null && mc.player.getVehicle() instanceof VehicleEntity vehicle ? vehicle : null;
    }
}
