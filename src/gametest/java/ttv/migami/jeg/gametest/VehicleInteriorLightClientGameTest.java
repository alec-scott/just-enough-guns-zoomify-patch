package ttv.migami.jeg.gametest;

import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.cabin.CabinMath;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.SupportVehicleEntity;
import ttv.migami.jeg.vehicle.support.SupportModules;
import ttv.migami.jeg.vehicle.util.SupportRig;

/**
 * How the FSV-6 and the CH-47 look lit, for a person to judge (2026-12-03, the user: glass clear on the CH-47 and dark
 * tinted on the FSV-6; lamps glowing only while someone is aboard or the vehicle runs; one lamp lighting each cabin,
 * spreading as a torch's light does rather than showing as a dot). Screenshots interior_*:
 * <ul>
 *     <li>the FSV-6 packed and idle by day (no lamp glow), with a driver at night (lamps lit), its glass up close;</li>
 *     <li>deployed with a lantern fitted, by day and at night, from outside and from its aisle;</li>
 *     <li>the CH-47's cabin at night from the ramp and from the bulkhead, and its cockpit glass from outside by day.</li>
 * </ul>
 */
public class VehicleInteriorLightClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;
    private String truckId;
    private String chinookId;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule doMobSpawning false");
            server.runCommand("gamerule doWeatherCycle false");
            server.runCommand("time set noon");
            server.runCommand("gamemode creative @a");
            server.runOnServer(s -> {
                SupportVehicleEntity truck = ModEntities.TRUCK.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                truck.snapTo(0, G, 0.5, 0, 0);
                truck.addEnergy(truck.maxVehicleEnergy());
                s.overworld().addFreshEntity(truck);
                this.truckId = truck.getUUID().toString();
                var fit = truck.modules().fittings;
                fit.setItem(0, new ItemStack(Items.CHEST));
                fit.setItem(3, new ItemStack(Items.BARREL));
                fit.setItem(4, new ItemStack(Items.CRAFTING_TABLE));
                fit.setItem(SupportModules.BUNK_LEFT, new ItemStack(Items.RED_BED));
                fit.setItem(SupportModules.BUNK_RIGHT, new ItemStack(Items.BLUE_BED));
                fit.setItem(SupportModules.LAMP, new ItemStack(Items.LANTERN));
                fit.setChanged();
                ChinookEntity ch47 = ModEntities.CH47.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                ch47.snapTo(60, G, 0.5, 0, 0);
                s.overworld().addFreshEntity(ch47);
                this.chinookId = ch47.getUUID().toString();
            });
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
                mc.options.cloudStatus().set(CloudStatus.OFF);
                mc.options.particles().set(ParticleStatus.MINIMAL);
            });
            context.waitTicks(20);

            // ---- FSV-6 packed, nobody aboard, engine off, by day: its lamps must not glow.
            this.truckView(context, server, 64, 14, -120, 0, 22, -24);
            context.takeScreenshot("interior_fsv_idle_day_front");
            this.truckView(context, server, 50, 16, 110, 0, 22, 40);
            context.takeScreenshot("interior_fsv_idle_day_rear");
            this.truckView(context, server, 36, 16, -100, 0, 40, -60);
            context.takeScreenshot("interior_fsv_glass_day");
            this.truckView(context, server, 80, 16, 20, 20, 36, 12);
            context.takeScreenshot("interior_fsv_window_day");
            server.runCommand("time set midnight");
            context.waitTicks(20);
            this.truckView(context, server, 50, 16, 110, 0, 22, 40);
            context.takeScreenshot("interior_fsv_idle_night_rear");

            // ---- With a driver at night: lamps lit.
            server.runOnServer(s -> player(s).startRiding(this.truck(s), true, true));
            context.waitTicks(SupportVehicleEntity.START_TICKS + 15);
            server.runOnServer(s -> player(s).stopRiding());
            context.waitTicks(5);
            server.runOnServer(s -> player(s).startRiding(this.truck(s), true, true));
            context.waitTicks(10);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.runOnClient(mc -> { mc.player.setYRot(truckYaw(mc) + 160); mc.player.setXRot(15); });
            context.waitTicks(8);
            context.takeScreenshot("interior_fsv_driven_night_rear");
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            server.runOnServer(s -> {
                player(s).stopRiding();
                player(s).teleportTo(s.overworld(), 14, G, -12, Set.of(), 0, 0, true);
            });
            context.waitTicks(10);

            // ---- Deploy, then the room by night and the whole vehicle by night and day.
            String deploy = server.computeOnServer(s -> {
                SupportVehicleEntity truck = this.truck(s);
                truck.setDeltaMovement(Vec3.ZERO);
                return truck.requestDeploy(player(s)).name();
            });
            context.waitTicks(SupportRig.DEPLOY_TICKS + 30);
            LOG.info("[interior-light] FSV-6 deploy {}: deployed {}", deploy, server.computeOnServer(s -> this.truck(s).isDeployed()));
            this.truckView(context, server, 0, SupportRig.FLOOR_Y, 52, 0, SupportRig.FLOOR_Y + 22, 0);
            context.takeScreenshot("interior_fsv_room_night_aisle");
            this.truckView(context, server, 0, SupportRig.FLOOR_Y, 40, -40, SupportRig.FLOOR_Y + 14, 12);
            context.takeScreenshot("interior_fsv_room_night_left");
            this.truckView(context, server, 0, SupportRig.FLOOR_Y, 40, 40, SupportRig.FLOOR_Y + 14, 12);
            context.takeScreenshot("interior_fsv_room_night_right");
            this.truckView(context, server, 0, SupportRig.FLOOR_Y, 50, 0, SupportRig.FLOOR_Y + 40, 16);
            context.takeScreenshot("interior_fsv_room_night_lamp");
            this.truckView(context, server, 150, 14, 40, 0, 30, 16);
            context.takeScreenshot("interior_fsv_deployed_night_side");
            this.truckView(context, server, -90, 14, -90, 0, 30, 0);
            context.takeScreenshot("interior_fsv_deployed_night_front");
            server.runCommand("time set noon");
            context.waitTicks(20);
            this.truckView(context, server, 150, 14, 40, 0, 30, 16);
            context.takeScreenshot("interior_fsv_deployed_day_side");
            this.truckView(context, server, -90, 14, -90, 0, 30, 0);
            context.takeScreenshot("interior_fsv_deployed_day_front");
            this.truckView(context, server, 0, SupportRig.FLOOR_Y, 52, 0, SupportRig.FLOOR_Y + 22, 0);
            context.takeScreenshot("interior_fsv_room_day_aisle");

            // ---- The CH-47: its cockpit glass by day, then its cabin at night from both ends.
            this.chinookView(context, server, new Vec3(5.0, 0.0, 13.0), new Vec3(0, 3.6, 7.0));
            context.takeScreenshot("interior_ch47_glass_day");
            this.chinookView(context, server, new Vec3(5.5, 0.0, 1.0), new Vec3(1.6, 2.4, 1.0));
            context.takeScreenshot("interior_ch47_window_day");
            server.runCommand("time set midnight");
            context.waitTicks(20);
            // Nobody aboard and shut down: dark.
            this.chinookView(context, server, new Vec3(0.0, 0.0, ChinookEntity.HINGE_Z - 6.0), new Vec3(0, 2.0, 0.0));
            context.takeScreenshot("interior_ch47_empty_night");
            this.chinookView(context, server, new Vec3(0, ChinookEntity.FLOOR_Y, ChinookEntity.HINGE_Z + 0.5),
                    new Vec3(0, 2.6, ChinookEntity.BULKHEAD_Z));
            context.takeScreenshot("interior_ch47_cabin_night_from_ramp");
            this.chinookView(context, server, new Vec3(0, ChinookEntity.FLOOR_Y, ChinookEntity.BULKHEAD_Z - 0.6),
                    new Vec3(0, 2.2, ChinookEntity.HINGE_Z));
            context.takeScreenshot("interior_ch47_cabin_night_from_bulkhead");
            this.chinookView(context, server, new Vec3(0, ChinookEntity.FLOOR_Y, 0.5), new Vec3(0, 4.0, 0.0));
            context.takeScreenshot("interior_ch47_cabin_night_ceiling");
            LOG.info("[interior-light] COMPLETE");
        }
    }

    /** Stand at a point in the FSV-6's frame (model px; feet there) and look at another, as SupportLookClientGameTest. */
    private void truckView(ClientGameTestContext context, TestServerContext server, double x, double y, double z,
                           double tx, double ty, double tz) {
        Vec3[] eyeAndTarget = server.computeOnServer(s -> {
            SupportVehicleEntity truck = this.truck(s);
            Vec3 stand = SupportRig.world(truck, x, y, z);
            player(s).teleportTo(s.overworld(), stand.x, stand.y, stand.z, Set.of(), 0, 0, true);
            return new Vec3[]{stand.add(0, 1.62, 0), SupportRig.world(truck, tx, ty, tz)};
        });
        look(context, eyeAndTarget);
    }

    /** Stand at a point in the CH-47's cabin frame (blocks; feet there) and look at another. */
    private void chinookView(ClientGameTestContext context, TestServerContext server, Vec3 standLocal, Vec3 targetLocal) {
        Vec3[] eyeAndTarget = server.computeOnServer(s -> {
            ChinookEntity ch47 = (ChinookEntity) s.overworld().getEntity(UUID.fromString(this.chinookId));
            var pose = ch47.localToWorld(1.0F);
            Vec3 stand = CabinMath.toWorld(pose, standLocal);
            player(s).teleportTo(s.overworld(), stand.x, stand.y, stand.z, Set.of(), 0, 0, true);
            return new Vec3[]{stand.add(0, 1.62, 0), CabinMath.toWorld(pose, targetLocal)};
        });
        look(context, eyeAndTarget);
    }

    private static void look(ClientGameTestContext context, Vec3[] eyeAndTarget) {
        Vec3 look = eyeAndTarget[1].subtract(eyeAndTarget[0]);
        float yaw = (float) (net.minecraft.util.Mth.atan2(look.z, look.x) * net.minecraft.util.Mth.RAD_TO_DEG) - 90;
        float pitch = (float) (-net.minecraft.util.Mth.atan2(look.y, look.horizontalDistance()) * net.minecraft.util.Mth.RAD_TO_DEG);
        context.waitTicks(6);
        context.runOnClient(mc -> { mc.options.hideGui = true; mc.player.setYRot(yaw); mc.player.setXRot(pitch); });
        context.waitTicks(10);
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private SupportVehicleEntity truck(MinecraftServer server) {
        return (SupportVehicleEntity) server.overworld().getEntity(UUID.fromString(this.truckId));
    }

    private static float truckYaw(net.minecraft.client.Minecraft mc) {
        for (var entity : mc.level.entitiesForRendering()) if (entity instanceof SupportVehicleEntity t) return t.getYRot();
        return 0;
    }
}
