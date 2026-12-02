package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The LAV-25 (design/lav25/BRIEF.md), the numbers that must not regress: the 15.5 m turning circle (radius 7.75 blocks, within
 * 10 %) from a crawl, the 100 km/h road top speed (1.39 blocks a tick, 72 km/h being 1.0), the 10.4 km/h swim (0.1445 a
 * tick) across a river and out, and the turret's traverse (1.8 degrees a tick) and elevation (1.25) rates. The 25 mm AP and
 * HE feeds and the M240 reaching full range from the muzzle are in VehicleGunReachClientGameTest.
 */
public class Lav25ClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final double TOP_SPEED = 100.0D / 72.0D;
    private static final double SWIM_SPEED = 0.1445D;
    private static final double RADIUS = 7.75D;
    /** The crawl the turning circle is measured at: 0.15 blocks a tick, 3 m/s (10.8 km/h), and the band around it that counts. */
    private static final double CRAWL = 0.15D;
    private static final double CRAWL_BAND = 0.03D;
    private int lavId = -1;

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder report = new StringBuilder("LAV-25 report\n");
        StringBuilder failures = new StringBuilder();
        context.runOnClient(mc -> mc.options.renderDistance().set(10));
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender(false, 2400);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("time set noon");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("forceload add -16 -330 16 96");
            server.runCommand("forceload add 24 -48 80 8");
            // A straight road running north for 300 blocks, a river 4 deep south of it, and a flat pad for the circle.
            server.runCommand("fill -12 -61 -320 12 -59 20 minecraft:dirt");
            server.runCommand("fill -12 -63 21 12 -60 50 minecraft:water");
            server.runCommand("fill -12 -61 51 12 -59 85 minecraft:dirt");
            server.runCommand("fill -12 -63 44 12 -62 50 minecraft:dirt");
            server.runCommand("fill -12 -61 47 12 -61 50 minecraft:dirt");
            server.runCommand("fill -12 -60 49 12 -60 50 minecraft:dirt");
            server.runCommand("fill 24 -61 -48 80 -59 8 minecraft:dirt");
            server.runCommand("tp @a 4.5 -58 6 0 0");
            context.waitTicks(20);

            // 1. Turning circle from a crawl: full lock held, the throttle pulsed to keep the speed at CRAWL (the keys give
            // full throttle or none, and the steering weakens with speed, so a circle at top speed is far wider than the
            // crawl's). Once it has held the crawl for 100 ticks, the path length and the yaw turned (both summed tick by
            // tick, the yaw unwrapped) are taken over at least 200 degrees of the circle. The radius is the length of the
            // arc over the angle, not the chord between two samples (which is shorter than the arc).
            this.spawn(context, server, 50.5D, -58.0D, -20.5D, 180.0F);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.getInput().holdKey(options -> options.keyLeft);
            double[] prev = server.computeOnServer(s -> pose(this.lav(s)));
            boolean throttle = false;
            double travelled = 0.0D, turnedDegrees = 0.0D, speedSum = 0.0D, speedMin = 9.0D, speedMax = 0.0D;
            int ticks = 0, lapTicks = 0, bandTicks = 0;
            while (ticks < 100 || Math.abs(turnedDegrees) < 200.0D && lapTicks < 1500) {
                context.waitTick();
                double[] now = server.computeOnServer(s -> pose(this.lav(s)));
                double step = Math.hypot(now[0] - prev[0], now[1] - prev[1]);
                if (ticks >= 100) {
                    lapTicks++;
                    speedMin = Math.min(speedMin, step);
                    speedMax = Math.max(speedMax, step);
                    // Only the ticks at the crawl count: the arc and the yaw turned over the ticks whose speed is inside
                    // the band (the throttle is full or none, so the speed swings around it; the rest of the lap is not
                    // this circle).
                    if (Math.abs(step - CRAWL) <= CRAWL_BAND) {
                        bandTicks++;
                        travelled += step;
                        speedSum += step;
                        turnedDegrees += Mth.wrapDegrees((float) (now[2] - prev[2]));
                    }
                }
                prev = now;
                ticks++;
                boolean wantThrottle = step < CRAWL;
                if (wantThrottle != throttle) {
                    if (wantThrottle) {
                        context.getInput().holdKey(options -> options.keyUp);
                    } else {
                        context.getInput().releaseKey(options -> options.keyUp);
                    }
                    throttle = wantThrottle;
                }
            }
            double turned = Math.abs(turnedDegrees) * Mth.DEG_TO_RAD;
            int settleTicks = 100;
            // Ackermann: the second axle turns less than the first, by the ratio of their distances to the turn centre.
            float[] axles = context.computeOnClient(mc -> {
                VehicleEntity v = (VehicleEntity) mc.level.getEntity(this.lavId);
                float first = v.wheelSteer(1.0F);
                return new float[]{first, v.vehicleData().wheels().angleFor("wheel_front2_left", first),
                        v.vehicleData().wheels().steerRatio().get("wheel_front2_left")};
            });
            report.append(String.format("steering: first axle %.1f degrees, second %.1f (ratio of tangents %.3f, data %.3f)%n", axles[0], axles[1],
                    Math.tan(Math.toRadians(axles[1])) / Math.tan(Math.toRadians(axles[0])), axles[2]));
            if (Math.abs(axles[0]) < 3.0F || Math.abs(axles[1]) >= Math.abs(axles[0])
                    || Math.abs(Math.tan(Math.toRadians(axles[1])) / Math.tan(Math.toRadians(axles[0])) - axles[2]) > 0.02D) {
                failures.append("the second axle does not turn less than the first by Ackermann\n");
            }
            context.getInput().releaseKey(options -> options.keyLeft);
            context.getInput().releaseKey(options -> options.keyUp);
            double radius = turned > 1.0E-3 ? travelled / turned : 1.0E9;
            report.append(String.format("circle: crawl held %d ticks, then %d ticks of which %d at the crawl (%.2f +-%.2f; the lap's speed swung %.3f to %.3f), averaging %.3f blocks/tick (%.1f km/h) over %.1f blocks of arc and %.1f degrees: radius %.2f blocks (real %.2f, allowed %.2f to %.2f)%n",
                    settleTicks, lapTicks, bandTicks, CRAWL, CRAWL_BAND, speedMin, speedMax, speedSum / Math.max(1, bandTicks), speedSum / Math.max(1, bandTicks) * 72.0D, travelled, Math.abs(turnedDegrees), radius, RADIUS, RADIUS * 0.9D, RADIUS * 1.1D));
            // A crawl that was mostly not held proves nothing about the circle at a crawl.
            if (bandTicks < lapTicks / 2) failures.append(String.format("the crawl was not held: only %d of %d ticks within %.2f +-%.2f%n", bandTicks, lapTicks, CRAWL, CRAWL_BAND));
            if (Math.abs(turnedDegrees) < 180.0D) failures.append(String.format("the circle was never driven: only %.1f degrees turned%n", Math.abs(turnedDegrees)));
            if (radius < RADIUS * 0.9D || radius > RADIUS * 1.1D) failures.append(String.format("turning radius %.2f, not 7.75 within 10 %%%n", radius));

            // 2. Flat out north along the road.
            this.respawn(context, server, 0.5D, -58.0D, 10.5D, 180.0F);
            context.getInput().holdKey(options -> options.keyUp);
            double top = 0.0D;
            for (int tick = 0; tick < 260; tick++) {
                context.waitTick();
                top = Math.max(top, server.computeOnServer(s -> {
                    VehicleEntity v = this.lav(s);
                    return Math.hypot(v.getX() - v.xo, v.getZ() - v.zo);
                }));
            }
            context.getInput().releaseKey(options -> options.keyUp);
            report.append(String.format("road: top %.3f blocks/tick (%.1f km/h; real 100)%n", top, top * 72.0D));
            if (top < TOP_SPEED * 0.93D || top > TOP_SPEED * 1.07D) failures.append(String.format("top speed %.3f, not about %.3f (100 km/h)%n", top, TOP_SPEED));

            // 3. Into the river and across.
            this.respawn(context, server, 0.5D, -58.0D, 10.5D, 0.0F);
            context.waitTicks(20);
            context.getInput().holdKey(options -> options.keyUp);
            double enterZ = Double.NaN, lastZ = 0.0D;
            int afloatTicks = 0;
            boolean out = false;
            for (int tick = 0; tick < 1200 && !out; tick++) {
                context.waitTick();
                double[] s = server.computeOnServer(sv -> {
                    VehicleEntity v = this.lav(sv);
                    return new double[]{v.getZ(), v.amphibiousAfloat() ? 1 : 0, v.onGround() ? 1 : 0};
                });
                if (s[1] > 0 && s[0] > 30 && s[0] < 42) {
                    if (Double.isNaN(enterZ)) enterZ = s[0];
                    afloatTicks++;
                    lastZ = s[0];
                    if (afloatTicks == 20) context.takeScreenshot("lav25_swimming");
                }
                out = s[0] > 58 && s[2] > 0;
            }
            context.getInput().releaseKey(options -> options.keyUp);
            double swim = afloatTicks == 0 ? 0.0D : (lastZ - enterZ) / afloatTicks;
            report.append(String.format("river: afloat %d ticks at %.4f blocks/tick (%.1f km/h; real 10.4); out on the far bank %s%n", afloatTicks, swim, swim * 72.0D, out));
            if (afloatTicks < 15) failures.append("it never swam\n");
            if (swim < SWIM_SPEED * 0.9D || swim > SWIM_SPEED * 1.1D) failures.append(String.format("swam at %.4f, not about %.4f%n", swim, SWIM_SPEED));
            if (!out) failures.append("it did not climb out up the far bank\n");

            // 4. The turret's rates: the player in the driver's seat (the turret's fallback seat) looks far off to the side and up.
            this.respawn(context, server, 0.5D, -58.0D, -100.5D, 0.0F);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            context.waitTicks(10);
            context.runOnClient(mc -> {
                mc.player.setYRot(-120.0F);
                mc.player.setXRot(-25.0F);
            });
            double[] last = server.computeOnServer(s -> new double[]{this.lav(s).turretYaw(), this.lav(s).turretPitch()});
            double yawRate = 0.0D, pitchRate = 0.0D;
            for (int tick = 0; tick < 100; tick++) {
                context.waitTick();
                double[] now = server.computeOnServer(s -> new double[]{this.lav(s).turretYaw(), this.lav(s).turretPitch()});
                yawRate = Math.max(yawRate, Math.abs(Mth.wrapDegrees((float) (now[0] - last[0]))));
                pitchRate = Math.max(pitchRate, Math.abs(now[1] - last[1]));
                last = now;
            }
            report.append(String.format("turret: peak traverse %.2f deg/tick (36 deg/s = 1.8), peak elevation %.2f (25 deg/s = 1.25), ended at %.1f / %.1f%n", yawRate, pitchRate, last[0], last[1]));
            if (yawRate < 1.7D || yawRate > 1.9D) failures.append(String.format("traverse %.2f deg/tick, not 1.8%n", yawRate));
            if (pitchRate < 1.18D || pitchRate > 1.32D) failures.append(String.format("elevation %.2f deg/tick, not 1.25%n", pitchRate));
        }
        LOG.info(report.toString());
        if (failures.length() > 0) {
            LOG.error("[lav25] FAILED: {}", failures);
            throw new AssertionError(failures + report.toString());
        }
        LOG.info("[lav25] COMPLETE");
    }

    private void spawn(ClientGameTestContext context, TestServerContext server, double x, double y, double z, float yaw) {
        this.lavId = server.computeOnServer(s -> {
            VehicleEntity lav = ModEntities.LAV25.get().create(s.overworld(), EntitySpawnReason.COMMAND);
            lav.snapTo(x, y, z, yaw, 0.0F);
            lav.addEnergy(lav.maxVehicleEnergy());
            s.overworld().addFreshEntity(lav);
            return lav.getId();
        });
        context.waitTicks(20);
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().get(0);
            player.teleportTo(x, y + 1.0D, z);
            player.startRiding(this.lav(s), true, true);
        });
        context.waitTicks(70);
    }

    private void respawn(ClientGameTestContext context, TestServerContext server, double x, double y, double z, float yaw) {
        server.runOnServer(s -> {
            s.getPlayerList().getPlayers().get(0).stopRiding();
            this.lav(s).discard();
        });
        context.waitTicks(5);
        this.spawn(context, server, x, y, z, yaw);
    }

    private VehicleEntity lav(MinecraftServer server) {
        return (VehicleEntity) server.overworld().getEntity(this.lavId);
    }

    private static double[] pose(net.minecraft.world.entity.Entity e) {
        return new double[]{e.getX(), e.getZ(), e.getYRot()};
    }
}
