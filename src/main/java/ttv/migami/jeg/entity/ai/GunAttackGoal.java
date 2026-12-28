package ttv.migami.jeg.entity.ai;

import ttv.migami.jeg.outpost.Outposts;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.entity.GrenadeEntity;
import ttv.migami.jeg.faction.raid.FactionRaidManager;
import ttv.migami.jeg.gun.BulletPenetrationHelper;
import ttv.migami.jeg.gun.GunStats;
import ttv.migami.jeg.init.ModDataComponents;
import ttv.migami.jeg.item.GunItem;
import ttv.migami.jeg.network.NetworkHandler;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public class GunAttackGoal<T extends PathfinderMob> extends Goal {
    private static final float GUNNER_BREAK_REACH = 3.25F;
    private static final int TERRAIN_PLACE_COOLDOWN_TICKS = 4;
    private static final int PROACTIVE_TERRAIN_PLACE_COOLDOWN_TICKS = 8;
    private static final int TERRAIN_EDIT_WINDOW_TICKS = 120;
    private static final int TERRAIN_MAX_EDITS_PER_WINDOW = 4;
    private static final int TERRAIN_MAX_CONSECUTIVE_ACTIONS_WITHOUT_PROGRESS = 3;
    private static final int LOCAL_ROUTE_MAX_DEPTH = 6;
    private static final int LOCAL_ROUTE_MAX_PLACED_BLOCKS = 3;
    private static final int LOCAL_ROUTE_MAX_BROKEN_BLOCKS = 2;
    private static final int LOCAL_ROUTE_MAX_HORIZONTAL_RADIUS = 4;
    private static final int LOCAL_ROUTE_MAX_VERTICAL_DEVIATION = 2;
    private static final double TERRAIN_MIN_DISTANCE_SQR = 4.0D;
    private static final double PROACTIVE_TERRAIN_HEIGHT_ADVANTAGE = 0.75D;
    private static final double DIRECT_PATH_REACH_MARGIN = 2.0D;
    private static final double TERRAIN_PROGRESS_DISTANCE_DELTA = 0.75D;
    private static final int ZBB_PATH_END_BREAK_BUILD_DISTANCE = 6;
    private static final int ZBB_CUSTOM_STUCK_TICKS_TO_BREAK_BUILD = 40;
    private static final int SPIN_STUCK_THRESHOLD_TICKS = 8;
    private static final float SPIN_STUCK_YAW_DELTA_DEGREES = 35.0F;
    private static final int ZBB_DANGEROUS_BLOCKS_SEARCH_RADIUS = 1;
    private static final long ZBB_BREAK_COOLDOWN_TICKS = 20L;
    private static final long ZBB_BUILD_COOLDOWN_TICKS = 20L;
    private static final long ZBB_DANGEROUS_SCAN_COOLDOWN_TICKS = 20L;
    private static final long ZBB_BUILD_PROTECTION_TICKS = 15L;
    private static final Set<Block> ZBB_DANGEROUS_BLOCKS = Set.of(
        Blocks.FIRE,
        Blocks.SOUL_FIRE,
        Blocks.CAMPFIRE,
        Blocks.SOUL_CAMPFIRE,
        Blocks.CACTUS,
        Blocks.MAGMA_BLOCK,
        Blocks.SWEET_BERRY_BUSH,
        Blocks.WITHER_ROSE,
        Blocks.POWDER_SNOW,
        Blocks.LAVA,
        Blocks.COBWEB
    );

    protected final T shooter;
    protected final double speedModifier;
    protected int seeTime;
    protected int attackTime;
    protected final float attackRadiusSqr;
    protected boolean strafingClockwise;
    protected boolean strafingBackwards;
    protected int strafingTime;

    protected int reloadTick = 0;
    protected boolean isReloading = false;

    protected boolean isPanicked = false;
    protected int panickTimer = 0;

    protected AIType aiType = AIType.TACTICAL;

    protected Vec3 lastKnownPosition;

    private final float spreadModifier;
    private static final int TERRAIN_PATH_RECHECK_TICKS = 6;
    private FailedPursuit failedPursuit;
    private BlockPos lastTerrainEditOrigin;

    protected BlockPos terrainBreakTarget;
    protected float terrainBreakProgress;
    protected int terrainBreakTicks;
    protected int terrainLastBreakStage = -1;
    protected int terrainPlaceCooldown = 0;
    protected int terrainEditWindowTicks = 0;
    protected int terrainEditsInWindow = 0;
    protected int terrainConsecutiveActionsWithoutProgress = 0;
    protected BlockPos lastPlacedSupportPos;
    protected long lastPlacedSupportGameTime = Long.MIN_VALUE;
    protected static final int SUPPORT_BREAK_PROTECTION_TICKS = 80;
    protected static final int TERRAIN_STANCE_HEADROOM_REQUIRED = 2;
    private long zbbBreakCooldownUntil = Long.MIN_VALUE;
    private long zbbBuildCooldownUntil = Long.MIN_VALUE;
    private long zbbDangerousCooldownUntil = Long.MIN_VALUE;
    private int zbbCustomStuckTicks = 0;
    private Vec3 zbbLastStuckCheckPos;
    private float spinStuckLastYaw;
    private int spinStuckTicks = 0;
    private final BlockPos.MutableBlockPos zbbLiftCurrentMobPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos zbbLiftBeforeJumpMobPos = new BlockPos.MutableBlockPos();
    private ZbbLiftState zbbLiftState = ZbbLiftState.IDLE;
    private final BlockPos.MutableBlockPos zbbBridgeFrontBlockPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos zbbBridgeBelowMobPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos zbbBridgeBelowFrontPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos zbbBridgeTwoBelowFrontPos = new BlockPos.MutableBlockPos();
    private final Map<BlockPos, Integer> zbbBlockDamage = new HashMap<>();
    private final Map<BlockPos, Integer> zbbBlockProgressIds = new HashMap<>();
    private final Map<BlockPos, Long> zbbProtectedBuiltBlocks = new HashMap<>();
    private static final AtomicInteger ZBB_NEXT_BLOCK_PROGRESS_ID = new AtomicInteger(1);
    private LiftExecutionState liftExecutionState = LiftExecutionState.IDLE;
    private BlockPos liftAnchorPos;
    private int liftExecutionTicks = 0;

    public GunAttackGoal(T shooter, double stopRange, float speedModifier, AIType aiType, int difficulty) {
        this.shooter = shooter;
        this.speedModifier = speedModifier;
        this.attackTime = -1;
        this.attackRadiusSqr = (float) (stopRange * stopRange);
        this.aiType = aiType;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));

        if (this.shooter.getTarget() != null) {
            this.lastKnownPosition = this.shooter.getTarget().position();
        }

        this.spreadModifier = 1.0F / Math.max(1, difficulty);
    }

    @Override
    public boolean canUse() {
        if (this.shooter.getTarget() == null || !this.isHoldingGun() || this.shooter.getTarget().isDeadOrDying()) {
            return false;
        }

        if (this.shooter instanceof net.minecraft.world.entity.monster.zombie.Drowned && this.shooter.entityTags().contains("DrownedGunner")) {
            return isInWaterOrShade();
        }

        return true;
    }

    private boolean isInWaterOrShade() {
        if (this.shooter.isInWater()) {
            return true;
        }

        BlockPos pos = this.shooter.blockPosition();
        boolean isRaining = this.shooter.level().isRaining();
        boolean isNight = !this.shooter.level().canSeeSky(pos);
        long dayTime = this.shooter.level().getOverworldClockTime() % 24000L;
        boolean isDarkTime = dayTime > 12500L && dayTime < 23500L;

        return isRaining || isNight || !isDarkTime;
    }

    protected boolean isHoldingGun() {
        return this.shooter.getMainHandItem().getItem() instanceof GunItem;
    }

    @Override
    public void start() {
        super.start();
        this.shooter.setAggressive(true);
    }

    @Override
    public void stop() {
        super.stop();
        this.failedPursuit = null;
        this.lastTerrainEditOrigin = null;
        this.shooter.setAggressive(false);
        this.seeTime = 0;
        this.attackTime = -1;
        this.shooter.stopUsingItem();
        this.reloadTick = 0;
        this.isReloading = false;
        this.terrainPlaceCooldown = 0;
        this.terrainEditWindowTicks = 0;
        this.terrainEditsInWindow = 0;
        this.terrainConsecutiveActionsWithoutProgress = 0;
        this.liftExecutionState = LiftExecutionState.IDLE;
        this.liftAnchorPos = null;
        this.liftExecutionTicks = 0;
        this.zbbBreakCooldownUntil = Long.MIN_VALUE;
        this.zbbBuildCooldownUntil = Long.MIN_VALUE;
        this.zbbDangerousCooldownUntil = Long.MIN_VALUE;
        this.zbbCustomStuckTicks = 0;
        this.zbbLastStuckCheckPos = null;
        this.spinStuckLastYaw = this.shooter.getYRot();
        this.spinStuckTicks = 0;
        this.zbbLiftState = ZbbLiftState.IDLE;
        this.zbbBlockDamage.clear();
        this.zbbBlockProgressIds.clear();
        this.zbbProtectedBuiltBlocks.clear();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        LivingEntity target = this.shooter.getTarget();
        ItemStack heldItem = this.shooter.getMainHandItem();

        if (target != null && heldItem.getItem() instanceof GunItem gunItem) {
            GunStats stats = gunItem.getStats();
            if (this.terrainPlaceCooldown > 0) --this.terrainPlaceCooldown;
            if (this.terrainEditWindowTicks > 0 && --this.terrainEditWindowTicks == 0) {
                this.terrainEditsInWindow = 0;
            }
            if (this.lastTerrainEditOrigin != null && !this.lastTerrainEditOrigin.equals(this.shooter.blockPosition())) {
                this.terrainConsecutiveActionsWithoutProgress = 0;
                this.lastTerrainEditOrigin = null;
            }

            double distanceToTarget = this.shooter.distanceToSqr(target.getX(), target.getY(), target.getZ());
            boolean defendingPost = false;
            if (this.shooter instanceof Pillager guard && target instanceof ServerPlayer player && Outposts.isGuard(guard)) {
                if (!Outposts.canFireAt(guard, player)) return;
                defendingPost = true;
            }
            boolean canSeeTarget = defendingPost || this.shooter.getSensing().hasLineOfSight(target) || BulletPenetrationHelper.hasLineOfSightThroughPenetrable(this.shooter, target);
            boolean sawTargetPreviously = this.seeTime > 0;

            if (canSeeTarget != sawTargetPreviously) {
                this.seeTime = 0;
            }

            if (this.isReloading) {
                ++this.seeTime;
            } else if (canSeeTarget) {
                this.lastKnownPosition = new Vec3(target.getX(), target.getY(), target.getZ());
                ++this.seeTime;
            } else {
                --this.seeTime;
            }

            if (this.aiType == AIType.COWARD &&
                (this.shooter.getHealth() < (this.shooter.getMaxHealth() / 3) || this.shooter.invulnerableTime != 0)) {
                this.isPanicked = true;
                this.panickTimer = 20;
            }

            if (this.isPanicked) {
                this.resetTerrainBreakTarget();
                Vec3 vec3 = DefaultRandomPos.getPos(this.shooter, 5, 4);
                if (vec3 != null) {
                    this.shooter.getNavigation().moveTo(vec3.x, vec3.y, vec3.z, this.speedModifier);
                }
                this.panickTimer--;
            }

            if (this.panickTimer <= 0) {
                this.isPanicked = false;
            }

            if (gunItem.usesLoadedAmmo()) {
                Integer ammoComponent = heldItem.get(ModDataComponents.GUN_AMMO.get());
                int currentAmmo = ammoComponent != null ? ammoComponent : 0;
                if (currentAmmo <= 0) {
                    this.resetTerrainBreakTarget();
                    if (!this.isReloading) {
                        if (this.aiType != AIType.RECKLESS) {
                            Vec3 coverLocation = findCoverLocation();
                            this.shooter.getNavigation().moveTo(coverLocation.x, coverLocation.y, coverLocation.z, 1.2D);
                        }
                        this.isReloading = true;
                        this.reloadTick = Math.max(20, stats.totalReloadTime());
                        playReloadSound(stats);
                    } else if (this.reloadTick == 0) {
                        finishReload(heldItem, stats);
                        this.isReloading = false;
                    } else {
                        --this.reloadTick;
                    }
                }
            }

            if (!this.isReloading && !this.isPanicked) {
                // A guard can shoot a visible pilot even when no walking route reaches the aircraft.
                boolean shouldUseBuildPursuit = !defendingPost && (!canSeeTarget
                        || this.shouldUseZbbBreakAndBuild((ServerLevel) this.shooter.level(), target));
                if (!shouldUseBuildPursuit) {
                    this.resetTerrainStateForVisibleTarget();
                } else {
                    this.pursue(target, this.speedModifier);
                    this.tickZbbUnseenRuntime(target);
                    double targetEyeY = target.getEyeY();
                    this.shooter.getLookControl().setLookAt(target.getX(), targetEyeY, target.getZ());
                    this.shooter.lookAt(EntityAnchorArgument.Anchor.FEET, target.getBoundingBox().getCenter());
                    return;
                }
            }

            if (canSeeTarget && this.shooter.level().getRandom().nextFloat() < 0.1F && this.aiType == AIType.TACTICAL) {
                Vec3 flankingPosition = findFlankingPosition(this.lastKnownPosition, target);
                if (flankingPosition != null) {
                    this.shooter.getNavigation().moveTo(flankingPosition.x, flankingPosition.y, flankingPosition.z, this.speedModifier);
                }
            }

            if (!this.isReloading && !this.isPanicked) {
                if (distanceToTarget <= this.attackRadiusSqr && this.seeTime >= 20) {
                    this.shooter.getNavigation().stop();
                    ++this.strafingTime;
                } else if (this.aiType == AIType.RECKLESS) {
                    this.pursue(target, this.speedModifier);
                    this.strafingTime = -1;
                } else {
                    this.pursue(target, 1.0F);
                    this.strafingTime = -1;
                }

                if (this.strafingTime >= 20) {
                    if (this.shooter.getRandom().nextFloat() < 0.3) {
                        this.strafingClockwise = !this.strafingClockwise;
                    }
                    if (this.shooter.getRandom().nextFloat() < 0.3) {
                        this.strafingBackwards = !this.strafingBackwards;
                    }
                    this.strafingTime = 0;
                }

                if (this.strafingTime > -1) {
                    if (distanceToTarget > (double) (this.attackRadiusSqr * 0.75F)) {
                        this.strafingBackwards = false;
                    } else if (distanceToTarget < (double) (this.attackRadiusSqr * 0.25F)) {
                        this.strafingBackwards = true;
                    }
                    this.shooter.getMoveControl().strafe(this.strafingBackwards ? -0.5F : 0.5F, this.strafingClockwise ? 0.5F : -0.5F);
                }

                boolean canShoot = gunItem.usesLoadedAmmo() ?
                    (heldItem.get(ModDataComponents.GUN_AMMO.get()) != null ? heldItem.get(ModDataComponents.GUN_AMMO.get()) : 0) > 0 : true;

                if (canShoot && --this.attackTime <= 0 && this.seeTime >= -20 && this.seeTime >= 10) {
                    shoot(target, gunItem, stats);
                    this.attackTime = gunnerFireDelay(stats);
                }
            }

            double targetEyeY = target.getEyeY();
            this.shooter.getLookControl().setLookAt(target.getX(), targetEyeY, target.getZ());
            this.shooter.lookAt(EntityAnchorArgument.Anchor.FEET, target.getBoundingBox().getCenter());
        }
    }


    private static boolean groundNavigationBlocked(Mob mob) {
        // Mob.getNavigation delegates to a controlled mount. Mirror GroundPathNavigation.canUpdatePath on its owner.
        while (mob.getControlledVehicle() instanceof Mob mount) {
            mob = mount;
        }
        return !mob.onGround() && !mob.isInLiquid() && !mob.isPassenger();
    }

    private record FailedPursuit(LivingEntity target, BlockPos origin, BlockPos destination, Path path, boolean endsHere,
                                 boolean groundRefusal, Direction direction, BlockPos front, BlockState floor,
                                 BlockState feet, BlockState head, long retryAt) {
        boolean unchanged(PathfinderMob mob, LivingEntity current) {
            Level level = mob.level();
            return current == target && level.getGameTime() < retryAt
                && origin.equals(mob.blockPosition()) && destination.equals(current.blockPosition())
                && (!groundRefusal || (mob.getNavigation() instanceof GroundPathNavigation && groundNavigationBlocked(mob)))
                && direction == pursuitDirection(mob, current)
                && level.getBlockState(front.below()) == floor && level.getBlockState(front) == feet
                && level.getBlockState(front.above()) == head;
        }
    }

    private void pursue(LivingEntity target, double speed) {
        var navigation = this.shooter.getNavigation();
        Path before = navigation.getPath();
        FailedPursuit last = this.failedPursuit;
        boolean unchanged = last != null && last.unchanged(this.shooter, target);
        if (unchanged && navigation.isDone()) {
            // The piglin brain can clear a finished one-node path before the next goal tick.
            if (before == last.path || (before == null && last.endsHere && last.path.isDone())) {
                return;
            }
        }

        boolean moving = navigation.moveTo(target, speed);
        Path path = navigation.getPath();
        if (moving && path == before) {
            this.failedPursuit = unchanged && path == last.path ? last : null;
            return;
        }
        this.failedPursuit = null;
        BlockPos origin = this.shooter.blockPosition();
        boolean endsHere = path != null && !path.canReach() && path.getNodeCount() == 1
            && origin.equals(path.getNodePos(0));
        if (moving && !endsHere) {
            return;
        }
        Level level = this.shooter.level();
        Direction direction = pursuitDirection(this.shooter, target);
        BlockPos front = direction == null ? origin : origin.relative(direction);
        boolean groundRefusal = !moving && navigation instanceof GroundPathNavigation && groundNavigationBlocked(this.shooter);
        this.failedPursuit = new FailedPursuit(target, origin, target.blockPosition(), path, endsHere, groundRefusal,
            direction, front, level.getBlockState(front.below()),
            level.getBlockState(front), level.getBlockState(front.above()),
            level.getGameTime() + TERRAIN_PATH_RECHECK_TICKS);
    }

    private boolean tickZbbUnseenRuntime(LivingEntity target) {
        if (!(this.shooter.level() instanceof ServerLevel level) || target == null) {
            return false;
        }

        this.cleanupZbbStorages(level);
        if (!level.getGameRules().get(GameRules.MOB_GRIEFING)) {
            return false;
        }

        if (this.shouldForceWallLift(level, target)) {
            Direction direction = this.getHorizontalDirectionTo(target.position().subtract(this.shooter.position()));
            if (direction != null && this.zbbTryImmediateWallSelfLift(level, this.shooter.blockPosition(), direction)) {
                return true;
            }
        }

        boolean acted = false;
        if (this.shouldUseZbbBreakAndBuild(level, target)) {
            acted = this.tickZbbBreakAndBuildState(level, target);
        } else {
            this.tickZbbDefaultState(level);
        }

        return acted;
    }

    private boolean shouldUseZbbBreakAndBuild(ServerLevel level, LivingEntity target) {
        if (this.zbbLiftState != ZbbLiftState.IDLE) {
            return true;
        }

        Path path = this.shooter.getNavigation().getPath();
        if (path == null) {
            return true;
        }

        if (this.isZbbCustomStuck(path)) {
            return true;
        }

        boolean hasActivePath = !path.isDone() && path.getNodeCount() > 0;
        boolean pathCanReachTarget = path.canReach();
        if (hasActivePath && pathCanReachTarget) {
            return false;
        }

        Node endNode = path.getEndNode();
        if (endNode == null) {
            return true;
        }

        double mobToEndNodeDistanceSq = this.shooter.distanceToSqr(endNode.x + 0.5D, endNode.y, endNode.z + 0.5D);
        boolean hasPartialPathAndMobReachedItsEnd = !pathCanReachTarget && mobToEndNodeDistanceSq < (double) (ZBB_PATH_END_BREAK_BUILD_DISTANCE * ZBB_PATH_END_BREAK_BUILD_DISTANCE);
        if (hasPartialPathAndMobReachedItsEnd) {
            return true;
        }

        if (path.isDone()) {
            double mobToTargetDistanceSq = this.shooter.distanceToSqr(target);
            if (mobToTargetDistanceSq > (double) (ZBB_PATH_END_BREAK_BUILD_DISTANCE * ZBB_PATH_END_BREAK_BUILD_DISTANCE)) {
                return true;
            }
        }

        return false;
    }

    private boolean isZbbCustomStuck(Path path) {
        if (this.shooter.getTarget() == null || path == null || path.isDone()) {
            this.zbbCustomStuckTicks = 0;
            this.zbbLastStuckCheckPos = null;
            this.spinStuckLastYaw = this.shooter.getYRot();
            this.spinStuckTicks = 0;
            return false;
        }

        Vec3 currentPos = this.shooter.position();
        if (this.zbbLastStuckCheckPos == null) {
            this.zbbLastStuckCheckPos = currentPos;
            this.zbbCustomStuckTicks = 0;
            this.spinStuckLastYaw = this.shooter.getYRot();
            this.spinStuckTicks = 0;
            return false;
        }

        double movedSq = currentPos.distanceToSqr(this.zbbLastStuckCheckPos);
        float currentYaw = this.shooter.getYRot();
        float yawDelta = Math.abs(Mth.degreesDifference(currentYaw, this.spinStuckLastYaw));
        this.zbbLastStuckCheckPos = currentPos;
        this.spinStuckLastYaw = currentYaw;
        if (movedSq < 0.0009D) {
            this.zbbCustomStuckTicks++;
            if (yawDelta >= SPIN_STUCK_YAW_DELTA_DEGREES) {
                this.spinStuckTicks++;
            } else {
                this.spinStuckTicks = 0;
            }
        } else {
            this.zbbCustomStuckTicks = 0;
            this.spinStuckTicks = 0;
        }
        return this.zbbCustomStuckTicks >= ZBB_CUSTOM_STUCK_TICKS_TO_BREAK_BUILD
            || this.spinStuckTicks >= SPIN_STUCK_THRESHOLD_TICKS;
    }

    private boolean tickZbbBreakAndBuildState(ServerLevel level, LivingEntity target) {
        boolean acted = this.tickZbbAdjustHeight(level, target);
        acted |= this.tickZbbClearObstacles(level, target);
        if (this.zbbLiftState == ZbbLiftState.IDLE) {
            acted |= this.tickZbbDetourOrBuildAroundUnbreakable(level, target);
            acted |= this.tickZbbMitigateDangerousBlocks(level);
        }
        return acted;
    }

    private void tickZbbDefaultState(ServerLevel level) {
        this.tickZbbMitigateDangerousBlocks(level);
    }

    private boolean tickZbbAdjustHeight(ServerLevel level, LivingEntity target) {
        int mobX = Mth.floor(this.shooter.getX());
        int mobY = Mth.floor(this.shooter.getY());
        int mobZ = Mth.floor(this.shooter.getZ());
        int targetY = Mth.floor(target.getY());
        this.zbbLiftCurrentMobPos.set(mobX, mobY, mobZ);

        for (int i = 0; i < 2; i++) {
            ZbbLiftState prevState = this.zbbLiftState;
            switch (this.zbbLiftState) {
                case IDLE -> {
                    if (this.zbbAdjustIdle(level, targetY)) {
                        this.zbbLiftState = ZbbLiftState.JUMPING;
                    }
                }
                case JUMPING -> {
                    if (this.zbbAdjustJumping()) {
                        this.zbbLiftState = ZbbLiftState.WAITING_FOR_BLOCK;
                    }
                }
                case WAITING_FOR_BLOCK -> {
                    if (this.zbbAdjustWaitingForBlock(level, targetY)) {
                        this.zbbLiftState = ZbbLiftState.IDLE;
                    }
                }
            }
            if (this.zbbLiftState == ZbbLiftState.WAITING_FOR_BLOCK || this.zbbLiftState == prevState) {
                break;
            }
        }
        return this.zbbLiftState != ZbbLiftState.IDLE;
    }

    private boolean zbbAdjustIdle(ServerLevel level, int targetY) {
        if (targetY <= this.zbbLiftCurrentMobPos.getY() + 1) {
            return false;
        }
        BlockPos blockAboveUs = this.getNearestCollidingBlockWithHitbox(level, this.shooter, new Vec3(0.0D, 1.0D, 0.0D));
        BlockPos posUnderBottomCenter = this.getZbbBlockUnderBottomCenter();
        return (blockAboveUs == null || this.isZbbFreePass(level, blockAboveUs)) && this.zbbCanBuild(level, posUnderBottomCenter.above());
    }

    private boolean zbbAdjustJumping() {
        this.zbbLiftBeforeJumpMobPos.set(this.zbbLiftCurrentMobPos.getX(), this.zbbLiftCurrentMobPos.getY(), this.zbbLiftCurrentMobPos.getZ());
        this.shooter.getJumpControl().jump();
        return true;
    }

    private boolean zbbAdjustWaitingForBlock(ServerLevel level, int targetY) {
        int startY = this.zbbLiftBeforeJumpMobPos.getY();
        double currentY = this.shooter.getY();
        double verticalSpeed = this.shooter.getDeltaMovement().y;
        if (targetY <= startY + 1 || this.shooter.onGround() || verticalSpeed < 0.0D) {
            return true;
        }
        if (currentY < startY + 1) {
            return false;
        }
        BlockPos posUnderBottomCenter = this.getZbbBlockUnderBottomCenter();
        if (this.zbbTryRawBuild(level, posUnderBottomCenter)) {
            this.zbbFreeze();
            return true;
        }
        if (this.zbbTryBreak(level, posUnderBottomCenter)) {
            this.zbbFreeze();
        }
        return true;
    }

    private boolean tickZbbClearObstacles(ServerLevel level, LivingEntity target) {
        double randomMultiplier = Mth.randomBetween(this.shooter.getRandom(), 0.01F, 1.0F);
        double checkDistance = 0.9D * randomMultiplier;
        Vec3 directionToTarget = target.position().subtract(this.shooter.position()).normalize();
        if (directionToTarget.lengthSqr() < 1.0E-6D) {
            return false;
        }
        BlockPos blockToBreak = this.getNearestCollidingBlockWithHitbox(level, this.shooter, directionToTarget.scale(checkDistance));
        return blockToBreak != null && this.zbbTryBreak(level, blockToBreak);
    }

    private boolean tickZbbDetourOrBuildAroundUnbreakable(ServerLevel level, LivingEntity target) {
        Direction direction = this.getHorizontalDirectionTo(target.position().subtract(this.shooter.position()));
        if (direction == null) {
            return this.tickZbbBridge(level, target);
        }

        RouteObstacleType obstacleType = this.getRouteObstacleType(level, target, false, direction);
        if (obstacleType != RouteObstacleType.UNBREAKABLE) {
            return this.tickZbbBridge(level, target);
        }

        if (this.tickZbbDetourAroundUnbreakable(level, target)) {
            return true;
        }

        if (this.tickZbbBuildBypassOverUnbreakable(level, target, direction)) {
            return true;
        }

        return this.tickZbbBridge(level, target);
    }

    private boolean tickZbbBuildBypassOverUnbreakable(ServerLevel level, LivingEntity target, Direction direction) {
        BlockPos shooterPos = this.shooter.blockPosition();
        BlockPos frontPos = shooterPos.relative(direction);

        if (this.zbbTryImmediateWallSelfLift(level, shooterPos, direction)) {
            return true;
        }

        TerrainPlan stepPlan = this.tryPlanForwardStep(level, target);
        if (stepPlan != null && this.executeTerrainPlan(level, target, false, this.shooter.distanceToSqr(target), stepPlan)) {
            return true;
        }

        if (this.zbbCanBuildBypassAt(level, frontPos.below(), TerrainAction.PLACE_BRIDGE, target)
            && this.canMoveIntoSupportSpace(level, frontPos)
            && level.getBlockState(frontPos.below().below()).isFaceSturdy(level, frontPos.below().below(), Direction.UP)) {
            return this.zbbTryBuildBypass(level, frontPos.below(), TerrainAction.PLACE_BRIDGE, target);
        }

        BlockPos fallbackSupportPos = shooterPos.below();
        if (this.zbbCanBuildBypassAt(level, fallbackSupportPos, TerrainAction.PLACE_BRIDGE, target)
            && this.canOccupyTwoBlockStance(level, shooterPos)
            && level.getBlockState(fallbackSupportPos.below()).isFaceSturdy(level, fallbackSupportPos.below(), Direction.UP)) {
            return this.zbbTryBuildBypass(level, fallbackSupportPos, TerrainAction.PLACE_BRIDGE, target);
        }

        return false;
    }

    private boolean zbbTryImmediateWallSelfLift(ServerLevel level, BlockPos selfLiftPos, Direction direction) {
        BlockPos frontPos = selfLiftPos.relative(direction);
        boolean hardFrontBlocked = this.isUnbreakableObstacle(level, frontPos, Config.gunnerTerrainBreakMaxTier())
            || this.isUnbreakableObstacle(level, frontPos.above(), Config.gunnerTerrainBreakMaxTier());
        if (!hardFrontBlocked || !this.canForceWallSelfLift(level, selfLiftPos)) {
            return false;
        }
        if (!this.placeSupportBlock(level, selfLiftPos, PlacementIntent.REACTIVE)) {
            return false;
        }
        this.zbbBuildCooldownUntil = level.getGameTime() + ZBB_BUILD_COOLDOWN_TICKS;
        this.zbbProtectedBuiltBlocks.put(selfLiftPos.immutable(), level.getGameTime() + ZBB_BUILD_PROTECTION_TICKS);
        return true;
    }

    private boolean canForceWallSelfLift(ServerLevel level, BlockPos selfLiftPos) {
        return this.zbbCanBuild(level, selfLiftPos)
            && level.getBlockState(selfLiftPos.below()).isFaceSturdy(level, selfLiftPos.below(), Direction.UP)
            && this.hasSelfLiftHeadroom(level, selfLiftPos);
    }

    private boolean shouldForceWallLift(ServerLevel level, LivingEntity target) {
        Direction direction = this.getHorizontalDirectionTo(target.position().subtract(this.shooter.position()));
        if (direction == null) {
            return false;
        }
        BlockPos selfLiftPos = this.shooter.blockPosition();
        BlockPos frontPos = selfLiftPos.relative(direction);
        return (this.isUnbreakableObstacle(level, frontPos, Config.gunnerTerrainBreakMaxTier())
                || this.isUnbreakableObstacle(level, frontPos.above(), Config.gunnerTerrainBreakMaxTier()))
            && this.canForceWallSelfLift(level, selfLiftPos)
            && this.isBreakBuildPathFailure(level, target, this.shooter.distanceToSqr(target));
    }

    private boolean tickZbbDetourAroundUnbreakable(ServerLevel level, LivingEntity target) {
        Path path = this.shooter.getNavigation().getPath();
        if (path == null || path.isDone()) return false;
        LocalRouteResult route = this.searchLocalRoute(level, target, false);
        if (route == null || route.plans().isEmpty()) {
            return false;
        }

        TerrainPlan first = route.plans().getFirst();
        if (first.action() != TerrainAction.STEP_UP && first.action() != TerrainAction.NONE) {
            return false;
        }

        for (TerrainPlan plan : route.plans()) {
            if (plan.action() == TerrainAction.BREAK_OBSTACLE) {
                return false;
            }
            if (plan.action() == TerrainAction.PLACE_BRIDGE || plan.action() == TerrainAction.PLACE_SELF_LIFT) {
                return false;
            }
        }

        return this.executeTerrainPlan(level, target, false, this.shooter.distanceToSqr(target), first);
    }

    private boolean tickZbbBridge(ServerLevel level, LivingEntity target) {
        int mobX = Mth.floor(this.shooter.getX());
        int mobY = Mth.floor(this.shooter.getY());
        int mobZ = Mth.floor(this.shooter.getZ());
        int targetY = Mth.floor(target.getY());
        this.updateZbbFrontBlock(target);
        Direction direction = this.getHorizontalDirectionTo(target.position().subtract(this.shooter.position()));
        if (direction == null) {
            return false;
        }
        if (this.getRouteObstacleType(level, target, false, direction) == RouteObstacleType.UNBREAKABLE) {
            return false;
        }
        this.zbbBridgeBelowMobPos.set(mobX, mobY - 1, mobZ);
        this.zbbBridgeBelowFrontPos.set(this.zbbBridgeFrontBlockPos.getX(), this.zbbBridgeFrontBlockPos.getY() - 1, this.zbbBridgeFrontBlockPos.getZ());
        this.zbbBridgeTwoBelowFrontPos.set(this.zbbBridgeFrontBlockPos.getX(), this.zbbBridgeFrontBlockPos.getY() - 2, this.zbbBridgeFrontBlockPos.getZ());

        boolean acted = false;
        boolean belowUsEmpty = this.getNearestCollidingBlockWithHitbox(level, this.shooter, new Vec3(0.0D, -1.0D, 0.0D)) == null;
        if (belowUsEmpty && targetY >= mobY) {
            if (this.zbbTryRawBuild(level, this.zbbBridgeBelowMobPos)) {
                this.zbbFreeze();
                acted = true;
            }
        }

        boolean frontEmpty = this.isZbbFreePass(level, this.zbbBridgeFrontBlockPos);
        boolean belowFrontEmpty = this.isZbbFreePass(level, this.zbbBridgeBelowFrontPos);
        boolean below2FrontEmpty = this.isZbbFreePass(level, this.zbbBridgeTwoBelowFrontPos);
        if (frontEmpty && belowFrontEmpty && below2FrontEmpty) {
            if (this.zbbTryRawBuild(level, this.zbbBridgeBelowFrontPos)) {
                this.zbbFreeze();
                acted = true;
            } else if (this.zbbTryBreak(level, this.zbbBridgeBelowFrontPos)) {
                this.zbbFreeze();
                acted = true;
            }
        }
        return acted;
    }

    private boolean tickZbbMitigateDangerousBlocks(ServerLevel level) {
        long now = level.getGameTime();
        if (now < this.zbbDangerousCooldownUntil) {
            return false;
        }
        BlockPos dangerous = this.findNearestBlockInHitbox(level, this.shooter, ZBB_DANGEROUS_BLOCKS_SEARCH_RADIUS, state -> this.isZbbDangerous(level, state));
        this.zbbDangerousCooldownUntil = now + ZBB_DANGEROUS_SCAN_COOLDOWN_TICKS;
        if (dangerous == null) {
            return false;
        }
        if (!this.zbbTryRawBuild(level, dangerous)) {
            return this.zbbTryBreak(level, dangerous);
        }
        return true;
    }

    private boolean zbbCanBreak(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return level.isLoaded(pos)
            && this.zbbBreakCooldownUntil <= level.getGameTime()
            && !state.isAir()
            && !this.isProtectedRecentSupport(level, pos)
            && !this.zbbProtectedBuiltBlocks.containsKey(pos)
            && BulletPenetrationHelper.canGunnerBreakBlock(level, state, Config.gunnerTerrainBreakMaxTier());
    }

    private boolean zbbTryBreak(ServerLevel level, BlockPos pos) {
        if (!this.zbbCanBreak(level, pos)) {
            return false;
        }

        BlockState state = level.getBlockState(pos);
        int blockHealth = this.zbbGetBlockHealth(level, pos, state);
        int newDamage = this.zbbGetDamageToBlocks(level, pos, state);
        int totalDamage = this.zbbBlockDamage.getOrDefault(pos, 0) + newDamage;
        int progressId = this.zbbBlockProgressIds.computeIfAbsent(pos.immutable(), ignored -> ZBB_NEXT_BLOCK_PROGRESS_ID.getAndIncrement());

        if (totalDamage >= blockHealth) {
            level.destroyBlockProgress(progressId, pos, -1);
            if (level.destroyBlock(pos, false)) this.failedPursuit = null;
            this.zbbBlockDamage.remove(pos);
            this.zbbBlockProgressIds.remove(pos);
        } else {
            this.zbbBlockDamage.put(pos.immutable(), totalDamage);
            int stage = Math.max(-1, Math.min(9, Mth.floor((float) totalDamage / (float) blockHealth * 10.0F) - 1));
            level.destroyBlockProgress(progressId, pos, stage);
            this.shooter.swing(InteractionHand.MAIN_HAND);
        }

        this.zbbBreakCooldownUntil = level.getGameTime() + ZBB_BREAK_COOLDOWN_TICKS;
        return true;
    }

    private boolean zbbCanBuild(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos)
            && this.zbbBuildCooldownUntil <= level.getGameTime()
            && this.canPlaceSupportBlock(level, pos);
    }

    private boolean zbbCanBuildBypassAt(ServerLevel level, BlockPos supportPos, TerrainAction action, LivingEntity target) {
        return this.zbbCanBuild(level, supportPos)
            && this.isSafeSupportPlacement(level, action, supportPos, target);
    }

    private boolean zbbTryBuildBypass(ServerLevel level, BlockPos pos, TerrainAction action, LivingEntity target) {
        if (!this.zbbCanBuildBypassAt(level, pos, action, target)) {
            return false;
        }
        return this.zbbTryBuild(level, pos);
    }

    private boolean zbbTryRawBuild(ServerLevel level, BlockPos pos) {
        return this.zbbTryBuild(level, pos);
    }

    private boolean zbbTryBuild(ServerLevel level, BlockPos pos) {
        if (!this.zbbCanBuild(level, pos)) {
            return false;
        }
        if (!this.placeSupportBlock(level, pos, PlacementIntent.REACTIVE)) {
            return false;
        }
        this.zbbBuildCooldownUntil = level.getGameTime() + ZBB_BUILD_COOLDOWN_TICKS;
        this.zbbProtectedBuiltBlocks.put(pos.immutable(), level.getGameTime() + ZBB_BUILD_PROTECTION_TICKS);
        return true;
    }

    private void zbbFreeze() {
        int blockX = this.shooter.blockPosition().getX();
        int blockZ = this.shooter.blockPosition().getZ();
        double centerX = blockX + 0.5D;
        double centerZ = blockZ + 0.5D;
        double currentY = this.shooter.getY();
        double currentVelY = this.shooter.getDeltaMovement().y;
        this.shooter.getMoveControl().setWantedPosition(centerX, currentY, centerZ, 0.0D);
        this.shooter.setDeltaMovement(0.0D, currentVelY, 0.0D);
    }

    private int zbbGetBlockHealth(ServerLevel level, BlockPos pos, BlockState state) {
        float hardness = state.getDestroySpeed(level, pos);
        if (hardness < 0.0F) {
            return Integer.MAX_VALUE;
        }
        hardness = Math.min(hardness, 50.0F);
        return Math.max(1, (int) (hardness * 6.0F));
    }

    private int zbbGetDamageToBlocks(ServerLevel level, BlockPos pos, BlockState state) {
        int baseDamage = 3;
        double width = this.shooter.getBbWidth();
        double height = this.shooter.getBbHeight();
        double baseVolume = 0.6D * 0.6D * 1.95D;
        double mobVolume = width * width * height;
        double hitboxMultiplier = mobVolume / baseVolume;
        double finalHitboxMultiplier = 1.0D + (hitboxMultiplier - 1.0D) * 0.5D;
        ItemStack mainHand = this.shooter.getMainHandItem();
        ItemStack offHand = this.shooter.getOffhandItem();
        float destroySpeed = Math.max(mainHand.getDestroySpeed(state), offHand.getDestroySpeed(state));
        float toolMultiplier = Mth.clamp(destroySpeed, 1.0F, 30.0F);
        double finalToolMultiplier = 1.0D + (toolMultiplier - 1.0D) * 0.5D;
        return Math.max(1, (int) Math.round(baseDamage * finalHitboxMultiplier * finalToolMultiplier));
    }

    private void updateZbbFrontBlock(LivingEntity target) {
        AABB box = this.shooter.getBoundingBox();
        double dx = target.getX() - this.shooter.getX();
        double dz = target.getZ() - this.shooter.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-6D) {
            this.zbbBridgeFrontBlockPos.set(this.shooter.getX(), this.shooter.getY(), this.shooter.getZ());
            return;
        }
        dx /= len;
        dz /= len;
        double frontX = dx > 0.0D ? box.maxX : box.minX;
        double frontZ = dz > 0.0D ? box.maxZ : box.minZ;
        frontX += dx;
        frontZ += dz;
        this.zbbBridgeFrontBlockPos.set(Mth.floor(frontX), Mth.floor(box.minY), Mth.floor(frontZ));
    }

    private BlockPos getZbbBlockUnderBottomCenter() {
        AABB box = this.shooter.getBoundingBox();
        double centerX = (box.minX + box.maxX) * 0.5D;
        double bottomY = box.minY;
        double centerZ = (box.minZ + box.maxZ) * 0.5D;
        return new BlockPos(Mth.floor(centerX), Mth.floor(bottomY - 1.0D), Mth.floor(centerZ));
    }

    private boolean isZbbDangerous(ServerLevel level, BlockState state) {
        if (!ZBB_DANGEROUS_BLOCKS.contains(state.getBlock())) {
            return false;
        }
        if (state.getBlock() instanceof CampfireBlock) {
            return state.getValue(CampfireBlock.LIT);
        }
        return true;
    }

    private boolean isZbbFreePass(ServerLevel level, BlockPos pos) {
        BlockState blockState = level.getBlockState(pos);
        return blockState.isAir() || blockState.getCollisionShape(level, pos).isEmpty();
    }

    private void cleanupZbbStorages(ServerLevel level) {
        long now = level.getGameTime();
        this.zbbProtectedBuiltBlocks.entrySet().removeIf(entry -> entry.getValue() < now);
        this.zbbBlockDamage.entrySet().removeIf(entry -> {
            BlockPos pos = entry.getKey();
            if (level.getBlockState(pos).isAir()) {
                Integer progressId = this.zbbBlockProgressIds.remove(pos);
                if (progressId != null) {
                    level.destroyBlockProgress(progressId, pos, -1);
                }
                return true;
            }
            return false;
        });
    }

    private BlockPos getNearestCollidingBlockWithHitbox(ServerLevel level, PathfinderMob mob, Vec3 offset) {
        AABB hitbox = mob.getBoundingBox().move(offset);
        return this.findNearestMatchingBlock(level, hitbox, mob.getBoundingBox().getCenter(), state -> !state.isAir(), true);
    }

    private BlockPos findNearestBlockInHitbox(ServerLevel level, PathfinderMob mob, double inflate, java.util.function.Predicate<BlockState> predicate) {
        AABB scanBox = mob.getBoundingBox().inflate(inflate);
        return this.findNearestMatchingBlock(level, scanBox, mob.getBoundingBox().getCenter(), predicate, false);
    }

    private BlockPos findNearestMatchingBlock(ServerLevel level, AABB scanBox, Vec3 origin, java.util.function.Predicate<BlockState> predicate, boolean requireCollision) {
        VoxelShape hitboxShape = Shapes.create(scanBox);
        BlockPos nearest = null;
        double bestDist = Double.MAX_VALUE;
        int minX = Mth.floor(scanBox.minX);
        int minY = Mth.floor(scanBox.minY);
        int minZ = Mth.floor(scanBox.minZ);
        int maxX = Mth.floor(scanBox.maxX - 1.0E-7D);
        int maxY = Mth.floor(scanBox.maxY - 1.0E-7D);
        int maxZ = Mth.floor(scanBox.maxZ - 1.0E-7D);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    pos.set(x, y, z);
                    BlockState state = level.getBlockState(pos);
                    if (!predicate.test(state)) {
                        continue;
                    }
                    if (requireCollision) {
                        VoxelShape collisionShape = state.getCollisionShape(level, pos);
                        if (collisionShape.isEmpty()) {
                            continue;
                        }
                        if (!collisionShape.bounds().move(pos.getX(), pos.getY(), pos.getZ()).intersects(scanBox)) {
                            continue;
                        }
                        if (!Shapes.joinIsNotEmpty(collisionShape.move(pos.getX(), pos.getY(), pos.getZ()), hitboxShape, BooleanOp.AND)) {
                            continue;
                        }
                    }
                    double dx = (x + 0.5D) - origin.x;
                    double dy = (y + 0.5D) - origin.y;
                    double dz = (z + 0.5D) - origin.z;
                    double dist = dx * dx + dy * dy + dz * dz;
                    if (dist < bestDist) {
                        bestDist = dist;
                        nearest = pos.immutable();
                    }
                }
            }
        }
        return nearest;
    }

    private boolean canOccupyTwoBlockStance(ServerLevel level, BlockPos stancePos) {
        for (int i = 0; i < TERRAIN_STANCE_HEADROOM_REQUIRED; i++) {
            if (!level.getBlockState(stancePos.above(i)).canBeReplaced()) {
                return false;
            }
        }
        return true;
    }

    private boolean isSafeSupportPlacement(ServerLevel level, TerrainAction action, BlockPos placePos, LivingEntity target) {
        if (placePos == null || !Config.gunnerTerrainPlacementEnabled() || !level.isLoaded(placePos)
                || !this.canPlaceSupportBlock(level, placePos)) {
            return false;
        }

        BlockPos resultingStance = switch (action) {
            case STEP_UP, PLACE_BRIDGE, PLACE_SELF_LIFT -> placePos.above();
            default -> null;
        };
        if (resultingStance == null) {
            return false;
        }
        BlockState support = Config.gunnerTerrainSupportBlockState();
        return support.isFaceSturdy(level, placePos, Direction.UP)
            && this.canOccupyTwoBlockStance(level, resultingStance)
            && (action == TerrainAction.PLACE_SELF_LIFT || level.isUnobstructed(support, placePos, CollisionContext.empty()))
            && (target == null || this.canContinueAboveSupport(level, resultingStance, target));
    }

    private boolean isBreakBuildPathFailure(ServerLevel level, LivingEntity target, double distanceToTarget) {
        Path path = this.shooter.getNavigation().getPath();
        return path == null || path.isDone() || this.isPartialPathExhausted(level, path, target, distanceToTarget);
    }

    private boolean shouldUseTunnelBypassUnderWall(ServerLevel level, BlockPos stancePos, Direction direction, LivingEntity target) {
        BlockPos frontPos = stancePos.relative(direction);
        if (!this.isUnbreakableObstacle(level, frontPos, Config.gunnerTerrainBreakMaxTier())
            || !this.isUnbreakableObstacle(level, frontPos.above(), Config.gunnerTerrainBreakMaxTier())) {
            return false;
        }

        BlockPos lowerPos = stancePos.below();
        BlockPos lowerFrontPos = frontPos.below();
        if (!this.isWithinLocalRouteBounds(lowerPos) || !this.isWithinLocalRouteBounds(lowerFrontPos)) {
            return false;
        }
        if (!this.isStandableLocalRoutePosition(level, lowerPos) || !this.isStandableLocalRoutePosition(level, lowerFrontPos)) {
            return false;
        }
        return this.canContinueFromSimulatedStance(level, lowerFrontPos, target);
    }

    private boolean isPlacedSupportBlock(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).is(Config.gunnerTerrainSupportBlockState().getBlock());
    }

    private boolean isProtectedRecentSupport(ServerLevel level, BlockPos pos) {
        if (this.lastPlacedSupportPos == null || !this.lastPlacedSupportPos.equals(pos)) {
            return false;
        }
        if (!this.isPlacedSupportBlock(level, pos)) {
            return false;
        }
        return level.getGameTime() - this.lastPlacedSupportGameTime <= SUPPORT_BREAK_PROTECTION_TICKS;
    }

    private void recordPlacedSupport(ServerLevel level, BlockPos pos) {
        this.lastPlacedSupportPos = pos.immutable();
        this.lastPlacedSupportGameTime = level.getGameTime();
    }

    private boolean isPathMeaningfullyAdvancing(ServerLevel level, Path path, LivingEntity target, double distanceToTarget) {
        if (path == null || path.isDone()) {
            return false;
        }
        if (distanceToTarget <= this.attackRadiusSqr) {
            return true;
        }
        if (path.canReach()) {
            return true;
        }
        return !this.isPartialPathExhausted(level, path, target, distanceToTarget);
    }

    private boolean isPartialPathExhausted(ServerLevel level, Path path, LivingEntity target, double distanceToTarget) {
        if (path == null) {
            return false;
        }

        Node endNode = path.getEndNode();
        if (endNode == null) {
            return path.isDone() && distanceToTarget > this.attackRadiusSqr;
        }

        double endX = endNode.x + 0.5D;
        double endY = endNode.y;
        double endZ = endNode.z + 0.5D;
        double shooterToEndDistanceSq = this.shooter.distanceToSqr(endX, endY, endZ);
        double targetToEndDistanceSq = target.distanceToSqr(endX, endY, endZ);
        boolean reachedPathEnd = shooterToEndDistanceSq <= Math.max(4.0D, TERRAIN_PROGRESS_DISTANCE_DELTA * TERRAIN_PROGRESS_DISTANCE_DELTA * 4.0D);
        boolean targetStillFarFromEnd = targetToEndDistanceSq > Math.max(9.0D, this.attackRadiusSqr);
        if (!reachedPathEnd || !targetStillFarFromEnd) {
            return false;
        }

        return !this.canContinueFromSimulatedStance(level, BlockPos.containing(endX, endY, endZ), target);
    }

    private RouteObstacleType getRouteObstacleType(ServerLevel level, LivingEntity target, boolean canSeeTarget, Direction direction) {
        return this.getRouteObstacleTypeFromStance(level, this.shooter.blockPosition(), target, canSeeTarget, direction);
    }

    private BlockPos[] getImmediateObstacleCandidates(BlockPos stancePos, Direction direction) {
        BlockPos frontPos = stancePos.relative(direction);
        BlockPos secondFrontPos = frontPos.relative(direction);
        return new BlockPos[] {
            frontPos,
            frontPos.above(),
            frontPos.above(2),
            secondFrontPos,
            secondFrontPos.above()
        };
    }

    private LocalRouteResult searchLocalRoute(ServerLevel level, LivingEntity target, boolean canSeeTarget) {
        Direction direction = this.getHorizontalDirectionTo(target.position().subtract(this.shooter.position()));
        if (direction == null) {
            return null;
        }

        RouteObstacleType routeObstacle = this.getRouteObstacleType(level, target, canSeeTarget, direction);
        boolean allowBreakExpansion = routeObstacle != RouteObstacleType.UNBREAKABLE;

        java.util.PriorityQueue<LocalRouteNode> open = new java.util.PriorityQueue<>((a, b) -> Double.compare(a.score(), b.score()));
        java.util.HashSet<String> visited = new java.util.HashSet<>();
        for (BlockPos startPos : this.getLocalRouteStartPositions(level, target)) {
            open.add(new LocalRouteNode(startPos, direction, List.of(), 0, 0, 0, this.estimateRouteScore(startPos, target, 0, 0, 0)));
        }

        while (!open.isEmpty()) {
            LocalRouteNode node = open.poll();
            if (!visited.add(this.routeVisitedKey(node))) {
                continue;
            }

            if (this.canRejoinPathFrom(level, node.position(), target)) {
                return new LocalRouteResult(node.history());
            }

            if (node.depth() >= LOCAL_ROUTE_MAX_DEPTH) {
                continue;
            }

            if (routeObstacle == RouteObstacleType.UNBREAKABLE) {
                this.expandWalkSuccessors(level, target, node, open);
                this.expandTunnelSuccessor(level, target, node, open);
                this.expandPlaceLiftSuccessor(level, target, node, open);
                this.expandBridgeSuccessor(level, target, node, open);
            } else {
                this.expandWalkSuccessors(level, target, node, open);
                this.expandPlaceLiftSuccessor(level, target, node, open);
                this.expandBridgeSuccessor(level, target, node, open);
            }
            if (allowBreakExpansion) {
                this.expandBreakSuccessor(level, target, canSeeTarget, node, open);
            }
        }

        return null;
    }

    private List<BlockPos> getLocalRouteStartPositions(ServerLevel level, LivingEntity target) {
        List<BlockPos> starts = new ArrayList<>();
        BlockPos origin = this.shooter.blockPosition();
        starts.add(origin);
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos candidate = origin.relative(dir);
            if (this.isWithinLocalRouteBounds(candidate) && this.isStandableLocalRoutePosition(level, candidate)) {
                starts.add(candidate);
            }
        }
        BlockPos lower = origin.below();
        if (this.isWithinLocalRouteBounds(lower) && this.isStandableLocalRoutePosition(level, lower)) {
            starts.add(lower);
        }
        return starts;
    }

    private void expandWalkSuccessors(ServerLevel level, LivingEntity target, LocalRouteNode node, java.util.PriorityQueue<LocalRouteNode> open) {
        Direction preferredDirection = this.getHorizontalDirectionTo(target.position().subtract(Vec3.atCenterOf(node.position())));
        for (Direction stepDirection : Direction.Plane.HORIZONTAL) {
            BlockPos nextPos = node.position().relative(stepDirection);
            if (!this.isWithinLocalRouteBounds(nextPos)) {
                continue;
            }
            if (!this.isStandableLocalRoutePosition(level, nextPos)) {
                continue;
            }
            double cost = preferredDirection != null && stepDirection == preferredDirection ? 0.75D : 1.5D;
            open.add(this.routeNodeFrom(node, nextPos, stepDirection, LocalRouteAction.WALK, null, cost));
        }
    }

    private void expandPlaceLiftSuccessor(ServerLevel level, LivingEntity target, LocalRouteNode node, java.util.PriorityQueue<LocalRouteNode> open) {
        if (node.placedBlocks() >= LOCAL_ROUTE_MAX_PLACED_BLOCKS) {
            return;
        }
        if (target.getY() <= node.position().getY() + PROACTIVE_TERRAIN_HEIGHT_ADVANTAGE) {
            return;
        }
        if (!this.canPlaceSelfLift(level, node.position()) || !this.hasSelfLiftHeadroom(level, node.position())) {
            return;
        }
        BlockPos nextPos = node.position().above();
        if (!this.isWithinLocalRouteBounds(nextPos)) {
            return;
        }
        TerrainPlan plan = new TerrainPlan(TerrainAction.PLACE_SELF_LIFT, node.position(), null, PlacementIntent.REACTIVE);
        open.add(this.routeNodeFrom(node, nextPos, node.direction(), LocalRouteAction.PLACE_SELF_LIFT, plan, 4.0D));
    }

    private void expandBridgeSuccessor(ServerLevel level, LivingEntity target, LocalRouteNode node, java.util.PriorityQueue<LocalRouteNode> open) {
        if (node.placedBlocks() >= LOCAL_ROUTE_MAX_PLACED_BLOCKS) {
            return;
        }
        BlockPos frontPos = node.position().relative(node.direction());
        BlockPos bridgePos = frontPos.below();
        if (!this.isWithinLocalRouteBounds(frontPos) || !this.canPlaceForwardBridge(level, bridgePos, frontPos)) {
            return;
        }
        TerrainPlan plan = new TerrainPlan(TerrainAction.PLACE_BRIDGE, bridgePos, null, PlacementIntent.REACTIVE);
        open.add(this.routeNodeFrom(node, frontPos, node.direction(), LocalRouteAction.PLACE_BRIDGE, plan, 5.0D));
    }

    private void expandTunnelSuccessor(ServerLevel level, LivingEntity target, LocalRouteNode node, java.util.PriorityQueue<LocalRouteNode> open) {
        if (node.depth() >= LOCAL_ROUTE_MAX_DEPTH - 2) {
            return;
        }
        Direction direction = node.direction();
        if (direction == null || !this.shouldUseTunnelBypassUnderWall(level, node.position(), direction, target)) {
            return;
        }

        BlockPos lowerPos = node.position().below();
        BlockPos lowerFrontPos = lowerPos.relative(direction);
        if (!this.isStandableLocalRoutePosition(level, lowerPos) || !this.isStandableLocalRoutePosition(level, lowerFrontPos)) {
            return;
        }

        open.add(this.routeNodeFrom(node, lowerPos, direction, LocalRouteAction.WALK, null, 2.5D));
        open.add(this.routeNodeFrom(node, lowerFrontPos, direction, LocalRouteAction.WALK, null, 3.0D));
    }

    private void expandBreakSuccessor(ServerLevel level, LivingEntity target, boolean canSeeTarget, LocalRouteNode node, java.util.PriorityQueue<LocalRouteNode> open) {
        if (node.brokenBlocks() >= LOCAL_ROUTE_MAX_BROKEN_BLOCKS) {
            return;
        }

        Direction directionToTarget = this.getHorizontalDirectionTo(target.position().subtract(Vec3.atCenterOf(node.position())));
        Direction breakDirection = directionToTarget != null ? directionToTarget : node.direction();
        if (breakDirection == null) {
            return;
        }

        BlockPos obstacle = this.findBreakableObstacleFromStance(level, node.position(), breakDirection, target, canSeeTarget);
        if (obstacle == null || !this.isWithinLocalRouteBounds(obstacle)) {
            return;
        }

        TerrainPlan plan = new TerrainPlan(TerrainAction.BREAK_OBSTACLE, null, obstacle, PlacementIntent.REACTIVE);
        open.add(this.routeNodeFrom(node, node.position(), breakDirection, LocalRouteAction.BREAK_OBSTACLE, plan, 7.0D));
    }

    private LocalRouteNode routeNodeFrom(LocalRouteNode parent, BlockPos nextPos, Direction nextDirection, LocalRouteAction action, TerrainPlan plan, double actionCost) {
        ArrayList<TerrainPlan> history = new ArrayList<>(parent.history());
        int placed = parent.placedBlocks();
        int broken = parent.brokenBlocks();
        if (plan != null) {
            history.add(plan);
            if (action == LocalRouteAction.PLACE_BRIDGE || action == LocalRouteAction.PLACE_SELF_LIFT) {
                placed++;
            } else if (action == LocalRouteAction.BREAK_OBSTACLE) {
                broken++;
            }
        }
        double score = parent.score() + actionCost + this.estimateRouteScore(nextPos, this.shooter.getTarget(), parent.depth() + 1, placed, broken);
        return new LocalRouteNode(nextPos, nextDirection, history, parent.depth() + 1, placed, broken, score);
    }

    private double estimateRouteScore(BlockPos pos, LivingEntity target, int depth, int placed, int broken) {
        return pos.distManhattan(target.blockPosition()) + depth + (placed * 3.0D) + (broken * 5.0D);
    }

    private boolean canRejoinPathFrom(ServerLevel level, BlockPos pos, LivingEntity target) {
        if (!this.isStandableLocalRoutePosition(level, pos) || !this.canContinueFromSimulatedStance(level, pos, target)) {
            return false;
        }

        BlockPos targetPos = target.blockPosition();
        if (Math.abs(pos.getY() - targetPos.getY()) > LOCAL_ROUTE_MAX_VERTICAL_DEVIATION + 1) {
            return false;
        }
        if (pos.distManhattan(targetPos) > LOCAL_ROUTE_MAX_HORIZONTAL_RADIUS + 4) {
            return false;
        }

        Path path = this.shooter.getNavigation().getPath();
        if (path == null || path.isDone()) {
            return false;
        }

        if (!this.isPathMeaningfullyAdvancing(level, path, target, this.shooter.distanceToSqr(target))) {
            return false;
        }

        return !this.isPartialPathExhausted(level, path, target, this.shooter.distanceToSqr(target));
    }

    private boolean canContinueFromSimulatedStance(ServerLevel level, BlockPos pos, LivingEntity target) {
        return this.isStandableLocalRoutePosition(level, pos) && this.canContinueAboveSupport(level, pos, target);
    }

    // Look ahead one move only. Calling the full placement planner here would recursively plan more supports.
    private boolean canContinueAboveSupport(ServerLevel level, BlockPos pos, LivingEntity target) {
        Direction direction = this.getHorizontalDirectionTo(target.position().subtract(Vec3.atCenterOf(pos)));
        if (direction == null) return true;

        BlockPos forward = pos.relative(direction);
        if (this.isStandableLocalRoutePosition(level, forward)) return true;
        boolean canClimb = level.getBlockState(pos.above(2)).canBeReplaced();
        if (canClimb && this.isStandableLocalRoutePosition(level, forward.above())) return true;
        if (!Config.gunnerTerrainPlacementEnabled()) return false;
        if (this.hasSupportSpace(level, forward.below())) return true;
        if (canClimb && this.hasSupportSpace(level, forward)) return true;
        return target.getY() > pos.getY() + PROACTIVE_TERRAIN_HEIGHT_ADVANTAGE
            && this.canPlaceSupportBlock(level, pos) && this.hasSelfLiftHeadroom(level, pos);
    }

    private boolean hasSupportSpace(ServerLevel level, BlockPos support) {
        return this.canPlaceSupportBlock(level, support)
            && level.getBlockState(support.below()).isFaceSturdy(level, support.below(), Direction.UP)
            && this.canOccupyTwoBlockStance(level, support.above());
    }

    private boolean hasSelfLiftHeadroom(ServerLevel level, BlockPos basePos) {
        return level.getBlockState(basePos.above()).canBeReplaced() && level.getBlockState(basePos.above(2)).canBeReplaced();
    }

    private boolean isStandableLocalRoutePosition(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).canBeReplaced()
            && level.getBlockState(pos.above()).canBeReplaced()
            && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }

    private boolean isWithinLocalRouteBounds(BlockPos pos) {
        BlockPos origin = this.shooter.blockPosition();
        return Math.abs(pos.getX() - origin.getX()) <= LOCAL_ROUTE_MAX_HORIZONTAL_RADIUS
            && Math.abs(pos.getZ() - origin.getZ()) <= LOCAL_ROUTE_MAX_HORIZONTAL_RADIUS
            && Math.abs(pos.getY() - origin.getY()) <= LOCAL_ROUTE_MAX_VERTICAL_DEVIATION;
    }

    private String routeVisitedKey(LocalRouteNode node) {
        return node.position().toShortString() + ":" + node.placedBlocks() + ":" + node.brokenBlocks() + ":" + node.direction();
    }

    private boolean executeTerrainPlan(ServerLevel level, LivingEntity target, boolean canSeeTarget, double distanceToTarget, TerrainPlan plan) {
        if (this.shouldAbortTerrainAction(distanceToTarget) || !this.canPerformTerrainEdit(plan.action())) {
            return false;
        }

        return switch (plan.action()) {
            case BREAK_OBSTACLE -> {
                if (plan.breakPos() == null) {
                    yield false;
                }
                this.startBreakingBlock(plan.breakPos());
                this.recordTerrainEdit();
                yield this.continueBreakingBlock(level);
            }
            case PLACE_SELF_LIFT -> {
                boolean progressing = this.executeLiftAction(level, plan);
                if (progressing && this.liftExecutionState == LiftExecutionState.IDLE) {
                    this.recordTerrainEdit();
                    this.applyTerrainFollowThrough(target, plan.action(), plan.placePos());
                }
                yield progressing;
            }
            case STEP_UP, PLACE_BRIDGE -> {
                if (plan.placePos() == null) {
                    yield false;
                }
                boolean placed = this.placeSupportBlock(level, plan.placePos(), plan.intent());
                if (placed) {
                    this.recordTerrainEdit();
                    this.applyTerrainFollowThrough(target, plan.action(), plan.placePos());
                }
                yield placed;
            }
            default -> false;
        };
    }

    private void applyTerrainFollowThrough(LivingEntity target, TerrainAction action, BlockPos placePos) {
        if (placePos == null) {
            return;
        }

        BlockPos movePos = switch (action) {
            case PLACE_SELF_LIFT -> placePos.above();
            case STEP_UP -> placePos.above();
            case PLACE_BRIDGE -> placePos.above();
            default -> null;
        };
        if (movePos == null) {
            return;
        }

        Vec3 destination = Vec3.atBottomCenterOf(movePos);
        this.shooter.getNavigation().moveTo(destination.x, destination.y, destination.z, this.speedModifier);
        this.shooter.getMoveControl().setWantedPosition(destination.x, destination.y, destination.z, this.speedModifier);
        this.shooter.getLookControl().setLookAt(target.getX(), target.getEyeY(), target.getZ());
    }

    private TerrainPlan tryPlanForwardStep(ServerLevel level, LivingEntity target) {
        Direction direction = this.getHorizontalDirectionTo(target.position().subtract(this.shooter.position()));
        if (direction == null) {
            return null;
        }

        BlockPos stairPos = this.shooter.blockPosition().relative(direction);
        if (!this.canPlaceForwardStep(level, stairPos) || !this.hasSelfLiftHeadroom(level, this.shooter.blockPosition())) {
            return null;
        }

        return new TerrainPlan(TerrainAction.STEP_UP, stairPos, null, PlacementIntent.PROACTIVE);
    }

    private ServerLevel requireServerLevel() {
        return (ServerLevel) this.shooter.level();
    }

    private boolean canPlaceForwardBridge(ServerLevel level, BlockPos bridgePos, BlockPos frontPos) {
        return this.isSafeSupportPlacement(level, TerrainAction.PLACE_BRIDGE, bridgePos, this.shooter.getTarget())
            && this.canMoveIntoSupportSpace(level, frontPos)
            && level.getBlockState(bridgePos.below()).isFaceSturdy(level, bridgePos.below(), Direction.UP);
    }

    private boolean canPlaceForwardStep(ServerLevel level, BlockPos stairPos) {
        return this.isSafeSupportPlacement(level, TerrainAction.STEP_UP, stairPos, this.shooter.getTarget())
            && level.getBlockState(stairPos.below()).isFaceSturdy(level, stairPos.below(), Direction.UP)
            && level.getBlockState(stairPos.above()).canBeReplaced();
    }

    private boolean canPlaceSelfLift(ServerLevel level, BlockPos selfLiftPos) {
        return this.isSafeSupportPlacement(level, TerrainAction.PLACE_SELF_LIFT, selfLiftPos, this.shooter.getTarget())
            && level.getBlockState(selfLiftPos.below()).isFaceSturdy(level, selfLiftPos.below(), Direction.UP)
            && level.getBlockState(selfLiftPos.above()).canBeReplaced();
    }

    private boolean canMoveIntoSupportSpace(ServerLevel level, BlockPos frontPos) {
        return level.getBlockState(frontPos).canBeReplaced() && level.getBlockState(frontPos.above()).canBeReplaced();
    }

    private boolean canPerformTerrainEdit(TerrainAction action) {
        if (this.terrainEditsInWindow >= TERRAIN_MAX_EDITS_PER_WINDOW) {
            return false;
        }
        if (this.terrainConsecutiveActionsWithoutProgress >= TERRAIN_MAX_CONSECUTIVE_ACTIONS_WITHOUT_PROGRESS) {
            return false;
        }
        return switch (action) {
            case STEP_UP, PLACE_BRIDGE, PLACE_SELF_LIFT -> this.terrainPlaceCooldown <= 0;
            default -> true;
        };
    }

    private void recordTerrainEdit() {
        if (this.terrainEditWindowTicks <= 0) {
            this.terrainEditWindowTicks = TERRAIN_EDIT_WINDOW_TICKS;
            this.terrainEditsInWindow = 0;
        }
        this.lastTerrainEditOrigin = this.shooter.blockPosition();
        this.terrainEditsInWindow++;
        this.terrainConsecutiveActionsWithoutProgress++;
    }

    private boolean shouldAbortTerrainAction(double distanceToTarget) {
        return distanceToTarget <= Math.max(this.attackRadiusSqr + DIRECT_PATH_REACH_MARGIN, TERRAIN_MIN_DISTANCE_SQR)
            || this.terrainEditsInWindow >= TERRAIN_MAX_EDITS_PER_WINDOW
            || this.terrainConsecutiveActionsWithoutProgress >= TERRAIN_MAX_CONSECUTIVE_ACTIONS_WITHOUT_PROGRESS;
    }

    private void resetTerrainState() {
        this.resetTerrainBreakTarget();
        this.terrainConsecutiveActionsWithoutProgress = 0;
    }

    private void resetTerrainStateForVisibleTarget() {
        this.resetTerrainState();
        this.liftExecutionState = LiftExecutionState.IDLE;
        this.liftAnchorPos = null;
        this.liftExecutionTicks = 0;
        this.zbbBreakCooldownUntil = Long.MIN_VALUE;
        this.zbbBuildCooldownUntil = Long.MIN_VALUE;
        this.zbbDangerousCooldownUntil = Long.MIN_VALUE;
        this.zbbCustomStuckTicks = 0;
        this.zbbLastStuckCheckPos = null;
        this.spinStuckLastYaw = this.shooter.getYRot();
        this.spinStuckTicks = 0;
        this.zbbLiftState = ZbbLiftState.IDLE;
        this.zbbBlockDamage.clear();
        this.zbbProtectedBuiltBlocks.clear();
        if (this.shooter.level() instanceof ServerLevel level) {
            for (Map.Entry<BlockPos, Integer> entry : this.zbbBlockProgressIds.entrySet()) {
                level.destroyBlockProgress(entry.getValue(), entry.getKey(), -1);
            }
        }
        this.zbbBlockProgressIds.clear();
    }

    private BlockPos findBreakableObstacleFromStance(Level level, BlockPos stancePos, Direction direction, LivingEntity target, boolean canSeeTarget) {
        int maxTier = Config.gunnerTerrainBreakMaxTier();
        BlockPos obstacle = this.findImmediateBreakableObstacle(level, stancePos, direction, maxTier);
        if (obstacle != null) {
            return obstacle;
        }

        if (!canSeeTarget) {
            Vec3 shooterEye = Vec3.atCenterOf(stancePos).add(0.0D, this.shooter.getEyeHeight(), 0.0D);
            Vec3 targetEye = target.getEyePosition();
            BlockHitResult result = level.clip(new ClipContext(shooterEye, targetEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this.shooter));
            if (result.getType() == HitResult.Type.BLOCK && shooterEye.distanceTo(Vec3.atCenterOf(result.getBlockPos())) <= GUNNER_BREAK_REACH + 0.75F) {
                BlockPos hitPos = result.getBlockPos();
                if (this.isBreakableObstacle(level, hitPos, maxTier)) {
                    return hitPos;
                }
            }
        }

        return null;
    }

    private boolean isBreakReachableFromStance(BlockPos stancePos, BlockPos obstaclePos) {
        return Vec3.atCenterOf(stancePos).distanceTo(Vec3.atCenterOf(obstaclePos)) <= GUNNER_BREAK_REACH + 0.75D;
    }

    private boolean isBreakableObstacleFromStance(Level level, BlockPos stancePos, BlockPos pos, int maxTier) {
        return this.isBreakReachableFromStance(stancePos, pos) && this.isBreakableObstacle(level, pos, maxTier);
    }

    private boolean isUnbreakableObstacleFromStance(Level level, BlockPos stancePos, BlockPos pos, int maxTier) {
        return this.isBreakReachableFromStance(stancePos, pos) && this.isUnbreakableObstacle(level, pos, maxTier);
    }

    private boolean classifyBlockedMovementFromStance(Level level, BlockPos stancePos, BlockPos pos, int maxTier) {
        return this.isBreakReachableFromStance(stancePos, pos) && !level.getBlockState(pos).isAir();
    }

    private RouteObstacleType classifyImmediateObstacleFromStance(Level level, BlockPos stancePos, BlockPos pos, int maxTier) {
        if (!this.classifyBlockedMovementFromStance(level, stancePos, pos, maxTier)) {
            return RouteObstacleType.NONE;
        }
        if (this.isBreakableObstacleFromStance(level, stancePos, pos, maxTier)) {
            return RouteObstacleType.BREAKABLE;
        }
        if (this.isUnbreakableObstacleFromStance(level, stancePos, pos, maxTier)) {
            return RouteObstacleType.UNBREAKABLE;
        }
        return RouteObstacleType.NONE;
    }

    private BlockPos findImmediateBreakableObstacle(Level level, BlockPos stancePos, Direction direction, int maxTier) {
        for (BlockPos candidate : this.getImmediateObstacleCandidates(stancePos, direction)) {
            if (this.isBreakableObstacleFromStance(level, stancePos, candidate, maxTier)) {
                return candidate;
            }
        }
        return null;
    }

    private RouteObstacleType getRouteObstacleTypeFromStance(ServerLevel level, BlockPos stancePos, LivingEntity target, boolean canSeeTarget, Direction direction) {
        int maxTier = Config.gunnerTerrainBreakMaxTier();
        for (BlockPos candidate : this.getImmediateObstacleCandidates(stancePos, direction)) {
            RouteObstacleType type = this.classifyImmediateObstacleFromStance(level, stancePos, candidate, maxTier);
            if (type != RouteObstacleType.NONE) {
                return type;
            }
        }

        if (!canSeeTarget) {
            Vec3 shooterEye = Vec3.atCenterOf(stancePos).add(0.0D, this.shooter.getEyeHeight(), 0.0D);
            Vec3 targetEye = target.getEyePosition();
            BlockHitResult result = level.clip(new ClipContext(shooterEye, targetEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this.shooter));
            if (result.getType() == HitResult.Type.BLOCK) {
                return this.classifyImmediateObstacleFromStance(level, stancePos, result.getBlockPos(), maxTier);
            }
        }

        return RouteObstacleType.NONE;
    }


    private boolean isBreakableObstacle(Level level, BlockPos pos, int maxTier) {
        if (this.shooter.distanceToSqr(Vec3.atCenterOf(pos)) > (double) (GUNNER_BREAK_REACH * GUNNER_BREAK_REACH)) {
            return false;
        }

        BlockState state = level.getBlockState(pos);
        return !state.isAir()
            && !state.hasBlockEntity()
            && state.getDestroySpeed(level, pos) >= 0.0F
            && !this.isProtectedRecentSupport(this.requireServerLevel(), pos)
            && BulletPenetrationHelper.canGunnerBreakBlock(level, state, maxTier);
    }

    private boolean isUnbreakableObstacle(Level level, BlockPos pos, int maxTier) {
        if (this.shooter.distanceToSqr(Vec3.atCenterOf(pos)) > (double) (GUNNER_BREAK_REACH * GUNNER_BREAK_REACH)) {
            return false;
        }

        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.hasBlockEntity() || state.getDestroySpeed(level, pos) < 0.0F) {
            return false;
        }

        return !BulletPenetrationHelper.canGunnerBreakBlock(level, state, maxTier);
    }

    private void startBreakingBlock(BlockPos pos) {
        if (pos.equals(this.terrainBreakTarget)) {
            return;
        }
        this.resetTerrainBreakTarget();
        this.terrainBreakTarget = pos.immutable();
        this.terrainBreakProgress = 0.0F;
        this.terrainBreakTicks = 0;
        this.terrainLastBreakStage = -1;
    }

    private boolean continueBreakingBlock(ServerLevel level) {
        if (this.terrainBreakTarget == null) {
            return false;
        }

        int maxTier = Config.gunnerTerrainBreakMaxTier();
        if (!this.isBreakableObstacle(level, this.terrainBreakTarget, maxTier)) {
            this.resetTerrainBreakTarget();
            return false;
        }

        BlockState state = level.getBlockState(this.terrainBreakTarget);
        this.shooter.getNavigation().stop();
        this.shooter.getLookControl().setLookAt(
            this.terrainBreakTarget.getX() + 0.5D,
            this.terrainBreakTarget.getY() + 0.5D,
            this.terrainBreakTarget.getZ() + 0.5D
        );

        if (this.terrainBreakTicks % 6 == 0) {
            this.shooter.swing(InteractionHand.MAIN_HAND);
        }

        this.terrainBreakProgress += this.getBreakProgressPerTick(level, this.terrainBreakTarget, state);
        ++this.terrainBreakTicks;

        int stage = Math.max(-1, Math.min(9, Mth.floor(this.terrainBreakProgress * 10.0F) - 1));
        if (stage != this.terrainLastBreakStage) {
            level.destroyBlockProgress(this.shooter.getId(), this.terrainBreakTarget, stage);
            this.terrainLastBreakStage = stage;
        }

        if (this.terrainBreakProgress >= 1.0F) {
            BlockPos brokenPos = this.terrainBreakTarget;
            level.destroyBlockProgress(this.shooter.getId(), brokenPos, -1);
            level.levelEvent(2001, brokenPos, Block.getId(state));
            if (level.destroyBlock(brokenPos, false)) this.failedPursuit = null;
            this.terrainBreakTarget = null;
            this.terrainBreakProgress = 0.0F;
            this.terrainBreakTicks = 0;
            this.terrainLastBreakStage = -1;
        }

        return true;
    }

    private float getBreakProgressPerTick(Level level, BlockPos pos, BlockState state) {
        float hardness = state.getDestroySpeed(level, pos);
        if (hardness < 0.0F) {
            return 0.0F;
        }
        float breakTicks = hardness <= 0.0F ? 8.0F : hardness * 30.0F;
        return 1.0F / Mth.clamp(breakTicks, 8.0F, 200.0F);
    }

    private boolean canPlaceSupportBlock(ServerLevel level, BlockPos pos) {
        BlockState existing = level.getBlockState(pos);
        return existing.canBeReplaced() && !existing.hasBlockEntity();
    }

    private enum PlacementIntent {
        REACTIVE,
        PROACTIVE
    }

    private enum TerrainAction {
        NONE,
        STEP_UP,
        PLACE_BRIDGE,
        PLACE_SELF_LIFT,
        BREAK_OBSTACLE
    }

    private enum LocalRouteAction {
        WALK,
        PLACE_SELF_LIFT,
        PLACE_BRIDGE,
        BREAK_OBSTACLE
    }

    private record TerrainPlan(TerrainAction action, BlockPos placePos, BlockPos breakPos, PlacementIntent intent) {
    }

    private record LocalRouteNode(BlockPos position, Direction direction, List<TerrainPlan> history, int depth, int placedBlocks, int brokenBlocks, double score) {
    }

    private record LocalRouteResult(List<TerrainPlan> plans) {
    }

    private enum RouteObstacleType {
        NONE,
        BREAKABLE,
        UNBREAKABLE
    }

    private enum LiftExecutionState {
        IDLE,
        PREPARE,
        JUMPING,
        PLACING,
        VERIFY
    }

    private enum ZbbLiftState {
        IDLE,
        JUMPING,
        WAITING_FOR_BLOCK
    }

    private boolean placeSupportBlock(ServerLevel level, BlockPos pos, PlacementIntent intent) {
        if (!Config.gunnerTerrainPlacementEnabled() || !level.getGameRules().get(GameRules.MOB_GRIEFING)
                || !level.isLoaded(pos) || !this.canPlaceSupportBlock(level, pos)) {
            return false;
        }

        BlockState supportBlock = Config.gunnerTerrainSupportBlockState();
        if (!level.setBlockAndUpdate(pos, supportBlock)) return false;
        this.failedPursuit = null;
        this.recordPlacedSupport(level, pos);
        this.terrainPlaceCooldown = switch (intent) {
            case PROACTIVE -> PROACTIVE_TERRAIN_PLACE_COOLDOWN_TICKS;
            default -> TERRAIN_PLACE_COOLDOWN_TICKS;
        };
        this.shooter.getNavigation().stop();
        if (pos.equals(this.shooter.blockPosition())) {
            this.shooter.setPos(this.shooter.getX(), this.shooter.getY() + 1.0D, this.shooter.getZ());
        }
        this.shooter.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    private boolean executeLiftAction(ServerLevel level, TerrainPlan plan) {
        if (plan.placePos() == null) {
            return false;
        }

        return switch (this.liftExecutionState) {
            case IDLE -> {
                if (!this.hasSelfLiftHeadroom(level, plan.placePos())) {
                    yield false;
                }
                this.liftAnchorPos = plan.placePos();
                this.liftExecutionTicks = 0;
                this.liftExecutionState = LiftExecutionState.PREPARE;
                yield true;
            }
            case PREPARE -> {
                this.shooter.getJumpControl().jump();
                this.liftExecutionState = LiftExecutionState.JUMPING;
                this.liftExecutionTicks = 0;
                yield true;
            }
            case JUMPING -> {
                this.liftExecutionTicks++;
                if (this.shooter.onGround()) {
                    if (this.liftExecutionTicks > 2) {
                        this.resetLiftExecution();
                        yield false;
                    }
                    yield true;
                }
                if (this.shooter.getY() >= this.liftAnchorPos.getY() + 0.75D || this.shooter.getDeltaMovement().y <= 0.0D) {
                    this.liftExecutionState = LiftExecutionState.PLACING;
                }
                yield true;
            }
            case PLACING -> {
                boolean placed = this.placeSupportBlock(level, this.liftAnchorPos, plan.intent());
                if (!placed) {
                    this.resetLiftExecution();
                    yield false;
                }
                this.liftExecutionState = LiftExecutionState.VERIFY;
                yield true;
            }
            case VERIFY -> {
                boolean valid = this.canContinueFromSimulatedStance(level, this.liftAnchorPos.above(), this.shooter.getTarget());
                this.resetLiftExecution();
                yield valid;
            }
        };
    }

    private void resetLiftExecution() {
        this.liftExecutionState = LiftExecutionState.IDLE;
        this.liftAnchorPos = null;
        this.liftExecutionTicks = 0;
    }

    private static Direction pursuitDirection(LivingEntity shooter, LivingEntity target) {
        Vec3 from = shooter.position();
        Vec3 to = target.position();
        return getHorizontalDirectionTo(to.x - from.x, to.z - from.z);
    }

    private Direction getHorizontalDirectionTo(Vec3 delta) {
        return getHorizontalDirectionTo(delta.x, delta.z);
    }

    private static Direction getHorizontalDirectionTo(double dx, double dz) {
        if (Math.abs(dx) < 1.0E-4D && Math.abs(dz) < 1.0E-4D) {
            return null;
        }
        return Math.abs(dx) >= Math.abs(dz)
            ? (dx >= 0.0D ? Direction.EAST : Direction.WEST)
            : (dz >= 0.0D ? Direction.SOUTH : Direction.NORTH);
    }

    private void resetTerrainBreakTarget() {
        if (this.terrainBreakTarget != null && this.shooter.level() instanceof ServerLevel serverLevel) {
            serverLevel.destroyBlockProgress(this.shooter.getId(), this.terrainBreakTarget, -1);
        }
        this.terrainBreakTarget = null;
        this.terrainBreakProgress = 0.0F;
        this.terrainBreakTicks = 0;
        this.terrainLastBreakStage = -1;
    }

    protected void shoot(LivingEntity target, GunItem gunItem, GunStats stats) {
        ItemStack heldItem = this.shooter.getMainHandItem();
        RandomSource random = this.shooter.getRandom();
        int pellets = Math.max(1, stats.projectileAmount());
        Identifier gunId = stats.id();
        int shotsPerBurst = 1;

        Vec3 origin = new Vec3(this.shooter.getX(), this.shooter.getEyeY(), this.shooter.getZ());

        boolean grenadeLauncher = gunId.equals(Identifier.fromNamespaceAndPath("jeg", "grenade_launcher"));

        for (int burst = 0; burst < shotsPerBurst; burst++) {
            if (gunItem.usesLoadedAmmo()) {
                Integer ammoComponent = heldItem.get(ModDataComponents.GUN_AMMO.get());
                int currentAmmo = ammoComponent != null ? ammoComponent : 0;
                if (currentAmmo <= 0) {
                    break;
                }
                heldItem.set(ModDataComponents.GUN_AMMO.get(), Math.max(0, currentAmmo - 1));
            }
            if (this.shooter.level() instanceof ServerLevel serverLevel) {
                NetworkHandler.sendGunFireFx(serverLevel, this.shooter.getId(), random.nextFloat());
            }

            var attack = ttv.migami.jeg.vehicle.util.PillagerPlayerDamage.shot(this.shooter);
            for (int i = 0; i < pellets; i++) {
                Vec3 direction = computeDirection(this.shooter, origin, target, random, stats);
                Vec3 muzzle = origin.add(direction.scale(0.35F));

                if (grenadeLauncher) {
                    GrenadeEntity grenade = new GrenadeEntity(this.shooter.level(), this.shooter, 2.0F, 40, true);
                    grenade.setAttack(attack);
                    grenade.initialisePosition(muzzle);
                    Vec3 launchVelocity = direction.scale(stats.projectileSpeed() * 0.8F);
                    grenade.setDeltaMovement(launchVelocity);
                    this.shooter.level().addFreshEntity(grenade);
                } else {
                    Vec3 velocity = direction.scale(stats.projectileSpeed());
                    BulletEntity bullet = new BulletEntity(this.shooter.level(), this.shooter, stats, velocity);
                    bullet.setAttack(attack);
                    bullet.initialisePosition(muzzle);
                    this.shooter.level().addFreshEntity(bullet);
                    if (this.shooter.level() instanceof ServerLevel serverLevel && GunItem.isBulletClassWeapon(stats.id())) {
                        bullet.sendTrailToClients(serverLevel);
                    }
                }
                FactionRaidManager.notifyRaidMobFired(this.shooter);
            }

            playGunshotSound(stats);
        }
    }

    private static int gunnerFireDelay(GunStats stats) {
        String path = stats.id().getPath();
        if ("minigun".equals(path)) {
            return Math.max(2, stats.fireDelay());
        }
        if ("light_machine_gun".equals(path)) {
            return Math.max(3, stats.fireDelay());
        }
        return Math.max(6, stats.fireDelay());
    }

    private Vec3 computeDirection(LivingEntity shooter, Vec3 origin, LivingEntity target, RandomSource random, GunStats stats) {
        Vec3 base = target.getEyePosition().subtract(origin);
        return applyLegacySpread(shooter, base, stats, random);
    }

    private Vec3 applyLegacySpread(LivingEntity shooter, Vec3 baseDirection, GunStats stats, RandomSource random) {
        Vec3 forwards = baseDirection.normalize();
        if (forwards.lengthSqr() < 1.0E-6D) {
            forwards = shooter.getViewVector(1.0F);
        }

        float gunSpread = stats.spread();
        if (gunSpread == 0.0F) {
            return forwards.normalize();
        }

        if (!(shooter instanceof Player)) {
            if (GunItem.isShotgunWeapon(stats.id())) {
                gunSpread *= 0.60F * (float) Config.gunnerShotgunSpreadMultiplier();
            } else {
                float earlySpreadMultiplier = shooter.level().getDifficulty() != Difficulty.HARD ? 10.0F : 5.0F;
                float scaledSpreadMultiplier = Config.scaleGunnerSpreadMultiplier(shooter.level(), earlySpreadMultiplier);
                gunSpread *= scaledSpreadMultiplier;
            }
            gunSpread *= this.spreadModifier;
        }
        if (gunSpread <= 0.0F) {
            return forwards.normalize();
        }

        return GunItem.scatter(forwards, gunSpread, random);
    }

    protected void playGunshotSound(GunStats stats) {
        stats.fireSoundEvent().or(stats::silencedFireSoundEvent).ifPresentOrElse(
            sound -> this.shooter.level().playSound(null, this.shooter, sound, SoundSource.HOSTILE, ttv.migami.jeg.gun.MinigunSpin.gunshotVolume(stats), 0.9F + this.shooter.level().getRandom().nextFloat() * 0.2F),
            () -> this.shooter.level().playSound(null, this.shooter, net.minecraft.sounds.SoundEvents.CROSSBOW_SHOOT, SoundSource.HOSTILE, 7.5F, 0.9F + this.shooter.level().getRandom().nextFloat() * 0.2F)
        );
    }

    protected void playReloadSound(GunStats stats) {
        stats.reloadStartSoundEvent().ifPresent(sound ->
            this.shooter.level().playSound(null, this.shooter, sound, SoundSource.HOSTILE, 1.0F, 1.0F)
        );
    }

    protected void finishReload(ItemStack stack, GunStats stats) {
        if (stack.getItem() instanceof GunItem gun && gun.usesLoadedAmmo()) {
            stack.set(ModDataComponents.GUN_AMMO.get(), Math.max(1, stats.magazineSize()));
        }
        stats.reloadEndSoundEvent().ifPresent(sound ->
            this.shooter.level().playSound(null, this.shooter, sound, SoundSource.HOSTILE, 1.0F, 1.0F)
        );
    }

    private Vec3 findFlankingPosition(Vec3 lastKnownPosition, LivingEntity target) {
        Vec3 mobPos = this.shooter.position();

        if (lastKnownPosition == null) {
            return null;
        }

        Vec3 directionToTarget = lastKnownPosition.subtract(mobPos).normalize();

        for (int i = 0; i < 5; i++) {
            Vec3 upVector = new Vec3(0, 1, 0);
            Vec3 offset = directionToTarget.cross(upVector).scale(3).add(randomOffset());
            Vec3 flankingPosition = mobPos.add(offset);

            if (this.shooter.level().getBlockState(BlockPos.containing(flankingPosition)).isAir() &&
                this.shooter.getSensing().hasLineOfSight(target)) {
                return flankingPosition;
            }
        }
        return null;
    }

    private Vec3 randomOffset() {
        return new Vec3(
            this.shooter.getRandom().nextDouble() - 0.5,
            0,
            this.shooter.getRandom().nextDouble() - 0.5
        ).scale(1.5);
    }

    private Vec3 findCoverLocation() {
        Vec3 targetPos = new Vec3(this.shooter.getTarget().getX(), this.shooter.getTarget().getY(), this.shooter.getTarget().getZ());
        Vec3 mobPos = this.shooter.position();
        return mobPos.add(mobPos.subtract(targetPos).normalize().scale(3));
    }
}
