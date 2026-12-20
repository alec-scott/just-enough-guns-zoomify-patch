package ttv.migami.jeg.outpost;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;

public final class OutpostBuilderClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("time set noon");
            server.runCommand("weather clear");
            var origin = new BlockPos(-24, 80, -52);
            server.runOnServer(s -> {
                var level = s.overworld();
                for (var p : BlockPos.betweenClosed(-12,79,-8,12,79,12))
                    level.setBlock(p, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (var p : BlockPos.betweenClosed(-2,90,-47,2,90,-43))
                    level.setBlock(p, Blocks.SMOOTH_STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                OutpostSites.get(level).register(level, origin, Rotation.NONE, 1, false);
                for (var p : BlockPos.betweenClosed(-4,80,0,4,83,0))
                    level.setBlock(p, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            });
            server.runCommand("tp @a 0.5 80 8.5 180 0");
            context.waitTicks(40);
            long deadline = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin);
                site.lostAssets.put(java.util.UUID.randomUUID(), false);
                for (int y=83; y>=80; y--) for (int x=-4; x<=4; x++)
                    level.removeBlock(new BlockPos(x,y,0), false);
                var job = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs.get(origin);
                if (job.damage.size()!=36) throw new AssertionError("capture " + job.damage.size());
                site.alertUntil = site.attackedUntil = job.resume = 0;
                if (site.replaceAfter != level.getGameTime() + 6000) throw new AssertionError("loss deadline");
                return site.replaceAfter;
            });
            var positions = new java.util.HashSet<BlockPos>();
            int[] count = new int[4];
            for (int i=0;i<56;i++) {
                context.waitTicks(2);
                context.runOnClient(mc -> {
                    for (var e : mc.level.entitiesForRendering()) {
                        if (e instanceof Pillager p && p.hasCustomName() && p.getName().getString().equals("Outpost Builder")) {
                            positions.add(p.blockPosition());
                            count[0]++;
                            if (p.swinging) count[1]++;
                        }
                    }
                });
                if (i==2 || i==6 || i==11 || i==17 || i==23 || i==32) {
                    context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
                    context.takeScreenshot("builder_" + i);
                }
            }
            server.runOnServer(s -> {
                var level = s.overworld();
                for (var p : BlockPos.betweenClosed(-4,80,0,4,83,0))
                    if (level.getBlockState(p).is(Blocks.STONE)) count[2]++;
                if (OutpostSites.get(level).all.get(origin).replaceAfter != deadline)
                    throw new AssertionError("automatic repair restarted replacement timer");
                for (var e : level.getAllEntities()) if (e instanceof Pillager) count[3]++;
            });
            context.runOnClient(mc -> {
                for (var e : mc.level.entitiesForRendering())
                    if (e instanceof Pillager) throw new AssertionError("stale worker");
            });
            System.out.println("BUILDER sightings, swinging, placed, server pillagers " + java.util.Arrays.toString(count)
                    + " positions=" + positions.size());
            if (positions.size()<3 || count[1]<2 || count[2]!=36 || count[3]!=0) throw new AssertionError("builder");
        }
    }
}
