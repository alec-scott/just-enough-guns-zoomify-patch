package ttv.migami.jeg.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.outpost.OutpostGeneration;

@Mixin(WorldGenRegion.class)
abstract class OutpostDecorationMixin implements OutpostGeneration.Decoration {
    @Shadow @Final private ChunkStep generatingStep;
    @Unique private OutpostGeneration.DecorationAreas jeg$areas;

    @Override
    public boolean jeg$protectCliff(BlockPos pos, boolean pool) {
        if (generatingStep.targetStatus() != ChunkStatus.FEATURES) return false;
        if (jeg$areas == null) jeg$areas = new OutpostGeneration.DecorationAreas();
        return jeg$areas.protects((WorldGenRegion)(Object) this, generatingStep, pos, pool);
    }

    @Inject(method = "setBlock", at = @At("HEAD"), cancellable = true)
    private void jeg$shaft(BlockPos pos, BlockState state, int flags, int depth, CallbackInfoReturnable<Boolean> result) {
        if ((state.is(Blocks.SNOW) || state.is(Blocks.GLOW_LICHEN) || state.is(BlockTags.LEAVES))
                && jeg$protectCliff(pos, false)) result.setReturnValue(false);
    }
}
