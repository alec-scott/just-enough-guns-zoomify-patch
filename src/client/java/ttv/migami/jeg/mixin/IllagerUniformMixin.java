package ttv.migami.jeg.mixin;

import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.minecraft.client.renderer.entity.IllagerRenderer;
import net.minecraft.client.renderer.entity.state.IllagerRenderState;
import net.minecraft.world.entity.monster.illager.AbstractIllager;
import net.minecraft.world.entity.monster.illager.Pillager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.client.render.outpost.OutpostUniformLayer;
import ttv.migami.jeg.outpost.OutpostUniform;

@Mixin(IllagerRenderer.class)
abstract class IllagerUniformMixin {
    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/monster/illager/AbstractIllager;Lnet/minecraft/client/renderer/entity/state/IllagerRenderState;F)V", at = @At("TAIL"))
    private void jeg$uniform(AbstractIllager mob, IllagerRenderState state, float partialTick, CallbackInfo ci) {
        ((FabricRenderState) state).setData(OutpostUniformLayer.UNIFORM, mob instanceof Pillager guard ? OutpostUniform.get(guard) : null);
    }
}
