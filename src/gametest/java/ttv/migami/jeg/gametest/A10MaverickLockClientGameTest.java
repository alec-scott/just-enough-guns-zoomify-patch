package ttv.migami.jeg.gametest;

import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.client.MaverickLockTone;
import ttv.migami.jeg.vehicle.client.overlay.VehicleHudOverlay;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;
import ttv.migami.jeg.vehicle.util.VehicleMissileProfile;
import ttv.migami.jeg.vehicle.util.VehicleSoundHelper;

/**
 * Order 2026-11-30-a10-maverick-lock: the A-10's Mavericks lock by holding fire. Parked on the strip, the pilot looks at
 * a BMP-2 300 blocks off (beyond the old 256 block seek range) and holds the attack key:
 * <ul>
 * <li>the lock builds 20 ticks (the AGM-65G 30) and the missile leaves by itself;</li>
 * <li>letting go at 10 ticks launches nothing; moving the mark off at 10 ticks launches nothing and the count starts again;</li>
 * <li>once away it flies to its lock whatever the pilot does: the view swung 90 degrees, a target driving across at
 *     40 km/h, bare ground under the mark (a building: the aimed block);</li>
 * <li>it flies 7.5 blocks a tick (the G 6.5) and its life covers at least the old 760 (750) blocks;</li>
 * <li>the range readout's text (metres, then kilometres) and the lock ring are in screenshots.</li>
 * </ul>
 * The seek key and the targeting pod are covered by VehicleMissileLock and A10PodStrike, which must still pass.
 */
public class A10MaverickLockClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;
    private static final double TANK_Z = 300.5D;
    /** 90 degrees off the nose to the right, and high: where the pilot looks after the missile has gone. */
    private static final Vec3 AWAY = new Vec3(300.0D, G + 50.0D, 0.5D);

    /** What one fire-and-watch run saw. */
    private static final class Run {
        int firstProgressTick = -1;
        int launchTick = -1;
        int progressAtTen = -1;
        int progressAfterRelease = -1;
        Vec3 lastSeen;
        Vec3 lastMotion;
        double topSpeed;
        int missiles;
        int maxProgress;
        int lastTarget = -2;
        /** While the lock built (last sample before the launch): did the client have the target, and where and how far the HUD drew it. */
        boolean clientHadTarget;
        Vec3 hudPoint;
        String hudRange;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        StringBuilder report = new StringBuilder("a10 maverick lock report\n");
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("forceload add -96 -16 96 340");
            server.runCommand("tp @a 0 -60 0 0 0");
            context.waitTicks(40);
            server.runCommand("summon jeg:a10 0.5 -60 0.5 {Rotation:[0f,0f]}");
            context.waitTicks(5);
            server.runCommand("ride @p mount @e[type=jeg:a10,limit=1,sort=nearest]");
            context.waitFor(mc -> vehicle(mc) != null);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            server.runOnServer(s -> {
                if (s.getPlayerList().getPlayers().getFirst().getVehicle() instanceof VehicleEntity jet) {
                    jet.addAmmoForAi(Reference.id("medium_anti_ground_missile"), 16);
                    jet.addAmmoForAi(Reference.id("large_anti_ground_missile"), 8);
                    jet.reloadAiVehicleWeapons();
                }
            });
            context.waitTicks(40);
            context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);

            VehicleMissileProfile maverick = VehicleMissileProfile.get(Reference.id("vehicle_agm65_missile"));
            VehicleMissileProfile maverickG = VehicleMissileProfile.get(Reference.id("vehicle_agm65g_missile"));
            report.append(String.format(Locale.ROOT, "profiles: AGM-65 %.1f b/t life %d (%.0f blocks) lock %d; AGM-65G %.1f b/t life %d (%.0f blocks) lock %d%n",
                    maverick.maxSpeed(), maverick.lifeTicks(), maverick.maxSpeed() * maverick.lifeTicks(), maverick.holdLockTicks(),
                    maverickG.maxSpeed(), maverickG.lifeTicks(), maverickG.maxSpeed() * maverickG.lifeTicks(), maverickG.holdLockTicks()));
            check(maverick.maxSpeed() >= 7.4D && maverick.maxSpeed() * maverick.lifeTicks() >= 760.0D, "the AGM-65 must fly about 7.5 blocks a tick and at least 760 blocks", failures);
            check(maverickG.maxSpeed() >= 6.4D && maverickG.maxSpeed() * maverickG.lifeTicks() >= 750.0D, "the AGM-65G must fly about 6.5 blocks a tick and at least 750 blocks", failures);
            check(maverick.holdLockTicks() == 20 && maverickG.holdLockTicks() == 30, "the lock times must be 1.0 s and 1.5 s", failures);

            // The tank, 300 blocks off the nose (the old seek range was 256). Its chunks must have loaded first: an entity added to
            // one that has not is lost (the first runs saw "tank missing").
            this.waitForChunks(context, server, new int[][] {{0, 300}, {-60, 300}, {-30, 300}, {40, 300}, {80, 300}});
            int[] tank = {this.spawnTank(server, 0.5D, TANK_Z)};
            Vec3 tankCentre = new Vec3(0.5D, G + 1.0D, TANK_Z);
            context.waitTicks(10);
            context.runOnClient(mc -> {
                // Distance is read from the HUD's own formatter.
                LOG.info("[a10-lock] readout samples: 850 m -> '{}', 1234 m -> '{}', 999.6 m -> '{}'",
                        VehicleHudOverlay.lockRange(850.0D), VehicleHudOverlay.lockRange(1234.0D), VehicleHudOverlay.lockRange(999.6D));
            });
            check("850 m".equals(context.computeOnClient(mc -> VehicleHudOverlay.lockRange(850.0D))), "850 blocks must read '850 m'", failures);
            check("1.2 km".equals(context.computeOnClient(mc -> VehicleHudOverlay.lockRange(1234.0D))), "1,234 blocks must read '1.2 km'", failures);

            // 1. Hold fire on the tank: lock builds, the missile leaves by itself, the pilot turns 90 degrees away, it hits.
            String tankInfo = server.computeOnServer(s -> {
                var t = s.overworld().getEntity(tank[0]);
                var player = s.getPlayerList().getPlayers().getFirst();
                var jet = (VehicleEntity) player.getVehicle();
                return t == null ? "missing" : String.format(Locale.ROOT, "at %.1f %.1f %.1f alive %s health %.3f/%.3f canLock %s eye %s dist %.1f seek key lock %s",
                        t.getX(), t.getY(), t.getZ(), t.isAlive(), ((VehicleEntity) t).vehicleHealth(), ((VehicleEntity) t).maxVehicleHealth(),
                        VehicleMissileProfile.get(Reference.id("vehicle_agm65_missile")).canLock(t, player, jet), player.getEyePosition(), t.distanceTo(player), jet.hasMissileLock());
            });
            LOG.info("[a10-lock] tank: {}", tankInfo);
            float healthBefore = this.health(server, tank[0]);
            Vec3[] tankCentreNow = {server.computeOnServer(s -> VehicleEntity.holdLockCentre(s.overworld().getEntity(tank[0])))};
            context.runOnClient(mc -> MaverickLockTone.resetLog());
            Run run = this.shoot(context, server, tick -> tick < 28 ? tankCentre : AWAY, 400, 200, tick -> { }, true);
            this.checkTones(context, report, failures, "AGM-65", 20, true);
            float healthAfter = this.health(server, tank[0]);
            // Round 2: the tank is beyond the client's tracking range (224 blocks for a ground vehicle), yet the ring and the range
            // are drawn: at the centre the server syncs.
            double hudGap = run.hudPoint == null ? -1.0D : run.hudPoint.distanceTo(tankCentreNow[0]);
            report.append(String.format(Locale.ROOT, "HUD while locking at 300 blocks: client has the tank %s, ring point %s (%.2f blocks from the tank's centre), range '%s'%n",
                    run.clientHadTarget, run.hudPoint, hudGap, run.hudRange));
            check(!run.clientHadTarget, "SETUP: the client should not have the tank 300 blocks off (tracking range 224)", failures);
            check(run.hudPoint != null && hudGap <= 2.0D, "the HUD's lock point should be within 2 blocks of the tank's centre beyond the tracking range, it was " + hudGap, failures);
            int metres = run.hudRange == null || !run.hudRange.endsWith(" m") ? -1 : Integer.parseInt(run.hudRange.substring(0, run.hudRange.length() - 2).trim());
            check(metres >= 290 && metres <= 310, "the range readout should be 290-310 m at 300 blocks, it read '" + run.hudRange + "'", failures);
            report.append(String.format(Locale.ROOT, "(max progress %d, last lock target %d, tank id %d) ", run.maxProgress, run.lastTarget, tank[0]) + String.format(Locale.ROOT, "hold fire on the tank: progress began tick %d, missile left tick %d (lock %d ticks), speed %.2f b/t, tank %.0f -> %.0f%n",
                    run.firstProgressTick, run.launchTick, run.launchTick - run.firstProgressTick, run.topSpeed, healthBefore, healthAfter));
            check(run.launchTick >= 0, "the missile never left on its own", failures);
            check(run.launchTick - run.firstProgressTick >= 18 && run.launchTick - run.firstProgressTick <= 24,
                    "the lock should take 1.0 s (20 ticks), it took " + (run.launchTick - run.firstProgressTick), failures);
            check(healthAfter < healthBefore, "the missile did not hit the tank after the pilot turned away", failures);
            check(Math.abs(run.topSpeed - maverick.maxSpeed()) < 0.3D, "the AGM-65 should fly " + maverick.maxSpeed() + " blocks a tick, it flew " + run.topSpeed, failures);
            context.waitTicks(100);

            // 2. Let go at half a second: nothing leaves, the count is gone.
            tank[0] = this.respawnTank(server, tank[0], 0.5D, TANK_Z);
            context.runOnClient(mc -> MaverickLockTone.resetLog());
            boolean[] warned = {false};
            run = this.shoot(context, server, tick -> tankCentre, 10, 60, tick -> {
                if (tick == 10) {
                    warned[0] = server.computeOnServer(s -> s.overworld().getEntity(tank[0]) instanceof VehicleEntity target
                            && "subtitle.jeg.vehicle.locking_warning".equals(target.activeWarningMessageKey()));
                }
            }, false);
            check(warned[0], "the BMP-2 received no seeking warning before launch", failures);
            check(Reference.id("vehicle.locking_warning").equals(VehicleSoundHelper.lockingWarning().location()),
                    "the seeking warning resolved to the wrong sound", failures);
            this.checkTones(context, report, failures, "let go at 0.5 s", 10, false);
            report.append(String.format(Locale.ROOT, "let go at 10 ticks: missiles %d, progress after %d%n", run.missiles, run.progressAfterRelease));
            check(run.missiles == 0, "a missile left although fire was let go at 0.5 s", failures);
            check(run.progressAfterRelease == 0, "the lock count should be gone after letting go, it is " + run.progressAfterRelease, failures);
            context.waitTicks(40);

            // 3. Mark moved off at half a second (up into the sky: no target, no ground): nothing, and the count starts again.
            Vec3 sky = new Vec3(0.5D, G + 300.0D, 150.5D);
            run = this.shoot(context, server, tick -> tick < 10 ? tankCentre : tick < 30 ? sky : tankCentre, 400, 140, tick -> { }, false);
            int sinceBack = run.launchTick < 0 ? -1 : run.launchTick - 30;
            report.append(String.format(Locale.ROOT, "mark off at 10 ticks, back at 30: missile left tick %d (%d ticks after the mark came back)%n", run.launchTick, sinceBack));
            check(run.launchTick >= 30, "a missile left while the mark was off the target (tick " + run.launchTick + ")", failures);
            check(sinceBack >= 17 && sinceBack <= 26, "the lock should have started again from nothing (20 ticks after the mark came back), it took " + sinceBack, failures);
            context.waitTicks(100);

            // 4. A target driving across at 40 km/h (0.556 blocks a tick): the pilot looks away after the release.
            tank[0] = this.respawnTank(server, tank[0], -60.0D, TANK_Z);
            double[] x = {-60.0D};
            float movingBefore = this.health(server, tank[0]);
            run = this.shoot(context, server, tick -> tick < 28 ? new Vec3(x[0], G + 1.0D, TANK_Z) : AWAY,
                    400, 260, tick -> {
                        x[0] += 0.5556D;
                        server.runOnServer(s -> {
                            var moving = s.overworld().getEntity(tank[0]);
                            if (moving != null && moving.isAlive()) {
                                moving.setPos(x[0], G, TANK_Z);
                            }
                        });
                    }, true);
            float movingAfter = this.health(server, tank[0]);
            report.append(String.format(Locale.ROOT, "tank crossing at 40 km/h: missile left tick %d, tank %.0f -> %.0f%n", run.launchTick, movingBefore, movingAfter));
            check(run.launchTick >= 0 && movingAfter < movingBefore, "the missile did not hit the tank driving across", failures);
            context.waitTicks(100);

            // 5. No vehicle or creature under the mark: a building of dirt 250 blocks off; the aimed block is hit.
            tank[0] = this.respawnTank(server, tank[0], 400.0D, TANK_Z);
            // The block in the near face of the building (z 248): the ray from the cockpit meets that face first.
            BlockPos aimed = new BlockPos(2, G + 3, 248);
            server.runOnServer(s -> {
                for (int bx = 0; bx < 6; bx++) {
                    for (int by = 0; by < 6; by++) {
                        for (int bz = 0; bz < 6; bz++) {
                            s.overworld().setBlock(new BlockPos(bx, G + by, 248 + bz), Blocks.DIRT.defaultBlockState(), 2);
                        }
                    }
                }
            });
            Vec3 aimedCentre = Vec3.atCenterOf(aimed);
            run = this.shoot(context, server, tick -> tick < 28 ? aimedCentre : AWAY, 400, 160, tick -> { }, true);
            context.waitTicks(10);
            boolean gone = server.computeOnServer(s -> s.overworld().getBlockState(aimed).isAir());
            // The last tick it was seen is up to one step (7.5 blocks) before the impact: the aimed block itself going is the
            // proof it arrived; how close to the block it burst is for the screenshots and the play-test.
            double lastToAimed = run.lastSeen == null ? -1.0D : run.lastSeen.distanceTo(aimedCentre);
            report.append(String.format(Locale.ROOT, "ground point on a building: missile left tick %d, last seen %.1f blocks from the aimed block, block destroyed %s%n",
                    run.launchTick, lastToAimed, gone));
            check(run.launchTick >= 0, "no missile left at bare ground / a building under the mark", failures);
            check(gone && lastToAimed >= 0.0D && lastToAimed <= 8.5D, "the missile did not hit the aimed block (last seen " + lastToAimed + " blocks off, block air " + gone + ")", failures);
            context.waitTicks(100);
            // What the blast left of the building stands in the line of sight to the tank (x 0.5): an explosion is random, so
            // the next scenes' lock depended on which blocks survived (round 2 run 1: scenes 6 and 7 lost the lock). Clear it.
            int left = server.computeOnServer(s -> {
                int count = 0;
                for (int bx = 0; bx < 6; bx++) {
                    for (int by = 0; by < 6; by++) {
                        for (int bz = 0; bz < 6; bz++) {
                            BlockPos pos = new BlockPos(bx, G + by, 248 + bz);
                            if (!s.overworld().getBlockState(pos).isAir()) {
                                count++;
                                s.overworld().setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                            }
                        }
                    }
                }
                return count;
            });
            LOG.info("[a10-lock] building blocks left after the strike, cleared: {}", left);

            // 6. The AGM-65G: 1.5 s.
            for (int press = 0; press < 4 && !"vehicle_agm65g_missile".equals(this.selectedWeapon(context)); press++) {
                context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
                context.waitTicks(5);
            }
            LOG.info("[a10-lock] selected for the G scene: {}", this.selectedWeapon(context));
            tank[0] = this.respawnTank(server, tank[0], 0.5D, TANK_Z);
            run = this.shoot(context, server, tick -> tankCentre, 400, 120, tick -> { }, false);
            report.append(String.format(Locale.ROOT, "AGM-65G: lock %d ticks, speed %.2f b/t%n", run.launchTick - run.firstProgressTick, run.topSpeed));
            check(run.launchTick - run.firstProgressTick >= 28 && run.launchTick - run.firstProgressTick <= 34,
                    "the AGM-65G lock should take 1.5 s (30 ticks), it took " + (run.launchTick - run.firstProgressTick), failures);
            check(Math.abs(run.topSpeed - maverickG.maxSpeed()) < 0.3D, "the AGM-65G should fly " + maverickG.maxSpeed() + " blocks a tick, it flew " + run.topSpeed, failures);
            context.waitTicks(60);

            // 7. One missile per pull: fire held 5 s on the tank launches exactly one (the lock does not build again). On the
            // AGM-65, whose magazine has had time to reload: a gun that is empty or reloading builds no lock (the lock clears every
            // tick, the first runs' "0 missiles" with the G just fired).
            for (int press = 0; press < 4 && !"vehicle_agm65_missile".equals(this.selectedWeapon(context)); press++) {
                context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
                context.waitTicks(5);
            }
            tank[0] = this.respawnTank(server, tank[0], 0.5D, TANK_Z);
            LOG.info("[a10-lock] one-missile scene setup: selected {}, tank alive {}", this.selectedWeapon(context),
                    server.computeOnServer(sv -> sv.overworld().getEntity(tank[0]) != null));
            run = this.shoot(context, server, tick -> tankCentre, 100, 140, tick -> { }, false);
            report.append(String.format(Locale.ROOT, "fire held 100 ticks: %d missile(s)%n", run.missiles));
            check(run.missiles == 1, "fire held for 5 s must launch exactly one missile, it launched " + run.missiles, failures);

            // 8. The tones do not need the HUD: F1 on, the same lock, the same beeps and steady tone.
            context.waitTicks(200);
            try {
                context.runOnClient(mc -> {
                    mc.options.hideGui = true;
                    MaverickLockTone.resetLog();
                });
                tank[0] = this.respawnTank(server, tank[0], 0.5D, TANK_Z);
                this.shoot(context, server, tick -> tankCentre, 400, 120, tick -> { }, true);
                this.checkTones(context, report, failures, "HUD hidden", 20, true);
            } finally {
                context.runOnClient(mc -> mc.options.hideGui = false);
            }
        }
        LOG.info("{}", report);
        if (failures.length() > 0) {
            throw new AssertionError(failures + "\n" + report);
        }
    }

    // ---- Helpers.

    /**
     * The tones the pilot's client played since the log was reset: beeps start with the lock, each gap no longer than the
     * one before and the last clearly shorter than the first (they quicken), none after fire is let go (a lock that never
     * completes ends within the lock's own length), and the steady tone starts once and is off again when the missile has
     * left. {@code locks}: whether the lock completes in this scene.
     */
    private void checkTones(ClientGameTestContext context, StringBuilder report, StringBuilder failures, String scene, int needed, boolean locks) {
        long[] beeps = context.computeOnClient(mc -> MaverickLockTone.beepTicks());
        int starts = context.computeOnClient(mc -> MaverickLockTone.lockedToneStarts());
        boolean active = context.computeOnClient(mc -> MaverickLockTone.lockedToneActive());
        StringBuilder gaps = new StringBuilder();
        boolean quickening = true;
        for (int i = 1; i < beeps.length; i++) {
            long gap = beeps[i] - beeps[i - 1];
            gaps.append(gap).append(' ');
            quickening &= i == 1 || gap <= beeps[i - 1] - beeps[i - 2];
        }
        report.append(String.format(Locale.ROOT, "tones, %s: %d beeps (gaps in ticks: %s), steady tone started %d times, playing now %s%n",
                scene, beeps.length, gaps.toString().trim(), starts, active));
        check(beeps.length >= 1, scene + ": no beep sounded when the lock began", failures);
        if (locks) {
            check(beeps.length >= 4 && beeps.length <= 8, scene + ": a " + needed + "-tick lock should beep 4 to 8 times, it beeped " + beeps.length, failures);
            check(quickening && beeps.length >= 3 && beeps[beeps.length - 1] - beeps[beeps.length - 2] < beeps[1] - beeps[0],
                    scene + ": the beeps should come quicker as the lock builds (gaps " + gaps.toString().trim() + ")", failures);
            check(starts == 1, scene + ": the steady tone should start once at the lock, it started " + starts + " times", failures);
            check(!active, scene + ": the steady tone is still playing after the missile left", failures);
        } else {
            check(beeps.length >= 1 && beeps.length <= 3 && beeps[beeps.length - 1] - beeps[0] <= needed + 2, scene + ": beeps went on after fire was let go (" + gaps.toString().trim() + ")", failures);
            check(starts == 0 && !active, scene + ": the steady tone played although the lock never completed", failures);
        }
    }

    private String selectedWeapon(ClientGameTestContext context) {
        return context.computeOnClient(mc -> vehicle(mc) == null || vehicle(mc).selectedVehicleWeaponId(mc.player) == null ? "none"
                : vehicle(mc).selectedVehicleWeaponId(mc.player).getPath());
    }

    /** Waits (up to 40 s) until every listed block column's chunk is loaded on the server. */
    private void waitForChunks(ClientGameTestContext context, TestServerContext server, int[][] columns) {
        // Forced and loaded from here (the forceload command did not bring the far chunks in within 40 s): the corridor the
        // missiles fly along and the row the tanks stand and drive on.
        server.runOnServer(s -> {
            for (int cx = -1; cx <= 1; cx++) {
                for (int cz = -1; cz <= 21; cz++) {
                    s.overworld().setChunkForced(cx, cz, true);
                    s.overworld().getChunk(cx, cz);
                }
            }
            for (int cx = -5; cx <= 7; cx++) {
                for (int cz = 17; cz <= 20; cz++) {
                    s.overworld().setChunkForced(cx, cz, true);
                    s.overworld().getChunk(cx, cz);
                }
            }
        });
        for (int tick = 0; tick < 800; tick++) {
            boolean all = server.computeOnServer(s -> {
                for (int[] column : columns) {
                    if (s.overworld().getChunkSource().getChunkNow(column[0] >> 4, column[1] >> 4) == null) {
                        return false;
                    }
                }
                return true;
            });
            if (all) {
                LOG.info("[a10-lock] chunks loaded after {} ticks", tick);
                return;
            }
            context.waitTick();
        }
        throw new AssertionError("SETUP: the chunks around the tanks never loaded");
    }

    /**
     * Holds fire for {@code holdTicks} ticks (until the missile leaves, when {@code releaseOnLaunch}) while the pilot looks
     * along {@code mark(tick)}, and watches {@code watchTicks} ticks. {@code each} runs on every tick (it moves a target).
     * After the launch the mark is whatever {@code mark} gives for the later ticks (a test turns the pilot away there).
     */
    private Run shoot(ClientGameTestContext context, TestServerContext server, IntFunction<Vec3> mark, int holdTicks, int watchTicks,
                      IntConsumer each, boolean releaseOnLaunch) {
        Run run = new Run();
        boolean holding = true;
        context.getInput().holdKey(options -> options.keyAttack);
        Vec3 previous = null;
        int lastId = -1;
        for (int tick = 0; tick < watchTicks; tick++) {
            Vec3 look = mark.apply(tick);
            this.lookAt(context, look);
            each.accept(tick);
            if (holding && (tick >= holdTicks || releaseOnLaunch && run.launchTick >= 0)) {
                context.getInput().releaseKey(options -> options.keyAttack);
                holding = false;
                run.progressAfterRelease = -2;
            }
            context.waitTick();
            Object[] seen = server.computeOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                int progress = player.getVehicle() instanceof VehicleEntity jet ? jet.holdLockProgress() : -1;
                VehicleMissileEntity found = null;
                for (VehicleMissileEntity missile : player.level().getEntitiesOfClass(VehicleMissileEntity.class, player.getBoundingBox().inflate(700.0D))) {
                    found = missile;
                }
                return new Object[] {progress, found == null ? -1 : found.getId(), found == null ? null : found.position(),
                        found == null ? null : found.getDeltaMovement()};
            });
            int progress = (Integer) seen[0];
            if (tick == 3 || tick == 40) {
                LOG.info("[a10-lock] shoot tick {}: {}", tick, server.computeOnServer(sv -> sv.getPlayerList().getPlayers().getFirst().getVehicle() instanceof VehicleEntity jet ? jet.holdLockDebug() : "no jet"));
            }
            run.maxProgress = Math.max(run.maxProgress, progress);
            run.lastTarget = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().getVehicle() instanceof VehicleEntity jet ? jet.holdLockTargetId() : -3);
            if (progress > 0 && run.firstProgressTick < 0) {
                run.firstProgressTick = tick;
            }
            if (progress > 0 && run.launchTick < 0) {
                Object[] hud = context.computeOnClient(mc -> {
                    VehicleEntity jet = vehicle(mc);
                    if (jet == null) {
                        return new Object[] {false, null, null};
                    }
                    Vec3 point = VehicleHudOverlay.holdLockDrawPoint(mc, jet);
                    boolean known = jet.holdLockTargetId() >= 0 && mc.level.getEntity(jet.holdLockTargetId()) != null;
                    return new Object[] {known, point, point == null ? null : VehicleHudOverlay.lockRange(jet.position().distanceTo(point))};
                });
                if (hud[1] != null) {
                    run.clientHadTarget = (Boolean) hud[0];
                    run.hudPoint = (Vec3) hud[1];
                    run.hudRange = (String) hud[2];
                }
            }
            if (tick == run.firstProgressTick + 10 && run.firstProgressTick >= 0) {
                run.progressAtTen = progress;
            }
            if (!holding) {
                // The release reaches the server a tick or two later: the last reading is the one that counts.
                run.progressAfterRelease = progress;
            }
            int id = (Integer) seen[1];
            if (id >= 0) {
                if (id != lastId) {
                    run.missiles++;
                    lastId = id;
                    if (run.launchTick < 0) {
                        run.launchTick = tick;
                    }
                    previous = null;
                }
                Vec3 at = (Vec3) seen[2];
                if (previous != null) {
                    run.topSpeed = Math.max(run.topSpeed, at.distanceTo(previous));
                }
                previous = at;
                run.lastSeen = at;
                run.lastMotion = (Vec3) seen[3];
            }
        }
        if (holding) {
            context.getInput().releaseKey(options -> options.keyAttack);
        }
        return run;
    }

    private int spawnTank(TestServerContext server, double x, double z) {
        return server.computeOnServer(s -> {
            VehicleEntity tank = ModEntities.BMP2.get().create(s.overworld(), EntitySpawnReason.COMMAND);
            tank.snapTo(x, G, z, 0.0F, 0.0F);
            s.overworld().addFreshEntity(tank);
            return tank.getId();
        });
    }

    /** A fresh tank in the old one's place (a hit one is damaged or gone). */
    private int respawnTank(TestServerContext server, int old, double x, double z) {
        int filled = server.computeOnServer(s -> {
            var gone = s.overworld().getEntity(old);
            if (gone != null) {
                gone.discard();
            }
            // The last hit left a crater (random depth): a tank sunk in it is hidden by the near rim from the cockpit 300 blocks
            // off, the flat line of sight (round 2 run 2: scene 7 lost its lock). Fill the ground back and clear fire above it.
            int count = 0;
            int cx = (int) Math.floor(x);
            int cz = (int) Math.floor(z);
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            for (int bx = cx - 8; bx <= cx + 8; bx++) {
                for (int bz = cz - 8; bz <= cz + 8; bz++) {
                    for (int by = G - 8; by < G + 4; by++) {
                        pos.set(bx, by, bz);
                        if (s.overworld().isOutsideBuildHeight(pos)) {
                            continue;
                        }
                        boolean air = s.overworld().getBlockState(pos).isAir();
                        if (by < G && air) {
                            s.overworld().setBlock(pos, Blocks.DIRT.defaultBlockState(), 2);
                            count++;
                        } else if (by >= G && !air) {
                            s.overworld().setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                        }
                    }
                }
            }
            return count;
        });
        if (filled > 0) {
            LOG.info("[a10-lock] crater under the tank at {} {} filled: {} blocks", x, z, filled);
        }
        return this.spawnTank(server, x, z);
    }

    private float health(TestServerContext server, int id) {
        return server.computeOnServer(s -> s.overworld().getEntity(id) instanceof VehicleEntity v ? v.vehicleHealth() : 0.0F);
    }

    /** Turns the player's view to look at a point from the camera. */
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

    private static void check(boolean condition, String message, StringBuilder failures) {
        if (!condition) {
            failures.append(message).append(System.lineSeparator());
        }
    }
}
