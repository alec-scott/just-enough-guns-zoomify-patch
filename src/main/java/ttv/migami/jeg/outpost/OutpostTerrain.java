package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import ttv.migami.jeg.outpost.OutpostProfile.Battery;

final class OutpostTerrain {
    record Face(BlockPos origin, Rotation rotation, int relief, boolean shifted) {}

    private final ChunkGenerator generator;
    private final LevelHeightAccessor heights;
    private final RandomState state;
    private final Map<Long, Integer> surface = new HashMap<>();
    private final Map<Long, Integer> floors = new HashMap<>();
    private final int sea;

    OutpostTerrain(ChunkGenerator generator, LevelHeightAccessor heights, RandomState state) {
        this.generator = generator;
        this.heights = heights;
        this.state = state;
        sea = generator.getSeaLevel();
    }

    int samples() {
        return surface.size() + (int) floors.keySet().stream().filter(k -> !surface.containsKey(k)).count();
    }

    private static long columnKey(BlockPos p) {
        return ((long)p.getX() << 32) | (p.getZ() & 0xffffffffL);
    }

    private int height(BlockPos p) {
        long key = columnKey(p);
        return surface.computeIfAbsent(key, k -> generator.getBaseHeight(p.getX(), p.getZ(),
                Heightmap.Types.WORLD_SURFACE_WG, heights, state));
    }

    private int floor(BlockPos p) {
        long key = columnKey(p);
        return floors.computeIfAbsent(key, k -> generator.getBaseHeight(p.getX(), p.getZ(),
                Heightmap.Types.OCEAN_FLOOR_WG, heights, state));
    }

    private Holder<Biome> biome(BlockPos p, int y) {
        return generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(p.getX()), QuartPos.fromBlock(y),
                QuartPos.fromBlock(p.getZ()), state.sampler());
    }

    OutpostProfile survey(BlockPos center, long seed, Optional<Battery> battery) {
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        boolean dry = true;
        var region = OutpostRegion.of(biome(center, height(center)));
        int[] counts = new int[OutpostRegion.values().length];
        for (int x = -40; x <= 40; x += 20) {
            for (int z = -40; z <= 40; z += 20) {
                var p = center.offset(x, 0, z);
                int h = height(p);
                min = Math.min(min, h);
                max = Math.max(max, h);
                dry = dry && h == floor(p);
                counts[OutpostRegion.of(biome(p, h)).ordinal()]++;
            }
        }
        for (var edge : new OutpostRegion[]{OutpostRegion.FOREST, OutpostRegion.JUNGLE, OutpostRegion.BADLANDS}) {
            if (counts[edge.ordinal()] >= 5 && counts[edge.ordinal()] > counts[region.ordinal()]) region = edge;
        }
        return new OutpostProfile(1, seed, region, max - min, dry, battery);
    }

    private static BlockPos at(BlockPos p, Rotation r, int x, int z) {
        return p.offset(new BlockPos(x, 0, z).rotate(r));
    }

    private boolean ocean(BlockPos p) {
        return biome(p, sea).is(BiomeTags.IS_OCEAN) && height(p) == sea && floor(p) <= sea - 3;
    }

    Optional<Battery> battery(BlockPos center, int radius) {
        if (samples() > 2400) return Optional.empty();
        int attempts = 0;
        for (int back = radius + 3; back <= 60; back += 4) {
            for (Rotation r : Rotation.values()) {
                for (int side : new int[]{0, -24, 24, -48, 48}) {
                    var p = at(center, r, side, back);
                    if (!ocean(at(p, r, 0, 56)) || !ocean(at(p, r, -12, 48))
                            || !ocean(at(p, r, 12, 48)) || !ocean(at(p, r, 0, 36))) continue;
                    int h = height(p);
                    if (h < sea + 3 || h > sea + 14 || height(at(p, r, 0, 20)) < sea + 1) continue;
                    if (++attempts > 3) return Optional.empty();
                    int min = h, max = h;
                    boolean fits = true;
                    for (int x = -5; x <= 5 && fits; x++) {
                        for (int z = 0; z <= 20; z++) {
                            var cell = at(p, r, x, z);
                            int y = height(cell);
                            min = Math.min(min, y);
                            max = Math.max(max, y);
                            if (max - min > 3 || y <= sea || floor(cell) != y) {
                                fits = false;
                                break;
                            }
                        }
                    }
                    if (fits && max + 8 <= heights.getMaxY() && clear(p, r, max + 6))
                        return Optional.of(new Battery(at(p, r, -5, 0).atY(max - 4), r));
                }
            }
        }
        return Optional.empty();
    }

    private boolean clear(BlockPos p, Rotation r, int deck) {
        for (int x = -8; x <= 8; x += 2)
            for (int z = 21; z <= 35; z += 2)
                if (height(at(p, r, x, z)) > deck) return false;
        return true;
    }

    static final int MAX_FILL = 6;
    private static final int FIT_COLUMNS = 3 + 4 * 3 + 3 * 2 + 5 * 2;

    private record Slope(BlockPos pivot, Rotation rotation, int drop) {}

    private static final int SHAFT_COLUMNS = 26 * 15 + 23 * 27;
    private static final int FINAL_COLUMNS = SHAFT_COLUMNS + 128 * 13 + 24 * 11 + 96 + 24 + 2 * 22 + 12 * 10;

    Optional<Face> cliff(BlockPos center, int relief) {
        if (relief < 30) return Optional.empty();
        var candidates = new ArrayList<Face>();
        var slopes = new ArrayList<Slope>();
        search:
        for (int dx : new int[]{0, -16, 16, -32, 32}) {
            for (int dz : new int[]{0, -16, 16, -32, 32}) {
                if (dx * dx + dz * dz > 1024) continue;
                var pivot = center.offset(dx, 0, dz);
                int top = height(pivot);
                if (top < sea + 20) continue;
                var b = biome(pivot, top);
                if (!b.is(BiomeTags.HAS_PILLAGER_OUTPOST) || b.is(BiomeTags.IS_RIVER)) continue;
                for (Rotation r : Rotation.values()) {
                    int drop = top - height(at(pivot, r, 0, 20));
                    if (drop < 12) continue;
                    if (samples() + FIT_COLUMNS + FINAL_COLUMNS > 4000) break search;
                    var candidate = fit(at(pivot, r, -48, -36), r, top, dx != 0 || dz != 0);
                    if (candidate != null) candidates.add(candidate);
                    else slopes.add(new Slope(pivot, r, drop));
                }
            }
        }
        // Only refine steep faces when the coarse lattice missed the outside gate grade.
        if (candidates.isEmpty()) {
            slopes.sort(Comparator.comparingInt(Slope::drop).reversed());
            refine:
            for (var slope : slopes) {
                var r = slope.rotation();
                for (int dx : new int[]{-4, 4}) {
                    for (int dz : new int[]{-4, 4}) {
                        var pivot = slope.pivot().offset(dx, 0, dz);
                        if (pivot.distSqr(center) > 1024) continue;
                        if (samples() + 2 + FIT_COLUMNS + FINAL_COLUMNS > 4000) break refine;
                        int top = height(pivot);
                        if (top - height(at(pivot, r, 0, 20)) < 12) continue;
                        var b = biome(pivot, top);
                        if (!b.is(BiomeTags.HAS_PILLAGER_OUTPOST) || b.is(BiomeTags.IS_RIVER)) continue;
                        var candidate = fit(at(pivot, r, -48, -36), r, top, true);
                        if (candidate != null) candidates.add(candidate);
                    }
                }
            }
        }
        if (samples() + FINAL_COLUMNS > 4000) return Optional.empty();
        return candidates.stream().filter(this::clearKnownStrip)
                .min(Comparator.comparingInt(Face::relief)).flatMap(this::verified);
    }

    private boolean clearKnownStrip(Face face) {
        // A neighbouring offset may have sampled an obstruction inside this strip.
        int y = face.origin().getY() + 1;
        for (int x = -16; x <= 111; x++) {
            for (int z = 50; z <= 62; z++) {
                var p = at(face.origin(), face.rotation(), x, z);
                long key = columnKey(p);
                Integer h = surface.get(key);
                if (h == null) continue;
                if (x < 0 || x >= 96) {
                    if (h > y) return false;
                } else if (h > y + 12 || h < y - 1 - MAX_FILL || !h.equals(floors.getOrDefault(key, h))) {
                    return false;
                }
            }
        }
        return true;
    }

    private Face fit(BlockPos origin, Rotation r, int top, boolean shifted) {
        // Outside the cut, the three gates and both approaches constrain the deck grade.
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int x : new int[]{15, 47, 79}) {
            int h = height(at(origin, r, x, 72));
            low = Math.min(low, h);
            high = Math.max(high, h);
        }
        if (high - low > 2 || low <= sea) return null;
        int y = (low + high + 1) / 2;
        for (int x : new int[]{-16, -1, 96, 111}) {
            for (int z : new int[]{50, 56, 62}) {
                y = Math.max(y, height(at(origin, r, x, z)));
                if (y > low + 1) return null;
            }
        }
        if (y < sea + 2 || top < y + 18 || y + 54 > heights.getMaxY()) return null;
        for (int x : new int[]{14, 48, 82}) {
            if (floor(at(origin, r, x, 30)) < y + 13) return null;
            if (floor(at(origin, r, x, 18)) < y + (x == 48 ? 24 : 14)) return null;
        }
        int min = y, max = y;
        for (int x : new int[]{4, 24, 48, 72, 91}) {
            for (int z : new int[]{50, 66}) {
                var p = at(origin, r, x, z);
                int h = height(p);
                if (h < y - 1 - MAX_FILL || h > y + 12 || floor(p) != h) return null;
                min = Math.min(min, h);
                max = Math.max(max, h);
            }
        }
        return new Face(origin.atY(y - 1), r, max - min, shifted);
    }

    private Optional<Face> verified(Face face) {
        var origin = face.origin();
        var r = face.rotation();
        int y = origin.getY() + 1;
        for (int gate : new int[]{12, 44, 76}) {
            for (int x = gate; x < gate + 8; x++) {
                var p = at(origin, r, x, 72);
                if (Math.abs(height(p) - y) > 1 || height(p) != floor(p)) return Optional.empty();
            }
        }
        for (int x = -16; x <= 111; x++) {
            for (int z = 50; z <= 62; z++) {
                var p = at(origin, r, x, z);
                if (x < 0 || x >= 96) {
                    if (height(p) > y) return Optional.empty();
                } else if (!cut(p, 0, 12)) return Optional.empty();
            }
        }
        if (!rectangle(origin, r, 6, 31, 12, 26, 7)
                || !rectangle(origin, r, 65, 87, 4, 30, 7)
                || !rectangle(origin, r, 36, 59, 37, 47, 0)) return Optional.empty();
        for (int x = 0; x < 96; x++) {
            if (!cut(at(origin, r, x, 36), x == 14 || x == 48 || x == 82 ? 10 : 0, 55)) return Optional.empty();
        }
        for (int gun : new int[]{14, 82}) {
            for (int z = 37; z <= 71; z++) {
                if (z >= 50 && z <= 62) continue;
                if (!cut(at(origin, r, gun, z), 0, 22)) return Optional.empty();
            }
        }
        for (int x = 4; x < 96; x += 8) {
            for (int z : new int[]{6, 12, 20, 28, 34, 37, 42, 48, 65, 71}) {
                if (z < 36 && (x < 12 || x > 88 || z == 6 && x < 32)) continue;
                int ceiling = z >= 37 && z <= 47 && (x < 26 || x > 59) ? 22 : 55;
                if (!cut(at(origin, r, x, z), z < 28 ? 12 : 0, ceiling)) return Optional.empty();
            }
        }
        return Optional.of(face);
    }

    private boolean rectangle(BlockPos origin, Rotation r, int minX, int maxX, int minZ, int maxZ, int rock) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!cut(at(origin, r, x, z), rock, 55)) return false;
            }
        }
        return true;
    }

    private boolean cut(BlockPos deck, int rock, int ceiling) {
        int y = deck.getY();
        var column = generator.getBaseColumn(deck.getX(), deck.getZ(), heights, state);
        int top = heights.getMaxY();
        while (top >= heights.getMinY() && column.getBlock(top).isAir()) top--;
        surface.put(columnKey(deck), top + 1);
        if (top > y + ceiling) return false;
        if (rock > 0 && top < y + rock) return false;
        int solid = 0;
        for (int k = top; k >= y; k--) {
            var block = column.getBlock(k);
            if (!block.getFluidState().isEmpty()) return false;
            if (rock > 0 && block.isSolid()) solid++;
        }
        if (solid < rock) return false;
        // Fresh generation may bridge only short dry gaps down to solid bearing.
        for (int k = y - 1; k >= y - MAX_FILL - 1; k--) {
            var block = column.getBlock(k);
            if (!block.isAir()) return block.getFluidState().isEmpty() && block.isSolid();
        }
        return false;
    }
}
