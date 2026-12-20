package ttv.migami.jeg.outpost;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Locale;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.illager.Pillager;
import org.jetbrains.annotations.Nullable;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public record OutpostUniform(Identifier clothing, Identifier insignia) {
    private static final String ROOT = "textures/entity/outpost/uniform/";
    private static final long UNIT = 0x554e4954L;
    private static final Codec<OutpostUniform> CODEC = RecordCodecBuilder.create(i -> i.group(
            Identifier.CODEC.fieldOf("clothing").forGetter(OutpostUniform::clothing),
            Identifier.CODEC.fieldOf("insignia").forGetter(OutpostUniform::insignia)
    ).apply(i, OutpostUniform::new));
    private static final AttachmentType<OutpostUniform> TYPE = AttachmentRegistry.create(
            Reference.id("outpost_uniform"), builder -> builder.persistent(CODEC).syncWith(StreamCodec.composite(
                    Identifier.STREAM_CODEC, OutpostUniform::clothing,
                    Identifier.STREAM_CODEC, OutpostUniform::insignia, OutpostUniform::new), AttachmentSyncPredicate.all()));

    static void register() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof Pillager guard) resolve(level, guard);
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (!success) return;
            var level = server.overworld();
            for (var entity : level.getAllEntities())
                if (entity instanceof Pillager guard) resolve(level, guard);
        });
    }

    private static void resolve(ServerLevel level, Pillager guard) {
        boolean operator = guard.entityTags().contains(OutpostDefences.GUNNER);
        if (!operator && !Outposts.isGuard(guard) && !guard.hasAttached(TYPE)) return;
        if (Outposts.enabled(level)) {
            Site site = OutpostSites.get(level).guards.get(guard.getUUID());
            if (site == null && operator) {
                site = OutpostDefences.operatorSite(level, guard);
                // The mount may load later, or its crew may already have bailed out.
                if (site == null) return;
            }
            if (site != null && site.variant > 0) {
                dress(guard, site);
                return;
            }
        }
        if (guard.hasAttached(TYPE)) guard.removeAttached(TYPE);
    }

    static void dress(Pillager guard, Site site) {
        var uniform = forSite(site);
        if (uniform != null && !uniform.equals(get(guard))) guard.setAttached(TYPE, uniform);
    }

    static @Nullable OutpostUniform forSite(Site site) {
        if (site.variant < 1 || site.variant > Outposts.CLIFF) return null;
        var profile = site.profile;
        int unit = profile.version() == 0 ? Math.floorMod(OutpostGeneration.mix(site.origin.asLong() ^ UNIT), 4)
                : profile.pick(UNIT, 4);
        String family = Outposts.variantName(site.variant);
        String region = profile.region().name().toLowerCase(Locale.ROOT);
        String style = profile.battery().isPresent() ? "coast_" : "inland_";
        return new OutpostUniform(Reference.id(ROOT + family + "/" + region + ".png"),
                Reference.id(ROOT + "insignia/" + style + unit + ".png"));
    }

    public static @Nullable OutpostUniform get(Pillager guard) {
        return guard.getAttached(TYPE);
    }
}
