package ttv.migami.jeg.outpost;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class OutpostTickets {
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
            for (var player : level.players()) {
                if (!nearby(site, player)) continue;
                var bounds = site.bounds();
                int x = (int) bounds.minX >> 4;
                int z = (int) bounds.minZ >> 4;
                int dx = (((int) bounds.maxX - 1) >> 4) - x;
                int dz = (((int) bounds.maxZ - 1) >> 4) - z;
                // Radius two puts the ticket chunk at entity-ticking level. Cover the longer half-span too.
                var middle = new ChunkPos(x + dx / 2, z + dz / 2);
                level.getChunkSource().addTicketWithRadius(NEARBY, middle, 2 + (Math.max(dx, dz) + 1) / 2);
                break;
            }
        }
    }

    private static boolean nearby(OutpostSites.Site site, ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator()) return false;
        var pos = player.blockPosition();
        if (site.center.closerThan(pos, 80) || site.near(pos)) return true;
        if (!(player.getRootVehicle() instanceof VehicleEntity ride) || ride.onGround() || ride.isInWater()
                || !ride.isAlive() || ride.isWrecked()) return false;
        var type = ride.vehicleData().defaults().vehicleType();
        if (type != VehicleType.AIRCRAFT && type != VehicleType.HELICOPTER) return false;
        if (site.variant != Outposts.AIRFIELD) return site.center.closerThan(ride.blockPosition(), 152);
        // The roof guns are near opposite edges. Start loading before either enters flak range.
        double reach = OutpostVehicles.FLAK_RANGE + 16;
        return site.bounds().distanceToSqr(ride.position()) <= reach * reach;
    }
}
