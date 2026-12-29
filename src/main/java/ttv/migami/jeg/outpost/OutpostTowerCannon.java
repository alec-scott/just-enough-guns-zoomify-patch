package ttv.migami.jeg.outpost;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pools.LegacySinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.ListPoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool.Projection;

final class OutpostTowerCannon {
    private static final Identifier ID = Identifier.fromNamespaceAndPath("magicdrive", "cannon");

    private OutpostTowerCannon() {}

    static boolean isCannon(BlockState state) {
        return ID.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    static BoundingBox operatorBounds(StructureStart start, PoolElementStructurePiece tower) {
        var pieces = start.getPieces();
        var root = pieces.getFirst();
        if (root instanceof PoolElementStructurePiece plate && stock(plate.getElement(), "base_plate")) {
            if (!matchesTower(plate, tower)) return null;
        } else {
            root = tower;
        }
        var bounds = root.getBoundingBox();
        for (var part : pieces) {
            if (part != root && part.getBoundingBox().getYSpan() >= bounds.getYSpan()) return null;
        }
        return bounds;
    }

    private static boolean stock(StructurePoolElement element, String name) {
        return element instanceof LegacySinglePoolElement single && element.getProjection() == Projection.RIGID
                && Identifier.withDefaultNamespace("pillager_outpost/" + name).equals(single.getTemplateLocation());
    }

    private static boolean matchesTower(PoolElementStructurePiece plate, PoolElementStructurePiece tower) {
        if (!(tower.getElement() instanceof ListPoolElement list) || list.getProjection() != Projection.RIGID
                || list.getElements().size() != 2 || !stock(list.getElements().getFirst(), "watchtower")
                || !stock(list.getElements().getLast(), "watchtower_overgrown")
                || plate.getRotation() != tower.getRotation()
                || plate.getGroundLevelDelta() != 1 || tower.getGroundLevelDelta() != 1
                || !stockBounds(plate, 16, 30) || !stockBounds(tower, 15, 23)) return false;

        // Either north-facing plate connector (x=7 or 8) can meet the tower's single entrance at x=7.
        var origin = tower.getPosition();
        var rotation = tower.getRotation();
        if (!origin.equals(plate.getPosition())
                && !origin.equals(plate.getPosition().offset(new BlockPos(1, 0, 0).rotate(rotation)))) return false;
        return joins(plate, origin.offset(new BlockPos(7, 1, 13).rotate(rotation)))
                && joins(tower, origin.offset(new BlockPos(7, 1, 14).rotate(rotation)));
    }

    private static boolean stockBounds(PoolElementStructurePiece piece, int width, int height) {
        var origin = piece.getPosition();
        var corner = new BlockPos(width - 1, height - 1, width - 1).rotate(piece.getRotation());
        return piece.getBoundingBox().equals(BoundingBox.fromCorners(origin, origin.offset(corner)));
    }

    private static boolean joins(PoolElementStructurePiece piece, BlockPos connector) {
        var rigid = piece.getJunctions().stream().filter(j -> j.getDestProjection() == Projection.RIGID).toList();
        if (rigid.size() != 1) return false;
        var junction = rigid.getFirst();
        return junction.getDeltaY() == 0 && junction.getSourceGroundY() == connector.getY()
                && junction.getSourceX() == connector.getX() && junction.getSourceZ() == connector.getZ();
    }

    static boolean isIdleGenerated(ServerLevel level, BlockPos pos, BlockState state, Direction outward, BoundingBox bounds) {
        var loaded = state.getBlock().getStateDefinition().getProperty("loaded");
        if (!(loaded instanceof BooleanProperty property) || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                || state != state.getBlock().defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, outward).setValue(property, false)) return false;

        var across = outward.getClockWise();
        if (!level.getBlockState(pos.relative(across)).is(Blocks.DARK_OAK_FENCE)
                || !level.getBlockState(pos.relative(across.getOpposite())).is(Blocks.DARK_OAK_FENCE)
                || !level.getBlockState(pos.below()).is(Blocks.DARK_OAK_LOG)
                || level.hasNeighborSignal(pos)) return false;

        var entity = level.getBlockEntity(pos);
        if (!(entity instanceof WorldlyContainer inventory) || !ID.equals(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()))
                || inventory.getContainerSize() != 2 || !inventory.isEmpty()) return false;

        // Sails and Airships 1.0.5 saves integer bounds from the tallest structure piece, not the cannon's position.
        // The stock garrison fires autonomously. An old shot alone is not evidence of player use.
        var saved = entity.saveWithoutMetadata(level.registryAccess());
        long lastFire = saved.getLongOr("LastFireTime", -1);
        if (lastFire != Long.MIN_VALUE && (lastFire < 0 || lastFire > level.getGameTime() - 1200)) return false;
        var expected = new CompoundTag();
        expected.put("Items", new ListTag());
        expected.putLong("LastFireTime", lastFire);
        expected.putBoolean("Powered", false);
        expected.putBoolean("Outpost", true);
        expected.putBoolean("HasOpBox", true);
        expected.putInt("OpMinX", bounds.minX() - 24);
        expected.putInt("OpMinY", bounds.minY() - 8);
        expected.putInt("OpMinZ", bounds.minZ() - 24);
        expected.putInt("OpMaxX", bounds.maxX() + 25);
        expected.putInt("OpMaxY", bounds.maxY() + 2);
        expected.putInt("OpMaxZ", bounds.maxZ() + 25);
        expected.put("components", new CompoundTag());
        return expected.equals(saved);
    }
}
