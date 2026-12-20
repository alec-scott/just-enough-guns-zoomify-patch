package ttv.migami.jeg.outpost;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleSoundHelper;

final class OutpostLookouts {
    private record Visit(BlockPos center, UUID pilot, long seen) {}
    private static final Map<VehicleEntity, Visit> VISITS = new WeakHashMap<>();

    private OutpostLookouts() {}

    static void tick(ServerLevel level, Site site) {
        BlockPos west = site.at(-10, 12, 4);
        BlockPos east = site.at(58, 12, 4);
        boolean traffic = false;
        if (level.getDifficulty() != Difficulty.PEACEFUL && (present(level, west) || present(level, east))) {
            for (var player : level.players()) {
                if (!(player.getVehicle() instanceof VehicleEntity ride) || ride.getControllingPassenger() != player
                        || ride.onGround() || ride.isInWater() || ride.isSlung() || ride.getY() < site.center.getY() + 4
                        || !site.center.closerToCenterThan(player.position(), 96) || !VehicleSoundHelper.isAircraft(ride)
                        || !eligible(level, site, player, ride)) continue;
                OutpostReplacements.activity(level, site);
                traffic = true;
                visit(level, site, player, ride);
            }
        }
        lamp(level, west, traffic);
        lamp(level, east, traffic);
    }

    private static boolean eligible(ServerLevel level, Site site, ServerPlayer player, VehicleEntity ride) {
        for (var passenger : ride.getPassengers()) {
            if (!(passenger instanceof ServerPlayer rider) || rider.gameMode.getGameModeForPlayer() != GameType.SURVIVAL
                    || rider.isVehicle()) return false;
        }
        for (var id : site.homes.keySet()) {
            if (level.getEntity(id) instanceof Pillager guard && guard.isAlive()
                    && guard.entityTags().contains("jeg_outpost_guard"))
                return OutpostVehicles.eligibleRide(site, guard, player, 96);
        }
        return false;
    }

    private static void visit(ServerLevel level, Site site, ServerPlayer player, VehicleEntity ride) {
        long now = level.getGameTime();
        Visit last = VISITS.put(ride, new Visit(site.center, player.getUUID(), now));
        if (last == null || !last.center.equals(site.center) || !last.pilot.equals(player.getUUID())
                || now - last.seen > Outposts.SCAN_INTERVAL) {
            level.playSound(null, ride.blockPosition(), SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.BLOCKS, 1F, 1.5F);
        }
    }

    private static boolean present(ServerLevel level, BlockPos pos) {
        return level.hasChunkAt(pos) && level.getBlockState(pos).is(Blocks.REDSTONE_LAMP);
    }

    private static void lamp(ServerLevel level, BlockPos pos, boolean traffic) {
        if (!present(level, pos)) return;
        var state = level.getBlockState(pos);
        if (state.getValue(RedstoneLampBlock.LIT) != traffic)
            level.setBlock(pos, state.setValue(RedstoneLampBlock.LIT, traffic), Block.UPDATE_CLIENTS);
        if (!traffic || !level.getBlockState(pos.above()).isAir()) return;
        double x = pos.getX() + .5, y = pos.getY() + 1.4, z = pos.getZ() + .5;
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, true, false, x, y, z, 2, .12, .1, .12, .01);
    }
}
