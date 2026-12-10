package ttv.migami.jeg.vehicle.collision;

import it.unimi.dsi.fastutil.floats.FloatArraySet;
import it.unimi.dsi.fastutil.floats.FloatArrays;
import it.unimi.dsi.fastutil.floats.FloatSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * On-foot collision with vehicles, fitted to their posed parts instead of the whole entity box (the user, 2026-12-10:
 * hitboxes that hug the model, so people walk through the empty space beside a turned hull or under an overhang).
 *
 * <p>Each vehicle's solid parts are oriented boxes in the world ({@link VehicleEntity#onFootCollisionBoxes}), turned
 * with the hull, the turret and the barrel, and with moving parts such as the CH-47's ramp. Vanilla movement only
 * collides with axis-aligned shapes, so where someone moves the boxes are cut into thin upright columns
 * ({@link #CELL} square, each as tall as the box is along the column's centre line). Grid cells are fixed in the world,
 * so the client's prediction and the server's check of the same move see the same columns.
 */
public final class VehicleBodyCollision {
    /** Width of the columns a turned box is cut into (blocks). */
    public static final double CELL = 1.0D / 16.0D;
    private static final double EPS = 1.0E-7D;
    /** Overlap a part must have with someone before it pushes them out (moving turrets, a closing ramp). */
    private static final double PUSH_OVERLAP = 1.0E-3D;

    private VehicleBodyCollision() {
    }

    /** A solid box of a vehicle in the world: centre, unit axes and half extents along them. */
    public record Obb(Vec3 center, Vec3 axisX, Vec3 axisY, Vec3 axisZ, double halfX, double halfY, double halfZ) {
        /** From its eight corners, ordered by X, Y and Z bits (corner 1 is +X from corner 0, 2 is +Y, 4 is +Z). */
        public static Obb fromCorners(Vec3[] c) {
            Vec3 ex = c[1].subtract(c[0]);
            Vec3 ey = c[2].subtract(c[0]);
            Vec3 ez = c[4].subtract(c[0]);
            Vec3 center = c[0].add(c[7]).scale(0.5D);
            return new Obb(center, unit(ex), unit(ey), unit(ez), ex.length() * 0.5D, ey.length() * 0.5D, ez.length() * 0.5D);
        }

        private static Vec3 unit(Vec3 v) {
            double length = v.length();
            return length < 1.0E-9D ? Vec3.ZERO : v.scale(1.0D / length);
        }

        /** The corners, ordered by X, Y and Z bits, as forEachFittedHitbox gives them. */
        public Vec3[] corners() {
            Vec3[] out = new Vec3[8];
            for (int i = 0; i < 8; i++) {
                double sx = (i & 1) == 0 ? -this.halfX : this.halfX;
                double sy = (i & 2) == 0 ? -this.halfY : this.halfY;
                double sz = (i & 4) == 0 ? -this.halfZ : this.halfZ;
                out[i] = this.center.add(this.axisX.scale(sx)).add(this.axisY.scale(sy)).add(this.axisZ.scale(sz));
            }
            return out;
        }

        /** The world-aligned box round it. */
        public AABB bounds() {
            double ex = Math.abs(this.axisX.x) * this.halfX + Math.abs(this.axisY.x) * this.halfY + Math.abs(this.axisZ.x) * this.halfZ;
            double ey = Math.abs(this.axisX.y) * this.halfX + Math.abs(this.axisY.y) * this.halfY + Math.abs(this.axisZ.y) * this.halfZ;
            double ez = Math.abs(this.axisX.z) * this.halfX + Math.abs(this.axisY.z) * this.halfY + Math.abs(this.axisZ.z) * this.halfZ;
            return new AABB(this.center.x - ex, this.center.y - ey, this.center.z - ez, this.center.x + ex, this.center.y + ey, this.center.z + ez);
        }

        /** Whether the point is inside. */
        public boolean contains(Vec3 point) {
            Vec3 d = point.subtract(this.center);
            return Math.abs(d.dot(this.axisX)) <= this.halfX && Math.abs(d.dot(this.axisY)) <= this.halfY
                    && Math.abs(d.dot(this.axisZ)) <= this.halfZ;
        }

        /** The heights where the upright line through (x, z) is inside, as {low, high}, or null. */
        @Nullable
        public double[] verticalSpan(double x, double z) {
            double lo = Double.NEGATIVE_INFINITY;
            double hi = Double.POSITIVE_INFINITY;
            double dx = x - this.center.x;
            double dz = z - this.center.z;
            Vec3[] axes = {this.axisX, this.axisY, this.axisZ};
            double[] half = {this.halfX, this.halfY, this.halfZ};
            for (int i = 0; i < 3; i++) {
                Vec3 a = axes[i];
                // Along the axis at height y (relative to the centre): a.x dx + a.y y + a.z dz.
                double base = a.x * dx + a.z * dz;
                if (Math.abs(a.y) < 1.0E-9D) {
                    if (Math.abs(base) > half[i]) {
                        return null;
                    }
                    continue;
                }
                double t0 = (-half[i] - base) / a.y;
                double t1 = (half[i] - base) / a.y;
                lo = Math.max(lo, Math.min(t0, t1));
                hi = Math.min(hi, Math.max(t0, t1));
                if (lo >= hi) {
                    return null;
                }
            }
            return new double[]{this.center.y + lo, this.center.y + hi};
        }
    }

    // ---- The vehicles in each level (a few dozen at most), so a move near none costs a loop and no entity search.

    private static final Map<Level, Set<VehicleEntity>> VEHICLES = new WeakHashMap<>();

    /** Called from the vehicle's tick: it is in its level and may be collided with. */
    public static void track(VehicleEntity vehicle) {
        synchronized (VEHICLES) {
            VEHICLES.computeIfAbsent(vehicle.level(), level -> Collections.newSetFromMap(new java.util.IdentityHashMap<>())).add(vehicle);
        }
    }

    public static void untrack(VehicleEntity vehicle) {
        synchronized (VEHICLES) {
            Set<VehicleEntity> set = VEHICLES.get(vehicle.level());
            if (set != null) {
                set.remove(vehicle);
            }
        }
    }

    private static List<VehicleEntity> vehiclesNear(Entity mover, AABB region) {
        List<VehicleEntity> out = null;
        synchronized (VEHICLES) {
            Set<VehicleEntity> set = VEHICLES.get(mover.level());
            if (set == null || set.isEmpty()) {
                return List.of();
            }
            for (var it = set.iterator(); it.hasNext(); ) {
                VehicleEntity vehicle = it.next();
                if (vehicle.isRemoved() || vehicle.level() != mover.level()) {
                    it.remove();
                    continue;
                }
                if (vehicle.partBounds().intersects(region) && vehicle.collidesOnFoot(mover)) {
                    if (out == null) {
                        out = new ArrayList<>(2);
                    }
                    out.add(vehicle);
                }
            }
        }
        return out == null ? List.of() : out;
    }

    /**
     * Whether this entity collides with vehicles by their fitted parts: players on foot. Creatures keep the entity box
     * (or, on the vehicles with their own push-out, that push-out), as before.
     */
    public static boolean handles(@Nullable Entity mover) {
        return mover instanceof Player player && !player.noPhysics && !player.isSpectator();
    }

    /**
     * Whether {@code box} is clear of every vehicle's fitted parts for this mover: the vehicle half of vanilla's
     * {@code noCollision} checks a player makes before standing up from a crouch (or swimming) and before stepping off
     * an edge while sneaking.
     */
    public static boolean noCollision(Entity mover, AABB box) {
        if (!handles(mover) || mover.isPassenger()) {
            return true;
        }
        for (VehicleEntity vehicle : vehiclesNear(mover, box)) {
            for (AABB part : columns(vehicle, box)) {
                if (part.intersects(box)) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- Shapes for a move.

    /** The vehicles' solid parts within {@code region}, as thin upright boxes. */
    public static List<VoxelShape> shapes(List<VehicleEntity> vehicles, AABB region) {
        List<VoxelShape> out = new ArrayList<>();
        for (VehicleEntity vehicle : vehicles) {
            for (Obb box : vehicle.onFootCollisionBoxes(1.0F)) {
                appendColumns(box, region, out);
            }
        }
        return out;
    }

    /** One vehicle's parts within {@code region}, as world-aligned boxes. */
    public static List<AABB> columns(VehicleEntity vehicle, AABB region) {
        List<VoxelShape> shapes = new ArrayList<>();
        for (Obb box : vehicle.onFootCollisionBoxes(1.0F)) {
            appendColumns(box, region, shapes);
        }
        List<AABB> out = new ArrayList<>(shapes.size());
        for (VoxelShape shape : shapes) {
            out.add(shape.bounds());
        }
        return out;
    }

    private static void appendColumns(Obb box, AABB region, List<VoxelShape> out) {
        AABB bounds = box.bounds();
        if (!bounds.intersects(region)) {
            return;
        }
        // Axis-aligned in the world (an upright hull at a right angle, or a level deck): the box itself.
        if (isWorldAligned(box)) {
            out.add(Shapes.create(bounds));
            return;
        }
        double minX = Math.max(bounds.minX, region.minX);
        double maxX = Math.min(bounds.maxX, region.maxX);
        double minZ = Math.max(bounds.minZ, region.minZ);
        double maxZ = Math.min(bounds.maxZ, region.maxZ);
        int i0 = (int) Math.floor(minX / CELL);
        int i1 = (int) Math.ceil(maxX / CELL);
        int k0 = (int) Math.floor(minZ / CELL);
        int k1 = (int) Math.ceil(maxZ / CELL);
        for (int i = i0; i < i1; i++) {
            double x0 = i * CELL;
            double cx = x0 + CELL * 0.5D;
            int runStart = Integer.MIN_VALUE;
            double runLo = 0.0D;
            double runHi = 0.0D;
            for (int k = k0; k <= k1; k++) {
                double[] span = k < k1 ? box.verticalSpan(cx, k * CELL + CELL * 0.5D) : null;
                boolean usable = span != null && span[1] > region.minY && span[0] < region.maxY;
                boolean continues = usable && runStart != Integer.MIN_VALUE
                        && Math.abs(span[0] - runLo) < 1.0E-4D && Math.abs(span[1] - runHi) < 1.0E-4D;
                if (continues) {
                    continue;
                }
                if (runStart != Integer.MIN_VALUE) {
                    out.add(Shapes.box(x0, runLo, runStart * CELL, x0 + CELL, runHi, k * CELL));
                    runStart = Integer.MIN_VALUE;
                }
                if (usable) {
                    runStart = k;
                    runLo = span[0];
                    runHi = span[1];
                }
            }
        }
    }

    private static boolean isWorldAligned(Obb box) {
        return aligned(box.axisX()) && aligned(box.axisY()) && aligned(box.axisZ());
    }

    private static boolean aligned(Vec3 axis) {
        double ax = Math.abs(axis.x);
        double ay = Math.abs(axis.y);
        double az = Math.abs(axis.z);
        return Math.max(ax, Math.max(ay, az)) > 1.0D - 1.0E-9D;
    }

    // ---- The move (Entity#collide with the vehicles' parts added to what it collides with).

    /**
     * The entity's movement collided with blocks, other entities and any vehicle's fitted parts it comes near, as vanilla
     * collides it (step-up included), or null when no vehicle is near and vanilla's own collide should run.
     */
    @Nullable
    public static Vec3 collide(Entity entity, Vec3 movement) {
        if (!handles(entity) || entity.isPassenger()) {
            return null;
        }
        AABB aabb = entity.getBoundingBox();
        double reach = Math.max(entity.maxUpStep(), 0.0F) + 0.5D;
        AABB search = aabb.expandTowards(movement).inflate(reach);
        List<VehicleEntity> vehicles = vehiclesNear(entity, search);
        if (vehicles.isEmpty()) {
            return null;
        }
        Level level = entity.level();
        AABB moveArea = aabb.expandTowards(movement);
        List<VoxelShape> entityColliders = new ArrayList<>(level.getEntityCollisions(entity, moveArea));
        entityColliders.addAll(shapes(vehicles, moveArea));
        Vec3 movementStep = movement.lengthSqr() == 0.0D ? movement
                : Entity.collideBoundingBox(entity, movement, aabb, level, entityColliders);
        boolean xCollision = movement.x != movementStep.x;
        boolean yCollision = movement.y != movementStep.y;
        boolean zCollision = movement.z != movementStep.z;
        boolean onGroundAfterCollision = yCollision && movement.y < 0.0D;
        if (entity.maxUpStep() > 0.0F && (onGroundAfterCollision || entity.onGround()) && (xCollision || zCollision)) {
            AABB groundedAABB = onGroundAfterCollision ? aabb.move(0.0D, movementStep.y, 0.0D) : aabb;
            AABB stepUpAABB = groundedAABB.expandTowards(movement.x, entity.maxUpStep(), movement.z);
            if (!onGroundAfterCollision) {
                stepUpAABB = stepUpAABB.expandTowards(0.0D, -1.0E-5F, 0.0D);
            }
            List<VoxelShape> colliders = new ArrayList<>(Entity.collectAllColliders(entity, level, stepUpAABB));
            colliders.addAll(shapes(vehicles, stepUpAABB));
            float stepHeightToSkip = (float) movementStep.y;
            for (float candidate : candidateStepUpHeights(groundedAABB, colliders, entity.maxUpStep(), stepHeightToSkip)) {
                Vec3 stepFromGround = collideWithShapes(new Vec3(movement.x, candidate, movement.z), groundedAABB, colliders);
                if (stepFromGround.horizontalDistanceSqr() > movementStep.horizontalDistanceSqr()) {
                    double distanceToGround = aabb.minY - groundedAABB.minY;
                    return stepFromGround.subtract(0.0D, distanceToGround, 0.0D);
                }
            }
        }
        return movementStep;
    }

    private static float[] candidateStepUpHeights(AABB box, List<VoxelShape> colliders, float maxStepHeight, float skip) {
        FloatSet candidates = new FloatArraySet(4);
        for (VoxelShape collider : colliders) {
            for (double coord : collider.getCoords(Direction.Axis.Y)) {
                float relative = (float) (coord - box.minY);
                if (!(relative < 0.0F) && relative != skip) {
                    if (relative > maxStepHeight) {
                        break;
                    }
                    candidates.add(relative);
                }
            }
        }
        float[] sorted = candidates.toFloatArray();
        FloatArrays.unstableSort(sorted);
        return sorted;
    }

    private static Vec3 collideWithShapes(Vec3 movement, AABB box, List<VoxelShape> shapes) {
        if (shapes.isEmpty()) {
            return movement;
        }
        Vec3 resolved = Vec3.ZERO;
        for (Direction.Axis axis : Direction.axisStepOrder(movement)) {
            double along = movement.get(axis);
            if (along != 0.0D) {
                resolved = resolved.with(axis, Shapes.collide(axis, box.move(resolved), shapes, along));
            }
        }
        return resolved;
    }

    // ---- Parts that move into someone (a turret turning, the ramp closing, the hull settling) push them out.

    /**
     * The smallest move that takes {@code box} clear of the vehicle's parts, or null when it is clear already or no
     * short move frees it. Up is taken when it is a step or less (they end up standing on the part).
     */
    @Nullable
    public static Vec3 pushOut(VehicleEntity vehicle, AABB box, float maxUpStep) {
        AABB inner = box.deflate(PUSH_OVERLAP);
        List<AABB> parts = columns(vehicle, box.inflate(2.0D));
        List<AABB> hit = new ArrayList<>();
        for (AABB part : parts) {
            if (part.intersects(inner)) {
                hit.add(part);
            }
        }
        if (hit.isEmpty()) {
            return null;
        }
        double up = 0.0D;
        double east = 0.0D;
        double west = 0.0D;
        double south = 0.0D;
        double north = 0.0D;
        for (AABB part : hit) {
            up = Math.max(up, part.maxY - box.minY);
            east = Math.max(east, part.maxX - box.minX);
            west = Math.max(west, box.maxX - part.minX);
            south = Math.max(south, part.maxZ - box.minZ);
            north = Math.max(north, box.maxZ - part.minZ);
        }
        Vec3[] candidates = {
                new Vec3(0.0D, up + EPS, 0.0D),
                new Vec3(east + EPS, 0.0D, 0.0D),
                new Vec3(-west - EPS, 0.0D, 0.0D),
                new Vec3(0.0D, 0.0D, south + EPS),
                new Vec3(0.0D, 0.0D, -north - EPS)
        };
        if (up <= maxUpStep + 0.05D && clear(parts, box.move(candidates[0]).deflate(PUSH_OVERLAP))) {
            return candidates[0];
        }
        Vec3 best = null;
        for (int i = 1; i < candidates.length; i++) {
            Vec3 move = candidates[i];
            if (move.length() > 2.0D || !clear(parts, box.move(move).deflate(PUSH_OVERLAP))) {
                continue;
            }
            if (best == null || move.lengthSqr() < best.lengthSqr()) {
                best = move;
            }
        }
        if (best == null && up <= 2.0D && clear(parts, box.move(candidates[0]).deflate(PUSH_OVERLAP))) {
            best = candidates[0];
        }
        return best;
    }

    private static boolean clear(List<AABB> parts, AABB box) {
        for (AABB part : parts) {
            if (part.intersects(box)) {
                return false;
            }
        }
        return true;
    }
}
