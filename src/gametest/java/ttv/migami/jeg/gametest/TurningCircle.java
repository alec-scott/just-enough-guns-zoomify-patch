package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

/**
 * A vehicle's turning circle measured as the guide says ("Measure a turning circle as arc over angle, at a held speed"),
 * the method of {@link Lav25ClientGameTest}: full left lock held, the throttle pulsed to hold {@link #CRAWL} (the keys give
 * full throttle or none, and the steering weakens with speed), {@link #SETTLE_TICKS} ticks to settle, then the server
 * entity's horizontal distance and its unwrapped yaw change summed tick by tick over at least {@link #MIN_DEGREES} of the
 * circle, counting only the ticks whose speed is within {@link #CRAWL_BAND} of the crawl. The radius is the arc over the
 * angle in radians, never the chord between two samples (shorter than the arc) over a yaw difference (which wraps).
 */
final class TurningCircle {
    /** The crawl: 0.15 blocks a tick, 3 m/s (10.8 km/h). */
    static final double CRAWL = 0.15D;
    static final double CRAWL_BAND = 0.03D;
    static final int SETTLE_TICKS = 100;
    static final double MIN_DEGREES = 200.0D;
    private static final int MAX_LAP_TICKS = 1500;

    private TurningCircle() {
    }

    /**
     * Drives the vehicle with entity id {@code id} (the player at its wheel) round a full-lock left circle at the crawl.
     * Leaves the left and forward keys released.
     */
    static Result measure(ClientGameTestContext context, TestServerContext server, int id) {
        context.getInput().holdKey(options -> options.keyLeft);
        double[] prev = server.computeOnServer(s -> pose(s.overworld().getEntity(id)));
        boolean throttle = false;
        double travelled = 0.0D, turnedDegrees = 0.0D, speedMin = 9.0D, speedMax = 0.0D;
        int ticks = 0, lapTicks = 0, bandTicks = 0;
        while (ticks < SETTLE_TICKS || Math.abs(turnedDegrees) < MIN_DEGREES && lapTicks < MAX_LAP_TICKS) {
            context.waitTick();
            double[] now = server.computeOnServer(s -> pose(s.overworld().getEntity(id)));
            double step = Math.hypot(now[0] - prev[0], now[1] - prev[1]);
            if (ticks >= SETTLE_TICKS) {
                lapTicks++;
                speedMin = Math.min(speedMin, step);
                speedMax = Math.max(speedMax, step);
                if (Math.abs(step - CRAWL) <= CRAWL_BAND) {
                    bandTicks++;
                    travelled += step;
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
        context.getInput().releaseKey(options -> options.keyLeft);
        context.getInput().releaseKey(options -> options.keyUp);
        double degrees = Math.abs(turnedDegrees);
        double radius = degrees > 0.05D ? travelled / (degrees * Mth.DEG_TO_RAD) : 1.0E9;
        return new Result(radius, travelled, degrees, lapTicks, bandTicks, speedMin, speedMax);
    }

    private static double[] pose(Entity e) {
        return new double[]{e.getX(), e.getZ(), e.getYRot()};
    }

    record Result(double radius, double arc, double degrees, int lapTicks, int bandTicks, double speedMin, double speedMax) {
        double averageSpeed() {
            return bandTicks == 0 ? 0.0D : arc / bandTicks;
        }

        /** Why this measurement proves nothing about the circle at a crawl, or null if it does. */
        String invalid() {
            if (bandTicks < lapTicks / 2) {
                return String.format("the crawl was not held: only %d of %d ticks within %.2f +-%.2f", bandTicks, lapTicks, CRAWL, CRAWL_BAND);
            }
            if (degrees < 180.0D) {
                return String.format("the circle was never driven: only %.1f degrees turned", degrees);
            }
            return null;
        }

        String describe() {
            return String.format("%d ticks after settling, %d at the crawl (%.2f +-%.2f; speed swung %.3f to %.3f), averaging %.3f blocks/tick (%.1f km/h) over %.1f blocks of arc and %.1f degrees: radius %.2f blocks",
                    lapTicks, bandTicks, CRAWL, CRAWL_BAND, speedMin, speedMax, averageSpeed(), averageSpeed() * 72.0D, arc, degrees, radius);
        }
    }
}
