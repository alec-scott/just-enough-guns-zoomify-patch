package ttv.migami.jeg.faction;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Notices the mobs of a raid or patrol that get nowhere: they stand still, turn on the spot, or come no closer to their target.
 * Every raid and patrol has its own and updates it every 20 ticks.
 */
public final class StuckMobTracker {
    /** A mob stuck for this long may be moved closer to its target. */
    public static final int STUCK_TICKS = 120;
    private static final int UPDATE_INTERVAL_TICKS = 20;
    private static final int MAX_COUNTED = 3;
    private static final double STATIONARY_MOVEMENT_THRESHOLD_SQ = 0.25D;
    private static final float SPIN_YAW_DELTA_DEGREES = 35.0F;
    private static final double DISTANCE_STALL_THRESHOLD = 1.5D;

    private final Map<UUID, Vec3> lastPositions = new HashMap<>();
    private final Map<UUID, Integer> stationaryTicks = new HashMap<>();
    private final Map<UUID, Float> lastYaws = new HashMap<>();
    private final Map<UUID, Integer> spinTicks = new HashMap<>();
    private final Map<UUID, Double> lastTargetDistanceSq = new HashMap<>();
    private final Map<UUID, Integer> distanceStallTicks = new HashMap<>();

    /** Compares the mob with the last update and returns for how many ticks it has been stuck. */
    public int update(UUID mobId, Mob mob, Player target) {
        int stationary = FactionSpawnHelper.updateStationaryTicks(this.lastPositions, this.stationaryTicks, mobId, mob.position(),
                UPDATE_INTERVAL_TICKS, STATIONARY_MOVEMENT_THRESHOLD_SQ);
        int spinning = this.updateSpin(mobId, mob.getYRot());
        int stalled = this.updateDistanceStall(mobId, mob.distanceToSqr(target));
        return Math.max(stationary, Math.max(spinning, stalled));
    }

    private int updateSpin(UUID mobId, float yaw) {
        Float lastYaw = this.lastYaws.put(mobId, yaw);
        if (lastYaw == null || Math.abs(Mth.wrapDegrees(yaw - lastYaw)) < SPIN_YAW_DELTA_DEGREES) {
            this.spinTicks.remove(mobId);
            return 0;
        }
        return this.spinTicks.merge(mobId, UPDATE_INTERVAL_TICKS, Integer::sum);
    }

    private int updateDistanceStall(UUID mobId, double distanceSq) {
        Double lastDistanceSq = this.lastTargetDistanceSq.put(mobId, distanceSq);
        if (lastDistanceSq == null || lastDistanceSq - distanceSq > DISTANCE_STALL_THRESHOLD) {
            this.distanceStallTicks.remove(mobId);
            return 0;
        }
        return this.distanceStallTicks.merge(mobId, UPDATE_INTERVAL_TICKS, Integer::sum);
    }

    /** How many of these mobs have been stuck for {@link #STUCK_TICKS} out of the target's sight; three at most. */
    public int countStuck(ServerLevel level, Collection<UUID> mobIds, Player target) {
        int stuck = 0;
        for (UUID id : mobIds) {
            if (!(level.getEntity(id) instanceof PathfinderMob mob) || target.hasLineOfSight(mob)) {
                continue;
            }
            int ticks = Math.max(this.stationaryTicks.getOrDefault(id, 0),
                    Math.max(this.spinTicks.getOrDefault(id, 0), this.distanceStallTicks.getOrDefault(id, 0)));
            if (ticks >= STUCK_TICKS && ++stuck >= MAX_COUNTED) {
                break;
            }
        }
        return stuck;
    }

    public void clear(UUID mobId) {
        this.lastPositions.remove(mobId);
        this.stationaryTicks.remove(mobId);
        this.lastYaws.remove(mobId);
        this.spinTicks.remove(mobId);
        this.lastTargetDistanceSq.remove(mobId);
        this.distanceStallTicks.remove(mobId);
    }
}
