package ttv.migami.jeg.outpost;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Properties;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;

public final class OutpostGenerationClientGameTest implements FabricClientGameTest {
    private static final String PACK = "jeg:outposts";
    private static final String SEED = "481924";

    @Override
    public void runTest(ClientGameTestContext context) {
        decisions();
        var control = new Snapshot[1];
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> ui.setSeed(SEED)).create()) {
            world.getServer().runOnServer(s -> {
                var level = s.overworld();
                check(Outposts.enabled(level), "Missing default pack");
                var vanilla = verify(level, BlockPos.ZERO, true, false);
                control[0] = vanilla;
                check(OutpostSites.get(level).all.isEmpty(), "Vanilla registration");
                verify(level, new BlockPos(5744, 64, -1168), false, true);
                LoggerFactory.getLogger("jeg-gametest").info("GENERATION enabled and reload passed");
            });
        }
        // A dedicated start reloads worldgen registries from the saved pack selection.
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
        }).createServer(properties())) {
            server.runOnServer(s -> {
                ServerLevel level = s.overworld();
                check(s.getPackRepository().getAvailableIds().contains(PACK), "Pack not registered");
                check(!Outposts.enabled(level), "Explicit opt-out ignored");
                check(verify(level, BlockPos.ZERO, false, false).equals(control[0]), "Vanilla start changed");
                check(OutpostSites.get(level).all.isEmpty(), "Disabled registration");
                LoggerFactory.getLogger("jeg-gametest").info("GENERATION disabled and exact match passed");
            });
        }
        context.runOnClient(mc -> {
            if (mc.screen instanceof net.minecraft.client.gui.screens.worldselection.CreateWorldScreen)
                mc.setScreen(new net.minecraft.client.gui.screens.TitleScreen());
        });
    }

    private record Snapshot(CompoundTag generated, CompoundTag reloaded) {}

    private static Snapshot verify(ServerLevel level, BlockPos query, boolean keep, boolean yard) {
        var key = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.PILLAGER_OUTPOST);
        var found = level.getChunkSource().getGenerator().findNearestMapStructure(level, HolderSet.direct(key), query, 100, false);
        check(found != null, "No outpost");
        var chunk = level.getChunkAt(found.getFirst());
        var mask = new net.minecraft.world.level.chunk.CarvingMask(chunk.getHeight(), chunk.getMinY());
        check(OutpostGeneration.guardFootings(mask, level.structureManager(), chunk) == mask, "non-cliff carving changed");
        var start = chunk.getStartForStructure(key.value());
        check(start != null && start.isValid(), "Missing natural start");
        var piece = (PoolElementStructurePiece) start.getPieces().getFirst();
        var id = ((SinglePoolElement) piece.getElement()).getTemplateLocation();
        var codec = net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext.fromLevel(level);
        var tag = start.createTag(codec, start.getChunkPos());
        LoggerFactory.getLogger("jeg-gametest").info("GENERATION {} {} pieces={} marker={}", start.getChunkPos(), id,
                start.getPieces().size(), OutpostGeneration.isIntentionalVanilla(start));
        check(OutpostGeneration.isIntentionalVanilla(start) == keep, "Wrong marker");
        if (keep) {
            check(OutpostUpgrade.evaluate(level, start.getChunkPos(), false).code() == OutpostUpgrade.Code.INTENTIONAL,
                    "Upgrade did not respect marker");
            check(!OutpostUpgrade.queue(level, start.getChunkPos()), "Visit queued an intentional vanilla tower");
        }
        var copy = net.minecraft.world.level.levelgen.structure.StructureStart.loadStaticStart(codec, tag, level.getSeed());
        check(copy != null && copy.isValid() && copy.getPieces().size() == start.getPieces().size(), "Lost pieces");
        check(OutpostGeneration.isIntentionalVanilla(copy) == keep, "Lost marker");
        var saved = copy.createTag(codec, copy.getChunkPos());
        if (keep) {
            chunk.setStartForStructure(key.value(), copy);
            check(OutpostUpgrade.evaluate(level, copy.getChunkPos(), false).code() == OutpostUpgrade.Code.INTENTIONAL
                    && !OutpostUpgrade.queue(level, copy.getChunkPos()), "Reloaded tower eligible for upgrade");
            LoggerFactory.getLogger("jeg-gametest").info("GENERATION reloaded upgrade and visit skipped");
        }
        check(tag.getBooleanOr("jeg:intentional_vanilla", false) == keep
                && saved.getBooleanOr("jeg:intentional_vanilla", false) == keep, "Marker serialization");
        LoggerFactory.getLogger("jeg-gametest").info("GENERATION reload {} pieces={} marker={} identical={}",
                copy.getChunkPos(), copy.getPieces().size(), OutpostGeneration.isIntentionalVanilla(copy), saved.equals(tag));
        var before = tag.getListOrEmpty("Children");
        var after = saved.getListOrEmpty("Children");
        for (int i = 0; i < before.size(); i++) {
            var a = (CompoundTag) before.get(i);
            var b = (CompoundTag) after.get(i);
            var fields = new java.util.TreeSet<>(a.keySet());
            fields.addAll(b.keySet());
            fields.removeIf(k -> java.util.Objects.equals(a.get(k), b.get(k)));
            if (!fields.isEmpty()) LoggerFactory.getLogger("jeg-gametest").info("GENERATION Children[{}] changed {}", i, fields);
        }
        tag.remove("jeg:intentional_vanilla");
        saved.remove("jeg:intentional_vanilla");
        if (yard) {
            var origin = id.equals(Reference.id("outpost/v3/regional/yard_airfield"))
                    ? piece.getPosition().offset(new BlockPos(16, 0, 32).rotate(piece.getRotation())) : piece.getPosition();
            var site = OutpostSites.get(level).all.get(origin);
            check(site != null && site.variant > 0 && site.profile.version() == 3 && site.rotation == piece.getRotation()
                    && id.equals(Reference.id("outpost/v3/regional/yard_" + Outposts.variantName(site.variant))), "Missing yard");
        } else {
            check(id.toString().equals("minecraft:pillager_outpost/base_plate") && start.getPieces().size() > 1, "Lost tower");
        }
        return new Snapshot(tag, saved);
    }

    private static void decisions() {
        int[][] counts = new int[4][5];
        for (int i = 0; i < 100000; i++) {
            long seed = i % 101;
            int x = i - 50000, z = 2000 - 13 * i;
            boolean keep = OutpostGeneration.vanilla(seed, x, z);
            check(keep == OutpostGeneration.vanilla(seed, x, z), "Unstable branch");
            long hash = OutpostGeneration.site(seed, x * 16 + 7, z * 16 + 7);
            for (int r = 0; r < counts.length; r++) {
                var region = r == 0 ? OutpostRegion.DESERT : OutpostRegion.SNOW;
                int relief = r == 2 ? 18 : 3;
                int v = OutpostGeneration.choose(hash, region, 5, relief, r != 3);
                check(v == OutpostGeneration.choose(hash, region, 5, relief, r != 3), "Unstable yard");
                counts[r][keep ? 0 : v]++;
            }
        }
        LoggerFactory.getLogger("jeg-gametest").info("GENERATION desert snow rugged wet {}", java.util.Arrays.deepToString(counts));
        check(counts[0][0] > 9600 && counts[0][0] < 10400 && counts[0][4] > 20000 && counts[0][2] > counts[1][2]
                && counts[1][1] > counts[0][1] && counts[2][3] > 60000 && counts[2][4] == 0 && counts[3][4] == 0, "Distribution");
    }

    private static Properties properties() {
        Properties props = new Properties();
        // Other lanes may already be using Minecraft's default port.
        props.setProperty("server-ip", "127.0.0.1");
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            props.setProperty("server-port", Integer.toString(socket.getLocalPort()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        props.setProperty("level-name", "outpost-test-" + UUID.randomUUID());
        props.setProperty("level-seed", SEED);
        props.setProperty("level-type", "minecraft:normal");
        props.setProperty("view-distance", "5");
        props.setProperty("simulation-distance", "5");
        props.setProperty("difficulty", "normal");
        return props;
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            LoggerFactory.getLogger("jeg-gametest").error("GENERATION failed {}", message);
            throw new AssertionError(message);
        }
    }
}
