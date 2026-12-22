package ttv.migami.jeg.outpost;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.core.HolderSet;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.*;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import ttv.migami.jeg.Reference;

public final class OutpostUpgradeClientGameTest implements FabricClientGameTest {
    private static final String SEED = "481924";
    private static final String PACK = "jeg:outposts";

    @Override
    public void runTest(ClientGameTestContext context) {
        net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
        long seed;
        try (var world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            var server = world.getServer();
            server.runCommand("difficulty peaceful");
            server.runOnServer(s -> freezeGrass(s.overworld()));
            server.runOnServer(s -> hold(s.overworld(), new ChunkPos(0, 0)));
            server.runOnServer(s -> hold(s.overworld(), new ChunkPos(12, 0)));
            context.waitTicks(10);
            seed = server.computeOnServer(s -> run(s.overworld()));
            context.waitTicks(30);
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.values().stream().filter(a -> a.origin.getY() == 18).findFirst().orElseThrow();
                var jobs = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs;
                var airfield = OutpostSites.get(level).all.values().stream().filter(a -> a.variant == Outposts.AIRFIELD
                        && a.origin.getY() == -61).findFirst().orElseThrow();
                check(airfield.layoutVersion == OutpostUpgrade.VERSION && level.getBlockState(airfield.at(17, 1, 47)).is(Blocks.BELL)
                        && !jobs.containsKey(airfield.origin), "automatic visit upgrade");
                check(OutpostUpgrade.applying == null && !jobs.containsKey(site.origin), "unexpected repair after upgrade");
                var stairs = site.at(21, 1, 10);
                var state = level.getBlockState(stairs);
                check(level.removeBlock(stairs, false) && jobs.containsKey(site.origin), "normal damage tracking");
                OutpostRepair.get(level).service(level, site, level.getGameTime() + 1000);
                check(level.getBlockState(stairs) == state, "normal repair");
            });
            // Ruin, loot and player-build protection. Every scenario runs on its own tower in this disposable world.
            server.runOnServer(s -> Ruins.prepare(s.overworld()));
            context.waitTicks(60);
            server.runOnServer(s -> Ruins.run(s.overworld()));
        }
        try (var reopened = save.open()) {
            var server = reopened.getServer();
            server.runOnServer(s -> hold(s.overworld(), new ChunkPos(12, 0)));
            context.waitTicks(10);
            server.runOnServer(s -> recover(s.overworld(), seed));
        }
        var before = natural(context, true, true);
        var after = natural(context, true, false);
        try {
            for (String mode : List.of("yard", "core", "source", "control"))
                rollback(context, save.getSaveDirectory().toAbsolutePath().getParent(), before, after, mode);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        natural(context, false, false);
        org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE natural checks passed");
    }

    private static final BlockPos ORIGIN = new BlockPos(3887, -1, -257);
    private static final BlockPos SOURCE = new BlockPos(3913, 13, -230);
    private static final BlockPos TARGET = new BlockPos(3912, 15, -251);
    private static final BlockPos EDIT = ORIGIN.offset(4, 4, 4);

    private static void restoreChunk(Path before, Path copy, ChunkPos cp) throws IOException {
        String region = "dimensions/minecraft/overworld/region/r." + (cp.x() >> 5) + "." + (cp.z() >> 5) + ".mca";
        try (var from = new RandomAccessFile(before.resolve(region).toFile(), "r");
             var to = new RandomAccessFile(copy.resolve(region).toFile(), "rw")) {
            int slot = 4 * ((cp.x() & 31) + (cp.z() & 31) * 32);
            from.seek(slot);
            int location = from.readInt();
            check(location != 0 && to.length() >= 8192 && to.length() % 4096 == 0, "region " + cp);
            from.seek((location >>> 8) * 4096L);
            byte[] record = new byte[(location & 255) * 4096];
            from.readFully(record);
            int sector = Math.toIntExact(to.length() / 4096);
            to.seek(to.length());
            to.write(record);
            to.seek(slot);
            to.writeInt(sector << 8 | (location & 255));
        }
    }

    private static void rollback(ClientGameTestContext context, Path saves, Path before, Path after, String mode) throws IOException {
        var copy = Files.createTempDirectory(saves, "rollback-" + mode + "-");
        org.apache.commons.io.FileUtils.copyDirectory(after.toFile(), copy.toFile());
        if (mode.equals("yard")) {
            for (int x = 242; x <= 245; x++)
                for (int z = -17; z <= -14; z++) restoreChunk(before, copy, new ChunkPos(x, z));
        } else if (!mode.equals("control")) {
            restoreChunk(before, copy, ChunkPos.containing(mode.equals("source") ? SOURCE : TARGET));
        }
        var journal = copy.resolve("jeg-outpost-upgrades/v1-" + ORIGIN.asLong() + ".nbt");
        byte[] bytes = Files.readAllBytes(journal);
        var save = new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(context, copy);
        if (mode.equals("control")) {
            try (var world = save.open()) {
                world.getServer().runOnServer(s -> {
                    var level = s.overworld();
                    hold(level, ChunkPos.containing(SOURCE));
                    var chest = (ChestBlockEntity) level.getBlockEntity(TARGET);
                    check(chest.getLootTable() != null, "missing control loot");
                    chest.unpackLootTable(level.players().getFirst());
                    chest.setChanged();
                    level.setBlock(EDIT, Blocks.GOLD_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                });
            }
        }
        try (var world = save.open()) {
            var server = world.getServer();
            server.runOnServer(s -> {
                var level = s.overworld();
                check(Outposts.enabled(level), "pack disabled on reopen");
                hold(level, ChunkPos.containing(SOURCE));
                level.players().getFirst().teleportTo(3878.5, 2, -230.5);
            });
            context.waitTicks(60);
            server.runOnServer(s -> verifyVisit(s.overworld(), mode));
            if (mode.equals("core")) {
                server.runCommand("jeg outpost upgrade all preview");
                String status = "";
                for (int i = 0; i < 400; i++) {
                    context.waitTicks(5);
                    status = server.computeOnServer(s -> OutpostWorldScan.get(s.overworld()).status(1));
                    if (status.contains("DONE")) break;
                }
                check(status.contains("DONE") && status.contains("conversion conflict"), status);
                org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE mixed preview {}", status);
            }
        }
        check(java.util.Arrays.equals(bytes, Files.readAllBytes(journal)), "changed journal " + mode);
    }

    private static void verifyVisit(ServerLevel level, String mode) {
        boolean control = mode.equals("control");
        var sites = OutpostSites.get(level);
        var site = sites.all.get(ORIGIN);
        var cp = ChunkPos.containing(SOURCE);
        var result = OutpostUpgrade.evaluate(level, cp, false);
        check(result.code() == (control ? OutpostUpgrade.Code.CURRENT : OutpostUpgrade.Code.ERROR)
                && result.equals(OutpostUpgrade.evaluate(level, cp, true)), mode + " " + result);
        check(sites.loaded.contains(site) == control, "activation " + mode);
        boolean source = level.getBlockEntity(SOURCE) instanceof ChestBlockEntity;
        boolean target = level.getBlockEntity(TARGET) instanceof ChestBlockEntity;
        check(source == (mode.equals("yard") || mode.equals("source"))
                && target == (mode.equals("source") || control), "loot " + mode);
        if (control) {
            check(site.staffed && !site.decorPending && level.getBlockState(EDIT).is(Blocks.GOLD_BLOCK)
                    && ((ChestBlockEntity) level.getBlockEntity(TARGET)).getLootTable() == null, "control visit");
        } else {
            check(!site.staffed && site.homes.isEmpty() && site.assets.isEmpty() && site.decorPending
                    && !level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs.containsKey(ORIGIN), "active " + mode);
            for (var p : List.of(SOURCE, TARGET)) {
                if (level.getBlockEntity(p) instanceof ChestBlockEntity chest)
                    check(chest.getLootTable() != null && chest.getLootTable().identifier().toString()
                            .equals("minecraft:chests/pillager_outpost"), "altered loot " + mode);
            }
        }
        org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE rollback {} {} source={} target={} staffed={}",
                mode, result, source, target, site.staffed);
    }

    private Path natural(ClientGameTestContext context, boolean flat, boolean before) {
        var props = properties(flat);
        try (var server = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(ui -> {
            ui.setSeed(SEED);
            var c = ui.getSettings();
            var config = c.dataConfiguration();
            var packs = config.dataPacks();
            var on = new ArrayList<>(packs.getEnabled());
            var off = new ArrayList<>(packs.getDisabled());
            on.remove(PACK);
            if (!off.contains(PACK)) off.add(PACK);
            ui.setSettings(new WorldCreationContext(c.options(), c.datapackDimensions(), c.selectedDimensions(),
                    c.worldgenRegistries(), c.dataPackResources(),
                    new WorldDataConfiguration(new DataPackConfig(on, off), config.enabledFeatures()), c.initialWorldCreationOptions()));
            if (flat) {
                var registries = c.worldgenLoadContext();
                ui.setWorldType(new net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.WorldTypeEntry(
                        registries.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(
                                net.minecraft.world.level.levelgen.presets.WorldPresets.FLAT)));
                var plains = registries.lookupOrThrow(Registries.BIOME).getOrThrow(net.minecraft.world.level.biome.Biomes.PLAINS);
                var outposts = registries.lookupOrThrow(Registries.STRUCTURE_SET).getOrThrow(BuiltinStructureSets.PILLAGER_OUTPOSTS);
                var settings = new net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings(
                        java.util.Optional.of(HolderSet.direct(outposts)), plains, List.of());
                settings.getLayersInfo().add(new net.minecraft.world.level.levelgen.flat.FlatLayerInfo(1, Blocks.BEDROCK));
                settings.getLayersInfo().add(new net.minecraft.world.level.levelgen.flat.FlatLayerInfo(62, Blocks.DIRT));
                settings.getLayersInfo().add(new net.minecraft.world.level.levelgen.flat.FlatLayerInfo(1, Blocks.GRASS_BLOCK));
                settings.updateLayers();
                ui.updateDimensions((access, dimensions) -> dimensions.replaceOverworldGenerator(access,
                        new net.minecraft.world.level.levelgen.FlatLevelSource(settings)));
            }
        }).createServer(props)) {
            var candidates = new ArrayList<ChunkPos>();
            server.runOnServer(s -> {
                var level = s.overworld();
                freezeGrass(level);
                check(!Outposts.enabled(level), "Explicit opt-out ignored");
                var generator = level.getChunkSource().getGenerator();
                org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE generator={} path={}", generator.getClass(),
                        s.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
                check(flat == (generator instanceof net.minecraft.world.level.levelgen.FlatLevelSource), "wrong generator " + generator);
            });
            for (var cp : flat ? List.of(new ChunkPos(244, -15))
                    : List.of(new ChunkPos(-51, 2), new ChunkPos(15431, -19392))) {
                for (int dx = -3; dx <= 3; dx++) {
                    int x = cp.x() + dx;
                    server.runOnServer(s -> {
                        for (int dz = -3; dz <= 3; dz++) s.overworld().setChunkForced(x, cp.z() + dz, true);
                    });
                    context.waitTicks(3);
                }
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var key = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.PILLAGER_OUTPOST);
                    var start = level.getChunk(cp.x(), cp.z()).getStartForStructure(key.value());
                    check(start != null && start.isValid() && !OutpostGeneration.isIntentionalVanilla(start), "natural provenance " + cp);
                    candidates.add(cp);
                    org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE {} pieces={} Y={}", cp,
                            start.getPieces().size(), start.getBoundingBox().minY());
                });
                context.waitTicks(1);
            }
            server.runOnServer(s -> {
                var level = s.overworld();
                s.saveEverything(true, true, true);
                var ids = new ArrayList<>(s.getPackRepository().getSelectedIds());
                ids.add(PACK);
                s.reloadResources(ids).join();
                check(Outposts.enabled(level), "pack not enabled after reload");
            });
            boolean verified = false;
            for (var cp : candidates) {
                if (before) { verified = true; break; }
                OutpostUpgrade.Result preview = null;
                for (int i = 0; i < 20; i++) {
                    preview = server.computeOnServer(s -> OutpostUpgrade.evaluate(s.overworld(), cp, false));
                    if (preview.code() != OutpostUpgrade.Code.UNLOADED) break;
                    if (i == 0) org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE retry {}", preview);
                    context.waitTicks(3);
                }
                if (flat && preview.code() == OutpostUpgrade.Code.READY) server.runOnServer(s -> {
                    var level = s.overworld();
                    var wall = new BlockPos(3890, 0, -254);
                    var ground = wall.below();
                    var grass = level.getBlockState(ground);
                    for (var block : List.of(Blocks.STONE, Blocks.DIRT, Blocks.SANDSTONE)) {
                        level.setBlock(ground, block.defaultBlockState(), Block.UPDATE_CLIENTS);
                        var fill = OutpostUpgrade.evaluate(level, cp, true);
                        check(fill.code() == OutpostUpgrade.Code.PROTECTED && level.getBlockState(ground).is(block), "refill " + fill);
                        level.setBlock(ground, grass, Block.UPDATE_CLIENTS);
                        level.setBlock(wall, block.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(wall.above(), block.defaultBlockState(), Block.UPDATE_CLIENTS);
                        check(OutpostUpgrade.evaluate(level, cp, false).code() == OutpostUpgrade.Code.PROTECTED, "pillar " + block);
                        level.setBlock(wall, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(wall.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                    level.setBlock(ground, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(wall, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                    check(OutpostUpgrade.evaluate(level, cp, true).code() == OutpostUpgrade.Code.PROTECTED, "raised turf");
                    level.setBlock(wall, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(ground, grass, Block.UPDATE_CLIENTS);
                    for (var p : BlockPos.betweenClosed(wall, wall.offset(3, 2, 0))) {
                        check(level.getBlockState(p).isAir(), "wall fixture " + p);
                        level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                    var blocked = OutpostUpgrade.evaluate(level, cp, false);
                    check(blocked.code() == OutpostUpgrade.Code.PROTECTED, "stone wall preview " + blocked);
                    check(OutpostUpgrade.evaluate(level, cp, true).equals(blocked) && level.getBlockState(wall).is(Blocks.STONE), "wall apply");
                    check(OutpostUpgrade.queue(level, cp), "visit queue");
                });
                if (flat && preview.code() == OutpostUpgrade.Code.READY) context.waitTicks(25);
                if (flat && preview.code() == OutpostUpgrade.Code.READY) server.runOnServer(s -> {
                    var level = s.overworld();
                    var wall = new BlockPos(3890, 0, -254);
                    check(level.getBlockState(wall).is(Blocks.STONE) && OutpostSites.get(level).all.isEmpty(), "wall visit");
                    for (var p : BlockPos.betweenClosed(wall, wall.offset(3, 2, 0)))
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                });
                if (!flat && !cp.equals(candidates.getFirst())) {
                    if (preview.code() == OutpostUpgrade.Code.DEFERRED) {
                        var occupied = server.computeOnServer(s -> OutpostUpgrade.evaluate(s.overworld(), cp, true));
                        check(occupied.detail().contains("occupied"), "occupied natural site " + occupied);
                    }
                    server.runOnServer(s -> {
                        var level = s.overworld();
                        var site = OutpostUpgrade.discover(level, level.getChunk(cp.x(), cp.z())).site();
                        int x = site.center.getX() + 36;
                        for (var mob : level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, site.bounds())) {
                            if (mob.getType() != net.minecraft.world.entity.EntityType.ALLAY
                                    && mob.getType() != net.minecraft.world.entity.EntityType.IRON_GOLEM) continue;
                            int z = site.center.getZ() + mob.getId() % 24;
                            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
                            mob.teleportTo(x + .5, y, z + .5);
                        }
                    });
                    preview = server.computeOnServer(s -> OutpostUpgrade.evaluate(s.overworld(), cp, false));
                }
                if (!flat && preview.code() == OutpostUpgrade.Code.READY) server.runOnServer(s -> {
                    var level = s.overworld();
                    var layer = new BlockPos(246912, 70, -310264);
                    var original = level.getBlockState(layer);
                    check(original.is(Blocks.DIRT), "natural sublayer");
                    level.setBlock(layer, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    check(OutpostUpgrade.evaluate(level, cp, true).code() == OutpostUpgrade.Code.PROTECTED
                            && level.getBlockState(layer).is(Blocks.STONE), "changed sublayer");
                    level.setBlock(layer, original, Block.UPDATE_CLIENTS);
                    raisedPad(level, cp, new BlockPos(246905, 71, -310270));
                    raisedPad(level, cp, new BlockPos(246891, 71, -310270));
                    check(OutpostUpgrade.evaluate(level, cp, false).code() == OutpostUpgrade.Code.READY, "restored terrain");
                    org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE noise pads passed");
                });
                var applied = server.computeOnServer(s -> OutpostUpgrade.evaluate(s.overworld(), cp, true));
                org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE pre-generated {} flat={} preview={} apply={}",
                        cp, flat, preview, applied);
                if (!flat && cp.equals(candidates.getFirst())) {
                    check(preview.code() == OutpostUpgrade.Code.PROTECTED && applied.equals(preview), "wet protection " + applied);
                    continue;
                }
                check(preview.code() == OutpostUpgrade.Code.READY, "natural preview " + preview);
                check(applied.code() == OutpostUpgrade.Code.UPGRADED, "natural conversion " + applied);
                check(server.computeOnServer(s -> OutpostUpgrade.evaluate(s.overworld(), cp, true)).code()
                        == OutpostUpgrade.Code.CURRENT, "natural repeat");
                verified = true;
                break;
            }
            check(verified, "no eligible natural start");
        }
        context.runOnClient(mc -> {
            if (mc.screen instanceof net.minecraft.client.gui.screens.worldselection.CreateWorldScreen)
                mc.setScreen(new net.minecraft.client.gui.screens.TitleScreen());
        });
        return Path.of(props.getProperty("level-name"));
    }

    /**
     * Ruin, loot and player-build fixtures on unmarked vanilla watchtower starts. Shared with the sweep test.
     * Scenarios record every failed expectation and throw once at the end so one run shows the whole picture.
     */
    static final class Ruins {
        record Fixture(BlockPos tower, ChunkPos cp, BlockPos source, BlockPos destination, BlockPos origin) {}
        record Loot(String table, long seed) {}

        private static final List<String> FAILURES = new ArrayList<>();
        private static String current = "";
        private static final String TABLE = "minecraft:chests/pillager_outpost";

        static void expect(boolean ok, String message) {
            if (!ok) FAILURES.add(current + ": " + message);
        }

        /** Clears the surroundings, places the vanilla tower and records an unmarked (or intentional) start. */
        static Fixture place(ServerLevel level, BlockPos tower, boolean intentional) {
            for (var p : BlockPos.betweenClosed(tower.offset(-54, 1, -54), tower.offset(63, 1, 63))) {
                level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(p.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            var manager = level.getStructureManager();
            var element = level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                    .getValue(Identifier.withDefaultNamespace("pillager_outpost/towers")).getTemplates().getFirst().getFirst();
            var bounds = element.getBoundingBox(manager, tower, Rotation.NONE);
            check(element.place(manager, level, level.structureManager(), level.getChunkSource().getGenerator(),
                    tower, tower, Rotation.NONE, bounds, level.getRandom(), JigsawStructure.DEFAULT_LIQUID_SETTINGS,
                    false), "tower placement");
            var piece = new PoolElementStructurePiece(manager, element, tower, 1, Rotation.NONE, bounds,
                    JigsawStructure.DEFAULT_LIQUID_SETTINGS);
            var structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValue(BuiltinStructures.PILLAGER_OUTPOST);
            var cp = ChunkPos.containing(tower);
            var start = new StructureStart(structure, cp, 0, new PiecesContainer(List.of(piece)));
            if (intentional) {
                ((OutpostGeneration.Marker) (Object) start).jeg$markIntentionalVanilla();
            } else {
                var codec = net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext.fromLevel(level);
                start = StructureStart.loadStaticStart(codec, start.createTag(codec, cp), level.getSeed());
            }
            level.getChunkAt(tower).setStartForStructure(structure, start);
            var origin = tower.offset(-17, 0, -17);
            return new Fixture(tower, cp, tower.offset(9, 14, 10), origin.offset(25, 16, 6), origin);
        }

        /** Removes tower blocks matching the filter. The ground layer is restored to grass, never left as rubble. */
        static void ruin(ServerLevel level, Fixture f, java.util.function.BiPredicate<BlockPos, net.minecraft.world.level.block.state.BlockState> remove) {
            for (var p : BlockPos.betweenClosed(f.tower.offset(-2, 0, -2), f.tower.offset(16, 40, 16))) {
                var s = level.getBlockState(p);
                if (s.isAir() || !remove.test(p.immutable(), s)) continue;
                dropless(level, p);
                level.setBlock(p, p.getY() == f.tower.getY() ? Blocks.GRASS_BLOCK.defaultBlockState()
                        : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }

        /** Breaking a loot chest with setBlock would spill its generated loot as items, which is not what a blast leaves. */
        static void dropless(ServerLevel level, BlockPos p) {
            if (level.getBlockEntity(p) instanceof ChestBlockEntity chest) chest.setLootTable(null);
        }

        static void destroy(ServerLevel level, Fixture f) {
            ruin(level, f, (p, s) -> true);
        }

        static Loot loot(ServerLevel level, BlockPos pos) {
            if (!(level.getBlockEntity(pos) instanceof ChestBlockEntity c) || c.getLootTable() == null) return null;
            return new Loot(c.getLootTable().identifier().toString(), c.getLootTableSeed());
        }

        static void retag(ServerLevel level, BlockPos pos, java.util.function.Consumer<net.minecraft.nbt.CompoundTag> edit) {
            var tag = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
            edit.accept(tag);
            level.setBlockEntity(net.minecraft.world.level.block.entity.BlockEntity.loadStatic(
                    pos, level.getBlockState(pos), tag, level.registryAccess()));
        }

        static long snapshot(ServerLevel level, Fixture f) {
            long h = 1;
            for (var p : BlockPos.betweenClosed(f.tower.offset(-24, -6, -24), f.tower.offset(40, 36, 40))) {
                var s = level.getBlockState(p);
                h = h * 31 + System.identityHashCode(s);
                if (!s.hasBlockEntity()) continue;
                var be = level.getBlockEntity(p);
                h = h * 31 + (be == null ? 0 : be.saveWithFullMetadata(level.registryAccess()).toString().hashCode());
            }
            return h;
        }

        static int items(ServerLevel level, Fixture f) {
            return level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    net.minecraft.world.phys.AABB.encapsulatingFullBlocks(f.tower.offset(-40, -8, -40), f.tower.offset(56, 48, 56))).size();
        }

        static int chests(ServerLevel level, Fixture f) {
            int n = 0;
            for (var p : BlockPos.betweenClosed(f.tower.offset(-24, -6, -24), f.tower.offset(40, 40, 40)))
                if (level.getBlockState(p).is(Blocks.CHEST)) n++;
            return n;
        }

        static boolean journal(ServerLevel level, Fixture f) {
            return java.nio.file.Files.exists(level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .resolve("jeg-outpost-upgrades").resolve("v" + OutpostUpgrade.VERSION + "-" + f.origin.asLong() + ".nbt"));
        }

        static String destination(ServerLevel level, Fixture f) {
            var be = level.getBlockEntity(f.destination);
            return be == null ? "none" : be.saveWithoutMetadata(level.registryAccess()).toString();
        }

        /** Preview must not change anything, apply must convert once, and a repeat must not add loot. */
        static void upgraded(ServerLevel level, Fixture f, Loot original) {
            long before = snapshot(level, f);
            int sites = OutpostSites.get(level).all.size();
            int dropped = items(level, f);
            var preview = OutpostUpgrade.evaluate(level, f.cp, false);
            expect(preview.code() == OutpostUpgrade.Code.READY, "preview " + preview);
            expect(snapshot(level, f) == before && OutpostSites.get(level).all.size() == sites && !journal(level, f)
                    && items(level, f) == dropped, "preview mutated the world");
            expect(OutpostUpgrade.evaluate(level, f.cp, false).equals(preview), "preview not repeatable");
            var applied = OutpostUpgrade.evaluate(level, f.cp, true);
            expect(applied.code() == OutpostUpgrade.Code.UPGRADED, "apply " + applied);
            if (applied.code() != OutpostUpgrade.Code.UPGRADED) return;
            var be = level.getBlockEntity(f.destination);
            var tag = be == null ? null : be.saveWithoutMetadata(level.registryAccess());
            if (original != null) {
                expect(tag != null && original.table.equals(tag.getStringOr("LootTable", ""))
                        && tag.getLongOr("LootTableSeed", 0L) == original.seed && tag.getListOrEmpty("Items").isEmpty(),
                        "unopened loot not transferred once with its seed: " + tag);
                expect(!level.getBlockState(f.source).is(Blocks.CHEST), "source chest left behind");
            } else {
                expect(tag == null || !tag.contains("LootTable") && tag.getListOrEmpty("Items").isEmpty(),
                        "loot invented for an absent or emptied chest: " + tag);
            }
            expect(chests(level, f) == 1 && items(level, f) == dropped, "chest count " + chests(level, f) + " items " + items(level, f));
            expect(journal(level, f) && OutpostSites.get(level).all.size() == sites + 1, "journal or registration missing");
            String destination = destination(level, f);
            long after = snapshot(level, f);
            var again = OutpostUpgrade.evaluate(level, f.cp, true);
            expect(again.code() == OutpostUpgrade.Code.CURRENT, "repeat " + again);
            expect(destination.equals(destination(level, f)) && after == snapshot(level, f)
                    && OutpostSites.get(level).all.size() == sites + 1 && items(level, f) == dropped, "repeat changed the site or loot");
        }

        /** Protected: preview and apply give the same PROTECTED result and nothing is written. */
        static String protectedSite(ServerLevel level, Fixture f, String why) {
            long before = snapshot(level, f);
            int sites = OutpostSites.get(level).all.size();
            var preview = OutpostUpgrade.evaluate(level, f.cp, false);
            var applied = OutpostUpgrade.evaluate(level, f.cp, true);
            expect(preview.code() == OutpostUpgrade.Code.PROTECTED && applied.equals(preview), why + ": expected PROTECTED, got " + preview + " / " + applied);
            expect(snapshot(level, f) == before && OutpostSites.get(level).all.size() == sites && !journal(level, f),
                    why + ": protected site was written");
            return preview.detail();
        }

        private static void protectedTerrain(ServerLevel level, Fixture f, String why, BlockPos pos) {
            var expected = "protected terrain or construction " + level.getBlockState(pos) + " at " + pos.toShortString();
            var reason = protectedSite(level, f, why);
            expect(reason.endsWith(expected), why + ": expected " + expected + ", got " + reason);
        }

        private static BlockPos shrub(ServerLevel l, Fixture f, boolean crown) {
            var stem = f.tower.offset(22, 1, 16);
            l.setBlock(stem.below(2), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            l.setBlock(stem.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            l.setBlock(stem.below().east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            l.setBlock(stem.below().east().below(), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
            l.setBlock(stem, Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
            if (!crown) return stem;
            var near = Blocks.ACACIA_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1);
            var mid = near.setValue(LeavesBlock.DISTANCE, 2);
            for (var off : List.of(new BlockPos(-1, 0, -1), new BlockPos(-1, 0, 0), new BlockPos(1, 0, 0),
                    new BlockPos(-1, 0, 1), new BlockPos(0, 0, 1)))
                l.setBlock(stem.offset(off), near, Block.UPDATE_CLIENTS);
            l.setBlock(stem.above(), near, Block.UPDATE_CLIENTS);
            l.setBlock(stem.offset(1, 1, 0), mid, Block.UPDATE_CLIENTS);
            l.setBlock(stem.offset(0, 1, 1), mid, Block.UPDATE_CLIENTS);
            l.setBlock(stem.above(2), mid, Block.UPDATE_CLIENTS);
            return stem;
        }

        private static BlockPos straightTree(ServerLevel l, Fixture f) {
            var base = f.tower.offset(22, 1, 8);
            l.setBlock(base.below(), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (int y = 0; y < 4; y++)
                l.setBlock(base.above(y), Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
            var near = Blocks.ACACIA_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1);
            var mid = near.setValue(LeavesBlock.DISTANCE, 2);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx != 0 || dz != 0) l.setBlock(base.offset(dx, 3, dz), mid, Block.UPDATE_CLIENTS);
                    l.setBlock(base.offset(dx, 4, dz), (dx == 0 && dz == 0) ? near : mid, Block.UPDATE_CLIENTS);
                }
            }
            return base;
        }

        private static void leafyOak(ServerLevel level, Fixture f, boolean secondPost, boolean crosspieces, Direction.Axis axis) {
            var base = f.tower.offset(22, 1, 8);
            var log = Blocks.OAK_LOG.defaultBlockState();
            var limb = log.setValue(RotatedPillarBlock.AXIS, axis);
            int height = crosspieces ? 3 : 2;
            for (int dx = 0; dx < 4; dx++) {
                if (dx == 0 || dx == 3 && secondPost) {
                    level.setBlock(base.east(dx), log, Block.UPDATE_CLIENTS);
                    level.setBlock(base.east(dx).above(), log, Block.UPDATE_CLIENTS);
                    if (crosspieces) level.setBlock(base.east(dx).above(2),
                            log.setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z), Block.UPDATE_CLIENTS);
                }
                level.setBlock(base.east(dx).above(height), limb, Block.UPDATE_CLIENTS);
            }
            var leaves = Blocks.OAK_LEAVES.defaultBlockState();
            for (int dx = -1; dx <= 4; dx++) for (int dz = -1; dz <= 1; dz++) {
                int distance = 1 + Math.abs(dz) + (dx < 0 || dx > 3 ? 1 : 0);
                level.setBlock(base.offset(dx, height + 1, dz), leaves.setValue(LeavesBlock.DISTANCE, distance), Block.UPDATE_CLIENTS);
            }
        }

        interface Body { void run(ServerLevel level, Fixture f); }

        static final int COUNT = 38;

        private static BlockPos towerAt(int index) {
            return new BlockPos(1000 + 160 * index, -62, 4000);
        }

        /** Forces every scenario footprint so entity sections finish loading before any evaluation. */
        static void prepare(ServerLevel level) {
            for (int i = 0; i < COUNT; i++) {
                var cp = ChunkPos.containing(towerAt(i));
                for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
                    level.setChunkForced(cp.x() + x, cp.z() + z, true);
                    level.getChunk(cp.x() + x, cp.z() + z);
                }
            }
        }

        private static void scenario(ServerLevel level, int index, String name, boolean intentional, Body body) {
            current = name;
            try {
                var fixture = place(level, towerAt(index), intentional);
                // Natural spawns during the entity-load wait would defer the site as occupied. Disposable world only.
                for (var e : level.getEntities((net.minecraft.world.entity.Entity) null,
                        net.minecraft.world.phys.AABB.encapsulatingFullBlocks(fixture.tower.offset(-48, -8, -48), fixture.tower.offset(64, 48, 64)),
                        e -> !(e instanceof net.minecraft.world.entity.player.Player))) e.discard();
                body.run(level, fixture);
            } catch (RuntimeException | AssertionError e) {
                FAILURES.add(name + ": exception " + e);
            }
        }

        static void run(ServerLevel level) {
            FAILURES.clear();
            int i = 0;
            scenario(level, i++, "partial ruin keeps unopened loot", false, (l, f) -> {
                var loot = loot(l, f.source);
                expect(loot != null && loot.table.equals(TABLE), "fixture chest has no vanilla loot");
                ruin(l, f, (p, s) -> p.getY() - f.tower.getY() > 20 || p.getX() - f.tower.getX() < 4 && !p.equals(f.source));
                upgraded(l, f, loot);
            });
            scenario(level, i++, "fully destroyed tower with recorded start", false, (l, f) -> {
                destroy(l, f);
                upgraded(l, f, null);
                var job = new OutpostRepairData.Job(f.origin);
                job.lost = true;
                var jobs = l.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs;
                jobs.put(f.origin, job);
                var again = OutpostUpgrade.evaluate(l, f.cp, true);
                expect(again.code() == OutpostUpgrade.Code.CURRENT && job.lost && jobs.get(f.origin) == job,
                        "upgrade touched an existing defeat record " + again);
                jobs.remove(f.origin);
            });
            scenario(level, i++, "burned ruins", false, (l, f) -> {
                ruin(l, f, (p, s) -> s.is(BlockTags.LOGS) || s.is(BlockTags.PLANKS) || s.is(BlockTags.WOODEN_STAIRS)
                        || s.is(BlockTags.WOODEN_SLABS) || s.is(BlockTags.WOODEN_FENCES) || s.is(BlockTags.WOODEN_DOORS)
                        || s.is(BlockTags.WOOL) || s.is(Blocks.LADDER) || s.is(Blocks.CHEST));
                upgraded(l, f, null);
            });
            scenario(level, i++, "exploded tower", false, (l, f) -> {
                var centre = f.tower.offset(7, 14, 7);
                ruin(l, f, (p, s) -> p.getY() > f.tower.getY() && p.distSqr(centre) <= 49);
                upgraded(l, f, null);
            });
            scenario(level, i++, "blast crater through the floor and first dirt layer", false, (l, f) -> {
                // Real blast damage: the ground is missing too and is NOT restored by the fixture.
                var loot = loot(l, f.source);
                var centre = f.tower.offset(7, 5, 7);
                for (var p : BlockPos.betweenClosed(f.tower.offset(0, -2, 0), f.tower.offset(14, 11, 14)))
                    if (p.distSqr(centre) <= 36) l.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                expect(l.getBlockState(f.tower.offset(7, -1, 7)).isAir(), "fixture left the dirt layer in place");
                upgraded(l, f, loot);
            });
            scenario(level, i++, "missing original chest only", false, (l, f) -> {
                dropless(l, f.source);
                l.setBlock(f.source, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                upgraded(l, f, null);
            });
            scenario(level, i++, "emptied chest, loot table gone", false, (l, f) -> {
                ((ChestBlockEntity) l.getBlockEntity(f.source)).setLootTable(null);
                upgraded(l, f, null);
            });
            scenario(level, i++, "chest with items", false, (l, f) -> {
                var chest = (ChestBlockEntity) l.getBlockEntity(f.source);
                chest.setLootTable(null);
                chest.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND));
                protectedSite(l, f, "stored items");
                expect(l.getBlockEntity(f.source) == chest && chest.getItem(0).is(net.minecraft.world.item.Items.DIAMOND),
                        "stored items were wiped");
            });
            scenario(level, i++, "ruined tower, looted chest with items left", false, (l, f) -> {
                var chest = (ChestBlockEntity) l.getBlockEntity(f.source);
                chest.setLootTable(null);
                chest.setItem(3, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.EMERALD, 5));
                ruin(l, f, (p, s) -> p.getY() - f.tower.getY() > 20);
                protectedSite(l, f, "ruin with stored items");
                expect(chest.getItem(3).getCount() == 5, "stored items were changed");
            });
            scenario(level, i++, "generated loot opened by a player", false, (l, f) -> {
                var chest = (ChestBlockEntity) l.getBlockEntity(f.source);
                chest.unpackLootTable(l.players().getFirst());
                chest.setChanged();
                expect(chest.getLootTable() == null && !chest.isEmpty(), "fixture did not open the chest");
                protectedSite(l, f, "opened loot");
            });
            scenario(level, i++, "named empty chest", false, (l, f) -> {
                var chest = (ChestBlockEntity) l.getBlockEntity(f.source);
                chest.setLootTable(null);
                retag(l, f.source, t -> t.putString("CustomName", "Stash"));
                expect(((ChestBlockEntity) l.getBlockEntity(f.source)).getCustomName() != null, "fixture name missing");
                protectedSite(l, f, "named storage");
            });
            scenario(level, i++, "locked empty chest", false, (l, f) -> {
                ((ChestBlockEntity) l.getBlockEntity(f.source)).setLootTable(null);
                retag(l, f.source, t -> {
                    var lock = new net.minecraft.nbt.CompoundTag();
                    var components = new net.minecraft.nbt.CompoundTag();
                    components.putString("minecraft:custom_name", "Vault");
                    lock.put("components", components);
                    t.put("lock", lock);
                });
                expect(l.getBlockEntity(f.source).saveWithoutMetadata(l.registryAccess()).contains("lock"), "fixture lock missing");
                protectedSite(l, f, "locked storage");
            });
            scenario(level, i++, "modified loot table", false, (l, f) -> {
                retag(l, f.source, t -> t.putString("LootTable", "minecraft:chests/simple_dungeon"));
                protectedSite(l, f, "foreign loot table");
            });
            scenario(level, i++, "player hut on a destroyed tower", false, (l, f) -> {
                destroy(l, f);
                var corner = f.tower.offset(4, 1, 4);
                for (var p : BlockPos.betweenClosed(corner, corner.offset(4, 3, 4))) {
                    boolean wall = p.getX() == corner.getX() || p.getX() == corner.getX() + 4
                            || p.getZ() == corner.getZ() || p.getZ() == corner.getZ() + 4;
                    l.setBlock(p, wall ? Blocks.STONE_BRICKS.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
                l.setBlock(corner.offset(2, 0, 2), Blocks.CRAFTING_TABLE.defaultBlockState(), Block.UPDATE_CLIENTS);
                protectedSite(l, f, "player hut");
            });
            scenario(level, i++, "player hut beside an intact tower", false, (l, f) -> {
                var corner = f.tower.offset(22, 1, 2);
                for (var p : BlockPos.betweenClosed(corner, corner.offset(3, 2, 3)))
                    l.setBlock(p, Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_CLIENTS);
                protectedSite(l, f, "hut beside tower");
            });
            scenario(level, i++, "foreign block in a ruin gap", false, (l, f) -> {
                ruin(l, f, (p, s) -> p.getY() - f.tower.getY() > 12);
                l.setBlock(f.tower.offset(3, 14, 3), Blocks.DIAMOND_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                protectedSite(l, f, "foreign block");
            });
            scenario(level, i++, "machinery in and near the damage", false, (l, f) -> {
                destroy(l, f);
                var machines = List.of(Blocks.HOPPER, Blocks.DISPENSER, Blocks.PISTON, Blocks.FURNACE, Blocks.OBSERVER,
                        Blocks.REDSTONE_WIRE, Blocks.LEVER, Blocks.NOTE_BLOCK, Blocks.CRAFTING_TABLE, Blocks.BARREL);
                var spots = List.of(new BlockPos(4, 1, 4), new BlockPos(-2, 1, 7), new BlockPos(28, 1, 7));
                for (var machine : machines) {
                    for (var spot : spots) {
                        var pos = f.tower.offset(spot);
                        l.setBlock(pos.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                        l.setBlock(pos, machine.defaultBlockState(), Block.UPDATE_CLIENTS);
                        protectedSite(l, f, machine + " at " + spot);
                        l.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            });
            scenario(level, i++, "hopper under unopened chest", false, (l, f) -> {
                var loot = loot(l, f.source);
                var below = f.source.below();
                l.setBlock(below, Blocks.HOPPER.defaultBlockState(), Block.UPDATE_CLIENTS);
                protectedSite(l, f, "hopper below chest");
                expect(loot != null && loot.equals(loot(l, f.source)), "unopened loot changed");
            });
            scenario(level, i++, "intentional vanilla ruin", true, (l, f) -> {
                destroy(l, f);
                long before = snapshot(l, f);
                int sites = OutpostSites.get(l).all.size();
                var preview = OutpostUpgrade.evaluate(l, f.cp, false);
                var applied = OutpostUpgrade.evaluate(l, f.cp, true);
                expect(preview.code() == OutpostUpgrade.Code.INTENTIONAL && applied.code() == OutpostUpgrade.Code.INTENTIONAL,
                        "marked ruin " + preview + " / " + applied);
                expect(!OutpostUpgrade.queue(l, f.cp) && snapshot(l, f) == before && OutpostSites.get(l).all.size() == sites
                        && !journal(l, f), "marked ruin was touched");
            });
            scenario(level, i++, "defeated record on a ruin", false, (l, f) -> {
                destroy(l, f);
                var jobs = l.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs;
                var job = new OutpostRepairData.Job(f.origin);
                job.lost = true;
                jobs.put(f.origin, job);
                long before = snapshot(l, f);
                var preview = OutpostUpgrade.evaluate(l, f.cp, false);
                var applied = OutpostUpgrade.evaluate(l, f.cp, true);
                expect(preview.code() != OutpostUpgrade.Code.READY && applied.code() != OutpostUpgrade.Code.UPGRADED
                        && job.lost && jobs.get(f.origin) == job && snapshot(l, f) == before && !journal(l, f),
                        "defeat record not respected " + preview + " / " + applied);
                jobs.remove(f.origin);
            });
            var dryLeaf = Blocks.ACACIA_LEAVES.defaultBlockState()
                    .setValue(LeavesBlock.PERSISTENT, false)
                    .setValue(LeavesBlock.DISTANCE, 3)
                    .setValue(LeavesBlock.WATERLOGGED, false);
            scenario(level, i++, "dry persistent=false distance=3 acacia canopy", false, (l, f) -> {
                var loot = loot(l, f.source);
                for (var p : BlockPos.betweenClosed(f.tower.offset(-8, 4, 8), f.tower.offset(-5, 6, 11)))
                    l.setBlock(p, dryLeaf, Block.UPDATE_CLIENTS);
                var outside = f.origin.offset(10, 1, 49);
                l.setBlock(outside, dryLeaf, Block.UPDATE_CLIENTS);
                upgraded(l, f, loot);
                expect(l.getBlockState(outside).equals(dryLeaf), "upgrade edited outside footprint at " + outside);
            });
            scenario(level, i++, "bent acacia with tree base and grass mix", false, (l, f) -> {
                var loot = loot(l, f.source);
                var trunkBase = f.tower.offset(22, 1, 8);
                l.setBlock(trunkBase.below(), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(trunkBase, Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(trunkBase.above(1), Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(trunkBase.above(2), Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                var bent = trunkBase.offset(1, 3, 1);
                l.setBlock(bent, Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(bent.above(), Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (var p : BlockPos.betweenClosed(bent.offset(-2, 0, -2), bent.offset(2, 2, 2)))
                    if (l.getBlockState(p).isAir()) l.setBlock(p, dryLeaf, Block.UPDATE_CLIENTS);
                l.setBlock(trunkBase.west(), Blocks.SHORT_GRASS.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(trunkBase.south(), Blocks.SHORT_GRASS.defaultBlockState(), Block.UPDATE_CLIENTS);
                var outside = f.origin.offset(12, 1, 50);
                l.setBlock(outside, Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                upgraded(l, f, loot);
                expect(l.getBlockState(outside).is(Blocks.ACACIA_LOG), "upgrade edited outside footprint at " + outside);
            });
            scenario(level, i++, "eroded acacia shrub on terrain lip", false, (l, f) -> {
                shrub(l, f, true);
                upgraded(l, f, loot(l, f.source));
            });
            scenario(level, i++, "eroded shrub without crown protected", false, (l, f) -> {
                var stem = shrub(l, f, false);
                protectedTerrain(l, f, "eroded shrub without crown", stem);
            });
            scenario(level, i++, "two-high suspended post protected", false, (l, f) -> {
                var stem = shrub(l, f, true);
                l.setBlock(stem.above(), Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                protectedTerrain(l, f, "two-high suspended post", stem);
            });
            scenario(level, i++, "four-high straight acacia trunk with crown", false, (l, f) -> {
                straightTree(l, f);
                upgraded(l, f, loot(l, f.source));
            });
            scenario(level, i++, "extra ground log beside trunk base protected", false, (l, f) -> {
                var extra = straightTree(l, f).east();
                l.setBlock(extra, Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                protectedTerrain(l, f, "extra log beside trunk", extra);
            });
            scenario(level, i++, "persistent player leaves protected", false, (l, f) -> {
                var pos = f.tower.offset(-8, 4, 8);
                l.setBlock(pos, dryLeaf.setValue(LeavesBlock.PERSISTENT, true), Block.UPDATE_CLIENTS);
                protectedTerrain(l, f, "persistent leaves", pos);
            });
            scenario(level, i++, "bare placed logs protected", false, (l, f) -> {
                var base = f.tower.offset(22, 1, 8);
                l.setBlock(base.below(), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(base, Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(base.above(), Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(base.east(), Blocks.ACACIA_LOG.defaultBlockState(), Block.UPDATE_CLIENTS);
                protectedTerrain(l, f, "bare logs", base);
            });
            for (var axis : Direction.Axis.values()) {
                scenario(level, i++, "oak doorway under foliage, grain " + axis, false, (l, f) -> {
                    leafyOak(l, f, true, false, axis);
                    var reason = protectedSite(l, f, "oak doorway");
                    expect(reason.contains("protected terrain or construction Block{minecraft:oak_log}"),
                            "expected the oak frame to block conversion, got " + reason);
                });
            }
            scenario(level, i++, "oak doorway with perpendicular crosspieces protected", false, (l, f) -> {
                leafyOak(l, f, true, true, Direction.Axis.X);
                var reason = protectedSite(l, f, "stacked oak beams");
                expect(reason.contains("protected terrain or construction Block{minecraft:oak_log}"),
                        "expected the stacked frame to block conversion, got " + reason);
            });
            scenario(level, i++, "short oak limb on a single trunk", false, (l, f) -> {
                leafyOak(l, f, false, false, Direction.Axis.X);
                upgraded(l, f, loot(l, f.source));
            });
            scenario(level, i++, "unsupported falling terrain", false, (l, f) -> {
                var ground = f.tower.offset(22, 0, 8);
                l.setBlock(ground, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(ground.below(2), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (var block : List.of(Blocks.GRAVEL, Blocks.SAND, Blocks.RED_SAND)) {
                    l.setBlock(ground.below(), block.defaultBlockState(), Block.UPDATE_CLIENTS);
                    var reason = protectedSite(l, f, "suspended " + block);
                    expect(reason.contains("unsupported terrain") && reason.endsWith(ground.below().toShortString()),
                            "expected suspended layer refusal, got " + reason);
                }
            });
            scenario(level, i++, "gravel backed by stable stone", false, (l, f) -> {
                var ground = f.tower.offset(22, 0, 8);
                l.setBlock(ground, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(ground.below(2), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                l.setBlock(ground.below(), Blocks.GRAVEL.defaultBlockState(), Block.UPDATE_CLIENTS);
                upgraded(l, f, loot(l, f.source));
                expect(l.getBlockState(ground.below()).is(Blocks.GRAVEL), "backed gravel changed");
            });
            scenario(level, i++, "waterlogged leaves protected", false, (l, f) -> {
                var pos = f.tower.offset(-8, 4, 8);
                l.setBlock(pos, dryLeaf.setValue(LeavesBlock.WATERLOGGED, true), Block.UPDATE_CLIENTS);
                protectedTerrain(l, f, "waterlogged leaves", pos);
            });
            scenario(level, i++, "player block near natural canopy protected", false, (l, f) -> {
                for (var p : BlockPos.betweenClosed(f.tower.offset(-8, 4, 8), f.tower.offset(-6, 5, 10)))
                    l.setBlock(p, dryLeaf, Block.UPDATE_CLIENTS);
                var pos = f.tower.offset(22, 1, 14);
                l.setBlock(pos, Blocks.COBBLESTONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                protectedTerrain(l, f, "player block near natural canopy", pos);
            });
            current = "";
            for (int n = 0; n < COUNT; n++) {
                var cp = ChunkPos.containing(towerAt(n));
                for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) level.setChunkForced(cp.x() + x, cp.z() + z, false);
            }
            expect(i == COUNT, "scenario count " + i);
            if (!FAILURES.isEmpty()) throw new AssertionError("Outpost ruin protection:\n" + String.join("\n", FAILURES));
            org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE ruin, loot and player-build protection passed ({} scenarios)", i);
        }
    }

    private static void raisedPad(ServerLevel level, ChunkPos cp, BlockPos start) {
        var candidate = OutpostUpgrade.discover(level, level.getChunk(cp.x(), cp.z()));
        var plan = new OutpostUpgradePlan(level, candidate);
        var original = new java.util.HashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        for (var pos : BlockPos.betweenClosed(start, start.offset(4, 1, 4))) {
            original.put(pos.immutable(), level.getBlockState(pos));
            var block = pos.getY() == start.getY() ? Blocks.DIRT : Blocks.GRASS_BLOCK;
            level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        var result = OutpostUpgrade.evaluate(level, cp, false);
        check(result.code() == OutpostUpgrade.Code.PROTECTED && OutpostUpgrade.evaluate(level, cp, true).equals(result)
                && !java.nio.file.Files.exists(plan.backup) && OutpostSites.get(level).all.isEmpty(), "raised pad " + start + result);
        for (var e : original.entrySet()) {
            check(level.getBlockState(e.getKey()).is(e.getKey().getY() == start.getY() ? Blocks.DIRT : Blocks.GRASS_BLOCK),
                    "pad edited " + e.getKey());
            level.setBlock(e.getKey(), e.getValue(), Block.UPDATE_CLIENTS);
        }
    }

    private static void freezeGrass(ServerLevel level) {
        level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RANDOM_TICK_SPEED, 0, level.getServer());
    }

    private static void hold(ServerLevel level, ChunkPos cp) {
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
            level.setChunkForced(cp.x() + x, cp.z() + z, true);
            level.getChunk(cp.x() + x, cp.z() + z);
        }
    }

    private static Properties properties(boolean flat) {
        Properties props = new Properties();
        // Other lanes may already be using Minecraft's default port.
        props.setProperty("server-ip", "127.0.0.1");
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            props.setProperty("server-port", Integer.toString(socket.getLocalPort()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        props.setProperty("pause-when-empty-seconds", "-1");
        props.setProperty("level-name", "outpost-test-" + UUID.randomUUID());
        props.setProperty("level-seed", SEED);
        props.setProperty("level-type", flat ? "minecraft:flat" : "minecraft:normal");
        if (flat) props.setProperty("generator-settings", """
                {"structure_overrides":["minecraft:pillager_outposts"],"biome":"minecraft:plains",
                 "layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":62},
                 {"block":"minecraft:grass_block","height":1}]}
                """);
        props.setProperty("view-distance", "5");
        props.setProperty("simulation-distance", "5");
        props.setProperty("difficulty", "normal");
        return props;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private long run(ServerLevel level) {
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) level.getChunk(x, z);
        check(OutpostUpgrade.upgrade(level, new ChunkPos(0, 0), true).startsWith("Deferred"), "ordinary chunk");
        var manager = level.getStructureManager();
        var sites = OutpostSites.get(level);
        for (int v = 0; v <= 4; v++) {
            var r = Rotation.values()[v % 4];
            var origin = new BlockPos(0, v == 4 ? -61 : v == 0 ? 162 : -30 + v * 48, 0).subtract(new BlockPos(24, 0, 24).rotate(r));
            var site = sites.register(level, origin, r, v, false);
            var id = Reference.id("outpost/" + (v == 0 ? "yard_v1" : "upgrade/yard_" + Outposts.variantName(v)));
            var base = v == 4 ? site.at(-16, 0, -32) : origin;
            manager.get(id).orElseThrow().placeInWorld(level, base, base,
                    new StructurePlaceSettings().setRotation(r), level.getRandom(), Block.UPDATE_CLIENTS);
            var c = new OutpostUpgrade.Candidate(site, null, null);
            var jobs = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs;
            var job = new OutpostRepairData.Job(origin);
            job.lost = true;
            jobs.put(origin, job);
            check(OutpostUpgrade.inspect(level, c, true).startsWith("Deferred") && job.lost, "defeated");
            jobs.remove(origin);
            if (v == Outposts.AIRFIELD) {
                var player = level.players().getFirst();
                player.teleportTo(.5, -60, .5);
                check(OutpostUpgrade.inspect(level, c, true).contains("occupied") && site.layoutVersion == 0,
                        "occupied ground");
                player.teleportTo(65.5, -60, .5);
            }
            String result = OutpostUpgrade.inspect(level, c, false);
            check(result.startsWith("Ready"), v + " preview " + result);
            if (v == Outposts.AIRFIELD) {
                var pos = base.offset(77, 2, 7);
                var barrel = (net.minecraft.world.level.block.entity.BarrelBlockEntity) level.getBlockEntity(pos);
                barrel.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND));
                check(OutpostUpgrade.inspect(level, c, false).startsWith("Deferred")
                        && OutpostUpgrade.inspect(level, c, true).startsWith("Deferred")
                        && level.getBlockEntity(pos) == barrel && !barrel.isEmpty() && site.layoutVersion == 0, "filled barrel");
                barrel.clearContent();
            }
            if (v == 0) {
                for (var detector : BlockPos.betweenClosed(origin, site.at(47, 24, 47))) {
                    var expected = level.getBlockState(detector);
                    if (!expected.is(Blocks.DAYLIGHT_DETECTOR)) continue;
                    var inverted = expected.cycle(DaylightDetectorBlock.INVERTED);
                    level.setBlock(detector, inverted, Block.UPDATE_CLIENTS);
                    check(OutpostUpgrade.inspect(level, c, false).startsWith("Deferred")
                            && level.getBlockState(detector) == inverted && site.layoutVersion == 0, "modified detector");
                    level.setBlock(detector, expected, Block.UPDATE_CLIENTS);
                    break;
                }
            }
            var p = site.at(20, 1, 47);
            var before = level.getBlockState(p);
            level.setBlock(p, Blocks.DIAMOND_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            check(OutpostUpgrade.inspect(level, c, true).startsWith("Deferred"), "protected");
            level.setBlock(p, before, Block.UPDATE_CLIENTS);
            if (v == Outposts.AIRFIELD) continue;
            if (v == 1) {
                var journal = new OutpostUpgradePlan(level, c);
                try {
                    check(journal.run(false).startsWith("Ready"), "legacy pre-write");
                    journal.save();
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
            result = OutpostUpgrade.inspect(level, c, true);
            if (v == 1) check(result.contains("resume from intact original"), "legacy resume " + result);
            check(result.startsWith("Upgraded"), v + " " + result);
            check(level.getBlockState(site.at(17, 1, 47)).is(Blocks.BELL), "bell");
            var codec = OutpostSites.Site.CODEC;
            var restored = codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, site).getOrThrow()).getOrThrow();
            check(OutpostUpgrade.inspect(level, new OutpostUpgrade.Candidate(restored, null, null), true)
                    .startsWith("Already"), "repeat after codec");
        }
        var tower = new BlockPos(185, -62, -7);
        for (var p : BlockPos.betweenClosed(129, -61, -63, 255, -61, 63)) {
            level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(p.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        var element = level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                .getValue(Identifier.withDefaultNamespace("pillager_outpost/towers")).getTemplates().getFirst().getFirst();
        var bounds = element.getBoundingBox(manager, tower, Rotation.NONE);
        check(element.place(manager, level, level.structureManager(), level.getChunkSource().getGenerator(),
                tower, tower, Rotation.NONE, bounds, level.getRandom(), JigsawStructure.DEFAULT_LIQUID_SETTINGS,
                false), "vanilla tower pool");
        var piece = new PoolElementStructurePiece(manager, element, tower, 1, Rotation.NONE,
                element.getBoundingBox(manager, tower, Rotation.NONE), JigsawStructure.DEFAULT_LIQUID_SETTINGS);
        var structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValue(BuiltinStructures.PILLAGER_OUTPOST);
        var cp = ChunkPos.containing(tower);
        var start = new StructureStart(structure, cp, 0, new PiecesContainer(List.of(piece)));
        var codec = net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext.fromLevel(level);
        start = StructureStart.loadStaticStart(codec, start.createTag(codec, cp), level.getSeed());
        var marked = new StructureStart(structure, cp, 0, new PiecesContainer(List.of(piece)));
        ((OutpostGeneration.Marker)(Object) marked).jeg$markIntentionalVanilla();
        level.getChunkAt(tower).setStartForStructure(structure, marked);
        check(OutpostUpgrade.evaluate(level, cp, true).code() == OutpostUpgrade.Code.INTENTIONAL, "intentional vanilla");
        level.getChunkAt(tower).setStartForStructure(structure, start);
        var source = tower.offset(9, 14, 10);
        var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(source);
        var loot = chest.getLootTable();
        long seed = chest.getLootTableSeed();
        // A chest that was opened and still holds items is real storage. An emptied one is covered by Ruins.
        chest.setLootTable(null);
        chest.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND));
        check(OutpostUpgrade.evaluate(level, cp, true).code() == OutpostUpgrade.Code.PROTECTED
                && chest.getItem(0).is(net.minecraft.world.item.Items.DIAMOND), "opened loot with items");
        chest.removeItemNoUpdate(0);
        chest.setLootTable(loot);
        chest.setLootTableSeed(seed);
        var candidate = OutpostUpgrade.discover(level, level.getChunkAt(tower));
        var plan = new OutpostUpgradePlan(level, candidate);
        var chunk = level.getChunkAt(tower);
        var other = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValue(BuiltinStructures.MINESHAFT);
        var originalStarts = java.util.Map.copyOf(chunk.getAllStarts());
        var originalRefs = java.util.Map.copyOf(chunk.getAllReferences());
        var overlap = new StructureStart(other, cp, 0, new PiecesContainer(List.of(piece)));
        chunk.setStartForStructure(other, overlap);
        chunk.addReferenceForStructure(other, cp.pack());
        var blocked = OutpostUpgrade.evaluate(level, cp, true);
        check(blocked.code() == OutpostUpgrade.Code.PROTECTED && blocked.detail().contains("structure overlap")
                && chunk.getStartForStructure(other) == overlap && !java.nio.file.Files.exists(plan.backup),
                "unrelated structure " + blocked);
        chunk.setAllReferences(originalRefs);
        chunk.setAllStarts(originalStarts);
        var nearby = level.getServer().createCommandSourceStack().withPosition(tower.getCenter());
        try {
            check(nearby.dispatcher().execute("jeg outpost upgrade preview", nearby) == 1, "nearby preview");
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new AssertionError(e);
        }
        var pending = OutpostUpgrade.inspect(level, candidate, true, ignored -> false);
        check(pending.contains("unloaded entities") && !java.nio.file.Files.exists(plan.backup), "pending entities " + pending);
        try {
            var ready = plan.run(false);
            check(ready.startsWith("Ready"), "original " + ready);
            var pad = candidate.site().at(3, 0, 3);
            for (int width : new int[]{5, 1}) {
                var end = pad.offset(width - 1, 0, 4);
                if (width == 1) {
                    for (var p : BlockPos.betweenClosed(pad.offset(-4, 0, -2), pad.offset(-1, 0, 6))) {
                        level.setBlock(p, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(p.above(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
                for (var p : BlockPos.betweenClosed(pad, end)) {
                    level.setBlock(p, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(p.above(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
                var preview = OutpostUpgrade.evaluate(level, cp, false);
                check(preview.code() == OutpostUpgrade.Code.PROTECTED && preview.detail().contains("straight terrace")
                        && preview.equals(OutpostUpgrade.evaluate(level, cp, true)) && !java.nio.file.Files.exists(plan.backup)
                        && level.getBlockState(pad.above()).is(Blocks.GRASS_BLOCK), "below base " + width + " " + preview);
                org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE below base {}x5 {}", width, preview);
                for (var p : BlockPos.betweenClosed(width == 1 ? pad.offset(-4, 0, -2) : pad,
                        width == 1 ? pad.offset(0, 0, 6) : end)) {
                    level.setBlock(p, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(p.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
            var frame = new net.minecraft.world.entity.decoration.ItemFrame(level, source.above(), net.minecraft.core.Direction.UP);
            check(level.addFreshEntity(frame), "frame spawn");
            var occupied = OutpostUpgrade.evaluate(level, cp, true);
            check(occupied.detail().contains("occupied") && level.getBlockEntity(source) == chest, "frame support " + occupied);
            frame.discard();
            plan.save();
            var bytes = java.nio.file.Files.readAllBytes(plan.backup);
            var resumed = OutpostUpgrade.evaluate(level, cp, false);
            check(resumed.code() == OutpostUpgrade.Code.READY && resumed.detail().contains("resume"), "before " + resumed);
            var bell = candidate.site().at(17, 1, 47);
            var original = level.getBlockState(bell);
            level.setBlock(bell, Blocks.BELL.defaultBlockState(), Block.UPDATE_CLIENTS);
            conflict(level, cp, bell);
            level.setBlock(bell, original, Block.UPDATE_CLIENTS);
            plan.writeBlocks();
            var expected = level.getBlockState(bell);
            level.setBlock(bell, Blocks.DIAMOND_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            conflict(level, cp, bell);
            level.setBlock(bell, expected, Block.UPDATE_CLIENTS);
            var after = OutpostUpgrade.evaluate(level, cp, false);
            check(after.detail().contains("registration only") && !sites.all.containsKey(candidate.site().origin), "after " + after);
            check(java.util.Arrays.equals(bytes, java.nio.file.Files.readAllBytes(plan.backup)), "backup changed");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        check(loot != null, "original loot");
        return seed;
    }

    private static void recover(ServerLevel level, long seed) {
        var sites = OutpostSites.get(level);
        var tower = new BlockPos(185, -62, -7);
        var cp = ChunkPos.containing(tower);
        var source = tower.offset(9, 14, 10);
        int count = sites.all.size();
        var result = OutpostUpgrade.upgrade(level, cp, true);
        check(result.contains("recover registration only"), "reopened vanilla " + result);
        var converted = sites.all.get(new BlockPos(168, -62, -24));
        var moved = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(converted.at(25, 16, 6));
        check(moved.getLootTable() != null && moved.getLootTable().identifier().toString().equals("minecraft:chests/pillager_outpost")
                && moved.getLootTableSeed() == seed
                && !level.getBlockState(source).is(Blocks.CHEST), "single preserved loot table");
        check(OutpostUpgrade.upgrade(level, cp, true).startsWith("Already") && sites.all.size() == count + 1
                && converted.assets.isEmpty() && level.getBlockEntity(converted.at(25, 16, 6)) == moved, "vanilla repeat");
        org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("UPGRADE pending entities, frame, reopened recovery and loot passed");
    }

    private static void conflict(ServerLevel level, ChunkPos cp, BlockPos pos) {
        var state = level.getBlockState(pos);
        var result = OutpostUpgrade.evaluate(level, cp, true);
        check(result.code() == OutpostUpgrade.Code.ERROR && result.detail().contains("mixed or modified")
                && state == level.getBlockState(pos), "unsafe recovery " + result);
    }
}
