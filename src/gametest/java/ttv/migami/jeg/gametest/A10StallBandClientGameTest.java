package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.client.VehicleInputHandler;
import ttv.migami.jeg.vehicle.client.overlay.VehicleHudOverlay;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

import java.util.Locale;

/**
 * Verifies the A-10's lowered stall threshold in airborne flight:
 * (1) warning and true stall onset speeds in HUD m/s during level/nose-up deceleration,
 * (2) steady powered flight held inside the new slow-flight band (18 m/s / 0.90 b/t) without stall warning,
 * (3) true aerodynamic stall below the new threshold and clean recovery.
 */
@SuppressWarnings("UnstableApiUsage")
public final class A10StallBandClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final double SLOW_BAND_SPEED = 0.92D; // 18.4 m/s HUD (below old 19.9/21.2 m/s stall, above new 16.0/17.0 m/s)

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder report = new StringBuilder();
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("tp @a 0 150 0 0 0");
            context.waitTicks(5);
            server.runCommand("summon jeg:a10 0 150 0 {Rotation:[0f,0f]}");
            context.waitTicks(5);
            server.runCommand("ride @p mount @e[type=jeg:a10,limit=1,sort=nearest]");
            context.waitFor(mc -> vehicle(mc) != null);
            context.waitTicks(5);

            double[] cfg = server.computeOnServer(s -> {
                VehicleEntity jet = (VehicleEntity) s.getPlayerList().getPlayers().getFirst().getVehicle();
                var e = jet.vehicleData().defaults().engine();
                return new double[]{e.jetStallSpeed(), e.jetRotateSpeed(), e.maxForwardSpeed(), e.jetMaxDiveSpeed()};
            });
            report.append(String.format(Locale.ROOT,
                    "[a10-stall] config: stall=%.3f (%.1f m/s), rotate=%.3f (%.1f m/s), max=%.3f (%.1f m/s), dive=%.3f (%.1f m/s)%n",
                    cfg[0], cfg[0] * 20.0D, cfg[1], cfg[1] * 20.0D, cfg[2], cfg[2] * 20.0D, cfg[3], cfg[3] * 20.0D));

            // Phase A: Deceleration from 25 m/s (1.25 b/t) at idle while holding nose-up (-12 deg)
            resetAirborne(context, server, 150.0D, 1.25D, 0.0F);
            context.getInput().holdKey(options -> options.keyUp);
            for (int t = 0; t < 40; t++) {
                holdPitch(context, 0.0F);
            }
            context.getInput().releaseKey(options -> options.keyUp);
            resetAirborne(context, server, 150.0D, 1.25D, 0.0F);
            // Settle airborneTicks > 20 at 1.25 b/t with cruise on
            setCruise(context, true);
            for (int t = 0; t < 28; t++) {
                holdPitch(context, 0.0F);
            }
            // Disengage cruise and decelerate at idle while holding nose up
            setCruise(context, false);
            context.getInput().holdKey(options -> options.keyDown);
            double warnSpeed = -1.0D, warnHud = -1.0D, warnAlpha = 0.0D;
            double stallSpeed = -1.0D, stallHud = -1.0D, stallAlpha = 0.0D, stallVy = 0.0D;
            int warnTick = -1, stallTick = -1;
            for (int t = 1; t <= 350; t++) {
                State s = holdPitch(context, -12.0F);
                if (warnTick < 0 && s.stallWarning) {
                    warnTick = t;
                    warnSpeed = s.speed;
                    warnHud = s.hudSpeed;
                    warnAlpha = s.alpha;
                }
                if (stallTick < 0 && s.stallWarning && s.alpha > 13.5F && s.vy < -0.08D) {
                    stallTick = t;
                    stallSpeed = s.speed;
                    stallHud = s.hudSpeed;
                    stallAlpha = s.alpha;
                    stallVy = s.vy;
                    break;
                }
            }
            context.getInput().releaseKey(options -> options.keyDown);
            report.append(String.format(Locale.ROOT,
                    "[a10-stall] onset: warn t=%d speed=%.3f b/t (%.1f m/s, hud=%.1f m/s) alpha=%.1f | stall t=%d speed=%.3f b/t (%.1f m/s, hud=%.1f m/s) alpha=%.1f vy=%.3f%n",
                    warnTick, warnSpeed, warnSpeed * 20.0D, warnHud, warnAlpha,
                    stallTick, stallSpeed, stallSpeed * 20.0D, stallHud, stallAlpha, stallVy));
            if (warnTick < 0 || stallTick < 0) {
                failures.append("Phase A did not reach warning and stall\n");
            }

            // Phase B: Hold steady powered flight inside the new slow-flight band (0.92 b/t = 18.4 m/s HUD)
            // Spool up briefly from Phase A idle before engaging slow-band cruise
            resetAirborne(context, server, 150.0D, SLOW_BAND_SPEED, -6.0F);
            context.getInput().holdKey(options -> options.keyUp);
            for (int t = 0; t < 15; t++) {
                context.waitTick();
            }
            context.getInput().releaseKey(options -> options.keyUp);
            resetAirborne(context, server, 150.0D, SLOW_BAND_SPEED, -6.0F);
            setCruise(context, true);
            double bandMin = Double.MAX_VALUE, bandMax = 0.0D, bandMaxAlpha = 0.0D;
            double bandMinHud = Double.MAX_VALUE, bandMaxHud = 0.0D;
            double startY = 0.0D;
            boolean bandWarned = false;
            for (int t = 1; t <= 140; t++) {
                context.waitTick();
                State s = state(context);
                if (t == 40) {
                    startY = s.y;
                }
                if (t > 40) {
                    bandMin = Math.min(bandMin, s.speed);
                    bandMax = Math.max(bandMax, s.speed);
                    bandMinHud = Math.min(bandMinHud, s.hudSpeed);
                    bandMaxHud = Math.max(bandMaxHud, s.hudSpeed);
                    bandMaxAlpha = Math.max(bandMaxAlpha, s.alpha);
                    bandWarned |= s.stallWarning;
                }
            }
            double endY = state(context).y;
            float cruiseSet = context.computeOnClient(mc -> VehicleInputHandler.jetCruiseTarget());
            report.append(String.format(Locale.ROOT,
                    "[a10-stall] slow-band hold (cruise=%.3f / %.1f m/s): speed=%.3f..%.3f b/t (%.1f..%.1f m/s, hud=%.1f..%.1f m/s), maxAlpha=%.1f, dy=%.1f, warned=%s%n",
                    cruiseSet, cruiseSet * 20.0D, bandMin, bandMax, bandMin * 20.0D, bandMax * 20.0D,
                    bandMinHud, bandMaxHud, bandMaxAlpha, endY - startY, bandWarned));
            if (bandWarned) {
                failures.append(String.format(Locale.ROOT, "Slow-flight band 18.4 m/s triggered stall warning (maxAlpha=%.1f, min=%.1f m/s)%n",
                        bandMaxAlpha, bandMin * 20.0D));
            }
            if (bandMin < 0.85D || bandMax > 0.99D) {
                failures.append(String.format(Locale.ROOT, "Slow-flight band drifted outside 17.0..19.8 m/s (%.1f..%.1f m/s)%n",
                        bandMin * 20.0D, bandMax * 20.0D));
            }
            if (Math.abs(endY - startY) > 12.0D) {
                failures.append(String.format(Locale.ROOT, "Slow-flight band lost/gained too much altitude (dy=%.1f)%n", endY - startY));
            }

            // Phase C: Disengage cruise, decelerate below new stall threshold, confirm true stall + clean recovery
            setCruise(context, false);
            context.getInput().holdKey(options -> options.keyDown);
            context.getInput().holdKey(KeyBindings.VEHICLE_BRAKE_DESCEND);
            boolean lowStalled = false;
            double lowStallSpeed = 0.0D, lowStallAlpha = 0.0D, lowStallVy = 0.0D;
            for (int t = 1; t <= 300 && !lowStalled; t++) {
                State s = holdPitch(context, -12.0F);
                if (s.stallWarning && s.alpha > 13.5F && s.vy < -0.08D) {
                    lowStalled = true;
                    lowStallSpeed = s.speed;
                    lowStallAlpha = s.alpha;
                    lowStallVy = s.vy;
                }
            }
            context.getInput().releaseKey(options -> options.keyDown);
            context.getInput().releaseKey(KeyBindings.VEHICLE_BRAKE_DESCEND);

            context.getInput().holdKey(options -> options.keyUp);
            boolean recovered = false;
            int recoverTick = -1;
            double recoverSpeed = 0.0D;
            for (int t = 1; t <= 260 && !recovered; t++) {
                State cur = state(context);
                State after = cur.speed < 1.40D ? holdPitch(context, 22.0F) : holdPitch(context, -2.0F);
                if (after.speed > 1.40D && after.vy > -0.05D && !after.stallWarning) {
                    recovered = true;
                    recoverTick = t;
                    recoverSpeed = after.speed;
                }
            }
            context.getInput().releaseKey(options -> options.keyUp);
            report.append(String.format(Locale.ROOT,
                    "[a10-stall] below-band stall=%s (speed=%.3f / %.1f m/s, alpha=%.1f, vy=%.3f) | recovered=%s (t=%d, speed=%.3f / %.1f m/s)%n",
                    lowStalled, lowStallSpeed, lowStallSpeed * 20.0D, lowStallAlpha, lowStallVy,
                    recovered, recoverTick, recoverSpeed, recoverSpeed * 20.0D));
            if (!lowStalled || !recovered) {
                failures.append("Phase C stall/recovery failed: stalled=" + lowStalled + " recovered=" + recovered + "\n");
            }
            if (lowStallSpeed >= 0.90D) {
                failures.append(String.format(Locale.ROOT, "True stall occurred at %.1f m/s (expected below 18.0 m/s)%n",
                        lowStallSpeed * 20.0D));
            }
        } finally {
            LOGGER.info("\n{}", report);
        }
        if (failures.length() > 0) {
            throw new AssertionError(failures.toString() + report);
        }
    }

    private static void setCruise(ClientGameTestContext context, boolean on) {
        boolean isOn = context.computeOnClient(mc -> VehicleInputHandler.jetCruiseTarget() >= 0.0F);
        if (isOn != on) {
            context.getInput().pressKey(KeyBindings.VEHICLE_AUTO_FORWARD);
            context.waitTick();
        }
    }

    private static void resetAirborne(ClientGameTestContext context, TestServerContext server, double y, double speed, float pitch) {
        double[] xz = server.computeOnServer(s -> {
            VehicleEntity jet = (VehicleEntity) s.getPlayerList().getPlayers().getFirst().getVehicle();
            double x = jet.getX(), z = jet.getZ();
            jet.setPos(x, y, z);
            jet.setYRot(0.0F);
            jet.setXRot(pitch);
            jet.setRoll(0.0F);
            jet.setDeltaMovement(0.0D, 0.0D, speed);
            return new double[]{x, z};
        });
        context.runOnClient(mc -> {
            VehicleEntity jet = vehicle(mc);
            if (jet != null) {
                jet.setPos(xz[0], y, xz[1]);
                jet.setYRot(0.0F);
                jet.setXRot(pitch);
                jet.setRoll(0.0F);
                jet.setDeltaMovement(0.0D, 0.0D, speed);
            }
        });
        context.waitTicks(3);
    }

    private static State holdPitch(ClientGameTestContext context, float targetPitch) {
        State s = state(context);
        double dy = Mth.clamp((targetPitch - s.pitch) * 0.45D, -6.0D, 6.0D);
        double dx = Math.abs(s.roll) > 120.0F ? 0.0D : Mth.clamp(s.roll * 0.15D, -6.0D, 6.0D);
        context.getInput().moveCursor(-dx, dy);
        context.waitTick();
        return state(context);
    }

    private record State(double y, double speed, double hudSpeed, double vy, float pitch, float roll, float alpha, boolean stallWarning) {
    }

    private static State state(ClientGameTestContext context) {
        return context.computeOnClient(mc -> {
            VehicleEntity jet = vehicle(mc);
            if (jet == null) {
                return new State(0, 0, 0, 0, 0, 0, 0, false);
            }
            Vec3 v = jet.getDeltaMovement();
            return new State(jet.getY(), v.length(), VehicleHudOverlay.jetSpeed(jet), v.y,
                    jet.getXRot(), jet.roll(), jet.jetAngleOfAttack(), jet.jetStallWarning());
        });
    }

    private static VehicleEntity vehicle(Minecraft mc) {
        return mc.player != null && mc.player.getVehicle() instanceof VehicleEntity v ? v : null;
    }
}
