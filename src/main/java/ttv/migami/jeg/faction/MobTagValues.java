package ttv.migami.jeg.faction;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.entity.Mob;
import org.jetbrains.annotations.Nullable;

/** Values that raids and patrols keep in a mob's entity tags ({@code prefix + value}), so they survive a save. */
public final class MobTagValues {
    private MobTagValues() {}

    @Nullable
    public static String read(Mob mob, String prefix) {
        for (String tag : mob.entityTags()) {
            if (tag.startsWith(prefix)) {
                return tag.substring(prefix.length());
            }
        }
        return null;
    }

    /** Drops every value under {@code prefix}, then stores {@code value} unless it is null or blank. */
    public static void replace(Mob mob, String prefix, @Nullable String value) {
        List<String> stale = new ArrayList<>();
        for (String tag : mob.entityTags()) {
            if (tag.startsWith(prefix)) {
                stale.add(tag);
            }
        }
        for (String tag : stale) {
            mob.removeTag(tag);
        }
        if (value != null && !value.isBlank()) {
            mob.addTag(prefix + value);
        }
    }

    @Nullable
    public static UUID parseUuid(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
