package ttv.migami.jeg.gametest;

import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.ChinookSling;

public class Ch47SlingResponseClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        boolean enforce = Boolean.parseBoolean(System.getProperty("jeg.slingResponse.assert", "true"));
        String tag = System.getProperty("jeg.slingResponse.tag", "after");
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("time set noon");
            server.runCommand("tp @p 0.5 -55 0.5 0 0");
            server.runCommand("summon jeg:pickup 0.5 -60 10.5");
            server.runCommand("summon jeg:ch47 0.5 -51.5 9.9");
            context.waitTicks(20);
            server.runCommand("ride @p mount @e[type=jeg:ch47,limit=1]");
            context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
            context.waitTicks(20);

            // Hook pickup and climb to clear altitude.
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(75);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(15);
            int state = server.computeOnServer(s -> this.chinook(s).sling().state());
            if (state != ChinookSling.CARRYING) {
                throw new AssertionError("Pickup not hooked, state=" + state);
            }
            context.getInput().holdKey(options -> options.keyJump);
            context.waitTicks(55);
            context.getInput().releaseKey(options -> options.keyJump);
            context.waitTicks(80);

            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                mc.options.hideGui = true;
                mc.gui.getChat().clearMessages(true);
            });
            context.waitTicks(4);

            double[] prevVel = {0.0D};
            double maxClientSyncErr = 0.0D;
            double maxRopeOver = 0.0D;

            // Phase 1: Accelerate forward (W held 45 ticks).
            context.getInput().holdKey(options -> options.keyUp);
            double accelMinAlong = Double.POSITIVE_INFINITY;
            for (int t = 1; t <= 45; t++) {
                context.waitTick();
                double[] m = this.sample(context, server, prevVel);
                accelMinAlong = Math.min(accelMinAlong, m[2]);
                maxClientSyncErr = Math.max(maxClientSyncErr, Math.abs(m[3] - m[2]));
                maxRopeOver = Math.max(maxRopeOver, m[4]);
                if (t % 15 == 0) {
                    LOG.info("[ch47-sling-resp] accel t={} v={} a={} srvAlong={} cliAlong={} ropeOver={}",
                            t, fmt(m[0]), fmt(m[1]), fmt(m[2]), fmt(m[3]), fmt(m[4]));
                }
                if (t == 35) {
                    this.shot(context, "ch47_sling_" + tag + "_01_accel");
                }
            }

            // Phase 2: Hold W into steady cruise (85 more ticks, total 130 ticks of W).
            double cruiseMaxFwd = Double.NEGATIVE_INFINITY;
            double cruiseEndAlong = 0.0D;
            for (int t = 46; t <= 130; t++) {
                context.waitTick();
                double[] m = this.sample(context, server, prevVel);
                cruiseMaxFwd = Math.max(cruiseMaxFwd, m[2]);
                cruiseEndAlong = m[2];
                maxClientSyncErr = Math.max(maxClientSyncErr, Math.abs(m[3] - m[2]));
                maxRopeOver = Math.max(maxRopeOver, m[4]);
                if (t % 15 == 0) {
                    LOG.info("[ch47-sling-resp] cruise t={} v={} a={} srvAlong={} cliAlong={} ropeOver={}",
                            t, fmt(m[0]), fmt(m[1]), fmt(m[2]), fmt(m[3]), fmt(m[4]));
                }
                if (t == 110) {
                    this.shot(context, "ch47_sling_" + tag + "_02_cruise");
                }
            }
            context.getInput().releaseKey(options -> options.keyUp);

            // Phase 3: Active braking / reverse (S held 35 ticks).
            context.getInput().holdKey(options -> options.keyDown);
            double brakeMaxFwd = Double.NEGATIVE_INFINITY;
            for (int t = 1; t <= 35; t++) {
                context.waitTick();
                double[] m = this.sample(context, server, prevVel);
                brakeMaxFwd = Math.max(brakeMaxFwd, m[2]);
                maxClientSyncErr = Math.max(maxClientSyncErr, Math.abs(m[3] - m[2]));
                maxRopeOver = Math.max(maxRopeOver, m[4]);
                if (t % 10 == 0 || t == 35) {
                    LOG.info("[ch47-sling-resp] brake t={} v={} a={} srvAlong={} cliAlong={} ropeOver={}",
                            t, fmt(m[0]), fmt(m[1]), fmt(m[2]), fmt(m[3]), fmt(m[4]));
                }
                if (t == 22) {
                    this.shot(context, "ch47_sling_" + tag + "_03_brake");
                }
            }
            context.getInput().releaseKey(options -> options.keyDown);

            // Phase 4: Re-accelerate forward (W held 40 ticks).
            context.getInput().holdKey(options -> options.keyUp);
            double reaccelMinAlong = Double.POSITIVE_INFINITY;
            for (int t = 1; t <= 40; t++) {
                context.waitTick();
                double[] m = this.sample(context, server, prevVel);
                reaccelMinAlong = Math.min(reaccelMinAlong, m[2]);
                maxClientSyncErr = Math.max(maxClientSyncErr, Math.abs(m[3] - m[2]));
                maxRopeOver = Math.max(maxRopeOver, m[4]);
                if (t % 10 == 0) {
                    LOG.info("[ch47-sling-resp] reaccel t={} v={} a={} srvAlong={} cliAlong={} ropeOver={}",
                            t, fmt(m[0]), fmt(m[1]), fmt(m[2]), fmt(m[3]), fmt(m[4]));
                }
                if (t == 30) {
                    this.shot(context, "ch47_sling_" + tag + "_04_reaccel");
                }
            }
            context.getInput().releaseKey(options -> options.keyUp);

            // Phase 5: Hands-off settle to hover (90 ticks).
            double hoverEndAbs = 0.0D;
            double hoverPeakAfter60 = 0.0D;
            for (int t = 1; t <= 90; t++) {
                context.waitTick();
                double[] m = this.sample(context, server, prevVel);
                if (t >= 60) {
                    hoverPeakAfter60 = Math.max(hoverPeakAfter60, Math.abs(m[2]));
                }
                if (t == 90) {
                    hoverEndAbs = Math.abs(m[2]);
                }
                maxClientSyncErr = Math.max(maxClientSyncErr, Math.abs(m[3] - m[2]));
                maxRopeOver = Math.max(maxRopeOver, m[4]);
                if (t % 20 == 0 || t == 90) {
                    LOG.info("[ch47-sling-resp] settle t={} v={} a={} srvAlong={} cliAlong={} ropeOver={}",
                            t, fmt(m[0]), fmt(m[1]), fmt(m[2]), fmt(m[3]), fmt(m[4]));
                }
                if (t == 80) {
                    this.shot(context, "ch47_sling_" + tag + "_05_settle");
                }
            }

            LOG.info("[ch47-sling-resp] SUMMARY ({}): accelMin={} cruiseMaxFwd={} cruiseEnd={} brakeMaxFwd={} reaccelMin={} hoverPeak60={} hoverEnd90={} maxClientErr={} maxRopeOver={}",
                    tag, fmt(accelMinAlong), fmt(cruiseMaxFwd), fmt(cruiseEndAlong), fmt(brakeMaxFwd),
                    fmt(reaccelMinAlong), fmt(hoverPeakAfter60), fmt(hoverEndAbs), fmt(maxClientSyncErr), fmt(maxRopeOver));

            if (enforce) {
                StringBuilder fail = new StringBuilder();
                if (accelMinAlong > -2.5D) {
                    fail.append("Expected clear rearward trail (<= -2.5) during initial accel, got ").append(fmt(accelMinAlong)).append('\n');
                }
                if (cruiseMaxFwd > 0.75D) {
                    fail.append("Load swung too far ahead during steady forward cruise (maxFwd=").append(fmt(cruiseMaxFwd)).append(")\n");
                }
                if (brakeMaxFwd < 1.5D) {
                    fail.append("Expected clear forward swing (>= 1.5) during active braking, got ").append(fmt(brakeMaxFwd)).append('\n');
                }
                if (reaccelMinAlong > -1.2D) {
                    fail.append("Expected clear rearward trail (<= -1.2) on re-acceleration, got ").append(fmt(reaccelMinAlong)).append('\n');
                }
                if (hoverPeakAfter60 > 3.5D || hoverEndAbs > 2.5D) {
                    fail.append("Expected cargo swing to damp cleanly (peak60=").append(fmt(hoverPeakAfter60))
                            .append(", end90=").append(fmt(hoverEndAbs)).append(")\n");
                }
                if (maxRopeOver > 0.15D) {
                    fail.append("Rope length exceeded by ").append(fmt(maxRopeOver)).append('\n');
                }
                if (fail.length() > 0) {
                    throw new AssertionError(fail.toString());
                }
            }
            LOG.info("[ch47-sling-resp] COMPLETE");
        } finally {
            context.runOnClient(mc -> mc.options.hideGui = false);
        }
    }

    /** Returns {fwdSpeed, fwdAccel, srvAlong, cliAlong, ropeOver}. Signed: - = trailing behind, + = ahead of hook. */
    private double[] sample(ClientGameTestContext context, TestServerContext server, double[] prevVel) {
        double[] srv = server.computeOnServer(s -> {
            ChinookEntity ch47 = this.chinook(s);
            ChinookSling sling = ch47.sling();
            double yaw = Math.toRadians(ch47.getYRot());
            Vec3 fwd = new Vec3(-Math.sin(yaw), 0.0D, Math.cos(yaw));
            double v = ch47.getDeltaMovement().dot(fwd);
            Vec3 off = sling.endWorld().subtract(sling.hookWorld(1.0F));
            double along = off.dot(fwd);
            double over = Math.max(0.0D, off.length() - sling.length());
            return new double[]{v, along, over};
        });
        double cliAlong = context.computeOnClient(mc -> {
            if (!(mc.player.getVehicle() instanceof ChinookEntity ch47)) {
                return Double.NaN;
            }
            double yaw = Math.toRadians(ch47.getYRot());
            Vec3 fwd = new Vec3(-Math.sin(yaw), 0.0D, Math.cos(yaw));
            Vec3 off = ch47.sling().clientEnd(1.0F).subtract(ch47.sling().hookWorld(1.0F));
            return off.dot(fwd);
        });
        double accel = srv[0] - prevVel[0];
        prevVel[0] = srv[0];
        return new double[]{srv[0], accel, srv[1], cliAlong, srv[2]};
    }

    private void shot(ClientGameTestContext context, String name) {
        context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
        context.takeScreenshot(name);
    }

    private ChinookEntity chinook(net.minecraft.server.MinecraftServer server) {
        return server.overworld().getEntitiesOfClass(ChinookEntity.class,
                server.getPlayerList().getPlayers().getFirst().getBoundingBox().inflate(128.0D)).getFirst();
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }
}
