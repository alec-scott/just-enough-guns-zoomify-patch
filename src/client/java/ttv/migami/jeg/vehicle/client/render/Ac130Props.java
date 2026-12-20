package ttv.migami.jeg.vehicle.client.render;

import net.minecraft.util.Mth;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The AC-130's four propellers, in one place so the renderer and the mixer cannot drift apart. Index order is
 * left inner, right inner, left outer, right outer. Rates are degrees a client tick.
 */
public final class Ac130Props {
    public static final int COUNT = 4;
    /** Synced spool can undershoot the .08 idle by .004. All four must be engaged by then. */
    public static final float ENGAGED = .075F;
    /** Four blades repeat every 90 degrees. Even at 15 fps stay below 45 degrees per frame. */
    public static final float IDLE_RATE = 8F;
    public static final float FULL_RATE = 30F;
    private static final int BLADES = 4;
    /** Breakable part that drives each propeller (hull +x is the left side). */
    private static final String[] ENGINE_PART = {"engine_2", "engine_3", "engine_1", "engine_4"};
    /** Sideways offset of each engine from the centre line in blocks, left positive. */
    private static final float[] LATERAL = {5.19F, -5.19F, 10.4F, -10.4F};
    private static final float[] AHEAD = {2.2F, 2.2F, 2.6F, 2.6F};

    private static final boolean PARTS = hasPartDamage();

    private static boolean hasPartDamage() {
        try {
            VehicleEntity.class.getMethod("brokenPartMask");
            return true;
        } catch (NoSuchMethodException missing) {
            return false;
        }
    }

    private Ac130Props() {
    }

    /** What one propeller is doing right now. The mixer reads the same numbers the renderer draws. */
    public record Snapshot(float rate, float engagement, float blur, boolean broken, boolean windmilling) {
        /** Whether the propeller is turning fast enough to see. */
        public boolean turning() {
            return rate > .4F;
        }
    }

    public static float start(int index) {
        return index * .018F;
    }

    public static float engagement(float spool, int index) {
        float start = start(index);
        return Math.clamp((spool - start) / Math.min(.05F, ENGAGED - start), 0F, 1F);
    }

    /** Degrees a tick the governed propeller is driven to at this spool and throttle. */
    public static float drive(float spool, float throttle) {
        float power = Math.clamp((spool - .085F) / .915F, 0F, 1F);
        return IDLE_RATE + (FULL_RATE - IDLE_RATE) * (.65F * power + .35F * throttle);
    }

    public static float windmillRate(double speed, double topSpeed) {
        return 6F * Mth.clamp((float) (speed / topSpeed), 0F, 1F);
    }

    /** The target rate. A broken engine only windmills. */
    public static float targetRate(int index, float spool, float throttle, float windmill, boolean broken) {
        return broken ? windmill : Math.max(windmill, drive(spool, throttle) * engagement(spool, index));
    }

    /** The shutter blur the renderer draws. Zero shows the blades one by one. */
    public static float disc(float target, float airspeed) {
        // Cruise can close the lever entirely on entry. Keep a moving blade at flight idle,
        // then blend into the disc at cruise power. A windmilling prop never exceeds 6 degrees/tick.
        float flight = smooth(airspeed, 1.2F, 2.4F);
        return Math.max(smooth(target, IDLE_RATE, 20F), flight * smooth(target, 6F, IDLE_RATE)
                * (.4F + .6F * smooth(target, IDLE_RATE, 15F)));
    }

    /** How often a blade passes a fixed point, in hertz, for a rotation rate in degrees a tick. */
    public static float bladeHz(float degreesPerTick) {
        return degreesPerTick * 20F * BLADES / 360F;
    }

    public static float lateral(int index) {
        return LATERAL[index];
    }

    public static float ahead(int index) {
        return AHEAD[index];
    }

    /** Whether this propeller's own engine part is shot away (or the whole engine is dead). */
    public static boolean broken(VehicleEntity vehicle, int index) {
        if (vehicle.isEngineDamaged()) return true;
        // Older builds of the mod have no breakable parts: only the whole-engine flag applies.
        if (!PARTS) return false;
        int mask = vehicle.brokenPartMask();
        if (mask == 0) return false;
        var parts = vehicle.vehicleData().defaults().obb().breakableParts();
        for (int slot = 0; slot < parts.size() && slot < 16; slot++) {
            if (parts.get(slot).id().equals(ENGINE_PART[index])) return (mask >> slot & 1) != 0;
        }
        return false;
    }

    static float smooth(float value, float low, float high) {
        float t = Math.clamp((value - low) / (high - low), 0F, 1F);
        return t * t * (3F - 2F * t);
    }
}
