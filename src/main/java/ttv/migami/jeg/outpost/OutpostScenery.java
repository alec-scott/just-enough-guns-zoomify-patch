package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostScenery {
    private static final int DECOR_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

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

        if (site.profile.version() == 3 && !BiomeSkin.apply(level, site)) return;
        var plan = site.profile.version() == 0
                ? OutpostDecor.plan(OutpostRegion.of(level.getBiome(site.center)),
                        site.variant == Outposts.AIRFIELD ? 3 : site.variant)
                : RegionalScenery.plan(level, site);
        site.decorPending = false;
        OutpostSites.get(level).setDirty();
        boolean redesigned = site.profile.version() >= 2;
        var connections = new ArrayList<BlockPos>();
        for (var cell : plan) {
            var pos = site.at(cell.x(), cell.y(), cell.z());
            var current = level.getBlockState(pos);
            if (!current.isAir() && !current.is(Blocks.SHORT_GRASS) && !current.is(Blocks.SHORT_DRY_GRASS)
                    && !(current.is(Blocks.SNOW) && current.getValue(SnowLayerBlock.LAYERS) == 1)) continue;
            var state = cell.state().rotate(site.rotation);
            if (state.canSurvive(level, pos) && !intersectsOccupant(level, pos, state)
                    && level.setBlock(pos, state, DECOR_FLAGS) && redesigned
                    && (state.getBlock() instanceof FenceBlock || state.getBlock() instanceof WallBlock)) {
                connections.add(pos);
            }
        }
        // A wall can inherit its post from the wall above it.
        connections.sort(Comparator.<BlockPos>comparingInt(BlockPos::getY).reversed());
        for (BlockPos pos : connections) refreshConnections(level, pos);
    }

    private static boolean intersectsOccupant(ServerLevel level, BlockPos pos, BlockState state) {
        var collision = state.getCollisionShape(level, pos);
        if (collision.isEmpty()) return false;
        var occupants = level.getEntitiesOfClass(LivingEntity.class, collision.bounds().move(pos), LivingEntity::isAlive);
        if (occupants.isEmpty()) return false;
        for (var part : collision.toAabbs()) {
            var blockBox = part.move(pos);
            for (var occupant : occupants) {
                if (blockBox.intersects(occupant.getBoundingBox())) return true;
            }
        }
        return false;
    }

    private static void refreshConnections(ServerLevel level, BlockPos pos) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (!level.hasChunkAt(pos.relative(direction))) return;
        }
        var current = level.getBlockState(pos);
        var connected = Block.updateFromNeighbourShapes(current, level, pos);
        if (connected != current && !intersectsOccupant(level, pos, connected)) {
            level.setBlock(pos, connected, DECOR_FLAGS);
        }
    }
}
