package ttv.migami.jeg.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.Level.ExplosionInteraction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.util.PillagerPlayerDamage;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.event.MedalAwards;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;

public class GrenadeEntity extends TimedThrowableItemProjectile implements PillagerPlayerDamage.Carrier, MedalAwards.Shot {
    public void setAttack(PillagerPlayerDamage attack) {
        this.attack = attack;
    }

    private PillagerPlayerDamage attack = PillagerPlayerDamage.NONE;

    @Override
    public PillagerPlayerDamage attack() {
        return this.attack;
    }

    private boolean medalsEnabled;
    private boolean lastRound;
    private boolean silenced;

    @Override
    public void setMedals(boolean enabled, boolean lastRound, boolean silenced) {
        this.medalsEnabled = enabled;
        this.lastRound = lastRound;
        this.silenced = silenced;
    }

    @Override
    public boolean shouldSendMedals() {
        return this.medalsEnabled && !Config.hideMedals();
    }

    @Override
    public boolean firedAsLastRound() {
        return this.lastRound;
    }

    @Override
    public boolean firedSilenced() {
        return this.silenced;
    }

    private static final double DAMAGE_RADIUS_MULTIPLIER = 2.0D;
    private static final float BALANCED_DAMAGE_FACTOR = 5.0F;
    private static final float EDGE_DAMAGE_FLOOR = 0.35F;
    private static final double FALLOFF_EXPONENT = 0.8D;

    @Override
    protected void addAdditionalSaveData(net.minecraft.world.level.storage.ValueOutput output) {
        super.addAdditionalSaveData(output);
        attack.save(output);
        output.putFloat("ExplosionPower", explosionPower);
        output.putBoolean("MedalsEnabled", medalsEnabled);
        output.putBoolean("JustEnoughAmmoMedal", lastRound);
        output.putBoolean("Silenced", silenced);
    }

    @Override
    protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
        super.readAdditionalSaveData(input);
        attack = PillagerPlayerDamage.load(level(), input);
        explosionPower = input.getFloatOr("ExplosionPower", explosionPower);
        medalsEnabled = input.getBooleanOr("MedalsEnabled", false);
        lastRound = input.getBooleanOr("JustEnoughAmmoMedal", false);
        silenced = input.getBooleanOr("Silenced", false);
    }

    private float explosionPower = 3.0F;

    public GrenadeEntity(EntityType<? extends GrenadeEntity> type, Level level) {
        super(type, level);
        this.setItem(ModItems.AMMO.get(Reference.id("grenade")).get().getDefaultInstance());
    }

    public GrenadeEntity(Level level, LivingEntity owner, float explosionPower, int fuseTicks, boolean launched) {
        this(ModEntities.GRENADE.get(), level);
        this.setOwner(owner);
        this.attack = PillagerPlayerDamage.shot(owner);
        this.setFuse(fuseTicks);
        this.explosionPower = explosionPower;
        this.setLaunched(launched);
    }

    @Override
    protected void spawnFlightParticles() {
        Vec3 motion = this.getDeltaMovement();
        double speed = motion.length();
        if (speed <= 0.1D) {
            return;
        }
        this.level().addParticle(
                net.minecraft.core.particles.ParticleTypes.FLAME,
                this.getX(),
                this.getY() + 0.1D,
                this.getZ(),
                -motion.x * 0.1D,
                -motion.y * 0.1D,
                -motion.z * 0.1D
        );
        if (this.random.nextInt(2) == 0) {
            this.level().addParticle(
                    net.minecraft.core.particles.ParticleTypes.SMOKE,
                    this.getX(),
                    this.getY() + 0.1D,
                    this.getZ(),
                    -motion.x * 0.05D,
                    -motion.y * 0.05D,
                    -motion.z * 0.05D
            );
        }
    }

    @Override
    protected Item getDefaultItem() {
        return ModItems.AMMO.get(Reference.id("grenade")).get();
    }

    @Override
    protected void explode() {
        ExplosionInteraction interaction = this.isLaunched() ? ExplosionInteraction.TNT : ExplosionInteraction.MOB;
        float visualPower = Math.max(1.2F, this.explosionPower * 0.5F);
        ServerLevel serverLevel = (ServerLevel) this.level();
        // The realistic blast, not the classic JEG burst (the user's review, 2026-11-18).
        ttv.migami.jeg.vehicle.projectile.RealisticBlast.explode(serverLevel, this, BulletEntity.scaleEntityDamage(null, 1.0F, attack, this), this.position(), visualPower, false, interaction,
                this.getDeltaMovement());
        this.applyBalancedBlastDamage();
        this.igniteNearby();
    }

    private void applyBalancedBlastDamage() {
        double radius = Math.max(2.6D, this.explosionPower * DAMAGE_RADIUS_MULTIPLIER);
        float baseDamage = this.explosionPower * BALANCED_DAMAGE_FACTOR;
        Entity owner = this.getOwner();
        AABB area = this.getBoundingBox().inflate(radius);

        for (LivingEntity target : this.level().getEntitiesOfClass(LivingEntity.class, area)) {
            if (!target.isAlive()) {
                continue;
            }

            double distance = target.distanceTo(this);
            if (distance > radius) {
                continue;
            }

            double t = 1.0D - (distance / radius);
            double curve = Math.pow(Math.max(0.0D, t), FALLOFF_EXPONENT);
            float scale = (float) (EDGE_DAMAGE_FLOOR + (1.0F - EDGE_DAMAGE_FLOOR) * curve);
            float damage = baseDamage * scale;

            if (owner != null && target == owner) {
                damage *= 0.65F;
            }

            if (damage > 0.5F) {
                attack.hurt(target, this.damageSources().explosion(this, owner), damage);
            }
        }
    }

    private void igniteNearby() {
        if (this.isLaunched()) {
            return;
        }
        Level level = this.level();
        BlockPos center = this.blockPosition();
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-1, 0, -1), center.offset(1, 1, 1))) {
            if (!level.getBlockState(pos).isAir()) {
                continue;
            }
            if (level.getRandom().nextBoolean() && Blocks.FIRE.defaultBlockState().canSurvive(level, pos)) {
                level.setBlockAndUpdate(pos, Blocks.FIRE.defaultBlockState());
            }
        }
    }
}
