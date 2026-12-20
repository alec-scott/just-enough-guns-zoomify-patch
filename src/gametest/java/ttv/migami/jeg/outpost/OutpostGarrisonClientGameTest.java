package ttv.migami.jeg.outpost;

import com.mojang.serialization.JsonOps;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostGarrisonClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("gamerule spawn_mobs true");
            server.runOnServer(s -> {
                var level = s.overworld();
                Site site = demo(level, 1, "field");
                check(site.homes.isEmpty() && !site.staffed && site.staffAttempts == 0, "Peaceful");
            });
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("difficulty normal");
            server.runOnServer(s -> {
                var level = s.overworld();
                Site site = OutpostSites.get(level).all.get(origin(1));
                OutpostGuards.staff(level, site);
                check(site.homes.isEmpty() && !site.staffed && site.staffAttempts == 0, "spawn_mobs false");
            });
            server.runCommand("gamerule spawn_mobs true");
            server.runOnServer(s -> {
                var level = s.overworld();
                verify(level, OutpostSites.get(level).all.get(origin(1)), 8);
                verify(level, demo(level, 2, "depot"), 8);
                verify(level, demo(level, 3, "highland"), 8);
                verify(level, demo(level, 4, "airfield"), 12);
                upgrade(level, 1);
                upgrade(level, 4);
                spare(level);
            });
            LoggerFactory.getLogger("jeg-gametest").info("GARRISON PASS field=8 depot=8 highland=8 airfield=12 "
                    + "Peaceful=0 spawn_mobs_off=0 saved rosters 4->8 and 8->12 once, built-over post staffed beside it");
        }
    }

    private static BlockPos origin(int variant) {
        return new BlockPos(-24, -45 + 100 * (variant - 1), -64);
    }

    private static Site demo(ServerLevel level, int variant, String name) {
        var core = origin(variant);
        var feet = core.offset(24, 1, 64);
        // Separate grass layers keep the demo footprints free of ambient entities.
        for (int x = -3; x <= 2; x++)
            for (int z = -6; z <= 0; z++) level.getChunk(x, z);
        for (var pos : BlockPos.betweenClosed(core.offset(-16, 0, -32), core.offset(63, 0, 47)))
            level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(feet.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        var player = level.players().getFirst();
        player.teleportTo(feet.getX() + .5, feet.getY(), feet.getZ() + .5);
        player.setOnGround(true);
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withEntity(player),
                "jeg outpost demo " + name);
        var site = OutpostSites.get(level).all.get(core);
        check(site != null && site.variant == variant, "demo " + name);
        return site;
    }

    private static void verify(ServerLevel level, Site site, int count) {
        OutpostGuards.staff(level, site);
        check(site.staffed && site.expandedRoster && site.homes.size() == count
                && new HashSet<>(site.homes.values()).size() == count, "variant " + site.variant + " " + site.homes);
        for (var id : site.homes.keySet())
            check(level.getEntity(id) instanceof Pillager guard && guard.isAlive() && guard.isPersistenceRequired()
                    && guard.entityTags().contains("jeg_outpost_guard"), "guard " + id);
    }

    private static void upgrade(ServerLevel level, int variant) {
        Site old = new Site(origin(variant).above(26), Rotation.NONE, Map.of(), true, 0, 0, variant, Map.of());
        for (var home : OutpostSites.get(level).all.get(origin(variant)).homes.values()) {
            var pos = home.above(26);
            level.setBlock(pos.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            int x = pos.getX() - old.origin.getX();
            if (x != 11 && x != 37) old.homes.put(UUID.randomUUID(), pos);
        }
        int original = variant == 1 ? 4 : 8;
        check(old.homes.size() == original, "old roster");
        Site loaded = reload(old);
        OutpostGuards.staff(level, loaded);
        check(loaded.homes.size() == original + 4 && loaded.homes.entrySet().containsAll(old.homes.entrySet())
                && loaded.expandedRoster, "missing original guards replaced");
        Site again = reload(loaded);
        OutpostGuards.staff(level, again);
        check(again.homes.equals(loaded.homes) && again.staffAttempts == 1, "repeated top-up");
    }

    /** A post built over still gets its guard: on a spare spot beside it, from the third staffing attempt. */
    private static void spare(ServerLevel level) {
        Site site = new Site(origin(1).above(40), Rotation.NONE, Map.of(), false, 0, 0, 1, Map.of());
        var posts = java.util.List.of(site.at(19, 1, 34), site.at(29, 1, 34), site.at(16, 1, 19), site.at(32, 1, 19),
                site.at(11, 1, 15), site.at(37, 1, 15), site.at(11, 1, 33), site.at(37, 1, 33));
        for (var post : posts) level.setBlock(post.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        BlockPos blocked = posts.getFirst();
        level.setBlock(blocked, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(blocked.offset(1, -1, 0), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (int attempt = 1; attempt <= OutpostGuards.SPARE_POST_ATTEMPT; attempt++) {
            site.nextStaffAttempt = 0;
            OutpostGuards.staff(level, site);
            int expected = attempt < OutpostGuards.SPARE_POST_ATTEMPT ? 7 : 8;
            check(site.homes.size() == expected, "spare post, attempt " + attempt + ": " + site.homes.size() + " guards");
        }
        UUID id = site.homes.entrySet().stream().filter(e -> e.getValue().equals(blocked)).map(Map.Entry::getKey)
                .findFirst().orElseThrow(() -> new AssertionError("the built-over post's slot must be filled"));
        check(level.getEntity(id) instanceof Pillager guard && guard.blockPosition().equals(blocked.offset(1, 0, 0)),
                "the built-over post's guard must stand beside it: " + level.getEntity(id));
        check(site.staffed && site.expandedRoster, "a full roster must finish staffing");
    }

    private static Site reload(Site site) {
        var data = Site.CODEC.encodeStart(JsonOps.INSTANCE, site).getOrThrow();
        return Site.CODEC.parse(JsonOps.INSTANCE, data).getOrThrow();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
