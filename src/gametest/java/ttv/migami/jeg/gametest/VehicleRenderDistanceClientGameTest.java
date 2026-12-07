package ttv.migami.jeg.gametest;

import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;

/**
 * A vehicle is drawn out to where the server tracks it horizontally, counting a camera well above it (a pilot at
 * altitude over an enemy): at the tracked range from directly below and from 150 blocks up, and not at six times it (a big airframe's own size range reaches past twice).
 */
public class VehicleRenderDistanceClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");

    private record Probe(String name, EntityType<?> type) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        List<Probe> fleet = List.of(
                new Probe("a10", ModEntities.A10.get()), new Probe("ah6", ModEntities.AH6.get()),
                new Probe("pickup", ModEntities.PICKUP.get()), new Probe("lav150", ModEntities.LAV150.get()),
                new Probe("bmp2", ModEntities.BMP2.get()), new Probe("mk42", ModEntities.MK42.get()),
                new Probe("mortar", ModEntities.MORTAR.get()));
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            StringBuilder failures = new StringBuilder();
            context.runOnClient(mc -> {
                for (Probe probe : fleet) {
                    Entity vehicle = probe.type().create(mc.level, EntitySpawnReason.COMMAND);
                    if (vehicle == null) {
                        throw new AssertionError("could not create " + probe.name());
                    }
                    vehicle.setPos(0.0D, 64.0D, 0.0D);
                    double track = probe.type().clientTrackingRange() * 16.0D;
                    double[][] cases = {{track - 8.0D, 0.0D, 1}, {track - 8.0D, 150.0D, 1}, {track * 0.5D, 200.0D, 1},
                            {track * 6.0D, 0.0D, 0}};
                    for (double[] c : cases) {
                        boolean drawn = vehicle.shouldRender(c[0], 64.0D + c[1], 0.0D);
                        LOGGER.info("[render-distance] {} track {} horizontal {} above {} drawn {}", probe.name(), track,
                                c[0], c[1], drawn);
                        if (drawn != (c[2] == 1)) {
                            failures.append(String.format("%s at %.0f out, %.0f up: drawn=%b%n", probe.name(), c[0], c[1],
                                    drawn));
                        }
                    }
                }
            });
            if (!failures.isEmpty()) {
                throw new AssertionError("vehicle draw distance wrong:\n" + failures);
            }
            LOGGER.info("[render-distance] COMPLETE {} vehicles", fleet.size());
        }
    }
}
