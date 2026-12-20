package ttv.migami.jeg.gametest;

import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class Ac130SandboxSetupClientGameTest implements FabricClientGameTest {
    private static final String WORLD = "AC130Airframe";

    @Override
    public void runTest(ClientGameTestContext context) {
        Path target = Path.of("../packClient/saves", WORLD).toAbsolutePath().normalize();
        if (Files.exists(target)) throw new AssertionError("Sandbox already exists: " + target);
        Path source;
        try (var world = context.worldBuilder().adjustSettings(settings -> {
            settings.setName(WORLD);
            settings.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            settings.setAllowCommands(true);
        }).create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("defaultgamemode creative");
            server.runCommand("time set noon");
            server.runCommand("weather clear");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("forceload add -32 -32 31 383");
            server.runCommand("setworldspawn 5 -60 11");
            server.runCommand("tp @a 5 -60 11 80 0");
            world.getClientLevel().waitForChunksRender();
            for (int i = 0; i < 120; i++) {
                if (server.computeOnServer(mc -> mc.overworld().hasChunkAt(new BlockPos(23, -61, 383)))) break;
                context.waitTicks(5);
            }
            server.runCommand("fill -24 -61 -32 23 -61 383 gray_concrete");
            for (int z = -24; z < 380; z += 16) {
                server.runCommand("fill 0 -61 " + z + " 0 -61 " + (z + 6) + " white_concrete");
                server.runCommand("setblock -24 -61 " + z + " sea_lantern");
                server.runCommand("setblock 23 -61 " + z + " sea_lantern");
            }
            server.runCommand("fill 25 -61 4 30 -61 12 smooth_stone");
            server.runCommand("summon jeg:ac130 0 -60 4 {Rotation:[0f,0f]}");
            server.runOnServer(mc -> {
                var level = mc.overworld();
                if (!level.getBlockState(new BlockPos(23, -61, 383)).is(Blocks.GRAY_CONCRETE))
                    throw new AssertionError("Far runway threshold missing");
                for (var entity : level.getAllEntities()) {
                    if (entity instanceof VehicleEntity vehicle && vehicle.vehicleDataId().getPath().equals("ac130")) {
                        vehicle.addEnergy(vehicle.maxVehicleEnergy());
                        return;
                    }
                }
                throw new AssertionError("Aircraft missing from sandbox");
            });
            server.runCommand("forceload remove all");
            source = server.computeOnServer(mc -> mc.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize());
        }
        DozerSandboxSetupClientGameTest.copyWorld(source, target);
        if (DozerSandboxSetupClientGameTest.sizeOf(target.resolve("dimensions/minecraft/overworld/entities")) == 0)
            throw new AssertionError("Aircraft entity file missing from saved world");
    }
}
