package ttv.migami.jeg.mixin;

import com.mojang.blaze3d.audio.Library;
import java.nio.IntBuffer;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * With Directional Audio on, also asks OpenAL for stereo HRTF output ({@code ALC_OUTPUT_MODE_SOFT =
 * ALC_STEREO_HRTF_SOFT}) when Minecraft opens the sound device.
 *
 * <p>Vanilla only asks for HRTF, and OpenAL Soft chooses the channel layout itself. On a player's client in the yftm
 * pack (2026-12-03) it chose 7.1 surround on a plain stereo headphone output, every launch and every engine restart,
 * and reported HRTF as unsupported for that format (status 5). A sound behind the listener then went to the rear
 * channels, which reach stereo headphones about 12 dB down. A vehicle radio faded when its listener turned away from
 * it. The same OpenAL Soft build opened the same device as stereo HRTF outside the game, so the cause sits inside that
 * game process; asking for stereo HRTF explicitly fixed it live (facing the radio and facing away measured level).
 */
@Mixin(Library.class)
public abstract class StereoHrtfLibraryMixin {
    @Unique private static final int ALC_HRTF_SOFT = 0x1992;
    @Unique private static final int ALC_OUTPUT_MODE_SOFT = 0x19AC;
    @Unique private static final int ALC_STEREO_HRTF_SOFT = 0x19B2;

    @Inject(method = "createAttributes", at = @At("RETURN"), cancellable = true)
    private void jeg$requestStereoHrtf(MemoryStack stack, boolean enableHrtf, CallbackInfoReturnable<IntBuffer> cir) {
        IntBuffer attrs = cir.getReturnValue();
        if (!enableHrtf || attrs == null) {
            return;
        }
        // Pairs of (key, value) up to a 0 key. Only add the mode when Minecraft actually asked for HRTF (the device
        // has an HRTF data set) and nothing else already chose an output mode.
        int end = -1;
        boolean hrtfRequested = false;
        for (int i = attrs.position(); i < attrs.limit(); i += 2) {
            int key = attrs.get(i);
            if (key == 0) {
                end = i;
                break;
            }
            if (key == ALC_OUTPUT_MODE_SOFT) {
                return;
            }
            if (key == ALC_HRTF_SOFT && i + 1 < attrs.limit() && attrs.get(i + 1) != 0) {
                hrtfRequested = true;
            }
        }
        if (end < 0 || !hrtfRequested) {
            return;
        }
        // Allocated in the caller's stack frame, which stays open until the context is created.
        IntBuffer out = stack.callocInt(end - attrs.position() + 3);
        for (int i = attrs.position(); i < end; i++) {
            out.put(attrs.get(i));
        }
        out.put(ALC_OUTPUT_MODE_SOFT).put(ALC_STEREO_HRTF_SOFT).put(0).flip();
        cir.setReturnValue(out);
    }
}
