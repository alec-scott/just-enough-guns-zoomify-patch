package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Verifies the CH-47 Chinook shows A-10-style exhaust heat at both T55 rear outlets when running, and none when
 * stopped/cold. Captures rear and rear-quarter screenshots under Photon for visual verification of twin placement.
 */
public class Ch47ExhaustHeatClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final double X = 0.5D;
    private static final double Y = -60.0D;
    private static final double Z = 0.5D;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(10);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.options.hideGui = true;
        });
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender(false, 2400);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("time set noon");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("fill -24 -61 -24 24 -61 24 minecraft:smooth_stone");
            context.waitTicks(20);

            int id = server.computeOnServer(s -> {
                var level = s.overworld();
                ChinookEntity ch47 = ModEntities.CH47.get().create(level, EntitySpawnReason.COMMAND);
                ch47.snapTo(X, Y, Z, 0.0F, 0.0F);
                ch47.addEnergy(ch47.maxVehicleEnergy());
                level.addFreshEntity(ch47);
                return ch47.getId();
            });
            context.waitTicks(20);

            float coldRpm = context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(id)).propellerSpeed());
            LOGGER.info("[ch47-exhaust] cold propellerSpeed={}", coldRpm);
            if (coldRpm > 0.001F) {
                throw new AssertionError("Cold CH-47 must have zero rotor speed, was " + coldRpm);
            }

            // 1. Stopped / cold rear close-up looking directly into both T55 exhaust outlets.
            this.lookAt(context, server, X, Y + 4.7D, Z - 12.2D, X, Y + 4.5D, Z - 7.1D);
            context.takeScreenshot("ch47_exhaust_cold");

            // 2. Board as pilot and spool up the twin T55s via collective (keyJump) to full operating RPM.
            server.runCommand("gamemode survival @a");
            server.runOnServer(s -> {
                VehicleEntity ch47 = (VehicleEntity) s.overworld().getEntity(id);
                if (!s.getPlayerList().getPlayers().get(0).startRiding(ch47, true, true)) {
                    throw new AssertionError("Failed to board CH-47");
                }
            });
            context.waitTicks(5);
            context.getInput().holdKey(options -> options.keyJump);
            float runningRpm = 0.0F;
            for (int tick = 0; tick < 450; tick++) {
                context.waitTick();
                runningRpm = context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(id)).propellerSpeed());
                if (runningRpm >= 0.080F) {
                    break;
                }
            }
            context.getInput().releaseKey(options -> options.keyJump);
            LOGGER.info("[ch47-exhaust] spun-up propellerSpeed={}", runningRpm);
            if (runningRpm < 0.06F) {
                throw new AssertionError("Running CH-47 did not spin up to operating RPM, propellerSpeed=" + runningRpm);
            }

            // Dismount into spectator and immediately capture rear and rear-quarter closeups while engines are hot.
            server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).stopRiding());
            server.runCommand("gamemode spectator @a");
            Vec3 pos = server.computeOnServer(s -> s.overworld().getEntity(id).position());
            float shotRpm = context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(id)).propellerSpeed());
            LOGGER.info("[ch47-exhaust] rear shot propellerSpeed={} pos={}", shotRpm, pos);
            this.lookAt(context, server, pos.x, pos.y + 4.7D, pos.z - 12.2D, pos.x, pos.y + 4.5D, pos.z - 7.1D);
            context.takeScreenshot("ch47_exhaust_running");

            Vec3 pos2 = server.computeOnServer(s -> s.overworld().getEntity(id).position());
            float quarterRpm = context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(id)).propellerSpeed());
            LOGGER.info("[ch47-exhaust] quarter shot propellerSpeed={} pos={}", quarterRpm, pos2);
            this.lookAt(context, server, pos2.x - 4.2D, pos2.y + 5.2D, pos2.z - 12.5D, pos2.x, pos2.y + 4.5D, pos2.z - 6.8D);
            context.takeScreenshot("ch47_exhaust_quarter");

            LOGGER.info("[ch47-exhaust] COMPLETE");
        } finally {
            context.runOnClient(mc -> mc.options.hideGui = false);
        }
    }

    private void lookAt(ClientGameTestContext context, TestServerContext server,
                        double fromX, double fromY, double fromZ,
                        double toX, double toY, double toZ) {
        server.runCommand(String.format(java.util.Locale.ROOT,
                "tp @a %.2f %.2f %.2f facing %.2f %.2f %.2f", fromX, fromY, fromZ, toX, toY, toZ));
        context.runOnClient(mc -> mc.gui.getChat().clearMessages(false));
        context.waitTicks(4);
    }
}
