package ttv.migami.jeg.vehicle.projectile;

import java.util.Comparator;
import java.util.Optional;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.init.ModEntities;

public final class VehicleDecoyEntity extends Entity {
    private static final EntityDataAccessor<Boolean> DATA_SMOKE = SynchedEntityData.defineId(VehicleDecoyEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Byte> DATA_FADE_REMAINING = SynchedEntityData.defineId(VehicleDecoyEntity.class, EntityDataSerializers.BYTE);
    private static final int FLARE_LIFE_TICKS = 200;
    private static final float FLARE_FADE_TICKS = 50.0F;
    private static final int SMOKE_LIFE_TICKS = 400;
    private static final int SMOKE_IGNITE_TICKS = 4;
    private static final double SMOKE_BLOCK_RANGE = 12.0D;
    /** How far each discharger grenade's smoke spreads. */
    private static final float SMOKE_SCREEN_RADIUS = 4.5F;

    public VehicleDecoyEntity(EntityType<? extends VehicleDecoyEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    private VehicleDecoyEntity(Level level, Vec3 position, Vec3 velocity, boolean smoke) {
        this(ModEntities.VEHICLE_DECOY.get(), level);
        this.entityData.set(DATA_SMOKE, smoke);
        this.setPos(position);
        this.setDeltaMovement(velocity);
    }

    public static VehicleDecoyEntity flare(Level level, Entity shooter, Vec3 position, Vec3 direction, float velocity, float inaccuracy) {
        VehicleDecoyEntity decoy = new VehicleDecoyEntity(level, position, Vec3.ZERO, false);
        decoy.shootFrom(shooter, direction, velocity, inaccuracy);
        return decoy;
    }

    public static VehicleDecoyEntity smoke(Level level, Entity shooter, Vec3 position, Vec3 direction, float velocity, float inaccuracy) {
        VehicleDecoyEntity decoy = new VehicleDecoyEntity(level, position, Vec3.ZERO, true);
        decoy.shootFrom(shooter, direction, velocity, inaccuracy);
        return decoy;
    }

    public static Optional<VehicleDecoyEntity> findNearest(Level level, Vec3 position, double range) {
        AABB area = new AABB(position, position).inflate(range);
        return level.getEntitiesOfClass(VehicleDecoyEntity.class, area).stream()
                .min(Comparator.comparingDouble(decoy -> decoy.distanceToSqr(position)));
    }

    public static boolean isSmokeBlockingTarget(Entity target) {
        AABB area = target.getBoundingBox().inflate(SMOKE_BLOCK_RANGE);
        return !target.level().getEntitiesOfClass(VehicleDecoyEntity.class, area, VehicleDecoyEntity::isSmokeDecoy).isEmpty();
    }

    public boolean isSmokeDecoy() {
        return this.entityData.get(DATA_SMOKE);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_SMOKE, false);
        builder.define(DATA_FADE_REMAINING, (byte) FLARE_FADE_TICKS);
    }

    @Override
    public void tick() {
        super.tick();
        if (this.isSmokeDecoy()) {
            this.tickSmoke();
            return;
        }
        this.tickFlare();
    }

    private void tickFlare() {
        this.setDeltaMovement(this.getDeltaMovement().add(0.0D, -0.02D, 0.0D));
        this.move(MoverType.SELF, this.getDeltaMovement());
        if (this.level().isClientSide()) {
            this.flareParticles();
        } else if (this.tickCount > FLARE_LIFE_TICKS || this.isInWater() || this.onGround()) {
            this.discard();
        } else if (FLARE_LIFE_TICKS - this.tickCount < FLARE_FADE_TICKS) {
            this.entityData.set(DATA_FADE_REMAINING, (byte) (FLARE_LIFE_TICKS - this.tickCount));
        }
    }

    /**
     * A flare burning: thick white smoke left hanging along its path (the arcs a salvo draws across the sky), white
     * sparks shedding off it and falling, a lick of flame at its heart; a spray of sparks as it ignites.
     */
    private void flareParticles() {
        float burn = this.flareBurn(1.0F);
        double x = this.getX();
        double y = this.getY() + 0.17D;
        double z = this.getZ();
        if (this.tickCount <= 2) {
            for (int i = 0; i < 10; i++) {
                this.level().addAlwaysVisibleParticle(ParticleTypes.SMALL_FLAME, true, x, y, z,
                        this.random.nextGaussian() * 0.14D, this.random.nextGaussian() * 0.10D + 0.03D, this.random.nextGaussian() * 0.14D);
            }
        }
        if (burn <= 0.05F) {
            return;
        }
        // The smoke trail, real smoke (SmokeFx; 2026-11-19, it was sprite puffs), laid back along this tick's path so it
        // stays unbroken at speed: thick and white behind the flare, thinning as it hangs and drifts.
        double px = this.xo;
        double py = this.yo + 0.17D;
        double pz = this.zo;
        int puffs = this.getDeltaMovement().length() > 0.8D ? 3 : 2;
        for (int i = 0; i < puffs; i++) {
            double t = (i + this.random.nextDouble() * 0.5D) / puffs;
            ttv.migami.jeg.vehicle.effect.SmokeFx.emit(this.level(), new Vec3(Mth.lerp(t, px, x), Mth.lerp(t, py, y), Mth.lerp(t, pz, z)),
                    new Vec3(this.random.nextGaussian() * 0.004D, 0.006D, this.random.nextGaussian() * 0.004D),
                    ttv.migami.jeg.vehicle.effect.SmokeFx.WHITE, 0.7F + 0.5F * burn);
        }
        int sparks = burn > 0.5F ? 2 : 1;
        for (int i = 0; i < sparks; i++) {
            this.level().addAlwaysVisibleParticle(ParticleTypes.SMALL_FLAME, true, x, y, z,
                    this.random.nextGaussian() * 0.05D, -0.04D + this.random.nextGaussian() * 0.025D, this.random.nextGaussian() * 0.05D);
        }
        if (this.random.nextFloat() < 0.6F) {
            ttv.migami.jeg.vehicle.effect.SmokeFx.emit(this.level(), new Vec3(x, y, z),
                    new Vec3(this.random.nextGaussian() * 0.01D, 0.01D, this.random.nextGaussian() * 0.01D), ttv.migami.jeg.vehicle.effect.SmokeFx.FIRE, 0.35F);
        }
    }

    /** How brightly a flare still burns: fully for most of its life, dying away over its last two and a half seconds. */
    public float flareBurn(float partialTick) {
        if (this.isSmokeDecoy()) {
            return 0.0F;
        }
        int remaining = this.entityData.get(DATA_FADE_REMAINING);
        return remaining >= FLARE_FADE_TICKS ? 1.0F : Math.max(0.0F, (remaining - partialTick) / FLARE_FADE_TICKS);
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        // A burning flare lights the sky a long way off.
        return distance < 320.0D * 320.0D;
    }

    /**
     * A smoke grenade from the vehicle's dischargers: it flies out a few blocks, bursts and lays its share of the screen.
     * The screen is drawn by each client as one billowing cloud (SmokeScreenPayload, MissileBlastRenderer), no longer a
     * blizzard of vanilla campfire smoke (the user's review, R17); the eight grenades of a salvo make a wall round the
     * front of the vehicle. While it lasts, it still hides what is behind it from missiles (isSmokeBlockingTarget).
     */
    private void tickSmoke() {
        this.move(MoverType.SELF, this.getDeltaMovement());
        if (this.tickCount == SMOKE_IGNITE_TICKS) {
            this.setDeltaMovement(Vec3.ZERO);
            if (this.level() instanceof ServerLevel serverLevel) {
                serverLevel.sendParticles(ParticleTypes.FLAME, this.getX(), this.getY(), this.getZ(), 12, 0.2D, 0.2D, 0.2D, 0.08D);
                ttv.migami.jeg.network.SmokeScreenPayload.send(serverLevel, this.position(), SMOKE_SCREEN_RADIUS,
                        SMOKE_LIFE_TICKS - SMOKE_IGNITE_TICKS, 256.0D);
            }
        }
        if (this.tickCount > SMOKE_LIFE_TICKS) {
            this.discard();
        }
    }

    private void shootFrom(Entity shooter, Vec3 direction, float velocity, float inaccuracy) {
        Vec3 randomOffset = new Vec3(
                this.random.triangle(0.0D, 0.0172275D * inaccuracy),
                this.random.triangle(0.0D, 0.0172275D * inaccuracy),
                this.random.triangle(0.0D, 0.0172275D * inaccuracy)
        );
        Vec3 shot = direction.normalize().add(randomOffset).normalize().scale(velocity);
        this.setDeltaMovement(shooter.getDeltaMovement().scale(0.75D).add(shot));
        double horizontal = shot.horizontalDistance();
        this.setYRot((float) (Mth.atan2(shot.x, shot.z) * Mth.RAD_TO_DEG));
        this.setXRot((float) (Mth.atan2(shot.y, horizontal) * Mth.RAD_TO_DEG));
        this.yRotO = this.getYRot();
        this.xRotO = this.getXRot();
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        this.entityData.set(DATA_SMOKE, input.getBooleanOr("Smoke", false));
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        output.putBoolean("Smoke", this.isSmokeDecoy());
    }

    @Override
    public boolean hurtServer(ServerLevel serverLevel, DamageSource source, float amount) {
        return false;
    }
}
