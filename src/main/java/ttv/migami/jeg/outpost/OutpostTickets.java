package ttv.migami.jeg.outpost;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class OutpostTickets {
    private static final double AIR_WAKE = 288.0D;
    private static final TicketType NEARBY = new TicketType(30, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION);

    static void register() {
        Registry.register(BuiltInRegistries.TICKET_TYPE, Reference.id("nearby_outpost"), NEARBY);
        ServerTickEvents.END_LEVEL_TICK.register(OutpostTickets::refresh);
    }

    // Renew every half second. After the last visitor leaves, only our nonpersistent ticket expires.
    private static void refresh(ServerLevel level) {
        if (level.getGameTime() % Outposts.SCAN_INTERVAL != 0 || level.players().isEmpty() || !Outposts.enabled(level)) return;
        for (var site : OutpostSites.get(level).all.values()) {
            if (site.variant == 0) continue;
            var coastal = site.profile.batteryLayout().filter(CoastalBatteryLayout::enclosed).isPresent()
                    ? site.profile.batteryBounds() : java.util.Optional.<AABB>empty();
            boolean wake = false;
            for (var player : level.players()) {
                boolean core = nearby(site, player, coastal.isPresent());
                boolean coast = coastal.isPresent() && player.isAlive() && !player.isSpectator()
                        && site.profile.batteryInRange(player.blockPosition(), OutpostDefences.MK42_RANGE);
                if (core || coast) {
                    wake = true;
                    coastal.ifPresent(bounds -> ticket(level, bounds));
                    break;
                }
                wake = wake || approaching(site, player);
                if (wake && coastal.isEmpty()) break;
            }
            // Warm the server only. Even a cache invalidation would reveal a hidden yard to the crew.
            if (wake) ticket(level, site.bounds());
        }
    }

    private static void ticket(ServerLevel level, AABB bounds) {
        int x = (int) bounds.minX >> 4;
        int z = (int) bounds.minZ >> 4;
        int dx = (((int) bounds.maxX - 1) >> 4) - x;
        int dz = (((int) bounds.maxZ - 1) >> 4) - z;
        // Radius two puts the ticket chunk at entity-ticking level. Cover the longer half-span too.
        var middle = new ChunkPos(x + dx / 2, z + dz / 2);
        level.getChunkSource().addTicketWithRadius(NEARBY, middle, 2 + (Math.max(dx, dz) + 1) / 2);
    }

    private static boolean nearby(OutpostSites.Site site, ServerPlayer player, boolean coastal) {
        if (!player.isAlive() || player.isSpectator()) return false;
        var pos = player.blockPosition();
        if (site.center.closerThan(pos, 80) || site.near(pos)) return true;
        // Keep the old flight thresholds for a separate coastal battery.
        if (!coastal || !(player.getRootVehicle() instanceof VehicleEntity ride) || !airborne(ride)) return false;
        if (site.variant != Outposts.AIRFIELD) return site.center.closerThan(ride.blockPosition(), 152);
        double reach = OutpostVehicles.FLAK_RANGE + 16;
        return site.bounds().distanceToSqr(ride.position()) <= reach * reach;
    }

    static boolean approaching(OutpostSites.Site site, ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getRootVehicle() instanceof VehicleEntity ride
                && site.center.closerThan(ride.blockPosition(), AIR_WAKE + 96)
                && airborne(ride) && site.bounds().distanceToSqr(ride.position()) <= AIR_WAKE * AIR_WAKE;
    }

    private static boolean airborne(VehicleEntity ride) {
        if (ride.onGround() || ride.isInWater() || !ride.isAlive() || ride.isWrecked()) return false;
        var type = ride.vehicleData().defaults().vehicleType();
        return type == VehicleType.AIRCRAFT || type == VehicleType.HELICOPTER;
    }
}
