package ttv.migami.jeg.outpost;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class OutpostRelocation {
    private static final Set<Block> GROUND = Set.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT,
            Blocks.PODZOL, Blocks.STONE, Blocks.GRANITE, Blocks.ANDESITE, Blocks.DIORITE, Blocks.SANDSTONE,
            Blocks.RED_SANDSTONE);
    private static final Set<Block> YARD_FLOORS = Set.of(Blocks.COBBLESTONE, Blocks.STONE_BRICKS, Blocks.SMOOTH_STONE,
            Blocks.POLISHED_ANDESITE, Blocks.GRAY_CONCRETE, Blocks.BLACK_CONCRETE, Blocks.BROWN_CONCRETE,
            Blocks.GREEN_CONCRETE, Blocks.LIGHT_GRAY_CONCRETE, Blocks.WHITE_CONCRETE, Blocks.YELLOW_CONCRETE,
            Blocks.RED_CONCRETE, Blocks.ORANGE_CONCRETE, Blocks.LIME_CONCRETE, Blocks.BLUE_CONCRETE,
            Blocks.LIGHT_BLUE_CONCRETE, Blocks.CYAN_CONCRETE, Blocks.PURPLE_CONCRETE, Blocks.PINK_CONCRETE,
            Blocks.MAGENTA_CONCRETE, Blocks.OAK_PLANKS, Blocks.SPRUCE_PLANKS, Blocks.DARK_OAK_PLANKS,
            Blocks.BIRCH_PLANKS, Blocks.JUNGLE_PLANKS, Blocks.ACACIA_PLANKS, Blocks.MANGROVE_PLANKS,
            Blocks.CHERRY_PLANKS, Blocks.PALE_OAK_PLANKS, Blocks.BAMBOO_PLANKS, Blocks.CRIMSON_PLANKS,
            Blocks.WARPED_PLANKS);
    private static final int[] HEIGHT_OFFSETS = {0, 1, -1, 2, -2, 3, 4};
    private static final int MOB_RADIUS = 12;
    private static final int MOB_LIMIT = 8192;
    private static final int THROWN_ITEM_GRACE = 1200;

    private record Move(Entity entity, UUID uuid, Vec3 from, AABB source, Vec3 to, AABB destination,
                        Vec3 velocity, double fallDistance, ItemStack stack, int xp) {}

    private final ServerLevel level;
    private final AABB area;
    private final List<Move> moves = new ArrayList<>();
    private final List<BlockPos> perimeter = new ArrayList<>();
    private int attempts = 8192;

    OutpostRelocation(ServerLevel level, AABB area) {
        this.level = level;
        this.area = area;
    }

    boolean plan(Entity entity, BlockPos obstruction) {
        for (var move : moves) if (move.entity == entity) return true;
        if (!eligible(entity)) return false;
        var box = entity.getBoundingBox();
        if (moves.size() >= 64 || !ready(box)) throw blocked(obstruction);
        if (perimeter.isEmpty()) {
            for (int distance = 3; distance <= 9; distance += 2) {
                int west = (int) area.minX - distance, east = (int) area.maxX + distance - 1;
                int north = (int) area.minZ - distance, south = (int) area.maxZ + distance - 1;
                for (int x = west; x <= east; x++) {
                    perimeter.add(new BlockPos(x, 0, north));
                    perimeter.add(new BlockPos(x, 0, south));
                }
                for (int z = north + 1; z < south; z++) {
                    perimeter.add(new BlockPos(west, 0, z));
                    perimeter.add(new BlockPos(east, 0, z));
                }
            }
        }
        perimeter.sort(Comparator.comparingDouble((BlockPos p) -> p.distSqr(obstruction))
                .thenComparingLong(BlockPos::asLong));
        for (var p : perimeter) {
            if (--attempts < 0) break;
            int x = p.getX(), z = p.getZ();
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null || !level.areEntitiesLoaded(chunk.getPos().pack())) continue;
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
            if (y < area.minY || y >= area.maxY) continue;
            Vec3 to = new Vec3(x + .5, y, z + .5);
            var destination = box.move(to.subtract(entity.position()));
            if (!safe(entity, destination)) continue;
            moves.add(new Move(entity, entity.getUUID(), entity.position(), box, to, destination,
                    entity.getDeltaMovement(), entity.fallDistance,
                    entity instanceof ItemEntity item ? item.getItem().copy() : ItemStack.EMPTY,
                    entity instanceof ExperienceOrb orb ? orb.getValue() : 0));
            return true;
        }
        throw blocked(obstruction);
    }

    private static IllegalArgumentException blocked(BlockPos obstruction) {
        return new IllegalArgumentException("no safe relocation at " + obstruction.toShortString());
    }

    private boolean eligible(Entity entity) {
        if (entity.level() != level || level.getEntity(entity.getUUID()) != entity || !entity.isAlive()
                || entity.isPassenger() || entity.isVehicle() || entity.hasCustomName() || entity.isInvulnerable()
                || entity.isNoGravity() || entity.isInvisible() || entity.isOnFire() || entity.getTeam() != null
                || !entity.entityTags().isEmpty()) return false;
        if (entity instanceof ExperienceOrb orb) return orb.getClass() == ExperienceOrb.class && orb.getValue() > 0;
        if (entity instanceof ItemEntity item && item.getClass() == ItemEntity.class) {
            if (item.getItem().isEmpty() || item.getItem().has(DataComponents.CUSTOM_NAME)) return false;
            // Owner restricts pickup. Thrower is provenance and can persist until despawn.
            // Give fresh throws a minute, then move the very same entity with its metadata.
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            item.saveWithoutId(output);
            var data = output.buildResult();
            int delay = data.getShortOr("PickupDelay", (short) 0);
            return !data.contains("Owner") && delay != Short.MAX_VALUE && item.getAge() >= 0
                    && (!data.contains("Thrower") || item.getAge() >= THROWN_ITEM_GRACE && delay == 0);
        }
        return false;
    }

    private boolean ready(AABB box) {
        if (!(box.getXsize() > 0 && box.getXsize() <= 3 && box.getZsize() > 0 && box.getZsize() <= 3
                && box.getYsize() > 0 && box.getYsize() <= 4)) return false;
        var min = BlockPos.containing(box.minX - 2, box.minY - 1, box.minZ - 2);
        var max = BlockPos.containing(box.maxX + 2, box.maxY + 1, box.maxZ + 2);
        if (level.isOutsideBuildHeight(min) || level.isOutsideBuildHeight(max)) return false;
        for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++)
            for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null
                        || !level.areEntitiesLoaded(ChunkPos.pack(x, z))) return false;
        return true;
    }

    private boolean safe(Entity entity, AABB box) {
        var clear = box.inflate(.8, 0, .8);
        if (clear.minX < area.maxX && clear.maxX > area.minX && clear.minZ < area.maxZ && clear.maxZ > area.minZ)
            return false;
        for (var move : moves) if (move.entity != entity && clear.intersects(move.destination)) return false;
        return clearLanding(entity, box, clear, Map.of());
    }

    private boolean clearLanding(Entity entity, AABB box, AABB clear, Map<BlockPos, BlockState> edits) {
        var border = level.getWorldBorder();
        if (!border.isWithinBounds(clear.minX, clear.minZ) || !border.isWithinBounds(clear.maxX, clear.maxZ)
                || !ready(box)) return false;
        var low = BlockPos.containing(clear.minX, clear.minY - 1, clear.minZ);
        var high = BlockPos.containing(clear.maxX, Math.max(clear.maxY, clear.minY + 1), clear.maxZ);
        for (var p : BlockPos.betweenClosed(low, high)) {
            var planned = edits.get(p);
            var state = planned == null ? level.getBlockState(p) : planned;
            if (!state.getFluidState().isEmpty() || state.hasBlockEntity()) return false;
            if (p.getY() == low.getY()) {
                if (!state.isCollisionShapeFullBlock(level, p)) return false;
                if (state.is(Blocks.SAND) || state.is(Blocks.RED_SAND) || state.is(Blocks.GRAVEL)) {
                    var below = p.below();
                    if (level.isOutsideBuildHeight(below)
                            || !GROUND.contains(edits.getOrDefault(below, level.getBlockState(below)).getBlock()))
                        return false;
                } else if (!GROUND.contains(state.getBlock())
                        && !(planned != null && entity instanceof Mob && YARD_FLOORS.contains(state.getBlock())))
                    return false;
            } else if (!state.isAir() && !state.is(Blocks.SHORT_GRASS) && !state.is(Blocks.TALL_GRASS)) return false;
        }
        if (entity instanceof Mob) {
            // Old blocks may still fill the future yard until writeBlocks runs.
            return !intersectsSolid(box, edits, true) && level.getEntities(entity, clear, e -> true).isEmpty();
        }
        return level.noBlockCollision(entity, box)
                && level.getEntities(entity, clear, e -> !(e instanceof Mob)).isEmpty();
    }

    static void protectMobs(ServerLevel level, AABB area, Map<BlockPos, BlockState> edits, OutpostAllayCage cage) {
        if (edits.isEmpty()) return;
        var helper = new OutpostRelocation(level, area);
        try {
            var trapped = new ArrayDeque<Mob>();
            int scanned = 0;
            for (var mob : level.getEntitiesOfClass(Mob.class, area.inflate(1))) {
                if (++scanned > MOB_LIMIT) break;
                try {
                    if (!cage.contains(mob) && helper.threatened(mob, edits)) trapped.add(mob);
                } catch (RuntimeException ignored) {
                    // Optional modded mob behavior cannot veto the validated upgrade.
                }
            }
            if (!trapped.isEmpty()) helper.protect(trapped, edits, cage);
        } catch (RuntimeException ignored) {
            // Rescue is best effort even if the entity query fails.
        }
    }

    private boolean threatened(Mob mob, Map<BlockPos, BlockState> edits) {
        var box = mob.getBoundingBox();
        return mob.isAlive() && !mob.isVehicle() && !mob.isPassenger() && mob.getLeashData() == null
                && ready(box) && intersectsSolid(box, edits, false) && Leashable.leashableLeashedTo(mob).isEmpty();
    }

    private void protect(ArrayDeque<Mob> trapped, Map<BlockPos, BlockState> edits, OutpostAllayCage cage) {
        int remaining = MOB_LIMIT;
        for (int radius = 0; radius <= MOB_RADIUS; radius++) {
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                for (int dy : HEIGHT_OFFSETS) {
                    // Give every remaining mob this offset before spending more on any one mob.
                    for (int count = trapped.size(); count > 0; count--) {
                        if (--remaining < 0) return;
                        var mob = trapped.removeFirst();
                        try {
                            var to = Vec3.atBottomCenterOf(mob.blockPosition().offset(dx, dy, dz));
                            if (!land(mob, to, edits, cage)) trapped.addLast(mob);
                        } catch (RuntimeException ignored) {
                            // Do not retry a failed modded move or abandon the other mobs.
                        }
                    }
                    if (trapped.isEmpty()) return;
                }
            }
        }
    }

    private boolean land(Mob mob, Vec3 to, Map<BlockPos, BlockState> edits, OutpostAllayCage cage) {
        var dest = mob.getBoundingBox().move(to.subtract(mob.position()));
        if (cage.reserved(dest) || !clearLanding(mob, dest, dest, edits)) return false;
        mob.setPos(to);
        mob.setDeltaMovement(Vec3.ZERO);
        mob.resetFallDistance();
        mob.getNavigation().stop();
        mob.getMoveControl().setWantedPosition(to.x, to.y, to.z, 0);
        return true;
    }

    private boolean intersectsSolid(AABB box, Map<BlockPos, BlockState> edits, boolean includeUnchanged) {
        var min = BlockPos.containing(box.minX - 1, box.minY - 1, box.minZ - 1);
        var max = BlockPos.containing(box.maxX + 1, box.maxY + 1, box.maxZ + 1);
        for (var pos : BlockPos.betweenClosed(min, max)) {
            var state = edits.get(pos);
            if (state == null) {
                if (!includeUnchanged) continue;
                state = level.getBlockState(pos);
            }
            if (state.isAir()) continue;
            for (var part : state.getCollisionShape(level, pos).toAabbs())
                if (part.move(pos).intersects(box)) return true;
        }
        return false;
    }

    boolean hasMoves() {
        return !moves.isEmpty();
    }

    String summary() {
        long items = moves.stream().filter(m -> m.entity instanceof ItemEntity).count();
        return "relocations=" + moves.size() + " (items=" + items + ", xpOrbs=" + (moves.size() - items) + ")";
    }

    void writeJournal(CompoundTag root) {
        if (moves.isEmpty()) return;
        var list = new ListTag();
        for (var move : moves) {
            var entry = new CompoundTag();
            entry.putString("uuid", move.uuid.toString());
            entry.putString("type", BuiltInRegistries.ENTITY_TYPE.getKey(move.entity.getType()).toString());
            entry.put("from", position(move.from));
            entry.put("to", position(move.to));
            list.add(entry);
        }
        root.put("forceMoves", list);
    }

    private static CompoundTag position(Vec3 pos) {
        var tag = new CompoundTag();
        tag.putDouble("x", pos.x);
        tag.putDouble("y", pos.y);
        tag.putDouble("z", pos.z);
        return tag;
    }

    private boolean unchanged(Move move) {
        var entity = move.entity;
        return move.uuid.equals(entity.getUUID()) && eligible(entity)
                && (!(entity instanceof ItemEntity item) || ItemStack.matches(item.getItem(), move.stack))
                && (!(entity instanceof ExperienceOrb orb) || orb.getValue() == move.xp);
    }

    private void check(Move move, boolean moved) {
        var entity = move.entity;
        if (!unchanged(move)
                || !entity.position().equals(moved ? move.to : move.from)
                || !moved && (!entity.getBoundingBox().equals(move.source) || !ready(move.source))
                || !safe(entity, moved ? entity.getBoundingBox() : move.destination))
            throw new IllegalArgumentException("relocation changed for " + move.uuid);
    }

    void apply() {
        for (var move : moves) check(move, false);
        int attempted = 0;
        try {
            for (var move : moves) {
                check(move, false);
                attempted++;
                var entity = move.entity;
                entity.setPos(move.to);
                entity.setDeltaMovement(Vec3.ZERO);
                entity.resetFallDistance();
                check(move, true);
            }
            for (var move : moves) check(move, true);
        } catch (RuntimeException failure) {
            int unresolved = 0;
            while (attempted > 0) {
                try {
                    if (!restore(moves.get(--attempted))) unresolved++;
                } catch (RuntimeException rollback) {
                    failure.addSuppressed(rollback);
                    unresolved++;
                }
            }
            throw new IllegalArgumentException("relocation failed, unconfirmed returns=" + unresolved
                    + ", inspect forceMoves journal", failure);
        }
    }

    private boolean originalOverlap(Move move, Entity occupant) {
        for (var peer : moves) {
            if (peer.entity == occupant && peer != move)
                return peer.source.intersects(move.source) && occupant.position().equals(peer.from)
                        && occupant.getBoundingBox().equals(peer.source) && unchanged(peer);
        }
        return false;
    }

    private boolean restore(Move move) {
        var entity = move.entity;
        if (!move.uuid.equals(entity.getUUID()) || !eligible(entity)) return false;
        if (entity.position().equals(move.from)) return true;
        if (!entity.position().equals(move.to) || !ready(move.source)
                || !level.getWorldBorder().isWithinBounds(move.source) || !level.noBlockCollision(entity, move.source)
                || !level.getEntities(entity, move.source, e -> !(e instanceof Mob) && !originalOverlap(move, e)).isEmpty())
            return false;
        entity.setPos(move.from);
        entity.setDeltaMovement(move.velocity);
        entity.fallDistance = move.fallDistance;
        return entity.position().equals(move.from);
    }
}
