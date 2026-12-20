package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.phys.AABB;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class OutpostPatrol {
    private static final Map<Site, OutpostPatrol> PATROLS = new WeakHashMap<>();
    private UUID member;
    private long next;
    private List<BlockPos> route;
    private int index;
    private boolean returning;
    private long deadline;
    private BlockPos destination;

    static OutpostPatrol current(Site site, Pillager guard) {
        var patrol = PATROLS.get(site);
        return patrol != null && guard.getUUID().equals(patrol.member) ? patrol : null;
    }

    private static final Map<Pillager, Long> HOMEWARD = new WeakHashMap<>();
    private static final int HOMEWARD_TICKS = 900;

    /** An alert ends the patrol: the walker heads back through the gate before it fights, so it never stays in the road. */
    private void standDown(Site site, Pillager guard, long now) {
        if (site.variant != Outposts.AIRFIELD) HOMEWARD.put(guard, now + HOMEWARD_TICKS);
        guard.getNavigation().stop();
        finish();
    }

    private static boolean outsideYard(BlockPos local) {
        return local.getZ() > 44 || local.getX() < 0 || local.getX() > 47 || local.getZ() < 0;
    }

    static boolean recalling(ServerLevel level, Site site, Pillager guard) {
        Long until = HOMEWARD.get(guard);
        if (until == null) return false;
        if (level.getGameTime() >= until || !outsideYard(OutpostGuards.local(site, guard.blockPosition()))) {
            HOMEWARD.remove(guard);
            return false;
        }
        if (guard.getTarget() != null) guard.setTarget(null);
        // Stay on the near edge of the opening and finish inside the yard. Stopping at z46
        // leaves the guard in the recall zone and repeatedly sends it back into exiting traffic.
        var local = OutpostGuards.local(site, guard.blockPosition());
        var gate = site.at(local.getX() < 24 ? 19 : 28, 1, 41);
        if (guard.getNavigation().isDone() || level.getGameTime() % 40 == 0)
            guard.getNavigation().moveTo(gate.getX() + .5, gate.getY(), gate.getZ() + .5, 1.25);
        return true;
    }

    static void pause(ServerLevel level, Site site) {
        var patrol = PATROLS.get(site);
        if (patrol == null) return;
        patrol.next = 0;
        if (patrol.member != null && level.getEntity(patrol.member) instanceof Pillager guard
                && !OutpostDrivers.assigned(site, guard) && guard.getTarget() == null) {
            guard.getNavigation().stop();
            patrol.recall();
        }
    }

    static void scan(ServerLevel level, Site site, long now) {
        if (!site.staffed || site.decorPending) return;
        var patrol = PATROLS.computeIfAbsent(site, key -> new OutpostPatrol());
        boolean busy = now < site.readyAt || now < site.alertUntil || now < site.attackedUntil
                || OutpostResponse.engaged(level, site) || !OutpostDrivers.status(site).isEmpty();
        if (patrol.member != null) {
            if (!(level.getEntity(patrol.member) instanceof Pillager guard) || !site.homes.containsKey(patrol.member)
                    || !available(site, guard)) {
                patrol.finish();
            } else if (now < site.alertUntil || OutpostResponse.engaged(level, site)
                    || !OutpostDrivers.status(site).isEmpty()) {
                patrol.standDown(site, guard, now);
            } else if (busy || guard.getTarget() != null) {
                patrol.recall();
            }
        } else if (busy) {
            patrol.next = 0;
        } else if (patrol.next == 0) {
            patrol.next = now + delay(level.getRandom());
        } else if (now >= patrol.next) {
            patrol.next = 0;
            patrol.depart(level, site);
        }
    }

    static int delay(RandomSource random) {
        return (180 + random.nextInt(181)) * 20;
    }

    private static boolean available(Site site, Pillager guard) {
        return guard.isAlive() && !guard.isNoAi() && !guard.isPassenger() && !guard.isVehicle()
                && guard.entityTags().contains(OutpostGuards.MARK)
                && !guard.entityTags().contains(OutpostDrivers.RIDING)
                && !guard.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG)
                && !OutpostDrivers.assigned(site, guard);
    }

    private void depart(ServerLevel level, Site site) {
        var candidates = new ArrayList<UUID>();
        int idle = 0;
        for (var entry : site.homes.entrySet()) {
            if (!(level.getEntity(entry.getKey()) instanceof Pillager guard) || !available(site, guard)
                    || guard.getTarget() != null || !guard.getNavigation().isDone()
                    || !entry.getValue().closerToCenterThan(guard.position(), 2)
                    || !level.isPositionEntityTicking(guard.blockPosition())) continue;
            idle++;
            if (OutpostGuards.local(site, entry.getValue()).getZ() >= 31) candidates.add(entry.getKey());
        }
        if (idle < 4 || candidates.isEmpty()) return;
        var random = level.getRandom();
        member = candidates.get(random.nextInt(candidates.size()));
        route = route(site, random.nextBoolean(), 3 + random.nextInt(3), random.nextBoolean());
        index = 0;
        returning = false;
        deadline = 0;
    }

    static List<BlockPos> route(Site site, boolean east, int margin, boolean circuit) {
        boolean airfield = site.variant == Outposts.AIRFIELD;
        int west = (airfield ? -16 : 0) - margin;
        int right = (airfield ? 63 : 47) + margin;
        int north = (airfield ? -32 : 0) - margin;
        int south = 47 + margin;
        int first = east ? right : west, other = east ? west : right;
        var points = new ArrayList<BlockPos>();
        points.add(site.at(25, 1, 34));
        points.add(site.at(25, 1, 42));
        points.add(site.at(24, 1, south));
        leg(points, site.at(first, 1, south));
        if (circuit) {
            leg(points, site.at(first, 1, north));
            leg(points, site.at(other, 1, north));
            leg(points, site.at(other, 1, south));
            leg(points, site.at(24, 1, south));
            points.add(points.get(1));
            points.add(points.getFirst());
        } else {
            leg(points, site.at(first, 1, 16));
            for (int i = points.size() - 2; i >= 0; i--) points.add(points.get(i));
        }
        return points;
    }

    private static void leg(List<BlockPos> points, BlockPos end) {
        var start = points.getLast();
        int steps = (start.distManhattan(end) + 9) / 10;
        for (int i = 1; i <= steps; i++) {
            points.add(start.offset((end.getX() - start.getX()) * i / steps, 0,
                    (end.getZ() - start.getZ()) * i / steps));
        }
    }

    private void recall() {
        if (returning) return;
        returning = true;
        if (index < route.size() / 2) {
            route = route.subList(0, index).reversed();
            index = 0;
        }
        deadline = 0;
    }

    private void finish() {
        member = null;
        route = null;
        next = 0;
    }

    private static BlockPos ground(ServerLevel level, BlockPos point) {
        if (!level.isPositionEntityTicking(point) || !level.getWorldBorder().isWithinBounds(point)) return null;
        for (int dy : new int[]{0, 1, -1, 2, -2}) {
            var feet = point.above(dy);
            var floor = feet.below();
            if (level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                    && level.getFluidState(feet).isEmpty() && level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                    && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) return feet;
        }
        return null;
    }

    boolean walk(ServerLevel level, Pillager guard) {
        var navigation = guard.getNavigation();
        long now = level.getGameTime();
        if (deadline != 0 && destination != null && destination.closerToCenterThan(guard.position(), 1.6)) {
            index++;
            deadline = 0;
        }
        if (index == route.size()) {
            finish();
            return false;
        }
        var point = route.get(index);
        if (deadline != 0 && now >= deadline) {
            navigation.stop();
            if (returning) {
                finish();
                return false;
            }
            recall();
            return true;
        }
        if (deadline == 0) deadline = now + 120;
        else if (!navigation.isDone() && destination != null && destination.equals(navigation.getTargetPos())) return true;
        destination = ground(level, point);
        if (destination == null || !OutpostVehicles.loadedBetween(level, guard.blockPosition(), destination)
                || !level.getEntitiesOfClass(VehicleEntity.class, new AABB(destination).inflate(1.5, 1, 1.5)).isEmpty()) {
            navigation.stop();
            return true;
        }
        var path = navigation.createPath(destination, 0);
        if (path == null || !path.canReach()) {
            navigation.stop();
            return true;
        }
        navigation.moveTo(path, returning ? 1.15 : 1.0);
        return true;
    }
}
