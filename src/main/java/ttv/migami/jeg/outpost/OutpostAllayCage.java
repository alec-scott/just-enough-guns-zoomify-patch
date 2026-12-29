package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.allay.Allay;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostAllayCage {
    // The other two stock cages have open roofs. An Allay visiting one can leave freely.
    private static final String CAGE = "minecraft:pillager_outpost/feature_cage_with_allays";
    static final OutpostAllayCage EMPTY = new OutpostAllayCage(List.of(), null);
    private record Move(Allay allay, Vec3 from, Vec3 to) {}
    private final List<Move> moves;
    private final AABB volume;

    private OutpostAllayCage(List<Move> moves, AABB volume) {
        this.moves = moves;
        this.volume = volume;
    }

    static OutpostAllayCage plan(ServerLevel level, OutpostUpgrade.Candidate candidate, Map<BlockPos, BlockState> target) {
        if (candidate.start() == null) return EMPTY;
        var captives = new TreeMap<UUID, Allay>();
        for (var part : candidate.start().getPieces()) {
            if (!(part instanceof PoolElementStructurePiece piece)
                    || !(piece.getElement() instanceof SinglePoolElement single)
                    || single.getTemplateLocation() == null || !CAGE.equals(single.getTemplateLocation().toString())) continue;
            // The 7x7 templates include open ground outside the fence. Allays can hover against its inner face.
            var inside = AABB.encapsulatingFullBlocks(
                    piece.getPosition().offset(new BlockPos(3, 0, 3).rotate(piece.getRotation())),
                    piece.getPosition().offset(new BlockPos(4, 2, 4).rotate(piece.getRotation()))).inflate(.375, 0, .375);
            for (var allay : level.getEntitiesOfClass(Allay.class, inside)) {
                if (inside.contains(allay.position()) && piece.getBoundingBox().isInside(allay.blockPosition())
                        && eligible(allay) && enclosed(level, piece)) captives.put(allay.getUUID(), allay);
            }
        }
        if (captives.isEmpty()) return EMPTY;
        if (captives.size() > 12) throw new IllegalArgumentException("too many captive Allays");
        var site = candidate.site();
        // Reserve the whole enclosure, including the roof, door and the spaces behind bars.
        // Best-effort rescue elsewhere in the yard deliberately leaves leashed mobs in place.
        var volume = AABB.encapsulatingFullBlocks(site.at(15, 1, 22), site.at(17, 4, 27));
        if (!level.getEntitiesOfClass(Mob.class, volume, mob -> !captives.containsKey(mob.getUUID())).isEmpty())
            throw new IllegalArgumentException("occupied rescue cage");
        build(site, target);
        var moves = new ArrayList<Move>();
        for (var allay : captives.values()) {
            int slot = moves.size();
            var to = slotPosition(site, slot);
            moves.add(new Move(allay, allay.position(), to));
        }
        return new OutpostAllayCage(List.copyOf(moves), volume);
    }

    private static Vec3 slotPosition(Site site, int slot) {
        return site.at(16, 1 + slot / 4, 23 + slot % 4).getBottomCenter().add(0, .2, 0);
    }

    boolean reserved(AABB box) {
        return volume != null && volume.intersects(box);
    }

    static boolean recovered(ServerLevel level, Site site, CompoundTag journal) {
        // Older conversions had neither a rescue record nor this lamp above the open lawn.
        if (!journal.contains("allayMoves")) return !journal.contains("allayCount")
                && !journal.contains("allayDigest") && !level.getBlockState(site.at(16, 4, 24)).is(Blocks.SEA_LANTERN);
        var entries = journal.getListOrEmpty("allayMoves");
        if (entries.isEmpty() || entries.size() > 12 || entries.size() != journal.getIntOr("allayCount", -1)) return false;
        // The inner face of a connected iron bar is 7/16 of a block inside its cell.
        var cage = AABB.encapsulatingFullBlocks(site.at(16, 1, 23), site.at(16, 3, 26)).inflate(.4375, 0, .4375);
        // The closed door sits on the inner edge, leaving a collision-free recess outside.
        var door = AABB.encapsulatingFullBlocks(site.at(17, 1, 24), site.at(17, 2, 24));
        var ids = new HashSet<UUID>();
        for (var entry : entries) {
            if (!(entry instanceof CompoundTag move)) return false;
            var slot = slotPosition(site, ids.size());
            if (move.getDoubleOr("toX", Double.NaN) != slot.x || move.getDoubleOr("toY", Double.NaN) != slot.y
                    || move.getDoubleOr("toZ", Double.NaN) != slot.z) return false;
            UUID id;
            try {
                id = UUID.fromString(move.getStringOr("uuid", ""));
            } catch (IllegalArgumentException malformed) {
                return false;
            }
            if (!ids.add(id)) return false;
            if (!(level.getEntity(id) instanceof Allay allay) || !allay.isAlive()
                    || !cage.contains(allay.position()) || door.contains(allay.position())
                    || !level.noCollision(allay)) return false;
        }
        return journal.getStringOr("allayDigest", "").equals(digest(entries));
    }

    private static String digest(ListTag entries) {
        // Compound field iteration order can change on a save/load round trip.
        var hash = com.google.common.hash.Hashing.sha256().newHasher().putInt(entries.size());
        for (var entry : entries) {
            var move = (CompoundTag) entry;
            hash.putString(move.getStringOr("uuid", ""), java.nio.charset.StandardCharsets.UTF_8);
            for (String key : List.of("fromX", "fromY", "fromZ", "toX", "toY", "toZ"))
                hash.putDouble(move.getDoubleOr(key, Double.NaN));
        }
        return hash.hash().toString();
    }

    private static boolean enclosed(ServerLevel level, PoolElementStructurePiece piece) {
        // Structure pieces survive demolition. Do not collect visitors to a dismantled cage.
        for (var local : BlockPos.betweenClosed(3, 3, 3, 4, 3, 4)) {
            var pos = piece.getPosition().offset(local.rotate(piece.getRotation()));
            if (!level.hasChunkAt(pos) || !level.getBlockState(pos).is(Blocks.DARK_OAK_FENCE)) return false;
        }
        for (var local : BlockPos.betweenClosed(3, -1, 3, 4, -1, 4)) {
            var pos = piece.getPosition().offset(local.rotate(piece.getRotation()));
            if (!level.hasChunkAt(pos) || !level.getBlockState(pos).isCollisionShapeFullBlock(level, pos)) return false;
        }
        for (var local : BlockPos.betweenClosed(2, 0, 2, 5, 2, 5)) {
            boolean edgeX = local.getX() == 2 || local.getX() == 5;
            boolean edgeZ = local.getZ() == 2 || local.getZ() == 5;
            if (!edgeX && !edgeZ) continue;
            var pos = piece.getPosition().offset(local.rotate(piece.getRotation()));
            if (!level.hasChunkAt(pos) || !level.getBlockState(pos).is(edgeX && edgeZ
                    ? Blocks.DARK_OAK_LOG : Blocks.DARK_OAK_FENCE)) return false;
        }
        return true;
    }

    private static boolean eligible(Allay allay) {
        return allay.isAlive() && !allay.hasCustomName() && allay.getTeam() == null && !allay.isNoAi()
                && allay.getLeashData() == null && !allay.isPassenger() && !allay.isVehicle() && !allay.isDancing()
                && Leashable.leashableLeashedTo(allay).isEmpty()
                && allay.getMainHandItem().isEmpty() && allay.getOffhandItem().isEmpty() && allay.getInventory().isEmpty()
                && !allay.getBrain().hasMemoryValue(MemoryModuleType.LIKED_PLAYER)
                && !allay.getBrain().hasMemoryValue(MemoryModuleType.LIKED_NOTEBLOCK_POSITION);
    }

    private static void build(Site site, Map<BlockPos, BlockState> target) {
        for (int y = 1; y <= 4; y++) {
            for (int x = 15; x <= 17; x++) {
                for (int z = 22; z <= 27; z++) {
                    var pos = site.at(x, y, z);
                    var state = target.get(pos);
                    if (state == null || !state.isAir() || y == 1
                            && !target.getOrDefault(pos.below(), Blocks.AIR.defaultBlockState()).is(Blocks.GRASS_BLOCK))
                        throw new IllegalArgumentException("unsupported rescue cage location");
                    target.put(pos, block(x, y, z).rotate(site.rotation));
                }
            }
        }
    }

    private static BlockState block(int x, int y, int z) {
        if (y == 4) return (x == 16 && z == 24 ? Blocks.SEA_LANTERN : Blocks.DARK_OAK_PLANKS).defaultBlockState();
        if (x == 16) {
            if (z > 22 && z < 27) return Blocks.AIR.defaultBlockState();
            return Blocks.IRON_BARS.defaultBlockState().setValue(BlockStateProperties.EAST, true)
                    .setValue(BlockStateProperties.WEST, true);
        }
        if (x == 17 && z == 24 && y <= 2)
            return Blocks.DARK_OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST)
                    .setValue(DoorBlock.HALF, y == 1 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
        if (z == 22 || z == 27 || x == 17 && z <= 25) return Blocks.DARK_OAK_LOG.defaultBlockState();
        return Blocks.IRON_BARS.defaultBlockState().setValue(BlockStateProperties.NORTH, true)
                .setValue(BlockStateProperties.SOUTH, true);
    }

    int size() {
        return moves.size();
    }

    boolean contains(Entity entity) {
        return moves.stream().anyMatch(move -> move.allay == entity);
    }

    void writeJournal(CompoundTag root) {
        if (moves.isEmpty()) return;
        var list = new ListTag();
        for (var move : moves) {
            var entry = new CompoundTag();
            entry.putString("uuid", move.allay.getUUID().toString());
            entry.putDouble("fromX", move.from.x);
            entry.putDouble("fromY", move.from.y);
            entry.putDouble("fromZ", move.from.z);
            entry.putDouble("toX", move.to.x);
            entry.putDouble("toY", move.to.y);
            entry.putDouble("toZ", move.to.z);
            list.add(entry);
        }
        root.put("allayMoves", list);
        root.putInt("allayCount", list.size());
        root.putString("allayDigest", digest(list));
    }

    void relocate() {
        for (var move : moves) {
            move.allay.getNavigation().stop();
            move.allay.setDeltaMovement(Vec3.ZERO);
            move.allay.resetFallDistance();
            move.allay.setPos(move.to);
        }
    }
}
