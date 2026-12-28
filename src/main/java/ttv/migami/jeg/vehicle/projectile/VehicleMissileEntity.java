package ttv.migami.jeg.vehicle.projectile;

import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.vehicle.util.PillagerPlayerDamage;
import ttv.migami.jeg.network.MissileBlastPayload;
import net.minecraft.util.random.WeightedList;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.sounds.SoundSource;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.Level.ExplosionInteraction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.block.BaseFireBlock;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.WarheadBlockDamage;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleMissileProfile;

public final class VehicleMissileEntity extends Entity implements PillagerPlayerDamage.Carrier {
    private PillagerPlayerDamage attack = PillagerPlayerDamage.NONE;

    @Override
    public PillagerPlayerDamage attack() {
        return this.attack;
    }

    private static final double DECOY_SEEK_RANGE = 32.0D;
    private static final float VEHICLE_DIRECT_HIT_BLOCK_DAMAGE_SCALE = 0.3F;
    private static final double VEHICLE_DIRECT_HIT_FALLOFF_DISTANCE_SCALE = 1.7D;
    private static final int BMP2_NO_DROP_TICKS = 5;

    /** Share of top speed a missile comes off the rail at, before the motor builds it up. */
    public static final double LAUNCH_SPEED_SHARE = 0.25D;
    private static final int MOTOR_BUILD_TICKS = 14;
    /** A wall up to this thick is punched through; the missile then carries this far into the space behind it. */
    private static final double MAX_WALL_THICKNESS = 2.0D;
    private static final double WALL_PUNCH_DEPTH = 3.0D;
    private static final double WALL_PUNCH_STEP = 0.25D;
    /**
     * Out to here players are sent a missile's position and its blast. Missiles fly up to ~600 blocks and Voxy shows
     * terrain far past that, so a shot is followed from launch to impact even when the shooter is behind the launcher.
     */
    public static final double BLAST_VISIBLE_RANGE = FarFlight.VISIBLE_RANGE;
    /**
     * How much of a block's (capped) blast resistance a warhead has to overcome (see WarheadBlockDamage). Medium missiles
     * blow stone and purpur walls open; a large one flattens a building.
     */
    private static final Map<Identifier, Float> BLOCK_RESISTANCE_SCALE = Map.of(
            Reference.id("vehicle_bmp2_missile"), 0.45F,
            Reference.id("vehicle_tow_missile"), 0.45F,
            Reference.id("vehicle_9m120_driver_missile"), 0.45F,
            Reference.id("vehicle_9m120_passenger_missile"), 0.45F,
            Reference.id("vehicle_9m336_missile"), 0.45F,
            Reference.id("vehicle_kh39_missile"), 0.2F,
            Reference.id("vehicle_agm65_missile"), 0.45F,
            Reference.id("vehicle_agm65g_missile"), 0.2F
    );
    /** Incendiary warheads: the MI-28 pilot's 9M-120 sets the ground around the blast alight. */
    private static final Set<Identifier> INCENDIARY = Set.of(Reference.id("vehicle_9m120_driver_missile"));
    /** Anti-tank missiles with a shaped charge: their blast fires a jet straight ahead. */
    private static final Set<Identifier> SHAPED_CHARGES = Set.of(Reference.id("vehicle_tow_missile"), Reference.id("vehicle_bmp2_missile"),
            Reference.id("vehicle_9m120_driver_missile"), Reference.id("vehicle_9m120_passenger_missile"));
    private static final double INCENDIARY_RADIUS = 6.5D;
    private static final float INCENDIARY_COVERAGE = 0.55F;
    private static final int INCENDIARY_BURN_SECONDS = 8;
    private static final EntityDataAccessor<String> DATA_WEAPON = SynchedEntityData.defineId(VehicleMissileEntity.class, EntityDataSerializers.STRING);

    private int ownerId = -1;
    /** Whether the enemy fired it (decided at launch: the launcher may be gone by the time an air defence sees it). */
    private boolean enemyLaunched;
    /** Share of the warhead's damage to entities (vanilla's blast and its own), set at launch: a pillager crew's is less (PillagerVehicleDamage). */
    private float damageScale = 1.0F;
    private int targetId = -1;
    private int directHitVehicleId = -1;
    /** A spot to fly to, when launched at a point on the ground (a jet's targeting pod) with nothing there to lock. */
    @Nullable
    private Vec3 targetPoint;
    /**
     * Launched from a jet's targeting pod: while the pilot keeps looking through it the missile follows its crosshair,
     * homing on a vehicle or creature under it, else the spot; once the pilot looks away it flies on to the last one.
     */
    private boolean podGuided;
    /**
     * Launched on a hold-fire lock (VehicleEntity.holdLockAllowsLaunch): it flies to the target as it moves, or to the locked
     * point, whatever the pilot does after; if the target dies or goes it flies on to where it was last.
     */
    private boolean fireAndForget;
    /**
     * Launched at a far enemy contact (EnemyContacts): its vehicle, which the missile homes on as soon as the server has it
     * loaded (the missile's own chunk ticket brings it in as it nears).
     */
    @Nullable
    private java.util.UUID targetContact;
    private static final double POD_LOCK_RADIUS = 7.0D;
    private Identifier weaponId = Reference.id("vehicle_bmp2_missile");
    private final FarFlight farFlight = new FarFlight();

    public VehicleMissileEntity(EntityType<? extends VehicleMissileEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    public VehicleMissileEntity(Level level, Entity owner, @Nullable Entity target, Vec3 position, Vec3 velocity, Identifier weaponId) {
        this(ModEntities.VEHICLE_MISSILE.get(), level);
        this.ownerId = owner.getId();
        this.attack = PillagerPlayerDamage.shot(owner);
        this.enemyLaunched = ttv.migami.jeg.vehicle.util.AirDefenceTargets.isEnemyLaunched(owner);
        this.targetId = target == null ? -1 : target.getId();
        this.weaponId = weaponId;
        this.entityData.set(DATA_WEAPON, weaponId.toString());
        this.setPos(position);
        this.setDeltaMovement(velocity);
    }

    /** Scales what the warhead does to entities; blocks, radius and effects are unchanged. */
    public void scaleDamage(float scale) {
        this.damageScale *= scale;
    }

    public float damageScale() {
        return this.damageScale;
    }

    public void setTargetPoint(Vec3 point) {
        this.targetPoint = point;
    }

    public void setPodGuided() {
        this.podGuided = true;
    }

    public void setFireAndForget() {
        this.fireAndForget = true;
    }

    public void setTargetContact(java.util.UUID contact) {
        this.targetContact = contact;
        this.fireAndForget = true;
    }

    /**
     * A launcher that guides its missile along its sight line (SACLOS, the TOW): each tick the missile is steered back
     * onto the line from {@link #sightOrigin} along {@link #sightDirection}, so it goes where the gunner looks.
     */
    public interface LineOfSightLauncher {
        Vec3 sightOrigin(float partialTick);

        Vec3 sightDirection(float partialTick);

        /** True while the gunner who fired is still at the sight. */
        boolean gunnerAtSight(Entity owner);

        /** How far the wire runs out, in blocks. */
        double wireLength();
    }

    /** The launcher guiding this missile by wire, or -1; and whether the wire still holds. */
    private int sightLauncherId = -1;
    private boolean wireIntact;
    @Nullable
    private Vec3 launchPoint;

    /** Guides this missile by wire from {@code launcher} (see LineOfSightLauncher). */
    public void setLineOfSightGuided(Entity launcher) {
        this.sightLauncherId = launcher.getId();
        this.wireIntact = true;
        this.launchPoint = this.position();
    }

    /** Whether the wire still holds (the missile is under command); for tests and the HUD. */
    public boolean wireIntact() {
        return this.sightLauncherId >= 0 && this.wireIntact;
    }

    /**
     * Steers a wire-guided missile back onto the sight line, a little ahead of where it is along it. The wire breaks for
     * good (the missile flies on unguided) when the gunner leaves the sight, the launcher is lost, the missile runs past
     * the wire's length, or the sight loses it behind a block.
     */
    private boolean steerLineOfSight(VehicleMissileProfile profile, @Nullable Entity owner) {
        if (this.sightLauncherId < 0) {
            return false;
        }
        if (!this.wireIntact) {
            return true;
        }
        Entity found = this.level().getEntity(this.sightLauncherId);
        if (!(found instanceof LineOfSightLauncher launcher) || !found.isAlive() || owner == null || !launcher.gunnerAtSight(owner)
                || this.launchPoint != null && this.position().distanceTo(this.launchPoint) > launcher.wireLength()) {
            this.wireIntact = false;
            return true;
        }
        Vec3 origin = launcher.sightOrigin(1.0F);
        Vec3 direction = launcher.sightDirection(1.0F).normalize();
        if (this.tickCount % 2 == 0 && this.position().distanceToSqr(origin) > 4.0D
                && this.level().clip(new ClipContext(origin, this.position(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this))
                .getType() != HitResult.Type.MISS) {
            this.wireIntact = false;
            return true;
        }
        double along = Math.max(0.0D, this.position().subtract(origin).dot(direction));
        Vec3 aim = origin.add(direction.scale(along + profile.maxSpeed() * 3.0D));
        Vec3 desired = aim.subtract(this.position()).normalize().scale(profile.maxSpeed());
        this.setDeltaMovement(this.getDeltaMovement().scale(1.0D - profile.turnRate()).add(desired.scale(profile.turnRate())));
        return true;
    }

    /** Follows the targeting pod's crosshair while the pilot still looks through it. */
    private void followPod(VehicleMissileProfile profile, @Nullable Entity owner, @Nullable Entity ownerVehicle) {
        if (!this.podGuided || !(owner instanceof LivingEntity shooter) || !(ownerVehicle instanceof VehicleEntity jet)) {
            return;
        }
        Vec3 crosshair = jet.freshAimPoint(shooter);
        if (crosshair == null) {
            return;
        }
        this.targetPoint = crosshair;
        Entity best = null;
        double bestDistance = POD_LOCK_RADIUS * POD_LOCK_RADIUS;
        for (Entity candidate : this.level().getEntities(this, new AABB(crosshair, crosshair).inflate(POD_LOCK_RADIUS),
                candidate -> candidate.isAlive() && profile.canLock(candidate, shooter, jet))) {
            double distance = candidate.position().add(0.0D, candidate.getBbHeight() * 0.5D, 0.0D).distanceToSqr(crosshair);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        this.targetId = best == null ? -1 : best.getId();
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_WEAPON, "jeg:vehicle_bmp2_missile");
    }

    /** Who fired it, while that entity is still loaded (the air defence spares players' missiles). */
    @Nullable
    public Entity owner() {
        return this.ownerId < 0 ? null : this.level().getEntity(this.ownerId);
    }

    /** Whether the enemy fired it, as judged at launch. */
    public boolean enemyLaunched() {
        return this.enemyLaunched;
    }

    /** Hit in flight (an air defence round's proximity burst): the warhead goes off where it is. */
    public void shootDown() {
        if (!this.level().isClientSide() && this.isAlive()) {
            this.explode();
        }
    }

    public Identifier missileWeaponId() {
        return Identifier.parse(this.entityData.get(DATA_WEAPON));
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < 512.0D * 512.0D;
    }

    @Override
    public void tick() {
        super.tick();
        VehicleMissileProfile profile = this.profile();
        if (this.tickCount > profile.lifeTicks()) {
            this.explode();
            return;
        }
        if (!this.level().isClientSide()) {
            this.steerServer();
            if (!this.isRemoved()) {
                this.applyMotorThrust(profile);
            }
            this.setDeltaMovement(this.flattenBmp2StartupDrop(this.getDeltaMovement()));
            if (this.isRemoved()) {
                return;
            }
            Vec3 nextPosition = this.position().add(this.getDeltaMovement());
            if (this.hitAlongPath(this.position(), nextPosition)) {
                return;
            }
        }
        this.setPos(this.position().add(this.getDeltaMovement()));
        // The motor's glow and smoke trail are drawn client-side by MissileTrailRenderer.
        if (this.level() instanceof ServerLevel serverLevel) {
            this.farFlight.keepTicking(serverLevel, this, this.profile().lifeTicks() - this.tickCount);
            FarFlight.sendTrack(serverLevel, this, isHeavy(this.weaponId), this.tickCount, isLowSmoke(this.weaponId));
        }
    }

    /**
     * Ticked every tick and kept known to the level wherever it is, instead of only in chunks that have finished loading
     * as entity-ticking (see FarFlight). Terrain it reaches before that is loaded on the spot by its hit check.
     */
    @Override
    public boolean isAlwaysTicking() {
        return true;
    }

    /** Never written to disk or unloaded with a chunk: a missile in flight is gone within seconds either way. */
    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    /**
     * The TOW's flight motor burns about 1.6 s with little smoke, then the missile coasts on its tracking lamp: the gunner
     * has to see it all the way down the sight line, which a thick trail lying along that line would hide.
     */
    public static boolean isLowSmoke(Identifier weaponId) {
        return weaponId.getPath().equals("vehicle_tow_missile");
    }

    /** Ticks the TOW's flight motor burns (smoke only meanwhile). */
    public static final int LOW_SMOKE_MOTOR_TICKS = 32;

    /** The KH-39 and the A-10's AGM-65G are the big ones: a larger body, motor and trail. */
    public static boolean isHeavy(Identifier weaponId) {
        return weaponId.getPath().contains("kh39") || weaponId.getPath().equals("vehicle_agm65g_missile");
    }

    /** The motor builds speed through the first moments of flight. */
    private void applyMotorThrust(VehicleMissileProfile profile) {
        if (Reference.id("vehicle_bmp2_missile").equals(this.weaponId)) {
            return;
        }
        Vec3 motion = this.getDeltaMovement();
        if (motion.lengthSqr() < 1.0E-6D) {
            return;
        }
        double build = Math.min(1.0D, LAUNCH_SPEED_SHARE + (1.0D - LAUNCH_SPEED_SHARE) * this.tickCount / MOTOR_BUILD_TICKS);
        this.setDeltaMovement(motion.normalize().scale(profile.maxSpeed() * build));
    }

    private Vec3 flattenBmp2StartupDrop(Vec3 motion) {
        if (!Reference.id("vehicle_bmp2_missile").equals(this.weaponId) || this.tickCount > BMP2_NO_DROP_TICKS || motion.y >= 0.0D) {
            return motion;
        }
        Vec3 horizontal = new Vec3(motion.x, 0.0D, motion.z);
        if (horizontal.lengthSqr() < 1.0E-6D) {
            return Vec3.ZERO;
        }
        return horizontal.normalize().scale(motion.length());
    }

    private void steerServer() {
        VehicleMissileProfile profile = this.profile();
        if (this.targetContact != null && this.targetId < 0 && this.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            Entity arrived = serverLevel.getEntity(this.targetContact);
            if (arrived != null && arrived.isAlive()) {
                this.targetId = arrived.getId();
                this.targetContact = null;
            }
        }
        Entity target = this.currentTarget();
        if (profile.usesLockOn()) {
            VehicleDecoyEntity.findNearest(this.level(), this.position(), DECOY_SEEK_RANGE).ifPresent(decoy -> this.targetId = decoy.getId());
            target = this.currentTarget();
        }
        Entity owner = this.ownerId < 0 ? null : this.level().getEntity(this.ownerId);
        Entity ownerVehicle = owner == null ? null : owner.getVehicle();
        if (this.steerLineOfSight(profile, owner)) {
            return;
        }
        this.followPod(profile, owner, ownerVehicle);
        target = this.currentTarget();
        boolean validTarget = target instanceof VehicleDecoyEntity
                || (target != null && profile.canContinueTracking(target, owner, ownerVehicle) && !VehicleDecoyEntity.isSmokeBlockingTarget(target));
        if (profile.usesLockOn() && target != null && validTarget) {
            this.warnTrackedTarget(target);
            Vec3 targetCentre = target.position().add(0.0D, target.getBbHeight() * 0.5D, 0.0D);
            if (this.fireAndForget) {
                // Where it was last, for when it is gone.
                this.targetPoint = targetCentre;
            }
            Vec3 desired = targetCentre.subtract(this.position()).normalize().scale(profile.maxSpeed());
            this.setDeltaMovement(this.getDeltaMovement().scale(1.0D - profile.turnRate()).add(desired.scale(profile.turnRate())));
            if (this.distanceToSqr(target) < 1.4D) {
                if (target instanceof VehicleEntity) {
                    this.directHitVehicleId = target.getId();
                    this.setPos(target.position().add(0.0D, target.getBbHeight() * 0.5D, 0.0D));
                }
                this.explode();
            }
        } else if (this.targetPoint != null) {
            // Launched at a spot: straight for it.
            Vec3 desired = this.targetPoint.subtract(this.position()).normalize().scale(profile.maxSpeed());
            this.setDeltaMovement(this.getDeltaMovement().scale(1.0D - profile.turnRate()).add(desired.scale(profile.turnRate())));
        } else if (profile.usesWireGuidance() && owner instanceof LivingEntity livingOwner) {
            // Toward what the crosshair is on, where that is known; the camera is well away from the launcher.
            Vec3 aim = ownerVehicle instanceof VehicleEntity vehicle ? vehicle.freshAimPoint(livingOwner) : null;
            Vec3 desired = (aim != null && aim.distanceToSqr(this.position()) > 9.0D
                    ? aim.subtract(this.position()).normalize()
                    : livingOwner.getViewVector(1.0F).normalize()).scale(profile.maxSpeed());
            this.setDeltaMovement(this.getDeltaMovement().scale(1.0D - profile.turnRate()).add(desired.scale(profile.turnRate())));
        }
    }

    private void warnTrackedTarget(Entity target) {
        int interval = Math.max(2, (int) (0.04D * this.distanceTo(target)));
        if (this.tickCount % interval != 0) {
            return;
        }
        VehicleEntity.warnIncomingMissileTarget(target);
    }

    private boolean hitAlongPath(Vec3 start, Vec3 end) {
        HitResult blockHit = this.level().clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        if (blockHit.getType() != HitResult.Type.MISS) {
            this.setPos(this.detonationPoint(blockHit.getLocation(), end.subtract(start)));
            this.explode();
            return true;
        }

        Entity owner = this.ownerId < 0 ? null : this.level().getEntity(this.ownerId);
        Entity ownerVehicle = owner == null ? null : owner.getVehicle();
        AABB path = new AABB(start, end).inflate(0.55D);
        Entity closest = null;
        double closestDistance = Double.MAX_VALUE;
        for (Entity target : this.level().getEntities(this, path, target -> this.canImpact(target, owner, ownerVehicle))) {
            double distance = target.distanceToSqr(start);
            if (distance < closestDistance) {
                closest = target;
                closestDistance = distance;
            }
        }
        if (closest != null) {
            this.setPos(closest.position().add(0.0D, closest.getBbHeight() * 0.5D, 0.0D));
            this.directHitVehicleId = closest instanceof VehicleEntity ? closest.getId() : -1;
            this.explode();
            return true;
        }
        return false;
    }

    /**
     * Where a missile that struck a block goes off. Against a wall with open space behind it (a house, a tower) it
     * punches through and bursts a few blocks inside, so the blast takes the building apart from within instead of
     * spending half of itself on the air outside. Solid ground, thick rock and armour (see WarheadBlockDamage) stop it
     * where it hit, so craters in the open are no bigger for it.
     */
    private Vec3 detonationPoint(Vec3 hit, Vec3 motion) {
        if (motion.lengthSqr() < 1.0E-6D) {
            return hit;
        }
        Vec3 direction = motion.normalize();
        double wallEnd = -1.0D;
        for (double depth = WALL_PUNCH_STEP; depth <= MAX_WALL_THICKNESS + WALL_PUNCH_DEPTH; depth += WALL_PUNCH_STEP) {
            BlockPos pos = BlockPos.containing(hit.add(direction.scale(depth)));
            var state = this.level().getBlockState(pos);
            boolean solid = !state.getCollisionShape(this.level(), pos).isEmpty();
            if (wallEnd < 0.0D) {
                if (!solid) {
                    wallEnd = depth;
                } else if (depth > MAX_WALL_THICKNESS || state.getBlock().getExplosionResistance() >= WarheadBlockDamage.ARMOUR_RESISTANCE) {
                    return hit;
                }
            } else if (solid || depth - wallEnd >= WALL_PUNCH_DEPTH) {
                return hit.add(direction.scale(depth - WALL_PUNCH_STEP));
            }
        }
        return wallEnd < 0.0D ? hit : hit.add(direction.scale(MAX_WALL_THICKNESS + WALL_PUNCH_DEPTH));
    }

    private boolean canImpact(Entity target, @Nullable Entity owner, @Nullable Entity ownerVehicle) {
        return target.isAlive()
                && target != owner
                && target != ownerVehicle
                && target.getVehicle() != ownerVehicle
                && (target instanceof LivingEntity || target instanceof VehicleEntity);
    }

    @Nullable
    private Entity currentTarget() {
        return this.targetId < 0 ? null : this.level().getEntity(this.targetId);
    }

    private void explode() {
        if (!this.level().isClientSide() && this.level() instanceof ServerLevel serverLevel) {
            VehicleMissileProfile profile = this.profile();
            this.spawnMissileExplosionEffects(serverLevel);
            Entity owner = this.ownerId < 0 ? null : this.level().getEntity(this.ownerId);
            boolean directHitVehicle = this.directHitVehicleId >= 0;
            float explosionPower = directHitVehicle ? profile.explosionPower() * VEHICLE_DIRECT_HIT_BLOCK_DAMAGE_SCALE : profile.explosionPower();
            boolean incendiary = INCENDIARY.contains(this.weaponId);
            // The blast is drawn and heard by clients from a MissileBlastPayload (the boom arrives with the shockwave);
            // vanilla's own puffs and instant bang would sit on top of it.
            this.level().explode(this, null, ttv.migami.jeg.entity.BulletEntity.scaleEntityDamage(this.blockBreakingCalculator(), this.damageScale, attack, this), this.getX(), this.getY(), this.getZ(),
                    explosionPower, incendiary, ExplosionInteraction.MOB, ParticleTypes.SMOKE, ParticleTypes.SMOKE,
                    WeightedList.of(), Holder.direct(SoundEvents.EMPTY));
            DistantTerrainRefresh.afterBlast();
            if (incendiary) {
                this.igniteSurroundings(serverLevel);
            }
            // What it hit cooks off around the crater (the A-10's Mavericks).
            SecondaryBlasts.afterImpact(serverLevel, this.weaponId, this.position(), this.random, this.damageScale, attack);
            Entity ownerVehicle = owner == null ? null : owner.getVehicle();
            Vec3 explosionPos = this.position();
            for (VehicleEntity target : this.level().getEntitiesOfClass(VehicleEntity.class, this.getBoundingBox().inflate(profile.blastRadius()))) {
                if (target != ownerVehicle) {
                    float damage = profile.vehicleDamage();
                    if (target.getId() != this.directHitVehicleId) {
                        damage *= blastFalloff(target, explosionPos, profile.blastRadius(), directHitVehicle);
                    }
                    if (damage > 0.5F) {
                        attack.hurt(target, this.damageSources().explosion(this, owner), damage * this.damageScale);
                    }
                }
            }
            for (LivingEntity target : this.level().getEntitiesOfClass(LivingEntity.class, this.getBoundingBox().inflate(profile.blastRadius()))) {
                if (target != owner) {
                    float damage = profile.livingDamage() * blastFalloff(target, explosionPos, profile.blastRadius(), directHitVehicle);
                    if (damage > 0.5F) {
                        attack.hurt(target, this.damageSources().explosion(this, owner), damage * this.damageScale);
                    }
                }
            }
        }
        this.discard();
    }

    /**
     * How much of a blast's damage reaches a target: a round zone, full at the centre and easing off towards the edge
     * (three quarters at half the radius, nothing at the rim). Measured to the nearest part of the target, so a big
     * vehicle is hit as soon as the blast touches it. A missile that went off against a vehicle spends itself on it:
     * everything else counts as further away.
     */
    private static float blastFalloff(Entity target, Vec3 centre, double radius, boolean directHitVehicle) {
        double distance = Math.sqrt(target.getBoundingBox().distanceToSqr(centre));
        if (directHitVehicle) {
            distance *= VEHICLE_DIRECT_HIT_FALLOFF_DISTANCE_SCALE;
        }
        if (distance >= radius) {
            return 0.0F;
        }
        double share = distance / radius;
        return (float) (1.0D - share * share);
    }

    /** Vanilla's explosion, but dense blocks crumble, the more so the bigger the warhead (see WarheadBlockDamage). */
    private ExplosionDamageCalculator blockBreakingCalculator() {
        return WarheadBlockDamage.calculator(this, BLOCK_RESISTANCE_SCALE.getOrDefault(this.weaponId, 1.0F));
    }

    /** Spreads fire over the ground around the blast and sets everything caught in it burning. */
    private void igniteSurroundings(ServerLevel level) {
        BlockPos centre = this.blockPosition();
        int radius = Mth.ceil(INCENDIARY_RADIUS);
        for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-radius, -radius, -radius), centre.offset(radius, radius, radius))) {
            if (pos.distSqr(centre) > INCENDIARY_RADIUS * INCENDIARY_RADIUS || this.random.nextFloat() > INCENDIARY_COVERAGE) {
                continue;
            }
            if (level.getBlockState(pos).isAir() && BaseFireBlock.canBePlacedAt(level, pos, Direction.UP)) {
                level.setBlockAndUpdate(pos, BaseFireBlock.getState(level, pos));
            }
        }
        for (Entity entity : level.getEntities(this, this.getBoundingBox().inflate(INCENDIARY_RADIUS))) {
            if (!entity.fireImmune() && entity.distanceToSqr(this) <= INCENDIARY_RADIUS * INCENDIARY_RADIUS
                    && !(entity instanceof VehicleEntity)) {
                attack.ignite(entity, INCENDIARY_BURN_SECONDS);
            }
        }
        double spread = INCENDIARY_RADIUS * 0.6D;
        BulletEntity.sendLongDistanceParticles(level, ParticleTypes.FLAME, this.getX(), this.getY() + 0.5D, this.getZ(), 220, spread, 0.8D, spread, 0.08D);
        BulletEntity.sendLongDistanceParticles(level, ParticleTypes.LAVA, this.getX(), this.getY() + 0.5D, this.getZ(), 40, spread * 0.6D, 0.5D, spread * 0.6D, 0.0D);
        level.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.FIRECHARGE_USE, SoundSource.BLOCKS, 6.0F, 0.6F);
    }

    /**
     * Scales with the warhead: a fireball, flying fire and earth, a column of smoke, a shockwave, a deep boom and a shake.
     * Each client draws the blast and, as the shockwave reaches it, plays the boom and shakes its own view, so a blast far
     * away is seen before it is heard.
     */
    private void spawnMissileExplosionEffects(ServerLevel serverLevel) {
        float power = this.profile().explosionPower();
        MissileBlastPayload blast = new MissileBlastPayload(this.position(), power, (float) this.profile().blastRadius(),
                INCENDIARY.contains(this.weaponId), true)
                .moving(this.getDeltaMovement(), SHAPED_CHARGES.contains(this.weaponId) ? MissileBlastPayload.KIND_SHAPED : MissileBlastPayload.KIND_HE)
                // The Mi-28's Kh-39 shows a slightly smaller shockwave than the A-10's AGM-65G (the user, 2026-12-02); same damage.
                .withShockScale(Reference.id("vehicle_kh39_missile").equals(this.weaponId) ? 0.85F : 1.0F)
                .withSizedWarhead(sizedWarhead(this.weaponId));
        for (ServerPlayer player : serverLevel.players()) {
            if (player.position().distanceToSqr(this.position()) < BLAST_VISIBLE_RANGE * BLAST_VISIBLE_RANGE
                    && ServerPlayNetworking.canSend(player, MissileBlastPayload.TYPE)) {
                ServerPlayNetworking.send(player, blast);
            }
        }
    }

    /**
     * Whether a missile is loaded from medium or large missile ammunition (medium_anti_air_missile,
     * medium_anti_ground_missile, large_anti_ground_missile): its blast shows the expanding air blast whatever its power.
     */
    public static boolean sizedWarhead(Identifier weaponId) {
        var stats = ttv.migami.jeg.vehicle.util.VehicleWeaponStats.get(weaponId);
        if (stats == null || stats.ammoItem() == null) {
            return false;
        }
        String ammo = stats.ammoItem().getPath();
        return ammo.startsWith("medium_") || ammo.startsWith("large_");
    }

    private VehicleMissileProfile profile() {
        return VehicleMissileProfile.get(this.level().isClientSide() ? this.missileWeaponId() : this.weaponId);
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        attack = PillagerPlayerDamage.load(level(), input);
        this.ownerId = input.getIntOr("OwnerId", -1);
        this.targetId = input.getIntOr("TargetId", -1);
        this.weaponId = Identifier.parse(input.getStringOr("WeaponId", Reference.id("vehicle_bmp2_missile").toString()));
        this.damageScale = input.getFloatOr("DamageScale", 1.0F);
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        attack.save(output);
        output.putInt("OwnerId", this.ownerId);
        output.putInt("TargetId", this.targetId);
        output.putString("WeaponId", this.weaponId.toString());
        output.putFloat("DamageScale", this.damageScale);
    }

    @Override
    public boolean hurtServer(ServerLevel serverLevel, DamageSource source, float amount) {
        return false;
    }
}
