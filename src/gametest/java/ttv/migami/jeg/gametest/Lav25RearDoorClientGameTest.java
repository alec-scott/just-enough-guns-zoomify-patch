package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

import java.util.Locale;

/**
 * Captures the LAV-25 rear clamshell doors from an exterior observer and from the driver's rear camera
 * across initial closed, opening transition, fully open, closing transition, flush closed, and repeated open/close.
 */
@SuppressWarnings("UnstableApiUsage")
public final class Lav25RearDoorClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final double G = -60.0D;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule doDaylightCycle false");
            server.runCommand("gamerule doWeatherCycle false");
            server.runCommand("weather clear");
            server.runCommand("time set noon");
            server.runCommand("gamemode spectator @a");
            context.runOnClient(mc -> mc.options.hideGui = true);

            // Spawn LAV-25 facing north (yaw=180), so its rear doors face south (+Z)
            int lavId = server.computeOnServer(s -> {
                var level = s.overworld();
                VehicleEntity lav = ModEntities.LAV25.get().create(level, EntitySpawnReason.COMMAND);
                lav.snapTo(0.5D, G, 0.5D, 180.0F, 0.0F);
                lav.addEnergy(lav.maxVehicleEnergy());
                level.addFreshEntity(lav);
                return lav.getId();
            });
            context.waitTicks(10);

            // Exterior observer positioned behind-right of the LAV-25 looking at the rear clamshell doors
            lookAt(context, server, new Vec3(2.8D, G + 1.85D, 6.2D), new Vec3(0.5D, G + 1.35D, 3.0D));
            context.waitTicks(5);
            context.takeScreenshot("lav25_door_01_initial_closed");

            // Mount a crew member to trigger first door open -> hold -> close cycle
            int crewId = server.computeOnServer(s -> {
                var level = s.overworld();
                VehicleEntity lav = (VehicleEntity) level.getEntity(lavId);
                var crew = EntityType.HUSK.create(level, EntitySpawnReason.COMMAND);
                crew.setNoAi(true);
                crew.setSilent(true);
                crew.snapTo(0.5D, G, 0.5D, 0, 0);
                level.addFreshEntity(crew);
                crew.addTag(ttv.migami.jeg.vehicle.ai.EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
                crew.startRiding(lav, true, true);
                return crew.getId();
            });

            // Opening transition (t=5 of 10)
            context.waitTicks(5);
            context.takeScreenshot("lav25_door_02_opening");

            // Fully open (t=20, inside 10..50 hold)
            context.waitTicks(15);
            context.takeScreenshot("lav25_door_03_open");

            // Closing transition (t=57, halfway through 50..65 close)
            context.waitTicks(37);
            context.takeScreenshot("lav25_door_04_closing");

            // Fully closed after cycle (t=75 > 65)
            context.waitTicks(18);
            context.takeScreenshot("lav25_door_05_closed_after_mount");

            // Dismount crew to trigger repeated open -> hold -> close cycle
            server.runOnServer(s -> {
                var crew = s.overworld().getEntity(crewId);
                if (crew != null) {
                    crew.stopRiding();
                    crew.discard();
                }
            });
            context.waitTicks(20);
            context.takeScreenshot("lav25_door_06_repeat_open");
            context.waitTicks(55);
            context.takeScreenshot("lav25_door_07_repeat_closed");

            // Driver perspective (player mounts in creative, F5 third-person rear view looking at doors)
            server.runCommand("gamemode creative @a");
            server.runCommand("ride @p mount @e[type=jeg:lav25,limit=1,sort=nearest]");
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitTicks(20);
            context.takeScreenshot("lav25_door_08_driver_open");
            context.waitTicks(55);
            context.takeScreenshot("lav25_door_09_driver_closed");

            context.runOnClient(mc -> mc.options.hideGui = false);
        }
        LOG.info("[lav25-door] COMPLETE");
    }

    private static void lookAt(ClientGameTestContext context, TestServerContext server, Vec3 from, Vec3 at) {
        Vec3 d = at.subtract(from);
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
        server.runCommand(String.format(Locale.ROOT, "tp @p %.3f %.3f %.3f %.2f %.2f",
                from.x, from.y - 1.62D, from.z, yaw, pitch));
        context.waitTicks(2);
    }
}
