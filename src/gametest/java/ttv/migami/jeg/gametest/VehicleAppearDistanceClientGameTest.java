package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;

/**
 * At what horizontal distance a vehicle first stops being drawn for a player (spectator) at 0 and 150 blocks above it,
 * at client render distance 8, 12 and 16: the entity must exist on the client (the server tracks it) and pass its
 * shouldRender from the camera. Logs one line per vehicle: [appear] rd=8 up=150 a10 farthest drawn 112.
 */
public class VehicleAppearDistanceClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final double GROUND = -60.0D;

    private record Probe(String name, EntityType<?> type) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        List<Probe> fleet = List.of(
                new Probe("a10", ModEntities.A10.get()), new Probe("ah6", ModEntities.AH6.get()),
                new Probe("pickup", ModEntities.PICKUP.get()), new Probe("lav150", ModEntities.LAV150.get()),
                new Probe("bmp2", ModEntities.BMP2.get()), new Probe("mk42", ModEntities.MK42.get()),
                new Probe("mortar", ModEntities.MORTAR.get()));
        int[] previous = context.computeOnClient(mc -> new int[]{mc.options.renderDistance().get()});
        try {
            for (int rd : new int[]{8, 12, 16}) {
                context.runOnClient(mc -> mc.options.renderDistance().set(rd));
                try (TestSingleplayerContext world = context.worldBuilder().create()) {
                    context.waitTicks(100);
                    TestServerContext server = world.getServer();
                    LOGGER.info("[appear] rd={} server view distance {}", rd,
                            server.computeOnServer(s -> s.getPlayerList().getViewDistance()));
                    server.runCommand("gamemode spectator @a");
                    server.runCommand("forceload add -16 -16 16 100");
                    context.waitTicks(40);
                    List<Integer> ids = new ArrayList<>();
                    server.runOnServer(s -> {
                        var level = s.overworld();
                        for (int i = 0; i < fleet.size(); i++) {
                            Entity vehicle = fleet.get(i).type().create(level, EntitySpawnReason.COMMAND);
                            vehicle.setPos(0.0D, GROUND, i * 8.0D);
                            level.addFreshEntity(vehicle);
                            ids.add(vehicle.getId());
                        }
                    });
                    for (double up : new double[]{0.0D, 150.0D}) {
                        double[] farthest = new double[fleet.size()];
                        for (int d = 16; d <= 288; d += 16) {
                            server.runCommand(String.format(Locale.ROOT, "tp @a %d %.1f 28", d, GROUND + 2.0D + up));
                            context.waitTicks(24);
                            boolean[] drawn = context.computeOnClient(mc -> {
                                boolean[] out = new boolean[fleet.size()];
                                var eye = mc.player.getEyePosition();
                                for (int i = 0; i < out.length; i++) {
                                    Entity e = mc.level.getEntity(ids.get(i));
                                    out[i] = e != null && e.shouldRender(eye.x, eye.y, eye.z);
                                }
                                return out;
                            });
                            for (int i = 0; i < drawn.length; i++) {
                                if (drawn[i]) {
                                    farthest[i] = d;
                                }
                            }
                        }
                        StringBuilder line = new StringBuilder();
                        for (int i = 0; i < farthest.length; i++) {
                            line.append(' ').append(fleet.get(i).name()).append(' ').append((int) farthest[i]);
                        }
                        LOGGER.info("[appear] rd={} up={} farthest horizontal blocks drawn:{}", rd, (int) up, line);
                    }
                }
            }
            LOGGER.info("[appear] COMPLETE");
        } finally {
            context.runOnClient(mc -> mc.options.renderDistance().set(previous[0]));
        }
    }
}
