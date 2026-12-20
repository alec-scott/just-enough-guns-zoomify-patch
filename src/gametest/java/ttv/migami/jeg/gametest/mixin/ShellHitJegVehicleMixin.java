package ttv.migami.jeg.gametest.mixin;

import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.gametest.ShellHitProbe;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/** Dev game tests only: read-only observation of cannon-shell hurtServer calls on JEG vehicles. */
@Mixin(VehicleEntity.class)
abstract class ShellHitJegVehicleMixin {
    @Inject(method = "hurtServer(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("HEAD"))
    private void jeg$shellHitBegin(net.minecraft.server.level.ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        ShellHitProbe.begin((VehicleEntity) (Object) this, source, amount);
    }

    @Inject(method = "hurtServer(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("RETURN"))
    private void jeg$shellHitEnd(net.minecraft.server.level.ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        ShellHitProbe.end((VehicleEntity) (Object) this, cir.getReturnValueZ());
    }
}
