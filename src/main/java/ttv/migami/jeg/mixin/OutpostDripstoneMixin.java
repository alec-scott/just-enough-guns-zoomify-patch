package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.DripstoneClusterFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import ttv.migami.jeg.outpost.OutpostGeneration;

@Mixin(DripstoneClusterFeature.class)
abstract class OutpostDripstoneMixin {
    @ModifyReturnValue(method = "canPlacePool", at = @At("RETURN"))
    private boolean jeg$dryFooting(boolean allowed, WorldGenLevel level, BlockPos pos) {
        return allowed && (!(level instanceof OutpostGeneration.Decoration region) || !region.jeg$protectCliff(pos, true));
    }
}
