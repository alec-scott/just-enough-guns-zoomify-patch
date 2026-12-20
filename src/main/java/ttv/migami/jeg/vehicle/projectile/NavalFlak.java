package ttv.migami.jeg.vehicle.projectile;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.entity.raid.Raider;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModParticleTypes;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;

public final class NavalFlak {
    private NavalFlak() {}

    static boolean clear(ServerLevel level, ShellEntity shell, @Nullable Entity owner, Entity target, Vec3 point) {
        if (level.clip(new ClipContext(point, target.getBoundingBox().getCenter(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY, shell)).getType() != HitResult.Type.MISS) return false;
        if (owner == null) return true;
        Entity pilot = target instanceof VehicleMissileEntity missile ? missile.owner() : target.getControllingPassenger();
        return !friendly(owner, target) && (pilot == null || !friendly(owner, pilot))
                && target.getPassengers().stream().noneMatch(rider -> friendly(owner, rider));
    }

    private static boolean friendly(Entity owner, Entity entity) {
        return owner == entity || owner.isAlliedTo(entity) || owner instanceof Pillager
                && (entity instanceof Raider || !entity.isVehicle() && entity.entityTags().contains(Mk42Entity.OUTPOST_TAG));
    }

    public static void standardBurst(ServerLevel level, Vec3 at) {
        puff(level, at, false);
    }

    static void burst(ServerLevel level, Vec3 at) {
        puff(level, at, true);
    }

    private static void puff(ServerLevel level, Vec3 at, boolean naval) {
        double flash = naval ? 0.6D : 0.3D;
        double cloud = naval ? 1.3D : 0.4D;
        double smoke = naval ? 1.2D : 0.6D;
        level.sendParticles(ModParticleTypes.SMALL_EXPLOSION.get(), true, false, at.x, at.y, at.z,
                naval ? 15 : 5, flash, flash, flash, 0.04D);
        level.sendParticles(ParticleTypes.EXPLOSION, true, false, at.x, at.y, at.z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        level.sendParticles(ModParticleTypes.FLAK_PUFF.get(), true, false, at.x, at.y, at.z,
                naval ? 21 : 7, cloud, cloud, cloud, 0.01D);
        level.sendParticles(ParticleTypes.SMOKE, true, false, at.x, at.y, at.z,
                naval ? 30 : 10, smoke, smoke, smoke, 0.02D);
        float pitch = 1.55F + level.getRandom().nextFloat() * 0.3F;
        float volume = BulletEntity.FLAK_BURST_VOLUME;
        level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, volume, pitch);
        level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, volume * 0.6F, pitch * 0.6F);
    }
}
