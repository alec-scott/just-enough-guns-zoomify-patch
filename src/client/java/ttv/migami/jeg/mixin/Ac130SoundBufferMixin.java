package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.sounds.FiniteAudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SoundBufferLibrary.class)
abstract class Ac130SoundBufferMixin {
    // Apply gain on fresh decode only. Full roll already reaches the source gain ceiling.
    @WrapOperation(method = "lambda$getCompleteBuffer$1", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/sounds/FiniteAudioStream;readAll()Ljava/nio/ByteBuffer;"))
    private ByteBuffer jeg$ac130Gain(FiniteAudioStream stream, Operation<ByteBuffer> decode, Identifier id) {
        ByteBuffer data = decode.call(stream);
        String prefix = "sounds/vehicle/ac130/";
        String path = id.getPath();
        if (!id.getNamespace().equals("jeg") || !path.startsWith(prefix) || !path.endsWith(".ogg")) return data;
        String clip = path.substring(prefix.length(), path.length() - 4);
        if (clip.endsWith("_cockpit")) clip = clip.substring(0, clip.length() - 8);
        switch (clip) {
            case "engine", "engine_distant", "engine_idle", "engine_shutdown", "engine_start", "flyby",
                    "taxi/brake", "taxi/taxi", "taxi/tread", "airframe/apu", "airframe/cabin", "airframe/climb",
                    "airframe/cockpit_flight", "airframe/descent", "airframe/feather", "airframe/flaps",
                    "airframe/gear", "airframe/ground_run", "airframe/lock", "airframe/power_fall",
                    "airframe/power_rise", "airframe/prop_chop", "airframe/prop_chop_slow", "airframe/roll_full",
                    "airframe/roll_start", "airframe/runup", "airframe/runway_roll", "airframe/start_catch",
                    "airframe/strut", "airframe/surface", "airframe/takeoff", "airframe/touchdown",
                    "airframe/turbine", "airframe/tyre", "airframe/windmill" -> {}
            default -> { return data; }
        }
        AudioFormat format = stream.getFormat();
        if (!AudioFormat.Encoding.PCM_SIGNED.equals(format.getEncoding()) || format.getSampleSizeInBits() != 16
                || data.isReadOnly() || data.remaining() % 2 != 0) return data;
        var samples = data.duplicate().order(format.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        for (int i = 0; i < samples.remaining(); i++) {
            float value = samples.get(i) * 1.15F;
            // Smooth the last 2% of headroom for unusually hot peaks in resource packs.
            if (Math.abs(value) > 32112F) {
                value = Math.copySign(32112F + 655F * (float) Math.tanh((Math.abs(value) - 32112F) / 655F), value);
            }
            samples.put(i, (short) Math.round(value));
        }
        return data;
    }
}
