package ttv.migami.jeg.vehicle.data.subdata;

/**
 * How a wheeled vehicle's tyres hold the road ("handling" in the vehicle data; the user's review of the pickup,
 * 2026-12-03: "if turning hard there should be some drifting ... the car should feel more weighted"). Without it a wheeled
 * hull goes where it points, at any speed.
 * <p>
 * With it, the tyres can only pull the hull's path round so hard: each tick they cancel up to {@code grip} blocks a tick
 * of sideways speed (about 1.4 g at 0.035). Turned harder than that at speed, the tail steps out: the hull yaws on
 * ({@code oversteer} of the yaw the tyres can't follow) while its path lags, and it slides until the tyres catch it,
 * scrubbing speed as it goes. Braking cuts the grip ({@code brakeGrip}), so braking into a turn swings the tail more.
 * <p>
 * Weight along the road: the ground friction that holds the top speed would stop a hull in a few metres once the power
 * is off. {@code brake} and {@code coast} cap the speed lost each tick, braking (or throttle against the travel) and
 * rolling with no throttle, so a truck takes its real distance to stop and runs on when lifted off.
 * The slide shows and sounds client side (VehicleFeel: tyre smoke or dust, a screech or a gravel scrub).
 *
 * @param grip      sideways speed the tyres cancel each tick, blocks a tick (NaN: no tyre model)
 * @param oversteer share of the yaw beyond the grip that still turns the hull (0 tracks the grip, 1 spins out)
 * @param brakeGrip grip while braking, as a share of {@code grip}
 * @param maxSlip   the largest angle between where the hull points and where it goes, degrees
 * @param inertia   overrides the mass-derived inertia (VehicleEntity.inertia): lower feels heavier (NaN: from mass)
 * @param bodyRoll  the most the body leans out of a turn on its springs, degrees (NaN: the default 2.5)
 * @param brake     the most speed the brakes take off, blocks a tick each tick (NaN: the ground friction alone)
 * @param coast     the most speed lost rolling with no throttle, blocks a tick each tick (NaN: the ground friction alone)
 */
public record HandlingInfo(double grip, double oversteer, double brakeGrip, double maxSlip, double inertia, double bodyRoll,
                           double brake, double coast) {
    public static final HandlingInfo NONE = new HandlingInfo(Double.NaN, 0.0D, 1.0D, 0.0D, Double.NaN, Double.NaN,
            Double.NaN, Double.NaN);

    /** Whether the tyres limit the turn (the grip model is on). */
    public boolean tyres() {
        return !Double.isNaN(this.grip) && this.grip > 0.0D;
    }
}
