package ttv.migami.jeg.outpost;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The drivable-cell grid {@link OutpostPursuit} plans over, shared by every driver whose hull stands on the same floor
 * of the same yard with the same height. Server thread only.
 *
 * <p>A cell is drivable when its floor is a full block or dirt path, the hull's height above it is free (a carpet or thin snow is
 * allowed, fluids are not) and its chunk is loaded. Unloaded chunks are never loaded; their cells stay closed. The
 * first scan is done whole. After that the grid is rescanned every {@value #REBUILD_TICKS} ticks, {@value #SLICE}
 * columns a tick into a back buffer, and swapped in when complete, so no single tick pays for the whole yard. Dilated
 * copies are cached per clearance radius until the next swap. Entries unused for {@value #EXPIRE_TICKS} ticks are dropped.
 */
final class OutpostTerrainGrid {
    static final int REBUILD_TICKS = 200;
    static final int SLICE = 8;
    private static final int EXPIRE_TICKS = 1200;
    private static final Map<ServerLevel, Map<Key, OutpostTerrainGrid>> SHARED = new WeakHashMap<>();

    private record Key(int x0, int z0, int width, int depth, int floorY, int hullHeight, int yardMinX, int yardMinZ,
                       int yardMaxX, int yardMaxZ) {}

    final int x0, z0, width, depth, floorY, hullHeight;
    private final int yardMinX, yardMinZ, yardMaxX, yardMaxZ;
    private boolean[] open, back;
    private int version, next = -1;
    private long builtAt = Long.MIN_VALUE, steppedAt = Long.MIN_VALUE, usedAt;
    private final Map<Double, boolean[]> dilated = new HashMap<>();
    /** Block columns read since creation, for cost reports. */
    long columnsScanned;

    private OutpostTerrainGrid(Key key) {
        x0 = key.x0;
        z0 = key.z0;
        width = key.width;
        depth = key.depth;
        floorY = key.floorY;
        hullHeight = key.hullHeight;
        yardMinX = key.yardMinX;
        yardMinZ = key.yardMinZ;
        yardMaxX = key.yardMaxX;
        yardMaxZ = key.yardMaxZ;
    }

    static OutpostTerrainGrid shared(ServerLevel level, int x0, int z0, int width, int depth, int floorY, int hullHeight,
                                     long now, int yardMinX, int yardMinZ, int yardMaxX, int yardMaxZ) {
        Map<Key, OutpostTerrainGrid> grids = SHARED.computeIfAbsent(level, l -> new HashMap<>());
        for (Iterator<OutpostTerrainGrid> it = grids.values().iterator(); it.hasNext(); )
            if (now - it.next().usedAt > EXPIRE_TICKS) it.remove();
        OutpostTerrainGrid grid = grids.computeIfAbsent(new Key(x0, z0, width, depth, floorY, hullHeight, yardMinX, yardMinZ, yardMaxX, yardMaxZ), OutpostTerrainGrid::new);
        grid.usedAt = now;
        return grid;
    }

    /** Bring the grid up to date for this tick: a whole scan the first time, later one slice of a rolling rescan. */
    void refresh(ServerLevel level, long now) {
        usedAt = now;
        if (open == null) {
            boolean[] cells = new boolean[width * depth];
            scan(level, cells, 0, width);
            publish(cells, now);
            return;
        }
        if (steppedAt == now) return;
        steppedAt = now;
        if (next < 0) {
            if (now - builtAt < REBUILD_TICKS) return;
            if (back == null) back = new boolean[width * depth];
            next = 0;
        }
        int end = Math.min(width, next + SLICE);
        scan(level, back, next, end);
        next = end;
        if (next >= width) {
            boolean[] done = back;
            back = open;
            publish(done, now);
            next = -1;
        }
    }

    boolean[] open() {
        return open;
    }

    /** Increases each time a new scan is swapped in. */
    int version() {
        return version;
    }

    /** The open cells whose centre keeps {@code r} from every closed cell, cached until the next swap. Do not modify. */
    boolean[] dilated(double r) {
        return dilated.computeIfAbsent(r, radius -> OutpostPursuit.dilate(open, width, depth, radius));
    }

    private void publish(boolean[] cells, long now) {
        open = cells;
        builtAt = now;
        version++;
        dilated.clear();
    }

    static boolean supportsVehicle(ServerLevel level, BlockPos pos) {
        BlockState floor = level.getBlockState(pos);
        return floor.is(Blocks.DIRT_PATH) || floor.isCollisionShapeFullBlock(level, pos);
    }

    private boolean inYard(int x, int z) {
        return x >= yardMinX && x <= yardMaxX && z >= yardMinZ && z <= yardMaxZ;
    }

    /**
     * The floor level a hull would stand at in this column: {@code floorY}, or, when not strict (outside the yard), one
     * block up (a vehicle's step) or down. {@link Integer#MIN_VALUE} when no such level is free, or the chunk is unloaded.
     */
    static int base(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int z, int floorY, int hullHeight, boolean strict) {
        if (!level.hasChunkAt(pos.set(x, floorY, z))) return Integer.MIN_VALUE;
        int[] options = strict ? new int[]{floorY} : new int[]{floorY, floorY + 1, floorY - 1};
        for (int base : options) if (columnFree(level, pos, x, z, base, hullHeight)) return base;
        return Integer.MIN_VALUE;
    }

    private static boolean columnFree(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int z, int base, int hullHeight) {
        pos.set(x, base - 1, z);
        if (!supportsVehicle(level, pos)) return false;
        for (int dy = 0; dy < hullHeight; dy++) {
            pos.setY(base + dy);
            BlockState state = level.getBlockState(pos);
            var shape = state.getCollisionShape(level, pos);
            if (!state.getFluidState().isEmpty() || !(shape.isEmpty() || dy == 0 && shape.max(Direction.Axis.Y) <= 0.2))
                return false;
        }
        return true;
    }

    private void scan(ServerLevel level, boolean[] cells, int fromX, int toX) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int gx = fromX; gx < toX; gx++) {
            for (int gz = 0; gz < depth; gz++) {
                columnsScanned++;
                int x = x0 + gx, z = z0 + gz;
                cells[gx + gz * width] = base(level, pos, x, z, floorY, hullHeight, inYard(x, z)) != Integer.MIN_VALUE;
            }
        }
    }
}
