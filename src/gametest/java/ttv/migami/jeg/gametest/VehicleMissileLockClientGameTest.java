package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleDecoyEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * The missile lock keeps following its target while the search runs only every few ticks (team order
 * 2026-11-27-lav25-lavad/04-cost.md, change (b)): one Mi-28 with its crew holding the seek key on the 9M336, two flying
 * targets ahead. The lock forms on the tick the key goes down, holds while the target is in the cone, drops on the tick
 * its target is discarded, takes the other target within the search interval, and drops when the crew looks away. It
 * also drops on the tick after a search when a wall of blocks or a smoke screen hides the target (review of the shared
 * savings, 2026-11-27): the held lock is re-checked for cover every tick, not only on the search ticks.
 */
public class VehicleMissileLockClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int GROUND_Y = -60;
    private static final int SEARCH_INTERVAL = 4;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("forceload add -48 -48 48 112");
            context.waitTicks(40);
            server.runCommand("tick freeze");
            context.waitTicks(5);
            String result = server.computeOnServer(s -> run(s.overworld()));
            LOG.info("[missile-lock] {}", result);
            server.runCommand("tick unfreeze");
            if (!result.startsWith("ok")) {
                throw new AssertionError(result);
            }
        }
    }

    private static String run(ServerLevel level) {
        VehicleEntity vehicle = ModEntities.MI28.get().create(level, EntitySpawnReason.COMMAND);
        vehicle.snapTo(0.5D, GROUND_Y, 0.5D, 0.0F, 0.0F);
        vehicle.addEnergy(vehicle.maxVehicleEnergy());
        level.addFreshEntity(vehicle);
        Mob crew = EntityType.VILLAGER.create(level, EntitySpawnReason.COMMAND);
        crew.snapTo(vehicle.getX(), vehicle.getY(), vehicle.getZ(), 0.0F, 0.0F);
        crew.setNoAi(true);
        crew.setInvulnerable(true);
        crew.addTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
        level.addFreshEntity(crew);
        crew.startRiding(vehicle, true, true);
        vehicle.selectAiWeaponForSeat(0, 2);
        List<LivingEntity> targets = new ArrayList<>();
        for (double x : new double[] {0.5D, 4.5D}) {
            LivingEntity target = EntityType.ALLAY.create(level, EntitySpawnReason.COMMAND);
            target.snapTo(x, GROUND_Y + 14, 60.0D, 0.0F, 0.0F);
            ((Mob) target).setNoAi(true);
            target.setNoGravity(true);
            level.addFreshEntity(target);
            targets.add(target);
        }
        StringBuilder trace = new StringBuilder();
        String verdict;
        try {
            for (int i = 0; i < 4; i++) {
                aim(vehicle, crew, targets.get(0));
                tickOnce(vehicle);
            }
            if (vehicle.hasMissileLock()) {
                return "lock formed with the key up";
            }
            vehicle.setAiWeaponControl(crew, false, true);
            aim(vehicle, crew, targets.get(0));
            tickOnce(vehicle);
            trace.append("press:").append(vehicle.missileLockTargetId());
            if (vehicle.missileLockTargetId() != targets.get(0).getId()) {
                return "no lock on the tick the key went down; " + trace;
            }
            long searchesBefore = CostCounters.lookTargetSearches;
            long heldBefore = CostCounters.heldLockChecks;
            for (int tick = 0; tick < 12; tick++) {
                aim(vehicle, crew, targets.get(0));
                tickOnce(vehicle);
                trace.append(' ').append(vehicle.missileLockTargetId());
                if (vehicle.missileLockTargetId() != targets.get(0).getId()) {
                    return "lock lost with the target still ahead; " + trace;
                }
            }
            long searches = CostCounters.lookTargetSearches - searchesBefore;
            long heldChecks = CostCounters.heldLockChecks - heldBefore;
            trace.append(" | searches/12:").append(searches).append(" held-checks:").append(heldChecks);
            if (searches != 12 / SEARCH_INTERVAL || heldChecks != 12 - 12 / SEARCH_INTERVAL) {
                return "the search ran " + searches + " times and the held lock was checked " + heldChecks + " times in 12 ticks (" + 12 / SEARCH_INTERVAL + " and " + (12 - 12 / SEARCH_INTERVAL) + " expected); " + trace;
            }
            int deadId = targets.get(0).getId();
            targets.get(0).discard();
            trace.append(" | dead:");
            aim(vehicle, crew, targets.get(1));
            tickOnce(vehicle);
            trace.append(vehicle.missileLockTargetId());
            if (vehicle.missileLockTargetId() == deadId) {
                return "the lock stayed on a discarded target; " + trace;
            }
            // Ticks since the discard, the first one included: the lock on the next target forms within the search interval.
            int reformed = vehicle.missileLockTargetId() == targets.get(1).getId() ? 1 : -1;
            for (int tick = 2; tick <= SEARCH_INTERVAL + 1 && reformed < 0; tick++) {
                aim(vehicle, crew, targets.get(1));
                tickOnce(vehicle);
                trace.append(' ').append(vehicle.missileLockTargetId());
                if (vehicle.missileLockTargetId() == targets.get(1).getId()) {
                    reformed = tick;
                }
            }
            if (reformed < 0 || reformed > SEARCH_INTERVAL) {
                return "no lock on the second target within " + SEARCH_INTERVAL + " ticks of the discard (" + reformed + "); " + trace;
            }
            // Looking away drops the lock at once.
            crew.snapTo(vehicle.getX(), vehicle.getY(), vehicle.getZ(), 90.0F, 0.0F);
            crew.setYHeadRot(90.0F);
            tickOnce(vehicle);
            trace.append(" | away:").append(vehicle.missileLockTargetId());
            if (vehicle.missileLockTargetId() >= 0) {
                return "the lock stayed with the crew looking away; " + trace;
            }
            // Cover appears on the tick after a search: the held lock must drop on that very tick.
            int target = targets.get(1).getId();
            String wall = coverCase(level, vehicle, crew, targets.get(1), true);
            if (wall != null) {
                return "wall: " + wall + "; " + trace;
            }
            String smoke = coverCase(level, vehicle, crew, targets.get(1), false);
            if (smoke != null) {
                return "smoke: " + smoke + "; " + trace;
            }
            if (target != targets.get(1).getId()) {
                return "target changed";
            }
            verdict = "ok: formed on the press, held 12 ticks, dropped the dead target at once, took the next after "
                    + reformed + " ticks, dropped looking away, dropped on the tick after a search when a wall / smoke hid it; " + trace;
        } finally {
            targets.forEach(Entity::discard);
            crew.discard();
            vehicle.discard();
        }
        return verdict;
    }

    /**
     * Forms the lock on the target, runs to a tick that did a full search, then puts cover between them (a wall of
     * stone, or a smoke decoy beside the target) and ticks once: the lock has to be gone. Null when it was.
     */
    private static String coverCase(ServerLevel level, VehicleEntity vehicle, Mob crew, LivingEntity target, boolean wall) {
        int id = target.getId();
        int guard = 0;
        do {
            aim(vehicle, crew, target);
            tickOnce(vehicle);
        } while (vehicle.missileLockTargetId() != id && ++guard < 8);
        if (vehicle.missileLockTargetId() != id) {
            return "no lock to start from";
        }
        guard = 0;
        long searches;
        do {
            searches = CostCounters.lookTargetSearches;
            aim(vehicle, crew, target);
            tickOnce(vehicle);
        } while (CostCounters.lookTargetSearches == searches && ++guard < 8);
        if (CostCounters.lookTargetSearches == searches || vehicle.missileLockTargetId() != id) {
            return "no search tick found with the lock held";
        }
        List<BlockPos> placed = new ArrayList<>();
        VehicleDecoyEntity smoke = null;
        try {
            if (wall) {
                for (int x = -8; x <= 8; x++) {
                    for (int y = GROUND_Y - 2; y <= GROUND_Y + 30; y++) {
                        BlockPos pos = new BlockPos(x, y, 30);
                        level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
                        placed.add(pos);
                    }
                }
            } else {
                Vec3 beside = target.position().add(2.0D, 0.0D, 0.0D);
                smoke = VehicleDecoyEntity.smoke(level, vehicle, beside, new Vec3(0.0D, 0.0D, 1.0D), 0.0F, 0.0F);
                level.addFreshEntity(smoke);
            }
            long heldBefore = CostCounters.heldLockChecks;
            long searchesBefore = CostCounters.lookTargetSearches;
            aim(vehicle, crew, target);
            tickOnce(vehicle);
            if (CostCounters.lookTargetSearches != searchesBefore || CostCounters.heldLockChecks != heldBefore + 1) {
                return "the tick after a search was not a held-lock tick";
            }
            if (vehicle.missileLockTargetId() == id) {
                return "the lock stayed on the hidden target on the tick after the search";
            }
            return null;
        } finally {
            for (BlockPos pos : placed) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            }
            if (smoke != null) {
                smoke.discard();
            }
        }
    }

    /** What the level does for an entity it ticks: tickCount first, then tick(). Calling tick() alone leaves tickCount at 0. */
    private static void tickOnce(VehicleEntity vehicle) {
        vehicle.tickCount++;
        vehicle.tick();
    }

    private static void aim(VehicleEntity vehicle, Mob crew, LivingEntity target) {
        double dy = target.getEyeY() - (vehicle.getY() + 1.6D);
        double flat = Math.hypot(target.getX() - vehicle.getX(), target.getZ() - vehicle.getZ());
        double dx = target.getX() - vehicle.getX();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, target.getZ() - vehicle.getZ()));
        crew.snapTo(vehicle.getX(), vehicle.getY(), vehicle.getZ(), yaw, (float) -Math.toDegrees(Math.atan2(dy, flat)));
        crew.setYHeadRot(yaw);
    }
}
