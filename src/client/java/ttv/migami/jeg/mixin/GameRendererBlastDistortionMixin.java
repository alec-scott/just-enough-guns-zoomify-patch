package ttv.migami.jeg.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.client.render.BlastDistortion;
import ttv.migami.jeg.vehicle.client.overlay.Ac130SensorPass;

/**
 * Runs the blast shock-front distortion on the finished level image: after renderLevel (a shader pack's composites and
 * final pass included, checked under Iris + Photon on 2026-12-02) and before the screenshot hook, so F2 shots show it
 * too, and before the GUI. The level's depth is kept just before renderLevel clears it for the hand, so the front and its
 * mist are hidden behind whatever stands nearer than they do.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererBlastDistortionMixin {
    @Inject(method = "renderLevel(Lnet/minecraft/client/DeltaTracker;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearDepthTexture(Lcom/mojang/blaze3d/textures/GpuTexture;D)V"))
    private void jeg$keepLevelDepth(DeltaTracker deltaTracker, CallbackInfo ci) {
        BlastDistortion.keepLevelDepth();
        Ac130SensorPass.keepDepth();
    }

    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;tryTakeScreenshotIfNeeded()V"))
    private void jeg$blastDistortion(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        BlastDistortion.run();
        Ac130SensorPass.run();
    }
}
