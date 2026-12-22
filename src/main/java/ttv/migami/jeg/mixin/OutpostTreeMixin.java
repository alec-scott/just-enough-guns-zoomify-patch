package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.feature.trunkplacers.GiantTrunkPlacer;
import net.minecraft.world.level.levelgen.feature.trunkplacers.StraightTrunkPlacer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import ttv.migami.jeg.outpost.OutpostGeneration;

@Mixin(TreeFeature.class)
abstract class OutpostTreeMixin {
    @ModifyReturnValue(method = "getMaxFreeTreeHeight", at = @At("RETURN"))
    private int jeg$portClearance(int free, WorldGenLevel level, int height, BlockPos base, TreeConfiguration tree) {
        if (free <= 0 || !(level instanceof OutpostGeneration.Decoration region)) return free;
        int width = tree.trunkPlacer instanceof StraightTrunkPlacer ? 1
                : tree.trunkPlacer instanceof GiantTrunkPlacer ? 2 : 0;
        // Fail the tree preflight before any roots, logs or foliage are written.
        return width != 0 && region.jeg$blocksTrunk(base, Math.min(free, height), width) ? -1 : free;
    }
}
