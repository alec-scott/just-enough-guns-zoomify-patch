package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.outpost.OutpostGeneration;

@Mixin(Structure.class)
abstract class OutpostGenerationMixin {
    @WrapOperation(method = "generate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/structure/Structure;findValidGenerationPoint(Lnet/minecraft/world/level/levelgen/structure/Structure$GenerationContext;)Ljava/util/Optional;"))
    private Optional<Structure.GenerationStub> jeg$choose(Structure structure, Structure.GenerationContext context,
            Operation<Optional<Structure.GenerationStub>> original, Holder<Structure> selected, ResourceKey<Level> dimension,
            @Share("keepVanilla") LocalBooleanRef keepVanilla,
            @Share("yard") LocalBooleanRef yard) {
        var valid = original.call(structure, context);
        if (valid.isEmpty() || dimension != Level.OVERWORLD || !selected.is(BuiltinStructures.PILLAGER_OUTPOST)) return valid;
        var pool = OutpostGeneration.pool(context);
        if (pool == null) return valid;
        var chunk = context.chunkPos();
        if (OutpostGeneration.vanilla(context.seed(), chunk.x(), chunk.z())) {
            keepVanilla.set(true);
            return valid;
        }
        yard.set(true);
        return Optional.of(OutpostGeneration.yard(context, valid.get().position(), pool));
    }

    @Inject(method = "generate", at = @At("RETURN"))
    private void jeg$mark(CallbackInfoReturnable<StructureStart> result, @Share("keepVanilla") LocalBooleanRef keepVanilla,
            @Share("yard") LocalBooleanRef yard) {
        if (yard.get()) OutpostGeneration.markPorts(result.getReturnValue());
        if (keepVanilla.get() && result.getReturnValue().isValid())
            ((OutpostGeneration.Marker)(Object) result.getReturnValue()).jeg$markIntentionalVanilla();
    }
}
