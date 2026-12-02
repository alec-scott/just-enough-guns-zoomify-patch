package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.audio.Channel;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.sounds.AudioStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.vehicle.client.audio.LivePcmAudioStream;

/**
 * Uses 50 ms streaming buffers (200 ms total queued across 4 OpenAL buffers) for live vehicle radio streams instead
 * of vanilla's 1-second (4-second total) buffer size, and auto-resumes if a long frame hitch momentarily drains the
 * OpenAL buffer queue while the stream is still live. A channel something asked to stop (the sound engine, a
 * {@code /stopsound}, the Records slider at 0) stays stopped, so the engine can release it as usual.
 */
@Mixin(Channel.class)
public abstract class VehicleAudioChannelMixin {
    @Shadow private AudioStream stream;
    @Shadow public abstract boolean stopped();
    @Shadow public abstract void play();

    @Unique private boolean jeg$stopRequested;

    @WrapOperation(method = "attachBufferStream", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/audio/Channel;calculateBufferSize(Ljavax/sound/sampled/AudioFormat;I)I"))
    private int jeg$liveRadioBufferSize(AudioFormat format, int seconds, Operation<Integer> original,
                                        @Local(argsOnly = true) AudioStream stream) {
        if (stream instanceof LivePcmAudioStream live) {
            return live.bufferBytes();
        }
        return original.call(format, seconds);
    }

    @Inject(method = "stop", at = @At("HEAD"))
    private void jeg$markStopRequested(CallbackInfo ci) {
        this.jeg$stopRequested = true;
    }

    @Inject(method = "updateStream", at = @At("TAIL"))
    private void jeg$resumeUnderrunLiveRadio(CallbackInfo ci) {
        if (!this.jeg$stopRequested && this.stream instanceof LivePcmAudioStream live && !live.isClosed() && this.stopped()) {
            this.play();
        }
    }
}
