package ttv.migami.jeg.vehicle.client.render;

import net.minecraft.util.Mth;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class Ac130Flaps {
    private enum Setting {
        CLEAN(0F), TAKEOFF(.5F), APPROACH(.75F), LANDING(1F);

        final float travel;
        Setting(float travel) { this.travel = travel; }
    }

    private Setting setting = Setting.CLEAN;
    private float previous, current;
    private int airborne;

    void advance(VehicleEntity plane, int elapsed, double rise) {
        boolean reset = elapsed <= 0 || elapsed > 40;
        if (reset) setting = Setting.CLEAN;
        airborne = plane.onGround() ? 0 : reset ? 40 : Math.min(40, airborne + elapsed);
        var velocity = plane.getDeltaMovement();
        // Track motion drops steps over four blocks, including normal high-speed flight.
        double speed = Math.max(Math.abs(plane.clientForwardSpeed()), velocity.horizontalDistance());
        double limit = plane.vehicleData().defaults().engine().jetStallSpeed()
                * plane.vehicleData().aircraft().flapSpeedFactor();
        setting = select(plane, speed, limit, Math.abs(rise) > .01 ? rise : velocity.y);
        previous = reset ? setting.travel : current;
        current = Mth.approach(previous, setting.travel, .025F * Math.max(1, elapsed));
    }

    private Setting select(VehicleEntity plane, double speed, double limit, double rise) {
        if (!plane.vehicleData().aircraft().hasFlaps()
                || speed >= limit * (setting == Setting.CLEAN ? .93 : 1)) return Setting.CLEAN;
        float power = plane.jetThrottle();
        if (plane.onGround()) {
            if (power >= .35F || setting == Setting.TAKEOFF && power >= .2F) return Setting.TAKEOFF;
            if (speed < .12) return Setting.CLEAN;
            if (setting == Setting.TAKEOFF) return setting;
            return speed > .55 || setting == Setting.LANDING ? Setting.LANDING : Setting.CLEAN;
        }
        // A newly tracked parked aircraft may have no ground flag until its first movement packet.
        if (speed < .05 && Math.abs(rise) < .01) return Setting.CLEAN;
        if (setting == Setting.TAKEOFF && airborne <= 12) return setting;
        if (plane.jetGear() < .1F || rise > .035 || power > .8F) return Setting.CLEAN;
        if (setting == Setting.CLEAN && (rise >= -.015 || power > .65F)) return setting;
        return speed < limit * (setting == Setting.LANDING ? .83 : .76)
                ? Setting.LANDING : Setting.APPROACH;
    }

    float travel(float partialTick) {
        return Mth.lerp(Mth.clamp(partialTick, 0F, 1F), previous, current);
    }
}
