package ttv.migami.jeg.init;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;
import ttv.migami.jeg.Reference;

public final class ModSounds {
    private ModSounds() {}

    public static final DeferredRegister<SoundEvent> REGISTER = DeferredRegister.create(Registries.SOUND_EVENT, Reference.MOD_ID);
    public static final Map<Identifier, DeferredHolder<SoundEvent, SoundEvent>> ALL = new LinkedHashMap<>();

    static {
        for (Identifier id : loadSoundKeys()) {
            register(id);
        }
    }

    /** The mod's sound with this name, or {@code fallback} if sounds.json does not have it. */
    public static SoundEvent orDefault(String name, SoundEvent fallback) {
        SoundEvent sound = find(Reference.id(name));
        return sound != null ? sound : fallback;
    }

    @Nullable
    public static SoundEvent find(Identifier id) {
        DeferredHolder<SoundEvent, SoundEvent> holder = ALL.get(id);
        return holder != null ? holder.get() : null;
    }

    /** Plays the mod's sound with this name where {@code entity} stands; nothing if sounds.json does not have it. */
    public static void playAt(ServerLevel level, LivingEntity entity, String name, float volume, float pitch) {
        SoundEvent sound = find(Reference.id(name));
        if (sound != null) {
            level.playSound(null, entity.getX(), entity.getY(), entity.getZ(), sound, SoundSource.PLAYERS, volume, pitch);
        }
    }

    private static void register(Identifier id) {
        ALL.computeIfAbsent(id, key -> REGISTER.register(key.getPath(), () -> SoundEvent.createVariableRangeEvent(key)));
    }

    private static List<Identifier> loadSoundKeys() {
        JsonObject json = readSoundsJson();
        return json.keySet().stream().map(Reference::id).toList();
    }

    private static JsonObject readSoundsJson() {
        Identifier path = Identifier.fromNamespaceAndPath(Reference.MOD_ID, "sounds.json");
        String resource = "/assets/" + path.getNamespace() + "/" + path.getPath();
        try (InputStream stream = ModSounds.class.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("Missing sounds.json at " + resource);
            }
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read sounds.json", e);
        }
    }
}
