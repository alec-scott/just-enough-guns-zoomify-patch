package ttv.migami.jeg.outpost;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.illager.Pillager;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostReinforcements {
    private static final int MAX_ATTEMPTS = 6;

    private OutpostReinforcements() {}

    static void checkRoster(ServerLevel level, Site site) {
        if (site.rosterChecked || site.variant == 0 || !site.staffed || !site.expandedRoster) return;
        site.rosterChecked = true;
        if (OutpostRepair.get(level).defeated(site)) return;
        boolean changed = false;
        // An unoccupied bunker post may still await its first spawn. Deaths persist explicit vacancies.
        var deferred = site.profile.batteryLayout().filter(CoastalBatteryLayout::enclosed)
                .flatMap(layout -> site.profile.batteryGuardHome());
        for (var home : OutpostGuards.posts(site)) {
            if (deferred.filter(home::equals).isPresent()) continue;
            if (!site.homes.containsValue(home)) changed |= site.vacancies.add(home);
        }
        if (changed) OutpostReplacements.activity(level, site);
    }

    static void died(ServerLevel level, Pillager guard) {
        var sites = OutpostSites.get(level);
        var id = guard.getUUID();
        var site = sites.guards.remove(id);
        if (site == null) return;
        var home = site.homes.remove(id);
        sites.setDirty();
        if (site.responders.remove(id) || home == null || OutpostRepair.get(level).defeated(site)) return;
        site.vacancies.add(home);
        OutpostReplacements.activity(level, site);
    }

    static void service(ServerLevel level, Site site, long now) {
        if (!site.staffed || site.vacancies.isEmpty() || site.recruitAttempts >= MAX_ATTEMPTS
                || now < site.nextStaffAttempt || !Outposts.enabled(level)
                || !OutpostSites.get(level).loaded.contains(site) || !level.isPositionEntityTicking(site.center)
                || !OutpostGuards.nearby(level, site)) return;
        var posts = OutpostGuards.posts(site);
        site.nextStaffAttempt = now + 100;
        boolean attempted = false;
        for (int slot = 0; slot < posts.size(); slot++) {
            if (site.homes.size() >= posts.size()) break;
            var home = posts.get(slot);
            if (!site.vacancies.contains(home) || site.homes.containsValue(home)
                    || !level.isPositionEntityTicking(home)) continue;
            attempted = true;
            var pos = OutpostGuards.freePost(level, home) ? home : OutpostGuards.sparePost(level, home);
            if (pos != null && level.isPositionEntityTicking(pos)
                    && OutpostGuards.spawn(level, site, home, pos, slot, false)) {
                site.vacancies.remove(home);
            }
        }
        if (attempted) {
            site.recruitAttempts = site.vacancies.isEmpty() ? 0 : site.recruitAttempts + 1;
            OutpostSites.get(level).setDirty();
        }
    }
}
