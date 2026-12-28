package ttv.migami.jeg.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.event.MedalAwards;

@Mixin(Entity.class)
public abstract class MedalBurnMixin {
    @Inject(method = "setRemainingFireTicks", at = @At("HEAD"))
    private void jeg$invalidateBurn(int ticks, CallbackInfo ci) {
        if ((Object) this instanceof LivingEntity victim && victim.level() instanceof ServerLevel
                && victim.getRemainingFireTicks() > 0 && (ticks <= 0 || ticks > victim.getRemainingFireTicks())) {
            MedalAwards.forgetBurn(victim);
        }
    }
}
