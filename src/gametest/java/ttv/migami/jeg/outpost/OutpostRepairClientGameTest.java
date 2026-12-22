package ttv.migami.jeg.outpost;

import java.nio.file.Path;
import java.util.ArrayList;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import ttv.migami.jeg.mixin.OutpostRepairTemplateAccessor;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.WarheadBlockDamage;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostRepairClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        TestWorldSave save;
        try (var world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runOnServer(s -> place(s.overworld()));
            context.waitTicks(12);
            server.runOnServer(s -> check(OutpostSites.get(s.overworld()).loaded.size() == 4,
                    "registered sites " + OutpostSites.get(s.overworld()).loaded.size()));
            restart(context, server);
            server.runOnServer(s -> {
                var level = s.overworld();
                var sites = OutpostSites.get(level);
                for (var site : sites.loaded) exercise(level, site);
                var restored = reload(level);
                for (var site : sites.loaded) check(restored.jobs.get(site.origin).lost, "disk loss " + site.variant);
                System.out.println("OUTPOST REPAIR PASS four rotations, demo, warhead, occupancy, protected blocks, disk");
                regionalStarts(level, false);
            });
        }
        try (var world = save.open()) {
            world.getServer().runOnServer(s -> regionalStarts(s.overworld(), true));
        }
        try (var world = save.open()) {
            world.getServer().runOnServer(s -> {
                var level = s.overworld();
                var sites = OutpostSites.get(level);
                for (int variant : new int[]{Outposts.AIRFIELD, Outposts.CLIFF}) {
                    for (int fixture = 1; fixture <= (variant == Outposts.AIRFIELD ? 4 : 2); fixture++) {
                        var origin = new BlockPos(variant * 256, 80, fixture * 256);
                        check(sites.all.containsKey(origin), "missing registered site before discovery " + origin);
                    }
                }
                regionalStarts(level, true);
                System.out.println("OUTPOST REGISTERED SITES PASS second reopen and repair plans");
            });
        }
    }

    private static void regionalStarts(ServerLevel level, boolean reopened) {
        var structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.PILLAGER_OUTPOST).value();
        var sites = OutpostSites.get(level);
        check(sites.all.get(new BlockPos(-24, -40, -64)).profile.version() == 3, "demo version");
        for (int variant : new int[]{Outposts.AIRFIELD, Outposts.CLIFF}) {
            OutpostRepairPlan previous = null;
            for (int fixture = 1; fixture <= (variant == Outposts.AIRFIELD ? 4 : 2); fixture++) {
                boolean enclosed = fixture >= 3;
                int version = enclosed ? fixture - 1 : fixture;
                var origin = new BlockPos(variant * 256, 80, fixture * 256);
                var chunk = level.getChunkAt(origin);
                var pieces = new ArrayList<StructurePiece>();
                String root = version == 1 ? "jeg:outpost/" : "jeg:outpost/v" + version + "/";
                if (variant == Outposts.AIRFIELD) {
                    pieces.add(piece(level, root + "regional/yard_airfield", origin.offset(-16, 0, -32), Rotation.NONE));
                    String battery = enclosed ? CoastalBatteryLayout.CASEMATES.template().toString() : root + "regional/coast_battery";
                    pieces.add(piece(level, battery, origin.offset(96, 0, 0), Rotation.CLOCKWISE_90));
                } else {
                    pieces.add(piece(level, root + "cliff/yard_cliff", origin, Rotation.NONE));
                }
                if (!reopened) {
                    // Persist the start before discovery, as at the edge of generated terrain.
                    chunk.setStartForStructure(structure, new StructureStart(structure, chunk.getPos(), 0, new PiecesContainer(pieces)));
                    continue;
                }
                var site = sites.all.get(origin);
                check(site != null && site.variant == variant && site.profile.version() == version, "discovery " + origin);
                check(site.profile.battery().isPresent() == (variant == Outposts.AIRFIELD), "battery " + origin);
                if (variant == Outposts.AIRFIELD) {
                    var layout = site.profile.batteryLayout().orElseThrow();
                    check(layout.enclosed() == enclosed && layout.mounts().size() == (enclosed ? 3 : 1), "mounts " + origin);
                }
                var plan = OutpostRepair.get(level).plan(level, site);
                check(plan != previous && plan.hasCore(), "plan cache " + origin);
                previous = plan;
                var blueprint = plan.blueprint(site);
                for (var part : pieces) {
                    var pool = (PoolElementStructurePiece) part;
                    var id = ((SinglePoolElement) pool.getElement()).getTemplateLocation();
                    var template = level.getStructureManager().get(id).orElseThrow();
                    for (var info : ((OutpostRepairTemplateAccessor) template).jeg$palettes().getFirst().blocks()) {
                        var pos = pool.getPosition().offset(info.pos().rotate(pool.getRotation()));
                        var state = info.state().rotate(pool.getRotation());
                        if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()
                                || state.is(Blocks.STRUCTURE_VOID) || state.is(Blocks.JIGSAW) || state.is(Blocks.STRUCTURE_BLOCK)) continue;
                        var expected = state;
                        if (version == 3 && part == pieces.getFirst()) {
                            var local = info.pos();
                            expected = BiomeSkin.remap(site, local.getX(), local.getY(), local.getZ(), state);
                        }
                        if (blueprint.remove(pos) != expected || !plan.matches(site, pos, site.decorPending ? state : expected))
                            throw new AssertionError("wrong repair " + id + " at " + pos);
                    }
                }
                check(blueprint.isEmpty(), "extra repair cells " + origin);
            }
        }
        if (reopened) System.out.println("OUTPOST REPAIR VERSIONS PASS demo, partial starts, cliff, airfield, battery");
    }

    private static PoolElementStructurePiece piece(ServerLevel level, String id, BlockPos pos, Rotation rotation) {
        var element = StructurePoolElement.single(id).apply(StructureTemplatePool.Projection.RIGID);
        var manager = level.getStructureManager();
        return new PoolElementStructurePiece(manager, element, pos, element.getGroundLevelDelta(), rotation,
                element.getBoundingBox(manager, pos, rotation), JigsawStructure.DEFAULT_LIQUID_SETTINGS);
    }

    static void place(ServerLevel level) {
        for (int x = -6; x <= 4; x++) for (int z = -6; z <= 4; z++) level.getChunk(x, z);
        var player = level.players().getFirst();
        var core = new BlockPos(-24, -40, -64);
        for (var pos : BlockPos.betweenClosed(core, core.offset(47, 0, 47))) {
            level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        level.setBlock(core.offset(24, 0, 64), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        player.teleportTo(.5, -39, .5);
        player.setOnGround(true);
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withEntity(player), "jeg outpost demo field");
        check(OutpostSites.get(level).all.containsKey(core), "field demo");
        for (int variant = 2; variant <= 4; variant++) {
            var rotation = Rotation.values()[variant - 1];
            var center = new BlockPos(0, variant * 65 - 80, 0);
            var origin = center.subtract(new BlockPos(24, 0, 24).rotate(rotation));
            var start = variant == 4 ? origin.subtract(new BlockPos(16, 0, 32).rotate(rotation)) : origin;
            var template = level.getStructureManager().get(Reference.id("outpost/yard_" + Outposts.variantName(variant))).orElseThrow();
            check(template.placeInWorld(level, start, start, new StructurePlaceSettings().setRotation(rotation)
                    .setIgnoreEntities(true), level.getRandom(), Block.UPDATE_CLIENTS), "template " + variant);
            OutpostSites.get(level).register(level, origin, rotation, variant, false);
        }
    }

    // After a restart, block chunks are full a few ticks before their entities are loaded from disk.
    private static void restart(ClientGameTestContext context, TestServerContext server) {
        var core = new BlockPos(-24, -40, -64);
        var occupied = server.computeOnServer(s -> OutpostSites.get(s.overworld()).all.get(core).at(25, 10, 6));
        var adjacent = server.computeOnServer(s -> OutpostSites.get(s.overworld()).all.get(core).at(23, 10, 6));
        var states = server.computeOnServer(s -> new BlockState[]{
                s.overworld().getBlockState(occupied), s.overworld().getBlockState(adjacent)});
        UUID id = server.computeOnServer(s -> {
            var level = s.overworld();
            var guard = EntityType.COW.create(level, EntitySpawnReason.COMMAND);
            guard.setNoAi(true);
            guard.setNoGravity(true);
            guard.setPersistenceRequired();
            guard.snapTo(occupied.getX() + .5, occupied.getY(), occupied.getZ() + .5, 0, 0);
            check(level.addFreshEntity(guard), "occupant");
            check(level.removeBlock(occupied, false) && level.removeBlock(adjacent, false), "restart damage");
            var job = data(level).jobs.get(core);
            check(job != null && job.damage.size() == 2, "restart job " + (job == null ? null : job.damage));
            job.resume = Long.MAX_VALUE;
            level.players().getFirst().teleportTo(4000.5, 100, 4000.5);
            return guard.getUUID();
        });
        int cx = occupied.getX() >> 4, cz = occupied.getZ() >> 4;
        for (int i = 0; ; i++) {
            check(i < 90, "occupied chunk never unloaded");
            context.waitTicks(20);
            if (server.computeOnServer(s -> !s.overworld().hasChunk(cx, cz)
                    && !s.overworld().areEntitiesLoaded(ChunkPos.pack(cx, cz)))) break;
        }
        // On every tick where the blocks are back but the entities are not, try both writers.
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (!watching || level.dimension() != Level.OVERWORLD) return;
            var site = OutpostSites.get(level).all.get(core);
            if (OutpostRepair.strength(level, site) < 0 || !level.hasChunksAt(occupied.offset(-1, 0, -1), occupied.offset(1, 0, 1))
                    || OutpostRepair.entitiesLoaded(level, occupied)) return;
            windows++;
            // The original race: the occupant's own chunk still loading and the occupancy query empty.
            if (!level.areEntitiesLoaded(ChunkPos.pack(occupied)) && level.getEntities((Entity) null, new AABB(occupied)).isEmpty()) races++;
            for (int n = 0; n < 8; n++) OutpostRepair.get(level).service(level, site, level.getGameTime() + n);
            level.getServer().getCommands().performPrefixedCommand(level.getServer().createCommandSourceStack()
                    .withPosition(Vec3.atCenterOf(occupied)), "jeg outpost rebuild");
            if (!level.isEmptyBlock(occupied)) {
                filled = "tick " + windows + " occupied " + level.getBlockState(occupied) + " adjacent " + level.getBlockState(adjacent)
                        + " visible " + level.getEntities((Entity) null, new AABB(occupied)).size();
            }
        });
        server.runOnServer(s -> {
            watching = true;
            data(s.overworld()).jobs.get(core).resume = 0;
            // Return from the west so the occupied chunk is the last of the command floor's chunks to load.
            s.overworld().players().getFirst().teleportTo(occupied.getX() - 72.5, -39, occupied.getZ() + .5);
        });
        for (int i = 0; ; i++) {
            check(i < 90, "occupant never loaded");
            context.waitTicks(20);
            if (server.computeOnServer(s -> s.overworld().getEntity(id) != null)) break;
        }
        server.runOnServer(s -> {
            watching = false;
            s.overworld().players().getFirst().teleportTo(.5, -39, .5);
        });
        for (int i = 0; ; i++) {
            check(i < 90, "sites never reloaded");
            context.waitTicks(20);
            if (server.computeOnServer(s -> OutpostSites.get(s.overworld()).loaded.size() == 4)) break;
        }
        System.out.println("OUTPOST REPAIR RESTART windows=" + windows + " races=" + races + " filled=" + filled);
        check(races > 0, "no tick with the occupied chunk loaded and its entities pending, windows " + windows);
        check(filled == null, "placed before entities loaded: " + filled);
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = OutpostSites.get(level).all.get(core);
            var repair = OutpostRepair.get(level);
            var guard = level.getEntity(id);
            for (int n = 0; n < 8; n++) repair.service(level, site, level.getGameTime() + n);
            check(guard.blockPosition().equals(occupied) && level.isEmptyBlock(occupied), "filled occupant");
            check(level.getBlockState(adjacent) == states[1], "adjacent repair");
            guard.discard();
            repair.service(level, site, level.getGameTime());
            check(level.getBlockState(occupied) == states[0] && data(level).jobs.get(core) == null, "vacated repair");
            System.out.println("OUTPOST REPAIR RESTART PASS delayed entities, occupant kept, adjacent and vacated repaired");
        });
    }

    private static volatile boolean watching;
    private static volatile int windows, races;
    private static volatile String filled;

    private static OutpostRepairData data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE);
    }

    private static OutpostRepairData reload(ServerLevel level) {
        var path = Path.of("repair-test", level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .getFileName().toString());
        var data = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE);
        try (var storage = new SavedDataStorage(path, level.getServer().getFixerUpper(), level.registryAccess())) {
            storage.set(OutpostRepairData.TYPE, data);
            storage.saveAndJoin();
        }
        data.setDirty();
        try (var storage = new SavedDataStorage(path, level.getServer().getFixerUpper(), level.registryAccess())) {
            return storage.get(OutpostRepairData.TYPE);
        }
    }

    private static void exercise(ServerLevel level, Site site) {
        var repair = OutpostRepair.get(level);
        var data = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE);
        var player = level.players().getFirst();
        check(OutpostRepair.strength(level, site) == 25, "intact " + site.variant);
        var command = site.at(24, 10, 8);
        var step = site.at(21, 1, 10);
        var stairs = level.getBlockState(step);
        var blocked = site.at(22, 10, 6);
        var occupied = site.at(25, 10, 6);
        var loot = site.at(25, 16, 6);
        var terrain = site.at(24, -1, 52);
        var outside = site.at(24, -1, 72);
        var custom = site.at(24, 2, 22);
        level.setBlock(terrain, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(outside, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(custom, Blocks.SPRUCE_PLANKS.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (var pos : new BlockPos[]{command, step, blocked, occupied, loot, terrain, outside, custom}) {
            check(level.removeBlock(pos, false), "remove " + pos);
        }
        level.setBlock(blocked, Blocks.BARREL.defaultBlockState(), Block.UPDATE_CLIENTS);
        var job = data.jobs.get(site.origin);
        check(job != null && !job.lost && job.damage.size() == 5, "damage " + site.variant + " " + (job == null ? null : job.damage));
        check(OutpostRepair.strength(level, site) == 22, "partial");
        if (site.variant == 1) check(reload(level).jobs.get(site.origin).damage.equals(job.damage), "saved states");
        player.teleportTo(occupied.getX() + .5, occupied.getY(), occupied.getZ() + .5);
        long start = level.getGameTime() + OutpostRepair.GRACE;
        repair.service(level, site, start - 1);
        check(level.isEmptyBlock(command), "grace");
        site.alertUntil = start + 20;
        repair.service(level, site, start);
        check(level.isEmptyBlock(command), "alert");
        for (int pulse : new int[]{0, 3, 5, 8}) repair.service(level, site, start + 20 + pulse);
        check(level.getBlockState(command).is(Blocks.OCHRE_FROGLIGHT) && level.getBlockState(step) == stairs, "states");
        check(level.getBlockState(terrain).is(Blocks.DIRT) && level.isEmptyBlock(outside), "terrain");
        check(level.getBlockState(blocked).is(Blocks.BARREL) && level.isEmptyBlock(occupied)
                && level.isEmptyBlock(loot) && level.isEmptyBlock(custom), "protected");
        player.teleportTo(.5, -39, .5);
        repair.service(level, site, start + 30);
        check(level.getBlockState(occupied).is(Blocks.SMOOTH_STONE), "vacated");
        var target = site.at(24, 0, 27);
        var original = level.getBlockState(target);
        level.explode(player, null, WarheadBlockDamage.blocksOnly(player, 1F), Vec3.atCenterOf(target),
                3F, false, Level.ExplosionInteraction.TNT);
        check(level.isEmptyBlock(target), "blast");
        job = data.jobs.get(site.origin);
        int damage = job.damage.size();
        check(damage > 4 && job.damage.containsKey(target), "warhead capture");
        for (int pulse : new int[]{0, 3, 5, 8}) repair.service(level, site, start + 40 + pulse);
        check(job.damage.size() == damage - 4, "rate");
        for (int n = 0; n < 80 && !job.damage.isEmpty(); n++) repair.service(level, site, start + 50 + n * 10L);
        check(level.getBlockState(target) == original, "warhead repairs");
        crater(level, site, data, repair);
        level.removeBlock(step, false);
        for (int x = 22; x <= 26; x++) for (int z = 5; z <= 9; z++) level.removeBlock(site.at(x, 10, z), false);
        check(data.jobs.get(site.origin).lost && data.jobs.get(site.origin).damage.isEmpty(), "immediate loss");
        level.setBlock(command, Blocks.OCHRE_FROGLIGHT.defaultBlockState(), Block.UPDATE_CLIENTS);
        repair.service(level, site, start + 2000);
        check(level.isEmptyBlock(step) && data.jobs.get(site.origin).lost, "resurrection");
        System.out.println("REPAIR " + site.variant + " " + site.rotation + " blast=" + damage);
    }

    private static void crater(ServerLevel level, Site site, OutpostRepairData data, OutpostRepair repair) {
        var dirt = Blocks.DIRT.defaultBlockState();
        var rear = site.at(24, -1, site.variant == Outposts.AIRFIELD ? -56 : -24);
        int extension = site.variant == Outposts.AIRFIELD ? 16 : 0;
        var left = site.at(-extension - 24, -1, 24);
        var right = site.at(47 + extension + 24, -1, 24);
        var beyond = site.at(47 + extension + 25, -1, 24);
        for (var pos : new BlockPos[]{rear, left, right, beyond}) {
            level.setBlock(pos, dirt, Block.UPDATE_CLIENTS);
            check(level.removeBlock(pos, false), "boundary hole " + pos);
        }
        level.setBlock(left, Blocks.SPRUCE_PLANKS.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (int distance = 17; distance <= 35; distance++) {
            for (int x = 23; x <= 25; x++) {
                var pos = site.at(x, -1, 47 + distance);
                level.setBlock(pos, dirt, Block.UPDATE_CLIENTS);
                check(level.removeBlock(pos, false), "crater " + pos);
            }
        }
        var saved = reload(level).jobs.get(site.origin);
        check(saved != null && saved.damage.size() == 27 && saved.damage.get(rear) == dirt
                        && saved.damage.get(left) == dirt && saved.damage.get(right) == dirt,
                "saved crater " + site.variant);
        data.jobs.put(site.origin, saved);
        int budget = saved.damage.size();
        long quiet = Math.max(saved.resume, Math.max(site.alertUntil, site.attackedUntil));
        for (int i = 0; i < budget; i++) repair.service(level, site, quiet + i * 5L);
        check(saved.damage.isEmpty(), "pending crater " + site.variant + " " + saved.damage);
        check(level.getBlockState(rear) == dirt, "rear repair " + site.variant);
        check(level.getBlockState(left).is(Blocks.SPRUCE_PLANKS) && level.getBlockState(right) == dirt
                && level.isEmptyBlock(beyond), "side boundary " + site.variant);
        for (int distance = 17; distance <= 35; distance++) {
            for (int x = 23; x <= 25; x++) {
                var pos = site.at(x, -1, 47 + distance);
                check(distance <= 24 ? level.getBlockState(pos) == dirt : level.isEmptyBlock(pos),
                        "crater boundary " + site.variant + " " + distance);
            }
        }
    }

    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
