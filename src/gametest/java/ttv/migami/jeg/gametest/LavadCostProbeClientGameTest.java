package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Where a parked, crewless vehicle's server tick goes (team order 2026-12-03-lavad, server cost): sixteen of a type ticked
 * by hand with the server frozen, as VehicleServerCostClientGameTest's section A, while a sampler thread reads the server
 * thread's stack every 100 us. Logs each type's time per tick and the methods most often on the stack (inclusive), so the
 * LAV hull's parked cost can be compared with the LAV-150's line by line. A diagnostic: it asserts nothing.
 */
public class LavadCostProbeClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int N = 16;
    private static final int WARM = 600;
    private static final int PASSES = 6000;
    private static final int GROUND_Y = -60;

    private record Kind(String id, Supplier<EntityType<? extends VehicleEntity>> type) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("forceload add -80 -80 80 80");
            context.waitTicks(40);
            server.runCommand("fill -70 " + (GROUND_Y - 1) + " -70 70 " + (GROUND_Y - 1) + " 70 stone");
            context.waitTicks(20);
            server.runCommand("tick freeze");
            context.waitTicks(5);
            for (Kind kind : List.of(new Kind("lav150", ModEntities.LAV150::get), new Kind("lavad", ModEntities.LAVAD::get),
                    new Kind("lav25", ModEntities.LAV25::get))) {
                String result = server.computeOnServer(s -> probe(s.overworld(), kind));
                LOG.info("[lavad-cost-probe] {}", result);
            }
            server.runCommand("tick unfreeze");
        }
        LOG.info("[lavad-cost-probe] COMPLETE");
    }

    private static String probe(ServerLevel level, Kind kind) {
        List<VehicleEntity> vehicles = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            VehicleEntity vehicle = kind.type().get().create(level, EntitySpawnReason.COMMAND);
            vehicle.snapTo((i % 4 - 1.5D) * 24 + 0.5D, GROUND_Y, (i / 4 - 1.5D) * 24 + 0.5D, (i * 37) % 360, 0.0F);
            vehicle.addEnergy(vehicle.maxVehicleEnergy());
            level.addFreshEntity(vehicle);
            vehicles.add(vehicle);
        }
        for (int pass = 0; pass < WARM; pass++) {
            tickAll(vehicles);
        }
        Thread serverThread = Thread.currentThread();
        Map<String, Integer> inclusive = new HashMap<>();
        Map<String, Integer> self = new HashMap<>();
        int[] samples = {0};
        boolean[] running = {true};
        Thread sampler = new Thread(() -> {
            while (running[0]) {
                StackTraceElement[] stack = serverThread.getStackTrace();
                boolean inTick = false;
                for (StackTraceElement frame : stack) {
                    if (frame.getMethodName().equals("tickAll") && frame.getClassName().endsWith("LavadCostProbeClientGameTest")) {
                        inTick = true;
                        break;
                    }
                }
                if (inTick && stack.length > 0) {
                    samples[0]++;
                    Set<String> seen = new HashSet<>();
                    String top = null;
                    for (StackTraceElement frame : stack) {
                        String name = frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1) + "." + frame.getMethodName();
                        if (name.startsWith("LavadCostProbeClientGameTest")) {
                            break;
                        }
                        if (top == null) {
                            top = name;
                        }
                        if (seen.add(name)) {
                            inclusive.merge(name, 1, Integer::sum);
                        }
                    }
                    if (top != null) {
                        self.merge(top, 1, Integer::sum);
                    }
                }
                try {
                    Thread.sleep(0, 100_000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "lavad-cost-sampler");
        sampler.setDaemon(true);
        sampler.start();
        long start = System.nanoTime();
        for (int pass = 0; pass < PASSES; pass++) {
            tickAll(vehicles);
        }
        long took = System.nanoTime() - start;
        running[0] = false;
        try {
            sampler.join(1000);
        } catch (InterruptedException ignored) {
        }
        StringBuilder rest = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            VehicleEntity v = vehicles.get(i);
            rest.append(String.format(java.util.Locale.ROOT, "%n  #%d onGround %s y %.4f (yo %.4f) motion %.5f %.5f %.5f", i, v.onGround(), v.getY(), v.yo,
                    v.getDeltaMovement().x, v.getDeltaMovement().y, v.getDeltaMovement().z));
        }
        vehicles.forEach(Entity::discard);
        StringBuilder out = new StringBuilder(String.format("%s: %.2f us per vehicle tick, %d samples%n  inclusive:",
                kind.id(), took / 1000.0D / PASSES / N, samples[0]));
        append(out, inclusive, samples[0], 45);
        out.append(rest);
        out.append("\n  self:");
        append(out, self, samples[0], 25);
        return out.toString();
    }

    private static void append(StringBuilder out, Map<String, Integer> counts, int total, int limit) {
        counts.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(limit)
                .forEach(e -> out.append(String.format("%n    %5.1f%% %s", 100.0D * e.getValue() / Math.max(1, total), e.getKey())));
    }

    private static void tickAll(List<VehicleEntity> vehicles) {
        for (VehicleEntity vehicle : vehicles) {
            vehicle.setOldPosAndRot();
            vehicle.tickCount++;
            vehicle.tick();
            vehicle.getEntityData().packDirty();
        }
    }
}
