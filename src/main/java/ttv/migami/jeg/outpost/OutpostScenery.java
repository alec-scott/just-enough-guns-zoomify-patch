package ttv.migami.jeg.outpost;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostScenery {
    private OutpostScenery() {}

    static void install(ServerLevel level, Site site) {
        if (!site.decorPending) return;
        if (site.variant == Outposts.CLIFF) {
            site.decorPending = false;
            OutpostSites.get(level).setDirty();
            return;
        }
        var a = site.origin;
        var b = site.at(47, 0, 47);
        if (!level.hasChunksAt(Math.min(a.getX(), b.getX()), Math.min(a.getZ(), b.getZ()),
                Math.max(a.getX(), b.getX()), Math.max(a.getZ(), b.getZ()))) return;

        var plan = site.profile.version() == 0
                ? OutpostDecor.plan(OutpostRegion.of(level.getBiome(site.center)),
                        site.variant == Outposts.AIRFIELD ? 3 : site.variant)
                : RegionalScenery.plan(level, site);
        site.decorPending = false;
        OutpostSites.get(level).setDirty();
        for (var cell : plan) {
            var pos = site.at(cell.x(), cell.y(), cell.z());
            var current = level.getBlockState(pos);
            if (!current.isAir() && !current.is(Blocks.SHORT_GRASS) && !current.is(Blocks.SHORT_DRY_GRASS)
                    && !(current.is(Blocks.SNOW) && current.getValue(SnowLayerBlock.LAYERS) == 1)) continue;
            var state = cell.state().rotate(site.rotation);
            if (state.canSurvive(level, pos)) {
                level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
    }
}
