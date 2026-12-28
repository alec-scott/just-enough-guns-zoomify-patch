package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.data.subdata.EngineType;
import ttv.migami.jeg.vehicle.entity.SentryEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

/**
 * Drives a seated camp guard's vehicle after a player through the yard with the vehicle's own movement inputs (throttle,
 * reverse, steering and brake). Create one per assigned driver and call {@link #tick} every server tick while the guard
 * is seated. It returns false to hand the guard back to its foot AI, after braking. The caller does the rest: assignment,
 * player choice, effects, timeout, dismount and clean-up. Server thread only.
 *
 * <p><b>Route.</b> A block grid ({@link OutpostTerrainGrid}) covers the template and a short apron south of the gate.
 * Drivers on the same floor share it, and it is rescanned in slices about every 10 seconds. A cell is drivable when its
 * floor block is full at the vehicle's floor height, the hull's height above it is free (a carpet or thin snow is
 * allowed, fluids are not) and its chunk is loaded. Drops, steps, walls and anything outside the yard are never planned
 * over. Once a second, or when the player moves 3 blocks (at most every {@value #MIN_REPLAN_TICKS} ticks), the route is
 * searched again on that grid; every 3 seconds while it waits at the gap for a player who is standing still. A
 * {@link OutpostPlanBudget} spreads searches that fall on the same tick, and a search whose inputs are unchanged keeps
 * the current route while the hull is still on it. It keeps the hull's half width plus {@value #MARGIN} from anything solid and from other entities, the player
 * included, and prefers cells with a further block of room. The search ends where the hull's centre is about
 * {@value #GAP} blocks from the player, the following gap. Each step may turn 45 degrees at most, and turns cost extra,
 * so routes run straight and turn wide, as a car does (a pickup turns on about a 5-block radius at chase speed).
 *
 * <p><b>Driving.</b> The guard steers for a point 2.5 to 4 blocks along the route and pulses the throttle up to
 * {@value #TOP_SPEED} blocks a tick. The speed drops in turns, near the route's end and near the player. A goal more
 * than 120 degrees behind the hull is reached with a short reverse, wheels turned the other way, if the space behind
 * is clear. Tracks instead stop, back straight down the clear lane, then brake before pivoting.
 *
 * <p><b>Safety.</b> Each tick the hull is swept along its current arc, with shorter probes for low-speed recovery. A block, a missing floor,
 * an unloaded chunk, the world border or any living entity or vehicle other than its own crew brakes it, so it never
 * rams anyone. After half a second blocked by anything but the player, the planner keeps a wider berth around what stopped
 * it (for 10 seconds, up to {@value #MAX_MEMORIES} spots, dropped again if that leaves no route) and plans again. After
 * 2 seconds it backs off when it can and plans again. The chase ends, braked, after 6 seconds blocked,
 * {@value #MAX_RECOVERIES} back-offs without 3 seconds of clear driving between them, 3 stalls under power, 3 seconds
 * without any route, or any change of floor height. A blocked driver can stay braked up to ten extra seconds while a hostile ride remains in sight.
 */
final class OutpostPursuit {
    static final double GAP = 7.0;
    static final double TOP_SPEED = 0.2;
    static final double MARGIN = 0.25;
    static final int CLEAR = 0, PLAYER = 1, BLOCKED = 2;
    private static final double CRAWL_SPEED = 0.03;
    private static final int REPLAN_TICKS = 20;
    static final int MIN_REPLAN_TICKS = 5;
    private static final int REST_REPLAN_TICKS = 60;
    static final int MAX_RECOVERIES = 4;
    private static final int CLEAR_RESET_TICKS = 60;
    static final int MAX_MEMORIES = 4;
    private static final int MEMORY_TICKS = 200;
    /** Extra berth, beyond the usual clearance, around a spot that stopped the hull. */
    private static final double MEMORY_BERTH = 1.0;
    private static final int MAX_BLOCKED_TICKS = 120;
    private static final int MAX_NO_ROUTE_TICKS = 60;
    private static final int MAX_HOLD_TICKS = 200;
    private static final int MAX_STALLS = 3;
    private static final int TURN_REVERSE_TICKS = 30;
    private static final int BACK_OFF_TICKS = 15;
    /** Lane distance that counts as progress, and the braked wait after {@value #MAX_RECOVERIES} recoveries without it. */
    private static final double LANE_PROGRESS = 0.5;
    private static final int LANE_HOLD_TICKS = 100;
    // Template-local grid bounds: the 48 x 48 yard and a short apron, mostly south of the gate.
    private static final int MIN_X = -3, MAX_X = 50, MIN_Z = -3, MAX_Z = 56;

    static final int[] DX = {0, 1, 1, 1, 0, -1, -1, -1};
    static final int[] DZ = {-1, -1, 0, 1, 1, 1, 0, -1};

    /** What the hull would meet travelling about a second from a pose: {@link #CLEAR}, {@link #PLAYER} or {@link #BLOCKED}. */
    interface Sweep {
        int test(Vec3 pos, float yaw, int direction, double speed, double yawRate);
    }

    private boolean ready;
    /** Distance kept from the goal: {@link #GAP} behind a player, none when returning to a bay. */
    private double gap = GAP;
    /** Tracks pivot on the spot (VehicleEntity: 6 degrees a tick at full lock, clockwise for right below 0.05 power). */
    boolean tracked;
    private int floorY, hullHeight;
    private double halfWidth, halfLength, offsetX, offsetZ;
    private int x0, z0, width, depth;
    private OutpostTerrainGrid grid;
    // Searches are synchronous and never call back into the world. Keep one scratch heap per thread, no level data.
    private static final ThreadLocal<OutpostRouteSearch> SEARCH = ThreadLocal.withInitial(OutpostRouteSearch::new);
    private boolean[] planCells;
    private long plannedAt = Long.MIN_VALUE;
    private boolean[] previousCells;
    private int startX, startZ, startHeading;
    private Vec3 routeGoal;
    private Vec3 eastApproach, eastAim;
    /** Waiting at the following gap (the route is done), so a still player needs fewer searches. */
    private boolean resting;
    private int recoveries, clearTicks;
    /** Spots that stopped the hull: {minX, minZ, maxX, maxZ, expiry tick}. */
    private final double[][] berths = new double[MAX_MEMORIES][];
    private double[] lastHit;
    private boolean entityHit;
    private Entity hitEntity;
    private final boolean[] entityBerth = new boolean[MAX_MEMORIES];
    /** Cost counters for reports: searches run, plans that kept the route, route states expanded. */
    long searches, reuses, expanded;
    private double[] routeX, routeZ;
    private int segment;
    private Vec3 plannedFor;
    private int blockedTicks, noRouteTicks, stalls, throttleTicks;
    private int holdTicks;
    private int reverse;
    private enum Redirect { BRAKE, BACK, CRAWL, SETTLE, PIVOT }
    private Redirect redirect;
    private Vec3 reverseStart;
    private int brakeTicks, pivotSide;
    private long nextPulse;
    private boolean turning;
    private Vec3 checkpoint;
    private long checkpointAt;
    private boolean lane, backing;
    /** Off the yard's apron: driving the shared terrain grid toward a player beyond the gate, or back to the lane's end. */
    private boolean field, fieldReturn, fromField;
    private int homeStage;
    private Vec3 lastPos = Vec3.ZERO;
    private int[] lastCmd = new int[3];
    private double lastErr, lastAlong;
    private double[] laneX, laneZ;
    private OutpostDrivers.Bay laneBay;
    /** A long wheeled hull (the field truck) on the pad: at the shared corners its nose reaches the wall at z39. */
    private boolean longHull;
    /** That hull left its bay nose in, so it loops around the open pad to the gate road. */
    private boolean padLoop;
    private static final double LONG_HULL = 3.6;
    // Lane corners 1 to 5 for the long hull, template-local. In reverse its tail must also pass south of the sentry.
    private static final int[][] LONG_OUT = {{34, 26}, {33, 31}, {30, 32}, {28, 33}, {25, 35}};
    private static final int[][] LONG_LOOP = {{34, 23}, {31, 19}, {27, 19}, {24, 24}, {24, 30}};
    private static final int[][] LONG_RETURN = {{34, 29}, {33, 33}, {31, 34}, {26, 36}, {24, 37}};
    private int gatePoints;
    private List<Vec3> outbound;
    private int yardMinX, yardMinZ, yardMaxX, yardMaxZ;
    private int sentryTurn = -1;
    /** Lane progress: the least route left so far, recoveries since it last shrank, and the braked wait that ends them. */
    private double laneBest = Double.MAX_VALUE;
    private int futile, laneHolds;
    private long laneHoldUntil;
    /** Why the lane last held: "stall" (no motion under power, path clear), "blocked" (the sweep saw something). */
    private String laneHoldReason = "-";
    private boolean laneHoldBlocked;
    /** The obstruction behind the last lane hold, kept apart from the per-tick {@link #lastHit}. */
    private double[] laneHoldHit;

    /** Shortest distance from a point to the planned lane polyline, or a large number when there is none. */
    double laneClearance(double x, double z) {
        if (!lane || routeX == null) return Double.MAX_VALUE;
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 1 < routeX.length; i++) {
            double ax = routeX[i], az = routeZ[i], dx = routeX[i + 1] - ax, dz = routeZ[i + 1] - az;
            double len = dx * dx + dz * dz;
            double t = len < 1e-9 ? 0 : Mth.clamp(((x - ax) * dx + (z - az) * dz) / len, 0, 1);
            best = Math.min(best, Math.hypot(x - (ax + dx * t), z - (az + dz * t)));
        }
        return best;
    }

    boolean usesSouthLane() {
        return lane;
    }

    boolean field() {
        return field;
    }

    /** The hull left the lane for open ground at some point: its way home must not depend on the player staying near. */
    boolean fromField() {
        return fromField;
    }

    /** True when {@code pos} lies beyond the yard and its apron (template-local bounds), where the lane cannot reach. */
    static boolean outsideApron(Site site, BlockPos pos) {
        var local = OutpostGuards.local(site, pos);
        return local.getX() < MIN_X || local.getX() > MAX_X || local.getZ() < MIN_Z || local.getZ() > MAX_Z;
    }

    /** A new hostile player turned up while the hull was heading home across open ground: chase again. */
    void rechase() {
        if (lane && backing) {
            lane = backing = false;
            routeX = routeZ = null;
        }
        outbound = null;
        fieldReturn = false;
        resting = false;
        reverse = blockedTicks = recoveries = stalls = 0;
        redirect = null;
        checkpoint = null;
        plannedAt = Long.MIN_VALUE;
    }

    private void enterField(Site site) {
        lane = false;
        field = fromField = true;
        resting = false;
        reverse = blockedTicks = recoveries = stalls = noRouteTicks = 0;
        redirect = null;
        checkpoint = null;
        plannedAt = Long.MIN_VALUE;
        routeX = routeZ = null;
        previousCells = planCells = null;
        grid = null;
        boolean airfield = site.variant == Outposts.AIRFIELD;
        int lowX = airfield ? -51 : -35, lowZ = airfield ? -67 : -35, highX = airfield ? 98 : 82, highZ = 82;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int[] c : new int[][]{{lowX, lowZ}, {highX, lowZ}, {lowX, highZ}, {highX, highZ}}) {
            BlockPos p = site.at(c[0], 0, c[1]);
            minX = Math.min(minX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX());
            maxZ = Math.max(maxZ, p.getZ());
        }
        x0 = minX;
        z0 = minZ;
        width = maxX - minX + 1;
        depth = maxZ - minZ + 1;
    }

    /** For a hull outside the yard grid (the airfield's east tank): plan on the wide terrain grid from the start. */
    void startInField(Site site, VehicleEntity vehicle) {
        init(site, vehicle);
        enterField(site);
    }

    void alignEastReturn(Vec3 approach, Vec3 aim) {
        eastApproach = approach;
        eastAim = aim;
    }

    Vec3 eastTarget(Vec3 pos, boolean inside, boolean reverseClear, Vec3 home) {
        if (reverseClear) {
            eastApproach = eastAim = null;
            discardEastRoute();
        } else if (eastApproach != null) {
            if (!inside && pos.subtract(eastApproach).horizontalDistanceSqr() > 3.25 * 3.25)
                return eastApproach;
            eastApproach = null;
            discardEastRoute();
        }
        return eastAim != null ? eastAim : home;
    }

    private void discardEastRoute() {
        routeX = routeZ = null;
        plannedAt = Long.MIN_VALUE;
    }

    boolean atLaneEnd() {
        return lane && resting;
    }

    String trace(Site site) {
        if (fieldReturn && homeStage > 0) return " home" + homeStage + (field ? "f" : "") + " rest=" + resting + " blocked=" + blockedTicks
                + " noRoute=" + noRouteTicks + " rev=" + reverse + " cmd=" + Arrays.toString(lastCmd) + " err=" + (int) lastErr
                + " left=" + (routeX == null ? -1 : (int) remaining(lastPos)) + " seg=" + segment + "/" + (routeX == null ? 0 : routeX.length);
        if (field && !lane) return (fieldReturn ? " field-return" : " field") + " rest=" + resting + " blocked=" + blockedTicks
                + " noRoute=" + noRouteTicks + " left=" + (routeX == null ? -1 : (int) remaining(lastPos))
                + " cmd=" + Arrays.toString(lastCmd) + " err=" + (int) lastErr + " v=" + (int) (lastAlong * 1000)
                + " rev=" + reverse + " fromField=" + fromField + " end=" + (laneX == null ? "-" : (int) (laneX[laneX.length - 1] - site.origin.getX()) + ","
                + (int) (laneZ[laneZ.length - 1] - site.origin.getZ()));
        if (!lane) return "";
        return " waypoint=" + (routeX[segment + 1] - site.origin.getX()) + "," + (routeZ[segment + 1] - site.origin.getZ())
                + " stall=" + throttleTicks + " blocked=" + blockedTicks + " reverse=" + reverse + " recoveries=" + recoveries
                + (lastHit == null ? "" : " hit=" + (entityHit ? "entity" : "block") + Arrays.toString(lastHit))
                + " futile=" + futile + " laneHold=" + (laneHoldUntil != 0 ? laneHoldReason : "-") + " laneHolds=" + laneHolds
                + (laneHoldHit == null ? "" : " holdHit=" + Arrays.toString(laneHoldHit));
    }

    /** A recovery on the lane. False once {@value #MAX_RECOVERIES} have gone by without progress: brake and wait instead. */
    private boolean recover(long now, String reason) {
        recoveries++;
        if (++futile <= MAX_RECOVERIES) return true;
        futile = MAX_RECOVERIES;
        laneHolds++;
        laneHoldUntil = now + LANE_HOLD_TICKS;
        laneHoldReason = reason;
        laneHoldBlocked = false;
        laneHoldHit = lastHit == null ? null : lastHit.clone();
        reverse = throttleTicks = 0;
        return false;
    }

    /** The lane drive picks up where it stopped after the caller held it braked. Progress counters survive. */
    OutpostPursuit resumeLane() {
        blockedTicks = noRouteTicks = holdTicks = throttleTicks = reverse = brakeTicks = 0;
        laneHoldUntil = 0;
        laneHoldBlocked = false;
        resting = false;
        return this;
    }

    // Follow the road centre around the bay bollards and keep straight through the narrow gate.
    void southLane(Site site, OutpostDrivers.Bay bay, VehicleEntity vehicle) {
        // Unconverted sites (profile 0) can still have lamp posts at z37 that leave no room for the long return.
        longHull = bay.direction() > 0 && site.profile.version() > 0
                && vehicle.vehicleData().defaults().engine().type() != EngineType.TRACK
                && vehicle.boundingBoxAtYaw(0).getZsize() / 2 > LONG_HULL;
        padLoop = longHull && heading(vehicle.getYRot())
                .dot(site.at(34, 1, 30).getBottomCenter().subtract(bay.home(site))) < 0;
        var points = new ArrayList<Vec3>();
        points.add(bay.home(site));
        if (bay.direction() < 0) {
            points.add(site.at(bay.x(), 1, 36).getBottomCenter());
            points.add(site.at(bay.x() + 1, 1, 34).getBottomCenter());
            points.add(site.at(bay.x() + 4, 1, 33).getBottomCenter());
            points.add(site.at(20, 1, 33).getBottomCenter());
            points.add(site.at(23, 1, 35).getBottomCenter());
        } else if (longHull) {
            for (int[] corner : padLoop ? LONG_LOOP : LONG_OUT)
                points.add(site.at(corner[0], 1, corner[1]).getBottomCenter());
        } else {
            points.add(site.at(35, 1, 30).getBottomCenter());
            points.add(site.at(34, 1, 35).getBottomCenter());
            points.add(site.at(30, 1, 35).getBottomCenter());
            points.add(site.at(28, 1, 35).getBottomCenter());
            points.add(site.at(25, 1, 36).getBottomCenter());
        }
        points.add(site.at(24, 1, 39).getBottomCenter());
        points.add(site.at(24, 1, 49).getBottomCenter());
        gatePoints = points.size();
        int side = bay.direction() > 0 ? -1 : bay.x() == 14 ? 1 : 0;
        if (side != 0) {
            points.add(site.at(24 + 2 * side, 1, 53).getBottomCenter());
            points.add(site.at(24 + 6 * side, 1, 55).getBottomCenter());
            points.add(site.at(24 + (side < 0 ? 8 : 10) * side, 1, 55).getBottomCenter());
        } else points.add(site.at(24, 1, 53).getBottomCenter());
        routeX = points.stream().mapToDouble(Vec3::x).toArray();
        routeZ = points.stream().mapToDouble(Vec3::z).toArray();
        laneX = routeX.clone();
        laneZ = routeZ.clone();
        laneBay = bay;
        lane = true;
        resetLaneProgress();
    }

    private void resetLaneProgress() {
        laneBest = Double.MAX_VALUE;
        futile = 0;
        laneHoldUntil = 0;
        laneHoldBlocked = false;
    }

    // Keep only short, forward approaches. A reversal, discontinuity or longer chase
    // needs the terrain planner. The return still sweeps every step for new obstacles.
    private void recordApproach(VehicleEntity vehicle) {
        Vec3 here = vehicle.position();
        Vec3 previous = outbound.isEmpty()
                ? new Vec3(laneX[gatePoints - 1], here.y, laneZ[gatePoints - 1]) : outbound.getLast();
        Vec3 moved = here.subtract(previous);
        if (moved.horizontalDistanceSqr() < 1) return;
        if (outbound.size() >= 48 || moved.horizontalDistanceSqr() > 9 || moved.dot(heading(vehicle.getYRot())) < 0) {
            outbound = null;
            return;
        }
        outbound.add(here);
    }

    boolean backToBay(Site site, OutpostDrivers.Bay bay) {
        boolean retrace = field && outbound != null;
        if (retrace) {
            // Back along the approach instead of turning across the other crews
            // to reach the fixed apron waypoint. This preserves the bay heading.
            int n = gatePoints + outbound.size();
            routeX = Arrays.copyOf(laneX, n);
            routeZ = Arrays.copyOf(laneZ, n);
            for (int i = 0; i < outbound.size(); i++) {
                routeX[gatePoints + i] = outbound.get(i).x;
                routeZ[gatePoints + i] = outbound.get(i).z;
            }
            segment = n - 2;
            lane = true;
            sentryTurn = -1;
        } else if (field && laneX != null) {
            fieldReturn = true;
            homeStage = 0;
            resting = false;
            reverse = blockedTicks = recoveries = stalls = 0;
            redirect = null;
            checkpoint = null;
            plannedAt = Long.MIN_VALUE;
            return true;
        }
        if (!lane) return false;
        // The rear corners cut inside the bollards when reversing along the outbound centre line.
        if (bay.direction() < 0) {
            setCorner(2, site.at(bay.x(), 1, 33));
            setCorner(3, site.at(bay.x() + 3, 1, 32));
            setCorner(4, site.at(20, 1, 32));
            setCorner(5, site.at(23, 1, 34));
        } else if (longHull) {
            // Recalled inside the loop: back out along it.
            if (!padLoop || segment > LONG_LOOP.length)
                for (int i = 0; i < LONG_RETURN.length; i++) setCorner(i + 1, longReturn(site, i));
            if (!retrace) {
                setCorner(7, site.at(24, 1, 51));
                setCorner(8, site.at(22, 1, 54));
            }
        } else {
            setCorner(1, site.at(bay.x(), 1, 30));
            setCorner(5, site.at(24, 1, 36));
            setCorner(4, site.at(27, 1, 34));
            // The tracked nose swings south toward the barrier at (30,39) when backing.
            if (tracked) {
                setCorner(3, site.at(30, 1, 33));
                setCorner(2, site.at(34, 1, 32));
            }
            if (!retrace) {
                setCorner(7, site.at(24, 1, 51));
                setCorner(8, site.at(22, 1, 54));
            }
        }
        for (double[] axis : new double[][]{routeX, routeZ}) {
            for (int i = 0, j = axis.length - 1; i < j; i++, j--) {
                double tmp = axis[i];
                axis[i] = axis[j];
                axis[j] = tmp;
            }
        }
        segment = routeX.length - 2 - segment;
        backing = true;
        resting = false;
        resetLaneProgress();
        reverse = throttleTicks = 0;
        brakeTicks = 6;
        blockedTicks = 0;
        return true;
    }

    private static BlockPos longReturn(Site site, int i) {
        return site.at(LONG_RETURN[i][0], 1, LONG_RETURN[i][1]);
    }

    /**
     * Puts a long hull standing beside its return lane, nose away from the bay, onto that lane. The yard grid has no
     * reverse gear and cannot turn it around there. False, with nothing changed, for any other hull or place.
     */
    boolean joinReturn(Site site, OutpostDrivers.Bay bay, VehicleEntity vehicle) {
        var route = new OutpostPursuit();
        route.southLane(site, bay, vehicle);
        if (!route.longHull || route.padLoop || !route.backToBay(site, bay)) return false;
        Vec3 pos = vehicle.position();
        int nearest = -1;
        double best = 2;
        for (int i = 0; i + 1 < route.routeX.length; i++) {
            double[] p = route.project(pos, i);
            double away = Math.hypot(pos.x - p[0], pos.z - p[1]);
            Vec3 along = new Vec3(route.routeX[i + 1] - route.routeX[i], 0, route.routeZ[i + 1] - route.routeZ[i]);
            if (away < best && along.normalize().dot(heading(vehicle.getYRot())) < -.5) {
                best = away;
                nearest = i;
            }
        }
        if (nearest < 0) return false;
        southLane(site, bay, vehicle);
        backToBay(site, bay);
        segment = nearest;
        return true;
    }

    private void setCorner(int i, BlockPos pos) {
        routeX[i] = pos.getX() + .5;
        routeZ[i] = pos.getZ() + .5;
    }

    private int[] followLane(ServerLevel level, Site site, VehicleEntity vehicle, Pillager driver, ServerPlayer player) {
        Vec3 pos = vehicle.position();
        double left = remaining(pos);
        double speed = vehicle.getDeltaMovement().horizontalDistance();
        if (left < laneBest - LANE_PROGRESS) {
            laneBest = left;
            futile = 0;
            laneHoldUntil = 0;
        }
        boolean lavPad = backing && left < 2.5 && laneBay.direction() > 0 && vehicle.getType() == ModEntities.LAV25.get();
        if (lavPad && left < .55) {
            Vec3 offset = pos.subtract(laneBay.home(site));
            float target = site.rotation.ordinal() * 90F;
            // Leave braking room inside the parking tolerances. Lane projection clamps to zero past the pad.
            boolean stopped = speed < .01 && vehicle.onGround();
            resting = offset.lengthSqr() <= (stopped ? 1 : .95 * .95)
                    && Math.abs(Mth.wrapDegrees(target - vehicle.getYRot())) <= (stopped ? 10 : 8);
            if (resting) return waiting();
            if (offset.dot(heading(target)) <= -.55) return stopped ? STOP : waiting();
        } else if (left < .55) {
            resting = true;
            return waiting();
        }
        if (!backing && player != null && pos.distanceTo(player.getRootVehicle().position()) < GAP) {
            blockedTicks = 0;
            return waiting();
        }
        int gear = backing ? -1 : 1;
        float yaw = vehicle.getYRot();
        // The long tracked nose needs to start turning before the south bay barrier at z39.
        boolean padTurn = tracked && laneBay.direction() > 0
                && (backing ? segment >= routeX.length - 4 : !fieldReturn && segment <= 2);
        double[] aim = lookahead(pos, (padTurn ? 3.6 : 1.8) + speed * 3);
        double err = Mth.wrapDegrees(Math.toDegrees(Math.atan2(pos.x - aim[0], aim[1] - pos.z)) - yaw - (backing ? 180 : 0));
        if (!backing && sentryTurn >= 0) {
            vehicle.centerIdleOutpostTurret();
            int corner = sentryTurn + 1;
            double dx = routeX[corner + 1] - routeX[corner], dz = routeZ[corner + 1] - routeZ[corner];
            double length = Math.hypot(dx, dz);
            dx /= length;
            dz /= length;
            double along = (pos.x - routeX[corner]) * dx + (pos.z - routeZ[corner]) * dz;
            // A target acquired mid-turn can swing the barrel beyond the original hull footprint.
            AABB box = vehicle.getBoundingBox();
            double posedRear = (pos.x - (dx < 0 ? box.maxX : box.minX)) * dx
                    + (pos.z - (dz < 0 ? box.maxZ : box.minZ)) * dz;
            double rear = Math.max(halfLength - offsetZ, posedRear);
            if (along >= rear) {
                sentryTurn = -1;
            } else {
                double cross = (pos.z - routeZ[corner]) * dx - (pos.x - routeX[corner]) * dz;
                Vec3 center = box.getCenter();
                double side = (center.z - routeZ[corner]) * dx - (center.x - routeX[corner]) * dz;
                double span = (Math.abs(dx) * box.getZsize() + Math.abs(dz) * box.getXsize()) / 2;
                boolean acrossLane = span - Math.signum(cross) * side > halfWidth;
                double blend = acrossLane ? 0 : Mth.clamp(1 + along / (2 * halfLength), 0, 1);
                double road = Math.toDegrees(Math.atan2(-dx, dz));
                err = Mth.wrapDegrees(road - Math.toDegrees(Math.atan2(cross * blend, length + rear - along)) - yaw);
            }
        }
        if (lavPad || backing && left < 1.8) {
            int end = routeX.length - 1;
            err = Mth.wrapDegrees(Math.toDegrees(Math.atan2(routeX[end] - routeX[end - 1],
                    routeZ[end - 1] - routeZ[end])) - yaw);
        }
        double rate = Mth.wrapDegrees(yaw - vehicle.yRotO);
        int steer = Math.abs(err - rate * 2) < 1.5 ? 0 : err > rate * 2 ? gear : -gear;
        lastHit = null;
        entityHit = false;
        hitEntity = null;
        if (brakeTicks > 0) {
            brakeTicks--;
            return waiting();
        }
        long now = level.getGameTime();
        if (laneHoldUntil != 0) {
            // Held after recoveries that went nowhere: stay braked. A sweep that was blocked and has cleared ends the
            // hold at once; a stall with the path clear gets one more try when the hold runs out.
            int ahead = sweep(level, vehicle, driver, player, pos, yaw, gear, Math.max(speed, .04), rate);
            if (ahead == BLOCKED) {
                laneHoldBlocked = true;
                if (lastHit != null) laneHoldHit = lastHit.clone();
                if (++blockedTicks > MAX_BLOCKED_TICKS) return null;
                if (entityHit && blockedTicks % 20 == 10) clearGuard(pos);
                return waiting();
            }
            if (ahead == PLAYER || now < laneHoldUntil && !laneHoldBlocked) return waiting();
            laneHoldUntil = 0;
            laneHoldBlocked = false;
            blockedTicks = throttleTicks = 0;
        }
        if (padTurn && reverse == 0 && Math.abs(err) > 30) {
            if (speed > .01) return waiting();
            int side = err > 0 ? 1 : -1;
            if (sweep(level, vehicle, driver, player, pos, yaw, 0, 0, side) == CLEAR)
                return new int[]{0, side, 1};
        }
        if (reverse > 0) {
            reverse--;
            if (reverse > 0 && sweep(level, vehicle, driver, player, pos, yaw, -gear, Math.max(speed, .04), rate) == CLEAR)
                return new int[]{speed < .09 ? -gear : 0, -steer, 0};
            reverse = 0;
            brakeTicks = 5;
            return waiting();
        }
        int ahead = sweep(level, vehicle, driver, player, pos, yaw, gear, Math.max(speed, .04), rate);
        // The chased player's own ride ahead is the following stop, not an obstruction: wait for it to move on.
        if (ahead == PLAYER) {
            blockedTicks = throttleTicks = 0;
            return waiting();
        }
        if (ahead != CLEAR) {
            if (++blockedTicks > MAX_BLOCKED_TICKS) return null;
            if (entityHit && blockedTicks % 20 == 10) clearGuard(pos);
            // The pad's sentry never steps aside: a long tail stopped by it pulls forward and tries again.
            boolean fixed = !entityHit || longHull && backing && hitEntity instanceof SentryEntity;
            if (blockedTicks % 10 == 0 && fixed && recover(now, "blocked")) reverse = 30;
            return waiting();
        }
        blockedTicks = 0;
        // A wheel can slide along a bay edge below steering speed while the hull stays diagonal.
        boolean sliding = backing && !tracked && speed < .035 && Math.abs(err) > 25 && left < 9;
        if ((speed < .01 || sliding) && !vehicle.groundStartupHolding()) throttleTicks++;
        else throttleTicks = 0;
        if (throttleTicks > 12) {
            if (!backing && !tracked && sentryTurn < 0 && segment + 2 < routeX.length
                    && (routeX[segment + 1] != routeX[segment + 2] || routeZ[segment + 1] != routeZ[segment + 2])
                    && !level.getEntitiesOfClass(SentryEntity.class, vehicle.getBoundingBox().inflate(.1)).isEmpty()) {
                sentryTurn = segment;
            }
            if (!recover(now, "stall")) return waiting();
            reverse = 30;
            brakeTicks = 5;
            throttleTicks = 0;
            return waiting();
        }
        if (!tracked && speed > .035 && Math.abs(err) > 10 && Math.abs(rate) < 14 * speed) {
            float turn = (float) (Math.signum(err) * Math.min(.9, speed * 6));
            if (sweep(level, vehicle, driver, player, pos, yaw, gear, speed, rate + turn) == CLEAR)
                vehicle.turnAiVehicleYawToward(yaw + turn, Math.abs(turn));
        }
        double goal = Math.min(.04 + left * .055, Math.abs(err) > 8 ? .12 : .19);
        return new int[]{speed < goal - .01 ? gear : 0, steer, speed > goal + .03 ? 1 : 0};
    }

    /** A guard standing on foot in the lane is asked to step aside; the hull never touches it. */
    private void clearGuard(Vec3 pos) {
        if (!(hitEntity instanceof Pillager guard) || guard.isPassenger() || guard.isNoAi() || routeX == null) return;
        int i = Math.min(segment, routeX.length - 2);
        double dx = routeX[i + 1] - routeX[i], dz = routeZ[i + 1] - routeZ[i];
        double length = Math.hypot(dx, dz);
        if (length < 1e-6) return;
        double nx = -dz / length, nz = dx / length;
        double side = Math.signum((guard.getX() - pos.x) * nx + (guard.getZ() - pos.z) * nz);
        if (side == 0) side = 1;
        guard.getNavigation().moveTo(guard.getX() + nx * side * 4, guard.getY(), guard.getZ() + nz * side * 4, 1.3);
    }

    /** A pursuit begun inside the yard whose player has since left the apron continues over open ground once through the gate. */
    /** A player in the gate approach: the yard grid cannot thread the narrow gate, so leave by the lane, as for open ground. */
    private void gateLane(Site site, VehicleEntity vehicle) {
        for (var bay : OutpostDrivers.BAYS)
            if (vehicle.getUUID().equals(site.assets.get(bay.key())) && vehicle.position().distanceToSqr(bay.home(site)) < 4) {
                southLane(site, bay, vehicle);
                return;
            }
    }

    private void leaveYard(ServerLevel level, Site site, VehicleEntity vehicle) {
        // The wide grid cannot thread the narrow gate: hand over only once the hull is through it.
        if (OutpostGuards.local(site, vehicle.blockPosition()).getZ() < 50) return;
        for (var bay : OutpostDrivers.BAYS) {
            if (!vehicle.getUUID().equals(site.assets.get(bay.key()))) continue;
            southLane(site, bay, vehicle);
            enterField(site);
            return;
        }
    }

    boolean tick(ServerLevel level, Site site, VehicleEntity vehicle, Pillager driver, ServerPlayer player) {
        if (!player.isAlive() || player.level() != level || player.isSpectator()) return stop(vehicle);
        // Leave the tracked hull room to reverse clear of shell craters around a hostile vehicle.
        gap = field && tracked && player.getVehicle() instanceof VehicleEntity ? 11 : GAP;
        if (!lane && !field && ready && !fieldReturn && outsideApron(site, player.getRootVehicle().blockPosition()))
            leaveYard(level, site, vehicle);
        BlockPos at = OutpostGuards.local(site, player.getRootVehicle().blockPosition());
        if (!lane && !field && !fieldReturn && plannedAt == Long.MIN_VALUE && at.getZ() >= 44 && Math.abs(at.getX() - 24) < 24)
            gateLane(site, vehicle);
        if (lane && !backing && laneX != null && outsideApron(site, player.getRootVehicle().blockPosition())
                && (resting || OutpostGuards.local(site, vehicle.blockPosition()).getZ() >= 50)) {
            outbound = new ArrayList<>();
            enterField(site);
        }
        if (outbound != null && field && !fieldReturn && !lane) recordApproach(vehicle);
        int[] command = step(level, site, vehicle, driver, player, player.getRootVehicle().position());
        if (command == STOP) return stop(vehicle);
        if (command != null) {
            holdTicks = 0;
            return drive(vehicle, command);
        }
        if ((blockedTicks > MAX_BLOCKED_TICKS || noRouteTicks > MAX_NO_ROUTE_TICKS)
                && holdTicks < MAX_HOLD_TICKS && vehicle.onGround() && player.isPassenger()
                && OutpostVehicles.visible(level, site, driver, player, 64)) {
            holdTicks++;
            return drive(vehicle, waiting());
        }
        return stop(vehicle);
    }

    /**
     * Drives the seated guard's vehicle back to {@code bay} with the same grid, route search, swept-hull safety and
     * bounded recovery as the chase, but with no following gap and no chased player: anyone in the way, players
     * included, brakes it. Call every server tick on an instance used only for the return. True while it drives. False,
     * after braking, once it has come to rest at the end of its route (normally within a block of the bay, or the
     * nearest drivable cell to it) or when it gives up: blocked, stalled, no route, or off the yard's floor. Never
     * teleports and never loads chunks. The caller owns timeouts and the dismount.
     */
    boolean returnTo(ServerLevel level, Site site, VehicleEntity vehicle, Pillager driver, Vec3 bay) {
        gap = 0;
        if (fieldReturn) return fieldHome(level, site, vehicle, driver);
        int[] command = step(level, site, vehicle, driver, null, bay);
        if (command == STOP || command == null) return stop(vehicle);
        lastCmd = command;
        if (resting) {
            Vec3 v = vehicle.getDeltaMovement();
            if (v.x * v.x + v.z * v.z < 1e-4 && vehicle.onGround()) return stop(vehicle);
        }
        return drive(vehicle, command);
    }

    /**
     * Home from open ground: the grid takes the hull to the lane's outer end and the lane then carries it forward, nose
     * first, through the narrow gate and the yard to its bay. The gate is only passable along the lane.
     */
    private boolean fieldHome(ServerLevel level, Site site, VehicleEntity vehicle, Pillager driver) {
        if (homeStage == 0) {
            Vec3 end = new Vec3(laneX[laneX.length - 1], vehicle.getY(), laneZ[laneZ.length - 1]);
            int[] command = step(level, site, vehicle, driver, null, end);
            if (command == STOP || command == null) return stop(vehicle);
            lastCmd = command;
            Vec3 v = vehicle.getDeltaMovement();
            boolean arrived = vehicle.position().subtract(end).horizontalDistanceSqr() < 9 && resting
                    && v.x * v.x + v.z * v.z < 1e-3;
            if (!arrived) return drive(vehicle, command);
            int n = laneX.length;
            routeX = new double[n];
            routeZ = new double[n];
            for (int i = 0; i < n; i++) {
                routeX[i] = laneX[n - 1 - i];
                routeZ[i] = laneZ[n - 1 - i];
            }
            if (longHull)
                for (int i = 0; i < LONG_RETURN.length; i++) setCorner(n - 2 - i, longReturn(site, i));
            lane = true;
            backing = false;
            sentryTurn = -1;
            segment = 0;
            resting = false;
            reverse = blockedTicks = recoveries = stalls = throttleTicks = 0;
            brakeTicks = 0;
            checkpoint = null;
            resetLaneProgress();
            homeStage = 1;
            return drive(vehicle, waiting());
        }
        int[] command = step(level, site, vehicle, driver, null, vehicle.position());
        if (command == STOP || command == null) return stop(vehicle);
        lastCmd = command;
        Vec3 v = vehicle.getDeltaMovement();
        if (!(resting && v.x * v.x + v.z * v.z < 1e-3)) return drive(vehicle, command);
        return stop(vehicle);
    }

    private static final int[] STOP = new int[0];

    /** One tick toward {@code target}: the inputs, null when the decision ends the drive, or {@link #STOP} when it cannot run. */
    private int[] step(ServerLevel level, Site site, VehicleEntity vehicle, Pillager driver, ServerPlayer player, Vec3 target) {
        lastPos = vehicle.position();
        if (!vehicle.isAlive() || vehicle.isWrecked() || vehicle.level() != level || vehicle.isPassenger()
                || driver.getVehicle() != vehicle || vehicle.getControllingPassenger() != driver || !driver.isAlive()
                || !level.isPositionEntityTicking(vehicle.blockPosition())) return STOP;
        long now = level.getGameTime();
        if (!ready) {
            if (!vehicle.onGround()) return new int[]{0, 0, 1};
            init(site, vehicle);
        }
        // A fall, a climb or a launch ends the drive. The grid describes one floor.
        if (Math.abs(vehicle.getBoundingBox().minY - floorY) > (field ? 1.6 : 0.6)) return STOP;
        if (lane) return followLane(level, site, vehicle, driver, player);
        Vec3 pos = vehicle.position();
        boolean granted = wantsPlan(now, target) && OutpostPlanBudget.grant(level, now, this);
        if (grid == null && granted)
            grid = OutpostTerrainGrid.shared(level, x0, z0, width, depth, floorY, hullHeight, now,
                    yardMinX, yardMinZ, yardMaxX, yardMaxZ);
        if (grid != null) grid.refresh(level, now);
        if (granted) plan(level, vehicle, driver, pos, target, now);
        float yaw = vehicle.getYRot();
        Vec3 forward = heading(yaw);
        Vec3 velocity = vehicle.getDeltaMovement();
        return decide(now, pos, yaw, Mth.wrapDegrees(yaw - vehicle.yRotO),
                velocity.x * forward.x + velocity.z * forward.z, vehicle.groundStartupHolding(), target,
                (p, y, direction, speed, yawRate) -> sweep(level, vehicle, driver, player, p, y, direction, speed, yawRate));
    }

    // ---------------------------------------------------------------- the decision (pure, fixture-tested)

    boolean wantsPlan(long now, Vec3 target) {
        if (plannedAt == Long.MIN_VALUE || plannedFor == null) return true;
        long age = now - plannedAt;
        double moved = plannedFor.distanceToSqr(target);
        // A player on a fast ride crosses 3 blocks every few ticks: search at most every MIN_REPLAN_TICKS.
        if (moved > 9) return age >= MIN_REPLAN_TICKS;
        if (noRouteTicks > 0 || resting && moved > 0.25) return age >= 10;
        return age >= (resting && moved < 2.25 ? REST_REPLAN_TICKS : REPLAN_TICKS);
    }

    /**
     * One tick's inputs {throttle 1/0/-1, steering 1 right/-1 left/0, brake 1/0}, or null to end the chase.
     * {@code along} is the speed along the hull's heading (negative when reversing).
     */
    int[] decide(long now, Vec3 pos, float yaw, double yawRate, double along, boolean starting, Vec3 target, Sweep sweep) {
        resting = false;
        double toPlayer = Math.hypot(target.x - pos.x, target.z - pos.z);
        double remaining = routeX == null ? 0 : remaining(pos);
        boolean noRoute = routeX == null || routeX.length < 3 && remaining < 0.6 && toPlayer > gap + 3;
        if (!noRoute) noRouteTicks = 0;
        else if (++noRouteTicks > MAX_NO_ROUTE_TICKS) return null;
        if (routeX == null) return waiting();

        boolean returnWithoutRoute = gap == 0 && noRoute && routeX.length == 2
                && routeX[0] == routeX[1] && routeZ[0] == routeZ[1];
        // A failed return plan has no steering target, but a scheduled straight back-off still applies.
        if (returnWithoutRoute && (reverse == 0 || turning)) return waiting();
        double speed = Math.abs(along);
        if (!returnWithoutRoute && (remaining < 0.6 || toPlayer < gap - 0.5 || remaining < 2.5 && toPlayer < gap + 2.5)) {
            reverse = 0;
            redirect = null;
            resting = true;
            recoveries = 0;
            return waiting();
        }
        double[] aim = returnWithoutRoute ? null : lookahead(pos, 2.5 + speed * 8);
        double err = aim == null ? 0 : Mth.wrapDegrees(Math.toDegrees(Math.atan2(-(aim[0] - pos.x), aim[1] - pos.z)) - yaw);
        lastErr = err;
        lastAlong = along;

        if (tracked && !returnWithoutRoute) {
            Vec3 forward = heading(yaw);
            double behind = (pos.x - target.x) * forward.x + (pos.z - target.z) * forward.z;
            if (redirect == null && behind > toPlayer * 0.5 && toPlayer > gap + 3 && Math.abs(err) > 90) {
                redirect = Redirect.BRAKE;
                reverse = brakeTicks = pivotSide = 0;
            }
            if (redirect != null)
                return redirectTrack(now, pos, yaw, yawRate, along, starting, behind, toPlayer, err, sweep);
        }

        // Near enough already: no manoeuvring for a goal well off the bow.
        if (Math.abs(err) > 60 && toPlayer < gap + 3 && reverse == 0 && speed < 0.08) {
            resting = true;
            return waiting();
        }
        if (tracked && reverse == 0 && Math.abs(err) > 60 && speed < 0.08) {
            int side = err > 0 ? 1 : -1;
            if (sweep.test(pos, yaw, 0, 0, side) == CLEAR) {
                checkpoint = null;
                return new int[]{0, side, 1};
            }
            // No room to swing the hull here. A goal behind: back straight toward it (steering centred, so the gear
            // cannot flip the turn). Otherwise creep ahead. Either way, try the pivot again each tick.
            if (Math.abs(err) > 120 && along < 0.02 && sweep.test(pos, yaw, -1, 0.08, 0) == CLEAR) {
                if (!progress(now, pos, along > -0.04 && !starting)) return null;
                return new int[]{along > -0.06 ? -1 : 0, 0, 0};
            }
            if (along > -0.02 && sweep.test(pos, yaw, 1, 0.08, 0) == CLEAR) {
                if (!progress(now, pos, speed < 0.04 && !starting)) return null;
                return new int[]{speed < 0.04 ? 1 : 0, 0, 0};
            }
        }
        // A goal behind the hull: back up with the wheels turned the other way, then drive on. Not for tracks: below the
        // pivot threshold their turn does not reverse with the gear.
        if (!tracked && reverse == 0 && Math.abs(err) > 120 && speed < 0.05 && sweep.test(pos, yaw, -1, 0.08, 0) == CLEAR) {
            reverse = TURN_REVERSE_TICKS;
            turning = true;
        }
        if (reverse > 0) {
            // Still rolling ahead: stop before backing (the sweep astern does not cover forward motion).
            if (along > 0.02) return new int[]{0, 0, 1};
            reverse--;
            boolean done = turning && Math.abs(err) < 70;
            if (!done && sweep.test(pos, yaw, -1, Math.max(speed, 0.08), yawRate) == CLEAR) {
                if (!progress(now, pos, !starting)) return null;
                return new int[]{along > -0.08 ? -1 : 0, turning ? (err > 0 ? -1 : 1) : 0, 0};
            }
            reverse = 0;
        }

        if (returnWithoutRoute) return waiting();

        // Still rolling back after a reverse: stop before driving ahead.
        if (along < -0.02) return new int[]{0, 0, 1};
        int[] command = steer(err, yawRate, speed, targetSpeed(remaining, toPlayer - gap + GAP));
        double probe = Math.max(speed, 0.08);
        lastHit = null;
        entityHit = false;
        int ahead = sweep.test(pos, yaw, 1, probe, yawRate);
        double[] hit = lastHit;
        if (ahead == BLOCKED) {
            // The arc it is on is blocked: try a full turn toward the route's side, then the other way, then running
            // straight, before braking.
            int side = err >= 0 ? 1 : -1;
            for (int i = 0; i < 3; i++) {
                int option = i == 0 ? side : i == 1 ? -side : 0;
                double rate = option * 10 * probe;
                if (rate != yawRate && sweep.test(pos, yaw, 1, probe, rate) == CLEAR) {
                    command[1] = option;
                    ahead = CLEAR;
                    break;
                }
            }
        }
        if (ahead != CLEAR) {
            checkpoint = null;
            clearTicks = 0;
            if (ahead == PLAYER) return new int[]{0, tracked ? 0 : command[1], 1};
            if (++blockedTicks > MAX_BLOCKED_TICKS) return null;
            // Blocked for half a second: give what stopped it a wider berth and plan again.
            if ((blockedTicks == 10 || blockedTicks % 20 == 0) && hit != null) {
                remember(hit, now);
                plannedAt = Long.MIN_VALUE;
            }
            // Blocked for two seconds: back off if there is room, and plan again from there. Bounded.
            if (blockedTicks % 40 == 0 && sweep.test(pos, yaw, -1, 0.08, 0) == CLEAR) {
                if (++recoveries > MAX_RECOVERIES) return null;
                reverse = BACK_OFF_TICKS;
                turning = false;
                plannedAt = Long.MIN_VALUE;
            }
            // Every arc ahead is blocked. Set the wheels for the route only once stopped: steering a hull that is still
            // rolling swings its ends toward what stopped it.
            return new int[]{0, tracked || Math.abs(along) > 0.005 ? 0 : command[1], 1};
        }
        blockedTicks = 0;
        if (++clearTicks >= CLEAR_RESET_TICKS) recoveries = 0;
        if (!progress(now, pos, command[0] != 0 && !starting)) return null;
        return command;
    }

    private int[] redirectTrack(long now, Vec3 pos, float yaw, double yawRate, double along, boolean starting,
                                double behind, double distance, double err, Sweep sweep) {
        // Braking multiplies engine power by at most 0.582 per tick. Six ticks put even full reverse
        // below the 0.05 threshold where VehicleEntity changes the steering sign for a pivot.
        if (redirect == Redirect.BRAKE || redirect == Redirect.SETTLE) {
            if (++brakeTicks <= 6 || Math.abs(along) > 0.005) return waiting();
            redirect = redirect == Redirect.BRAKE ? Redirect.BACK : Redirect.PIVOT;
            reverseStart = pos;
        }
        if (redirect == Redirect.CRAWL) {
            if (behind > 4 && distance > gap + 2 && pos.distanceTo(reverseStart) < 2
                    && Math.abs(along) < 0.06 && sweep.test(pos, yaw, -1, CRAWL_SPEED, 0) == CLEAR) {
                if (!progress(now, pos, !starting)) return null;
                return new int[]{along > -CRAWL_SPEED ? -1 : 0, 0, along < -0.045 ? 1 : 0};
            }
            redirect = Redirect.SETTLE;
            brakeTicks = 0;
            plannedAt = Long.MIN_VALUE;
            return waiting();
        }
        if (redirect == Redirect.BACK) {
            // Hold the gear across replans. Leave enough road for the long nose to swing clear of the bay.
            double speed = Math.max(0.08, -along);
            if (behind > 4 && distance > gap + 2 && pos.distanceTo(reverseStart) < 7
                    && sweep.test(pos, yaw, -1, speed, yawRate) == CLEAR) {
                boolean power = along > -0.10;
                if (!progress(now, pos, power && !starting)) return null;
                return new int[]{power ? -1 : 0, 0, along < -0.14 ? 1 : 0};
            }
            redirect = Redirect.SETTLE;
            brakeTicks = 0;
            plannedAt = Long.MIN_VALUE;
            return waiting();
        }
        if (Math.abs(err) < 22 || distance < gap + 1) {
            redirect = null;
            blockedTicks = 0;
            return waiting();
        }
        int side = pivotSide != 0 ? pivotSide : err > 0 ? 1 : -1;
        int clearance = sweep.test(pos, yaw, 0, 0, side);
        if (clearance == CLEAR) {
            blockedTicks = 0;
            return new int[]{0, side, 1};
        }
        if (clearance == PLAYER) return waiting();
        if (++blockedTicks > MAX_BLOCKED_TICKS) return null;
        if (pivotSide == 0 && blockedTicks % 20 == 1 && Math.abs(err) > 90) {
            boolean clear = true;
            for (int turn = 0; turn < 360 - Math.abs(err); turn += 30) {
                if (sweep.test(pos, yaw - side * turn, 0, 0, -side) != CLEAR) {
                    clear = false;
                    break;
                }
            }
            if (clear) {
                pivotSide = -side;
                return new int[]{0, pivotSide, 1};
            }
        }
        if (behind > 4 && distance > gap + 2 && sweep.test(pos, yaw, -1, 0.08, 0) == CLEAR) {
            redirect = Redirect.BRAKE;
            brakeTicks = 0;
        } else if (behind > 4 && distance > gap + 2 && Math.abs(yawRate) < 0.1
                && sweep.test(pos, yaw, -1, CRAWL_SPEED, 0) == CLEAR) {
            redirect = Redirect.CRAWL;
            reverseStart = pos;
        } else if (now >= nextPulse && Math.abs(yawRate) < 0.2
                && sweep.test(pos, yaw, 0, 0, side * 0.25) == CLEAR) {
            // One steering tick, then let the 0.78 steering decay settle inside the shorter sweep.
            nextPulse = now + 8;
            return new int[]{0, side, 1};
        }
        return waiting();
    }

    private int[] waiting() {
        checkpoint = null;
        return new int[]{0, 0, 1};
    }

    // ---------------------------------------------------------------- setup and grid

    private void init(Site site, VehicleEntity vehicle) {
        // The block-collision hull as it would stand at yaw 0: width along x, length along z.
        AABB hull = vehicle.boundingBoxAtYaw(0);
        int floor = Mth.floor(vehicle.getBoundingBox().minY + 0.5);
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int[] c : new int[][]{{MIN_X, MIN_Z}, {MAX_X, MIN_Z}, {MIN_X, MAX_Z}, {MAX_X, MAX_Z}}) {
            BlockPos p = site.at(c[0], 0, c[1]);
            minX = Math.min(minX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX());
            maxZ = Math.max(maxZ, p.getZ());
        }
        yardMinX = minX;
        yardMinZ = minZ;
        yardMaxX = maxX;
        yardMaxZ = maxZ;
        tracked = vehicle.vehicleData().defaults().engine().type() == EngineType.TRACK;
        configure(floor, Math.max(1, Mth.ceil(hull.maxY - floor - 0.05)), hull.getXsize() / 2, hull.getZsize() / 2,
                hull.getCenter().x - vehicle.getX(), hull.getCenter().z - vehicle.getZ(),
                minX, minZ, maxX - minX + 1, maxZ - minZ + 1);
    }

    void configure(int floorY, int hullHeight, double halfWidth, double halfLength, double offsetX, double offsetZ,
                   int x0, int z0, int width, int depth) {
        this.floorY = floorY;
        this.hullHeight = hullHeight;
        this.halfWidth = halfWidth;
        this.halfLength = halfLength;
        this.offsetX = offsetX;
        this.offsetZ = offsetZ;
        this.x0 = x0;
        this.z0 = z0;
        this.width = width;
        this.depth = depth;
        ready = true;
    }

    private void plan(ServerLevel level, VehicleEntity vehicle, Pillager driver, Vec3 pos, Vec3 target, long now) {
        AABB area = new AABB(x0, floorY - 1, z0, x0 + width, floorY + hullHeight + 1, z0 + depth);
        List<AABB> boxes = new ArrayList<>();
        for (Entity e : level.getEntities(vehicle, area, e -> obstacle(e, vehicle, driver))) boxes.add(e.getBoundingBox());
        planOn(grid.dilated(halfWidth + MARGIN), grid.version(), boxes, pos, vehicle.getYRot(), target, now);
    }

    /**
     * Plan over {@code dilated} (the open cells already kept {@link #MARGIN} plus the half width from closed ones; not
     * modified) with the given obstacle boxes and remembered berths. When nothing it depends on has changed since the
     * last search and the hull is still on the route, the route is kept: a route's remainder is still the cheapest
     * from any point along it.
     */
    void planOn(boolean[] dilated, int version, List<AABB> boxes, Vec3 pos, float yaw, Vec3 target, long now) {
        boolean forced = plannedAt == Long.MIN_VALUE;
        double r = halfWidth + MARGIN;
        int kept = expireBerths(now, boxes);
        if (planCells == null || planCells.length != dilated.length) planCells = new boolean[dilated.length];
        System.arraycopy(dilated, 0, planCells, 0, dilated.length);
        for (AABB b : boxes) closeAround(planCells, b, r);
        if (kept > 0) {
            for (double[] berth : berths)
                if (berth != null) closeAround(planCells, new AABB(berth[0], 0, berth[1], berth[2], 1, berth[3]), r + MEMORY_BERTH);
        }
        // Compare the actual clearance mask. Opposing obstacle motions can cancel in a sum of box coordinates.
        int sx = Mth.floor(pos.x), sz = Mth.floor(pos.z), heading = octant(yaw);
        if (!forced && routeX != null && routeGoal != null && target.distanceToSqr(routeGoal) < 0.25
                && Arrays.equals(previousCells, planCells)
                && (onRoute(pos) || sx == startX && sz == startZ && heading == startHeading
                    && target.distanceToSqr(routeGoal) == 0 && remaining(pos) < 0.6)) {
            plannedAt = now;
            plannedFor = target;
            reuses++;
            return;
        }
        if (kept > 0) {
            setRoute(planCells, pos, yaw, target, now);
            if (routeX == null || routeX.length < 3 && remaining(pos) < 0.6) {
                // The berths leave no way on: forget them; the ordinary clearance still applies.
                java.util.Arrays.fill(berths, null);
                kept = 0;
                System.arraycopy(dilated, 0, planCells, 0, dilated.length);
                for (AABB b : boxes) closeAround(planCells, b, r);
            }
        }
        if (kept == 0) setRoute(planCells, pos, yaw, target, now);
        boolean[] scratch = previousCells;
        previousCells = planCells;
        planCells = scratch;
        routeGoal = target;
        startX = sx;
        startZ = sz;
        startHeading = heading;
        // Neither alignment point is a parking place. Brake on a partial plan and request home next tick.
        if (eastAim != null && routeX != null) {
            int end = routeX.length - 1;
            if (Mth.floor(routeX[end]) != Mth.floor(target.x) || Mth.floor(routeZ[end]) != Mth.floor(target.z)) {
                eastApproach = eastAim = null;
                discardEastRoute();
            }
        }
    }

    /** Within a block of the current route and short of its end. */
    private boolean onRoute(Vec3 pos) {
        if (routeX == null || routeX.length < 2) return false;
        advance(pos);
        double[] p = project(pos, segment);
        return Math.hypot(pos.x - p[0], pos.z - p[1]) < 1 && remaining(pos) >= 0.6;
    }

    /** Keep a wider berth around a spot that stopped the hull, replacing the oldest when full. */
    void remember(double[] hit, long now) {
        int slot = 0;
        for (int i = 0; i < berths.length; i++) {
            if (berths[i] == null || berths[i][0] == hit[0] && berths[i][1] == hit[1]
                    && berths[i][2] == hit[2] && berths[i][3] == hit[3]) {
                slot = i;
                break;
            }
            if (berths[i][4] < berths[slot][4]) slot = i;
        }
        entityBerth[slot] = entityHit;
        berths[slot] = new double[]{hit[0], hit[1], hit[2], hit[3], now + MEMORY_TICKS};
    }

    /** Record the first thing a sweep ran into this tick: {minX, minZ, maxX, maxZ}. */
    void noteHit(double minX, double minZ, double maxX, double maxZ) {
        if (lastHit == null) lastHit = new double[]{minX, minZ, maxX, maxZ};
    }

    private int expireBerths(long now, List<AABB> boxes) {
        int kept = 0;
        for (int i = 0; i < berths.length; i++) {
            double[] b = berths[i];
            if (b == null) continue;
            if (b[4] <= now) berths[i] = null;
            else if (entityBerth[i]) {
                boolean occupied = false;
                for (AABB box : boxes)
                    if (box.maxX > b[0] && box.minX < b[2] && box.maxZ > b[1] && box.minZ < b[3]) {
                        occupied = true;
                        break;
                    }
                if (!occupied) berths[i] = null;
            }
            if (berths[i] != null) kept++;
        }
        return kept;
    }

    /** Close the cells whose centre lies within {@code r} of an entity's box. */
    void closeAround(boolean[] free, AABB entity, double r) {
        AABB box = entity.inflate(r, 0, r);
        for (int gx = Math.max(0, Mth.floor(box.minX - x0)); gx <= Math.min(width - 1, Mth.floor(box.maxX - x0)); gx++)
            for (int gz = Math.max(0, Mth.floor(box.minZ - z0)); gz <= Math.min(depth - 1, Mth.floor(box.maxZ - z0)); gz++) {
                double cx = x0 + gx + 0.5, cz = z0 + gz + 0.5;
                if (cx > box.minX && cx < box.maxX && cz > box.minZ && cz < box.maxZ) free[gx + gz * width] = false;
            }
    }

    /** Plan from the hull's position over the given drivable cells, keeping only the route's corners. */
    void setRoute(boolean[] free, Vec3 pos, float yaw, Vec3 target, long now) {
        plannedAt = now;
        plannedFor = target;
        routeX = routeZ = null;
        int sx = Mth.floor(pos.x) - x0, sz = Mth.floor(pos.z) - z0;
        if (sx < 0 || sz < 0 || sx >= width || sz >= depth) return;
        OutpostRouteSearch search = SEARCH.get();
        int[] cells = search.route(free, width, depth, sx, sz, octant(yaw), tracked, target.x - x0, target.z - z0, gap);
        searches++;
        expanded += search.lastPolled;
        int n = 1;
        for (int i = 1; i < cells.length; i++)
            if (i == cells.length - 1 || cells[i] - cells[i - 1] != cells[i + 1] - cells[i]) n++;
        double[] xs = new double[Math.max(n, 2)], zs = new double[xs.length];
        xs[0] = pos.x;
        zs[0] = pos.z;
        for (int i = 1, k = 1; i < cells.length; i++)
            if (i == cells.length - 1 || cells[i] - cells[i - 1] != cells[i + 1] - cells[i]) {
                xs[k] = x0 + cells[i] % width + 0.5;
                zs[k++] = z0 + cells[i] / width + 0.5;
            }
        if (n == 1) {
            xs[1] = xs[0];
            zs[1] = zs[0];
        }
        routeX = xs;
        routeZ = zs;
        segment = 0;
    }

    private static boolean obstacle(Entity e, VehicleEntity vehicle, Entity driver) {
        return e != driver && e.getRootVehicle() != vehicle && e.isAlive() && !e.isSpectator()
                && (e instanceof LivingEntity || e instanceof VehicleEntity);
    }

    // ---------------------------------------------------------------- route search (pure, fixture-tested)

    /** Cells whose centre keeps {@code r} blocks from every closed cell. Out of bounds counts as closed. */
    static boolean[] dilate(boolean[] open, int width, int depth, double r) {
        boolean[] free = new boolean[open.length];
        int reach = Mth.ceil(r + 0.5);
        int stride = 2 * reach + 1;
        int[] offsets = new int[stride * stride];
        int count = 0, edge = 0;
        for (int dx = -reach; dx <= reach; dx++)
            for (int dz = -reach; dz <= reach; dz++) {
                double ex = Math.max(0, Math.abs(dx) - 0.5), ez = Math.max(0, Math.abs(dz) - 0.5);
                if (ex * ex + ez * ez < r * r) {
                    offsets[count++] = dx + dz * width;
                    edge = Math.max(edge, Math.max(Math.abs(dx), Math.abs(dz)));
                }
            }
        for (int z = edge; z < depth - edge; z++) {
            next:
            for (int cell = z * width + edge; cell < (z + 1) * width - edge; cell++) {
                for (int i = 0; i < count; i++) if (!open[cell + offsets[i]]) continue next;
                free[cell] = true;
            }
        }
        return free;
    }

    /**
     * The cheapest drivable route from the start cell, heading octant {@code startDir}, to the best cell for a following
     * gap of {@code gap} from (px, pz) in grid coordinates. Each step turns 45 degrees at most, and only after two
     * straight steps, so a full turn takes a circle about four cells across, close to a pickup's turning circle. Steps
     * pay for turning and for passing within a block of the clearance limit. A diagonal step needs both side cells
     * free. Returns the cells from the start (just the start when staying is best or nothing else is reachable).
     */
    static int[] route(boolean[] free, int width, int depth, int sx, int sz, int startDir, double px, double pz, double gap) {
        return route(free, width, depth, sx, sz, startDir, false, px, pz, gap);
    }

    /** As above. With {@code pivot} (tracks) the route may leave in any heading, paying for each 45 degrees turned first. */
    static int[] route(boolean[] free, int width, int depth, int sx, int sz, int startDir, boolean pivot, double px,
                       double pz, double gap) {
        return new OutpostRouteSearch().route(free, width, depth, sx, sz, startDir, pivot, px, pz, gap);
    }

    /** Lower is better: route cost, then distance beyond the gap, and a heavy price for ending inside it. */
    static double score(int cost, int x, int z, double px, double pz, double gap) {
        double d = Math.hypot(x + 0.5 - px, z + 0.5 - pz);
        return cost + 100 * Math.max(0, d - gap) + 1000 * Math.max(0, gap - 1 - d);
    }

    /** Octant 0..7 (north, then clockwise) of a Minecraft yaw. */
    static int octant(float yaw) {
        Vec3 f = heading(yaw);
        return Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(f.x, -f.z)) / 45), 8);
    }

    static Vec3 heading(float yaw) {
        double r = Math.toRadians(yaw);
        return new Vec3(-Math.sin(r), 0, Math.cos(r));
    }

    /**
     * {throttle 1 or 0, steering 1 right / -1 left / 0, brake 1 or 0} for a heading error in degrees (positive means
     * the goal is to the right). The wheels keep turning the hull briefly after the key is let go, so the dead band
     * widens with the turn rate.
     */
    static int[] steer(double err, double yawRate, double speed, double want) {
        int steer = Math.abs(err) <= 3 + Math.abs(yawRate) * 2 ? 0 : err > 0 ? 1 : -1;
        double goal = want * Mth.clamp(1 - Math.abs(err) / 75, 0.35, 1);
        return new int[]{speed < goal - 0.01 ? 1 : 0, steer, speed > goal + 0.04 ? 1 : 0};
    }

    /** Slower near the route's end and near the player, so the brakes (about 0.04 a tick) always stop it in time. */
    static double targetSpeed(double remaining, double toPlayer) {
        double v = Math.min(TOP_SPEED, 0.04 + 0.05 * remaining);
        return Math.min(v, 0.04 + 0.04 * Math.max(0, toPlayer - GAP));
    }

    // ---------------------------------------------------------------- following the route

    private double remaining(Vec3 pos) {
        advance(pos);
        double[] p = project(pos, segment);
        double total = Math.hypot(routeX[segment + 1] - p[0], routeZ[segment + 1] - p[1]);
        for (int i = segment + 1; i + 1 < routeX.length; i++)
            total += Math.hypot(routeX[i + 1] - routeX[i], routeZ[i + 1] - routeZ[i]);
        return total;
    }

    private void advance(Vec3 pos) {
        while (segment + 2 < routeX.length && fraction(pos, segment) >= 1) segment++;
    }

    private double fraction(Vec3 pos, int i) {
        double ax = routeX[i], az = routeZ[i], bx = routeX[i + 1], bz = routeZ[i + 1];
        double len = (bx - ax) * (bx - ax) + (bz - az) * (bz - az);
        return len < 1e-6 ? 1 : ((pos.x - ax) * (bx - ax) + (pos.z - az) * (bz - az)) / len;
    }

    private double[] project(Vec3 pos, int i) {
        double t = Mth.clamp(fraction(pos, i), 0, 1);
        return new double[]{routeX[i] + (routeX[i + 1] - routeX[i]) * t, routeZ[i] + (routeZ[i + 1] - routeZ[i]) * t};
    }

    /** The point {@code distance} along the route from the hull's projection onto it. */
    private double[] lookahead(Vec3 pos, double distance) {
        double[] p = project(pos, segment);
        double left = distance;
        for (int i = segment; i + 1 < routeX.length; i++) {
            double ax = i == segment ? p[0] : routeX[i], az = i == segment ? p[1] : routeZ[i];
            double len = Math.hypot(routeX[i + 1] - ax, routeZ[i + 1] - az);
            if (len >= left && len > 1e-6)
                return new double[]{ax + (routeX[i + 1] - ax) * left / len, az + (routeZ[i + 1] - az) * left / len};
            left -= len;
        }
        return new double[]{routeX[routeX.length - 1], routeZ[routeZ.length - 1]};
    }

    /** False after too many 40-tick stretches mostly under power with under half a block of headway. */
    private boolean progress(long now, Vec3 pos, boolean powered) {
        if (checkpoint == null) {
            checkpoint = pos;
            checkpointAt = now;
            throttleTicks = 0;
        }
        if (powered) throttleTicks++;
        if (now - checkpointAt < 40) return true;
        boolean stalled = throttleTicks >= 30 && pos.distanceTo(checkpoint) < 0.5;
        checkpoint = pos;
        checkpointAt = now;
        throttleTicks = 0;
        if (!stalled) return true;
        if (++stalls > MAX_STALLS) return false;
        reverse = BACK_OFF_TICKS;
        turning = false;
        plannedAt = Long.MIN_VALUE;
        return true;
    }

    // ---------------------------------------------------------------- the swept hull

    /**
     * What the hull would meet travelling the next stretch (normally about a second) in {@code direction}
     * (1 ahead, -1 astern) along an arc turning {@code yawRate} degrees a tick. Each footprint is tested exactly, as a
     * rotated rectangle, against each block's collision box, the floor, loaded chunks, the world
     * border, and living entities and vehicles other than its own crew. {@link #PLAYER} when the chased player is the
     * only thing in the way.
     *
     * <p>The footprints overlap heavily, so each block column is read once per sweep and kept for the rest of it, and
     * entities are fetched once for the whole swept area and then tested against each footprint. Chunks are checked
     * before any block is read, as before, so nothing is loaded.
     */
    private int sweep(ServerLevel level, VehicleEntity vehicle, Entity driver, ServerPlayer player, Vec3 pos, float yaw,
                      int direction, double speed, double yawRate) {
        List<double[]> rects = sweptFootprints(pos, yaw, direction, speed, yawRate);
        if (sweepBounds.length < rects.size()) sweepBounds = new AABB[rects.size()];
        int index = 0;
        double uMinX = Double.MAX_VALUE, uMinZ = Double.MAX_VALUE, uMaxX = -Double.MAX_VALUE, uMaxZ = -Double.MAX_VALUE;
        for (double[] rect : rects) {
            AABB box = sweepBounds[index++] = bounds(rect);
            BlockPos low = BlockPos.containing(box.minX, floorY - 1, box.minZ);
            BlockPos high = BlockPos.containing(box.maxX, floorY - 1, box.maxZ);
            if (!level.hasChunksAt(low, high) || !level.isPositionEntityTicking(BlockPos.containing(box.getCenter()))
                    || !level.getWorldBorder().isWithinBounds(box)) return BLOCKED;
            uMinX = Math.min(uMinX, box.minX);
            uMinZ = Math.min(uMinZ, box.minZ);
            uMaxX = Math.max(uMaxX, box.maxX);
            uMaxZ = Math.max(uMaxZ, box.maxZ);
        }
        if (rects.isEmpty()) return CLEAR;
        int cx0 = Mth.floor(uMinX), cz0 = Mth.floor(uMinZ);
        int nx = Mth.floor(uMaxX) - cx0 + 1, nz = Mth.floor(uMaxZ) - cz0 + 1;
        columns.reset(nx * nz, hullHeight);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        index = 0;
        for (double[] rect : rects) {
            AABB box = sweepBounds[index++];
            for (int bx = Mth.floor(box.minX); bx <= Mth.floor(box.maxX); bx++)
                for (int bz = Mth.floor(box.minZ); bz <= Mth.floor(box.maxZ); bz++) {
                    if (!overlaps(rect, bx, bz, bx + 1, bz + 1)) continue;
                    int column = bx - cx0 + (bz - cz0) * nx;
                    if (!columns.read(column)) columns.load(level, cursor, column, bx, bz, floorY, hullHeight,
                            field && !inYard(bx, bz));
                    if (!columns.floor(column)) {
                        noteHit(bx, bz, bx + 1, bz + 1);
                        return BLOCKED;
                    }
                    for (int k = 0, n = columns.solids(column); k < n; k++) {
                        double[] s = columns.solid(column, k);
                        if (overlaps(rect, s[0], s[1], s[2], s[3])) {
                            noteHit(s[0], s[1], s[2], s[3]);
                            return BLOCKED;
                        }
                    }
                }
        }
        boolean sawPlayer = false;
        AABB area = new AABB(uMinX, floorY + 0.05, uMinZ, uMaxX, floorY + hullHeight - 0.05, uMaxZ);
        for (Entity e : level.getEntities(vehicle, area, e -> obstacle(e, vehicle, driver))) {
            AABB b = e.getBoundingBox();
            index = 0;
            for (double[] rect : rects) {
                if (!b.intersects(sweepBounds[index++]) || !overlaps(rect, b.minX, b.minZ, b.maxX, b.maxZ)) continue;
                if (player == null || e != player && e != player.getRootVehicle()) {
                    if (lastHit == null) {
                        entityHit = true;
                        hitEntity = e;
                    }
                    noteHit(b.minX, b.minZ, b.maxX, b.maxZ);
                    return BLOCKED;
                }
                sawPlayer = true;
            }
        }
        return sawPlayer ? PLAYER : CLEAR;
    }

    private boolean inYard(int x, int z) {
        return x >= yardMinX && x <= yardMaxX && z >= yardMinZ && z <= yardMaxZ;
    }

    private AABB[] sweepBounds = new AABB[12];
    private final SweptColumns columns = new SweptColumns();

    /** Block columns read during one sweep: whether the floor is full, and the solid boxes above it. */
    private static final class SweptColumns {
        private int[] stamp = new int[0], count = new int[0];
        private boolean[] floor = new boolean[0];
        private double[][] boxes = new double[0][];
        private int generation, height;

        void reset(int size, int hullHeight) {
            if (stamp.length < size || height != hullHeight) {
                int n = Math.max(size, stamp.length);
                stamp = new int[n];
                count = new int[n];
                floor = new boolean[n];
                boxes = new double[n * hullHeight][];
                height = hullHeight;
                generation = 0;
            }
            if (++generation == 0) {
                java.util.Arrays.fill(stamp, 0);
                generation = 1;
            }
        }

        boolean read(int column) {
            return stamp[column] == generation;
        }

        void load(ServerLevel level, BlockPos.MutableBlockPos cursor, int column, int bx, int bz, int baseY, int hullHeight,
                  boolean tolerant) {
            stamp[column] = generation;
            count[column] = 0;
            int floorY = tolerant ? OutpostTerrainGrid.base(level, cursor, bx, bz, baseY, hullHeight, false) : baseY;
            if (floorY == Integer.MIN_VALUE) {
                floor[column] = false;
                return;
            }
            cursor.set(bx, floorY - 1, bz);
            floor[column] = OutpostTerrainGrid.supportsVehicle(level, cursor);
            if (!floor[column]) {
                // A one-block pothole (a shell crater in the road) is spanned by the hull; deeper holes are not.
                cursor.setY(floorY - 2);
                floor[column] = OutpostTerrainGrid.supportsVehicle(level, cursor)
                        && level.getBlockState(cursor.setY(floorY - 1)).getCollisionShape(level, cursor).isEmpty();
                if (!floor[column]) return;
            }
            for (int dy = 0; dy < hullHeight; dy++) {
                cursor.setY(floorY + dy);
                var shape = level.getBlockState(cursor).getCollisionShape(level, cursor);
                if (shape.isEmpty() || dy == 0 && shape.max(Direction.Axis.Y) <= 0.2) continue;
                AABB solid = shape.bounds();
                double[] box = boxes[column * height + count[column]];
                if (box == null) box = boxes[column * height + count[column]] = new double[4];
                box[0] = bx + solid.minX;
                box[1] = bz + solid.minZ;
                box[2] = bx + solid.maxX;
                box[3] = bz + solid.maxZ;
                count[column]++;
            }
        }

        boolean floor(int column) {
            return floor[column];
        }

        int solids(int column) {
            return count[column];
        }

        double[] solid(int column, int k) {
            return boxes[column * height + k];
        }
    }

    /**
     * Hull footprints at half-block steps along the arc, after the exact pose one tick on, shorter steps for a tracked crawl. Direction 0 is
     * a pivot on the spot: a 30 degree sweep at full steering, scaled down for a single steering pulse.
     */
    List<double[]> sweptFootprints(Vec3 pos, float yaw, int direction, double speed, double yawRate) {
        List<double[]> rects = new ArrayList<>();
        if (direction == 0) {
            double step = Mth.clamp(yawRate, -1, 1) * 5;
            for (int k = 1; k <= 6; k++) rects.add(footprint(pos.x, pos.z, yaw + (float) (step * k)));
            return rects;
        }
        // In a tight bay a full reverse probe can reach the wall well beyond the crawl stopping distance.
        if (tracked && direction < 0 && speed == CRAWL_SPEED) {
            Vec3 f = heading(yaw);
            for (double d = 0.25; d <= 0.75; d += 0.25)
                rects.add(footprint(pos.x - f.x * d, pos.z - f.z * d, yaw));
            return rects;
        }
        double reach = lane ? .65 + speed * 5 : 1.2 + speed * 20;
        double x = pos.x, z = pos.z, y = yaw;
        // The pose one tick on, exactly (no extra width): the arc below starts half a block out and extrapolates the
        // turn, so a hull already beside a wall could clip it with a corner before the first step.
        Vec3 next = heading((float) (yaw + yawRate));
        double[] close = footprint(x + next.x * speed * direction, z + next.z * speed * direction, (float) (yaw + yawRate));
        close[4] -= 0.05;
        close[5] -= 0.05;
        rects.add(close);
        for (double moved = 0.5; moved <= reach + 1e-6; moved += 0.5) {
            Vec3 f = heading((float) y);
            x += f.x * 0.5 * direction;
            z += f.z * 0.5 * direction;
            y += yawRate * 0.5 / Math.max(speed, 0.05);
            rects.add(footprint(x, z, (float) y));
        }
        return rects;
    }

    /** The hull's footprint at a pose: {centre x, centre z, forward x, forward z, half length, half width}, 0.05 wider. */
    double[] footprint(double x, double z, float yaw) {
        double r = Math.toRadians(yaw), sin = Math.sin(r), cos = Math.cos(r);
        return new double[]{x + offsetX * cos - offsetZ * sin, z + offsetX * sin + offsetZ * cos, -sin, cos,
                halfLength + 0.05, halfWidth + 0.05};
    }

    private AABB bounds(double[] rect) {
        double ex = rect[4] * Math.abs(rect[2]) + rect[5] * Math.abs(rect[3]);
        double ez = rect[4] * Math.abs(rect[3]) + rect[5] * Math.abs(rect[2]);
        return new AABB(rect[0] - ex, floorY + 0.05, rect[1] - ez, rect[0] + ex, floorY + hullHeight - 0.05, rect[1] + ez);
    }

    /** Separating-axis test of a footprint against an axis-aligned rectangle in the horizontal plane. Touching is clear. */
    static boolean overlaps(double[] rect, double minX, double minZ, double maxX, double maxZ) {
        double cx = rect[0], cz = rect[1], fx = rect[2], fz = rect[3], hl = rect[4], hw = rect[5];
        double lx = fz, lz = -fx;
        double ex = (maxX - minX) / 2, ez = (maxZ - minZ) / 2;
        double dx = (minX + maxX) / 2 - cx, dz = (minZ + maxZ) / 2 - cz;
        if (Math.abs(dx) >= ex + hl * Math.abs(fx) + hw * Math.abs(lx)) return false;
        if (Math.abs(dz) >= ez + hl * Math.abs(fz) + hw * Math.abs(lz)) return false;
        if (Math.abs(dx * fx + dz * fz) >= hl + ex * Math.abs(fx) + ez * Math.abs(fz)) return false;
        return Math.abs(dx * lx + dz * lz) < hw + ex * Math.abs(lx) + ez * Math.abs(lz);
    }

    // ---------------------------------------------------------------- inputs

    private static boolean drive(VehicleEntity vehicle, int[] command) {
        vehicle.setAiVehicleInput(new VehicleInput(command[0] > 0, command[0] < 0, command[1] < 0, command[1] > 0,
                command[2] != 0, false, false, false, false, false, false, false, -1, false, false, 0, 0));
        return true;
    }

    /** Brake, then hand the guard back to the caller. */
    private static boolean stop(VehicleEntity vehicle) {
        if (vehicle.isAlive()) drive(vehicle, new int[]{0, 0, 1});
        return false;
    }
}
