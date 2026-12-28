package ttv.migami.jeg.outpost;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pools.*;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.permissions.PermissionSet;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

public final class OutpostUpgradeAllClientGameTest implements FabricClientGameTest {
    private static final String PREFIX = "jeg outpost upgrade all ";

    private static final class Monitor {
        ServerLevel watched;
        long start, longest;
        int generated;

        Monitor() {
            ServerTickEvents.START_LEVEL_TICK.register(level -> {
                if (level == watched) start = System.nanoTime();
            });
            ServerTickEvents.END_LEVEL_TICK.register(level -> {
                if (level == watched && start != 0) longest = Math.max(longest, System.nanoTime() - start);
            });
            ServerChunkEvents.CHUNK_LOAD.register((level, chunk, fresh) -> {
                if (level == watched && fresh) generated++;
            });
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static int execute(CommandSourceStack source, String command) {
        try {
            return source.dispatcher().execute(command, source);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            return -1;
        }
    }

    private static void fixture(ServerLevel level, int x) {
        if (x == -15) {
            var origin = new BlockPos(x * 16 - 24, 100, 168);
            OutpostSites.get(level).register(level, origin, Rotation.NONE, 0, false);
            var template = level.getStructureManager().get(ttv.migami.jeg.Reference.id("outpost/yard_v1")).orElseThrow();
            check(template.placeInWorld(level, origin, origin,
                    new net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings(),
                    level.getRandom(), Block.UPDATE_CLIENTS), "legacy fixture");
            OutpostSites.get(level).register(level, new BlockPos(144000, 100, 128000), Rotation.NONE, 0, false);
            return;
        }
        var tower = new BlockPos(x * 16 + 9, -62, 201);
        var f = OutpostUpgradeClientGameTest.Ruins.place(level, tower, x == 80);
        var cp = f.cp();
        if (x == 80) {
            check(!OutpostUpgrade.queue(level, cp), "queued marked vanilla");
            check(execute(level.getServer().createCommandSourceStack().withPosition(tower.getCenter()),
                    "jeg outpost upgrade") == 0, "nearby marked vanilla");
        }
        var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(f.source());
        if (x == -40) {
            // Opened chest that still holds items: real storage, must stay protected.
            chest.setLootTable(null);
            chest.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND));
        } else if (x == 120) {
            // Emptied chest with no loot table: eligible, and no loot may be invented.
            chest.setLootTable(null);
        } else if (x == -120) {
            OutpostUpgradeClientGameTest.Ruins.destroy(level, f);
        } else if (x == 160) {
            OutpostUpgradeClientGameTest.Ruins.destroy(level, f);
            var corner = tower.offset(4, 1, 4);
            for (var p : BlockPos.betweenClosed(corner, corner.offset(4, 3, 4))) {
                boolean wall = p.getX() == corner.getX() || p.getX() == corner.getX() + 4
                        || p.getZ() == corner.getZ() || p.getZ() == corner.getZ() + 4;
                level.setBlock(p, wall ? Blocks.STONE_BRICKS.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            level.setBlock(corner.offset(2, 0, 2), Blocks.HOPPER.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    /** Chest state at the end of a sweep, read straight from the saved world. */
    private static void verifyChests(ServerLevel level, String action) {
        var loot = "minecraft:chests/pillager_outpost";
        for (int x : List.of(40, 120, -120, -40, 160)) {
            var tower = new BlockPos(x * 16 + 9, -62, 201);
            var origin = tower.offset(-17, 0, -17);
            var sites = OutpostSites.get(level).all;
            boolean converted = !action.equals("resume") && (x == 40 || x == 120 || x == -120);
            check(sites.containsKey(origin) == converted, action + " registration at " + x);
            var source = level.getBlockEntity(tower.offset(9, 14, 10));
            var target = level.getBlockEntity(origin.offset(25, 16, 6));
            if (!converted) {
                check(!(target instanceof net.minecraft.world.level.block.entity.ChestBlockEntity)
                        || level.getBlockState(origin.offset(25, 16, 6)).isAir(), action + " untouched target " + x);
                if (x == -40) {
                    var chest = (net.minecraft.world.level.block.entity.ChestBlockEntity) source;
                    check(chest != null && chest.getItem(0).is(net.minecraft.world.item.Items.DIAMOND), "items wiped at " + x);
                }
                if (x == 160) check(level.getBlockState(tower.offset(6, 1, 6)).is(Blocks.HOPPER), "player build changed");
                continue;
            }
            var tag = target == null ? null : target.saveWithoutMetadata(level.registryAccess());
            if (x == 40) check(tag != null && loot.equals(tag.getStringOr("LootTable", "")) && tag.getListOrEmpty("Items").isEmpty(),
                    action + " unopened loot at " + x + " " + tag);
            else check(tag == null || !tag.contains("LootTable") && tag.getListOrEmpty("Items").isEmpty(),
                    action + " invented loot at " + x + " " + tag);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        var monitor = new Monitor();
        net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
        try (var world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            var server = world.getServer();
            server.runCommand("difficulty peaceful");
            server.runOnServer(s -> {
                var source = s.createCommandSourceStack();
                check(execute(source.withPermission(PermissionSet.NO_PERMISSIONS), PREFIX + "apply") == -1, "permissions");
                check(execute(source.withLevel(s.getLevel(net.minecraft.world.level.Level.NETHER)), PREFIX + "apply") == 0, "dimension");
                var packs = s.getPackRepository();
                var selected = List.copyOf(packs.getSelectedIds());
                try {
                    packs.setSelected(selected.stream().filter(id -> !id.equals("jeg:outposts")).toList());
                    check(execute(source, PREFIX + "preview") == 0, "pack disabled");
                } finally {
                    packs.setSelected(selected);
                }
                s.overworld().getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RANDOM_TICK_SPEED, 0, s);
            });
            for (int x : List.of(40, -40, 80, -15, 120, -120, 160)) {
                for (int i = -4; i <= 4; i++) {
                    int row = x + i;
                    server.runOnServer(s -> {
                        for (int z = 8; z <= 16; z++) s.overworld().getChunk(row, z);
                    });
                }
                server.runOnServer(s -> fixture(s.overworld(), x));
            }
        }
        try (var world = save.open()) {
            var server = world.getServer();
            server.runOnServer(s -> {
                check(s.overworld().getChunkSource().getChunkNow(40, 12) == null, "fixture already loaded");
                var missing = new ChunkPos(-9000, 8000);
                var structure = s.overworld().registryAccess().lookupOrThrow(Registries.STRUCTURE)
                        .getValue(BuiltinStructures.PILLAGER_OUTPOST);
                check(OutpostUpgrade.referenced(s.overworld(), missing, structure) == null, "unexpected reference");
                check(execute(s.createCommandSourceStack(), PREFIX + "preview") == 1, "start before cancel");
                check(execute(s.createCommandSourceStack(), PREFIX + "cancel") == 1, "cancel");
                check(execute(s.createCommandSourceStack(), PREFIX + "resume") == 0, "cancel resumed");
                check(execute(s.createCommandSourceStack(), PREFIX + "preview") == 1, "preview");
                check(execute(s.createCommandSourceStack(), PREFIX + "apply") == 0, "overlap");
            });
            context.waitTicks(20);
            server.runCommand(PREFIX + "pause");
            var progress = server.computeOnServer(s -> OutpostWorldScan.get(s.overworld()).status(1));
            check(progress.contains("SCAN paused"), progress);
        }
        try (var world = save.open()) {
            var server = world.getServer();
            check(server.computeOnServer(s -> OutpostWorldScan.get(s.overworld()).status(1)).contains("SCAN paused"), "restart");
            server.runOnServer(s -> {
                s.getPlayerList().setViewDistance(2);
                s.getPlayerList().setSimulationDistance(2);
                s.overworld().players().getFirst().teleportTo(550.5, -60, 208.5);
            });
            context.waitTicks(30);
            check(server.computeOnServer(s -> !s.overworld().getChunkSource().hasChunk(42, 12)), "player loads entire site");
            for (String action : List.of("resume", "apply", "preview")) {
                server.runOnServer(s -> {
                    monitor.watched = s.overworld();
                    monitor.start = monitor.longest = 0;
                    monitor.generated = 0;
                });
                server.runCommand(PREFIX + action);
                String status = "";
                for (int i = 0; i < 400; i++) {
                    context.waitTicks(5);
                    status = server.computeOnServer(s -> OutpostWorldScan.get(s.overworld()).status(1));
                    if (status.contains("DONE")) break;
                }
                org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("SWEEP {} {}", action, status);
                if (action.equals("resume")) {
                    check(status.contains("DONE"), status);
                    long done = server.computeOnServer(s -> s.overworld().getGameTime());
                    long elapsed = 0;
                    for (int i = 0; i < 120 && elapsed < 60; i++) {
                        context.waitTicks(5);
                        elapsed = server.computeOnServer(s -> s.overworld().getGameTime()) - done;
                    }
                    org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("SWEEP post-preview server ticks {}", elapsed);
                    check(elapsed >= 60, "server advanced only " + elapsed + " ticks");
                    server.runOnServer(s -> {
                        var level = s.overworld();
                        check(!level.getChunkSource().hasChunk(42, 12), "ticket still active");
                        check(level.players().getFirst().blockPosition().closerThan(new BlockPos(656, -61, 208), 112),
                                "player left automatic visit range");
                        check(OutpostSites.get(level).all.size() == 2 && OutpostSites.get(level).all.values().stream()
                                .allMatch(site -> site.layoutVersion == 0), "delayed visit after preview");
                    });
                }
                // Ruined, emptied and intact towers convert. Items in a chest and a player build stay protected.
                check(status.contains("DONE") && status.contains("PROTECTED=2") && status.contains("INTENTIONAL=1")
                        && status.contains("UNLOADED=1")
                        && status.contains(switch (action) {
                            case "resume" -> "READY=4";
                            case "apply" -> "UPGRADED=4";
                            default -> "CURRENT=4";
                        }), status);
                server.runOnServer(s -> {
                    var level = s.overworld();
                    monitor.watched = null;
                    org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("SWEEP {} max level tick {} ms, generated {}",
                            action, monitor.longest / 1_000_000, monitor.generated);
                    check(monitor.generated == 0, "generated chunks during sweep");
                    check(!OutpostWorldScan.regionExists(level, new ChunkPos(-9000, 8000)), "created reference region");
                    check(!OutpostWorldScan.get(level).hasTicket(), "ticket leaked");
                    check(!OutpostWorldScan.regionExists(level, new ChunkPos(9001, 8001)), "created missing site region");
                    check(OutpostSites.get(level).all.size() == (action.equals("resume") ? 2 : 5), "duplicate conversion");
                    verifyChests(level, action);
                });
            }
        }
    }
}
