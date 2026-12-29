package ttv.migami.jeg.outpost;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class OutpostVegetation {
    private static final int FALL_START = 3;
    private static final int MIN_FALL_LENGTH = 6;
    private static final int MAX_FALL_LENGTH = 8;
    private static final Map<Block, Block> CROWNS = Map.of(
            Blocks.ACACIA_LOG, Blocks.ACACIA_LEAVES, Blocks.OAK_LOG, Blocks.OAK_LEAVES,
            Blocks.BIRCH_LOG, Blocks.BIRCH_LEAVES, Blocks.SPRUCE_LOG, Blocks.SPRUCE_LEAVES,
            Blocks.JUNGLE_LOG, Blocks.JUNGLE_LEAVES, Blocks.CHERRY_LOG, Blocks.CHERRY_LEAVES,
            Blocks.DARK_OAK_LOG, Blocks.DARK_OAK_LEAVES, Blocks.PALE_OAK_LOG, Blocks.PALE_OAK_LEAVES);
    private static final Set<Block> COVER = Set.of(Blocks.SHORT_GRASS, Blocks.TALL_GRASS, Blocks.FERN,
            Blocks.LARGE_FERN, Blocks.BUSH, Blocks.SHORT_DRY_GRASS, Blocks.TALL_DRY_GRASS, Blocks.DEAD_BUSH,
            Blocks.SNOW, Blocks.LEAF_LITTER, Blocks.WILDFLOWERS, Blocks.PINK_PETALS, Blocks.VINE,
            Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM, Blocks.FIREFLY_BUSH, Blocks.SWEET_BERRY_BUSH);
    private static final Set<Block> SOIL = Set.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT,
            Blocks.ROOTED_DIRT, Blocks.MOSS_BLOCK, Blocks.PALE_MOSS_BLOCK, Blocks.PACKED_MUD, Blocks.MUD,
            Blocks.GRAVEL, Blocks.PODZOL, Blocks.MYCELIUM);

    private final ServerLevel level;
    private final AABB search;
    private final Set<BlockPos> original;
    private final Map<BlockPos, BlockState> reads = new HashMap<>();
    private final Map<BlockPos, Boolean> trees = new HashMap<>();

    OutpostVegetation(ServerLevel level, AABB area, Set<BlockPos> original) {
        this.level = level;
        this.search = area.inflate(10, 36, 10);
        this.original = original;
    }

    boolean canClear(BlockPos pos, BlockState state) {
        if (state.hasBlockEntity() || !state.getFluidState().isEmpty() || original.contains(pos)) return false;
        if (state.getBlock() instanceof LeavesBlock) return naturalLeaf(state);
        if (CROWNS.containsKey(state.getBlock())) {
            return trees.computeIfAbsent(pos.immutable(), p -> tree(p, state));
        }
        return COVER.contains(state.getBlock()) || state.is(BlockTags.FLOWERS) && vanilla(state);
    }

    private static boolean vanilla(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("minecraft");
    }

    private static boolean naturalLeaf(BlockState state) {
        return state.getBlock() instanceof LeavesBlock && vanilla(state) && !state.hasBlockEntity()
                && !state.getValue(LeavesBlock.PERSISTENT) && state.getFluidState().isEmpty();
    }

    private BlockState read(BlockPos pos) {
        if (!search.contains(pos.getCenter()) || level.isOutsideBuildHeight(pos.getY()) || original.contains(pos))
            return Blocks.BARRIER.defaultBlockState();
        return reads.computeIfAbsent(pos.immutable(), p -> {
            var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
            return chunk == null ? Blocks.BARRIER.defaultBlockState() : chunk.getBlockState(p);
        });
    }

    private boolean tree(BlockPos pos, BlockState state) {
        var log = state.getBlock();
        if (read(pos) != state) return false;
        if (log == Blocks.DARK_OAK_LOG && fallenOak(pos, state)) return true;
        if (!vertical(state) && !shortLimb(pos, state)) return false;
        // Vanilla jungle bushes use oak foliage on a single jungle stem.
        if (log == Blocks.JUNGLE_LOG && vertical(state) && SOIL.contains(read(pos.below()).getBlock())
                && crown(pos, Blocks.OAK_LEAVES, 5)) return true;
        if (log == Blocks.ACACIA_LOG && vertical(state) && erodedShrub(pos)) return true;
        // Require the queried log itself to lie between a root and a crown.
        if (!reaches(pos, log, -1)) return false;
        if (reaches(pos, log, 1)) return true;
        return log == Blocks.SPRUCE_LOG && pointedSpruce(pos, state)
                || log == Blocks.BIRCH_LOG && birchTwig(pos, state);
    }

    private boolean fallenOak(BlockPos pos, BlockState state) {
        for (var dir : Direction.Plane.HORIZONTAL) {
            if (vertical(state)) {
                if (fallenFrom(pos, dir)) return true;
            } else if (dir.getAxis() == state.getValue(RotatedPillarBlock.AXIS)) {
                var end = pos;
                for (int i = 1; i < MAX_FALL_LENGTH && read(end.relative(dir)) == state; i++) end = end.relative(dir);
                if (fallenFrom(end.relative(dir, FALL_START), dir.getOpposite())) return true;
            }
        }
        return false;
    }

    // Validate the whole fall from either end. A supported beam or a lone
    // stump must never qualify from the shape of just one segment.
    private boolean fallenFrom(BlockPos stump, Direction dir) {
        var root = read(stump);
        if (!root.is(Blocks.DARK_OAK_LOG) || !vertical(root) || !read(stump.below()).is(Blocks.DIRT)
                || !read(stump.above()).isAir() || !read(stump.relative(dir.getOpposite())).isAir()) return false;
        var side = dir.getClockWise();
        boolean mushroom = false, gravel = false;
        for (int i = 0; i <= FALL_START + MAX_FALL_LENGTH; i++) {
            var p = stump.relative(dir, i);
            var block = read(p);
            if (i >= FALL_START && block.isAir()) return i - FALL_START >= MIN_FALL_LENGTH && mushroom && gravel;
            if (!openSide(p.relative(side)) || !openSide(p.relative(side.getOpposite()))) return false;
            if (i == 0) continue;
            if (i < FALL_START) {
                if (!block.isAir() || !read(p.below()).is(Blocks.GRASS_BLOCK)) return false;
                continue;
            }
            if (!block.is(Blocks.DARK_OAK_LOG) || block.getValue(RotatedPillarBlock.AXIS) != dir.getAxis())
                return false;
            var bed = read(p.below()).getBlock();
            if (bed != Blocks.DIRT && bed != Blocks.GRAVEL && bed != Blocks.COBBLESTONE) return false;
            if (!read(p.below(2)).is(bed) || !read(p.below(3)).is(bed)) return false;
            if (bed == Blocks.GRAVEL) gravel = true;
            var cap = read(p.above());
            if (cap.is(Blocks.BROWN_MUSHROOM)) mushroom = true;
            else if (!cap.isAir()) return false;
        }
        return false;
    }

    private boolean openSide(BlockPos pos) {
        var state = read(pos);
        return state.isAir() || state.is(Blocks.ROSE_BUSH);
    }

    // A pointed spruce can have a bare final log. Keep both whorls and the
    // dirt root on this exact column so a nearby post cannot borrow them.
    private boolean pointedSpruce(BlockPos pos, BlockState trunk) {
        var base = pos;
        while (read(base.below()) == trunk) base = base.below();
        if (!read(base.below()).is(Blocks.DIRT)) return false;
        var tip = pos;
        while (read(tip.above()) == trunk) tip = tip.above();
        int height = tip.getY() - base.getY() + 1;
        if (height < 8 || height > 34 || !spruceLeaf(tip.above()) || besideTallerSpruce(tip)) return false;
        for (var dir : Direction.Plane.HORIZONTAL) {
            if (!spruceLeaf(tip.below().relative(dir)) || !spruceLeaf(tip.below(3).relative(dir))) return false;
        }
        return true;
    }

    private boolean spruceLeaf(BlockPos pos) {
        var leaf = read(pos);
        return leaf.is(Blocks.SPRUCE_LEAVES) && naturalLeaf(leaf) && leaf.getValue(LeavesBlock.DISTANCE) == 1;
    }

    // The lower skirt of a spruce can cap an unrelated post. A giant
    // spruce's other three columns end just one block below its leader.
    private boolean besideTallerSpruce(BlockPos pos) {
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = pos.relative(dir);
            if (read(side).is(Blocks.SPRUCE_LOG) && read(side.above()).is(Blocks.SPRUCE_LOG)
                    && read(side.above(2)).is(Blocks.SPRUCE_LOG)) return true;
        }
        return false;
    }

    private boolean birchTwig(BlockPos pos, BlockState log) {
        if (!read(pos.below()).isAir() || !crown(pos, Blocks.BIRCH_LEAVES, 4)) return false;
        BlockPos trunk = null;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = pos.relative(dir);
            if (read(side).isAir()) continue;
            if (trunk != null || read(side) != log || read(side.above()) != log || read(side.below()) != log)
                return false;
            trunk = side;
        }
        return trunk != null && reaches(trunk, Blocks.BIRCH_LOG, -1) && reaches(trunk, Blocks.BIRCH_LOG, 1);
    }

    private boolean shortLimb(BlockPos pos, BlockState state) {
        if (!state.is(Blocks.CHERRY_LOG) && !state.is(Blocks.OAK_LOG)) return false;
        var axis = state.getValue(RotatedPillarBlock.AXIS);
        int length = 1;
        // A short branch can leave a trunk. A beam joining two uprights can have
        // exactly the same foliage overhead, even when the posts stand on grass.
        if (stackedLimb(pos)) return false;
        int supports = upright(pos.below()) ? 1 : 0;
        for (int sign : new int[]{-1, 1}) {
            for (int i = 1; ; i++) {
                var next = pos.relative(axis, sign * i);
                if (read(next) != state) {
                    if (upright(next) && upright(next.below())) supports++;
                    break;
                }
                if (++length > 4 || stackedLimb(next)) return false;
                if (upright(next.below())) supports++;
            }
        }
        return supports < 2;
    }

    private boolean upright(BlockPos pos) {
        var state = read(pos);
        return CROWNS.containsKey(state.getBlock()) && vertical(state);
    }

    private boolean stackedLimb(BlockPos pos) {
        var below = read(pos.below());
        var above = read(pos.above());
        return CROWNS.containsKey(below.getBlock()) && !vertical(below)
                || CROWNS.containsKey(above.getBlock()) && !vertical(above);
    }

    // Log grain depends on the face clicked when placing a frame. Even vertical
    // logs can span a doorway and descend diagonally to a post on either side.
    private boolean spansOpening(BlockPos pos) {
        if (upright(pos.below())) return false;
        return postAlong(pos, Direction.WEST) && postAlong(pos, Direction.EAST)
                || postAlong(pos, Direction.NORTH) && postAlong(pos, Direction.SOUTH);
    }

    private boolean postAlong(BlockPos pos, Direction direction) {
        for (int i = 1; i <= 4; i++) {
            var next = pos.relative(direction, i);
            if (!CROWNS.containsKey(read(next).getBlock())) break;
            if (upright(next.below())) return true;
        }
        return false;
    }

    private boolean erodedShrub(BlockPos pos) {
        var gap = pos.below();
        if (!read(gap).isAir() || !SOIL.contains(read(gap.below()).getBlock())) return false;
        var top = read(pos.above());
        if (!top.is(Blocks.ACACIA_LEAVES) || !naturalLeaf(top) || top.getValue(LeavesBlock.DISTANCE) != 1)
            return false;
        var tip = read(pos.above(2));
        if (!tip.is(Blocks.ACACIA_LEAVES) || !naturalLeaf(tip)) return false;
        int sides = 0;
        for (var dir : Direction.Plane.HORIZONTAL) {
            if (read(gap.relative(dir)).is(Blocks.GRASS_BLOCK)) sides++;
        }
        if (sides < 3) return false;
        int skirt = 0;
        for (var p : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
            if (p.equals(pos)) continue;
            var state = read(p);
            if (state.is(BlockTags.LOGS) || CROWNS.containsKey(state.getBlock())) return false;
            if (p.getY() == pos.getY() && state.is(Blocks.ACACIA_LEAVES) && naturalLeaf(state)) skirt++;
        }
        return skirt >= 5 && crown(pos, Blocks.ACACIA_LEAVES, 8);
    }

    private static boolean vertical(BlockState state) {
        return state.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Y;
    }

    private boolean reaches(BlockPos start, Block log, int step) {
        var queue = new ArrayDeque<BlockPos>();
        var seen = new HashSet<BlockPos>();
        queue.add(start);
        seen.add(start);
        boolean branches = log == Blocks.CHERRY_LOG || log == Blocks.OAK_LOG;
        while (!queue.isEmpty() && seen.size() <= 192) {
            var pos = queue.remove();
            var state = read(pos);
            // Posts cannot borrow a crown or a root through a rejected beam.
            if (spansOpening(pos)) continue;
            if (!vertical(state) && (!branches || !shortLimb(pos, state))) continue;
            if (step < 0 && vertical(state) && SOIL.contains(read(pos.below()).getBlock())) return true;
            if (step > 0 && crown(pos, CROWNS.get(log), 5)
                    && (log != Blocks.SPRUCE_LOG || !besideTallerSpruce(pos))) return true;
            for (int dy = branches ? 0 : 1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    var next = pos.offset(dx, dy * step, dz);
                    if (seen.contains(next) || Math.abs(next.getY() - start.getY()) > 34
                            || Math.abs(next.getX() - start.getX()) > 8 || Math.abs(next.getZ() - start.getZ()) > 8)
                        continue;
                    var other = read(next);
                    if (!other.is(log)) continue;
                    // A bend can rise diagonally into open space. A post beside a continuous
                    // trunk must not use that trunk as its route to a canopy.
                    if (step > 0 && dy == 1 && (dx != 0 || dz != 0) && read(next.below()).is(log)) continue;
                    if (dy == 0 && !branchStep(state, other, step, dx, dz)) continue;
                    if (dy == 1 && !vertical(step > 0 ? state : other) && (dx != 0 || dz != 0)) continue;
                    seen.add(next);
                    queue.add(next);
                }
            }
        }
        return false;
    }

    // A sideways limb can grow out from a trunk, but cannot borrow that trunk's crown.
    private static boolean branchStep(BlockState from, BlockState to, int step, int dx, int dz) {
        if (Math.abs(dx) + Math.abs(dz) != 1 || vertical(step > 0 ? to : from)) return false;
        var axis = dx == 0 ? Direction.Axis.Z : Direction.Axis.X;
        return (vertical(from) || from.getValue(RotatedPillarBlock.AXIS) == axis)
                && (vertical(to) || to.getValue(RotatedPillarBlock.AXIS) == axis);
    }

    private boolean crown(BlockPos pos, Block leaf, int required) {
        var top = read(pos.above());
        if (!top.is(leaf) || !naturalLeaf(top)) return false;
        for (var p : BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(1, 1, 1))) {
            var state = read(p);
            if (state.is(leaf) && naturalLeaf(state) && --required == 0) return true;
        }
        return false;
    }
}
