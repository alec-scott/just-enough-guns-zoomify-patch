package ttv.migami.jeg.vehicle.collision;

import java.util.List;
import net.minecraft.world.phys.Vec3;

/**
 * The swinging door leaves that people on foot collide with while they stand open: the pickups' cab doors and the
 * LAV-25, LAV-AD and BMP-2 rear doors. Both the renderer and the collision read the same open fraction
 * ({@code VehicleEntity#doorOpen}), so the solid panel sits where the drawn one is.
 *
 * <p>Each leaf is given closed, in the vehicle data's hull frame (+X the vehicle's left, +Z forward, blocks; measured
 * from the door bones of the geo models, as the renderer's hinges are), as a slab hung from its hinge line: it runs
 * {@code along0..along1} from the hinge in {@code closedDir} and {@code out0..out1} across it in {@code outDir}, the way
 * it swings. Opened by an angle it turns about the hinge from {@code closedDir} towards {@code outDir}.
 */
public final class VehicleDoorLeaves {
    private VehicleDoorLeaves() {
    }

    /** Which synced door set opens a leaf: the pickup's left (driver's) or right cab door, or a hull's one set. */
    public static final int LEFT = 1, RIGHT = -1, BOTH = 0;

    public record Leaf(int set, double hingeX, double hingeZ, double closedX, double closedZ, double outX, double outZ,
                       double along0, double along1, double out0, double out1, double y0, double y1, double openDegrees) {
        /** The leaf's corners, opened by {@code open} (0 shut .. 1 fully open), ordered by X, Y and Z bits. */
        public Vec3[] corners(float open) {
            double angle = Math.toRadians(this.openDegrees * open);
            double cos = Math.cos(angle), sin = Math.sin(angle);
            // The leaf's own directions after turning: along it, and across it.
            double ax = this.closedX * cos + this.outX * sin, az = this.closedZ * cos + this.outZ * sin;
            double nx = -this.closedX * sin + this.outX * cos, nz = -this.closedZ * sin + this.outZ * cos;
            Vec3[] out = new Vec3[8];
            for (int i = 0; i < 8; i++) {
                double a = (i & 1) == 0 ? this.along0 : this.along1;
                double y = (i & 2) == 0 ? this.y0 : this.y1;
                double n = (i & 4) == 0 ? this.out0 : this.out1;
                out[i] = new Vec3(this.hingeX + ax * a + nx * n, y, this.hingeZ + az * a + nz * n);
            }
            return out;
        }
    }

    // The LAV-25 and LAV-AD (the same hull cubes): clamshell rear doors hung on their outer edges (lav25.geo.json door
    // bones x 0.6..11.4 px, the outer hinges at x ±10.9, z 45.8 px; the slanted plate z 44..47.6, y 13.2..28.8 px),
    // swinging 100 degrees rearward.
    private static final List<Leaf> LAV = List.of(
            new Leaf(BOTH, 10.9 / 16, -45.8 / 16, -1, 0, 0, -1, 0.0, 10.3 / 16, -0.11, 0.11, 13.2 / 16, 28.8 / 16, 100.0),
            new Leaf(BOTH, -10.9 / 16, -45.8 / 16, 1, 0, 0, -1, 0.0, 10.3 / 16, -0.11, 0.11, 13.2 / 16, 28.8 / 16, 100.0));

    // The BMP-2: the squad's thick rear doors on their outer rear hinges (bmp2.geo.json hinges x ±16.5, z 50.5 px; the
    // doors x 0.72..16.5, z 43.3..47.5, y 9.4..26 px), swinging 100 degrees.
    private static final List<Leaf> BMP2 = List.of(
            new Leaf(BOTH, 16.5 / 16, -50.5 / 16, -1, 0, 0, -1, 0.0, 15.78 / 16, -7.2 / 16, -3.0 / 16, 9.4 / 16, 26.0 / 16, 100.0),
            new Leaf(BOTH, -16.5 / 16, -50.5 / 16, 1, 0, 0, -1, 0.0, 15.78 / 16, -7.2 / 16, -3.0 / 16, 9.4 / 16, 26.0 / 16, 100.0));

    // The pickups: each cab door on its front hinge (design/pickup/rig.json door hinges x ±0.86..0.9, z 1.45; the door
    // x 13.1..14.5 px, z -23.25..-5.03 px, y 7.2..26.4 px), swinging 65 degrees outward.
    private static final List<Leaf> PICKUP = List.of(
            new Leaf(LEFT, 14.4 / 16, 23.25 / 16, 0, -1, 1, 0, 0.0, 18.2 / 16, -1.3 / 16, 0.1 / 16, 7.2 / 16, 26.4 / 16, 65.0),
            new Leaf(RIGHT, -14.4 / 16, 23.25 / 16, 0, -1, -1, 0, 0.0, 18.2 / 16, -1.3 / 16, 0.1 / 16, 7.2 / 16, 26.4 / 16, 65.0));

    /** The door leaves of a vehicle kind (its data id's path), none for most. */
    public static List<Leaf> leaves(String kind) {
        return switch (kind) {
            case "lav25", "lavad" -> LAV;
            case "bmp2" -> BMP2;
            case "pickup", "pickup_hmg", "pickup_rocket", "pickup_tow" -> PICKUP;
            default -> List.of();
        };
    }

    /** Whether this kind's doors open per side of the cab (the pickups) rather than all together. */
    public static boolean perSide(String kind) {
        return kind.startsWith("pickup");
    }
}
