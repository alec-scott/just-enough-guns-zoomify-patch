package ttv.migami.jeg.outpost;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModEntities;

public final class CliffNetsClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("time set noon");
            String overhead = "tp @a 1047 195 1018 0 90";
            server.runCommand(overhead);
            context.waitTicks(30);
            server.runOnServer(s -> {
                var level = s.overworld();
                var origin = new BlockPos(1000, 110, 1000);
                for (int x = 0; x < 96; x++) {
                    for (int z = 0; z < 36; z++) {
                        int top = 26 + x / 12 - z / 4;
                        for (int y = 11; y <= top; y++) {
                            level.setBlock(origin.offset(x, y, z), (y == top ? Blocks.GRASS_BLOCK : Blocks.STONE)
                                    .defaultBlockState(), Block.UPDATE_CLIENTS);
                        }
                    }
                }
                var template = level.getStructureManager().get(Reference.id("outpost/v2/cliff/yard_cliff")).orElseThrow();
                if (!template.placeInWorld(level, origin, origin, new StructurePlaceSettings().setKnownShape(true),
                        level.getRandom(), Block.UPDATE_CLIENTS)) throw new AssertionError("placement");
                var site = OutpostSites.get(level).register(level, origin, Rotation.NONE, Outposts.CLIFF, true);
                site.staffed = site.expandedRoster = site.rosterChecked = true;
                site.decorPending = false;
            });
            await(context, 2);
            context.runOnClient(mc -> {
                var origin = new BlockPos(1000, 110, 1000);
                var signal = new CliffNetSignal.Site(origin, Rotation.NONE);
                if (loadedFootprints(mc.level) != 2) throw new AssertionError("missing terrain");
                CliffNets.receive(mc.level, signal);
                silentTicks(mc.level, 320);
                CliffNets.receive(mc.level, signal);
                silentTicks(mc.level, 600);
                CliffNets.maintain(mc.level);
                requireCount(0, "stale cleanup");
                CliffNets.receive(mc.level, signal);
                requireCount(2, "fresh signal");
                var rim = origin.offset(5, 0, 11);
                var lamps = new java.util.HashSet<BlockPos>();
                for (var pos : BlockPos.betweenClosed(rim.above(8), rim.offset(27, 8, 16))) {
                    if (mc.level.getBlockState(pos).is(Blocks.SEA_LANTERN)) lamps.add(pos.immutable());
                }
                for (var pos : lamps) mc.level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                CliffNets.receive(mc.level, signal);
                requireCount(1, "invalid anchors");
                for (var pos : lamps) mc.level.setBlock(pos, Blocks.SEA_LANTERN.defaultBlockState(), Block.UPDATE_CLIENTS);
                CliffNets.receive(mc.level, signal);
                requireCount(2, "repaired anchors");
                CliffNets.maintain(null);
                requireCount(0, "disconnect");
                CliffNets.receive(mc.level, signal);
                requireCount(2, "level restored");
                System.out.println("CliffNets simulated pause 320/320 both loaded, refreshed, stale 600/601, anchors and reset OK");
            });
            context.waitTicks(60);
            context.runOnClient(mc -> requireCount(2, "live render"));
            world.getClientLevel().waitForChunksRender();
            shot(context, "cliff_nets_overhead");
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(new BlockPos(1000, 110, 1000));
                for (var bay : OutpostHelicopter.pads(site)) {
                    var pad = site.at(bay.x(), 1, bay.z());
                    var heli = bay.key().equals("mi28") ? ModEntities.MI28.get().create(level, EntitySpawnReason.STRUCTURE)
                            : ModEntities.AH6.get().create(level, EntitySpawnReason.STRUCTURE);
                    if (heli == null || !level.canSeeSky(pad) || !OutpostHelicopter.clear(site, bay, heli, null))
                        throw new AssertionError("covered lane " + bay.key());
                    var blocker = pad.above(23);
                    level.setBlock(blocker, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    if (OutpostHelicopter.clear(site, bay, heli, null))
                        throw new AssertionError("ignored blocker " + bay.key());
                    level.removeBlock(blocker, false);
                    if (!OutpostHelicopter.clear(site, bay, heli, null))
                        throw new AssertionError("blocked after removal " + bay.key());
                }
            });
            System.out.println("CliffNets both flight lanes clear/stone blocked/clear");
            server.runCommand("tp @a 0 160 0");
            for (int i = 1; i <= 100; i++) {
                context.waitTicks(1);
                if (context.computeOnClient(mc -> loadedFootprints(mc.level)) == 0) {
                    // Chunk packets can run before the end-of-tick cleanup.
                    context.waitTicks(1);
                    context.runOnClient(mc -> requireCount(0, "first maintenance after unload"));
                    System.out.println("CliffNets both footprints missing chunks at tick " + i + ", nets 0 by next tick");
                    break;
                }
                if (i == 100) throw new AssertionError("net terrain still loaded");
            }
            server.runCommand("tp @a 1076 164 1001 0 56");
            await(context, 2);
            context.waitTicks(55);
            await(context, 2);
            world.getClientLevel().waitForChunksRender();
            shot(context, "cliff_nets_reload");
            context.runOnClient(mc -> mc.options.hideGui = false);
        }
    }

    private static void silentTicks(ClientLevel level, int ticks) {
        long predicted = level.getGameTime();
        try {
            for (int i = 1; i <= ticks; i++) {
                level.setTimeFromServer(predicted + i);
                CliffNets.maintain(level);
                requireCount(2, "silent client tick " + i);
            }
        } finally {
            level.setTimeFromServer(predicted);
        }
    }

    private static int loadedFootprints(ClientLevel level) {
        return loaded(level, 1005, 1011, 1032, 1027) + loaded(level, 1064, 1003, 1088, 1031);
    }

    private static int loaded(ClientLevel level, int x0, int z0, int x1, int z1) {
        for (int x = x0 / 16; x <= x1 / 16; x++) {
            for (int z = z0 / 16; z <= z1 / 16; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return 0;
            }
        }
        return 1;
    }

    private static void requireCount(int expected, String stage) {
        if (CliffNets.count() != expected)
            throw new AssertionError(stage + " expected " + expected + " nets, got " + CliffNets.count());
    }

    private static void await(ClientGameTestContext context, int expected) {
        for (int i = 0; i < 40; i++) {
            context.waitTicks(5);
            if (context.computeOnClient(mc -> CliffNets.count()) == expected) return;
        }
        throw new AssertionError("expected " + expected + " nets, got " + context.computeOnClient(mc -> CliffNets.count()));
    }

    private static void shot(ClientGameTestContext context, String name) {
        context.runOnClient(mc -> {
            mc.gui.getChat().clearMessages(true);
            mc.options.hideGui = true;
        });
        context.waitTicks(5);
        context.takeScreenshot(name);
    }
}
