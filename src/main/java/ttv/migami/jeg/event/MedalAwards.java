package ttv.migami.jeg.event;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalEntityTypeTags;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.entity.monster.phantom.AbstractTerrorPhantom;
import ttv.migami.jeg.network.MedalType;
import ttv.migami.jeg.network.NetworkHandler;

/** Kill medals for guns with medals switched on. The headshot medal is sent by the bullet, which knows where it hit. */
public final class MedalAwards {
    /** A shot that remembers what its gun was like when it was fired. */
    public interface Shot {
        void setMedals(boolean enabled, boolean lastRound, boolean silenced);

        boolean shouldSendMedals();

        boolean firedAsLastRound();

        boolean firedSilenced();

        Entity getOwner();
    }

    /** Vanilla's burning damage does not know who lit the fire. */
    private static final Map<LivingEntity, UUID> BURNS = new WeakHashMap<>();

    private MedalAwards() {}

    public static void recordBurn(Shot shot, Entity target) {
        if (target instanceof LivingEntity victim && victim.isAlive() && victim.isOnFire()
                && shot.shouldSendMedals() && shot.getOwner() instanceof ServerPlayer shooter) {
            BURNS.put(victim, shooter.getUUID());
        }
    }

    public static void forgetBurn(LivingEntity victim) {
        BURNS.remove(victim);
    }

    static UUID takeBurn(LivingEntity victim, DamageSource source) {
        UUID shooter = BURNS.remove(victim);
        return shooter != null && victim.isOnFire() && source.is(DamageTypes.ON_FIRE) ? shooter : null;
    }

    public static void onDeath(LivingEntity victim, DamageSource source) {
        if (victim instanceof AbstractTerrorPhantom phantom && !phantom.claimDeathMedals()) {
            return;
        }
        UUID burn = takeBurn(victim, source);
        if (source.getDirectEntity() instanceof Shot shot) {
            if (shot.shouldSendMedals() && shot.getOwner() instanceof ServerPlayer shooter && shooter != victim) {
                sendKill(shooter, victim);
                if (shot.firedAsLastRound()) {
                    NetworkHandler.sendMedal(shooter, MedalType.COMBAT_JUST_ENOUGH_AMMO);
                }
                if (shot.firedSilenced()) {
                    NetworkHandler.sendMedal(shooter, MedalType.COMBAT_HUSH);
                }
                if (source.is(DamageTypeTags.IS_EXPLOSION)) {
                    NetworkHandler.sendMedal(shooter, MedalType.GEAR_BOOM);
                }
            }
            return;
        }
        if (burn == null || Config.hideMedals()) {
            return;
        }
        ServerPlayer shooter = victim.level().getServer().getPlayerList().getPlayer(burn);
        if (shooter != null && shooter != victim) {
            sendKill(shooter, victim);
            NetworkHandler.sendMedal(shooter, MedalType.GEAR_BBQ);
        }
    }

    private static void sendKill(ServerPlayer shooter, LivingEntity victim) {
        NetworkHandler.sendKillMedal(shooter);
        if (isKingslayer(victim)) {
            NetworkHandler.sendMedal(shooter, MedalType.COMBAT_KINGSLAYER);
        }
    }

    static boolean isKingslayer(LivingEntity victim) {
        return victim instanceof AbstractTerrorPhantom || victim.getType().builtInRegistryHolder().is(ConventionalEntityTypeTags.BOSSES)
                || victim.entityTags().contains(GunEvents.JEG_ELITE_GUNNER_TAG);
    }
}
