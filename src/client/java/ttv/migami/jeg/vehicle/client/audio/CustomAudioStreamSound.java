package ttv.migami.jeg.vehicle.client.audio;

import java.util.concurrent.CompletableFuture;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;

/**
 * Marker for a streaming {@link SoundInstance} that supplies its own live {@link AudioStream} rather than reading a
 * static resource file through {@code SoundBufferLibrary}. Intercepted by {@code VehicleSoundEngineMixin}.
 */
public interface CustomAudioStreamSound extends SoundInstance {
    CompletableFuture<AudioStream> openAudioStream();
}
