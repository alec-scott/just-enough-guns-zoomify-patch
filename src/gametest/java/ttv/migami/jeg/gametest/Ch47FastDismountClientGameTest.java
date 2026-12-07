package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public class Ch47FastDismountClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final String AIRCRAFT = "@e[type=jeg:ch47,tag=fast_dismount,limit=1]";
    private static final String CREW = "@e[type=minecraft:villager,tag=fast_dismount,limit=1]";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            world.getClientLevel().waitForChunksRender();
            server.runCommand("difficulty peaceful");
            server.runCommand("gamemode survival @a");
            for (int seat = 0; seat < 4; seat++) {
                this.dismountAtSpeed(context, server, seat);
            }
        }
    }

    private void dismountAtSpeed(ClientGameTestContext context, TestServerContext server, int seat) {
        server.runCommand("tp @p 0.5 112 0.5 0 0");
        server.runCommand("summon jeg:ch47 0.5 110 0.5 {Tags:[\"fast_dismount\"]}");
        server.runCommand("summon minecraft:villager 0.5 112 0.5 {NoAI:1b,Tags:[\"fast_dismount\",\""
                + EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG + "\"]}");
        context.waitTicks(5);
        if (seat == 0) {
            server.runCommand("ride @p mount " + AIRCRAFT);
            server.runCommand("ride " + CREW + " mount " + AIRCRAFT);
        } else {
            server.runCommand("ride " + CREW + " mount " + AIRCRAFT);
            server.runCommand("ride @p mount " + AIRCRAFT);
        }
        server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            if (!(player.getVehicle() instanceof VehicleEntity aircraft)) {
                throw new AssertionError("Player did not board for seat " + seat);
            }
            for (int index = 1; index < seat; index++) {
                aircraft.changeSeat(player);
            }
            if (aircraft.seatOf(player) != seat) {
                throw new AssertionError("Player was assigned seat " + aircraft.seatOf(player) + " instead of " + seat);
            }
            return null;
        });
        server.runCommand("jegfly circuit 21 3000");
        context.waitTicks(155);
        float healthBefore = server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            if (!(player.getVehicle() instanceof VehicleEntity aircraft)) {
                throw new AssertionError("Player left seat " + seat + " before the dismount");
            }
            Vec3 motion = aircraft.getDeltaMovement();
            if (motion.horizontalDistance() < 1.0D) {
                throw new AssertionError("Seat " + seat + " was tested at only " + motion.horizontalDistance() * 20.0D + " m/s");
            }
            LOGGER.info("[ch47-fast-dismount] seat {} speed {} m/s", seat, motion.horizontalDistance() * 20.0D);
            player.stopRiding();
            return player.getHealth();
        });
        context.waitTicks(12);
        server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            LOGGER.info("[ch47-fast-dismount] seat {} health {} -> {}", seat, healthBefore, player.getHealth());
            if (player.isPassenger() || !player.isAlive() || player.getHealth() < healthBefore) {
                throw new AssertionError("Seat " + seat + " caused damage on exit: " + player.getLastDamageSource());
            }
            return null;
        });
        server.runCommand("jegfly off");
        server.runCommand("kill " + AIRCRAFT);
        server.runCommand("kill " + CREW);
    }
}
