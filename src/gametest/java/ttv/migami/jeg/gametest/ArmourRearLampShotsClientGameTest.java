package ttv.migami.jeg.gametest;

import java.util.Locale;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.SupportVehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.support.SupportModules;
import ttv.migami.jeg.vehicle.util.SupportRig;

/**
 * Shots to look at, with only the brake and reverse flags as a gate: each crewed road hull alone, seen from behind at
 * lamp height with the GUI (and so the chat) hidden, idle, braking and reversing at midnight and noon, the LAV-AD from
 * the front, and the deployed FSV-6's beacons from the front quarter. Files are named lampshot_what_night or _noon.
 */
public class ArmourRearLampShotsClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;
    private static final double Z = 6.5D;

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("weather clear");
            server.runCommand("gamemode spectator @a");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
            });
            Object[][] hulls = {{"lav25", ModEntities.LAV25.get(), 3.0D}, {"lavad", ModEntities.LAVAD.get(), 3.0D},
                    {"lav150", ModEntities.LAV150.get(), 2.9D}, {"yx100", ModEntities.YX100.get(), 3.3D},
                    {"bmp2", ModEntities.BMP2.get(), 3.2D}, {"plz05", ModEntities.PLZ05.get(), 2.8D},
                    {"pickup", ModEntities.PICKUP.get(), 2.2D}};
            for (Object[] hull : hulls) {
                String name = (String) hull[0];
                int id = server.computeOnServer(s -> {
                    @SuppressWarnings("unchecked")
                    EntityType<? extends VehicleEntity> type = (EntityType<? extends VehicleEntity>) hull[1];
                    var level = s.overworld();
                    VehicleEntity vehicle = type.create(level, EntitySpawnReason.COMMAND);
                    vehicle.snapTo(0.0D, G, Z, 180.0F, 0.0F);
                    vehicle.addEnergy(vehicle.maxVehicleEnergy());
                    level.addFreshEntity(vehicle);
                    var driver = EntityType.HUSK.create(level, EntitySpawnReason.COMMAND);
                    driver.setNoAi(true);
                    driver.setSilent(true);
                    driver.snapTo(0.0D, G, Z, 0, 0);
                    level.addFreshEntity(driver);
                    driver.addTag(ttv.migami.jeg.vehicle.ai.EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
                    driver.startRiding(vehicle, true, true);
                    return vehicle.getId();
                });
                this.camera(server, 0.0D, G - 0.8D, Z + 9.0D, 180.0F, 1.0F);
                for (String time : new String[]{"midnight", "noon"}) {
                    String tag = time.equals("midnight") ? "night" : "noon";
                    server.runCommand("time set " + time);
                    context.waitTicks(30);
                    if (tag.equals("night")) context.takeScreenshot("lampshot_" + name + "_idle_" + tag);
                    boolean braked = this.drive(context, server, id, name + "_brake_" + tag, true);
                    boolean reversed = this.drive(context, server, id, name + "_reverse_" + tag, false);
                    LOGGER.info("[lampshots] {} {}: braking flag {}, reversing flag {}", name, tag, braked, reversed);
                    if (!braked) failures.append(name).append(' ').append(tag).append(": never braking\n");
                    if (!reversed) failures.append(name).append(' ').append(tag).append(": never reversing\n");
                }
                server.runCommand("time set midnight");
                for (double away : new double[]{2.5D, 6.0D}) {
                    this.camera(server, 0.0D, G - 0.7D, Z + (double) hull[2] + away, 180.0F, 0.0F);
                    context.waitTicks(30);
                    boolean close = this.drive(context, server, id, name + "_reverse_close" + (int) away + "_night", false);
                    if (!close) failures.append(name).append(": never reversing at ").append(away).append('\n');
                }
                if (name.equals("lavad")) {
                    this.camera(server, 0.0D, G - 0.7D, Z - 9.0D, 0.0F, 1.0F);
                    for (String time : new String[]{"midnight", "noon"}) {
                        server.runCommand("time set " + time);
                        context.waitTicks(30);
                        context.takeScreenshot("lampshot_lavad_front_" + (time.equals("midnight") ? "night" : "noon"));
                    }
                }
                server.runOnServer(s -> {
                    var vehicle = s.overworld().getEntity(id);
                    vehicle.getPassengers().forEach(p -> p.discard());
                    vehicle.discard();
                });
                context.waitTicks(5);
            }

            server.runCommand("gamemode creative @a");
            String[] truckId = new String[1];
            server.runOnServer(s -> {
                SupportVehicleEntity truck = ModEntities.TRUCK.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                truck.snapTo(0, G, 0.5, 0, 0);
                truck.addEnergy(truck.maxVehicleEnergy());
                s.overworld().addFreshEntity(truck);
                truckId[0] = truck.getUUID().toString();
                var fit = truck.modules().fittings;
                fit.setItem(SupportModules.LAMP, new ItemStack(Items.LANTERN));
                fit.setItem(SupportModules.ROOF, new ItemStack(Items.BEACON));
                truck.modules().setBeaconEffect(BeaconMenu.encodeEffect(MobEffects.SPEED));
                fit.setChanged();
            });
            context.waitTicks(10);
            server.runOnServer(s -> player(s).teleportTo(s.overworld(), 14, G, -12, Set.of(), 0, 0, true));
            context.waitTicks(10);
            String status = server.computeOnServer(s -> truck(s, truckId[0]).requestDeploy(player(s)).name());
            context.waitTicks(SupportRig.DEPLOY_TICKS + 30);
            boolean deployed = server.computeOnServer(s -> truck(s, truckId[0]).isDeployed());
            LOGGER.info("[lampshots] FSV-6 deploy {}: deployed {}", status, deployed);
            if (!deployed) failures.append("FSV-6 did not deploy: ").append(status).append('\n');
            server.runCommand("gamemode spectator @a");
            this.camera(server, 6.0D, G + 3.4D, 8.5D, 135.0F, 12.0F);
            for (String time : new String[]{"midnight", "noon"}) {
                server.runCommand("time set " + time);
                context.waitTicks(30);
                for (int k = 0; k < 3; k++) {
                    context.takeScreenshot("lampshot_fsv6_deployed_" + (time.equals("midnight") ? "night" : "noon") + "_" + k);
                    context.waitTicks(11);
                }
            }
        }
        if (failures.length() > 0) {
            LOGGER.error("[lampshots] FAILED: {}", failures);
            throw new AssertionError(failures.toString());
        }
        LOGGER.info("[lampshots] COMPLETE");
    }

    private void camera(TestServerContext server, double x, double y, double z, float yaw, float pitch) {
        server.runCommand(String.format(Locale.ROOT, "tp @a %.2f %.2f %.2f %.1f %.1f", x, y, z, yaw, pitch));
    }

    /** Drives the hull a little forward then brakes, or backs it, and shoots the first tick the client flag is up. */
    private boolean drive(ClientGameTestContext context, TestServerContext server, int id, String shot, boolean brake) {
        boolean flagged = false;
        for (int tick = 0; tick < 24 && !flagged; tick++) {
            double speed = brake ? (tick < 10 ? 0.12D : Math.max(0.0D, 0.12D - (tick - 10) * 0.02D)) : -0.1D;
            server.runOnServer(s -> {
                var vehicle = s.overworld().getEntity(id);
                vehicle.snapTo(vehicle.getX(), G, vehicle.getZ() - speed, 180.0F, 0.0F);
            });
            context.waitTick();
            if (tick > (brake ? 11 : 3)) {
                flagged = context.computeOnClient(mc -> {
                    VehicleEntity v = (VehicleEntity) mc.level.getEntity(id);
                    return brake ? v.clientBraking() : v.clientReversing();
                });
            }
        }
        if (flagged) context.takeScreenshot("lampshot_" + shot);
        server.runOnServer(s -> {
            var vehicle = s.overworld().getEntity(id);
            vehicle.snapTo(0.0D, G, Z, 180.0F, 0.0F);
        });
        context.waitTicks(25);
        return flagged;
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static SupportVehicleEntity truck(MinecraftServer server, String id) {
        return (SupportVehicleEntity) server.overworld().getEntity(java.util.UUID.fromString(id));
    }
}
