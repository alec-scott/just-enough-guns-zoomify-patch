package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public class AircraftDismountClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final Vec3 ORIGIN = new Vec3(300.5, -60.0, 120.5);
    private static final String MI28_WALL = "296 -60 121 299 -55 126";

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("forceload add 282 102 318 138");
            server.runCommand("tp @p 300.5 -59 108.5");
            context.waitFor(mc -> mc.player != null && Math.abs(mc.player.getX() - ORIGIN.x) < 1.0);
            world.getClientLevel().waitForChunksRender();
            context.waitTicks(20);
            server.runCommand("fill 282 -61 102 318 -61 138 minecraft:stone");
            server.runCommand("fill 282 -60 102 318 -53 138 minecraft:air");

            for (String id : new String[]{"a10", "ah6", "mi28", "ch47", "tom6"}) {
                server.runCommand("summon jeg:" + id + " 300.5 -60 120.5 {Rotation:[0f,0f],Tags:[\"dismount_test\"]}");
                context.waitTicks(5);
                var seats = server.computeOnServer(s -> s.overworld()
                        .getEntitiesOfClass(VehicleEntity.class, new AABB(ORIGIN, ORIGIN).inflate(16.0),
                                entity -> entity.vehicleDataId().getPath().equals(id))
                        .getFirst().vehicleData().defaults().seats());
                int seatCount = seats.size();
                for (int seatIndex = 0; seatIndex < seatCount; seatIndex++) {
                    for (boolean blocked : new boolean[]{false, true}) {
                        server.runCommand("tp @p 300.5 -60 108.5");
                        server.runCommand("ride @p mount @e[tag=dismount_test,limit=1]");
                        context.waitFor(mc -> mc.player != null && mc.player.getVehicle() instanceof VehicleEntity);
                        int index = seatIndex;
                        server.computeOnServer(s -> {
                            var player = s.getPlayerList().getPlayers().getFirst();
                            var aircraft = (VehicleEntity) player.getVehicle();
                            for (int i = 0; i < index; i++) {
                                aircraft.changeSeat(player);
                            }
                            if (aircraft.seatOf(player) != index) {
                                throw new AssertionError(id + " did not mount seat " + index);
                            }
                            return null;
                        });
                        var dismount = seats.get(index).dismount();
                        Vec3 exit = ORIGIN.add(dismount.x(), dismount.y(), dismount.z());
                        String wall = wallAt(id, exit);
                        if (blocked) {
                            server.runCommand("fill " + wall + " minecraft:stone_bricks");
                        }
                        context.getInput().pressKey(options -> KeyBindings.VEHICLE_DISMOUNT);
                        context.waitFor(mc -> mc.player != null && mc.player.getVehicle() == null);
                        String check = server.computeOnServer(s -> {
                            var player = s.getPlayerList().getPlayers().getFirst();
                            boolean feetAir = player.level().getBlockState(player.blockPosition()).isAir();
                            boolean headAir = player.level().getBlockState(BlockPos.containing(player.getEyePosition())).isAir();
                            boolean riding = player.isPassenger();
                            boolean atExit = Math.abs(player.getX() - exit.x) < 0.15
                                    && Math.abs(player.getZ() - exit.z) < 0.15;
                            return feetAir && headAir && !riding && (blocked || !id.equals("mi28") || atExit)
                                    ? "" : "feetAir=" + feetAir + ", headAir=" + headAir + ", riding=" + riding
                                    + ", position=" + player.position() + ", configured exit=" + exit;
                        });
                        String scenario = id + " seat " + index + (blocked ? " blocked" : " open");
                        LOGGER.info("{} {}", scenario, check.isEmpty() ? "passed" : check);
                        if (!check.isEmpty()) {
                            failures.append(scenario).append(' ').append(check).append('\n');
                        }
                        if (blocked) {
                            server.runCommand("fill " + wall + " minecraft:air");
                        }
                    }
                }
                server.runCommand("kill @e[tag=dismount_test]");
            }

            checkEnclosedBay(context, server, "mi28", -56);
            checkEnclosedBay(context, server, "lav150", -57);
        }
        if (!failures.isEmpty()) {
            throw new AssertionError(failures.toString());
        }
    }

    private static void checkEnclosedBay(ClientGameTestContext context, TestServerContext server, String id, int ceilingY) {
        server.runCommand("tp @p 300.5 -60 108.5");
        server.runCommand("summon jeg:" + id + " 300.5 -60 120.5 {Rotation:[0f,0f],Tags:[\"dismount_test\"]}");
        server.runCommand("ride @p mount @e[tag=dismount_test,limit=1]");
        context.waitFor(mc -> mc.player != null && mc.player.getVehicle() instanceof VehicleEntity vehicle
                && vehicle.vehicleDataId().getPath().equals(id));
        server.runCommand("fill 293 -60 113 307 -50 127 minecraft:stone");
        server.runCommand("fill 299 -60 116 301 " + (ceilingY - 1) + " 125 minecraft:air");
        context.waitTicks(5);

        context.getInput().pressKey(options -> KeyBindings.VEHICLE_DISMOUNT);
        context.waitTicks(10);
        server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            if (!(player.getVehicle() instanceof VehicleEntity vehicle) || !vehicle.vehicleDataId().getPath().equals(id)) {
                throw new AssertionError(id + " left a fully blocked bay at " + player.position());
            }
            if (!player.level().noBlockCollision(player, player.getBoundingBox())) {
                throw new AssertionError(id + " rider overlaps blocks at " + player.getBoundingBox());
            }
            return null;
        });

        server.runCommand("fill 293 -60 113 307 -50 127 minecraft:air");
        context.getInput().pressKey(options -> KeyBindings.VEHICLE_DISMOUNT);
        context.waitFor(mc -> mc.player != null && mc.player.getVehicle() == null);
        server.runCommand("kill @e[tag=dismount_test]");
        LOGGER.info("{} fully blocked bay passed", id);
    }

    private static String wallAt(String id, Vec3 exit) {
        if (id.equals("mi28")) {
            return MI28_WALL;
        }
        BlockPos block = BlockPos.containing(exit);
        return id.equals("ch47")
                ? (block.getX() - 1) + " -60 " + block.getZ() + " " + (block.getX() + 1) + " -55 " + block.getZ()
                : block.getX() + " -60 " + (block.getZ() - 1) + " " + block.getX() + " -55 " + (block.getZ() + 1);
    }
}
