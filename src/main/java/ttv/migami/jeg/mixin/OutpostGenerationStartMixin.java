package ttv.migami.jeg.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.outpost.OutpostGeneration;

@Mixin(StructureStart.class)
abstract class OutpostGenerationStartMixin implements OutpostGeneration.Marker {
    @Unique private boolean jeg$intentionalVanilla;

    public boolean jeg$isIntentionalVanilla() {
        return jeg$intentionalVanilla;
    }

    public void jeg$markIntentionalVanilla() {
        jeg$intentionalVanilla = true;
    }

    @Inject(method = "createTag", at = @At("RETURN"))
    private void jeg$save(CallbackInfoReturnable<CompoundTag> result) {
        if (jeg$intentionalVanilla) result.getReturnValue().putBoolean("jeg:intentional_vanilla", true);
    }

    @Inject(method = "loadStaticStart", at = @At("RETURN"))
    private static void jeg$load(StructurePieceSerializationContext context, CompoundTag tag, long seed,
            CallbackInfoReturnable<StructureStart> result) {
        var start = result.getReturnValue();
        if (start != null && start.isValid() && tag.getBooleanOr("jeg:intentional_vanilla", false))
            ((OutpostGeneration.Marker)(Object) start).jeg$markIntentionalVanilla();
    }
}
