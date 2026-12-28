package ttv.migami.jeg.outpost;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.AABB;
import ttv.migami.jeg.Reference;

/** Per-level registry. An unloaded UUID still owns its slot. Never infer death from a failed lookup. */
final class OutpostSites extends SavedData {
    private record Roster(Map<UUID, BlockPos> homes, List<BlockPos> vacancies, List<UUID> responders,
                          int retries, boolean manualFirearms) {
        static final MapCodec<Roster> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.unboundedMap(UUIDUtil.STRING_CODEC, BlockPos.CODEC).fieldOf("homes").forGetter(Roster::homes),
                BlockPos.CODEC.listOf().optionalFieldOf("vacancies", List.of()).forGetter(Roster::vacancies),
                UUIDUtil.STRING_CODEC.listOf().optionalFieldOf("responders", List.of()).forGetter(Roster::responders),
                Codec.INT.optionalFieldOf("recruitAttempts", 0).forGetter(Roster::retries),
                Codec.BOOL.optionalFieldOf("manualFirearms", false).forGetter(Roster::manualFirearms)
        ).apply(i, Roster::new));
    }

    private record Conversion(String proof, List<Long> chunks) {
        static final MapCodec<Conversion> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.STRING.optionalFieldOf("conversion", "").forGetter(Conversion::proof),
                Codec.LONG.listOf().optionalFieldOf("convertedChunks", List.of()).forGetter(Conversion::chunks)
        ).apply(i, Conversion::new));
    }

    static final class Site {
        static final Codec<Site> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockPos.CODEC.fieldOf("origin").forGetter(s -> s.origin),
                Rotation.CODEC.fieldOf("rotation").forGetter(s -> s.rotation),
                Roster.CODEC.forGetter(s -> new Roster(s.homes, List.copyOf(s.vacancies), List.copyOf(s.responders),
                        s.recruitAttempts, s.manualFirearms)),
                Codec.BOOL.fieldOf("staffed").forGetter(s -> s.staffed),
                Codec.LONG.fieldOf("alertUntil").forGetter(s -> s.alertUntil),
                Codec.LONG.fieldOf("readyAt").forGetter(s -> s.readyAt),
                Codec.intRange(0, Outposts.CLIFF).optionalFieldOf("variant", 0).forGetter(s -> s.variant),
                Codec.unboundedMap(Codec.STRING, UUIDUtil.STRING_CODEC).optionalFieldOf("assets", Map.of())
                        .forGetter(s -> s.assets),
                Codec.BOOL.optionalFieldOf("decorPending", false).forGetter(s -> s.decorPending),
                Codec.INT.optionalFieldOf("rosterAttempts", 0).forGetter(s -> s.staffAttempts),
                Codec.BOOL.optionalFieldOf("expandedRoster", false).forGetter(s -> s.expandedRoster),
                Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.BOOL).optionalFieldOf("lostAssets", Map.of())
                        .forGetter(s -> s.lostAssets),
                Codec.LONG.optionalFieldOf("replaceAfter", 0L).forGetter(s -> s.replaceAfter),
                Codec.INT.optionalFieldOf("layoutVersion", 0).forGetter(s -> s.layoutVersion),
                Conversion.CODEC.forGetter(s -> new Conversion(s.conversion, s.convertedChunks)),
                OutpostProfile.CODEC.optionalFieldOf("profile", OutpostProfile.LEGACY).forGetter(s -> s.profile)
        ).apply(i, Site::new));

        final BlockPos origin;
        final Rotation rotation;
        int variant;
        final OutpostProfile profile;
        int layoutVersion;
        String conversion;
        List<Long> convertedChunks;
        Boolean journalPresent;
        final Map<String, UUID> assets;
        // Keep the original slot reserved until a replacement is successfully inserted.
        // True means captured (player property), false means destroyed.
        final Map<UUID, Boolean> lostAssets;
        long replaceAfter;
        long nextReplacementAttempt;
        final Map<UUID, BlockPos> homes;
        final Set<BlockPos> vacancies;
        final Set<UUID> responders;
        final BlockPos center;
        final BlockPos lamp;
        boolean staffed;
        boolean manualFirearms;
        boolean expandedRoster;
        boolean rosterChecked;
        int recruitAttempts;
        boolean decorPending;
        int staffAttempts;
        long nextStaffAttempt;
        long alertUntil;
        long readyAt;
        long lastContact;
        long lastVehicleContact = -1;
        UUID polarStepAttempt;
        UUID attacker;
        long attackedUntil;

        Site(BlockPos origin, Rotation rotation, Map<UUID, BlockPos> homes, boolean staffed,
             long alertUntil, long readyAt, int variant, Map<String, UUID> assets) {
            this(origin, rotation, homes, staffed, alertUntil, readyAt, variant, assets, false);
        }

        Site(BlockPos origin, Rotation rotation, Map<UUID, BlockPos> homes, boolean staffed,
             long alertUntil, long readyAt, int variant, Map<String, UUID> assets, boolean decorPending) {
            this(origin, rotation, new Roster(homes, List.of(), List.of(), 0, false), staffed, alertUntil, readyAt,
                    variant, assets, decorPending, 0, false, Map.of(), 0, 0, new Conversion("", List.of()), OutpostProfile.LEGACY);
        }

        private Site(BlockPos origin, Rotation rotation, Roster roster, boolean staffed,
                     long alertUntil, long readyAt, int variant, Map<String, UUID> assets, boolean decorPending,
                     int staffAttempts, boolean expandedRoster, Map<UUID, Boolean> lostAssets, long replaceAfter, int layoutVersion,
                     Conversion conversion, OutpostProfile profile) {
            this.profile = profile;
            this.conversion = conversion.proof();
            this.convertedChunks = conversion.chunks();
            this.layoutVersion = layoutVersion;
            this.lostAssets = new HashMap<>(lostAssets);
            this.replaceAfter = replaceAfter;
            this.expandedRoster = expandedRoster;
            this.staffAttempts = staffAttempts;
            this.decorPending = decorPending && variant > 0;
            this.origin = origin;
            this.rotation = rotation;
            this.variant = variant;
            this.assets = new HashMap<>(assets);
            this.homes = new HashMap<>(roster.homes);
            recruitAttempts = roster.retries;
            manualFirearms = roster.manualFirearms;
            vacancies = new HashSet<>(roster.vacancies);
            responders = new HashSet<>(roster.responders);
            this.staffed = staffed;
            this.alertUntil = alertUntil;
            this.readyAt = readyAt;
            center = variant == Outposts.CLIFF ? at(48, 1, 36) : at(24, 1, 24);
            lamp = variant == Outposts.CLIFF ? at(53, 5, 70) : at(24, 5, 45);
        }

        BlockPos at(int x, int y, int z) {
            return origin.offset(new BlockPos(x, y, z).rotate(rotation));
        }

        private AABB footprint;

        /** Ground-response reach: within {@code radius} of the centre, or within half of it (at most 32) of the footprint. */
        boolean within(BlockPos pos, int radius) {
            return within(pos, radius, radius <= 64 ? Math.min(32, radius / 2) : 0);
        }

        /** How far a ground crew may stray from the site while it follows a hostile player. */
        boolean leash(BlockPos pos) {
            return within(pos, 66, 34);
        }

        private boolean within(BlockPos pos, int radius, int margin) {
            if (center.distSqr(pos) <= (long) radius * radius) return true;
            if (footprint == null) footprint = bounds();
            if (margin == 0 || Math.abs(pos.getY() - center.getY()) > radius) return false;
            return pos.getX() + .5 >= footprint.minX - margin && pos.getX() + .5 <= footprint.maxX + margin
                    && pos.getZ() + .5 >= footprint.minZ - margin && pos.getZ() + .5 <= footprint.maxZ + margin;
        }

        boolean near(BlockPos pos) {
            return within(pos, 64);
        }

        AABB bounds() {
            if (variant == Outposts.CLIFF) return AABB.encapsulatingFullBlocks(origin, at(95, 55, 71));
            return variant == Outposts.AIRFIELD
                    ? AABB.encapsulatingFullBlocks(at(-16, 0, -32), at(63, 24, 47))
                    : AABB.encapsulatingFullBlocks(origin, at(47, 24, 47));
        }
    }

    private static final Codec<OutpostSites> CODEC = Site.CODEC.listOf().xmap(OutpostSites::new, s -> List.copyOf(s.all.values()));
    private static final SavedDataType<OutpostSites> TYPE =
            new SavedDataType<>(Reference.id("outpost_sites_v1"), () -> new OutpostSites(List.of()), CODEC, null);

    final Map<BlockPos, Site> all = new HashMap<>();
    final Map<UUID, Site> guards = new HashMap<>();
    private final Map<UUID, Site> owners = new HashMap<>();
    private final Map<ChunkPos, List<Site>> byCenter = new HashMap<>();
    private ServerLevel level;
    final Set<Site> centers = new HashSet<>();
    final Set<Site> loaded = com.google.common.collect.Sets.filter(centers, site -> OutpostUpgrade.hold(level, site) == null);

    private OutpostSites(List<Site> sites) {
        for (Site site : sites) all.put(site.origin, site);
        all.values().forEach(this::index);
    }

    private void index(Site site) {
        if (site.variant > 0) site.homes.keySet().forEach(id -> guards.put(id, site));
        if (site.variant > 0) site.assets.values().forEach(id -> owners.put(id, site));
        byCenter.computeIfAbsent(ChunkPos.containing(site.center), key -> new ArrayList<>()).add(site);
    }

    Site owner(UUID id) {
        var site = owners.get(id);
        return site != null && OutpostUpgrade.hold(level, site) == null ? site : null;
    }

    Site eventOwner(UUID id) {
        var site = owners.get(id);
        if (site == null) return null;
        var hold = OutpostUpgrade.proofHold(level, site);
        return hold == null || hold.code() == OutpostUpgrade.Code.UNLOADED ? site : null;
    }

    void deployed(Site site, String key, UUID id) {
        UUID old = site.assets.put(key, id);
        if (old != null) {
            owners.remove(old, site);
            site.lostAssets.remove(old);
        }
        owners.put(id, site);
        setDirty();
    }

    void centerLoaded(ChunkPos chunk, boolean present) {
        var sites = byCenter.get(chunk);
        if (sites == null) return;
        if (present) centers.addAll(sites);
        else centers.removeAll(sites);
    }

    static OutpostSites get(ServerLevel level) {
        var data = level.getDataStorage().computeIfAbsent(TYPE);
        data.level = level;
        return data;
    }

    Site register(ServerLevel level, BlockPos origin, Rotation rotation, int variant, boolean fresh) {
        return register(level, origin, rotation, variant, fresh, OutpostProfile.LEGACY);
    }

    Site register(ServerLevel level, BlockPos origin, Rotation rotation, int variant, boolean fresh, OutpostProfile profile) {
        return all.computeIfAbsent(origin, pos -> {
            setDirty();
            Site site = new Site(pos, rotation, new Roster(Map.of(), List.of(), List.of(), 0, false), false,
                    0, 0, variant, Map.of(), fresh, 0, false, Map.of(), 0, 0, new Conversion("", List.of()), profile);
            if (fresh && variant > 0) site.layoutVersion = OutpostUpgrade.VERSION;
            index(site);
            if (level.hasChunkAt(site.center)) centers.add(site);
            return site;
        });
    }
}
