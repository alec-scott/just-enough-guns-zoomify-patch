package ttv.migami.jeg.outpost;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import ttv.migami.jeg.Reference;

record CoastalBatteryLayout(Identifier template, Vec3i size, BlockPos guardHome, List<Mount> mounts,
                            boolean enclosed) {
    record Mount(String key, BlockPos position, float halfArc) {}

    static final CoastalBatteryLayout LEGACY = historical(1);
    static final CoastalBatteryLayout REGIONAL = historical(2);
    static final CoastalBatteryLayout CASEMATES = new CoastalBatteryLayout(
            Reference.id("outpost/coastal/v1/coast_battery"), new Vec3i(33, 11, 16), new BlockPos(16, 4, 3), List.of(
            new Mount("mk42_coast_w", new BlockPos(5, 4, 10), 8),
            new Mount("mk42_coast_c", new BlockPos(16, 4, 10), 8),
            new Mount("mk42_coast_e", new BlockPos(27, 4, 10), 8)), true);

    private static CoastalBatteryLayout historical(int version) {
        return new CoastalBatteryLayout(Outposts.regional(Outposts.COAST_BATTERY, version),
                new Vec3i(11, 12, 21), new BlockPos(5, 5, 4),
                List.of(new Mount("mk42_coast", new BlockPos(5, 11, 14), 70)), false);
    }

    static Optional<CoastalBatteryLayout> find(Identifier id) {
        if (CASEMATES.template.equals(id)) return Optional.of(CASEMATES);
        if (REGIONAL.template.equals(id)) return Optional.of(REGIONAL);
        if (LEGACY.template.equals(id)) return Optional.of(LEGACY);
        return Optional.empty();
    }

    BoundingBox bounds(BlockPos origin, Rotation rotation) {
        var end = origin.offset(new BlockPos(size.getX() - 1, size.getY() - 1, size.getZ() - 1).rotate(rotation));
        return BoundingBox.fromCorners(origin, end);
    }
}
