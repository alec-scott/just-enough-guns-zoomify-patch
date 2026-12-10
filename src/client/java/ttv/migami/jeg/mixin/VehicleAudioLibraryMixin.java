package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.audio.Library;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.vehicle.client.audio.AudioOutputLayout;

/**
 * Expands Minecraft's streaming OpenAL channel pool from vanilla's 8-channel cap up to 24 so live vehicle radios never
 * starve vanilla music or jukeboxes, but only on devices with at least 64 voices (OpenAL Soft has 255). The wrapped
 * clamp receives {@code sqrt(voices)}; smaller devices keep vanilla's split, so the streaming and static pools never
 * ask for more voices than the device has. Also reads (never sets) the output layout OpenAL negotiated.
 */
@Mixin(Library.class)
public abstract class VehicleAudioLibraryMixin {
    private static final int MIN_ROOT_VOICES = 8; // sqrt(64)

    @Shadow private long currentDevice;

    @Inject(method = "init", at = @At("RETURN"))
    private void jeg$readOutputLayout(CallbackInfo ci) {
        AudioOutputLayout.read(this.currentDevice);
    }

    @WrapOperation(method = "init", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Mth;clamp(III)I", ordinal = 0))
    private int jeg$expandStreamingPool(int value, int min, int max, Operation<Integer> original) {
        int base = original.call(value, min, max);
        if (value < MIN_ROOT_VOICES) {
            return base;
        }
        // voices >= 64: streaming <= min(24, sqrt + 8) leaves at least 48 static voices.
        return Math.min(24, Math.max(base, value + 8));
    }
}
