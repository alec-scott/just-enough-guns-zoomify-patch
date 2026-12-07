package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.ChinookSling;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Regression test for CH-47 slung load survival (01a245df): carrying a vehicle high, flying at full speed with hard
 * turns, and setting it down gently must deal zero fall/impact damage; releasing a slung load from height must still
 * deal real fall damage on impact.
 */
public class Ch47SlingCarryClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("gamerule advance_time false");
            server.runCommand("time set noon");
            server.runCommand("tp @p 0.5 -55 0.5");
            server.runCommand("summon jeg:pickup 0.5 -60 10.5");
            server.runCommand("summon jeg:ch47 0.5 -51.5 9.9");
            context.waitTicks(20);
            server.runCommand("ride @p mount @e[type=jeg:ch47,limit=1]");
            context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
            context.waitTicks(20);

            float before = this.pickupHealth(server);

            // 1. Hook pickup, climb high, fly full speed with turns, set down gently, release.
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(70);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(5);
            if (server.computeOnServer(s -> this.chinook(s).sling().state()) != ChinookSling.CARRYING) {
                throw new AssertionError("pickup was not hooked");
            }
            context.getInput().holdKey(options -> options.keyJump);
            context.waitTicks(60);
            context.getInput().releaseKey(options -> options.keyJump);
            context.getInput().holdKey(options -> options.keyUp);
            context.getInput().holdKey(options -> options.keyLeft);
            context.waitTicks(40);
            context.getInput().releaseKey(options -> options.keyLeft);
            context.getInput().holdKey(options -> options.keyRight);
            context.waitTicks(40);
            context.getInput().releaseKey(options -> options.keyRight);
            context.getInput().releaseKey(options -> options.keyUp);
            context.getInput().holdKey(KeyBindings.VEHICLE_BRAKE_DESCEND);
            context.waitTicks(140);
            context.getInput().releaseKey(KeyBindings.VEHICLE_BRAKE_DESCEND);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(5);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(20);

            float afterCarry = this.pickupHealth(server);
            LOG.info("[ch47-sling-carry] gentle set-down pickup health: {} -> {}", before, afterCarry);
            if (afterCarry < before - 0.1F) {
                throw new AssertionError("carried pickup took damage on gentle set-down: " + before + " -> " + afterCarry);
            }

            // 2. Re-hook, climb high, and release in mid-air: a real drop from height must still damage it.
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(5);
            if (server.computeOnServer(s -> this.chinook(s).sling().state()) != ChinookSling.CARRYING) {
                throw new AssertionError("pickup was not re-hooked for drop check");
            }
            context.getInput().holdKey(options -> options.keyJump);
            context.waitTicks(70);
            context.getInput().releaseKey(options -> options.keyJump);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(5);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(80);

            float afterDrop = this.pickupHealth(server);
            LOG.info("[ch47-sling-carry] mid-air drop pickup health: {} -> {}", afterCarry, afterDrop);
            if (afterDrop >= afterCarry - 5.0F) {
                throw new AssertionError("pickup dropped from height should take real fall damage: " + afterCarry + " -> " + afterDrop);
            }
            LOG.info("[ch47-sling-carry] COMPLETE");
        }
    }

    private ChinookEntity chinook(net.minecraft.server.MinecraftServer server) {
        return server.overworld().getEntitiesOfClass(ChinookEntity.class,
                new net.minecraft.world.phys.AABB(-512, -128, -512, 512, 320, 512)).getFirst();
    }

    private float pickupHealth(TestServerContext server) {
        return server.computeOnServer(s -> {
            for (VehicleEntity v : s.overworld().getEntitiesOfClass(VehicleEntity.class,
                    new net.minecraft.world.phys.AABB(-512, -128, -512, 512, 320, 512))) {
                if ("pickup".equals(v.vehicleDataId().getPath())) {
                    return v.vehicleHealth();
                }
            }
            throw new AssertionError("pickup missing");
        });
    }
}
