package ttv.migami.jeg.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.outpost.OutpostSpawning;

@Mixin(SpawnPlacements.class)
abstract class OutpostNaturalSpawnMixin {
    @Inject(method = "checkSpawnRules", at = @At("HEAD"), cancellable = true)
    private static void jeg$checkOutpost(EntityType<?> type, ServerLevelAccessor access, EntitySpawnReason reason,
                                          BlockPos pos, RandomSource random, CallbackInfoReturnable<Boolean> result) {
        if (type == EntityType.PILLAGER && reason == EntitySpawnReason.NATURAL
                && access instanceof ServerLevel level && OutpostSpawning.suppressed(level, pos)) {
            result.setReturnValue(false);
        }
    }
}
