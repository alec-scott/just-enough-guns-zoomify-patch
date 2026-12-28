package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.mixin.MobAccessor;
import ttv.migami.jeg.outpost.OutpostDrivers.Bay;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.entity.SupportVehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

final class OutpostResponse extends Goal {
    private static final int MAX_CANDIDATES = 16;
    private static final int STALLED_TICKS = 160;
    private static final int RETRY_DRIVE_TICKS = 80;
    private static final int RETURN_TICKS = 400;
    private static final int FIELD_RETURN_TICKS = 1800;
    private static final Map<Pillager, OutpostResponse> ACTIVE = new HashMap<>();
    private record Retry(long after, java.util.UUID vehicle, long avoidUntil) {}
    private static final Map<Pillager, Retry> RETRY = new WeakHashMap<>();
    private static final Map<VehicleEntity, Long> RETRY_VEHICLE_AT = new WeakHashMap<>();
    private static final VehicleInput BRAKE = new VehicleInput(false, false, false, false, true,
            false, false, false, false, false, false, false, -1, false, false, 0, 0);
    private static final VehicleInput REVERSE = new VehicleInput(false, true, false, false, false,
            false, false, false, false, false, false, false, -1, false, false, 0, 0);
    private record Pair(Pillager driver, VehicleEntity vehicle, Bay bay, ServerPlayer player) {}
    private enum Phase { WALK, PURSUE, HOLD, RETURN }

    private final ServerLevel level;
    private final Site site;
    private final Pillager driver;
    private final VehicleEntity vehicle;
    private final Bay bay;
    private final long start;
    private OutpostHelicopter flight;
    private OutpostDrivers.CliffDrive cliffDrive;
    private boolean retiring;
    private OutpostPursuit pursuit;
    /** A lane drive paused by HOLD. A fresh planner cannot rejoin the lane away from the bay, so this one resumes. */
    private OutpostPursuit heldLane;
    private ServerPlayer player;
    private Phase phase = Phase.WALK;
    private long retryDrive;
    private long lastContact;
    private long returnUntil;
    private long nextResponse;
    private Vec3 lastStep;
    private long lastMoved;
    private int queueTicks, holdTicks;

    private OutpostResponse(ServerLevel level, Site site, Pair pair) {
        this.level = level;
        this.site = site;
        driver = pair.driver;
        vehicle = pair.vehicle;
        bay = pair.bay;
        player = pair.player;
        start = lastMoved = level.getGameTime();
        lastStep = driver.position();
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return ACTIVE.get(driver) == this;
    }

    static boolean assigned(Pillager driver) {
        return ACTIVE.containsKey(driver);
    }

    private static final Map<Pillager, Long> YIELD_NAV = new WeakHashMap<>();

    private static boolean inZone(VehicleEntity vehicle, double x, double z, double margin) {
        Vec3 offset = new Vec3(x - vehicle.getX(), 0, z - vehicle.getZ());
        Vec3 forward = OutpostPursuit.heading(vehicle.getYRot());
        var hull = vehicle.getBoundingBox();
        // The turret swings off centre during a turn. Leave walking room at the actual corners
        // as well as the projected path along the chassis heading.
        double buffer = 2 + margin;
        if (x >= hull.minX - buffer && x <= hull.maxX + buffer
                && z >= hull.minZ - buffer && z <= hull.maxZ + buffer) return true;
        double radius = Math.max(hull.getXsize(), hull.getZsize()) / 2;
        if (offset.horizontalDistance() < radius + 2 + margin) return true;
        double reach = radius * 0.8 + 1.9 + margin;
        double along = offset.dot(forward), lateral = offset.x * -forward.z + offset.z * forward.x;
        return along >= -(radius + 3.5 + margin) && along <= radius + 7 + margin && Math.abs(lateral) < reach;
    }

    private static boolean nearLane(Site site, double x, double z) {
        for (var run : ACTIVE.values())
            if (run.site == site && run.pursuit != null && run.pursuit.laneClearance(x, z) < 3.8) return true;
        return false;
    }

    /** A guard on foot never stays in the swept space of a moving or waiting yard vehicle: it walks to the nearest spot clear of every one. */
    static boolean clearTraffic(Site site, Pillager guard) {
        if (guard.isPassenger() || !(guard.level() instanceof ServerLevel level)) return false;
        var vehicles = movers(site, guard);
        VehicleEntity threat = null;
        for (VehicleEntity vehicle : vehicles) {
            if (vehicle.distanceToSqr(guard) > 144) continue;
            if (inZone(vehicle, guard.getX(), guard.getZ(), 0)) {
                threat = vehicle;
                break;
            }
        }
        if (threat == null) return false;
        long now = level.getGameTime();
        var last = YIELD_NAV.get(guard);
        if (last != null && now - last < 6 && !guard.getNavigation().isDone()) return true;
        YIELD_NAV.put(guard, now);
        double away = Math.atan2(guard.getZ() - threat.getZ(), guard.getX() - threat.getX());
        int tries = 0;
        for (double radius : new double[]{4, 6, 8, 10, 13}) {
            for (int k = 0; k < 16 && tries < 10; k++) {
                double angle = away + (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * Math.PI / 8;
                double x = guard.getX() + Math.cos(angle) * radius, z = guard.getZ() + Math.sin(angle) * radius;
                boolean clear = !nearLane(site, x, z);
                for (VehicleEntity vehicle : vehicles) clear &= !inZone(vehicle, x, z, 1.5);
                if (!clear) continue;
                tries++;
                var path = guard.getNavigation().createPath(x, guard.getY(), z, 0);
                if (path != null && path.canReach() && guard.getNavigation().moveTo(path, 1.4)) return true;
            }
        }
        return true;
    }

    private static List<VehicleEntity> movers(Site site, Pillager guard) {
        var list = new ArrayList<VehicleEntity>();
        for (var run : ACTIVE.values())
            if (run.site == site && run.flight == null && run.driver != guard
                    // A parked helicopter has no ground lane. Its pilot checks the entire shaft before boarding.
                    && !(site.variant == Outposts.CLIFF && run.aircraft())
                    && run.vehicle.level() == guard.level()) list.add(run.vehicle);
        var drill = OutpostDrivers.drillVehicle(site);
        if (drill != null && drill.level() == guard.level()) list.add(drill);
        return list;
    }

    static boolean groundPursuit(Site site, ServerPlayer player) {
        for (var run : ACTIVE.values())
            if (run.site == site && run.player == player && run.flight == null && run.phase == Phase.PURSUE) return true;
        return false;
    }

    static boolean reserved(Pillager driver, VehicleEntity vehicle) {
        var run = ACTIVE.get(driver);
        return run != null && run.vehicle == vehicle;
    }

    static String status(Site site) {
        StringBuilder status = new StringBuilder();
        for (var run : ACTIVE.values())
            if (run.site == site) status.append(" | ").append(run.bay.key()).append(" ").append(run.phase);
        return status.toString();
    }

    static String routeStatus(VehicleEntity vehicle) {
        for (var run : ACTIVE.values()) {
            if (run.vehicle == vehicle)
                return run.phase + (run.phase == Phase.WALK ? " driver=" + run.driver.position() : "")
                        + " idle=" + (run.level.getGameTime() - run.lastMoved)
                        + (run.pursuit == null ? "" : run.pursuit.trace(run.site));
        }
        return "released";
    }

    private static boolean intruder(Site site, ServerPlayer player, long now) {
        return player.isAlive() && !player.isCreative() && !player.isSpectator() && !player.isInvisible()
                && site.near(player.blockPosition());
    }

    static boolean engaged(ServerLevel level, Site site) {
        return ACTIVE.values().stream().anyMatch(run -> run.site == site)
                || level.players().stream().anyMatch(p -> intruder(site, p, level.getGameTime()));
    }

    private static boolean hostile(Site site, Pillager driver, ServerPlayer player) {
        return !player.isRemoved() && player.level() == driver.level() && OutpostVehicles.hostile(driver, player)
                && driver.canAttack(player) && site.near(player.blockPosition())
                && (!player.isPassenger() || OutpostVehicles.eligibleRide(site, driver, player, 64));
    }

    private static boolean available(ServerLevel level, VehicleEntity vehicle) {
        return vehicle.level() == level && vehicle.isAlive() && !vehicle.isWrecked()
                && vehicle.entityTags().contains("jeg_outpost_vehicle")
                && !vehicle.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_TAG)
                && !vehicle.isPassenger() && !vehicle.isSlung()
                && !(vehicle instanceof SupportVehicleEntity truck && truck.towedEntityId() >= 0)
                && level.isPositionEntityTicking(vehicle.blockPosition());
    }

    private static boolean pilotTarget(Site site, Pillager pilot, ServerPlayer player) {
        return hostile(site, pilot, player) || !site.responders.isEmpty()
                && player.level() == pilot.level() && OutpostFinalStand.hostile(site, pilot, player);
    }

    static void scan(ServerLevel level, Site site) {
        long now = level.getGameTime();
        boolean cliff = site.variant == Outposts.CLIFF;
        if (cliff && (!site.staffed || OutpostRepair.get(level).defeated(site) && site.responders.isEmpty())) return;
        var players = level.players().stream().filter(p -> intruder(site, p, now)
                || !site.responders.isEmpty() && OutpostFinalStand.inRange(site, p)).toList();
        if (players.isEmpty()) return;
        OutpostDrivers.endDrill(site);
        if ((site.variant == Outposts.AIRFIELD || cliff) && now < site.alertUntil) {
            for (Bay pad : OutpostHelicopter.pads(site)) {
                var id = site.assets.get(pad.key());
                if (id == null || !(level.getEntity(id) instanceof VehicleEntity heli) || !available(level, heli)
                        || taken(heli) || !OutpostHelicopter.ready(site, pad, heli, now)) continue;
                var pilots = site.homes.keySet().stream().map(level::getEntity)
                        .filter(Pillager.class::isInstance).map(Pillager.class::cast)
                        .filter(p -> p.isAlive() && !p.isNoAi() && !p.isPassenger() && !p.isVehicle()
                                && (!cliff || Math.abs(p.getY() - site.center.getY()) < 2)
                                && !assigned(p) && !OutpostDrivers.inDrill(p)
                                && !p.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG)
                                && level.isPositionEntityTicking(p.blockPosition())
                                && (!RETRY.containsKey(p) || now >= RETRY.get(p).avoidUntil))
                        .sorted(Comparator.comparing((Pillager pilot) -> !site.responders.contains(pilot.getUUID()))
                                .thenComparingDouble(heli::distanceToSqr)).toList();
                for (var pilot : pilots) {
                    var target = players.stream().filter(p -> pilotTarget(site, pilot, p) && !heli.isAlliedTo(p))
                            .min(Comparator.comparingDouble(heli::distanceToSqr)).orElse(null);
                    if (target == null) continue;
                    assign(level, site, new Pair(pilot, heli, pad, target));
                    break;
                }
            }
        }
        var pairs = new ArrayList<Pair>();
        List<Pillager> drivers = null;
        // Reserve the single gate all the way back to the bay, including the reverse trip.
        if (cliff && ACTIVE.values().stream().anyMatch(r -> r.site == site && !r.aircraft())) return;
        for (Bay bay : cliff ? OutpostDrivers.CLIFF_BAYS : OutpostDrivers.bays(site)) {
            var id = site.assets.get(bay.key());
            if (id == null || site.lostAssets.containsKey(id)
                    || !(level.getEntity(id) instanceof VehicleEntity vehicle) || !available(level, vehicle)
                    || !OutpostDrivers.eligible(bay, vehicle) || vehicle.isVehicle() || !vehicle.onGround()
                    || cliff && (vehicle.vehicleEnergy() <= 0 || vehicle.position().distanceToSqr(bay.home(site)) > 2.25)
                    || !site.center.closerThan(vehicle.blockPosition(), 48)
                    || vehicle.getDeltaMovement().horizontalDistance() > .05 || taken(vehicle)
                    || now < RETRY_VEHICLE_AT.getOrDefault(vehicle, 0L)) continue;
            if (drivers == null) {
                drivers = new ArrayList<>();
                boolean defeated = OutpostRepair.get(level).defeated(site);
                level.getEntities(EntityType.PILLAGER, new AABB(site.center).inflate(48),
                        p -> p.isAlive() && !p.isNoAi() && !p.isPassenger() && !p.isVehicle()
                                && (!defeated || site.homes.containsKey(p.getUUID()))
                                && (!cliff || site.homes.containsKey(p.getUUID()) && Math.abs(p.getY() - site.center.getY()) < 2)
                                && site.center.closerThan(p.blockPosition(), 48)
                                && level.isPositionEntityTicking(p.blockPosition())
                                && !assigned(p) && !OutpostDrivers.inDrill(p)
                                && !p.entityTags().contains(OutpostDrivers.RIDING)
                                && !p.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG)
                                && (!RETRY.containsKey(p) || now >= RETRY.get(p).after), drivers, MAX_CANDIDATES);
                if (drivers.isEmpty()) return;
            }
            for (Pillager driver : drivers) {
                var retry = RETRY.get(driver);
                if (retry != null && now < retry.avoidUntil && id.equals(retry.vehicle)) continue;
                ServerPlayer player = players.stream().filter(p -> hostile(site, driver, p) && !vehicle.isAlliedTo(p))
                        .min(Comparator.comparingDouble(p -> p.getUUID().equals(site.attacker) && now < site.attackedUntil
                                ? -1 : driver.distanceToSqr(p))).orElse(null);
                if (player != null) pairs.add(new Pair(driver, vehicle, bay, player));
            }
        }
        pairs.sort(Comparator.comparingDouble(pair -> pair.driver.distanceToSqr(pair.vehicle)));
        for (Pair pair : pairs) {
            if (assigned(pair.driver) || taken(pair.vehicle)) continue;
            assign(level, site, pair);
            if (cliff) return;
        }
    }

    private static void assign(ServerLevel level, Site site, Pair pair) {
        var run = new OutpostResponse(level, site, pair);
        ACTIVE.put(pair.driver, run);
        pair.driver.setTarget(null);
        pair.driver.getNavigation().stop();
        ((MobAccessor) pair.driver).jeg$getGoalSelector().addGoal(-1, run);
    }

    private static boolean taken(VehicleEntity vehicle) {
        return ACTIVE.values().stream().anyMatch(run -> run.vehicle == vehicle);
    }

    private static void yieldAll(ServerLevel level) {
        for (Site site : OutpostSites.get(level).loaded) {
            if (!site.staffed || site.variant == 0) continue;
            boolean busy = OutpostDrivers.drillVehicle(site) != null;
            for (var run : ACTIVE.values()) busy |= run.site == site && run.flight == null;
            if (!busy) continue;
            for (var id : site.homes.keySet()) {
                if (level.getEntity(id) instanceof Pillager guard && guard.isAlive() && !guard.isNoAi()
                        && clearTraffic(site, guard) && guard.getTarget() != null) guard.setTarget(null);
            }
        }
    }

    static void advance(ServerLevel level) {
        for (var run : List.copyOf(ACTIVE.values())) {
            if (run.level == level && !run.step()) run.release(true);
        }
        yieldAll(level);
    }

    private boolean aircraft() {
        return OutpostHelicopter.pads(site).contains(bay);
    }

    private boolean cliffDrive(long now) {
        if (phase != Phase.RETURN && (retiring || !pilotTarget(site, driver, player)
                || vehicle.isAlliedTo(player) || now - start > 850)) {
            phase = Phase.RETURN;
            returnUntil = now + 1100;
        }
        boolean back = phase == Phase.RETURN;
        if (back && now >= returnUntil) return false;
        if (!back && cliffDrive.atGate(vehicle)) {
            if (now % 20 == 0) OutpostVehicles.respond(level, site, driver, player);
        } else {
            vehicle.outpostCrewCease();
            vehicle.centerIdleOutpostTurret();
        }
        if (cliffDrive.tick(level, vehicle, driver, back)) return true;
        if (!back) {
            phase = Phase.RETURN;
            returnUntil = now + 1100;
            return true;
        }
        RETRY_VEHICLE_AT.put(vehicle, now + 600);
        return false;
    }

    private boolean step() {
        long now = level.getGameTime();
        if (!driver.isAlive() || driver.isNoAi() || driver.isVehicle() || driver.level() != level
                || !level.isPositionEntityTicking(driver.blockPosition()) || !Outposts.enabled(level)
                || level.getDifficulty() == Difficulty.PEACEFUL || !OutpostSites.get(level).loaded.contains(site)
                || !vehicle.getUUID().equals(site.assets.get(bay.key())) || !available(level, vehicle)
                || flight == null && !site.leash(vehicle.blockPosition())) return false;
        if (phase != Phase.WALK && (driver.getVehicle() != vehicle || vehicle.getControllingPassenger() != driver
                || vehicle.getPassengers().size() != 1)) return false;
        if (driver.getTarget() != null) driver.setTarget(null);
        if (site.variant == Outposts.CLIFF) {
            if (site.lostAssets.containsKey(vehicle.getUUID()) || vehicle.vehicleEnergy() <= 0) return false;
            if (OutpostRepair.get(level).defeated(site) && site.responders.isEmpty()) {
                if (phase == Phase.WALK) return false;
                if (phase != Phase.RETURN) {
                    phase = Phase.RETURN;
                    returnUntil = now + 1100;
                    if (flight != null) flight.recall();
                }
            }
            if (cliffDrive != null) return cliffDrive(now);
        }
        if (flight != null) {
            if (phase == Phase.PURSUE && (now >= site.alertUntil || !pilotTarget(site, driver, player)
                    || vehicle.isAlliedTo(player) || flight.recall(now))) {
                phase = Phase.RETURN;
                flight.recall();
            }
            return flight.tick(now, phase == Phase.RETURN);
        }
        if (aircraft() && (now >= site.alertUntil || !pilotTarget(site, driver, player)
                || vehicle.isAlliedTo(player))) return false;
        if (phase == Phase.RETURN) {
            vehicle.centerIdleOutpostTurret();
            if (!canReturn() || now >= returnUntil) return false;
            if (now % Outposts.SCAN_INTERVAL != 0 || !replacePlayer(now)) {
                if (waitsForLeader()) {
                    holdTicks++;
                    returnUntil++;
                    lastMoved = now;
                    vehicle.setAiVehicleInput(BRAKE);
                    return true;
                }
                if (bay == OutpostDrivers.EAST_TANK) return returnEastTank();
                return queued(now) || pursuit.returnTo(level, site, vehicle, driver, bay.home(site));
            }
        } else if (!hostile(site, driver, player) || vehicle.isAlliedTo(player)
                || route() != null && (route().usesSouthLane() || route().field()) && !intruder(site, player, now)) {
            if (!replacePlayer(now)) {
                if (phase == Phase.WALK || !canReturn() || site.near(player.blockPosition())
                        && (route() == null || !route().usesSouthLane() && !route().field()))
                    return false;
                return beginReturn(now);
            }
        }
        if (phase == Phase.WALK) {
            if (driver.isPassenger() || vehicle.isVehicle() || !vehicle.onGround() || now - start > 240
                    || vehicle.getDeltaMovement().horizontalDistance() > .05) return false;
            if (vehicle.getBoundingBox().distanceToSqr(driver.position()) > 3.24 || !driver.hasLineOfSight(vehicle)) {
                if (driver.distanceToSqr(lastStep) > .25) {
                    lastMoved = now;
                    lastStep = driver.position();
                }
                if (now - lastMoved >= 40) return false;
                return (now - start) % 10 != 0 || approach();
            }
            driver.getNavigation().stop();
            if (guardInHull()) return true;
            // The first pilot crosses the second shaft. Wait at the aircraft within the existing walk deadline.
            if (site.variant == Outposts.CLIFF && aircraft() && ((now - start) % 5 != 0
                    || !OutpostHelicopter.clear(site, bay, vehicle, driver))) return true;
            if (!vehicle.boardOutpostDriver(driver)) return false;
            driver.addTag(OutpostDrivers.RIDING);
            if (aircraft()) {
                phase = Phase.PURSUE;
                flight = new OutpostHelicopter(site, bay, driver, vehicle, player, now);
                return true;
            }
            if (site.variant == Outposts.CLIFF) {
                phase = Phase.PURSUE;
                cliffDrive = new OutpostDrivers.CliffDrive(site, bay);
                return cliffDrive(now);
            }
            pursue(now);
        }
        driver.getLookControl().setLookAt(player, 30F, 30F);
        // Keep the barrel inside the turning corridor beside the sentry and the pickup bays.
        boolean clearingPad = pursuit != null && pursuit.usesSouthLane() && bay.direction() > 0
                && OutpostGuards.local(site, vehicle.blockPosition()).getX() >= 28;
        // A shell hitting the gate apron can crater the only road under the following crew.
        boolean holdFire = clearingPad || unsafeExplosiveShot();
        if (holdFire) {
            vehicle.outpostCrewCease();
            vehicle.centerIdleOutpostTurret();
        }
        if (now >= nextResponse) {
            boolean visible = holdFire ? OutpostVehicles.visible(level, site, driver, player, 64)
                    : OutpostVehicles.respond(level, site, driver, player);
            if (visible) lastContact = now;
            nextResponse = now + (visible ? 20 : 4);
        }
        if (vehicle.position().subtract(lastStep).horizontalDistanceSqr() > 1) {
            lastMoved = now;
            lastStep = vehicle.position();
        }
        if (queued(now)) return true;
        if (now - Math.max(lastMoved, lastContact) >= STALLED_TICKS
                && (pursuit == null || !pursuit.atLaneEnd())) {
            if (pursuit != null && pursuit.field() && canReturn()) return beginReturn(now);
            return stalled(now);
        }
        if (phase == Phase.HOLD) {
            if (!vehicle.onGround()) return false;
            if (now < retryDrive) {
                vehicle.setAiVehicleInput(BRAKE);
                return true;
            }
            phase = Phase.PURSUE;
            pursuit = heldLane != null ? heldLane.resumeLane() : newPursuit();
            heldLane = null;
        }
        if (!pursuit.tick(level, site, vehicle, driver, player)) {
            // A blocked route can still leave the driver in sight of the player.
            if (pursuit != null && pursuit.field() && canReturn()) return beginReturn(now);
            if (!vehicle.onGround() || now - lastContact > 20) return stalled(now);
            phase = Phase.HOLD;
            heldLane = pursuit.usesSouthLane() && !pursuit.field() ? pursuit : null;
            pursuit = null;
            retryDrive = now + RETRY_DRIVE_TICKS;
        }
        return true;
    }

    private boolean unsafeExplosiveShot() {
        var type = vehicle.getType();
        if (type != ModEntities.YX100.get() && type != ModEntities.PICKUP_TOW.get()
                && type != ModEntities.PICKUP_ROCKET.get()) return false;
        // Leave room for blast and guidance drift around crews crossing the shot.
        Vec3 from = vehicle.getBoundingBox().getCenter();
        Vec3 to = player.getRootVehicle().getBoundingBox().getCenter();
        for (var other : ACTIVE.values()) {
            if (other == this || other.site != site) continue;
            AABB danger = other.vehicle.getBoundingBox().inflate(4);
            if (danger.contains(from) || danger.clip(from, to).isPresent()) return true;
        }
        var here = OutpostGuards.local(site, vehicle.blockPosition());
        var target = OutpostGuards.local(site, player.getRootVehicle().blockPosition());
        // Side-on shots from the Airfield tank can crater the central exit even after
        // the tank has cleared its own gate. Protect the impact area from either side.
        if (target.getZ() >= 45 && target.getZ() <= 56 && Math.abs(target.getX() - 24) <= 9) return true;
        return bay != OutpostDrivers.EAST_TANK && here.getZ() <= 53
                && target.getZ() >= 45 && Math.abs(target.getX() - 24) <= 12;
    }

    // The two approaches share a single turn. Clear the pad first, then the nearer and farther pickup.
    // On the way back the last vehicle out is already lined up to reverse through the gate first.
    private boolean queued(long now) {
        if (pursuit == null || !pursuit.usesSouthLane() || queueTicks >= 340) return false;
        boolean returning = phase == Phase.RETURN;
        var here = OutpostGuards.local(site, vehicle.blockPosition());
        if (returning ? here.getZ() < 49 : here.getX() < (bay.x() + 2) || here.getZ() >= 40) return false;
        for (var other : ACTIVE.values()) {
            if (other.site != site || other.pursuit == null || !other.pursuit.usesSouthLane()
                    || (returning ? other.bay.x() >= bay.x() : other.bay.x() <= bay.x())) continue;
            var there = OutpostGuards.local(site, other.vehicle.blockPosition());
            if (!returning && bay.direction() == other.bay.direction() && there.getX() - here.getX() >= 10)
                continue;
            if (!returning && bay.x() == 6 && here.getX() < 10) continue;
            if (returning ? there.getZ() < 43 : there.getZ() >= 38) continue;
            queueTicks++;
            if (returning) returnUntil++;
            lastMoved = now;
            vehicle.setAiVehicleInput(BRAKE);
            return true;
        }
        return false;
    }

    // Crews coming home over open ground share the one gate mouth. The nearest goes in first; the rest wait for it.
    private boolean waitsForLeader() {
        if (bay == OutpostDrivers.EAST_TANK || pursuit == null || !pursuit.fromField() || holdTicks >= 900) return false;
        if (pursuit.usesSouthLane() || OutpostGuards.local(site, vehicle.blockPosition()).getZ() < 44) return false;
        var mouth = site.at(24, 1, 53).getBottomCenter();
        double mine = vehicle.position().distanceToSqr(mouth);
        if (mine > 26 * 26) return false;
        for (var other : ACTIVE.values()) {
            if (other == this || other.bay == OutpostDrivers.EAST_TANK || other.site != site
                    || other.phase != Phase.RETURN || other.pursuit == null
                    || !other.pursuit.fromField() || other.flight != null) continue;
            if (OutpostGuards.local(site, other.vehicle.blockPosition()).getZ() < 44) continue;
            double theirs = other.vehicle.position().distanceToSqr(mouth);
            if ((theirs < mine || theirs == mine && other.bay.x() < bay.x())
                    && other.vehicle.distanceToSqr(vehicle) < 30 * 30) return true;
        }
        return false;
    }

    private boolean stalled(long now) {
        // Let other pillagers defend on foot instead of immediately boarding the same stuck ride.
        RETRY_VEHICLE_AT.put(vehicle, now + 100);
        return false;
    }

    private boolean replacePlayer(long now) {
        for (ServerPlayer other : level.players()) {
            if (intruder(site, other, now) && hostile(site, driver, other) && !vehicle.isAlliedTo(other)) {
                player = other;
                if (phase != Phase.WALK) pursue(now);
                return true;
            }
        }
        return false;
    }

    private void pursue(long now) {
        phase = Phase.PURSUE;
        heldLane = null;
        if (pursuit != null && pursuit.field()) {
            pursuit.rechase();
        } else {
            pursuit = newPursuit();
            if (bay != OutpostDrivers.EAST_TANK && OutpostPursuit.outsideApron(site, player.blockPosition())
                    && vehicle.position().distanceToSqr(bay.home(site)) < 4)
                pursuit.southLane(site, bay, vehicle);
        }
        lastStep = vehicle.position();
        lastMoved = now;
        lastContact = -100;
    }

    private OutpostPursuit newPursuit() {
        var route = new OutpostPursuit();
        // The east apron has its own gate beyond the central yard grid and its narrow crosswalks.
        if (bay == OutpostDrivers.EAST_TANK) route.startInField(site, vehicle);
        return route;
    }

    /** The live drive, or the lane drive paused by HOLD. */
    private OutpostPursuit route() {
        return pursuit != null ? pursuit : heldLane;
    }

    private boolean beginReturn(long now) {
        phase = Phase.RETURN;
        if (pursuit == null && heldLane != null) pursuit = heldLane.resumeLane();
        heldLane = null;
        vehicle.setAiVehicleInput(BRAKE);
        if (bay == OutpostDrivers.EAST_TANK) {
            vehicle.outpostCrewCease();
            pursuit = null;
            returnUntil = now + FIELD_RETURN_TICKS;
            return true;
        }
        vehicle.outpostCrewCease();
        queueTicks = 0;
        boolean lane = pursuit != null && pursuit.backToBay(site, bay);
        if (!lane) {
            pursuit = new OutpostPursuit();
            lane = pursuit.joinReturn(site, bay, vehicle);
        }
        returnUntil = now + (lane ? pursuit.field() ? FIELD_RETURN_TICKS : 960 : RETURN_TICKS);
        return true;
    }

    private boolean returnEastTank() {
        double speed = vehicle.getDeltaMovement().horizontalDistance();
        // The route samples the full collision box, including the barrel. Stow it before measuring gate clearance.
        if (!vehicle.onGround() || pursuit == null && (speed > .005
                || Math.abs(vehicle.turretYaw()) > .1 && !vehicle.isTurretDamaged())) {
            vehicle.centerIdleOutpostTurret();
            vehicle.setAiVehicleInput(BRAKE);
            return true;
        }
        var here = OutpostGuards.local(site, vehicle.blockPosition());
        if (pursuit == null) {
            pursuit = newPursuit();
            if (site.variant == Outposts.AIRFIELD && site.profile.version() == 3
                    && here.getX() < 51 && here.getZ() >= 54) {
                // Turn outside the west post and allow for the field planner braking 2.5 blocks short.
                pursuit.alignEastReturn(site.at(59, 1, 69).getBottomCenter(),
                        site.at(bay.x(), 1, bay.z() - 2).getBottomCenter());
            }
        }
        boolean reverse = OutpostDrivers.clearReverse(level, site, vehicle, driver);
        Vec3 target = pursuit.eastTarget(vehicle.position(), here.getZ() < 48, reverse, bay.home(site));
        if (!reverse) return pursuit.returnTo(level, site, vehicle, driver, target);

        // Reverse along a clear, straight approach so the hull never has to pivot beside a gatepost.
        double distance = vehicle.position().subtract(bay.home(site)).horizontalDistance();
        boolean parked = distance < .3;
        vehicle.setAiVehicleInput(parked || speed > (distance < 1 ? .035 : .10) ? BRAKE : REVERSE);
        return !parked || speed > .005;
    }

    private boolean canReturn() {
        if (bay == OutpostDrivers.EAST_TANK) return true;
        if (pursuit != null && (pursuit.field() || pursuit.fromField())) return vehicle.onGround() && level.isPositionEntityTicking(vehicle.blockPosition());
        return vehicle.onGround() && level.isPositionEntityTicking(site.center)
                && level.isPositionEntityTicking(vehicle.blockPosition());
    }

    private boolean guardInHull() {
        var box = vehicle.getBoundingBox().inflate(0.8, 0.5, 0.8);
        for (var id : site.homes.keySet())
            if (level.getEntity(id) instanceof Pillager g && g != driver && !g.isPassenger() && g.isAlive()
                    && box.intersects(g.getBoundingBox())) return true;
        return false;
    }

    private boolean approach() {
        if (clearTraffic(site, driver)) return true;
        if (site.variant == Outposts.CLIFF && aircraft()) {
            var local = OutpostGuards.local(site, driver.blockPosition());
            boolean east = bay.x() > 48;
            // Exterior pilots must pass the hall sentry on its east side before turning into the west door.
            if (!east && local.getZ() >= 35) return walkTo(39, 33);
            if (!east && local.getZ() >= 28 && local.getX() > 32) return walkTo(38, 25);
            if (east ? local.getX() < 64 : local.getX() > 32) return walkTo(east ? 65 : 31, 25);
            if (bay.key().equals("ah6_a") && local.getX() > 17) return walkTo(16, 25);
            return east ? walkTo(bay.x() - 2, bay.z() + 1) : walkTo(bay.x() + 1, bay.z());
        }
        // The Mi-28's tail reaches almost to the pilot's post. Approach beside it, behind the wing.
        if (bay == OutpostHelicopter.EAST) {
            int side = OutpostGuards.local(site, driver.blockPosition()).getX() < bay.x() ? -2 : 2;
            return walkTo(bay.x() + side, bay.z() + 2);
        }
        // Stay on the north road until clear of the central traffic lane and the buildings beside it.
        if (bay.key().equals("pickup_west") && vehicle.position().distanceToSqr(bay.home(site)) < 4) {
            var local = OutpostGuards.local(site, driver.blockPosition());
            int x = local.getX(), z = local.getZ();
            if (z <= 20 && x > 6) return walkTo(5, 16);
            if (z < 32 && x <= 6) return walkTo(5, 33);
            if (x > 9) return walkTo(7, 33);
        }
        return driver.getNavigation().moveTo(vehicle, 1.15);
    }

    private boolean walkTo(int x, int z) {
        var point = site.at(x, 1, z).getBottomCenter();
        return driver.getNavigation().moveTo(point.x, point.y, point.z, 1.15);
    }

    static void retire(Pillager guard) {
        var run = ACTIVE.get(guard);
        if (run != null && run.cliffDrive != null) {
            run.retiring = true;
            return;
        }
        if (run != null && run.flight != null) {
            run.retiring = true;
            if (run.phase != Phase.RETURN) {
                run.phase = Phase.RETURN;
                run.flight.recall();
            }
            return;
        }
        if (run != null) run.release(false);
        guard.discard();
    }

    static void unload(Entity entity) {
        if (ACTIVE.isEmpty() || !(entity instanceof Pillager || entity instanceof VehicleEntity
                || entity instanceof ServerPlayer)) return;
        for (var run : List.copyOf(ACTIVE.values()))
            if (run.vehicle == entity || run.driver == entity
                    || run.player == entity && run.flight == null && run.cliffDrive == null) run.release(false);
    }

    static void stop(MinecraftServer server) {
        for (var run : List.copyOf(ACTIVE.values()))
            if (run.level.getServer() == server) run.release(false);
    }

    private void release(boolean resume) {
        if (!ACTIVE.remove(driver, this)) return;
        ((MobAccessor) driver).jeg$getGoalSelector().removeGoal(this);
        if (driver.getTarget() == player) driver.setTarget(null);
        if (flight != null) {
            flight.release();
            if (!driver.isAlive() && flight.stranded()) OutpostReplacements.strand(vehicle);
        }
        if (phase != Phase.WALK && driver.getVehicle() == vehicle) {
            if (vehicle.getControllingPassenger() == driver) vehicle.setAiVehicleInput(VehicleInput.EMPTY);
            driver.stopRiding();
        } else if (!driver.isPassenger()) driver.getNavigation().stop();
        driver.removeTag(OutpostDrivers.RIDING);
        if (retiring) {
            driver.discard();
            return;
        }
        long now = level.getGameTime();
        if (resume && flight == null && driver.isAlive() && !driver.isPassenger() && !driver.isNoAi()
                && driver.level() == level && level.isPositionEntityTicking(driver.blockPosition())
                && level.getDifficulty() != Difficulty.PEACEFUL && Outposts.enabled(level)
                && OutpostSites.get(level).loaded.contains(site) && hostile(site, driver, player)) {
            RETRY.put(driver, new Retry(now + 40, vehicle.getUUID(), now + 120));
            driver.setTarget(player);
        }
    }
}
