package ttv.migami.jeg.outpost;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;

final class OutpostDensitySampler {
    private static final int MAX_CELLS = 64;

    private final NoiseBasedChunkGenerator generator;
    private final RandomState state;
    private final NoiseGeneratorSettings densitySettings;
    private final Long2ObjectLinkedOpenHashMap<Cell> cells = new Long2ObjectLinkedOpenHashMap<>(MAX_CELLS);

    OutpostDensitySampler(NoiseBasedChunkGenerator generator, RandomState state) {
        this.generator = generator;
        this.state = state;
        var original = generator.generatorSettings().value();
        var noise = original.noiseSettings();
        if (noise.minY() != -64 || noise.height() != 384 || noise.getCellWidth() != 4
                || (noise.getCellHeight() != 4 && noise.getCellHeight() != 8)) {
            densitySettings = null;
            return;
        }
        // Aquifers and ore veins choose blocks after raw density interpolation.
        densitySettings = new NoiseGeneratorSettings(noise, original.defaultBlock(), original.defaultFluid(),
                original.noiseRouter(), original.surfaceRule(), original.spawnTarget(), original.seaLevel(),
                original.disableMobGeneration(), false, false, original.useLegacyRandomSource());
    }

    double sample(DensityFunction.FunctionContext point) {
        if (densitySettings == null) return generator.getInterpolatedNoiseValue(state, point);
        var noise = densitySettings.noiseSettings();
        int y = point.blockY();
        if (y < noise.minY() || y >= noise.minY() + noise.height()) return Double.NaN;

        int x = point.blockX();
        int z = point.blockZ();
        int width = noise.getCellWidth();
        int firstX = x - Math.floorMod(x, width);
        int firstZ = z - Math.floorMod(z, width);
        long key = ((long) firstX << 32) | (firstZ & 0xffffffffL);
        Cell cell = cells.getAndMoveToFirst(key);
        if (cell == null) {
            if (cells.size() == MAX_CELLS) cells.removeLast();
            cell = new Cell(state, firstX, firstZ, densitySettings);
            cells.putAndMoveToFirst(key, cell);
        }
        return cell.sample(x, y, z, noise);
    }

    private static final class Cell extends NoiseChunk {
        private int lastCellY = -1;

        Cell(RandomState state, int x, int z, NoiseGeneratorSettings settings) {
            super(1, state, x, z, settings.noiseSettings(), Beardifier.EMPTY, settings,
                    (bx, by, bz) -> new Aquifer.FluidStatus(Integer.MIN_VALUE, Blocks.AIR.defaultBlockState()),
                    Blender.empty());
            initializeForFirstCellX();
            advanceCellX(0);
        }

        double sample(int x, int y, int z, NoiseSettings noise) {
            int relativeY = y - noise.minY();
            int width = noise.getCellWidth();
            int height = noise.getCellHeight();
            int cellY = Math.floorDiv(relativeY, height);
            if (cellY != lastCellY) {
                selectCellYZ(cellY, 0);
                lastCellY = cellY;
            }
            updateForY(y, (double) Math.floorMod(relativeY, height) / height);
            updateForX(x, (double) Math.floorMod(x, width) / width);
            updateForZ(z, (double) Math.floorMod(z, width) / width);
            return getInterpolatedDensity();
        }
    }
}
