package ttv.migami.jeg.outpost;

import java.util.HashMap;
import java.util.Map;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.Structure.GenerationContext;

final class CliffTerrain {
    static final int RAMP = 16;
    static final int THRESHOLD = 4;
    static final int STRIP = 16;
    static final int MAX_CUT = 18;

    private CliffTerrain() {}

    static BlockPos at(BlockPos origin, Rotation r, int x, int z) {
        return origin.offset(new BlockPos(x, 0, z).rotate(r));
    }

    static OutpostTerrain.Face fit(BlockPos origin, Rotation r, int sea, int maxY, ToIntFunction<BlockPos> surface) {
        // Solve the deck interval before paying for full columns. The downhill edge limits fill,
        // the uphill edge limits excavation, and the three exits can meet different contours.
        int low = sea + 2, high = maxY - 54;
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (int x : new int[]{0, 15, 31, 47, 63, 79, 95}) {
            for (int z : new int[]{71, 50}) {
                int h = surface.applyAsInt(at(origin, r, x, z));
                if (h <= sea) return null;
                min = Math.min(min, h);
                max = Math.max(max, h);
                low = Math.max(low, max - MAX_CUT);
                high = Math.min(high, min + 4);
                if (low > high) return null;
            }
        }
        for (int x : new int[]{15, 47, 79}) {
            int h = surface.applyAsInt(at(origin, r, x, 72 + THRESHOLD));
            if (h <= sea) return null;
            low = Math.max(low, h - THRESHOLD);
            high = Math.min(high, h + THRESHOLD);
        }
        for (int x : new int[]{8, 24, 34, 48, 62, 72, 87}) {
            for (int z : new int[]{12, 26, 36}) {
                int h = surface.applyAsInt(at(origin, r, x, z));
                low = Math.max(low, h - 55);
                high = Math.min(high, h - rock(x, z));
                if (low > high) return null;
            }
        }
        for (int x : new int[]{-STRIP, -1, 96, 95 + STRIP}) {
            for (int z : new int[]{50, 56, 62})
                low = Math.max(low, surface.applyAsInt(at(origin, r, x, z)) - MAX_CUT);
        }
        if (low > high) return null;
        int feet = Math.clamp(min + 2, low, high);
        return new OutpostTerrain.Face(origin.atY(feet - 1), r, max - min, true, true);
    }

    static int ceiling(int x, int z) {
        if (z >= 48) return MAX_CUT;
        if (z >= 37 && (x < 26 || x > 59)) return 22;
        return 55;
    }

    static int roof(int x, int z) {
        if (x >= 32 && x <= 64 && z >= 5 && z <= 30) return 11;
        if (x == 5 && z >= 11 && z <= 27 || x == 88 && z >= 3 && z <= 28) return 10;
        return 0;
    }

    static int rock(int x, int z) {
        if (z > 36) return 0;
        if (x >= 32 && x <= 64 && z <= 30) return 14;
        if (x == 48 && z == 36) return 16;
        if (z <= 30) return 7;
        return 0;
    }

    // getBaseColumn rebuilds an interpolator for every single block column. Share the
    // same unblended, structure-free noise across each chunk of one finalist only.
    static final class Columns {
        private final GenerationContext context;
        private final int bottom;
        private final Map<Long, NoiseColumn[]> cache = new HashMap<>();

        Columns(GenerationContext context, int deck) {
            this.context = context;
            bottom = deck - RAMP - OutpostTerrain.MAX_FILL - 1;
        }

        NoiseColumn get(BlockPos p) {
            int x = p.getX(), z = p.getZ();
            if (context.chunkGenerator() instanceof NoiseBasedChunkGenerator generator) {
                var settings = generator.generatorSettings().value();
                var shape = settings.noiseSettings().clampToHeightAccessor(context.heightAccessor());
                if (16 % shape.getCellWidth() == 0 && shape.minY() % shape.getCellHeight() == 0) {
                    var columns = cache.computeIfAbsent(ChunkPos.pack(x >> 4, z >> 4), k ->
                            new Batch(context, x & ~15, z & ~15, shape, settings)
                                    .sample(x & ~15, z & ~15, shape, settings.defaultBlock(), bottom));
                    return columns[(z & 15) * 16 + (x & 15)];
                }
            }
            return context.chunkGenerator().getBaseColumn(x, z, context.heightAccessor(), context.randomState());
        }
    }

    static Aquifer.FluidPicker fluids(NoiseGeneratorSettings settings) {
        var lava = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
        var sea = new Aquifer.FluidStatus(settings.seaLevel(), settings.defaultFluid());
        return (x, y, z) -> y < Math.min(-54, settings.seaLevel()) ? lava : sea;
    }

    private static final class Batch extends NoiseChunk {
        Batch(GenerationContext context, int x, int z, NoiseSettings shape, NoiseGeneratorSettings settings) {
            super(16 / shape.getCellWidth(), context.randomState(), x, z, shape,
                    Beardifier.EMPTY, settings, fluids(settings), Blender.empty());
        }

        NoiseColumn[] sample(int x, int z, NoiseSettings shape, BlockState solid, int bottom) {
            int width = cellWidth(), height = cellHeight();
            int top = shape.minY() + shape.height();
            var columns = new NoiseColumn[256];
            for (int i = 0; i < columns.length; i++)
                columns[i] = new NoiseColumn(bottom, new BlockState[top - bottom]);
            initializeForFirstCellX();
            for (int cx = 0; cx < 16 / width; cx++) {
                advanceCellX(cx);
                for (int cz = 0; cz < 16 / width; cz++) {
                    for (int cy = shape.height() / height - 1; cy >= 0; cy--) {
                        int base = shape.minY() + cy * height;
                        if (base + height <= bottom) break;
                        selectCellYZ(cy, cz);
                        for (int dy = height - 1; dy >= 0 && base + dy >= bottom; dy--) {
                            updateForY(base + dy, (double) dy / height);
                            for (int dx = 0; dx < width; dx++) {
                                int u = cx * width + dx;
                                updateForX(x + u, (double) dx / width);
                                for (int dz = 0; dz < width; dz++) {
                                    int v = cz * width + dz;
                                    updateForZ(z + v, (double) dz / width);
                                    var block = getInterpolatedState();
                                    columns[v * 16 + u].setBlock(base + dy, block == null ? solid : block);
                                }
                            }
                        }
                    }
                }
                swapSlices();
            }
            stopInterpolation();
            return columns;
        }
    }
}
