package ttv.migami.jeg.outpost;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Vec3i;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Shore fit for the 33x11x16 casemate battery ({@code CoastalBatteryLayout.CASEMATES}). Survey-only: all terrain
 * access goes through {@link Survey}, so worldgen and offline regressions run the same code. Nothing carves or fills.
 *
 * <p>Local frame: origin is the rear corner at foundation level, +Z is offshore, foundation y0..2, deck y3, feet y4.
 * Rear entrances are two wide at x4..5 and x27..28; their external landings at z-1 must have first air at origin
 * y+3..y+4 (first tread y3.5, deck y4; a y+2 floor leaves a 1.5-block lip).
 *
 * <p>Footprint rules, so the contract window can be measured against a graded one:
 * <ul>
 *   <li>STRICT: all 528 columns have first air at originY+1..+3 (contract text).</li>
 *   <li>GRADED: rear rows z0..9 may be buried by natural ground up to originY+7 (embedding, no carving needed:
 *   the rigid piece replaces it); gun rows z10..15 may carry ground up to originY+4, below the ports. Any column
 *   may stand on ground up to {@link #MAX_SUPPORT_DEPTH} below the foundation, and rows z10..15 on shallow water;
 *   each such column is a {@link Support} (a seawall where wet) that integration fills solid. A door over low
 *   ground gets a two-wide stair of up to {@link #STAIR_RISE} steps, also as supports. At most
 *   {@link #MAX_SUPPORTS} columns in all. Rear rows stay dry.</li>
 * </ul>
 * Both rules then require sea-level water within {@link #FRONTAGE} blocks of the gun face and open sea by z40..64 on
 * every mount line, a port fan clear of ground out to that sea, an unburied door, and a dry, two-wide,
 * step-at-most-one walk from a real yard opening (or the yard's outside perimeter) to a door. Finally every gun must be
 * able to engage a boat on at least {@link #MIN_ENGAGE} blocks of its centre line within the AI's range and the port's
 * pitch ({@link #reach}); a bluff too high for that is a raw geometric match only, and the search moves along the shore.
 *
 * <p>Cost: rotations without ocean in a coarse probe are skipped, and the search stops at the nearest fitting side
 * pair. A yard samples about a thousand base-terrain columns on average and at most {@link #FIT_BUDGET} plus the walk
 * ({@link #ROUTE_BUDGET}).
 */
final class CoastalTerrain {
    interface Survey {
        /** First air above base terrain, or the water surface. */
        int height(int x, int z);
        /** First air above the solid floor; equal to {@link #height} on dry land. */
        int floor(int x, int z);
        boolean ocean(int x, int z);
        default int sightHeight(int x, int z) { return floor(x, z); }
        int sea();
        int maxY();
        /** Distinct columns sampled so far (budget accounting). */
        int samples();
    }

    /**
     * Base-terrain survey for worldgen: the same first-air and ocean-floor heights as
     * {@code getBaseHeight(WORLD_SURFACE_WG / OCEAN_FLOOR_WG)}, but once a chunk has had {@link #BATCH_AFTER} columns
     * asked for, the whole chunk is sampled in one structure-free, unblended noise pass (as in the cliff fit's
     * column batches) and each cell stops at the floor. Scattered probes stay per column.
     */
    static final class Sampled implements Survey {
        static final int BATCH_AFTER = 6;
        private final ChunkGenerator generator;
        private final LevelHeightAccessor heights;
        private final RandomState state;
        private final int sea, bottom;
        private final Map<Long, int[]> chunks = new HashMap<>();
        private final Map<Long, Integer> asked = new HashMap<>();
        private final Map<Long, Integer> surface = new HashMap<>(), floors = new HashMap<>();
        private final Map<Long, Integer> ice = new HashMap<>();
        private final Map<Long, Boolean> oceans = new HashMap<>();
        private final Set<Long> touched = new HashSet<>();
        int batches, singles;

        Sampled(ChunkGenerator generator, LevelHeightAccessor heights, RandomState state) {
            this.generator = generator;
            this.heights = heights;
            this.state = state;
            sea = generator.getSeaLevel();
            // Anything deeper than this is "deep water" to every rule here (supports reach four below sea - 2).
            bottom = Math.max(heights.getMinY(), sea - 24);
        }

        public int height(int x, int z) { return column(x, z, true); }
        public int floor(int x, int z) { return column(x, z, false); }

        public boolean ocean(int x, int z) {
            touched.add(key(x, z));
            if (height(x, z) != sea || floor(x, z) > sea - 3) return false;
            return oceans.computeIfAbsent(key(x, z), k -> generator.getBiomeSource().getNoiseBiome(
                    QuartPos.fromBlock(x), QuartPos.fromBlock(sea), QuartPos.fromBlock(z), state.sampler()).is(BiomeTags.IS_OCEAN));
        }

        public int sightHeight(int x, int z) {
            int floor = floor(x, z);
            if (floor >= sea) return floor;
            return Math.max(floor, ice.computeIfAbsent(key(x, z), k -> iceberg(x, z)));
        }

        // SurfaceSystem adds pillars after base terrain. Predict their solid envelope without loading chunks.
        private int iceberg(int x, int z) {
            double pillar = state.getOrCreateNoise(Noises.ICEBERG_PILLAR).getValue(x * 1.28, 0, z * 1.28) * 15;
            if (pillar <= 1.8) return bottom;
            double scale = Math.min(pillar, Math.abs(state.getOrCreateNoise(Noises.ICEBERG_SURFACE).getValue(x, 0, z) * 8.25));
            if (scale <= 1.8) return bottom;
            var biome = generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(sea),
                    QuartPos.fromBlock(z), state.sampler());
            if (!biome.is(Biomes.FROZEN_OCEAN) && !biome.is(Biomes.DEEP_FROZEN_OCEAN)) return bottom;
            double roof = state.getOrCreateNoise(Noises.ICEBERG_PILLAR_ROOF).getValue(x * 1.17, 0, z * 1.17);
            double rise = Math.min(scale * scale * 1.2, Math.ceil(Math.abs(roof) * 60) + 14);
            if (biome.value().shouldMeltFrozenOceanIcebergSlightly(new BlockPos(x, sea, z), sea)) rise -= 2;
            return rise > 2 ? sea + (int) rise : bottom;
        }

        public int sea() { return sea; }
        public int maxY() { return heights.getMaxY(); }
        public int samples() { return touched.size(); }

        private int column(int x, int z, boolean top) {
            long k = key(x, z);
            touched.add(k);
            long chunk = key(x >> 4, z >> 4);
            var batch = chunks.get(chunk);
            if (batch == null && asked.merge(chunk, 1, Integer::sum) >= BATCH_AFTER) batch = batch(x & ~15, z & ~15, chunk);
            if (batch != null) return batch[((z & 15) * 16 + (x & 15)) * 2 + (top ? 0 : 1)];
            var cache = top ? surface : floors;
            // Clamped like the batches, so a column reads the same whichever path served it.
            return cache.computeIfAbsent(k, c -> {
                singles++;
                return Math.max(bottom, generator.getBaseHeight(x, z,
                        top ? Heightmap.Types.WORLD_SURFACE_WG : Heightmap.Types.OCEAN_FLOOR_WG, heights, state));
            });
        }

        private int[] batch(int x, int z, long chunk) {
            if (!(generator instanceof NoiseBasedChunkGenerator noise)) return null;
            var settings = noise.generatorSettings().value();
            var shape = settings.noiseSettings().clampToHeightAccessor(heights);
            if (16 % shape.getCellWidth() != 0 || shape.minY() % shape.getCellHeight() != 0) return null;
            var out = new Batch(state, x, z, shape, settings).sample(x, z, shape, settings.defaultBlock(), bottom);
            chunks.put(chunk, out);
            batches++;
            return out;
        }
    }

    private static final class Batch extends NoiseChunk {
        Batch(RandomState state, int x, int z, NoiseSettings shape, NoiseGeneratorSettings settings) {
            super(16 / shape.getCellWidth(), state, x, z, shape, Beardifier.EMPTY, settings, CliffTerrain.fluids(settings), Blender.empty());
        }

        /** Per column: first air above any non-air (surface) and above motion-blocking ground (floor), clamped at bottom. */
        int[] sample(int x, int z, NoiseSettings shape, BlockState solid, int bottom) {
            int width = cellWidth(), height = cellHeight();
            var out = new int[512];
            Arrays.fill(out, Integer.MIN_VALUE);
            initializeForFirstCellX();
            for (int cx = 0; cx < 16 / width; cx++) {
                advanceCellX(cx);
                for (int cz = 0; cz < 16 / width; cz++) {
                    int open = width * width;
                    for (int cy = shape.height() / height - 1; cy >= 0 && open > 0; cy--) {
                        int base = shape.minY() + cy * height;
                        if (base + height <= bottom) break;
                        selectCellYZ(cy, cz);
                        for (int dy = height - 1; dy >= 0 && base + dy >= bottom; dy--) {
                            int y = base + dy;
                            updateForY(y, (double) dy / height);
                            for (int dx = 0; dx < width; dx++) {
                                int u = cx * width + dx;
                                updateForX(x + u, (double) dx / width);
                                for (int dz = 0; dz < width; dz++) {
                                    int v = cz * width + dz, i = (v * 16 + u) * 2;
                                    if (out[i + 1] != Integer.MIN_VALUE) continue;
                                    updateForZ(z + v, (double) dz / width);
                                    var block = getInterpolatedState();
                                    if (block == null) block = solid;
                                    if (out[i] == Integer.MIN_VALUE && !block.isAir()) out[i] = y + 1;
                                    if (block.blocksMotion()) { out[i + 1] = y + 1; open--; }
                                }
                            }
                        }
                    }
                }
                swapSlices();
            }
            stopInterpolation();
            for (int i = 0; i < 512; i += 2) {
                if (out[i + 1] == Integer.MIN_VALUE) out[i + 1] = bottom;
                if (out[i] == Integer.MIN_VALUE) out[i] = bottom;
            }
            return out;
        }
    }

    enum Rule { STRICT, GRADED }

    static final int MAX_SUPPORT_DEPTH = 4;
    static final int MAX_SUPPORTS = 132;
    static final int SEAWALL_FROM_Z = 10;
    static final int MAX_BURIED_RISE = 7;
    static final int FIT_BUDGET = 2400;
    static final int ROUTE_BUDGET = 3600;
    static final int[] ENTRANCES = {4, 27};

    /**
     * A solid fill under the foundation: world column x,z from {@code bottom} (first air/water above solid ground)
     * up to {@code top} = originY-1 inclusive. Integration must place these as solid blocks (a seawall where wet).
     */
    record Support(int x, int z, int bottom, int top, boolean wet) {}

    record Fit(BlockPos origin, Rotation rotation, int buried, List<Support> support, int routeSteps, Reach reach) {
        // Shore shaping can cut a channel behind the doors after sampling. Reserve fill after scoring the fits.
        Fit withLandings(BoundingBox yard, int sea) {
            var columns = new java.util.ArrayList<>(support);
            int rows = origin.getY() + 2 == sea ? 6 : 2;
            for (int entrance : ENTRANCES) {
                for (int x = entrance; x < entrance + 2; x++) {
                    for (int row = 1; row <= rows; row++) {
                        var pos = world(origin, rotation, x, -row);
                        if (inside(yard, pos.getX(), pos.getZ())) break;
                        int top = origin.getY() + (row == 1 ? 2 : 1);
                        int bottom = top - MAX_SUPPORT_DEPTH + 1;
                        for (var column : support) {
                            if (column.x() == pos.getX() && column.z() == pos.getZ()) {
                                columns.remove(column);
                                bottom = Math.min(bottom, column.bottom());
                                top = Math.max(top, column.top());
                            }
                        }
                        columns.add(new Support(pos.getX(), pos.getZ(), bottom, top, false));
                    }
                }
            }
            return new Fit(origin, rotation, buried, List.copyOf(columns), routeSteps, reach);
        }

        int supports() { return support.size(); }
        boolean usable() { return reach.usable(); }
    }

    record Result(Optional<Fit> fit, int candidates, Map<String, Integer> rejected, int samples) {}

    /**
     * Mirrors the casemate Mk42's AI engagement, which this fit must not change: low-path lay from Mk42Entity's
     * BALLISTICS (15 blocks/tick, 0.06 gravity), its CASEMATE_ELEVATION of 8 degrees, OutpostDefences' MK42_RANGE
     * 160 and MK42_MIN_RANGE 14 (from the gun), and the muzzle at rest (MUZZLE_REST: 2.16 up, 6.94 out).
     */
    static final double SHELL_SPEED = 15.0, SHELL_GRAVITY = 0.06, PORT_PITCH = 8.0, GUN_RANGE = 160.0, GUN_MIN_RANGE = 14.0;
    static final double MUZZLE_UP = 2.1601, MUZZLE_OUT = 6.9446, BOAT_Y = 0.25;
    /** Engageable sea each gun needs on its centre line, blocks. */
    static final int MIN_ENGAGE = 32, REACH_STEP = 4;
    static final int[] MOUNTS = {5, 16, 27};

    /**
     * Over the three mounts: muzzle height above the sea, the farthest first engageable range (-1: a gun with none)
     * and the shortest of the guns' longest continuous engagement bands.
     */
    record Reach(int muzzleAboveSea, int nearest, int engageable) {
        boolean usable() { return engageable >= MIN_ENGAGE; }
    }

    /** Degrees above level for the low path to {@code horizontal} out and {@code rise} up; NaN out of reach. */
    static double elevation(double horizontal, double rise) {
        double v2 = SHELL_SPEED * SHELL_SPEED, g = SHELL_GRAVITY;
        double root = v2 * v2 - g * (g * horizontal * horizontal + 2.0 * rise * v2);
        if (root < 0.0 || horizontal < 1.0E-3) return Double.NaN;
        return Math.toDegrees(Math.atan((v2 - Math.sqrt(root)) / (g * horizontal)));
    }

    /**
     * A boat on sea water along each mount's centre line, every {@link #REACH_STEP} blocks: in the gun's range,
     * outside the yard (+12, as the AI's yard exclusion) and the battery, laid within the port's pitch on the low path,
     * with dry ground below the sight line from the muzzle.
     */
    static Reach reach(Survey s, BlockPos origin, Rotation r, int oy, BoundingBox main, BoundingBox battery) {
        double ty = s.sea() + BOAT_Y, gy = oy + 4, my = gy + MUZZLE_UP;
        int limit = (int) Math.sqrt(GUN_RANGE * GUN_RANGE - (ty - gy) * (ty - gy));
        int nearest = 0, fewest = Integer.MAX_VALUE;
        for (int mx : MOUNTS) {
            double horizon = Double.NEGATIVE_INFINITY;
            int first = -1, span = 0, longest = 0;
            for (int t = (int) Math.floor(MUZZLE_OUT + 0.5); t <= limit; t++) {
                var p = world(origin, r, mx, 10 + t);
                int x = p.getX(), z = p.getZ();
                // Nearby pillars mask the whole approach. Distant ice can be bypassed off the centre line.
                int floor = t <= GUN_RANGE / 2 ? s.sightHeight(x, z) : s.floor(x, z);
                // Use the lowest point on the descending sight ray in each intervening block.
                horizon = Math.max(horizon, (floor - my) / (t + 0.5 - MUZZLE_OUT));
                if (t % REACH_STEP != 0) continue;
                double hm = t - MUZZLE_OUT, lay = elevation(hm, ty - my);
                boolean clear = horizon <= (ty - my) / hm && Math.abs(lay) <= PORT_PITCH
                        && Math.hypot(t, ty - gy) >= GUN_MIN_RANGE
                        && !(x >= main.minX() - 12 && x <= main.maxX() + 12
                        && z >= main.minZ() - 12 && z <= main.maxZ() + 12)
                        && !(x >= battery.minX() && x <= battery.maxX() && z >= battery.minZ() && z <= battery.maxZ())
                        && s.ocean(x, z);
                span = clear ? span + REACH_STEP : 0;
                if (clear && first < 0) first = t;
                longest = Math.max(longest, span);
            }
            nearest = first < 0 || nearest < 0 ? -1 : Math.max(nearest, first);
            fewest = Math.min(fewest, longest);
        }
        return new Reach((int) Math.round(my - s.sea()), nearest, fewest);
    }

    /** Whether guns on foundation {@code oy} could lay on a boat over the last {@link #MIN_ENGAGE} blocks of range. */
    static boolean reachable(int oy, int sea) {
        double drop = oy + 4 + MUZZLE_UP - (sea + BOAT_Y);
        return elevation(GUN_RANGE - MIN_ENGAGE + REACH_STEP - MUZZLE_OUT, -drop) >= -PORT_PITCH;
    }

    private CoastalTerrain() {}

    static BlockPos world(BlockPos origin, Rotation r, int x, int z) {
        return origin.offset(new BlockPos(x, 0, z).rotate(r));
    }

    static BoundingBox bounds(BlockPos origin, Rotation r, Vec3i size) {
        return BoundingBox.fromCorners(origin,
                origin.offset(new BlockPos(size.getX() - 1, size.getY() - 1, size.getZ() - 1).rotate(r)));
    }

    /**
     * Cells just outside the shared v2 yard gate (field frame: opening x18..29 in the z45 wall, template edge z47),
     * so the walk starts at the real opening. The airfield core sits at template (16,0,32) of its 80x80 piece.
     */
    static List<BlockPos> yardExits(BlockPos yardOrigin, Rotation rotation, boolean airfield) {
        int ox = airfield ? 16 : 0, oz = airfield ? 32 : 0;
        return List.of(world(yardOrigin, rotation, ox + 23, oz + 48), world(yardOrigin, rotation, ox + 24, oz + 48));
    }

    /** Landing cells (two wide, z-1) for both rear entrances, in world space. */
    static List<BlockPos> landings(BlockPos origin, Rotation r) {
        var out = new java.util.ArrayList<BlockPos>();
        for (int x : ENTRANCES) for (int dx = 0; dx < 2; dx++) out.add(world(origin, r, x + dx, -1));
        return out;
    }

    /**
     * @param exits dry cells just outside the yard's real opening(s); empty means any walkable cell on the yard's
     *              outside perimeter (only when the caller cannot name its gate).
     */
    static Result fit(Survey s, BlockPos center, BoundingBox main, int radius, List<BlockPos> exits, Vec3i size, Rule rule) {
        return fit(s, center, main, radius, exits, size, rule, true);
    }

    /** @param reach false: geometric fit only, whatever the guns can reach (reporting raw matches; never worldgen) */
    static Result fit(Survey s, BlockPos center, BoundingBox main, int radius, List<BlockPos> exits, Vec3i size, Rule rule,
                      boolean reach) {
        var why = new TreeMap<String, Integer>();
        int start = s.samples();
        int candidates = 0;
        Fit best = null;
        int bestScore = Integer.MAX_VALUE;
        for (Rotation r : Rotation.values()) {
            if (!facesSea(s, center, r)) { why.merge("rotation-inland", 1, Integer::sum); continue; }
            for (int side : SIDES) {
                // Waterline on this ray: the first sea-level water that leads to open sea within 48 blocks (rivers,
                // ponds and lagoons are skipped). Rays offset past the yard may start behind its centre line.
                int first = Math.abs(side) > radius + 19 ? -24 : 8;
                int shore = -1;
                for (int back = first; back <= MAX_REACH && shore < 0; back += 4) {
                    var p = world(center, r, side, back);
                    if (!seaWater(s, p.getX(), p.getZ())) continue;
                    for (int out = back + 8; out <= back + 48; out += 8) {
                        var q = world(center, r, side, out);
                        if (s.ocean(q.getX(), q.getZ())) { shore = back; break; }
                    }
                }
                if (shore < 0) { why.merge("no-shore-on-ray", 1, Integer::sum); continue; }
                while (shore > first) {
                    var p = world(center, r, side, shore - 1);
                    if (!seaWater(s, p.getX(), p.getZ())) break;
                    shore--;
                }
                // Gun face (local z15) one to four blocks short of the water.
                for (int gap : GAPS) {
                    if (s.samples() - start > FIT_BUDGET) {
                        why.merge("probe-budget", 1, Integer::sum);
                        return new Result(Optional.ofNullable(best), candidates, why, s.samples() - start);
                    }
                    int back = shore - 16 - gap;
                    if (back < first) { why.merge("shore-too-close", 1, Integer::sum); break; }
                    var origin = world(center, r, side, back).offset(new BlockPos(-16, 0, 0).rotate(r));
                    if (!deep(s, origin, r, 16)) { why.merge("no-open-sea-ahead", 1, Integer::sum); break; }
                    candidates++;
                    int high = why.getOrDefault("bluff-too-high", 0);
                    var fit = evaluate(s, origin, r, main, exits, size, rule, reach, why);
                    // Spend the remaining survey on other shoreline offsets when the coarse height rules out this bluff.
                    if (why.getOrDefault("bluff-too-high", 0) > high) break;
                    if (fit == null) continue;
                    int score = fit.supports() + fit.buried() / 8 + fit.routeSteps() / 4 + Math.abs(side) / 4
                            + 3 * beach(s, origin, r);
                    if (score < bestScore) { best = fit; bestScore = score; }
                    break;
                }
                // Sides run nearest first: settle for the first fitting side and its mirror, which keeps the yard's
                // probe count near half of an exhaustive search.
                if (best != null && side >= 0) break;
            }
            if (best != null) break;
        }
        return new Result(Optional.ofNullable(best), candidates, why, s.samples() - start);
    }

    /** Coarse ocean probe ahead of this rotation (15 columns); rays are only marched toward the sea. */
    private static boolean facesSea(Survey s, BlockPos center, Rotation r) {
        for (int back = 48; back <= MAX_REACH + 48; back += 24) {
            for (int side = -60; side <= 60; side += 60) {
                var p = world(center, r, side, back);
                if (s.ocean(p.getX(), p.getZ())) return true;
            }
        }
        return false;
    }

    static final int[] SIDES ={0, -12, 12, -24, 24, -36, 36, -48, 48, -60, 60};
    static final int[] GAPS = {1, 2, 4, 6, 9, 13, 18};

    /** Water standing at sea level (any depth): the shoreline, beaches and shallows included. */
    private static boolean seaWater(Survey s, int x, int z) {
        int h = s.height(x, z);
        return h == s.sea() && s.floor(x, z) < h;
    }

    static final int FRONTAGE = 24;

    private static boolean waterAhead(Survey s, BlockPos origin, Rotation r, int x) {
        for (int z = 16; z <= 16 + FRONTAGE; z += 2) {
            var w = world(origin, r, x, z);
            if (seaWater(s, w.getX(), w.getZ())) return true;
        }
        return false;
    }

    /** Open sea (ocean biome, at least three deep) somewhere 40..64 blocks out on this local column. */
    private static boolean deep(Survey s, BlockPos origin, Rotation r, int x) {
        for (int z = 40; z <= VIEW; z += 8) {
            var w = world(origin, r, x, z);
            if (s.ocean(w.getX(), w.getZ())) return true;
        }
        return false;
    }
    static final int MAX_REACH = 88;

    private static Fit evaluate(Survey s, BlockPos origin, Rotation r, BoundingBox main, List<BlockPos> exits,
                                Vec3i size, Rule rule, boolean reach, Map<String, Integer> why) {
        var box = bounds(origin, r, size);
        if (box.minX() <= main.maxX() + 3 && box.maxX() >= main.minX() - 3
                && box.minZ() <= main.maxZ() + 3 && box.maxZ() >= main.minZ() - 3) {
            why.merge("overlap-main", 1, Integer::sum);
            return null;
        }
        // Offshore frontage: each mount line meets sea-level water within FRONTAGE blocks of the gun face and open
        // sea (ocean biome, three deep) within z40..64. A low beach or bluff in between is fine as long as the port
        // fan stays clear (checked per foundation height below).
        for (int x : new int[]{5, 16, 27}) {
            if (!waterAhead(s, origin, r, x)) { why.merge("frontage-not-water", 1, Integer::sum); return null; }
            if (!deep(s, origin, r, x)) { why.merge("frontage-not-open-sea", 1, Integer::sum); return null; }
        }
        for (int x : new int[]{4, 16, 28}) {
            var w = world(origin, r, x, -6);
            if (s.ocean(w.getX(), w.getZ())) { why.merge("sea-behind", 1, Integer::sum); return null; }
        }
        var landing = landings(origin, r);
        int[] lh = landing.stream().mapToInt(p -> s.height(p.getX(), p.getZ())).toArray();
        for (var p : landing) {
            if (s.height(p.getX(), p.getZ()) != s.floor(p.getX(), p.getZ())) { why.merge("wet-landing", 1, Integer::sum); return null; }
        }
        if (Arrays.stream(lh).max().getAsInt() - Arrays.stream(lh).min().getAsInt() > 1 + (rule == Rule.GRADED ? STAIR_RISE : 0)) {
            why.merge("landing-step", 1, Integer::sum);
            return null;
        }
        // Coarse pass (every fourth column) before the full 528: the graded window spans at most eleven blocks.
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int x = 0; x < 33; x += 4) {
            for (int z = 0; z < 16; z += 5) {
                var w = world(origin, r, x, z);
                int f = s.floor(w.getX(), w.getZ());
                if (z < SEAWALL_FROM_Z && f != s.height(w.getX(), w.getZ())) { why.merge("wet-footprint", 1, Integer::sum); return null; }
                lo = Math.min(lo, f);
                hi = Math.max(hi, f);
            }
        }
        if (hi - lo > (rule == Rule.STRICT ? 2 : MAX_SUPPORT_DEPTH + MAX_BURIED_RISE)) {
            why.merge("footprint-" + rule.name().toLowerCase(), 1, Integer::sum);
            return null;
        }
        // No foundation sits more than MAX_BURIED_RISE under the highest ground: if even that one is too high for the
        // ports, skip the full footprint.
        if (reach && !reachable(hi - MAX_BURIED_RISE, s.sea())) { why.merge("bluff-too-high", 1, Integer::sum); return null; }
        int[][] h = new int[33][16], fl = new int[33][16];
        for (int x = 0; x < 33; x++) {
            for (int z = 0; z < 16; z++) {
                var w = world(origin, r, x, z);
                h[x][z] = s.height(w.getX(), w.getZ());
                fl[x][z] = s.floor(w.getX(), w.getZ());
                boolean wet = h[x][z] != fl[x][z];
                if (wet && (rule == Rule.STRICT || z < SEAWALL_FROM_Z)) { why.merge("wet-footprint", 1, Integer::sum); return null; }
            }
        }
        int[] rear = new int[33 * 10];
        for (int x = 0, n = 0; x < 33; x++) for (int z = 0; z < 10; z++) rear[n++] = h[x][z];
        Arrays.sort(rear);
        int median = rear[rear.length / 2];
        // The cheapest foundation height, preferring one whose guns can reach the water (raw: ignoring reach).
        Fit best = null, raw = null;
        int bestCost = Integer.MAX_VALUE, rawCost = Integer.MAX_VALUE;
        String last = "footprint-" + rule.name().toLowerCase();
        boolean blocked = false;
        Set<Long> goals = Set.of(), rawGoals = Set.of();
        for (int oy = median - 5; oy <= median; oy++) {
            if (oy + 4 < s.sea() + 2 || oy + size.getY() > s.maxY()) continue;
            int buried = 0;
            var support = new java.util.ArrayList<Support>();
            boolean ok = true;
            for (int x = 0; x < 33 && ok; x++) {
                for (int z = 0; z < 16 && ok; z++) {
                    boolean wet = h[x][z] != fl[x][z];
                    int v = (wet ? fl[x][z] : h[x][z]) - oy;
                    if (!wet && v >= 1 && v <= 3) continue;
                    if (rule == Rule.STRICT) { ok = false; continue; }
                    if (!wet && (v == 0 || v == 4 && z >= SEAWALL_FROM_Z)) continue;   // y4 ground stays under the ports
                    if (v < 0 && -v <= MAX_SUPPORT_DEPTH) {
                        var w = world(origin, r, x, z);
                        support.add(new Support(w.getX(), w.getZ(), oy + v, oy - 1, wet));
                    } else if (!wet && z < 10 && v > 3 && v <= MAX_BURIED_RISE) buried++;
                    else if (wet && v >= 0) continue;                         // shallow water over ground at/above the base
                    else ok = false;
                }
            }
            if (!ok) continue;
            if (support.size() > MAX_SUPPORTS) { last = "support-over-cap"; continue; }
            var approach = approach(s, origin, r, oy, rule);
            if (approach == null) { if (!blocked) last = "landing-step"; continue; }
            support.addAll(approach.pads());
            if (support.size() > MAX_SUPPORTS) { last = "support-over-cap"; continue; }
            if (!portsClear(s, origin, r, oy)) { last = "port-fan-blocked"; blocked = true; continue; }
            int fill = support.stream().mapToInt(p -> p.top() - p.bottom() + 1).sum();
            int cost = fill + buried / 16;
            var fit = new Fit(new BlockPos(origin.getX(), oy, origin.getZ()), r, buried, List.copyOf(support), 0,
                    reach(s, origin, r, oy, main, box));
            if (reach && fit.usable() && cost < bestCost) { bestCost = cost; best = fit; goals = approach.goals(); }
            if (cost < rawCost) { rawCost = cost; raw = fit; rawGoals = approach.goals(); }
        }
        if (raw == null) { why.merge(last, 1, Integer::sum); return null; }
        if (best == null) {
            if (reach) { why.merge("port-out-of-reach", 1, Integer::sum); return null; }
            best = raw;
            goals = rawGoals;
        }
        var walk = walk(s, main, exits, goals, rule == Rule.GRADED ? FORDED : DRY);
        if (walk.steps() < 0) { why.merge("no-dry-walk", 1, Integer::sum); return null; }
        var all = new java.util.ArrayList<>(best.support());
        all.addAll(walk.ford());
        return new Fit(best.origin(), r, best.buried(), List.copyOf(all), walk.steps(), best.reach());
    }

    static final int STAIR_RISE = 2;

    /** Pads (solid fills, part of the fit's supports) and the natural cells a walk must reach to enter. */
    record Approach(List<Support> pads, Set<Long> goals) {}

    /**
     * Rear entrances for foundation {@code oy}: the landing (z-1) has first air at the tread (oy+3) or one above.
     * GRADED may build a two-wide stair of up to {@link #STAIR_RISE} steps out of the door (z-1, z-2) on low ground;
     * the walk must then reach the natural cells at its foot. Null when a door is buried or no entrance is usable.
     */
    private static Approach approach(Survey s, BlockPos origin, Rotation r, int oy, Rule rule) {
        int tread = oy + 3;
        var pads = new java.util.ArrayList<Support>();
        var goals = new HashSet<Long>();
        for (int ex : ENTRANCES) {
            int lowest = Integer.MAX_VALUE;
            boolean wet = false;
            for (int dx = 0; dx < 2; dx++) {
                var p = world(origin, r, ex + dx, -1);
                int a = s.height(p.getX(), p.getZ());
                if (a > tread + 1) return null;
                wet |= a != s.floor(p.getX(), p.getZ());
                lowest = Math.min(lowest, a);
            }
            if (wet) continue;
            int rise = Math.max(0, tread - lowest);
            if (rise > (rule == Rule.GRADED ? STAIR_RISE : 0)) continue;
            var entrancePads = new java.util.ArrayList<Support>();
            boolean usable = true;
            for (int k = 1; k <= rise && usable; k++) {
                int target = tread - k + 1;
                for (int dx = 0; dx < 2 && usable; dx++) {
                    var p = world(origin, r, ex + dx, -k);
                    int a = s.height(p.getX(), p.getZ());
                    if (a != s.floor(p.getX(), p.getZ()) || a > target + 1 || target - a > MAX_SUPPORT_DEPTH) usable = false;
                    else if (a < target) entrancePads.add(new Support(p.getX(), p.getZ(), a, target - 1, false));
                }
            }
            int bottomStep = tread - rise + 1;
            for (int dx = 0; dx < 2 && usable; dx++) {
                var p = world(origin, r, ex + dx, -1 - rise);
                if (rise > 0 && Math.abs(s.height(p.getX(), p.getZ()) - bottomStep) > 1) usable = false;
            }
            if (!usable) continue;
            pads.addAll(entrancePads);
            for (int dx = 0; dx < 2; dx++) goals.add(key(world(origin, r, ex + dx, rise > 0 ? -1 - rise : -1)));
        }
        return goals.isEmpty() ? null : new Approach(List.copyOf(pads), goals);
    }

    /** Dry rows between the gun face and open water on the centre line: prefer guns at the water's edge. */
    private static int beach(Survey s, BlockPos origin, Rotation r) {
        for (int z = 16; z < 28; z++) {
            var w = world(origin, r, 16, z);
            if (s.height(w.getX(), w.getZ()) != s.floor(w.getX(), w.getZ())) return z - 16;
        }
        return 12;
    }

    /** Ground must stay below the lowest bore (local y5.05) across each port's 10 degree fan, out to open sea. */
    private static boolean portsClear(Survey s, BlockPos origin, Rotation r, int oy) {
        for (int px : new int[]{5, 16, 27}) {
            for (int z = 16; z <= VIEW; z += z < 28 ? 1 : 3) {
                int reach = (int) Math.ceil((z - 10) * 0.18 + 1.3);
                int step = z < 28 ? 1 : reach;
                for (int dx = -reach; dx <= reach; dx += step) {
                    var w = world(origin, r, px + dx, z);
                    if (s.height(w.getX(), w.getZ()) > oy + 5) return false;
                }
                // Once the centre line reaches open sea nothing further out can rise across the port.
                if (z >= 40) {
                    var c = world(origin, r, px, z);
                    if (s.ocean(c.getX(), c.getZ())) break;
                }
            }
        }
        return true;
    }

    static final int VIEW = 96;

    /**
     * Walk rules. {@code ford}: sea-level water at most this deep may be crossed, as a causeway the caller fills
     * (cells come back in {@link Route#ford}). Worldgen uses {@link #FORDED}; {@link #DRY} and the relaxed rules
     * classify why a route failed.
     */
    record Walk(boolean twoWide, int maxUp, int maxDown, boolean swim, int ford) {
        Walk(boolean twoWide, int maxUp, int maxDown, boolean swim) { this(twoWide, maxUp, maxDown, swim, 0); }
    }

    static final Walk DRY = new Walk(true, 1, 1, false);
    static final int FORD_DEPTH = 2, MAX_FORD = 48, FORD_COST = 4;
    static final Walk FORDED = new Walk(true, 1, 1, false, FORD_DEPTH);

    /** A walk: its length in steps (-1 if none) and the shallow cells to fill for a two-wide causeway. */
    record Route(int steps, List<Support> ford) {}

    static int route(Survey s, BoundingBox main, List<BlockPos> exits, Set<Long> goals) {
        return route(s, main, exits, goals, DRY);
    }

    static int route(Survey s, BoundingBox main, List<BlockPos> exits, Set<Long> goals, Walk walk) {
        return walk(s, main, exits, goals, walk).steps();
    }

    /**
     * Cheapest walk (A* toward the goals, never through the yard box) from the exits to any goal column. Fails when
     * deep water, a step over the limits, a one-wide neck, more than {@link #MAX_FORD} causeway cells or the probe
     * budget separates them. Steps are one block up or down at most; fording costs {@link #FORD_COST} per cell so
     * dry ground wins whenever it exists.
     */
    static Route walk(Survey s, BoundingBox main, List<BlockPos> exits, Set<Long> goals, Walk walk) {
        var fail = new Route(-1, List.of());
        var dist = new HashMap<Long, Integer>();
        var steps = new HashMap<Long, Integer>();
        var parent = new HashMap<Long, Long>();
        var open = new java.util.PriorityQueue<int[]>(java.util.Comparator.comparingInt(c -> c[2]));
        int[][] g = goals.stream().map(k -> new int[]{(int) (k >> 32), (int) (long) k}).toArray(int[][]::new);
        int start = s.samples();
        var seeds = new java.util.ArrayList<int[]>();
        if (exits.isEmpty()) {
            for (int x = main.minX() - 1; x <= main.maxX() + 1; x++) {
                seeds.add(new int[]{x, main.minZ() - 1});
                seeds.add(new int[]{x, main.maxZ() + 1});
            }
            for (int z = main.minZ(); z <= main.maxZ(); z++) {
                seeds.add(new int[]{main.minX() - 1, z});
                seeds.add(new int[]{main.maxX() + 1, z});
            }
            // Perimeter seeding: start from the side nearest the goals to keep the probe count small.
            seeds.sort(java.util.Comparator.comparingInt(c -> estimate(c[0], c[1], g)));
            seeds = new java.util.ArrayList<>(seeds.subList(0, Math.min(24, seeds.size())));
        } else {
            for (var e : exits) seeds.add(new int[]{e.getX(), e.getZ()});
        }
        for (var c : seeds) {
            long k = key(c[0], c[1]);
            if (standable(s, c[0], c[1], walk) && dist.putIfAbsent(k, cost(s, c[0], c[1])) == null) {
                steps.put(k, 0);
                open.add(new int[]{c[0], c[1], dist.get(k) + estimate(c[0], c[1], g)});
            }
        }
        while (!open.isEmpty()) {
            var c = open.poll();
            long ck = key(c[0], c[1]);
            int d = dist.get(ck);
            if (c[2] > d + estimate(c[0], c[1], g)) continue;   // stale entry
            if (goals.contains(ck)) {
                var ford = causeway(s, ck, parent, walk);
                return ford == null ? fail : new Route(steps.get(ck), ford);
            }
            if (s.samples() - start > ROUTE_BUDGET) return fail;
            int hc = s.height(c[0], c[1]);
            for (int[] m : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = c[0] + m[0], nz = c[1] + m[1];
                long k = key(nx, nz);
                if (inside(main, nx, nz)) continue;
                int nd = d + cost(s, nx, nz);
                if (dist.getOrDefault(k, Integer.MAX_VALUE) <= nd) continue;
                if (!standable(s, nx, nz, walk)) continue;
                int rise = s.height(nx, nz) - hc;
                boolean intoWater = walk.swim() && wet(s, nx, nz);
                if (rise > walk.maxUp() || (-rise > walk.maxDown() && !intoWater)) continue;
                if (walk.twoWide() && !beside(s, nx, nz, m[1], m[0], walk) && !beside(s, nx, nz, -m[1], -m[0], walk)) continue;
                dist.put(k, nd);
                steps.put(k, steps.get(ck) + 1);
                parent.put(k, ck);
                open.add(new int[]{nx, nz, nd + estimate(nx, nz, g)});
            }
        }
        return fail;
    }

    private static int cost(Survey s, int x, int z) {
        return wet(s, x, z) ? FORD_COST : 1;
    }

    /** Wet cells on the path plus a wet partner beside each (when no dry one is), filled to first air at sea level. */
    private static List<Support> causeway(Survey s, long goal, Map<Long, Long> parent, Walk walk) {
        if (walk.ford() == 0) return List.of();
        var cells = new java.util.LinkedHashSet<Long>();
        Long prev = null;
        for (Long k = goal; k != null; prev = k, k = parent.get(k)) {
            int x = (int) (k >> 32), z = (int) (long) k;
            if (wet(s, x, z)) cells.add(k);
            Long next = parent.get(k);
            Long other = next != null ? next : prev;
            if (other == null) continue;
            int dx = (int) (other >> 32) - x, dz = (int) (long) other - z;
            int[][] sides = {{dz, dx}, {-dz, -dx}};
            boolean dryPartner = false;
            for (int[] p : sides) {
                int px = x + p[0], pz = z + p[1];
                if (standable(s, px, pz, DRY) && Math.abs(s.height(px, pz) - s.height(x, z)) <= 1) dryPartner = true;
            }
            if (!dryPartner) {
                for (int[] p : sides) {
                    int px = x + p[0], pz = z + p[1];
                    if (standable(s, px, pz, walk) && wet(s, px, pz)) { cells.add(key(px, pz)); break; }
                }
            }
        }
        if (cells.size() > MAX_FORD) return null;
        var out = new java.util.ArrayList<Support>();
        for (long k : cells) {
            int x = (int) (k >> 32), z = (int) (long) k;
            out.add(new Support(x, z, s.floor(x, z), s.sea() - 1, true));
        }
        return out;
    }
    private static int estimate(int x, int z, int[][] goals) {
        int best = Integer.MAX_VALUE;
        for (var p : goals) best = Math.min(best, Math.abs(p[0] - x) + Math.abs(p[1] - z));
        return best;
    }

    private static boolean inside(BoundingBox b, int x, int z) {
        return x >= b.minX() && x <= b.maxX() && z >= b.minZ() && z <= b.maxZ();
    }

    private static boolean wet(Survey s, int x, int z) {
        return s.height(x, z) != s.floor(x, z);
    }

    private static boolean standable(Survey s, int x, int z, Walk walk) {
        int h = s.height(x, z);
        if (h < s.sea() || h < -900) return false;
        return walk.swim() || !wet(s, x, z);
    }

    /** Two-wide: the column beside the step (perpendicular to travel) is usable and within one block. */
    private static boolean beside(Survey s, int x, int z, int dx, int dz, Walk walk) {
        return standable(s, x + dx, z + dz, walk) && Math.abs(s.height(x + dx, z + dz) - s.height(x, z)) <= 1;
    }

    static long key(BlockPos p) {
        return key(p.getX(), p.getZ());
    }

    static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }
}
