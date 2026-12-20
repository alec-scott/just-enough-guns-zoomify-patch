package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.projectile.VehicleDecoyEntity;

public class FlareLifetimeClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        var settings = FlareServerSettings.load();
        int view = context.computeOnClient(mc -> mc.options.renderDistance().get());
        int simulation = context.computeOnClient(mc -> mc.options.simulationDistance().get());
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(settings.view());
            mc.options.simulationDistance().set(settings.simulation());
        });
        try (var world = context.worldBuilder().create()) {
            settings.verify(world.getServer());
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("tp @a 0 150 0 0 -25");
            server.runCommand("time set midnight");
            server.runCommand("weather clear");
            context.waitTicks(12);
            int id = server.computeOnServer(s -> {
                var pilot = s.getPlayerList().getPlayers().getFirst();
                var flare = VehicleDecoyEntity.flare(s.overworld(), pilot, pilot.position().add(0, 10, 45),
                        new Vec3(0, 1, 0), 1.8F, 0);
                if (!s.overworld().addFreshEntity(flare)) {
                    throw new AssertionError("Server failed to spawn flare");
                }
                return flare.getId();
            });
            context.waitFor(mc -> mc.level != null && mc.level.getEntity(id) instanceof VehicleDecoyEntity);
            context.runOnClient(mc -> mc.level.getEntity(id).tickCount = 200);
            context.waitTicks(2);
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("flare_observer_clock_skew");
            if (server.computeOnServer(s -> s.overworld().getEntity(id) == null)) {
                throw new AssertionError("Server flare expired during clock skew fixture");
            }
            if (!context.computeOnClient(mc -> mc.level.getEntity(id) instanceof VehicleDecoyEntity flare
                    && flare.flareBurn(0) > 0.9F)) {
                throw new AssertionError("Live server flare disappeared or went dark on observer");
            }
            for (int ticks = 0; ticks < 210; ticks++) {
                context.waitTicks(1);
                if (server.computeOnServer(s -> s.overworld().getEntity(id) == null)) {
                    context.waitFor(mc -> mc.level.getEntity(id) == null);
                    return;
                }
            }
            throw new AssertionError("Server flare outlived its 200-tick lifetime");
        } finally {
            context.runOnClient(mc -> {
                mc.options.renderDistance().set(view);
                mc.options.simulationDistance().set(simulation);
            });
        }
    }
}
