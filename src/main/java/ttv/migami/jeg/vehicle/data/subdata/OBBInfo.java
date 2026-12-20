package ttv.migami.jeg.vehicle.data.subdata;

import java.util.List;

public record OBBInfo(List<Box> boxes, List<Breakable> breakableParts) {
    public OBBInfo(List<Box> boxes) {
        this(boxes, List.of());
    }

    /**
     * What a broken part takes away. LIFT/YAW (helicopters) and THRUST/ROLL/PITCH/YAW (jets) as before; SPEED (land and
     * boat drive power), STEER (steering authority), PULL (a dragging wheel or track: drive power and a steady turn
     * toward the part's side, from the sign of its "at" x), TRAVERSE (turret traverse and elevation rates) and FIRE_RATE
     * (longer cooldown between rounds).
     */
    public enum Effect { LIFT, YAW, PITCH, ROLL, THRUST, SPEED, STEER, PULL, TRAVERSE, FIRE_RATE }

    public record Breakable(String id, float durability, Effect effect, float remaining,
                            double x, double y, double z, List<String> bones, List<Integer> weaponSlots) {
        /** Zero-based indices into weapons. Empty means a shared mechanism across all ammunition choices. */
        public boolean coversSlot(int slot) {
            return weaponSlots.isEmpty() || weaponSlots.contains(slot);
        }
    }

    public static final OBBInfo DEFAULT = new OBBInfo(List.of(new Box(Part.BODY, 0.0D, 0.75D, 0.0D, 0.9D, 0.75D, 1.2D)));

    public enum Part {
        BODY,
        TURRET,
        WHEEL_LEFT,
        WHEEL_RIGHT,
        MAIN_ENGINE,
        SUB_ENGINE,
        INTERACTIVE,
        /** A support vehicle's module bays: hits there can knock out fitted modules. */
        MODULE
    }

    /**
     * What a box moves with. Boxes are written at rest (turret yaw 0, barrel level) in hull coordinates; a box that
     * follows the turret turns with its yaw about the turret origin, and one that follows the barrel also elevates
     * about the barrel's pivot (VehicleEntity carries the test point into the box's rest frame).
     */
    public enum Follows {
        HULL,
        TURRET,
        BARREL
    }

    public record Box(Part part, double x, double y, double z, double halfWidth, double halfHeight, double halfDepth, Follows follows, int breakable) {
        public Box(Part part, double x, double y, double z, double halfWidth, double halfHeight, double halfDepth, Follows follows) {
            this(part, x, y, z, halfWidth, halfHeight, halfDepth, follows, -1);
        }

        public Box(Part part, double x, double y, double z, double halfWidth, double halfHeight, double halfDepth) {
            this(part, x, y, z, halfWidth, halfHeight, halfDepth, Follows.HULL);
        }

        public boolean followsHull() {
            return this.follows == Follows.HULL;
        }
    }
}
