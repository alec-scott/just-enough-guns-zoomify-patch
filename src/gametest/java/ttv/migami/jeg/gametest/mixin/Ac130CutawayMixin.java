package ttv.migami.jeg.gametest.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.gametest.Ac130AnimationDev;

@Mixin(targets = "ttv.migami.jeg.vehicle.client.render.AbstractVehicleGeoRenderer")
abstract class Ac130CutawayMixin {
    @Inject(method = "submit(Lttv/migami/jeg/vehicle/client/render/VehicleRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", at = @At("HEAD"), cancellable = true)
    private void hideReviewAirframe(CallbackInfo ci) {
        if (Ac130AnimationDev.cutaway) ci.cancel();
    }
}
