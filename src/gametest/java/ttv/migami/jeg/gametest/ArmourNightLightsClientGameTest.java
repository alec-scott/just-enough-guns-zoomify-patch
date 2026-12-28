package ttv.migami.jeg.gametest;

import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.client.render.AircraftLights;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Fleet plan Phase 0.8, the armoured vehicles' lights. A BMP-2, a PLZ-05, a YX-100 and a LAV-150, each with a husk at the
 * controls, and an uncrewed YX-100 stand side by side at midnight. Fails unless the crewed ones are lit and throw their
 * headlamp beams at night, the uncrewed one is dark, the beams are off by day, and a hull that slows or reverses shows
 * bright tail lamps on the client. Screenshots from outside, at night and by day, and from the BMP-2 driver's seat.
 */
public class ArmourNightLightsClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamemode spectator @a");
            server.runCommand("time set midnight");
            server.runCommand("tp @a 6.5 -55 -30 0 10");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
            });
            context.waitTicks(10);
            int[] ids = server.computeOnServer(s -> {
                var level = s.overworld();
                Object[][] spawns = {{ModEntities.BMP2.get(), -13.5D, true}, {ModEntities.PLZ05.get(), -5.5D, true},
                        {ModEntities.YX100.get(), 2.5D, true}, {ModEntities.LAV150.get(), 10.5D, true},
                        {ModEntities.LAV25.get(), 18.5D, true}, {ModEntities.LAVAD.get(), 26.5D, true},
                        {ModEntities.YX100.get(), 34.5D, false}};
                int[] out = new int[spawns.length];
                for (int i = 0; i < spawns.length; i++) {
                    @SuppressWarnings("unchecked")
                    EntityType<? extends VehicleEntity> type = (EntityType<? extends VehicleEntity>) spawns[i][0];
                    VehicleEntity vehicle = type.create(level, EntitySpawnReason.COMMAND);
                    vehicle.snapTo((double) spawns[i][1], G, 6.5D, 180.0F, 0.0F);
                    vehicle.addEnergy(vehicle.maxVehicleEnergy());
                    level.addFreshEntity(vehicle);
                    if ((boolean) spawns[i][2]) {
                        var driver = EntityType.HUSK.create(level, EntitySpawnReason.COMMAND);
                        driver.setNoAi(true);
                        driver.setSilent(true);
                        driver.snapTo(vehicle.getX(), vehicle.getY(), vehicle.getZ(), 0, 0);
                        level.addFreshEntity(driver);
                        // Since yftm.22 only a player or tagged crew may drive or man a gun.
                        driver.addTag(ttv.migami.jeg.vehicle.ai.EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
                        driver.startRiding(vehicle, true, true);
                    }
                    out[i] = vehicle.getId();
                }
                return out;
            });
            context.waitTicks(60);
            context.takeScreenshot("armour_lights_night");
            float[][] night = context.computeOnClient(mc -> this.levels(mc, ids));
            server.runCommand("time set noon");
            context.waitTicks(60);
            context.takeScreenshot("armour_lights_day");
            float[][] day = context.computeOnClient(mc -> this.levels(mc, ids));
            String[] names = {"BMP-2", "PLZ-05", "YX-100", "LAV-150", "LAV-25", "LAV-AD", "uncrewed YX-100"};
            for (int i = 0; i < ids.length; i++) {
                LOGGER.info(String.format(Locale.ROOT, "[armour-lights] %s: powered %s/%s, beam night %.2f, day %.2f",
                        names[i], night[i][0] > 0, day[i][0] > 0, night[i][1], day[i][1]));
                boolean crewed = i < 6;
                if (crewed && (night[i][0] <= 0 || night[i][1] < 0.5F)) failures.append(names[i]).append(": not lit with its beam at night\n");
                if (!crewed && (night[i][0] > 0 || night[i][1] > 0)) failures.append(names[i]).append(": lit with nobody at the controls\n");
                if (day[i][1] > 0.01F) failures.append(names[i]).append(": beam on by day\n");
            }

            // Every road hull has its tail lamps, and its reversing lamps (the LAV-AD once had no lamps at all).
            for (int i = 0; i < 6; i++) {
                int idx = i;
                boolean[] has = context.computeOnClient(mc -> {
                    var set = AircraftLights.forVehicle((VehicleEntity) mc.level.getEntity(ids[idx]));
                    boolean brake = false, reverse = false;
                    if (set != null) {
                        for (var light : set.lights()) {
                            brake |= light.kind() == AircraftLights.Kind.BRAKE;
                            reverse |= light.kind() == AircraftLights.Kind.REVERSE;
                        }
                    }
                    return new boolean[]{brake, reverse};
                });
                if (!has[0]) failures.append(names[i]).append(": no brake lamps\n");
                if (i >= 2 && !has[1]) failures.append(names[i]).append(": no reversing lamps\n");
            }

            // YX-100 and all four pickup variants carry fitted headlamp, brake and reversing lenses, and pickup's
            // brake lens sits below its middle white reversing strip.
            int[] variantIds = server.computeOnServer(s -> {
                var level = s.overworld();
                @SuppressWarnings("unchecked")
                EntityType<? extends VehicleEntity>[] types = new EntityType[]{
                        ModEntities.PICKUP.get(), ModEntities.PICKUP_HMG.get(),
                        ModEntities.PICKUP_ROCKET.get(), ModEntities.PICKUP_TOW.get()};
                int[] out = new int[types.length];
                for (int i = 0; i < types.length; i++) {
                    VehicleEntity v = types[i].create(level, EntitySpawnReason.COMMAND);
                    v.snapTo(-21.5D - i * 6.0D, G, 6.5D, 180.0F, 0.0F);
                    v.addEnergy(v.maxVehicleEnergy());
                    level.addFreshEntity(v);
                    var driver = EntityType.HUSK.create(level, EntitySpawnReason.COMMAND);
                    driver.setNoAi(true);
                    driver.setSilent(true);
                    driver.snapTo(v.getX(), v.getY(), v.getZ(), 0, 0);
                    level.addFreshEntity(driver);
                    driver.addTag(ttv.migami.jeg.vehicle.ai.EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
                    driver.startRiding(v, true, true);
                    out[i] = v.getId();
                }
                return out;
            });
            context.waitTicks(30);
            String[] pickupNames = {"pickup", "pickup_hmg", "pickup_rocket", "pickup_tow"};
            for (int i = 0; i < variantIds.length; i++) {
                int vid = variantIds[i];
                String err = context.computeOnClient(mc -> checkFittedLenses((VehicleEntity) mc.level.getEntity(vid), true));
                if (err != null) failures.append(pickupNames[i]).append(": ").append(err).append('\n');
            }
            String yxErr = context.computeOnClient(mc -> checkFittedLenses((VehicleEntity) mc.level.getEntity(ids[2]), false));
            if (yxErr != null) failures.append("YX-100: ").append(yxErr).append('\n');

            // Close-up front and rear (idle, braking, reversing) shots of YX-100, base pickup, and LAV-25 (angled rear).
            int[] focusIds = {ids[2], variantIds[0]};
            String[] focusNames = {"yx100", "pickup"};
            double[] focusX = {2.5D, -21.5D};
            double[] focusRearDist = {6.5D, 5.2D};
            double[] focusFrontDist = {6.5D, 5.2D};
            for (int f = 0; f < focusIds.length; f++) {
                int fid = focusIds[f];
                String fname = focusNames[f];
                double fx = focusX[f];
                for (String time : new String[]{"midnight", "noon"}) {
                    String tag = time.equals("midnight") ? "night" : "noon";
                    server.runCommand("time set " + time);
                    server.runCommand(String.format(Locale.ROOT, "tp @a %.2f %.2f %.2f 0 4", fx, G + 0.6D, 6.5D - focusFrontDist[f]));
                    context.waitTicks(20);
                    context.takeScreenshot("armour_lights_" + fname + "_front_" + tag);
                    server.runCommand(String.format(Locale.ROOT, "tp @a %.2f %.2f %.2f 180 4", fx, G + 0.6D, 6.5D + focusRearDist[f]));
                    context.waitTicks(20);
                    context.takeScreenshot("armour_lights_" + fname + "_rear_idle_" + tag);
                    boolean braked = this.driveAndShoot(context, server, fid, fx, "armour_lights_" + fname + "_rear_brake_" + tag, true);
                    boolean reversed = this.driveAndShoot(context, server, fid, fx, "armour_lights_" + fname + "_rear_reverse_" + tag, false);
                    LOGGER.info("[armour-lights] {} {}: brake={}, reverse={}", fname, tag, braked, reversed);
                    if (!braked) failures.append(fname).append(' ').append(tag).append(": slowing never lit brake lamps\n");
                    if (!reversed) failures.append(fname).append(' ').append(tag).append(": backing never registered reversing\n");
                }
            }
            // Angled rear quarter shots of LAV-25 (matching the user's report angle) at night: idle, brake, reverse.
            server.runCommand("time set midnight");
            server.runCommand(String.format(Locale.ROOT, "tp @a %.2f %.2f %.2f 145 18", 18.5D + 3.2D, G + 2.4D, 6.5D + 5.2D));
            context.waitTicks(20);
            context.takeScreenshot("armour_lights_lav25_rear_angled_idle_night");
            boolean lavBraked = this.driveAndShoot(context, server, ids[4], 18.5D, "armour_lights_lav25_rear_angled_brake_night", true);
            boolean lavRev = this.driveAndShoot(context, server, ids[4], 18.5D, "armour_lights_lav25_rear_angled_reverse_night", false);
            if (!lavBraked) failures.append("LAV-25: slowing never lit brake lamps\n");
            if (!lavRev) failures.append("LAV-25: backing never registered reversing\n");
            server.runOnServer(s -> {
                for (int vid : variantIds) {
                    var v = s.overworld().getEntity(vid);
                    if (v != null) {
                        v.getPassengers().forEach(p -> p.discard());
                        v.discard();
                    }
                }
            });

            // Brake and reversing lamps follow the hull's motion: slowing, then backing.
            server.runCommand("time set midnight");
            boolean[] braking = {false, false};
            for (int tick = 0; tick < 30; tick++) {
                double speed = tick < 15 ? 0.4D : 0.4D - (tick - 15) * 0.03D;
                int step = tick;
                server.runOnServer(s -> {
                    VehicleEntity bmp = (VehicleEntity) s.overworld().getEntity(ids[0]);
                    bmp.snapTo(bmp.getX(), G, bmp.getZ() - speed, 180.0F, 0.0F);
                });
                context.waitTick();
                if (step > 18) {
                    braking[0] |= context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(ids[0])).clientBraking());
                }
            }
            for (int tick = 0; tick < 15; tick++) {
                server.runOnServer(s -> {
                    VehicleEntity bmp = (VehicleEntity) s.overworld().getEntity(ids[0]);
                    bmp.snapTo(bmp.getX(), G, bmp.getZ() + 0.2D, 180.0F, 0.0F);
                });
                context.waitTick();
                braking[1] |= context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(ids[0])).clientReversing());
            }
            LOGGER.info("[armour-lights] BMP-2 slowing showed braking {}, backing showed reversing {}", braking[0], braking[1]);
            if (!braking[0]) failures.append("BMP-2: slowing never lit the brake lamps\n");
            if (!braking[1]) failures.append("BMP-2: backing never registered as reversing\n");

            // From the driver's seat at night: the player takes the BMP-2's controls from the husk.
            server.runOnServer(s -> {
                VehicleEntity bmp = (VehicleEntity) s.overworld().getEntity(ids[0]);
                bmp.getPassengers().forEach(p -> p.discard());
            });
            context.waitTicks(5);
            server.runCommand("gamemode survival @a");
            server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).startRiding((VehicleEntity) s.overworld().getEntity(ids[0]), true, true));
            context.waitTicks(40);
            context.takeScreenshot("armour_lights_bmp2_driver_night");
        }
        if (failures.length() > 0) {
            LOGGER.error("[armour-lights] FAILED: {}", failures);
            throw new AssertionError(failures.toString());
        }
        LOGGER.info("[armour-lights] COMPLETE");
    }

    private static String checkFittedLenses(VehicleEntity vehicle, boolean brakeBelowReverse) {
        if (vehicle == null) return "entity missing";
        var set = AircraftLights.forVehicle(vehicle);
        if (set == null || set.searchlight() == null) return "missing LightSet or searchlight";
        int head = 0, brake = 0, reverse = 0;
        float brakeY = Float.NaN, reverseY = Float.NaN;
        for (var light : set.lights()) {
            if (light.lens() == null) return "light " + light.kind() + " missing fitted lens";
            if (light.kind() == AircraftLights.Kind.POSITION) head++;
            if (light.kind() == AircraftLights.Kind.BRAKE) {
                brake++;
                brakeY = light.y();
            }
            if (light.kind() == AircraftLights.Kind.REVERSE) {
                reverse++;
                reverseY = light.y();
            }
        }
        if (head < 2 || brake < 2 || reverse < 2) return "incomplete lamp counts " + head + "/" + brake + "/" + reverse;
        if (brakeBelowReverse && !(brakeY < reverseY)) return "brake Y " + brakeY + " not below reverse Y " + reverseY;
        return null;
    }

    private boolean driveAndShoot(ClientGameTestContext context, TestServerContext server, int id, double homeX, String shot, boolean brake) {
        boolean flagged = false;
        for (int tick = 0; tick < 24 && !flagged; tick++) {
            double speed = brake ? (tick < 10 ? 0.14D : Math.max(0.0D, 0.14D - (tick - 10) * 0.025D)) : -0.10D;
            server.runOnServer(s -> {
                var v = s.overworld().getEntity(id);
                v.snapTo(v.getX(), G, v.getZ() - speed, 180.0F, 0.0F);
            });
            context.waitTick();
            if (tick > (brake ? 11 : 3)) {
                flagged = context.computeOnClient(mc -> {
                    VehicleEntity v = (VehicleEntity) mc.level.getEntity(id);
                    return brake ? (v.driverBraking() || v.clientBraking()) : v.clientReversing();
                });
            }
        }
        if (flagged) context.takeScreenshot(shot);
        server.runOnServer(s -> s.overworld().getEntity(id).snapTo(homeX, G, 6.5D, 180.0F, 0.0F));
        context.waitTicks(20);
        return flagged;
    }

    /** {powered 1/0, beam level} for each vehicle, read on the client. */
    private float[][] levels(net.minecraft.client.Minecraft mc, int[] ids) {
        float[][] out = new float[ids.length][2];
        for (int i = 0; i < ids.length; i++) {
            VehicleEntity vehicle = (VehicleEntity) mc.level.getEntity(ids[i]);
            var set = AircraftLights.forVehicle(vehicle);
            out[i][0] = AircraftLights.isPowered(vehicle) ? 1 : 0;
            out[i][1] = set == null || set.searchlight() == null ? 0 : AircraftLights.searchlightLevel(vehicle, set.searchlight(), 1.0F);
        }
        return out;
    }
}
