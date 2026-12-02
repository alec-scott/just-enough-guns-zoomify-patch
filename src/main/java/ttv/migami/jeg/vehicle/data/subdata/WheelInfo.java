package ttv.migami.jeg.vehicle.data.subdata;

import java.util.List;
import java.util.Map;

/**
 * A wheeled vehicle's road wheels for the shared wheel driver ({@code "wheels"} in the vehicle data, written by the
 * model's refit or generator; guide section 5): bones that roll with the distance driven, and front wheels that steer.
 * Nothing about it is synced: every client rolls the wheels from how far the hull moves and steers them from how fast it
 * turns for its speed, as a real wheelbase does.
 *
 * @param roll      groups of bones and the radius they roll on, model pixels
 * @param steer     bones that turn about their own vertical axis with the steering
 * @param wheelbase from the front axle to the rear, blocks (for a vehicle with {@code steerRatio}: from the first steered axle
 *                  to the line the others turn about)
 * @param steerRatio a steered bone's wheelbase over {@code wheelbase} ("steer_ratio"), for a vehicle whose steered axles turn
 *                  by different angles about one turn centre (the LAV-25's front two axles, Ackermann: tan angle = ratio x
 *                  tan of the first axle's); a bone not listed turns the full angle, so every other vehicle is unchanged
 */
public record WheelInfo(List<TrackInfo.Wheel> roll, List<String> steer, float wheelbase, Map<String, Float> steerRatio) {
    public WheelInfo(List<TrackInfo.Wheel> roll, List<String> steer, float wheelbase) {
        this(roll, steer, wheelbase, Map.of());
    }

    /** The angle (degrees) a steered bone turns for the first axle's {@code angle}. */
    public float angleFor(String bone, float angle) {
        Float ratio = this.steerRatio.get(bone);
        if (ratio == null) {
            return angle;
        }
        double turn = Math.atan(ratio * Math.tan(Math.toRadians(angle)));
        return (float) Math.toDegrees(turn);
    }

    /** The steered wheels' furthest turn, degrees. */
    public static final float MAX_STEER = 35.0F;
}
