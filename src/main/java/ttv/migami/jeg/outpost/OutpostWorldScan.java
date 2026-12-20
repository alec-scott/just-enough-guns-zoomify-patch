package ttv.migami.jeg.outpost;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.serialization.Codec;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.outpost.OutpostUpgrade.Code;
import ttv.migami.jeg.outpost.OutpostUpgrade.Result;

final class OutpostWorldScan extends SavedData {
    private static final TicketType LOAD = new TicketType(400, TicketType.FLAG_LOADING);
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private static final int RADIUS = 4, BATCH = 32;
    private static final Codec<OutpostWorldScan> CODEC = CompoundTag.CODEC.xmap(OutpostWorldScan::new, OutpostWorldScan::save);
    private static final SavedDataType<OutpostWorldScan> TYPE = new SavedDataType<>(
            Reference.id("outpost_scan_v1"), () -> new OutpostWorldScan(new CompoundTag()), CODEC, null);
    private static final Map<ServerLevel, OutpostWorldScan> ACTIVE = new HashMap<>();

    private enum Phase { IDLE, LIST, SCAN, SITES, DONE }
    private Phase phase;
    private boolean apply, running;
    private String problem;
    private final Set<Long> seen = new LinkedHashSet<>();
    private final Set<Long> centers = new HashSet<>();
    private final List<Long> regions = new ArrayList<>();
    private final List<Long> sites = new ArrayList<>();
    private final Map<Long, Result> results = new LinkedHashMap<>();
    private final EnumMap<Code, Integer> counts = new EnumMap<>(Code.class);
    private int region, offset, index;
    private CompletableFuture<List<Long>> listing;
    private final List<CompletableFuture<Boolean>> batch = new ArrayList<>();
    private int checked, waited;
    private boolean unsafe;
    private ChunkPos ticket;

    private OutpostWorldScan(CompoundTag tag) {
        phase = Phase.valueOf(tag.getStringOr("phase", "IDLE"));
        apply = tag.getBooleanOr("apply", false);
        problem = tag.getStringOr("problem", "");
        region = tag.getIntOr("region", 0);
        offset = tag.getIntOr("offset", 0);
        index = tag.getIntOr("index", 0);
        tag.getLongArray("seen").ifPresent(a -> Arrays.stream(a).forEach(seen::add));
        tag.getLongArray("centers").ifPresent(a -> Arrays.stream(a).forEach(centers::add));
        tag.getLongArray("regions").ifPresent(a -> Arrays.stream(a).forEach(regions::add));
        tag.getLongArray("sites").ifPresent(a -> Arrays.stream(a).forEach(sites::add));
        var rows = tag.getCompoundOrEmpty("results");
        for (String key : rows.keySet()) {
            var row = rows.getCompoundOrEmpty(key);
            record(Long.parseLong(key), new Result(Code.valueOf(row.getStringOr("code", "ERROR")),
                    row.getStringOr("detail", "")));
        }
    }

    private CompoundTag save() {
        var tag = new CompoundTag();
        tag.putString("phase", phase.name());
        tag.putBoolean("apply", apply);
        tag.putString("problem", problem);
        tag.putInt("region", region);
        tag.putInt("offset", offset);
        tag.putInt("index", index);
        tag.putLongArray("seen", seen.stream().mapToLong(Long::longValue).toArray());
        tag.putLongArray("centers", centers.stream().mapToLong(Long::longValue).toArray());
        tag.putLongArray("regions", regions.stream().mapToLong(Long::longValue).toArray());
        tag.putLongArray("sites", sites.stream().mapToLong(Long::longValue).toArray());
        var rows = new CompoundTag();
        results.forEach((pos, result) -> {
            var row = new CompoundTag();
            row.putString("code", result.code().name());
            row.putString("detail", result.detail());
            rows.put(Long.toString(pos), row);
        });
        tag.put("results", rows);
        return tag;
    }

    static void register() {
        Registry.register(BuiltInRegistries.TICKET_TYPE, Reference.id("outpost_scan"), LOAD);
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            if (level.dimension() != Level.OVERWORLD || chunk.getAllStarts().isEmpty()) return;
            var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
            var start = chunk.getStartForStructure(registry.getValue(BuiltinStructures.PILLAGER_OUTPOST));
            if (start != null && start.isValid()) {
                var scan = get(level);
                if (scan.seen.add(chunk.getPos().pack())) scan.setDirty();
            }
        });
        ServerLevelEvents.UNLOAD.register((server, level) -> {
            var scan = ACTIVE.remove(level);
            if (scan != null && scan.running) scan.pause(level);
        });
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            var scan = ACTIVE.get(level);
            if (scan == null || !scan.running) return;
            try {
                if (!Outposts.enabled(level)) scan.pause(level);
                else scan.tick(level);
            } catch (RuntimeException e) {
                scan.problem = e.toString();
                scan.pause(level);
                com.mojang.logging.LogUtils.getLogger().error("Outpost sweep paused", e);
            }
        });
    }

    static OutpostWorldScan get(ServerLevel level) {
        return ACTIVE.computeIfAbsent(level, l -> l.getDataStorage().computeIfAbsent(TYPE));
    }

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("all").executes(c -> command(c.getSource(), "status", 1));
        for (String action : List.of("preview", "apply", "pause", "resume", "cancel", "status")) {
            var node = Commands.literal(action).executes(c -> command(c.getSource(), action, 1));
            if (action.equals("status")) node.then(Commands.argument("page", IntegerArgumentType.integer(1))
                    .executes(c -> command(c.getSource(), action, IntegerArgumentType.getInteger(c, "page"))));
            root.then(node);
        }
        return root;
    }

    private static int command(CommandSourceStack source, String action, int page) {
        var level = source.getLevel();
        if (!Outposts.enabled(level)) {
            source.sendFailure(Component.literal("Enable jeg:outposts in the Overworld."));
            return 0;
        }
        var scan = get(level);
        if (!scan.control(level, action)) {
            source.sendFailure(Component.literal("Cannot " + action + " now. Wait for reads or cancel the previous sweep."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(scan.status(page)), false);
        return 1;
    }

    private boolean control(ServerLevel level, String action) {
        boolean pending = phase != Phase.IDLE && phase != Phase.DONE;
        switch (action) {
            case "status" -> { return true; }
            case "cancel", "pause" -> {
                if (!pending) return false;
                pause(level);
                if (action.equals("cancel")) phase = Phase.IDLE;
                return true;
            }
            default -> {
                if (running || pending != action.equals("resume") || !finishedReads()) return false;
                batch.clear();
                listing = null;
                problem = "";
                if (!pending) {
                    apply = action.equals("apply");
                    region = offset = index = 0;
                    results.clear();
                    counts.clear();
                    centers.clear();
                    regions.clear();
                    sites.clear();
                    phase = Phase.LIST;
                }
                running = true;
                OutpostUpgrade.pauseVisits(level, true);
                setDirty();
                return true;
            }
        }
    }

    private boolean finishedReads() {
        return (listing == null || listing.isDone()) && batch.stream().allMatch(CompletableFuture::isDone);
    }

    private void pause(ServerLevel level) {
        release(level);
        if (running) OutpostUpgrade.pauseVisits(level, false);
        running = false;
        setDirty();
    }

    boolean hasTicket() { return ticket != null; }

    private void release(ServerLevel level) {
        if (ticket != null) level.getChunkSource().removeTicketWithRadius(LOAD, ticket, RADIUS);
        ticket = null;
        checked = waited = 0;
        unsafe = false;
    }

    String status(int page) {
        var text = new StringBuilder((apply ? "Apply " : "Preview ") + phase
                + (!running && phase != Phase.DONE && phase != Phase.IDLE ? " paused" : "")
                + " regions " + region + "/" + regions.size() + " +" + offset
                + " sites " + index + "/" + sites.size() + " known " + seen.size());
        for (Code code : Code.values()) text.append(" ").append(code).append("=").append(counts.getOrDefault(code, 0));
        if (!problem.isEmpty()) text.append(" ").append(problem);
        results.entrySet().stream().skip((page - 1L) * 5).limit(5).forEach(e ->
                text.append("\nchunk ").append(ChunkPos.unpack(e.getKey())).append(" ").append(e.getValue().code())
                        .append(" ").append(e.getValue().detail()));
        return text.toString();
    }

    private void record(long pos, Result result) {
        var old = results.put(pos, result);
        if (old != null) counts.merge(old.code(), -1, Integer::sum);
        counts.merge(result.code(), 1, Integer::sum);
    }

    private static Path directory(ServerLevel level) {
        return DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT))
                .resolve("region");
    }

    static boolean regionExists(ServerLevel level, ChunkPos cp) {
        return Files.isRegularFile(directory(level).resolve("r." + (cp.x() >> 5) + "." + (cp.z() >> 5) + ".mca"));
    }

    private static List<Long> list(Path directory) {
        if (Files.notExists(directory)) return List.of();
        try (var paths = Files.list(directory)) {
            return paths.map(p -> REGION.matcher(p.getFileName().toString())).filter(m -> m.matches())
                    .map(m -> ChunkPos.pack(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))))
                    .sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void tick(ServerLevel level) {
        if (!finishedReads()) return;
        switch (phase) {
            case LIST -> {
                if (listing == null) {
                    Path directory = directory(level);
                    listing = CompletableFuture.supplyAsync(() -> list(directory));
                    return;
                }
                regions.addAll(listing.getNow(List.of()));
                listing = null;
                phase = Phase.SCAN;
                setDirty();
            }
            case SCAN -> scan(level);
            case SITES -> process(level);
            default -> pause(level);
        }
    }

    private void scan(ServerLevel level) {
        if (region == regions.size()) {
            var unique = new LinkedHashSet<>(seen);
            for (var site : OutpostSites.get(level).all.values()) unique.add(ChunkPos.containing(site.center).pack());
            sites.addAll(unique);
            phase = Phase.SITES;
            setDirty();
            return;
        }
        var r = ChunkPos.unpack(regions.get(region));
        for (var future : batch) {
            if (future.getNow(false)) seen.add(chunk(r, offset).pack());
            offset++;
        }
        batch.clear();
        if (offset == 1024) {
            region++;
            offset = 0;
            setDirty();
            return;
        }
        if (!regionExists(level, chunk(r, offset))) throw new IllegalStateException("Missing region " + r);
        for (int i = offset; i < Math.min(1024, offset + BATCH); i++) {
            var cp = chunk(r, i);
            var fields = new CollectFields(new FieldSelector("structures", CompoundTag.TYPE, "starts"));
            batch.add(level.getChunkSource().chunkScanner().scanChunk(cp, fields).thenApply(v -> {
                if (!(fields.getResult() instanceof CompoundTag root)) return false;
                var start = root.getCompoundOrEmpty("structures").getCompoundOrEmpty("starts")
                        .getCompoundOrEmpty("minecraft:pillager_outpost");
                return !start.isEmpty() && !"INVALID".equals(start.getStringOr("id", ""));
            }));
        }
    }

    private static ChunkPos chunk(ChunkPos r, int i) {
        return new ChunkPos(r.x() * 32 + i % 32, r.z() * 32 + i / 32);
    }

    private static ChunkPos registryCenter(ServerLevel level, LevelChunk chunk, ChunkPos fallback) {
        if (chunk == null) return fallback;
        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        var start = chunk.getStartForStructure(registry.getValue(BuiltinStructures.PILLAGER_OUTPOST));
        if (start == null || !start.isValid() || OutpostGeneration.isIntentionalVanilla(start)
                || !(start.getPieces().getFirst() instanceof PoolElementStructurePiece pool)
                || !(pool.getElement() instanceof SinglePoolElement single)) return fallback;
        var origin = pool.getPosition();
        if (Reference.id("outpost/yard_airfield").equals(single.getTemplateLocation()))
            origin = origin.offset(new net.minecraft.core.BlockPos(16, 0, 32).rotate(pool.getRotation()));
        var site = OutpostSites.get(level).all.get(origin);
        return site == null ? fallback : ChunkPos.containing(site.center);
    }

    private void process(ServerLevel level) {
        if (index == sites.size()) {
            phase = Phase.DONE;
            pause(level);
            return;
        }
        var cp = ChunkPos.unpack(sites.get(index));
        if (ticket == null && checked == 0 && centers.contains(cp.pack())) {
            index++;
            setDirty();
            return;
        }
        var source = level.getChunkSource();
        int side = 2 * RADIUS + 1;
        if (ticket == null && !unsafe) {
            for (var read : batch) if (!read.getNow(false)) unsafe = true;
            batch.clear();
            if (!unsafe && checked < side * side) {
                var regionsChecked = new HashSet<Long>();
                for (int i = 0; i < BATCH && checked < side * side; i++, checked++) {
                    var pos = new ChunkPos(cp.x() + checked % side - RADIUS, cp.z() + checked / side - RADIUS);
                    if (source.getChunkNow(pos.x(), pos.z()) != null) continue;
                    if (regionsChecked.add(ChunkPos.pack(pos.x() >> 5, pos.z() >> 5)) && !regionExists(level, pos)) {
                        unsafe = true;
                        break;
                    }
                    var fields = new CollectFields(new FieldSelector(StringTag.TYPE, "Status"));
                    batch.add(source.chunkScanner().scanChunk(pos, fields).thenApply(v ->
                            fields.getResult() instanceof CompoundTag root && "minecraft:full".equals(root.getStringOr("Status", ""))));
                }
                return;
            }
            if (!unsafe) {
                ticket = cp;
                source.addTicketWithRadius(LOAD, cp, RADIUS);
                return;
            }
        }
        if (unsafe && !batch.isEmpty()) batch.clear();
        if (waited++ % 10 != 0) return;
        var chunk = source.getChunkNow(cp.x(), cp.z());
        var candidate = chunk == null ? null : OutpostUpgrade.discover(level, chunk);
        var key = candidate == null ? registryCenter(level, chunk, cp) : cp;
        long center = candidate == null ? key.pack() : ChunkPos.containing(candidate.site().center).pack();
        if (!centers.contains(center)) {
            var result = OutpostUpgrade.evaluate(level, key, apply);
            if (result.code() == Code.UNLOADED && waited < (unsafe ? 21 : 201)) return;
            if (result.code() == Code.UNLOADED && unsafe)
                result = new Result(Code.UNLOADED, "Incomplete saved area, loaded only. " + result.detail());
            record(cp.pack(), result);
            centers.add(center);
        }
        index++;
        release(level);
        setDirty();
    }
}


