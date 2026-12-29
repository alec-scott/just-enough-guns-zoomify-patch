package ttv.migami.jeg.outpost;

import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;

import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Lets a yard stand over a shallow natural lake. The yard floor and one dirt layer close the
 * water off, and everything deeper is left as it was.
 */
final class OutpostShore {
    private static final Set<Block> WET = Set.of(Blocks.WATER, Blocks.SEAGRASS, Blocks.TALL_SEAGRASS,
            Blocks.KELP, Blocks.KELP_PLANT);
    private static final Set<Block> SEDIMENT = Set.of(Blocks.GRAVEL, Blocks.CLAY, Blocks.SAND);
    private static final Set<Block> TURF = Set.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.STONE);
    private static final Set<Block> GROUND = Set.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT,
            Blocks.STONE, Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE, Blocks.DEEPSLATE, Blocks.TUFF,
            Blocks.GRAVEL, Blocks.CLAY, Blocks.SAND, Blocks.SANDSTONE, Blocks.MAGMA_BLOCK);
    // Furthest generated bank sediment from open water at the two surveyed lakes.
    private static final int BANK = 9;

    interface Generated {
        boolean water(int x, int y, int z);
    }

    private final Function<BlockPos, BlockState> blocks;
    private final Generated generated;
    private final Predicate<BlockPos> adaptedSurface;
    private final BoundingBox area;
    private final int floor;
    private final Set<BlockPos> original;
    private final boolean enabled;
    // An empty string marks a natural body. Anything else is the reason to leave it alone.
    private final Long2ObjectOpenHashMap<String> bodies = new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet gravelLakes = new LongOpenHashSet();
    private final LongOpenHashSet adaptedLakes = new LongOpenHashSet();
    private final Long2ObjectOpenHashMap<Pocket> pockets = new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet incompleteBanks = new LongOpenHashSet();
    private final LongOpenHashSet streamBanks = new LongOpenHashSet();
    private final Long2BooleanOpenHashMap pads = new Long2BooleanOpenHashMap();

    OutpostShore(ServerLevel level, int floor, BoundingBox area, Set<BlockPos> original) {
        this(level, floor, area, original, p -> false);
    }

    OutpostShore(ServerLevel level, int floor, BoundingBox area, Set<BlockPos> original,
                 Predicate<BlockPos> adaptedSurface) {
        this(p -> {
            var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
            return chunk == null ? Blocks.BARRIER.defaultBlockState() : chunk.getBlockState(p);
        }, noise(level), floor, area, original, level.dimension().equals(Level.OVERWORLD)
                && level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator
                && generator.getSeaLevel() - 1 <= floor,
                p -> floor == level.getSeaLevel() - 1 && adaptedSurface.test(p));
    }

    OutpostShore(Function<BlockPos, BlockState> blocks, Generated generated, int floor, BoundingBox area,
                 Set<BlockPos> original, boolean enabled) {
        this(blocks, generated, floor, area, original, enabled, p -> false);
    }

    OutpostShore(Function<BlockPos, BlockState> blocks, Generated generated, int floor, BoundingBox area,
                 Set<BlockPos> original, boolean enabled, Predicate<BlockPos> adaptedSurface) {
        this.adaptedSurface = adaptedSurface;
        this.blocks = blocks;
        this.generated = generated;
        this.floor = floor;
        this.area = area;
        this.original = original;
        this.enabled = enabled;
    }

    // Building a base column is slow and the noise is interpolated over four blocks, so
    // sample one column per 4x4 tile. A dug channel running inland from a lake has no
    // generated water in its own tile or in any tile beside it.
    private static Generated noise(ServerLevel level) {
        var columns = new Long2ObjectOpenHashMap<NoiseColumn>();
        var source = level.getChunkSource();
        return (x, y, z) -> {
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                int tx = (x >> 2) + dx, tz = (z >> 2) + dz;
                var column = columns.computeIfAbsent(BlockPos.asLong(tx, 0, tz), key -> source.getGenerator()
                        .getBaseColumn((tx << 2) + 2, (tz << 2) + 2, level, source.randomState()));
                if (column.getBlock(y).is(Blocks.WATER)) return true;
            }
            return false;
        };
    }

    /** A cell the conversion may overwrite: the floor, the dirt layer sealing the lake, or sand and gravel hanging over it. */
    boolean allows(BlockPos p, BlockState state) {
        if (!enabled || !area.isInside(p) || original.contains(p) || state.hasBlockEntity()) return false;
        int y = p.getY() - floor;
        if (WET.contains(state.getBlock())) {
            // The dirt layer can take the top half of a seagrass. Take its lower half too.
            boolean cut = y == -2 && state.is(Blocks.TALL_SEAGRASS)
                    && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER;
            return (y == 0 || y == -1 || cut) && lake(p);
        }
        if (y < 0) return hanging(p, state);
        return (y == 0 || y == 1) && (sediment(p, state) || y == 0 && turf(p, state));
    }

    /** Solid enough to end the walk below the floor, or lake that the layer above has already sealed. */
    boolean supports(BlockPos p, BlockState state) {
        int y = p.getY() - floor;
        if (!enabled || y >= 0 || !area.isInside(p) || original.contains(p) || state.hasBlockEntity()) return false;
        if (state.is(Blocks.CLAY)) return sediment(p, state);
        if (y == -1 || !WET.contains(state.getBlock()) || allows(p, state)) return false;
        return lake(p);
    }

    /** Open water or clay beside a natural bank, which is not a hole cut into the ground. */
    boolean borders(BlockPos p) {
        var state = read(p);
        return enabled && area.isInside(p) && p.getY() <= floor
                && (WET.contains(state.getBlock()) ? lake(p) : state.is(Blocks.CLAY) && sediment(p, state));
    }

    /** Why the water in this column was refused, for the preview. Empty when it was not. */
    String refusal(BlockPos p) {
        if (!enabled || !area.isInside(p)) return "";
        var state = read(p);
        if (p.getY() < floor && state.getBlock() instanceof FallingBlock && SEDIMENT.contains(state.getBlock())) {
            var base = sedimentBase(p);
            if (!area.isInside(base)) return "sediment extends beyond the survey";
            if (original.contains(base)) return "original structure at " + base.toShortString();
            if (!WET.contains(read(base).getBlock())) return "sediment over " + read(base) + " at " + base.toShortString();
            var reason = waterRefusal(base);
            return reason.isEmpty() ? "" : "water under sediment at " + base.toShortString() + ", " + reason;
        }
        return WET.contains(state.getBlock()) ? waterRefusal(p) : "";
    }

    private String waterRefusal(BlockPos p) {
        var body = body(p);
        if (!body.isEmpty()) return body;
        if (!bedded(p)) return "deep water";
        if (generated.water(p.getX(), p.getY(), p.getZ())) return "";
        return gravelBank(p) || adaptedLake(p) || pairedPocket(p) ? "" : "water not from world generation";
    }

    private record Pocket(int size, LongOpenHashSet rim, LongOpenHashSet bank) {}

    // A single hole, even in natural gravel, is not evidence. Require a separate
    // planted inlet sharing the same stepped deposit. Neither survey follows the other.
    private boolean pairedPocket(BlockPos p) {
        var pocket = pockets.get(p.asLong());
        if (pocket == null) return false;
        for (long key : pocket.rim()) {
            var rim = BlockPos.of(key);
            for (var side : BlockPos.betweenClosed(rim.offset(-1, 0, -1), rim.offset(1, 0, 1))) {
                if (!area.isInside(side) || !source(side)) continue;
                body(side);
                var other = pockets.get(side.asLong());
                if (other != null && other.size() != pocket.size() && other.rim().contains(key)) return true;
            }
        }
        return false;
    }

    private void surveyPocket(LongArrayList cells) {
        var rim = new LongOpenHashSet();
        boolean grass = false;
        for (int i = 0; i < cells.size(); i++) {
            var p = BlockPos.of(cells.getLong(i));
            if (!adaptedSurface.test(p) || !(read(p).is(Blocks.WATER) || read(p).is(Blocks.SEAGRASS))) return;
            for (var q : BlockPos.betweenClosed(p.offset(-1, 0, -1), p.offset(1, 0, 1))) {
                boolean wet = cells.contains(q.asLong());
                boolean turf = read(q).is(Blocks.GRASS_BLOCK);
                if (turf) {
                    if (cells.size() == 1 && p.distManhattan(q) == 1) return;
                    grass = true;
                } else if (!wet) {
                    if (!read(q).is(Blocks.GRAVEL)) return;
                    rim.add(q.asLong());
                }
                if (!pocketColumn(q, wet, turf)) return;
            }
        }
        if (!grass || rim.isEmpty()) return;
        var pocket = new Pocket(cells.size(), rim, new LongOpenHashSet());
        for (int i = 0; i < cells.size(); i++) pockets.put(cells.getLong(i), pocket);
    }

    // Stone drops one layer under the water. Digging out the rim would leave
    // only two gravel layers and no step.
    private boolean pocketColumn(BlockPos p, boolean wet, boolean turf) {
        if (!area.isInside(p.below(6)) || original.contains(p.above()) || original.contains(p)) return false;
        var above = read(p.above());
        if (!above.isAir() && !(turf && above.is(Blocks.SHORT_GRASS))) return false;
        var sediment = turf ? Blocks.DIRT : Blocks.GRAVEL;
        for (int d = 1; d <= 6; d++) {
            var layer = p.below(d);
            if (original.contains(layer) || !read(layer).is(d <= (wet ? 3 : 2) ? sediment : Blocks.STONE))
                return false;
        }
        return true;
    }

    // Follow the same gravel deposit up to four steps from the water, including
    // diagonal contacts. Nearby paving separated by soil cannot borrow this shore.
    private boolean pocketBank(Pocket pocket, BlockPos p) {
        if (p.getY() != floor || !read(p).is(Blocks.GRAVEL)) return false;
        var bank = pocket.bank();
        if (bank.isEmpty()) {
            bank.addAll(pocket.rim());
            var queue = new LongArrayList(bank);
            int next = 0;
            for (int depth = 1; depth < 4; depth++) {
                int end = queue.size();
                while (next < end) {
                    var q = BlockPos.of(queue.getLong(next++));
                    for (var side : BlockPos.betweenClosed(q.offset(-1, 0, -1), q.offset(1, 0, 1))) {
                        if (bank.contains(side.asLong()) || !area.isInside(side) || !read(side).is(Blocks.GRAVEL)
                                || !pocketColumn(side, false, false)) continue;
                        bank.add(side.asLong());
                        queue.add(side.asLong());
                    }
                }
            }
        }
        return bank.contains(p.asLong()) && adaptedSurface.test(p);
    }

    // The adjusted height locates the bank, but cannot by itself distinguish a dug pool.
    private boolean adaptedLake(BlockPos p) {
        int depth = floor - p.getY();
        if (depth < 0 || depth > 2 || !adaptedLakes.contains(p.asLong())) return false;
        var top = p.above(depth);
        var seal = top.below();
        if (original.contains(top) || original.contains(seal) || !adaptedSurface.test(top)) return false;
        var cap = read(top);
        if (cap.is(Blocks.GRAVEL))
            return depth == 2 && read(seal).is(Blocks.GRAVEL) && read(p).is(Blocks.WATER);
        if (cap.is(Blocks.GRASS_BLOCK)) {
            if (!read(seal).is(Blocks.WATER) || !open(top.above(), read(top.above()))) return false;
            int contacts = 0;
            for (var dir : Direction.Plane.HORIZONTAL)
                if (adaptedLakes.contains(seal.below().relative(dir).asLong())) contacts++;
            return contacts >= 2 && (read(seal.below()).is(Blocks.WATER)
                    || read(seal.below()).is(Blocks.DIRT) && read(seal.below(2)).is(Blocks.STONE));
        }
        if (!(cap.is(Blocks.WATER) || cap.is(Blocks.TALL_SEAGRASS)) || !WET.contains(read(seal).getBlock()))
            return false;
        var bed = seal.below();
        while (area.isInside(bed) && WET.contains(read(bed).getBlock())) bed = bed.below();
        var layer = read(bed).getBlock();
        if (!(layer == Blocks.GRAVEL || layer == Blocks.CLAY) || !area.isInside(bed.below(2))) return false;
        for (int i = 0; i < 3; i++)
            if (!read(bed.below(i)).is(layer) || original.contains(bed.below(i))) return false;
        if (generated.water(top.getX(), floor, top.getZ())) return true;
        // Only a broad continuation may cross the survey boundary. read never loads a chunk.
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = seal.relative(dir);
            var turn = dir.getClockWise();
            if (source(side) && source(seal.relative(turn)) && source(side.relative(turn))) return true;
        }
        return false;
    }

    private boolean source(BlockPos p) {
        var state = read(p);
        return WET.contains(state.getBlock()) && state.getFluidState().getType() == Fluids.WATER
                && !original.contains(p);
    }

    // Base columns can predict the lake surface but miss the flooded cavity under its bank.
    private boolean gravelBank(BlockPos p) {
        int depth = floor - p.getY();
        if (depth < 2 || depth > 4 || !gravelLakes.contains(p.asLong()) || !read(p).is(Blocks.WATER)) return false;
        for (var cap = p.above(); cap.getY() <= floor; cap = cap.above())
            if (!read(cap).is(Blocks.GRAVEL) || original.contains(cap)) return false;
        return generated.water(p.getX(), floor, p.getZ());
    }

    private BlockState read(BlockPos p) {
        return blocks.apply(p);
    }

    private boolean lake(BlockPos p) {
        return waterRefusal(p).isEmpty();
    }

    private boolean bedded(BlockPos p) {
        while (area.isInside(p) && WET.contains(read(p).getBlock())) p = p.below();
        return area.isInside(p) && ground(read(p));
    }

    // Sand or gravel resting on water stays put until something nudges it, so none of it
    // may be left under the yard.
    private boolean hanging(BlockPos p, BlockState state) {
        if (!(state.getBlock() instanceof FallingBlock) || !SEDIMENT.contains(state.getBlock())) return false;
        p = sedimentBase(p);
        return area.isInside(p) && WET.contains(read(p).getBlock()) && lake(p);
    }

    private BlockPos sedimentBase(BlockPos p) {
        while (area.isInside(p) && SEDIMENT.contains(read(p).getBlock()) && !original.contains(p)) p = p.below();
        return p;
    }

    private boolean sediment(BlockPos p, BlockState state) {
        var material = state.getBlock();
        if (!SEDIMENT.contains(material)) return false;
        var above = read(p.above());
        if (p.getY() >= floor && !open(p.above(), above)
                && !(p.getY() == floor && above.is(material) && sediment(p.above(), above))) return false;
        int layers = 1;
        for (var q = p.above(); layers < 3 && read(q).is(material); q = q.above()) layers++;
        var base = p.below();
        while (area.isInside(base) && read(base).is(material)) {
            base = base.below();
            layers++;
        }
        var under = read(base);
        if (!area.isInside(base) || original.contains(base)) return false;
        boolean wet = WET.contains(under.getBlock());
        // Paving is one block thick. Generated beds are two or three.
        if (wet ? !lake(base) : layers < 2 || !ground(under)) return false;
        return nearLake(p) && (p.getY() < floor || !pad(p, material));
    }

    private boolean turf(BlockPos p, BlockState state) {
        if (!TURF.contains(state.getBlock()) || !open(p.above(), read(p.above()))) return false;
        var below = read(p.below());
        if (WET.contains(below.getBlock())) return lake(p.below());
        if (!ground(below)) return false;
        for (var dir : Direction.Plane.HORIZONTAL) if (borders(p.relative(dir))) return true;
        return false;
    }

    private boolean open(BlockPos p, BlockState state) {
        return original.contains(p) || !state.blocksMotion() && state.getFluidState().isEmpty() && !state.hasBlockEntity();
    }

    private boolean nearLake(BlockPos p) {
        for (int r = 0; r <= BANK; r++) {
            for (int dx = -r; dx <= r; dx++) {
                int step = Math.abs(dx) == r || r == 0 ? 1 : 2 * r;
                for (int dz = -r; dz <= r; dz += step) for (int y = floor; y >= floor - 1; y--) {
                    var q = new BlockPos(p.getX() + dx, y, p.getZ() + dz);
                    if (!area.isInside(q) || !WET.contains(read(q).getBlock()) || !lake(q)) continue;
                    var pocket = pockets.get(q.asLong());
                    if (pocket == null || generated.water(q.getX(), y, q.getZ())) return true;
                    if (r <= 4 && pocketBank(pocket, p)) return true;
                }
            }
        }
        return false;
    }

    // A rejected bank can otherwise pass the ordinary rock-layer check.
    boolean gravelPaving(BlockPos p, boolean highlandBank) {
        return enabled && p.getY() == floor && area.isInside(p) && !original.contains(p)
                && read(p).is(Blocks.GRAVEL) && open(p.above(), read(p.above())) && pad(p, Blocks.GRAVEL)
                && !incompleteBanks.contains(p.asLong()) && !(highlandBank && streamBanks.contains(p.asLong()));
    }

    // A short seam in the mixed bed can look straight. Require two deep gravel
    // connections to source water and a buried or terracotta-lined edge.
    private boolean streamSeam(BlockPos start, Direction along, int length) {
        int run = length;
        for (int step : new int[]{-1, 1}) {
            var q = start.relative(along, step < 0 ? -1 : length);
            while (read(q).is(Blocks.GRAVEL)) {
                if (++run >= 8) return false;
                q = q.relative(along, step);
            }
        }
        var across = along.getClockWise();
        int lined = 0, wet = 0;
        for (int i = 0; i < length; i++) {
            var q = start.relative(along, i);
            if (!deepGravel(q) || original.contains(q)) return false;
            if (!open(q.above(), read(q.above())) || terracotta(q.relative(across))
                    || terracotta(q.relative(across.getOpposite()))) lined++;
            if (reachesWater(q, across) || reachesWater(q, across.getOpposite())) wet++;
        }
        return lined >= 3 && wet >= 2;
    }

    private boolean deepGravel(BlockPos p) {
        return read(p.below()).is(Blocks.GRAVEL) && read(p.below(2)).is(Blocks.GRAVEL);
    }

    private boolean terracotta(BlockPos p) {
        var b = read(p).getBlock();
        return (b == Blocks.CYAN_TERRACOTTA || b == Blocks.LIGHT_GRAY_TERRACOTTA)
                && read(p.below()).is(b) && read(p.below(2)).is(b);
    }

    private boolean reachesWater(BlockPos p, Direction across) {
        for (int i = 1; i <= 4; i++) {
            var q = p.relative(across, i);
            if (!area.isInside(q) || original.contains(q)) return false;
            var state = read(q);
            if (state.is(Blocks.WATER)) return state.getFluidState().isSource();
            if (!state.is(Blocks.GRAVEL) || !deepGravel(q)) return false;
        }
        return false;
    }

    // A path can run into a bank. Check its parallel edges within the patch
    // even when the combined outline no longer resembles a rectangle.
    private boolean gravelStrip(Long2BooleanOpenHashMap patch, BlockPos start, Direction along, int width, int length) {
        var across = along.getClockWise();
        int sides = 0, ends = 0;
        boolean wet = false;
        for (int i = 0; i < length; i++) {
            var row = start.relative(along, i);
            for (int j = 0; j < width; j++) {
                var cell = row.relative(across, j);
                if (!patch.get(cell.asLong())) return false;
            }
            for (int j = -1; j <= width; j += width + 1) {
                var edge = row.relative(across, j);
                if (!area.isInside(edge)) return false;
                if (patch.get(edge.asLong())) sides++;
                else if (length == 3 && WET.contains(read(edge).getBlock())) wet = true;
            }
        }
        // Eight exposed side blocks in total, allowing scattered joins on longer runs.
        if (length >= 4) return 2 * length - sides >= 8;
        if (width >= 3 && sides == 0) return true;
        for (int i = -1; i <= length; i += length + 1) {
            for (int j = 0; j < width; j++) {
                var edge = start.relative(along, i).relative(across, j);
                if (!area.isInside(edge)) return false;
                var block = read(edge).getBlock();
                if (block == Blocks.GRAVEL) ends++;
                if (WET.contains(block)) wet = true;
            }
        }
        // Small rectangular bars occur on the waterline. Require a dry perimeter
        // and at most one join for a narrow pad, or one full end for a square.
        return !wet && sides + ends <= (width == 2 ? 1 : width);
    }

    private boolean pad(BlockPos p, Block material) {
        long key = p.asLong();
        if (pads.containsKey(key)) return pads.get(key);
        var patch = new LongArrayList();
        var seen = new Long2BooleanOpenHashMap();
        patch.add(key);
        seen.put(key, true);
        boolean gravel = material == Blocks.GRAVEL;
        boolean incomplete = false;
        int x0 = p.getX(), x1 = x0, z0 = p.getZ(), z1 = z0;
        for (int i = 0; i < patch.size(); i++) {
            var q = BlockPos.of(patch.getLong(i));
            x0 = Math.min(x0, q.getX());
            x1 = Math.max(x1, q.getX());
            z0 = Math.min(z0, q.getZ());
            z1 = Math.max(z1, q.getZ());
            for (var dir : Direction.Plane.HORIZONTAL) {
                var side = q.relative(dir);
                if (!area.isInside(side) || seen.containsKey(side.asLong())) continue;
                var state = read(side);
                if (gravel && state.is(Blocks.BARRIER)) incomplete = true;
                if (state.is(material)) {
                    seen.put(side.asLong(), true);
                    patch.add(side.asLong());
                }
            }
        }
        int width = x1 - x0 + 1, length = z1 - z0 + 1;
        boolean laid = Math.min(width, length) >= 3 && width * length - patch.size() <= (gravel ? 1 : 0);
        boolean seam = false;
        for (int i = 0; gravel && !incomplete && !laid && i < patch.size(); i++) {
            var q = BlockPos.of(patch.getLong(i));
            for (var dir : Direction.Plane.HORIZONTAL) {
                if (dir == Direction.WEST || dir == Direction.NORTH) continue;
                if (gravelStrip(seen, q, dir, 2, 4) || gravelStrip(seen, q, dir, 2, 5)
                        || gravelStrip(seen, q, dir, 2, 3) || gravelStrip(seen, q, dir, 3, 3)) {
                    laid = true;
                    break;
                }
                for (int n = 4; n <= 5; n++) {
                    if (!gravelStrip(seen, q, dir, 1, n)) continue;
                    if (streamSeam(q, dir, n)) seam = true;
                    else laid = true;
                }
                if (laid) break;
            }
        }
        for (int i = 0; i < patch.size(); i++) {
            long cell = patch.getLong(i);
            if (incomplete) incompleteBanks.add(cell);
            if (seam && !laid) streamBanks.add(cell);
            pads.put(cell, laid || seam || incomplete);
        }
        return laid || seam || incomplete;
    }

    private String body(BlockPos start) {
        var known = bodies.get(start.asLong());
        if (known != null) return known;
        var cells = new LongArrayList();
        var queue = new LongArrayFIFOQueue();
        String reason = "";
        int top = Integer.MIN_VALUE, count = 0, x0 = 0, x1 = 0, z0 = 0, z1 = 0;
        boolean exposed = false, clipped = false;
        int bedGravel = 0, hangingGravel = 0, plants = 0, bottom = floor;
        queue.enqueue(start.asLong());
        bodies.put(start.asLong(), reason);
        while (!queue.isEmpty()) {
            long key = queue.dequeueLong();
            cells.add(key);
            var p = BlockPos.of(key);
            if (p.getY() <= area.minY()) reason = "deep water";
            if (p.getY() > top) {
                top = p.getY();
                count = 0;
                x0 = x1 = p.getX();
                z0 = z1 = p.getZ();
                exposed = clipped = false;
            }
            if (p.getY() == top) {
                count++;
                x0 = Math.min(x0, p.getX());
                x1 = Math.max(x1, p.getX());
                z0 = Math.min(z0, p.getZ());
                z1 = Math.max(z1, p.getZ());
                if (!exposed) exposed = open(p.above(), read(p.above()));
            }
            var current = read(p);
            bottom = Math.min(bottom, p.getY());
            if (current.is(Blocks.SEAGRASS) || current.is(Blocks.TALL_SEAGRASS)) plants++;
            if (read(p.below()).is(Blocks.GRAVEL)) bedGravel++;
            if (p.getY() == floor - 2 && read(p.above()).is(Blocks.GRAVEL)
                    && read(p.above(2)).is(Blocks.GRAVEL)) hangingGravel++;
            if (current.getFluidState().getType() != Fluids.WATER) reason = "flowing water at " + p.toShortString();
            if (current.is(Blocks.BUBBLE_COLUMN)) {
                var below = read(p.below());
                if (!current.getValue(BlockStateProperties.DRAG)
                        || !(below.is(Blocks.BUBBLE_COLUMN) || below.is(Blocks.MAGMA_BLOCK)))
                    reason = "unnatural bubble column at " + p.toShortString();
            }
            for (var dir : Direction.values()) {
                var q = p.relative(dir);
                var state = read(q);
                if (state.is(Blocks.BUBBLE_COLUMN) && q.getY() >= floor - 1) reason = "bubble column at " + q.toShortString();
                boolean water = WET.contains(state.getBlock()) || state.is(Blocks.BUBBLE_COLUMN);
                if (water && area.isInside(q) && q.getY() <= floor) {
                    if (bodies.containsKey(q.asLong())) continue;
                    bodies.put(q.asLong(), "");
                    queue.enqueue(q.asLong());
                } else if (water && p.getY() == top && q.getY() == top) {
                    clipped = true;
                } else if (q.getY() > floor && !state.getFluidState().isEmpty()) {
                    reason = "water above the floor at " + q.toShortString();
                } else if (!water && !original.contains(q) && !natural(state)) {
                    reason = "water beside " + state.getBlock().getName().getString() + " at " + q.toShortString();
                }
            }
        }
        // A clipped shoreline can look straight. Only judge complete surfaces inside the yard.
        if (reason.isEmpty()) {
            if (top < floor - 1 || !exposed) reason = "no open lake surface";
            else if (!clipped && count > 1 && count == (x1 - x0 + 1) * (z1 - z0 + 1))
                reason = "rectangular pool";
        }
        if (!reason.isEmpty()) for (int i = 0; i < cells.size(); i++) bodies.put(cells.getLong(i), reason);
        if (reason.isEmpty() && !clipped && bottom == floor && bedGravel == count
                && (count == 1 && plants == 0 || count == 3 && plants > 0 && plants < count))
            surveyPocket(cells);
        if (reason.isEmpty() && top == floor && bottom <= floor - 6 && count >= 16
                && count < (x1 - x0 + 1) * (z1 - z0 + 1)
                && plants >= 2 && bedGravel >= 12 && hangingGravel >= 4) {
            gravelLakes.addAll(cells);
            // A clipped arm may have no generated water at its mouth. Require several
            // deep columns of this same body under a generated lake surface.
            var anchors = new LongOpenHashSet();
            for (int i = 0; i < cells.size(); i++) {
                var p = BlockPos.of(cells.getLong(i));
                if (p.getY() > floor - 6 || !generated.water(p.getX(), floor, p.getZ())) continue;
                anchors.add(BlockPos.asLong(p.getX(), floor, p.getZ()));
                if (anchors.size() >= 4) {
                    adaptedLakes.addAll(cells);
                    break;
                }
            }
        }
        return reason;
    }

    private static boolean natural(BlockState state) {
        return state.isAir() || ground(state) || state.is(Blocks.GLOW_LICHEN) || state.is(Blocks.LILY_PAD);
    }

    private static boolean ground(BlockState state) {
        if (GROUND.contains(state.getBlock())) return true;
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return (id.getNamespace().equals("minecraft") || id.getNamespace().equals("create"))
                && id.getPath().endsWith("_ore") && !state.hasBlockEntity() && state.getFluidState().isEmpty()
                && state.isSolidRender();
    }
}
