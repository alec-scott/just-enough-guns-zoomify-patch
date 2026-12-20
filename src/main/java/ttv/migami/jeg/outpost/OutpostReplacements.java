package ttv.migami.jeg.outpost;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;
import ttv.migami.jeg.vehicle.entity.SentryEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleSoundHelper;

/** Server-side events only. Absence from the level's entity lookup is never a loss. */
public final class OutpostReplacements {
    static final int QUIET = 6000;
    private static final Map<VehicleEntity, Vec3> BOARDING = new WeakHashMap<>();

    private OutpostReplacements() {}

    static void loaded(VehicleEntity vehicle) {
        // Recover positive evidence in older saves, including guns taken before this feature.
        if (vehicle instanceof FlakCannonEntity gun && !gun.outpostOwned()
                || vehicle instanceof SentryEntity sentry && !sentry.outpostOwned()
                || vehicle instanceof ttv.migami.jeg.vehicle.entity.Mk42Entity gun && !gun.outpostOwned()) lost(vehicle, true);
        else if (vehicle.isWrecked()) lost(vehicle, false);
    }

    public static void driver(VehicleEntity vehicle, boolean leaving) {
        if (!(vehicle.getControllingPassenger() instanceof ServerPlayer player) || vehicle.isWrecked()) {
            BOARDING.remove(vehicle);
            return;
        }
        // Sitting in the driver's seat is temporary. Taking the vehicle away transfers ownership.
        var level = player.level();
        var site = OutpostSites.get(level).eventOwner(vehicle.getUUID());
        if (site == null) {
            BOARDING.remove(vehicle);
            return;
        }
        Vec3 start = BOARDING.computeIfAbsent(vehicle, v -> v.position());
        if (vehicle.position().distanceToSqr(start) >= 16) {
            recordLoss(level, site, vehicle.getUUID(), true);
            vehicle.removeTag("jeg_outpost_vehicle");
            BOARDING.remove(vehicle);
        } else if (leaving) BOARDING.remove(vehicle);
    }

    /** An intact helicopter left off its pad by a dead pilot becomes a capturable prize and its slot is replaced. */
    static void strand(VehicleEntity heli) {
        lost(heli, true);
        heli.removeTag("jeg_outpost_vehicle");
    }

    public static void lost(VehicleEntity vehicle, boolean captured) {
        if (!(vehicle.level() instanceof ServerLevel level)) return;
        var site = OutpostSites.get(level).eventOwner(vehicle.getUUID());
        if (site != null) recordLoss(level, site, vehicle.getUUID(), captured);
    }

    private static void recordLoss(ServerLevel level, Site site, UUID id, boolean captured) {
        var repair = OutpostRepair.get(level);
        if (repair == null || site.lostAssets.containsKey(id) || repair.defeated(site)) return;
        site.lostAssets.put(id, captured);
        OutpostSites.get(level).setDirty();
        activity(level, site);
    }

    public static void contact(VehicleEntity vehicle) {
        if (!(vehicle.level() instanceof ServerLevel level) || OutpostRepair.get(level) == null) return;
        var site = OutpostSites.get(level).eventOwner(vehicle.getUUID());
        if (site != null && !site.lostAssets.containsKey(vehicle.getUUID())) activity(level, site);
    }

    static void activity(ServerLevel level, Site site) {
        if (site.lostAssets.isEmpty() && site.vacancies.isEmpty()) return;
        long deadline = level.getGameTime() + QUIET;
        if (site.replaceAfter != deadline || site.recruitAttempts != 0) {
            site.recruitAttempts = 0;
            site.replaceAfter = deadline;
            OutpostSites.get(level).setDirty();
        }
    }

    // Even with its garrison gone a yard occupied by hostile players isn't quiet.
    private static boolean intrusion(Site site, ServerPlayer player) {
        if (!player.isAlive() || player.isCreative() || player.isSpectator() || player.isInvisible()) return false;
        if (site.center.distSqr(player.blockPosition()) <= 64 * 64) return true;
        if (!(player.getRootVehicle() instanceof VehicleEntity ride) || ride.isWrecked()
                || ride.onGround() || ride.isInWater() || !VehicleSoundHelper.isAircraft(ride)) return false;
        if (site.center.distSqr(ride.blockPosition()) <= 128 * 128) return true;
        return site.variant == Outposts.AIRFIELD
                && (site.at(-12, 12, 2).closerToCenterThan(ride.position(), OutpostVehicles.FLAK_RANGE)
                || site.at(60, 12, 2).closerToCenterThan(ride.position(), OutpostVehicles.FLAK_RANGE));
    }

    static void scan(ServerLevel level, Site site) {
        if (site.lostAssets.isEmpty() && site.vacancies.isEmpty()) return;
        if (engaged(level, site, level.getGameTime())) activity(level, site);
    }

    static boolean engaged(ServerLevel level, Site site, long now) {
        if (now < site.alertUntil || now < site.attackedUntil || OutpostResponse.engaged(level, site)) return true;
        for (var id : site.homes.keySet()) {
            if (level.getEntity(id) instanceof Pillager guard
                    && guard.isAlive() && guard.getTarget() instanceof ServerPlayer target
                    && OutpostVehicles.hostile(guard, target)) return true;
        }
        for (var player : level.players()) {
            if (intrusion(site, player)) return true;
        }
        return false;
    }

    static void service(ServerLevel level, Site site, long now) {
        if (site.lostAssets.isEmpty() && site.vacancies.isEmpty()) return;
        if (now < site.replaceAfter || now < site.nextReplacementAttempt || !OutpostGuards.canSpawn(level)) return;
        if (OutpostRepair.get(level).defeated(site)) return;
        if (engaged(level, site, now)) {
            activity(level, site);
            return;
        }
        OutpostReinforcements.service(level, site, now);
        if (site.lostAssets.isEmpty()) return;
        site.nextReplacementAttempt = now + 20;
        OutpostVehicles.replace(level, site);
    }
}
