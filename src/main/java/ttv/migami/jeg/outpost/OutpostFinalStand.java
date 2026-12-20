package ttv.migami.jeg.outpost;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.illager.Pillager;
import ttv.migami.jeg.outpost.OutpostRepairData.Job;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class OutpostFinalStand {
    static final String MARK = "jeg_outpost_final_stand";
    private static final int BURST = 4;
    private static final int WINDOW = 160;

    private OutpostFinalStand() {}

    static void begin(ServerLevel level, Site site, Job job) {
        OutpostDrivers.endDrill(site);
        if (!OutpostGuards.canSpawn(level) || !Outposts.enabled(level)) return;
        job.waveRemaining = 3 * OutpostGuards.posts(site).size();
        job.waveNext = level.getGameTime();
        job.waveEnd = job.waveNext + WINDOW;
    }

    static boolean inRange(Site site, ServerPlayer player) {
        if (!player.isAlive() || player.isCreative() || player.isSpectator() || player.isInvisible()) return false;
        var pos = player.getRootVehicle().blockPosition();
        if (site.near(pos) || site.within(pos, 128)) return true;
        return site.variant == Outposts.AIRFIELD && player.getRootVehicle() instanceof VehicleEntity ride
                && (site.at(-12, 12, 2).closerToCenterThan(ride.position(), OutpostVehicles.FLAK_RANGE)
                || site.at(60, 12, 2).closerToCenterThan(ride.position(), OutpostVehicles.FLAK_RANGE));
    }

    static boolean hostile(Site site, Pillager actor, ServerPlayer player) {
        if (!inRange(site, player) || !OutpostVehicles.hostile(actor, player) || !actor.canAttack(player)) return false;
        if (!player.isPassenger()) return true;
        if (!(player.getVehicle() instanceof VehicleEntity ride)) return false;
        if (site.within(ride.blockPosition(), 128)) return OutpostVehicles.eligibleRide(site, actor, player, 128);
        return OutpostVehicles.hostileAircraft(player.level(), actor, ride);
    }

    private static boolean attackers(ServerLevel level, Site site) {
        for (var id : site.homes.keySet()) {
            if (level.getEntity(id) instanceof Pillager guard && guard.isAlive())
                return level.players().stream().anyMatch(p -> hostile(site, guard, p));
        }
        return level.players().stream().anyMatch(p -> inRange(site, p));
    }

    static boolean service(ServerLevel level, Site site, Job job, long now) {
        if (now >= job.waveEnd || !OutpostGuards.canSpawn(level) || !Outposts.enabled(level)) {
            job.waveRemaining = 0;
            return true;
        }
        if (now < job.waveNext) return false;
        job.waveNext = now + Outposts.SCAN_INTERVAL;
        if (!OutpostSites.get(level).loaded.contains(site) || !level.isPositionEntityTicking(site.center)
                || !attackers(level, site)) return true;

        var posts = OutpostGuards.posts(site);
        int total = 3 * posts.size();
        int first = total - job.waveRemaining + (site.variant == Outposts.AIRFIELD ? 4 : 0);
        int spawned = 0;
        for (int attempt = 0; attempt < posts.size() && spawned < BURST && job.waveRemaining > 0; attempt++) {
            int slot = total - job.waveRemaining;
            BlockPos home = posts.get((first + attempt) % posts.size());
            if (!level.isPositionEntityTicking(home)) continue;
            BlockPos pos = OutpostGuards.freePost(level, home) ? home : OutpostGuards.sparePost(level, home);
            if (pos == null || !level.isPositionEntityTicking(pos)
                    || !OutpostGuards.spawn(level, site, pos, pos, slot, true)) continue;
            if (job.waveRemaining == total) {
                if (site.variant == Outposts.AIRFIELD) OutpostHelicopter.renewAlert(level, site);
                site.readyAt = 0;
                OutpostGuards.raiseAlarm(level, site);
            }
            job.waveRemaining--;
            spawned++;
        }
        if (spawned > 0) {
            OutpostSites.get(level).setDirty();
            OutpostResponse.scan(level, site);
        }
        return true;
    }

    static void reset(ServerLevel level, Site site) {
        var sites = OutpostSites.get(level);
        for (var id : site.responders) {
            site.homes.remove(id);
            sites.guards.remove(id);
            if (level.getEntity(id) instanceof Pillager guard) OutpostResponse.retire(guard);
        }
        site.responders.clear();
        site.alertUntil = site.readyAt = site.attackedUntil = 0;
        site.attacker = null;
        site.recruitAttempts = 0;
        site.staffAttempts = 0;
        site.nextStaffAttempt = 0;
        site.staffed = site.expandedRoster = false;
        sites.setDirty();
    }
}
