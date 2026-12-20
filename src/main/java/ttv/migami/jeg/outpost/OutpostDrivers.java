package ttv.migami.jeg.outpost;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.SupportVehicleEntity;
import ttv.migami.jeg.vehicle.entity.Yx100Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

/** One short, straight yard manoeuvre per accepted alert. Server thread only. */
final class OutpostDrivers {
    record Bay(String key, int x, int z, int direction) {
        Vec3 home(Site site) {
            return site.at(x, 1, z).getBottomCenter();
        }
    }
    static final List<Bay> BAYS = List.of(new Bay("pickup_west", 6, 40, -1),
            new Bay("pickup_east", 14, 40, -1), new Bay("yx100", 34, 25, 1));
    // Keep the original FSV slot. A saved truck stays put until its next confirmed loss and restock.
    static final Bay EAST_TANK = new Bay("truck_east", 56, 28, 1);
    static final List<Bay> CLIFF_BAYS = List.of(new Bay("pickup_a", 36, 20, 1),
            new Bay("pickup_b", 43, 20, 1), new Bay("pad_vehicle", 56, 18, 1), new Bay("truck", 49, 10, 1));
    private static final List<Bay> AIRFIELD_BAYS = java.util.stream.Stream.concat(BAYS.stream(),
            java.util.stream.Stream.of(EAST_TANK)).toList();

    static List<Bay> bays(Site site) {
        return site.variant == Outposts.AIRFIELD ? AIRFIELD_BAYS : BAYS;
    }

    static boolean eligible(Bay bay, VehicleEntity vehicle) {
        return bay != EAST_TANK || vehicle instanceof Yx100Entity && vehicle.vehicleEnergy() > 0;
    }

    private static final Map<Site, Integer> NEXT = new WeakHashMap<>();
    private static final Map<Site, OutpostDrivers> ACTIVE = new HashMap<>();
    private static final Map<Pillager, Exit> EXITS = new WeakHashMap<>();
    private record Exit(Vec3 side, Vec3 lane, long until) {}
    private static final Set<Pillager> RECOVER = new HashSet<>();
    static final String RIDING = "jeg_outpost_driving";
    private static final double DISTANCE = 6.5;
    private static final int MAX_BLOCKED_TICKS = 60;
    private static final int MAX_TURNAROUND_BLOCKED_TICKS = 100;
    private enum Lane { CLEAR, OCCUPIED, UNSAFE }
    private enum Phase { WALK, OUT, HOLD, BACK, PARK }
    private final ServerLevel level;
    private final Site site;
    private final Bay bay;
    private final Pillager guard;
    private final VehicleEntity vehicle;
    private final Vec3 home, forward;
    private final long start;
    private Phase phase = Phase.WALK;
    private int stopped;
    private int blockedTicks;

    static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(OutpostDrivers::tick);
        OutpostDefences.register();
        ServerEntityEvents.ENTITY_UNLOAD.register(OutpostDrivers::unload);
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            // A saved passenger tree can be restored before all seats exist. Wait until end of tick.
            if (entity instanceof Pillager p && p.entityTags().contains(RIDING)) RECOVER.add(p);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            OutpostResponse.stop(server);
            for (var run : List.copyOf(ACTIVE.values())) if (run.level.getServer() == server) run.release();
            RECOVER.removeIf(p -> p.level().getServer() == server);
        });
    }

    static void unload(Entity entity, ServerLevel level) {
        OutpostResponse.unload(entity);
        if (entity instanceof Pillager p) {
            RECOVER.remove(p);
            EXITS.remove(p);
        }
        if (ACTIVE.isEmpty() || !(entity instanceof Pillager || entity instanceof VehicleEntity)) return;
        for (var run : List.copyOf(ACTIVE.values())) {
            if (entity == run.vehicle || entity == run.guard) run.release();
        }
    }

    private static void tick(ServerLevel level) {
        if (!RECOVER.isEmpty()) {
            for (Pillager p : List.copyOf(RECOVER)) {
                if (p.level() != level) continue;
                RECOVER.remove(p);
                if (p.getVehicle() instanceof VehicleEntity v && v.entityTags().contains("jeg_outpost_vehicle"))
                    p.stopRiding();
                p.removeTag(RIDING);
            }
        }
        OutpostResponse.advance(level);
        if (ACTIVE.isEmpty()) return;
        for (var run : List.copyOf(ACTIVE.values()))
            if (run.level == level && !run.step()) run.release();
    }

    static boolean reserved(Pillager guard, VehicleEntity vehicle) {
        return OutpostResponse.reserved(guard, vehicle) || OutpostDefences.reserved(guard, vehicle)
                || ACTIVE.values().stream().anyMatch(run -> run.guard == guard && run.vehicle == vehicle);
    }

    static boolean inDrill(Pillager guard) {
        return ACTIVE.values().stream().anyMatch(run -> run.guard == guard);
    }

    static void endDrill(Site site) {
        var run = ACTIVE.get(site);
        if (run != null) run.release();
    }

    static boolean assigned(Site site, Pillager guard) {
        var run = ACTIVE.get(site);
        return run != null && run.guard == guard || OutpostResponse.assigned(guard);
    }

    static VehicleEntity drillVehicle(Site site) {
        var run = ACTIVE.get(site);
        return run != null && run.phase != Phase.WALK ? run.vehicle : null;
    }

    static String status(Site site) {
        var run = ACTIVE.get(site);
        return run == null ? OutpostResponse.status(site) : " | " + run.bay.key + " " + run.phase;
    }

    static void dispatch(ServerLevel level, Site site) {
        if (site.variant == Outposts.CLIFF) return;
        if (site.variant == 0 || !site.staffed || OutpostRepair.get(level).defeated(site) || ACTIVE.containsKey(site) || !Outposts.enabled(level)
                || !OutpostSites.get(level).loaded.contains(site) || OutpostResponse.engaged(level, site)) return;
        var bays = bays(site);
        int first = NEXT.getOrDefault(site, 0);
        for (int n = 0; n < bays.size(); n++) {
            int index = (first + n) % bays.size();
            Bay bay = bays.get(index);
            var id = site.assets.get(bay.key);
            if (id == null || !(level.getEntity(id) instanceof VehicleEntity v) || v.isVehicle() || !eligible(bay, v)) continue;
            Pillager guard = site.homes.keySet().stream().map(level::getEntity)
                    .filter(Pillager.class::isInstance).map(Pillager.class::cast)
                    .filter(p -> p.isAlive() && p.entityTags().contains("jeg_outpost_guard") && !p.isPassenger()
                            && !p.isVehicle() && !p.isNoAi() && !p.entityTags().contains(RIDING)
                            && !OutpostResponse.assigned(p) && site.center.closerThan(p.blockPosition(), 32))
                    .min(Comparator.comparingDouble(p -> p.distanceToSqr(v))).orElse(null);
            if (guard == null) return;
            var run = new OutpostDrivers(level, site, bay, guard, v);
            if (!run.parked() || run.checkLane() != Lane.CLEAR) continue;
            guard.setTarget(null);
            guard.getNavigation().stop();
            ACTIVE.put(site, run);
            NEXT.put(site, (index + 1) % bays.size());
            return;
        }
    }

    private OutpostDrivers(ServerLevel level, Site site, Bay bay, Pillager guard, VehicleEntity vehicle) {
        this.level = level;
        this.site = site;
        this.bay = bay;
        this.guard = guard;
        this.vehicle = vehicle;
        start = level.getGameTime();
        home = bay.home(site);
        forward = Vec3.atBottomCenterOf(site.at(bay.x, 1, bay.z + bay.direction)).subtract(home);
    }

    private boolean parked() {
        return vehicle.position().subtract(home).horizontalDistance() < 0.45
                && vehicle.getDeltaMovement().horizontalDistance() < 0.01;
    }

    private Lane checkLane() {
        if (!guard.isAlive() || !vehicle.isAlive() || guard.isNoAi() || guard.isVehicle()
                || guard.level() != level || vehicle.level() != level
                || !site.homes.containsKey(guard.getUUID()) || !guard.entityTags().contains("jeg_outpost_guard")
                || !vehicle.getUUID().equals(site.assets.get(bay.key)) || !vehicle.entityTags().contains("jeg_outpost_vehicle")
                || vehicle.isWrecked() || vehicle.isPassenger() || vehicle.isSlung() || !vehicle.onGround()
                || vehicle instanceof SupportVehicleEntity truck && truck.towedEntityId() >= 0
                || !level.isPositionEntityTicking(guard.blockPosition()) || !level.isPositionEntityTicking(vehicle.blockPosition())
                || Math.abs(vehicle.getBoundingBox().minY - home.y) > 0.15
                || Math.abs(Mth.wrapDegrees(vehicle.getYRot() - site.rotation.ordinal() * 90F
                        - (bay.direction < 0 ? 180F : 0F))) > 1) return Lane.UNSAFE;

        Vec3 offset = vehicle.position().subtract(home);
        double along = offset.dot(forward);
        if (along < -0.45 || along > 7 || offset.subtract(forward.scale(along)).horizontalDistance() > 0.35)
            return Lane.UNSAFE;
        // Check the whole swept hull before boarding and on each tick, including the return path.
        AABB box = vehicle.getBoundingBox().move(forward.scale(-Math.max(0, along)))
                .expandTowards(forward.scale(7 - Math.min(0, along)));
        return checkSweep(level, vehicle, guard, box, home.y);
    }

    static boolean clearReverse(ServerLevel level, Site site, VehicleEntity vehicle, Pillager guard) {
        Vec3 home = EAST_TANK.home(site);
        Vec3 offset = vehicle.position().subtract(home);
        float yaw = site.rotation.ordinal() * 90F;
        Vec3 forward = OutpostPursuit.heading(yaw);
        double along = offset.dot(forward);
        if (along < 0 || offset.subtract(forward.scale(along)).horizontalDistance() > .25
                || Math.abs(Mth.wrapDegrees(vehicle.getYRot() - yaw)) > .25
                || Math.abs(vehicle.getBoundingBox().minY - home.y) > .15) return false;
        var box = vehicle.getBoundingBox().expandTowards(forward.scale(-along));
        return checkSweep(level, vehicle, guard, box, home.y) == Lane.CLEAR;
    }

    private static Lane checkSweep(ServerLevel level, VehicleEntity vehicle, Pillager guard, AABB hull, double floor) {
        AABB box = hull.inflate(0.12, 0, 0.12).deflate(0, 0.01, 0);
        BlockPos low = BlockPos.containing(box.minX, floor - 1, box.minZ);
        BlockPos high = BlockPos.containing(box.maxX, floor - 1, box.maxZ);
        if (!level.hasChunksAt(low, high) || !level.getWorldBorder().isWithinBounds(box)
                || !level.noBlockCollision(vehicle, box)) return Lane.UNSAFE;
        for (var pos : BlockPos.betweenClosed(low, high)) {
            if (!level.getBlockState(pos).isCollisionShapeFullBlock(level, pos)) return Lane.UNSAFE;
        }
        return level.getEntities(vehicle, box, e -> e != guard && e.isAlive() && !e.isSpectator()).isEmpty()
                ? Lane.CLEAR : Lane.OCCUPIED;
    }

    private boolean guardInHull() {
        var box = vehicle.getBoundingBox().inflate(0.8, 0.5, 0.8);
        for (var id : site.homes.keySet())
            if (level.getEntity(id) instanceof Pillager g && g != guard && !g.isPassenger() && g.isAlive()
                    && box.intersects(g.getBoundingBox())) return true;
        return false;
    }

    private boolean step() {
        long now = level.getGameTime();
        if (now >= site.alertUntil || now - start > 550 || guard.getTarget() != null
                || !OutpostSites.get(level).loaded.contains(site)
                || !Outposts.enabled(level)) return false;
        Lane lane = checkLane();
        if (lane == Lane.UNSAFE) return false;
        if (phase == Phase.WALK) {
            if (lane != Lane.CLEAR) return false;
            if (now - start > 180 || guard.isPassenger() || vehicle.isVehicle() || !parked()) return false;
            if (vehicle.getBoundingBox().distanceToSqr(guard.position()) > 3.24 || !guard.hasLineOfSight(vehicle)) {
                if ((now - start) % 15 == 1) {
                    // Vanilla pathfinding sees the floor through parked vehicles. Walk around the east bay.
                    Vec3 aisle = Vec3.atBottomCenterOf(site.at(10, 1, 34));
                    Vec3 east = Vec3.atBottomCenterOf(site.at(11, 1, 34)).subtract(aisle);
                    if (bay.x == 6 && guard.position().subtract(aisle).dot(east) > 1.5)
                        guard.getNavigation().moveTo(aisle.x, aisle.y, aisle.z, 1.1);
                    else guard.getNavigation().moveTo(vehicle, 1.1);
                }
                return true;
            }
            guard.getNavigation().stop();
            if (guardInHull()) return true;
            if (!vehicle.boardOutpostDriver(guard)) return false;
            guard.addTag(RIDING);
            phase = Phase.OUT;
        }
        if (vehicle.getControllingPassenger() != guard || vehicle.getPassengers().size() != 1) return false;
        // Only a seated driver can wait. Keep the phase and the original alert deadline.
        if (lane == Lane.OCCUPIED) {
            int limit = phase == Phase.HOLD ? MAX_TURNAROUND_BLOCKED_TICKS : MAX_BLOCKED_TICKS;
            if (++blockedTicks > limit) return false;
            drive(false, false);
            return true;
        }
        blockedTicks = 0;
        if (phase != Phase.PARK && (now - start) % 20 == 0)
            OutpostVehicles.defendMounted(level, site, guard);
        double progress = vehicle.position().subtract(home).dot(forward);
        double speed = vehicle.getDeltaMovement().horizontalDistance();
        if (phase == Phase.OUT && progress >= DISTANCE - 0.18) phase = Phase.HOLD;
        if (phase == Phase.BACK && progress <= 0.18) phase = Phase.PARK;
        if (phase == Phase.HOLD || phase == Phase.PARK) {
            if (speed < 0.005 && ++stopped >= 14) {
                if (phase == Phase.PARK) return false;
                phase = Phase.BACK;
                stopped = 0;
            }
        }
        double remaining = phase == Phase.OUT ? DISTANCE - progress : progress;
        // Pulse throttle at low speed, and slow down before each end of the lane.
        boolean throttle = speed < (remaining < 1 ? 0.035 : 0.085);
        drive(phase == Phase.OUT && throttle, phase == Phase.BACK && throttle);
        return true;
    }

    private void drive(boolean out, boolean back) {
        throttle(vehicle, out, back);
    }

    private static void throttle(VehicleEntity vehicle, boolean out, boolean back) {
        vehicle.setAiVehicleInput(new VehicleInput(out, back, false, false, !out && !back,
                false, false, false, false, false, false, false, -1, false, false, 0, 0));
    }

    static final class CliffDrive {
        // Leave room for the swept hull of the widest vehicle ahead of the gate pillars at z71.
        private static final double STOP_Z = 66;
        private final Bay bay;
        private final Vec3 home, south, east;
        private final float yaw;
        private int blocked, parked;

        CliffDrive(Site site, Bay bay) {
            this.bay = bay;
            home = bay.home(site);
            south = site.at(bay.x, 1, bay.z + 1).getBottomCenter().subtract(home);
            east = new Vec3(south.z, 0, -south.x);
            yaw = site.rotation.ordinal() * 90;
        }

        private double lane(double z) {
            double portal = bay.key.equals("pickup_a") ? 39 : bay.x;
            double shift = Mth.clamp((z - 20) / 6, 0, 1);
            double merge = Mth.clamp((z - 41) / 21, 0, 1);
            return bay.x + (portal - bay.x) * shift * shift * (3 - 2 * shift)
                    + (47.5 - portal) * merge * merge * (3 - 2 * merge);
        }

        boolean tick(ServerLevel level, VehicleEntity vehicle, Pillager guard, boolean back) {
            Vec3 offset = vehicle.position().subtract(home);
            double z = bay.z + offset.dot(south);
            double x = bay.x + offset.dot(east);
            double remaining = back ? z - bay.z : STOP_Z - z;
            double speed = vehicle.getDeltaMovement().horizontalDistance();
            double step = (back ? -1 : 1) * Mth.clamp(remaining, .5, 1.6);
            float target = yaw - (float) Math.toDegrees(Math.atan((lane(z + step) - x) / step));
            if (remaining < .45) target = yaw;
            float error = vehicle.turnAiVehicleYawToward(target, 4);
            var ahead = OutpostPursuit.heading(vehicle.getYRot()).scale(back ? -1 : 1);
            var hull = vehicle.getBoundingBox();
            var sweep = hull.deflate(.04).expandTowards(ahead.scale(1 + 5 * speed));
            var front = BlockPos.containing(vehicle.position().add(ahead.scale(2))).atY((int) home.y - 1);
            boolean unsafe = !level.isPositionEntityTicking(front) || !level.getBlockState(front).blocksMotion()
                    || level.getBlockCollisions(vehicle, sweep).iterator().hasNext()
                    || !level.getEntities(vehicle, sweep.inflate(.22, 0, .22), e -> e != guard && e.isAlive()
                    && !e.isSpectator() && (e instanceof VehicleEntity || e instanceof net.minecraft.world.entity.LivingEntity)).isEmpty();
            if (unsafe || remaining <= .16 || Math.abs(error) > 10) {
                throttle(vehicle, false, false);
                if (back && remaining <= .16 && speed < .005 && Math.abs(error) < 2) return ++parked < 8;
                // A blocked advance requests reverse. The return has its own deadline in OutpostResponse.
                if (!back && unsafe && ++blocked > 120) return false;
                return true;
            }
            blocked = 0;
            boolean accelerate = speed < (remaining < 1 ? .04 : .16);
            throttle(vehicle, !back && accelerate, back && accelerate);
            return true;
        }

        boolean atGate(VehicleEntity vehicle) {
            return vehicle.position().subtract(home).dot(south) + bay.z >= STOP_Z - .2;
        }
    }

    // Vanilla paths account for blocks but can cut diagonally through a parked hull.
    // Walk out on the actual dismount side. A central rear exit needs a lateral leg first.
    private void planExit() {
        Vec3 across = new Vec3(forward.z, 0, -forward.x);
        Vec3 offset = guard.position().subtract(home);
        double lateral = offset.dot(across);
        double along = offset.dot(forward);
        if (along >= 5.5 || offset.horizontalDistance() > 8) return;
        double width = bay.direction < 0 ? 2 : 3;
        Vec3 edge = home.add(across.scale(lateral > 0.25 ? width : -width));
        Vec3 side = edge.add(forward.scale(along));
        EXITS.put(guard, new Exit(side, edge.add(forward.scale(6)), level.getGameTime() + 120));
    }

    static boolean clearBay(ServerLevel level, Pillager guard) {
        Exit exit = EXITS.get(guard);
        if (exit == null) return false;
        if (guard.getTarget() != null || guard.isPassenger() || level.getGameTime() >= exit.until
                || guard.position().distanceToSqr(exit.lane) < 1) {
            EXITS.remove(guard);
            return false;
        }
        if (exit.side != null) {
            // Keep the fractional dismount position along the hull until clear of its corner.
            guard.getNavigation().stop();
            if (guard.position().subtract(exit.side).horizontalDistance() > 0.3) {
                guard.getMoveControl().setWantedPosition(exit.side.x, guard.getY(), exit.side.z, 1.1);
                return true;
            }
            exit = new Exit(null, exit.lane, exit.until);
            EXITS.put(guard, exit);
        }
        Vec3 goal = exit.lane;
        if (guard.getNavigation().isDone() || level.getGameTime() % 10 == 0)
            guard.getNavigation().moveTo(goal.x, goal.y, goal.z, 1.1);
        return true;
    }

    private void release() {
        ACTIVE.remove(site);
        if (phase == Phase.WALK) {
            if (!guard.isPassenger() && guard.getTarget() == null) guard.getNavigation().stop();
        } else if (guard.getVehicle() == vehicle) {
            if (vehicle.getControllingPassenger() == guard) vehicle.setAiVehicleInput(VehicleInput.EMPTY);
            guard.stopRiding();
            if (guard.isAlive() && vehicle.isAlive() && parked() && guard.getTarget() == null)
                planExit();
        }
        guard.removeTag(RIDING);
    }
}
