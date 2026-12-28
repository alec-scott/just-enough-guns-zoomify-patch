package ttv.migami.jeg.outpost;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import ttv.migami.jeg.outpost.OutpostRepairData.Job;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostRepair {
    static final int GRACE = 600;
    private static final int MAX_DAMAGE = 16384;
    private static final Map<ServerLevel, OutpostRepair> ACTIVE = new ConcurrentHashMap<>();
    private record PlanKey(int variant, int version, CoastalBatteryLayout battery) {}
    private final Map<PlanKey, OutpostRepairPlan> plans = new HashMap<>();
    private final Long2ObjectOpenHashMap<List<Site>> chunks = new Long2ObjectOpenHashMap<>();
    private final Set<Site> indexed = new HashSet<>();
    private final Map<UUID, BlockPos> visiting = new HashMap<>();
    private final OutpostRepairData data;
    private final OutpostBuilder builders = new OutpostBuilder();
    private boolean placing;

    private OutpostRepair(ServerLevel level) {
        data = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE);
    }

    static OutpostRepair get(ServerLevel level) {
        return ACTIVE.get(level);
    }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) ->
                dispatcher.register(Commands.literal("jeg").then(Commands.literal("outpost")
                        .requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER))
                        .then(Commands.literal("rebuild").executes(ctx -> rebuild(ctx.getSource()))))));
        ServerLevelEvents.LOAD.register((server, level) -> {
            if (level.dimension() == Level.OVERWORLD) ACTIVE.put(level, new OutpostRepair(level));
        });
        ServerLevelEvents.UNLOAD.register((server, level) -> {
            var repair = ACTIVE.remove(level);
            if (repair != null) repair.builders.clear();
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            var repair = ACTIVE.get(server.overworld());
            if (repair != null && success) {
                if (!Outposts.enabled(server.overworld())) {
                    for (var job : repair.data.jobs.values()) {
                        if (job.waveRemaining == 0) continue;
                        job.waveRemaining = 0;
                        repair.data.setDirty();
                    }
                }
                repair.builders.clear();
                repair.plans.clear();
                repair.indexed.clear();
                repair.chunks.clear();
            }
        });
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            var repair = ACTIVE.get(level);
            if (repair != null) repair.tick(level);
        });
    }

    private void tick(ServerLevel level) {
        var loaded = OutpostSites.get(level).loaded;
        long now = level.getGameTime();
        builders.tick(level, loaded);
        if (now % 10 != 0 && indexed.equals(loaded)) {
            if (OutpostBuilder.pulse(now) && !data.jobs.isEmpty()) {
                for (var site : indexed) {
                    var job = data.jobs.get(site.origin);
                    if (site.variant != 0 && job != null && !job.lost && now >= job.resume
                            && now >= site.alertUntil && now >= site.attackedUntil) service(level, site, now, false);
                }
            }
            return;
        }
        if (!Outposts.enabled(level)) {
            indexed.clear();
            chunks.clear();
            return;
        }
        if (!indexed.equals(loaded)) {
            indexed.clear();
            chunks.clear();
            for (var site : loaded) {
                indexed.add(site);
                if (site.variant == 0) continue;
                site.profile.batteryBounds().ifPresent(bounds -> index(site, bounds));
                var area = site.bounds().inflate(OutpostRepairPlan.TERRAIN_MARGIN, 0, OutpostRepairPlan.TERRAIN_MARGIN);
                index(site, area);
            }
        }
        if (now % 10 != 0) return;
        if (now % 20 == 0) {
            visiting.keySet().removeIf(id -> level.getPlayerByUUID(id) == null);
            for (var player : level.players()) {
                var pos = player.blockPosition();
                var nearest = indexed.stream().filter(s -> s.variant > 0 && s.center.closerThan(pos, 88))
                        .min(java.util.Comparator.comparingDouble(s -> s.center.distSqr(pos))).orElse(null);
                if (nearest == null) visiting.remove(player.getUUID());
                else if (!nearest.origin.equals(visiting.get(player.getUUID())) && plan(level, nearest).hasCore()) {
                    int count = strength(level, nearest);
                    if (count < 0) continue;
                    visiting.put(player.getUUID(), nearest.origin);
                    var job = data.jobs.get(nearest.origin);
                    player.sendOverlayMessage(Component.literal(job != null && job.lost
                            ? "Command centre destroyed. Repairs disabled." : status(nearest, count, "Stop repairs")));
                }
            }
        }
        for (var site : indexed) {
            if (site.variant != 0) service(level, site, now);
        }
    }

    private void index(Site site, AABB area) {
        for (int x = (int) area.minX >> 4; x <= ((int) area.maxX - 1) >> 4; x++) {
            for (int z = (int) area.minZ >> 4; z <= ((int) area.maxZ - 1) >> 4; z++) {
                chunks.computeIfAbsent(ChunkPos.pack(x, z), key -> new ArrayList<>()).add(site);
            }
        }
    }

    public static void removed(ServerLevel level, BlockPos pos, BlockState before) {
        var repair = ACTIVE.get(level);
        if (repair == null || OutpostUpgrade.applying == level || repair.placing || !level.getServer().isSameThread()) return;
        var sites = repair.chunks.get(ChunkPos.pack(pos));
        if (sites == null) return;
        for (var site : sites) if (OutpostUpgrade.hold(level, site) == null) repair.record(level, site, pos, before);
    }

    OutpostRepairPlan plan(ServerLevel level, Site site) {
        return plans.computeIfAbsent(new PlanKey(site.variant, site.profile.version(), site.profile.batteryLayout().orElse(null)),
                key -> new OutpostRepairPlan(level, key.variant(), key.version(), key.battery()));
    }

    private void record(ServerLevel level, Site site, BlockPos pos, BlockState before) {
        var job = data.jobs.get(site.origin);
        if ((job != null && job.lost) || before.hasBlockEntity() || !plan(level, site).hasCore()
                || !plan(level, site).matches(site, pos, before)) return;
        if (job == null) job = data.jobs.computeIfAbsent(site.origin, Job::new);
        var core = command(site);
        boolean command = pos.getY() == core.getY() && Math.abs(pos.getX() - core.getX()) <= 2
                && Math.abs(pos.getZ() - core.getZ()) <= 2;
        if (command && strength(level, site) == 0) {
            lose(level, site, job);
            return;
        }
        OutpostReplacements.activity(level, site);
        if (command || job.damage.size() < MAX_DAMAGE) job.damage.putIfAbsent(pos.immutable(), before);
        job.resume = level.getGameTime() + GRACE;
        data.setDirty();
    }

    private static BlockPos command(Site site) {
        return site.origin.offset(OutpostRepairPlan.command(site.variant).rotate(site.rotation));
    }

    static int strength(ServerLevel level, Site site) {
        var center = command(site);
        if (!level.hasChunksAt(center.offset(-2, 0, -2), center.offset(2, 0, 2))) return -1;
        int count = 0;
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                if (level.getBlockState(center.offset(new BlockPos(x, 0, z).rotate(site.rotation))).is(OutpostRepairPlan.expected(site.variant, x, z))) count++;
            }
        }
        return count;
    }

    static boolean operational(ServerLevel level, Site site) {
        if (site.variant == 0) return true;
        var repair = get(level);
        if (repair == null || repair.defeated(site) || !Outposts.enabled(level)) return false;
        var sites = OutpostSites.get(level);
        return !sites.all.containsKey(site.origin) || sites.loaded.contains(site) && strength(level, site) > 0;
    }

    boolean defeated(Site site) {
        var job = data.jobs.get(site.origin);
        return job != null && job.lost;
    }

    private void lose(ServerLevel level, Site site, Job job) {
        builders.stop(site);
        job.lost = true;
        site.vacancies.clear();
        OutpostFinalStand.begin(level, site, job);
        site.lostAssets.clear();
        OutpostSites.get(level).setDirty();
        job.damage.clear();
        data.setDirty();
        announce(level, site, "Command centre destroyed. Repairs permanently disabled.");
    }

    private static void announce(ServerLevel level, Site site, String text) {
        for (var player : level.players()) {
            if (site.center.closerThan(player.blockPosition(), 88)) player.sendOverlayMessage(Component.literal(text));
        }
    }

    private static String status(Site site, int count, String state) {
        return state + " | Destroy tower command floor 5×5 at " + command(site).toShortString()
                + " (" + count + "/25)";
    }

    void service(ServerLevel level, Site site, long now) {
        service(level, site, now, true);
    }

    private void service(ServerLevel level, Site site, long now, boolean replacements) {
        if (site.variant == 0 || !Outposts.enabled(level) || OutpostUpgrade.hold(level, site) != null) return;
        var job = data.jobs.get(site.origin);
        if (job != null && job.lost) {
            if (replacements && job.waveRemaining > 0 && OutpostFinalStand.service(level, site, job, now))
                data.setDirty();
            return;
        }
        if (site.decorPending || !plan(level, site).hasCore()) return;
        int count = strength(level, site);
        if (count < 0) return;
        if (count == 0) {
            lose(level, site, data.jobs.computeIfAbsent(site.origin, Job::new));
            return;
        }
        if (replacements) OutpostReplacements.service(level, site, now);
        long resume = Math.max(site.alertUntil, site.attackedUntil);
        if (job != null) {
            resume = Math.max(resume, job.resume);
            if (now >= resume) repair(level, site, job);
        }
        if (job != null && !job.damage.isEmpty() && now % 200 == 0) {
            String state = now < resume ? "Repairs in " + ((resume - now + 19) / 20) + "s" : "Repairing " + job.damage.size();
            announce(level, site, status(site, count, state));
        }
    }

    private static int rebuild(CommandSourceStack source) {
        var level = source.getLevel();
        var repair = get(level);
        if (repair == null || !Outposts.enabled(level)) {
            source.sendFailure(Component.literal("Enable the jeg:outposts data pack in the Overworld first."));
            return 0;
        }
        var origin = BlockPos.containing(source.getPosition());
        var result = new RebuildResult();
        for (var site : OutpostSites.get(level).all.values()) {
            if (site.variant != 0 && site.near(origin)) repair.rebuild(level, site, result);
        }
        if (result.nearby == 0) {
            source.sendFailure(Component.literal("No supported registered outpost nearby."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Rebuilt " + result.changed + "/" + result.nearby
                + " nearby outposts, restored " + result.placed + " blocks, reactivated " + result.reactivated
                + " command centres. Skipped " + result.skipped + " sites (unloaded, pending or blocked), "
                + result.unloaded + " unloaded blocks and " + result.blocked + " protected or obstructed blocks."), false);
        return result.changed;
    }

    private static final class RebuildResult {
        int nearby, changed, placed, reactivated, skipped, unloaded, blocked;

        void count(Placement outcome) {
            switch (outcome) {
                case PLACED -> placed++;
                case UNLOADED -> unloaded++;
                case PROTECTED, WAIT -> blocked++;
                case PRESENT -> {}
            }
        }
    }

    private void rebuild(ServerLevel level, Site site, RebuildResult result) {
        result.nearby++;
        if (OutpostUpgrade.hold(level, site) != null) {
            result.skipped++;
            return;
        }
        var plan = plan(level, site);
        if (!plan.hasCore() || site.decorPending || strength(level, site) < 0) {
            result.skipped++;
            return;
        }
        var blocks = plan.blueprint(site);
        var job = data.jobs.get(site.origin);
        // Prefer captured world states, including terrain outside the template. Defeat erases this history.
        if (job != null) job.damage.forEach((pos, state) -> {
            if (plan.matches(site, pos, state)) blocks.put(pos, state);
        });
        int before = result.placed;
        var center = command(site);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                var pos = center.offset(new BlockPos(x, 0, z).rotate(site.rotation));
                result.count(restore(level, job, pos, blocks.remove(pos)));
            }
        }
        // Never clear a permanent loss if a player build prevents the floor from coming back.
        if (strength(level, site) <= 0) {
            result.skipped++;
            return;
        }
        boolean revived = job != null && job.lost;
        if (revived) {
            OutpostFinalStand.reset(level, site);
            job.lost = false;
            data.setDirty();
            result.reactivated++;
        }
        var retry = new ArrayList<BlockPos>();
        blocks.forEach((pos, state) -> {
            var outcome = restore(level, job, pos, state);
            if (outcome == Placement.WAIT) retry.add(pos);
            else result.count(outcome);
        });
        // Hanging lanterns and ladders may depend on a later block in the template.
        for (var pos : retry) result.count(restore(level, job, pos, blocks.get(pos)));
        if (job != null && job.damage.isEmpty()) {
            data.jobs.remove(site.origin);
            data.setDirty();
        }
        if (revived || before != result.placed) result.changed++;
    }

    private Placement restore(ServerLevel level, Job job, BlockPos pos, BlockState state) {
        var outcome = place(level, pos, state);
        if (job != null && !outcome.retry() && job.damage.remove(pos) != null) data.setDirty();
        return outcome;
    }

    private enum Placement {
        PLACED, PRESENT, PROTECTED, WAIT, UNLOADED;

        boolean retry() { return this == WAIT || this == UNLOADED; }
    }

    private Placement place(ServerLevel level, BlockPos pos, BlockState state) {
        if (!level.hasChunksAt(pos.offset(-1, 0, -1), pos.offset(1, 0, 1))) return Placement.UNLOADED;
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos) || state.hasBlockEntity())
            return Placement.PROTECTED;
        var current = level.getBlockState(pos);
        if (current.is(state.getBlock())) return Placement.PRESENT;
        if (!current.isAir() && !current.is(BlockTags.FIRE)) return Placement.PROTECTED;
        // Block chunks load before their entities; until then the occupancy query below sees nothing.
        if (!entitiesLoaded(level, pos)) return Placement.UNLOADED;
        if (!state.canSurvive(level, pos)
                || (state.getBlock() instanceof net.minecraft.world.level.block.FallingBlock && level.isEmptyBlock(pos.below()))
                || !level.getEntities((net.minecraft.world.entity.Entity) null, new AABB(pos).expandTowards(0, .5, 0),
                e -> e.isAlive() && (e.isPickable() || e.isVehicle())).isEmpty()) return Placement.WAIT;
        placing = true;
        try {
            return level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)
                    ? Placement.PLACED : Placement.WAIT;
        } finally {
            placing = false;
        }
    }

    // Entity lookups reach two blocks past the box, so an occupant may live in a neighbouring chunk.
    static boolean entitiesLoaded(ServerLevel level, BlockPos pos) {
        for (int x = (pos.getX() - 2) >> 4; x <= (pos.getX() + 2) >> 4; x++) {
            for (int z = (pos.getZ() - 2) >> 4; z <= (pos.getZ() + 2) >> 4; z++) {
                if (!level.areEntitiesLoaded(ChunkPos.pack(x, z))) return false;
            }
        }
        return true;
    }

    private void repair(ServerLevel level, Site site, Job job) {
        OutpostBuilder.prioritize(job);
        int checks = Math.min(8, job.damage.size());
        while (checks-- > 0) {
            var entry = job.damage.pollFirstEntry();
            var pos = entry.getKey();
            var state = entry.getValue();
            var outcome = plan(level, site).matches(site, pos, state) ? place(level, pos, state) : Placement.PROTECTED;
            if (outcome.retry()) {
                job.damage.put(pos, state);
                continue;
            }
            data.setDirty();
            if (outcome != Placement.PLACED) continue;
            builders.placed(level, site, pos);
            level.playSound(null, pos, state.getSoundType().getPlaceSound(), SoundSource.BLOCKS, .65F, .9F);
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), pos.getX() + .5,
                    pos.getY() + 1, pos.getZ() + .5, 8, .3, .15, .3, .03);
            break;
        }
        if (job.damage.isEmpty()) {
            data.jobs.remove(site.origin);
            data.setDirty();
        }
    }
}
