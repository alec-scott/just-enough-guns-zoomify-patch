package ttv.migami.jeg.outpost;

import com.mojang.datafixers.util.Pair;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostBuilder {
    private final Map<Site, Worker> workers = new HashMap<>();

    static boolean pulse(long now) {
        return now % 5 == 0 || now % 5 == 3;
    }

    static void prioritize(OutpostRepairData.Job job) {
        BlockPos best = null;
        int limit = 32;
        for (var pos : job.damage.keySet()) {
            if (best == null || pos.getY() < best.getY()) best = pos;
            if (--limit == 0) break;
        }
        if (best != null) job.damage.putFirst(best, job.damage.get(best));
    }

    void tick(ServerLevel level, Set<Site> loaded) {
        workers.entrySet().removeIf(entry -> {
            var worker = entry.getValue();
            if (loaded.contains(entry.getKey()) && level.getGameTime() - worker.last < 10) return false;
            worker.close();
            return true;
        });
    }

    void clear() {
        workers.values().forEach(Worker::close);
        workers.clear();
    }

    void stop(Site site) {
        var worker = workers.remove(site);
        if (worker != null) worker.close();
    }

    void placed(ServerLevel level, Site site, BlockPos pos) {
        if (level.players().isEmpty()
                || level.players().stream().noneMatch(p -> p.blockPosition().closerThan(pos, 64))) return;
        var feet = stance(level, pos);
        if (feet == null) return;
        workers.computeIfAbsent(site, s -> new Worker(level)).place(level, feet, pos);
    }

    private static BlockPos stance(ServerLevel level, BlockPos pos) {
        for (int radius = 2; radius >= 1; radius--) {
            for (var direction : java.util.List.of(Direction.SOUTH, Direction.NORTH, Direction.EAST, Direction.WEST)) {
                var base = pos.relative(direction, radius);
                if (!level.hasChunkAt(base)) continue;
                for (int dy = 1; dy >= -2; dy--) {
                    var feet = base.above(dy);
                    if (level.isEmptyBlock(feet) && level.isEmptyBlock(feet.above())
                            && level.getBlockState(feet.below()).isSolidRender()) return feet;
                }
            }
        }
        return null;
    }

    // Only viewers receive this actor. It never joins the server entity list, raids or collision checks.
    private static final class Worker {
        private final Pillager actor;
        private final Set<ServerPlayer> viewers = new HashSet<>();
        private long last;

        Worker(ServerLevel level) {
            actor = new Pillager(EntityType.PILLAGER, level);
            actor.setNoGravity(true);
            actor.setSilent(true);
            actor.setAggressive(true);
            actor.setCustomName(Component.literal("Outpost Builder"));
            actor.setCustomNameVisible(true);
        }

        void place(ServerLevel level, BlockPos feet, BlockPos pos) {
            last = level.getGameTime();
            var point = Vec3.atBottomCenterOf(feet);
            var aim = Vec3.atCenterOf(pos).subtract(point).subtract(0, actor.getEyeHeight(), 0);
            float yaw = (float) Math.toDegrees(Math.atan2(-aim.x, aim.z));
            actor.setPos(point);
            actor.setYRot(yaw);
            actor.setYHeadRot(yaw);
            actor.setXRot((float) -Math.toDegrees(Math.atan2(aim.y, aim.horizontalDistance())));
            viewers.removeIf(player -> {
                if (level.players().contains(player) && player.distanceToSqr(point) < 64 * 64) return false;
                remove(player);
                return true;
            });
            for (var player : level.players()) {
                if (player.distanceToSqr(point) >= 64 * 64) continue;
                var connection = player.connection;
                if (viewers.add(player)) {
                    connection.send(new ClientboundAddEntityPacket(actor.getId(), actor.getUUID(), point.x, point.y,
                            point.z, actor.getXRot(), yaw, actor.getType(), 0, Vec3.ZERO, yaw));
                    connection.send(new ClientboundSetEntityDataPacket(actor.getId(), actor.getEntityData().getNonDefaultValues()));
                    connection.send(new ClientboundSetEquipmentPacket(actor.getId(), java.util.List.of(
                            Pair.of(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE)),
                            Pair.of(EquipmentSlot.OFFHAND, new ItemStack(Items.BRICKS)),
                            Pair.of(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET)))));
                } else {
                    connection.send(ClientboundTeleportEntityPacket.teleport(actor.getId(), PositionMoveRotation.of(actor), Set.of(), true));
                    connection.send(new ClientboundRotateHeadPacket(actor, (byte) (yaw * 256 / 360)));
                }
                connection.send(new ClientboundAnimatePacket(actor, ClientboundAnimatePacket.SWING_MAIN_HAND));
            }
        }

        private void remove(ServerPlayer player) {
            if (!player.hasDisconnected()) player.connection.send(new ClientboundRemoveEntitiesPacket(actor.getId()));
        }

        void close() {
            viewers.forEach(this::remove);
        }
    }
}
