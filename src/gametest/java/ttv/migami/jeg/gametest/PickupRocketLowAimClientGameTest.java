package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.PickupRocketEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;

/**
 * The rocket technical lays down to 7 degrees (was 10, the player's request for closer shots, 2026-12-08): asked below
 * level the pod stops at 7, a ripple there leaves its own truck unharmed, and on flat ground it lands clearly closer
 * than a ripple at the old 10-degree floor.
 */
public class PickupRocketLowAimClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.renderDistance().set(12));
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(100);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("gamerule doDaylightCycle false");
            server.runCommand("gamerule doMobSpawning false");
            server.runCommand("forceload add -16 -16 16 900");
            int id = this.board(context, server);

            this.reload(context, server, id);
            this.look(context, id, 15.0F);
            context.waitTicks(100);
            float low = server.computeOnServer(s -> ((PickupRocketEntity) s.overworld().getEntity(id)).elevation(1.0F));
            LOGGER.info("[pickup-low-aim] asked 15 degrees down, laid at {}", low);
            check(Math.abs(low - 5.0F) < 0.15F, "the pod must stop at 5 degrees, laid " + low);
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("pickup_rocket_5deg_hud");
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitTicks(10);
            context.takeScreenshot("pickup_rocket_5deg_model");
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            float before = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(id)).vehicleHealth());
            double near = this.ripple(context, server, id);
            float after = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(id)).vehicleHealth());

            this.reload(context, server, id);
            this.look(context, id, -7.0F);
            context.waitTicks(100);
            float old = server.computeOnServer(s -> ((PickupRocketEntity) s.overworld().getEntity(id)).elevation(1.0F));
            double far = this.ripple(context, server, id);

            LOGGER.info("[pickup-low-aim] median flat-ground hit: {} blocks at {} deg, {} blocks at {} deg; hull {} -> {}",
                    String.format("%.1f", near), low, String.format("%.1f", far), old, before, after);
            check(after >= before, "a ripple at 5 degrees over the cab must not strike its own truck: " + before + " -> " + after);
            check(near > 100.0D && near < far * 0.85D, "5 degrees must land clearly closer than 7: " + near + " vs " + far);
            server.runCommand("ride @a dismount");
            server.runCommand("kill @e[tag=pickup_test]");
            LOGGER.info("[pickup-low-aim] COMPLETE");
        } catch (Throwable failure) {
            LOGGER.error("[pickup-low-aim] FAILED: {}", failure.getMessage());
            throw failure;
        }
    }

    private void reload(ClientGameTestContext context, TestServerContext server, int id) {
        server.runOnServer(s -> ((VehicleEntity) s.overworld().getEntity(id)).vehicleInventory()
                .setItem(0, new ItemStack(ModItems.ROCKET_107MM_HE.get(), 12)));
        context.getInput().pressKey(KeyBindings.RELOAD);
        context.waitTicks(180);
        int loaded = server.computeOnServer(s -> ((PickupRocketEntity) s.overworld().getEntity(id)).rocketsLoaded());
        check(loaded == 12, "R must load all twelve tubes, loaded " + loaded);
    }

    /** Ripples all twelve and returns the median distance ahead at which they burst. */
    private double ripple(ClientGameTestContext context, TestServerContext server, int id) {
        double startZ = server.computeOnServer(s -> s.overworld().getEntity(id).getZ());
        Map<Integer, Vec3> flying = new HashMap<>();
        List<Double> hits = new ArrayList<>();
        int[] seen = {0};
        context.getInput().holdKey(options -> options.keyAttack);
        for (int tick = 0; tick < 400 && (seen[0] < 12 || !flying.isEmpty()); tick++) {
            context.waitTick();
            if (seen[0] >= 12) {
                context.getInput().releaseKey(options -> options.keyAttack);
            }
            server.runOnServer(s -> {
                Map<Integer, Vec3> now = new HashMap<>();
                for (Entity entity : s.overworld().getAllEntities()) {
                    if (entity instanceof ShellEntity) {
                        now.put(entity.getId(), entity.position());
                        if (entity.addTag("low_aim_seen")) {
                            seen[0]++;
                        }
                    }
                }
                flying.forEach((shell, last) -> {
                    if (!now.containsKey(shell)) {
                        hits.add(last.z - startZ);
                    }
                });
                flying.clear();
                flying.putAll(now);
            });
        }
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(20);
        check(hits.size() == 12, "all twelve rockets must burst, " + hits.size() + " did (" + seen[0] + " fired)");
        hits.sort(Double::compare);
        LOGGER.info("[pickup-low-aim] bursts ahead: {}", hits);
        return (hits.get(5) + hits.get(6)) / 2.0D;
    }

    private int board(ClientGameTestContext context, TestServerContext server) {
        server.runCommand("tp @a 0.5 -60 -4.5 0 0");
        context.waitTicks(10);
        server.runCommand("summon jeg:pickup_rocket 0.5 -60 0.5 {Rotation:[0f,0f],Tags:[\"pickup_test\"]}");
        context.waitTicks(10);
        int id = server.computeOnServer(s -> {
            for (Entity entity : s.overworld().getAllEntities()) {
                if (entity instanceof PickupRocketEntity vehicle && entity.entityTags().contains("pickup_test")) {
                    vehicle.addEnergy(vehicle.maxVehicleEnergy());
                    return entity.getId();
                }
            }
            throw new AssertionError("pickup_rocket was not summoned");
        });
        server.runOnServer(s -> check(s.getPlayerList().getPlayers().get(0).startRiding(s.overworld().getEntity(id), true, true),
                "the player must board the rocket technical"));
        context.waitTicks(80);
        context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
        return id;
    }

    private void look(ClientGameTestContext context, int id, float pitch) {
        context.runOnClient(mc -> {
            mc.player.setYRot(mc.level.getEntity(id).getYRot());
            mc.player.setXRot(pitch);
        });
        context.waitTicks(3);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
