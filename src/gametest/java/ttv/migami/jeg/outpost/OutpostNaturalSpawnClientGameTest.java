package ttv.migami.jeg.outpost;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;

public final class OutpostNaturalSpawnClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        TestWorldSave save;
        try (var world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            var server = world.getServer();
            server.runCommand("difficulty normal");
            server.runOnServer(s -> exercise(s.overworld()));
        }
        try (var world = save.open()) {
            var server = world.getServer();
            server.runCommand("difficulty normal");
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin(4));
                check(site != null && OutpostRepair.get(level).defeated(site), "saved airfield defeat");
                var edge = site.at(-16, 1, -32);
                level.getChunkAt(edge);
                check(!level.hasChunkAt(site.center), "centre already loaded");
                check(allowed(level, edge, EntitySpawnReason.PATROL), "reloaded ground control");
                check(!natural(level, edge), "reloaded airfield");
                check(!level.hasChunkAt(site.center), "spawn check loaded the centre");
            });
            server.runCommand("difficulty peaceful");
            server.runOnServer(s -> check(!natural(s.overworld(), origin(0).above()), "peaceful"));
        }
        System.out.println("OUTPOST NATURAL SPAWN PASS four yards, vanilla, reasons, reload, unloaded centre, peaceful");
    }

    private static BlockPos origin(int variant) {
        return new BlockPos(-128 + variant * 128, 180, -1024);
    }

    private static void exercise(ServerLevel level) {
        var sites = OutpostSites.get(level);
        var data = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE);
        var vanilla = origin(0).offset(24, 1, 24);
        level.setBlock(vanilla.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        check(natural(level, vanilla), "unregistered");
        for (int variant = 0; variant <= Outposts.AIRFIELD; variant++) {
            var rotation = Rotation.values()[Math.max(0, variant - 1)];
            var site = sites.register(level, origin(variant), rotation, variant, false);
            var edge = variant == Outposts.AIRFIELD ? site.at(-16, 1, -32) : site.origin.above();
            var outside = edge.subtract(new BlockPos(1, 0, 0).rotate(rotation));
            var far = site.at(variant == Outposts.AIRFIELD ? 63 : 47, 1, 47);
            for (var pos : new BlockPos[]{edge, outside, far}) {
                level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                check(natural(level, pos), "operational " + pos);
            }
            var job = data.jobs.computeIfAbsent(site.origin, OutpostRepairData.Job::new);
            job.lost = true;
            data.setDirty();
            check(natural(level, edge) == (variant == 0), "near edge " + variant);
            check(natural(level, far) == (variant == 0), "far edge " + variant);
            check(natural(level, outside), "outside " + variant);
            for (var reason : new EntitySpawnReason[]{EntitySpawnReason.PATROL, EntitySpawnReason.EVENT,
                    EntitySpawnReason.COMMAND, EntitySpawnReason.STRUCTURE, EntitySpawnReason.REINFORCEMENT}) {
                check(allowed(level, edge, reason), "blocked " + reason);
            }
            check(SpawnPlacements.checkSpawnRules(EntityType.IRON_GOLEM, level, EntitySpawnReason.NATURAL,
                    edge, level.getRandom()), "non-pillager");
            if (variant == 1) {
                job.lost = false;
                check(natural(level, edge), "reactivated field");
            }
        }
        check(natural(level, vanilla), "vanilla beside defeated sites");
        check(natural(level, origin(1).above()), "operational neighbour");
    }

    private static boolean natural(ServerLevel level, BlockPos pos) {
        return allowed(level, pos, EntitySpawnReason.NATURAL);
    }

    private static boolean allowed(ServerLevel level, BlockPos pos, EntitySpawnReason reason) {
        return SpawnPlacements.checkSpawnRules(EntityType.PILLAGER, level, reason, pos, level.getRandom());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
