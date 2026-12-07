package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.client.render.AircraftLights;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The speedboat's lamps at night (the lighting check, 2026-12-06: red, green, masthead and stern lamps and the
 * searchlight showed nothing under Photon with the driver aboard; their halos were 0.12-0.14 block, a few pixels at the
 * chase camera's 5 blocks). Dark unmanned, lit with a player aboard at midnight, every lamp at least 0.3 block, the
 * searchlight lighting the water, and dark again by day.
 */
public class SpeedboatNightLightsClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final float MIN_LAMP_SIZE = 0.3F;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("weather clear");
            server.runCommand("time set midnight");
            server.runCommand("fill -12 -61 -12 12 -61 12 minecraft:water");
            server.runCommand("tp @a 0.5 -59 -6 0 5");
            context.waitTicks(10);
            int id = server.computeOnServer(s -> {
                VehicleEntity boat = ModEntities.SPEEDBOAT.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                boat.snapTo(0.5D, -60.6D, 0.5D, 0.0F, 0.0F);
                s.overworld().addFreshEntity(boat);
                return boat.getId();
            });
            context.runOnClient(mc -> mc.options.hideGui = true);
            context.waitTicks(80);
            boolean unmannedOn = context.computeOnClient(mc -> AircraftLights.lampsOn((VehicleEntity) mc.level.getEntity(id)));
            server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0)
                    .startRiding((VehicleEntity) s.overworld().getEntity(id), true, true));
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
            context.waitTicks(80);
            float[] night = context.computeOnClient(mc -> {
                VehicleEntity boat = (VehicleEntity) mc.level.getEntity(id);
                var set = AircraftLights.forVehicle(boat);
                float smallest = Float.MAX_VALUE;
                for (var lamp : set.lights()) smallest = Math.min(smallest, lamp.size());
                return new float[]{AircraftLights.lampsOn(boat) ? 1 : 0, AircraftLights.searchlightLevel(boat, set.searchlight(), 1.0F),
                        smallest, AircraftLights.spots().size()};
            });
            context.takeScreenshot("speedboat_lamps_night_front");
            int camId = server.computeOnServer(s -> {
                ArmorStand stand = EntityType.ARMOR_STAND.create(s.overworld(), EntitySpawnReason.COMMAND);
                stand.setInvisible(true);
                stand.setNoGravity(true);
                stand.setPos(0.5D, -50.0D, 20.5D);
                s.overworld().addFreshEntity(stand);
                return stand.getId();
            });
            context.waitTicks(10);
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.setCameraEntity(mc.level.getEntity(camId));
            });
            this.outside(context, server, camId, new Vec3(0.5D, -58.0D, 9.5D), "bow", "night", id);
            this.outside(context, server, camId, new Vec3(8.5D, -58.5D, 0.5D), "port", "night", id);
            this.outside(context, server, camId, new Vec3(-7.5D, -58.5D, 0.5D), "starboard", "night", id);
            this.outside(context, server, camId, new Vec3(0.5D, -58.5D, -8.5D), "stern", "night", id);
            this.outside(context, server, camId, new Vec3(7.0D, -55.0D, -5.0D), "beam", "night", id);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitTicks(10);
            context.takeScreenshot("speedboat_lamps_night_back");
            server.runCommand("time set noon");
            context.waitTicks(80);
            int daySpots = context.computeOnClient(mc -> AircraftLights.spots().size());
            float dayBeam = context.computeOnClient(mc -> {
                VehicleEntity boat = (VehicleEntity) mc.level.getEntity(id);
                return AircraftLights.searchlightLevel(boat, AircraftLights.forVehicle(boat).searchlight(), 1.0F);
            });
            context.takeScreenshot("speedboat_lamps_day_back");
            this.outside(context, server, camId, new Vec3(0.5D, -58.0D, 9.5D), "bow", "noon", id);
            this.outside(context, server, camId, new Vec3(7.0D, -55.0D, -5.0D), "beam", "noon", id);
            context.runOnClient(mc -> mc.setCameraEntity(mc.player));
            context.runOnClient(mc -> {
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
            });
            LOGGER.info("[speedboat-lights] unmanned on {}, aboard on {} beam {} smallest lamp {} spots {}, day spots {} beam {}",
                    unmannedOn, night[0], night[1], night[2], night[3], daySpots, dayBeam);
            if (unmannedOn) throw new AssertionError("the unmanned speedboat's lamps are on");
            if (night[0] <= 0 || night[1] < 0.5F) throw new AssertionError("the speedboat with a player aboard is not lit at midnight");
            if (night[2] < MIN_LAMP_SIZE) {
                throw new AssertionError("a speedboat lamp's halo is " + night[2] + " block, too small to see under a shader pack");
            }
            if (night[3] < 1) throw new AssertionError("the speedboat's searchlight does not light the water at night");
            if (daySpots != 0 || dayBeam > 0) throw new AssertionError("the speedboat's lamps are lit by day");
        }
        LOGGER.info("[speedboat-lights] COMPLETE");
    }

    private static final Vec3 BOAT_FOCUS = new Vec3(0.5D, -60.0D, 0.5D);

    /** A shot of the crewed boat from outside: the camera is a marker stand moved to `eye`, the driver stays aboard. */
    private void outside(ClientGameTestContext context, TestServerContext server, int camId, Vec3 eye, String view, String when, int boatId) {
        Vec3 focus = view.equals("beam") ? new Vec3(0.5D, -60.3D, 18.0D) : BOAT_FOCUS;
        server.runOnServer(s -> {
            var stand = s.overworld().getEntity(camId);
            double dx = focus.x - eye.x, dy = focus.y - eye.y, dz = focus.z - eye.z;
            float yaw = (float) (Math.toDegrees(Math.atan2(-dx, dz)));
            float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
            stand.snapTo(eye.x, eye.y - 1.7125D, eye.z, yaw, pitch);
            stand.setYHeadRot(yaw);
        });
        context.waitTicks(12);
        for (int tries = 0; tries < 40; tries++) {
            float dome = context.computeOnClient(mc -> {
                VehicleEntity boat = (VehicleEntity) mc.level.getEntity(boatId);
                for (var lamp : AircraftLights.forVehicle(boat).lights()) {
                    if (lamp.kind() == AircraftLights.Kind.BEACON) {
                        return AircraftLights.flash(boat, lamp, mc.level.getGameTime() / 20.0F, AircraftLights.seed(boat));
                    }
                }
                return 1.0F;
            });
            if (dome >= 0.6F) break;
            context.waitTick();
        }
        String name = "speedboat_out_" + view + "_" + when;
        context.takeScreenshot(name);
        try {
            var img = javax.imageio.ImageIO.read(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir()
                    .resolve("screenshots").toFile().listFiles((d, f) -> f.endsWith("_" + name + ".png"))[0]);
            double all = 0, sky = 0;
            long n = 0, ns = 0;
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    int c = img.getRGB(x, y);
                    double l = 0.299D * ((c >> 16) & 255) + 0.587D * ((c >> 8) & 255) + 0.114D * (c & 255);
                    all += l;
                    n++;
                    if (y < img.getHeight() / 10) {
                        sky += l;
                        ns++;
                    }
                }
            }
            LOGGER.info("[speedboat-lights] {} mean luminance {} top-strip {}", name, all / n, sky / ns);
        } catch (Exception e) {
            LOGGER.info("[speedboat-lights] {} luminance unreadable: {}", name, e.toString());
        }
    }
}
