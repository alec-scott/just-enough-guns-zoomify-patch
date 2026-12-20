package ttv.migami.jeg.outpost;

import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;

enum OutpostRegion {
    SNOW, DESERT, BADLANDS, SAVANNA, TAIGA, CHERRY, MEADOW, MOUNTAIN, FOREST, JUNGLE, PLAINS, OTHER;

    static OutpostRegion of(Holder<Biome> biome) {
        if (biome.is(Biomes.SNOWY_PLAINS) || biome.is(Biomes.ICE_SPIKES) || biome.is(Biomes.SNOWY_TAIGA)
                || biome.is(Biomes.SNOWY_SLOPES) || biome.is(Biomes.GROVE) || biome.is(Biomes.FROZEN_PEAKS)
                || biome.is(Biomes.JAGGED_PEAKS) || biome.is(Biomes.SNOWY_BEACH))
            return SNOW;
        if (biome.is(Biomes.DESERT)) return DESERT;
        if (biome.is(BiomeTags.IS_BADLANDS)) return BADLANDS;
        if (biome.is(BiomeTags.IS_SAVANNA)) return SAVANNA;
        if (biome.is(BiomeTags.IS_TAIGA)) return TAIGA;
        if (biome.is(Biomes.CHERRY_GROVE)) return CHERRY;
        if (biome.is(Biomes.MEADOW)) return MEADOW;
        if (biome.is(BiomeTags.IS_MOUNTAIN) || biome.is(BiomeTags.IS_HILL))
            return MOUNTAIN;
        if (biome.is(BiomeTags.IS_FOREST)) return FOREST;
        if (biome.is(BiomeTags.IS_JUNGLE)) return JUNGLE;
        if (biome.is(Biomes.PLAINS) || biome.is(Biomes.SUNFLOWER_PLAINS))
            return PLAINS;
        return OTHER;
    }
}
