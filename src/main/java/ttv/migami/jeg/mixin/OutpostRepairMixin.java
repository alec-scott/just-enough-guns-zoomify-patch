package ttv.migami.jeg.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.outpost.OutpostRepair;

@Mixin(ServerLevel.class)
abstract class OutpostRepairMixin {
    // Level calls this after a successful edit, including explosions and edits without neighbour updates.
    @Inject(method = "updatePOIOnBlockStateChange", at = @At("HEAD"))
    private void jeg$repairDamage(BlockPos pos, BlockState before, BlockState after, CallbackInfo ci) {
        if (!before.isAir() && before.getBlock() != after.getBlock() && (after.isAir() || after.is(BlockTags.FIRE)
                || after.is(Blocks.WATER) || before.is(Blocks.SMOOTH_STONE) || before.is(Blocks.OCHRE_FROGLIGHT))) {
            OutpostRepair.removed((ServerLevel) (Object) this, pos, before);
        }
    }
}
