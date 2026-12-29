package ttv.migami.jeg.outpost;

import java.util.*;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.loader.api.FabricLoader;
import ttv.migami.jeg.Reference;
import java.util.concurrent.CompletableFuture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pools.*;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostUpgrade {
    static final int VERSION = 1;
    private static final Map<ServerLevel, OutpostUpgrade> ACTIVE = new HashMap<>();
    private final Map<BlockPos, Candidate> candidates = new LinkedHashMap<>();
    private final Set<BlockPos> queued = new LinkedHashSet<>();
    static ServerLevel applying;
    private boolean paused;
    private long resumeVisitsAt;

    private static final AttachmentType<List<String>> CONVERSIONS =
            AttachmentRegistry.createPersistent(Reference.id("outpost_conversions"), Codec.STRING.listOf());
    static final String SERIALIZER_ERROR = serializerError();

    private static String serializerError() {
        if (!FabricLoader.getInstance().isModLoaded("c2me-rewrites-chunk-serializer")) return null;
        try {
            var module = Class.forName("com.ishland.c2me.rewrites.chunk_serializer.ModuleEntryPoint");
            if (!module.getField("enabled").getBoolean(null)) return null;
        } catch (ReflectiveOperationException | LinkageError | SecurityException e) {
            return "Error: cannot verify C2ME ioSystem.gcFreeChunkSerializer, upgrades disabled";
        }
        return "Error: C2ME ioSystem.gcFreeChunkSerializer cannot guarantee outpost marker persistence, upgrades disabled";
    }

    static String hold(ServerLevel level, Site site) {
        var hold = proofHold(level, site);
        return hold == null ? null : hold.detail();
    }

    private static final Result UNLOADED_PROOF = new Result(Code.UNLOADED, "Deferred: converted chunks unloaded");

    static Result proofHold(ServerLevel level, Site site) {
        if (site.conversion.isEmpty() && site.convertedChunks.isEmpty()) {
            if (site.journalPresent == null)
                site.journalPresent = !java.nio.file.Files.notExists(OutpostUpgradePlan.path(level, site));
            if (!site.journalPresent) return null;
            if (SERIALIZER_ERROR != null) return new Result(Code.ERROR, SERIALIZER_ERROR);
            return new Result(Code.ERROR, "Error: conversion journal without completion proof, review offline");
        }
        if (SERIALIZER_ERROR != null) return new Result(Code.ERROR, SERIALIZER_ERROR);
        if (site.convertedChunks.isEmpty() || !site.conversion.startsWith(VERSION + ":" + site.origin.asLong() + ":"))
            return new Result(Code.ERROR, "Error: incomplete conversion registration, review offline");
        boolean pending = false;
        for (long key : site.convertedChunks) {
            var cp = ChunkPos.unpack(key);
            var chunk = level.getChunkSource().getChunkNow(cp.x(), cp.z());
            if (chunk == null) pending = true;
            else if (!chunk.getAttachedOrElse(CONVERSIONS, List.of()).contains(site.conversion))
                return new Result(Code.ERROR, "Error: conversion conflict in " + cp + ", review offline");
        }
        return pending ? UNLOADED_PROOF : null;
    }

    static void certify(ServerLevel level, Site site, CompoundTag journal) {
        var chunks = new LinkedHashSet<Long>();
        for (var change : journal.getListOrEmpty("changes")) {
            var pos = BlockPos.of(((CompoundTag) change).getLong("pos").orElseThrow());
            chunks.add(ChunkPos.pack(pos));
        }
        String id = VERSION + ":" + site.origin.asLong() + ":" + journal.getString("beforeHash").orElseThrow()
                + ":" + journal.getString("afterHash").orElseThrow();
        for (long key : chunks) {
            var cp = ChunkPos.unpack(key);
            var chunk = Objects.requireNonNull(level.getChunkSource().getChunkNow(cp.x(), cp.z()));
            var ids = new LinkedHashSet<>(chunk.getAttachedOrElse(CONVERSIONS, List.of()));
            if (ids.add(id)) chunk.setAttached(CONVERSIONS, List.copyOf(ids));
        }
        site.conversion = id;
        site.convertedChunks = List.copyOf(chunks);
    }

    public enum Code { UPGRADED, READY, CURRENT, INTENTIONAL, ABSENT, UNLOADED, PROTECTED, DEFERRED, ERROR }
    public record Result(Code code, String detail) {}

    public static void pauseVisits(ServerLevel level, boolean pause) {
        var state = state(level);
        state.paused = pause;
        if (!pause) state.resumeVisitsAt = level.getGameTime() + 2;
    }

    record Candidate(Site site, StructureStart start, PoolElementStructurePiece tower) {}

    public static void register() {
        if (SERIALIZER_ERROR != null) com.mojang.logging.LogUtils.getLogger().error(SERIALIZER_ERROR);
        OutpostWorldScan.register();
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            if (!chunk.getAllStarts().isEmpty() && Outposts.enabled(level)) discover(level, chunk);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            var state = ACTIVE.get(level);
            if (state != null) state.candidates.values().removeIf(c -> c.start.getChunkPos().equals(chunk.getPos()));
        });
        ServerLevelEvents.UNLOAD.register((server, level) -> ACTIVE.remove(level));
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (level.dimension() != Level.OVERWORLD || level.getGameTime() % 20 != 0 || !Outposts.enabled(level)) return;
            state(level).tick(level);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) ->
                dispatcher.register(Commands.literal("jeg").then(Commands.literal("outpost")
                        .requires(s -> s.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER))
                        .then(Commands.literal("upgrade").executes(c -> command(c.getSource(), true, false))
                                .then(OutpostWorldScan.commands())
                                .then(Commands.literal("force")
                                        .requires(s -> s.permissions().hasPermission(Permissions.COMMANDS_ADMIN))
                                        .executes(c -> command(c.getSource(), true, true))
                                        .then(Commands.literal("preview").executes(c -> command(c.getSource(), false, true))))
                                .then(Commands.literal("preview").executes(c -> command(c.getSource(), false, false)))
                                .then(Commands.literal("status").executes(c -> command(c.getSource(), false, false)))))));
    }

    private static OutpostUpgrade state(ServerLevel level) {
        return ACTIVE.computeIfAbsent(level, l -> new OutpostUpgrade());
    }

    static Candidate discover(ServerLevel level, LevelChunk chunk) {
        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (var start : chunk.getAllStarts().values()) {
            if (OutpostGeneration.isIntentionalVanilla(start) || !start.isValid() || registry.getResourceKey(start.getStructure())
                    .filter(BuiltinStructures.PILLAGER_OUTPOST::equals).isEmpty()) continue;
            for (var existing : state(level).candidates.values()) if (existing.start == start) return existing;
            for (var piece : start.getPieces()) {
                if (!(piece instanceof PoolElementStructurePiece pool)) continue;
                var element = pool.getElement();
                if (element instanceof ListPoolElement list) element = list.getElements().getFirst();
                if (!(element instanceof SinglePoolElement single)
                        || !"minecraft:pillager_outpost/watchtower".equals(String.valueOf(single.getTemplateLocation()))) continue;
                var rotation = pool.getRotation();
                var center = pool.getPosition().offset(new BlockPos(7, 0, 7).rotate(rotation));
                var origin = center.subtract(new BlockPos(24, 0, 24).rotate(rotation));
                int variant = OutpostGeneration.variant(level, center);
                var site = new Site(origin, rotation, Map.of(), false, 0, 0, variant, Map.of());
                var candidate = new Candidate(site, start, pool);
                state(level).candidates.put(origin, candidate);
                return candidate;
            }
        }
        return null;
    }

    /** Server thread, loaded start chunk only. No ticket acquisition or generation. */
    public static boolean queue(ServerLevel level, ChunkPos startChunk) {
        if (!Outposts.enabled(level)) return false;
        var chunk = level.getChunkSource().getChunkNow(startChunk.x(), startChunk.z());
        if (chunk == null) return false;
        var candidate = discover(level, chunk);
        if (candidate != null) return state(level).enqueue(
                OutpostSites.get(level).all.getOrDefault(candidate.site.origin, candidate.site));
        for (var site : OutpostSites.get(level).centers) {
            if (ChunkPos.containing(site.center).equals(startChunk)) return state(level).enqueue(site);
        }
        return false;
    }

    public static Result evaluate(ServerLevel level, ChunkPos chunkPos, boolean apply) {
        if (!Outposts.enabled(level)) return new Result(Code.DEFERRED, "pack disabled");
        var chunk = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
        if (chunk == null) return new Result(Code.UNLOADED, "start chunk unloaded");
        for (var start : chunk.getAllStarts().values()) {
            if (OutpostGeneration.isIntentionalVanilla(start)) return new Result(Code.INTENTIONAL, "marked at generation");
        }
        String result = upgrade(level, chunkPos, apply);
        Code code = result.startsWith("Upgraded") ? Code.UPGRADED
                : result.startsWith("Ready") ? Code.READY
                : result.startsWith("Already") ? Code.CURRENT
                : result.contains("no eligible") ? Code.ABSENT
                : result.contains("unloaded") || result.contains("unresolved") ? Code.UNLOADED
                : result.contains("occupied") || result.contains("player in") || result.contains("under attack") ? Code.DEFERRED
                : result.contains("backup") || result.startsWith("Error") ? Code.ERROR : Code.PROTECTED;
        return new Result(code, result);
    }

    public static String upgrade(ServerLevel level, ChunkPos chunkPos, boolean apply) {
        if (!Outposts.enabled(level)) return "Deferred: pack disabled";
        var chunk = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
        if (chunk == null) return "Deferred: start chunk unloaded";
        var c = discover(level, chunk);
        if (c != null && !OutpostSites.get(level).all.containsKey(c.site.origin)) return inspect(level, c, apply);
        for (var site : OutpostSites.get(level).centers) {
            if (c != null ? site.origin.equals(c.site.origin) : ChunkPos.containing(site.center).equals(chunkPos))
                return inspect(level, new Candidate(site, null, null), apply);
        }
        if (c != null) return "Deferred: unloaded site center";
        return "Deferred: no eligible loaded site";
    }

    private boolean enqueue(Site site) {
        return queued.size() < 128 && queued.add(site.origin);
    }

    private Map<BlockPos, Candidate> loaded(ServerLevel level) {
        var result = new LinkedHashMap<>(candidates);
        for (var site : OutpostSites.get(level).centers) result.put(site.origin, new Candidate(site, null, null));
        return result;
    }

    private record Read(long expires, CompletableFuture<CompoundTag> starts) {}
    private final Map<ChunkPos, Read> reads = new LinkedHashMap<>();

    static StructureStart referenced(ServerLevel level, ChunkPos cp, Structure structure) {
        var source = level.getChunkSource();
        var available = source.getChunkFuture(cp.x(), cp.z(), ChunkStatus.STRUCTURE_STARTS, false).getNow(null);
        if (available != null && available.isSuccess()) return available.orElse(null).getStartForStructure(structure);
        var tag = savedStart(level, cp, structure);
        if (tag == null || tag.isEmpty()) return null;
        var start = StructureStart.loadStaticStart(StructurePieceSerializationContext.fromLevel(level), tag.copy(), level.getSeed());
        return start != null && start.isValid() && start.getStructure() == structure && cp.equals(start.getChunkPos()) ? start : null;
    }

    // Read the saved fields before any piece constructor can default missing values.
    // Share the same bounded, nonblocking scan even for a start already in memory.
    static CompoundTag savedStart(ServerLevel level, ChunkPos cp, Structure structure) {
        var source = level.getChunkSource();
        // References can extend past the player's full chunks. Read only the saved starts, without a generation ticket.
        var reads = state(level).reads;
        long now = level.getGameTime();
        reads.values().removeIf(read -> read.expires <= now && read.starts.isDone());
        var read = reads.get(cp);
        if (read == null) {
            if (reads.size() >= 64 || !OutpostWorldScan.regionExists(level, cp)) return null;
            var fields = new CollectFields(new FieldSelector("structures", CompoundTag.TYPE, "starts"));
            var future = source.chunkScanner().scanChunk(cp, fields).thenApply(ignored ->
                    fields.getResult() instanceof CompoundTag root
                            ? root.getCompoundOrEmpty("structures").getCompoundOrEmpty("starts") : new CompoundTag());
            reads.put(cp, new Read(now + 1200, future));
            return null;
        }
        if (read.starts.isCompletedExceptionally()) return null;
        var starts = read.starts.getNow(null);
        if (starts == null) return null;
        var id = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getKey(structure);
        return starts.getCompoundOrEmpty(String.valueOf(id));
    }

    private final Map<BlockPos, String> lastResult = new HashMap<>();
    private final Map<BlockPos, Long> retry = new HashMap<>();

    // Cached chunks can outlive their loading tickets. Require independent FULL tickets
    // across the footprint after the distance manager has processed sweep removals.
    private static boolean visitLoaded(ServerLevel level, Candidate candidate) {
        var source = level.getChunkSource();
        var area = candidate.site.bounds();
        if (candidate.start != null) {
            var cp = candidate.start.getChunkPos();
            if (!source.hasChunk(cp.x(), cp.z())) return false;
        }
        for (int x = ((int) area.minX - 1) >> 4; x <= (int) area.maxX >> 4; x++)
            for (int z = ((int) area.minZ - 1) >> 4; z <= (int) area.maxZ >> 4; z++)
                if (!source.hasChunk(x, z)) return false;
        return true;
    }

    private void tick(ServerLevel level) {
        if (paused || level.getGameTime() < resumeVisitsAt) return;
        var loaded = loaded(level);
        retry.keySet().retainAll(loaded.keySet());
        lastResult.keySet().retainAll(loaded.keySet());
        long now = level.getGameTime();
        for (var c : loaded.values()) {
            if (retry.getOrDefault(c.site.origin, 0L) <= now && level.players().stream()
                    .anyMatch(p -> p.blockPosition().closerThan(c.site.center, 112))) {
                if (c.site.layoutVersion < VERSION || hold(level, c.site) != null) enqueue(c.site);
            }
        }
        var it = queued.iterator();
        if (!it.hasNext()) return;
        var origin = it.next();
        it.remove();
        var candidate = loaded.get(origin);
        if (candidate == null || !visitLoaded(level, candidate)) return;
        var result = inspect(level, candidate, true);
        boolean changed = !result.equals(lastResult.put(origin, result));
        retry.put(origin, now + (result.contains("unresolved") && changed ? 40 : changed || result.contains("unloaded") || result.contains("occupied")
                || result.contains("player in") ? 600 : 6000));
        if (changed) com.mojang.logging.LogUtils.getLogger().info("Outpost {} {}", origin, result);
    }

    private static int command(CommandSourceStack source, boolean apply, boolean force) {
        var level = source.getLevel();
        if (!Outposts.enabled(level)) {
            source.sendFailure(Component.literal("Enable jeg:outposts in the Overworld."));
            return 0;
        }
        var pos = BlockPos.containing(source.getPosition());
        var nearest = state(level).loaded(level).values().stream().filter(c -> c.site.center.closerThan(pos, 112))
                .min(Comparator.comparingDouble(c -> c.site.center.distSqr(pos))).orElse(null);
        if (nearest == null) {
            source.sendFailure(Component.literal("No loaded outpost nearby."));
            return 0;
        }
        if (!apply) {
            state(level).queued.remove(nearest.site.origin);
            state(level).retry.put(nearest.site.origin, level.getGameTime() + 1200);
        }
        String result = force ? inspectForced(level, nearest, apply) : inspect(level, nearest, apply);
        source.sendSuccess(() -> Component.literal(nearest.site.center.toShortString() + " | " + result), false);
        return result.startsWith("Deferred") || result.startsWith("Error") ? 0 : 1;
    }

    static String inspect(ServerLevel level, Candidate candidate, boolean apply) {
        if (!Outposts.enabled(level)) return "Deferred: pack disabled";
        return inspect(level, candidate, apply, level::areEntitiesLoaded);
    }

    static String inspect(ServerLevel level, Candidate candidate, boolean apply, java.util.function.LongPredicate loaded) {
        return inspect(level, candidate, apply, loaded, false);
    }

    static String inspectForced(ServerLevel level, Candidate candidate, boolean apply) {
        if (!Outposts.enabled(level)) return "Deferred: pack disabled";
        return inspect(level, candidate, apply, level::areEntitiesLoaded, true);
    }

    private static String inspect(ServerLevel level, Candidate candidate, boolean apply,
                                  java.util.function.LongPredicate loaded, boolean force) {
        var registered = OutpostSites.get(level).all.get(candidate.site.origin);
        if (registered != null) candidate = new Candidate(registered, null, null);
        if (candidate.site.layoutVersion >= VERSION) {
            var reason = hold(level, candidate.site);
            return reason == null ? "Already current" : reason;
        }
        if (SERIALIZER_ERROR != null) return SERIALIZER_ERROR;
        try {
            return new OutpostUpgradePlan(level, candidate, force).run(apply, loaded);
        } catch (Exception e) {
            if (!(e instanceof IllegalArgumentException)) com.mojang.logging.LogUtils.getLogger().error("Upgrade failed", e);
            return (e instanceof IllegalArgumentException ? "Deferred: " : "Error: ") + e.getMessage();
        }
    }
}
