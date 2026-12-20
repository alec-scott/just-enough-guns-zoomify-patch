package ttv.migami.jeg.outpost;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostRebuildClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runOnServer(s -> OutpostRepairClientGameTest.place(s.overworld()));
            context.waitTicks(12);
            server.runOnServer(s -> {
                var level = s.overworld();
                var sites = OutpostSites.get(level);
                check(sites.loaded.size() == 4, "registered sites " + sites.loaded.size());
                var stairs = new HashMap<Site, BlockState>();
                for (var site : sites.loaded) {
                    stairs.put(site, level.getBlockState(site.at(21, 1, 10)));
                    check(level.removeBlock(site.at(21, 1, 10), false), "pre-defeat stairs");
                    for (int x = 22; x <= 26; x++) for (int z = 5; z <= 9; z++) level.removeBlock(site.at(x, 10, z), false);
                    check(OutpostRepair.get(level).defeated(site), "defeat");
                    check(level.removeBlock(site.at(25, 16, 6), false), "post-defeat loot");
                }
                var restored = reload(level);
                for (var site : sites.loaded) check(restored.jobs.get(site.origin).lost, "disk loss " + site.variant);
                rebuild(level, stairs);
            });
        }
    }

    private static int execute(CommandSourceStack source) {
        try {
            return source.dispatcher().execute("jeg outpost rebuild", source);
        } catch (CommandSyntaxException denied) {
            return -1;
        }
    }

    private static void rebuild(ServerLevel level, Map<Site, BlockState> stairs) {
        var sites = OutpostSites.get(level);
        var repair = OutpostRepair.get(level);
        var airport = sites.loaded.stream().filter(s -> s.variant == Outposts.AIRFIELD).findFirst().orElseThrow();
        var highland = sites.loaded.stream().filter(s -> s.variant == 3).findFirst().orElseThrow();
        var player = level.players().getFirst();
        // The command origin between the upper sites reaches both, even when the player is elsewhere.
        var source = level.getServer().createCommandSourceStack().withEntity(player).withPosition(new Vec3(0, 150, 0));
        var strip = airport.at(24, 0, -20);
        var paint = level.getBlockState(strip);
        check(level.removeBlock(strip, false), "post-defeat runway");
        for (var site : new Site[]{airport, highland}) {
            check(OutpostRepair.strength(level, site) == 0, "destroyed command floor");
        }
        var protectedPos = highland.at(22, 10, 6);
        var occupied = highland.at(26, 10, 6);
        level.setBlock(protectedPos, Blocks.BARREL.defaultBlockState(), Block.UPDATE_CLIENTS);
        var barrel = level.getBlockEntity(protectedPos);
        check(execute(source.withPermission(PermissionSet.NO_PERMISSIONS)) == -1, "non-operator permission");
        check(execute(source.withPosition(new Vec3(3000, 150, 0))) == 0, "no nearby sites");
        check(execute(source.withLevel(level.getServer().getLevel(Level.NETHER))) == 0, "wrong dimension");
        check(repair.defeated(airport) && repair.defeated(highland), "no-op changed defeat");
        player.teleportTo(occupied.getX() + .5, occupied.getY(), occupied.getZ() + .5);
        var area = airport.bounds().minmax(highland.bounds());
        int entities = level.getEntities(player, area).size();
        check(execute(source) == 2, "both nearby sites");
        check(OutpostRepair.strength(level, airport) == 25 && OutpostRepair.strength(level, highland) == 23,
                "floor restored except protected positions");
        check(level.getBlockState(strip) == paint && level.isEmptyBlock(occupied)
                && barrel != null && level.getBlockEntity(protectedPos) == barrel, "airfield, player and barrel");
        check(execute(source) == 0, "repeat must change nothing");
        check(sites.all.size() == 4 && level.getEntities(player, area).size() == entities,
                "no new sites or entities");
        var disk = reload(level);
        for (var site : sites.loaded) {
            boolean distant = site.variant <= 2;
            var step = site.at(21, 1, 10);
            check(repair.defeated(site) == distant && disk.jobs.containsKey(site.origin) == distant, "saved defeat");
            check(distant ? level.isEmptyBlock(step) : level.getBlockState(step) == stairs.get(site), "rotated stairs");
            check(level.isEmptyBlock(site.at(25, 16, 6)), "no loot duplication");
        }
        player.teleportTo(.5, -39, .5);
        check(execute(source) == 1 && level.getBlockState(occupied).is(Blocks.SMOOTH_STONE), "vacated");
        level.removeBlock(strip, false);
        repair.service(level, airport, level.getGameTime() + 2200);
        check(level.getBlockState(strip) == paint, "normal repairs resumed");
        var ground = highland.at(24, -1, 52);
        level.setBlock(ground, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
        check(level.removeBlock(ground, false), "terrain removal");
        check(execute(source) == 1 && level.getBlockState(ground).is(Blocks.DIRT), "immediate tracked terrain");
        System.out.println("OUTPOST REBUILD PASS two sites, controls, permissions, protection, repeat, resumed repairs");
    }

    private static OutpostRepairData reload(ServerLevel level) {
        var path = Path.of("rebuild-test", level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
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

    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
