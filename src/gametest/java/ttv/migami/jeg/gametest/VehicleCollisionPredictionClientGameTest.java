package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

public class VehicleCollisionPredictionClientGameTest implements FabricClientGameTest {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        AtomicInteger warnings = new AtomicInteger();
        Logger root = (Logger) LogManager.getRootLogger();
        AbstractAppender monitor = new AbstractAppender("vehicle-movement-warnings", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                String message = event.getMessage().getFormattedMessage();
                if (message.contains("(vehicle of ") && message.contains(" moved wrongly!")) {
                    warnings.incrementAndGet();
                }
            }
        };
        monitor.start();
        root.addAppender(monitor);
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("fill -4 -61 -8 4 -61 20 stone");
            server.runCommand("fill -4 -60 -8 4 -56 20 air");
            StringBuilder failures = new StringBuilder();
            for (EntityType<? extends VehicleEntity> type : List.of(
                    ModEntities.LAVAD.get(), ModEntities.LAV25.get(), ModEntities.LAV150.get(), ModEntities.PICKUP.get())) {
                int before = warnings.get();
                double stoppedAt = driveIntoParkedPickup(context, server, type);
                int count = warnings.get() - before;
                LOG.info("[vehicle-collision-prediction] {} stopped at z={}, {} warnings", type, stoppedAt, count);
                if (count != 0 || stoppedAt < 6.0D || stoppedAt >= 12.0D) {
                    failures.append(type + " stopped at z=" + stoppedAt + " with " + count + " warnings\n");
                }
            }
            checkQuickRemountPrediction(context, server, warnings);
            checkHelicopterRoofLanding(context, server);
            if (!failures.isEmpty()) {
                throw new AssertionError(failures.toString());
            }
        } finally {
            root.removeAppender(monitor);
            monitor.stop();
        }
        LOG.info("[vehicle-collision-prediction] COMPLETE");
    }

    private static void checkQuickRemountPrediction(ClientGameTestContext context, TestServerContext server,
                                                    AtomicInteger warnings) {
        int[] ids = server.computeOnServer(s -> {
            VehicleEntity driver = Objects.requireNonNull(ModEntities.LAVAD.get().create(s.overworld(), EntitySpawnReason.COMMAND));
            VehicleEntity parked = Objects.requireNonNull(ModEntities.PICKUP.get().create(s.overworld(), EntitySpawnReason.COMMAND));
            driver.snapTo(0.5D, -60.0D, 0.5D, 0.0F, 0.0F);
            parked.snapTo(0.5D, -60.0D, 12.5D, 0.0F, 0.0F);
            driver.addEnergy(driver.maxVehicleEnergy());
            s.overworld().addFreshEntity(driver);
            s.overworld().addFreshEntity(parked);
            return new int[]{driver.getId(), parked.getId()};
        });
        context.waitTicks(10);
        server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().startRiding(s.overworld().getEntity(ids[0]), true, true));
        context.waitTicks(25);
        int before = warnings.get();
        // Quick dismount and immediate remount inside the 20-tick dismount suppression window.
        server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().stopRiding());
        context.waitTicks(2);
        server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().startRiding(s.overworld().getEntity(ids[0]), true, true));
        context.waitTicks(3);
        int suppressionTicks = context.computeOnClient(mc -> {
            var veh = Objects.requireNonNull(mc.level.getEntity(ids[0]));
            try {
                var field = VehicleEntity.class.getDeclaredField("dismountLerpSuppressionTicks");
                field.setAccessible(true);
                return field.getInt(veh);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        });
        context.getInput().holdKey(options -> options.keyUp);
        try {
            context.waitTicks(65);
        } finally {
            context.getInput().releaseKey(options -> options.keyUp);
        }
        context.waitTicks(5);
        int count = warnings.get() - before;
        double stoppedAt = server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            var driver = Objects.requireNonNull(s.overworld().getEntity(ids[0]));
            double z = driver.getZ();
            player.stopRiding();
            driver.discard();
            Objects.requireNonNull(s.overworld().getEntity(ids[1])).discard();
            return z;
        });
        LOG.info("[vehicle-collision-prediction] LAV-AD quick remount: suppressionTicks={}, stopped at z={}, {} warnings",
                suppressionTicks, stoppedAt, count);
        if (suppressionTicks != 0 || count != 0 || stoppedAt < 6.0D || stoppedAt >= 12.0D) {
            throw new AssertionError("LAV-AD quick remount failed: suppressionTicks=" + suppressionTicks
                    + ", z=" + stoppedAt + ", warnings=" + count);
        }
    }

    private static void checkHelicopterRoofLanding(ClientGameTestContext context, TestServerContext server) {
        int[] ids = server.computeOnServer(s -> {
            VehicleEntity roof = Objects.requireNonNull(ModEntities.LAV150.get().create(s.overworld(), EntitySpawnReason.COMMAND));
            VehicleEntity helicopter = Objects.requireNonNull(ModEntities.AH6.get().create(s.overworld(), EntitySpawnReason.COMMAND));
            roof.snapTo(0.5D, -60.0D, 8.5D, 0.0F, 0.0F);
            helicopter.snapTo(0.5D, -56.0D, 8.5D, 0.0F, 0.0F);
            s.overworld().addFreshEntity(roof);
            s.overworld().addFreshEntity(helicopter);
            return new int[]{helicopter.getId(), roof.getId()};
        });
        context.waitTicks(2);
        server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().startRiding(s.overworld().getEntity(ids[0]), true, true));
        context.waitTicks(100);
        double[] actual = server.computeOnServer(s -> {
            var helicopter = Objects.requireNonNull(s.overworld().getEntity(ids[0]));
            return new double[]{helicopter.getY(), helicopter.onGround() ? 1 : 0};
        });
        double[] client = context.computeOnClient(mc -> {
            var helicopter = Objects.requireNonNull(mc.level.getEntity(ids[0]));
            return new double[]{helicopter.getY(), helicopter.onGround() ? 1 : 0};
        });
        LOG.info("[vehicle-collision-prediction] AH-6 on LAV-150: server y={} ground={}, client y={} ground={}", actual[0], actual[1], client[0], client[1]);
        if (actual[1] == 0 || client[1] == 0 || actual[0] < -59 || Math.abs(actual[0] - client[0]) > 0.5D) {
            throw new AssertionError("AH-6 did not settle on the LAV-150 roof on both sides");
        }
        server.runOnServer(s -> {
            s.getPlayerList().getPlayers().getFirst().stopRiding();
            Objects.requireNonNull(s.overworld().getEntity(ids[0])).discard();
            Objects.requireNonNull(s.overworld().getEntity(ids[1])).discard();
        });
    }

    private static double driveIntoParkedPickup(ClientGameTestContext context, TestServerContext server,
                                                EntityType<? extends VehicleEntity> type) {
        int[] ids = server.computeOnServer(s -> {
            VehicleEntity driver = Objects.requireNonNull(type.create(s.overworld(), EntitySpawnReason.COMMAND));
            VehicleEntity parked = Objects.requireNonNull(ModEntities.PICKUP.get().create(s.overworld(), EntitySpawnReason.COMMAND));
            driver.snapTo(0.5D, -60.0D, 0.5D, 0.0F, 0.0F);
            parked.snapTo(0.5D, -60.0D, 12.5D, 0.0F, 0.0F);
            driver.addEnergy(driver.maxVehicleEnergy());
            s.overworld().addFreshEntity(driver);
            s.overworld().addFreshEntity(parked);
            return new int[]{driver.getId(), parked.getId()};
        });
        context.waitTicks(10);
        server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().startRiding(s.overworld().getEntity(ids[0]), true, true));
        context.waitTicks(30);
        context.getInput().holdKey(options -> options.keyUp);
        try {
            context.waitTicks(65);
        } finally {
            context.getInput().releaseKey(options -> options.keyUp);
        }
        context.waitTicks(5);
        return server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            var driver = Objects.requireNonNull(s.overworld().getEntity(ids[0]));
            if (player.getVehicle() != driver) {
                throw new AssertionError("Player lost the driver seat of " + type);
            }
            double z = driver.getZ();
            player.stopRiding();
            driver.discard();
            Objects.requireNonNull(s.overworld().getEntity(ids[1])).discard();
            return z;
        });
    }
}
