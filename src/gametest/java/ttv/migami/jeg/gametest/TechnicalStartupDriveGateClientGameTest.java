package ttv.migami.jeg.gametest;

import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.client.audio.GroundVehicleAudio;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public class TechnicalStartupDriveGateClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int RECORDING_TICKS = 66;
    private static final double PARKED_TOLERANCE = 0.08D;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule spawn_mobs false");

            this.checkColdStart(context, server, "pickup_hmg", true);
            this.checkColdStart(context, server, "pickup", true);
            this.checkColdStart(context, server, "pickup_tow", false);
            this.checkColdStart(context, server, "pickup_rocket", false);
            this.checkWarmReentry(context, server);

            int lav = this.spawn(context, server, "lav150");
            this.board(context, server, lav);
            if (this.state(server, lav).holding()) {
                throw new AssertionError("LAV-150 unexpectedly has a startup drive hold");
            }
            LOG.info("[tech-startup-gate] COMPLETE");
        }
    }

    private void checkColdStart(ClientGameTestContext context, TestServerContext server, String type, boolean forward) {
        int id = this.spawn(context, server, type);
        this.checkHeldStart(context, server, id, type, forward);
        this.leave(context, server);
        server.runOnServer(s -> s.overworld().getEntity(id).discard());
    }

    private void checkHeldStart(ClientGameTestContext context, TestServerContext server, int id,
                                String label, boolean forward) {
        Function<Options, KeyMapping> driveKey = forward ? options -> options.keyUp : options -> options.keyDown;
        context.getInput().holdKey(driveKey);
        try {
            DriveState initial = this.board(context, server, id);
            if (!initial.holding()) {
                throw new AssertionError(label + " was ready to drive before boarding");
            }
            context.waitFor(mc -> GroundVehicleAudio.shots(id).contains("engine_start"));
            double maxHeldMovement = 0.0D;
            int lastHeldTick = 0;
            int releaseTick = -1;
            for (int i = 0; i < RECORDING_TICKS + 10; i++) {
                DriveState current = this.state(server, id);
                int elapsed = current.tick() - initial.tick();
                if (!current.running()) {
                    throw new AssertionError(label + " lost its driver during startup");
                }
                if (!current.holding()) {
                    releaseTick = elapsed;
                    break;
                }
                lastHeldTick = elapsed;
                maxHeldMovement = Math.max(maxHeldMovement, current.position().subtract(initial.position()).horizontalDistance());
                context.waitTick();
            }
            if (releaseTick < RECORDING_TICKS || releaseTick > RECORDING_TICKS + 5
                    || lastHeldTick < RECORDING_TICKS - 4 || maxHeldMovement > PARKED_TOLERANCE) {
                throw new AssertionError(label + " startup hold failed: lastHeldTick=" + lastHeldTick
                        + " releaseTick=" + releaseTick + " maxHeldMovement=" + maxHeldMovement);
            }
            context.waitTicks(45);
            double signedDz = this.state(server, id).position().z - initial.position().z;
            double distance = forward ? signedDz : -signedDz;
            if (distance < 2.0D) {
                throw new AssertionError(label + " did not drive in the held direction after startup: signedDz=" + signedDz);
            }
            LOG.info("[tech-startup-gate] {} direction={} releaseTick={} maxHeldMovement={} signedDz={}",
                    label, forward ? "forward" : "reverse", releaseTick, maxHeldMovement, signedDz);
        } finally {
            context.getInput().releaseKey(driveKey);
        }
    }

    private void checkWarmReentry(ClientGameTestContext context, TestServerContext server) {
        int id = this.spawn(context, server, "pickup_rocket");
        this.board(context, server, id);
        context.waitTicks(RECORDING_TICKS + 5);
        DriveState warm = this.state(server, id);
        if (!warm.running() || warm.holding()) {
            throw new AssertionError("Rocket Technical never reached warm idle");
        }
        context.getInput().pressKey(KeyBindings.VEHICLE_CHANGE_SEAT);
        context.waitFor(mc -> mc.player.getVehicle() instanceof VehicleEntity vehicle && !vehicle.groundEngineRunning());
        DriveState gunner = this.state(server, id);
        if (gunner.running() || !gunner.holding()) {
            throw new AssertionError("Leaving the driver seat failed to reset the startup hold");
        }
        this.leave(context, server);
        this.checkHeldStart(context, server, id, "pickup_rocket warm re-entry", true);
        this.leave(context, server);
        server.runOnServer(s -> s.overworld().getEntity(id).discard());
    }

    private int spawn(ClientGameTestContext context, TestServerContext server, String type) {
        server.runCommand("tp @a 0.5 -60 5.5 0 0");
        context.waitTicks(4);
        server.runCommand("summon jeg:" + type + " 0.5 -60 10.5 {Rotation:[0f,0f],Tags:[\"startup_gate_test\"]}");
        int id = server.computeOnServer(s -> {
            for (Entity entity : s.overworld().getAllEntities()) {
                if (entity instanceof VehicleEntity vehicle && vehicle.entityTags().contains("startup_gate_test")
                        && vehicle.vehicleDataId().getPath().equals(type)) {
                    vehicle.addEnergy(vehicle.maxVehicleEnergy());
                    return vehicle.getId();
                }
            }
            throw new AssertionError(type + " was not summoned");
        });
        context.waitFor(mc -> mc.level.getEntity(id) instanceof VehicleEntity);
        context.waitTicks(5);
        return id;
    }

    private DriveState board(ClientGameTestContext context, TestServerContext server, int id) {
        DriveState before = server.computeOnServer(s -> {
            VehicleEntity vehicle = (VehicleEntity) s.overworld().getEntity(id);
            DriveState initial = this.state(vehicle);
            if (!s.getPlayerList().getPlayers().getFirst().startRiding(vehicle, true, true)) {
                throw new AssertionError("Failed to board " + vehicle.vehicleDataId());
            }
            return initial;
        });
        context.waitFor(mc -> mc.player.getVehicle() != null && mc.player.getVehicle().getId() == id);
        return before;
    }

    private void leave(ClientGameTestContext context, TestServerContext server) {
        server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().stopRiding());
        context.waitFor(mc -> mc.player.getVehicle() == null);
        context.waitTicks(4);
    }

    private DriveState state(TestServerContext server, int id) {
        return server.computeOnServer(s -> this.state((VehicleEntity) s.overworld().getEntity(id)));
    }

    private DriveState state(VehicleEntity vehicle) {
        return new DriveState(vehicle.tickCount, vehicle.position(), vehicle.groundEngineRunning(), vehicle.groundStartupHolding());
    }

    private record DriveState(int tick, Vec3 position, boolean running, boolean holding) {}
}
