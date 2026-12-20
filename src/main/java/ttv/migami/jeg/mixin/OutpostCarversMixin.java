package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import ttv.migami.jeg.outpost.OutpostGeneration;

@Mixin(NoiseBasedChunkGenerator.class)
abstract class OutpostCarversMixin {
    @ModifyExpressionValue(method = "applyCarvers", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/ProtoChunk;getOrCreateCarvingMask()Lnet/minecraft/world/level/chunk/CarvingMask;"))
    private CarvingMask jeg$guardFootings(CarvingMask original, @Local(argsOnly = true) StructureManager structures,
                                           @Local(argsOnly = true) ChunkAccess chunk) {
        return OutpostGeneration.guardFootings(original, structures, chunk);
    }
}
