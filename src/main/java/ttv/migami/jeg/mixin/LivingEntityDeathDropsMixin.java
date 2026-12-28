package ttv.migami.jeg.mixin;

import net.minecraft.server.level.ServerLevel;
import java.util.function.Consumer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.event.GunEvents;

@Mixin(LivingEntity.class)
public abstract class LivingEntityDeathDropsMixin {
    @ModifyArg(method = "dropFromLootTable(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;ZLnet/minecraft/resources/ResourceKey;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;dropFromLootTable(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;ZLnet/minecraft/resources/ResourceKey;Ljava/util/function/Consumer;)V"))
    private Consumer<ItemStack> jeg$filterGunnerLoot(Consumer<ItemStack> drop) {
        LivingEntity self = (LivingEntity) (Object) this;
        return stack -> {
            if (!GunEvents.isReplacedWeaponLoot(self, stack)) {
                drop.accept(stack);
            }
        };
    }

    @Inject(method = "dropAllDeathLoot", at = @At("TAIL"))
    private void jeg$spawnGunnerDrops(ServerLevel level, DamageSource damageSource, CallbackInfo ci) {
        GunEvents.spawnGunnerDrops((LivingEntity) (Object) this);
    }
}
