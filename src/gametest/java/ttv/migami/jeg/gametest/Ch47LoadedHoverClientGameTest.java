package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.ChinookSling;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The user's rules of 2026-11-21 for the Chinook (design/chinook/PLAN.md):
 * <ul>
 *     <li>With a load on the sling and the controls left alone, it stays hovering (it sank about 2 m/s, then, half
 *     fixed, climbed at 0.17 m/s).</li>
 *     <li>Each door gun has its own ammunition: rounds in one gun's can never feed the other.</li>
 *     <li>The pilot's X moves the ramp one step a press, never missing one.</li>
 * </ul>
 */
public class Ch47LoadedHoverClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("tp @p 0.5 -55 0.5");
            server.runCommand("summon jeg:lav150 0.5 -60 10.5");
            server.runCommand("summon jeg:ch47 0.5 -51.5 9.9");
            context.waitTicks(20);
            server.runCommand("ride @p mount @e[type=jeg:ch47,limit=1]");
            context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
            context.waitTicks(20);
            StringBuilder failures = new StringBuilder();

            // ---- X: one step a press, each press counted (closed -> level -> down).
            for (int press = 0; press < 2; press++) {
                context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
                context.waitTicks(25);
            }
            context.waitTicks(80);
            float ramp = server.computeOnServer(s -> this.chinook(s).rampAngle(1.0F));
            LOG.info("[ch47-loaded-hover] ramp after two X presses: {} deg", ramp);
            if (Math.abs(ramp - ChinookEntity.RAMP_DOWN) > 0.01F) {
                failures.append("two X presses should lower the ramp all the way, it is at ").append(ramp).append(" deg\n");
            }

            // ---- Hook the LAV-150 and lift it.
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(70);
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(5);
            int state = server.computeOnServer(s -> this.chinook(s).sling().state());
            if (state != ChinookSling.CARRYING) {
                String where = server.computeOnServer(s -> {
                    ChinookEntity chinook = this.chinook(s);
                    var lav = s.overworld().getEntitiesOfClass(ttv.migami.jeg.vehicle.entity.base.VehicleEntity.class,
                            chinook.getBoundingBox().inflate(20.0D), v -> v != chinook).stream().findFirst().orElse(null);
                    return "chinook " + chinook.position() + " hook " + chinook.sling().hookWorld(1.0F) + " end " + chinook.sling().endWorld()
                            + " load lift centre " + (lav == null ? "none" : ChinookSling.liftCentreOf(lav) + " " + lav.getType().getDescriptionId());
                });
                throw new AssertionError("the LAV-150 wasn't hooked (sling state " + state + "): " + where);
            }
            context.getInput().holdKey(options -> options.keyJump);
            context.waitTicks(50);
            context.getInput().releaseKey(options -> options.keyJump);
            // Let the climb and the load's first swings settle (a 6 s pendulum).
            context.waitTicks(300);

            // ---- Hands off for ten seconds: it holds its height.
            double start = server.computeOnServer(s -> this.chinook(s).getY());
            double lowest = start, highest = start;
            StringBuilder samples = new StringBuilder();
            for (int i = 0; i < 20; i++) {
                context.waitTicks(10);
                double y = server.computeOnServer(s -> this.chinook(s).getY());
                samples.append(String.format(java.util.Locale.ROOT, " %.2f", y));
                lowest = Math.min(lowest, y);
                highest = Math.max(highest, y);
            }
            LOG.info("[ch47-loaded-hover] height every half second:{}", samples);
            double load = server.computeOnServer(s -> {
                VehicleEntity carried = this.chinook(s).sling().loadEntity();
                return carried == null ? Double.NaN : carried.getY();
            });
            LOG.info("[ch47-loaded-hover] hands-off with the LAV-150: start y {}, lowest {}, highest {}, load at y {}", start, lowest, highest, load);
            if (start - lowest > 0.5D || highest - start > 0.5D) {
                failures.append("hands off with a load it should hold its height: from ").append(start).append(" it went to ")
                        .append(lowest).append("..").append(highest).append('\n');
            }
            if (!(load > -59.0D)) {
                failures.append("the LAV-150 should still hang clear of the ground, it is at y ").append(load).append('\n');
            }

            // ---- The door guns' ammunition: 64 rounds in the right gun's can feed the right gun only.
            String ammo = server.computeOnServer(s -> {
                ChinookEntity chinook = this.chinook(s);
                chinook.doorGunAmmo(ChinookEntity.RIGHT_GUNNER_SEAT).setItem(0, new ItemStack(ModItems.AMMO.get(ttv.migami.jeg.Reference.id("rifle_ammo")).get(), 64));
                chinook.reloadAiVehicleWeapons();
                return "";
            });
            context.waitTicks(5);
            int[] rounds = server.computeOnServer(s -> {
                ChinookEntity chinook = this.chinook(s);
                return new int[]{chinook.vehicleWeaponSlotAmmo(0) + chinook.vehicleWeaponSlotReserveAmmo(0),
                        chinook.vehicleWeaponSlotAmmo(1) + chinook.vehicleWeaponSlotReserveAmmo(1)};
            });
            LOG.info("[ch47-loaded-hover] rounds after loading only the right can{}: left gun {}, right gun {}", ammo, rounds[0], rounds[1]);
            if (rounds[0] != 0 || rounds[1] != 64) {
                failures.append("64 rounds in the right gun's can should give the right gun 64 and the left 0, got left ")
                        .append(rounds[0]).append(", right ").append(rounds[1]).append('\n');
            }

            if (!failures.isEmpty()) {
                throw new AssertionError(failures.toString());
            }
        }
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("time set noon");
            double[] empty = fly(context, server, null);
            double[] light = fly(context, server, "pickup");
            double[] heavy = fly(context, server, "plz05");
            if (!(empty[0] > light[0] && light[0] > heavy[0] && heavy[0] > 2.0D
                    && empty[1] > light[1] && light[1] > heavy[1])) {
                throw new AssertionError("Heavier sling loads should reduce climb and early forward response");
            }
            this.checkHoverTakeUp(context, server, "pickup");
            this.checkHoverTakeUp(context, server, "plz05");
        }
    }

    private void checkHoverTakeUp(ClientGameTestContext context, TestServerContext server, String cargo) {
        server.runCommand("tp @p 0.5 -43 0.5 0 0");
        server.runCommand("fill -3 -49 7 3 -49 14 minecraft:stone");
        server.runCommand("summon jeg:" + cargo + " 0.5 -48 10.5 {Tags:[\"sling_trial\"]}");
        server.runCommand("summon jeg:ch47 0.5 -39.5 9.9 {Tags:[\"sling_trial\"]}");
        server.runCommand("ride @p mount @e[type=jeg:ch47,limit=1]");
        context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
        context.waitTicks(25);
        context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
        context.waitTicks(75);
        context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
        context.waitTicks(40);
        double before = server.computeOnServer(s -> {
            ChinookEntity chinook = this.chinook(s);
            if (chinook.sling().loadEntity() == null || chinook.sling().weightScale() > 1.001D) {
                throw new AssertionError(cargo + " should be hooked and supported by the platform");
            }
            return chinook.getY();
        });
        server.runCommand("fill -3 -49 7 3 -49 14 minecraft:air");
        double low = before;
        for (int i = 0; i < 25; i++) {
            context.waitTicks(2);
            low = Math.min(low, server.computeOnServer(s -> this.chinook(s).getY()));
        }
        context.waitTicks(270);
        double settled = server.computeOnServer(s -> this.chinook(s).getY());
        context.waitTicks(40);
        double drift = server.computeOnServer(s -> {
            ChinookEntity chinook = this.chinook(s);
            VehicleEntity load = chinook.sling().loadEntity();
            if (load == null || load.getY() < -59.8D || chinook.sling().weightScale() <= 1.01D) {
                throw new AssertionError("The sling should still hold " + cargo + " off the ground");
            }
            return Math.abs(chinook.getY() - settled);
        });
        LOG.info("[ch47-weighted-sling] {} hover take-up sag {} m, altitude drift after trim over 2 s {} m", cargo, before - low, drift);
        if (before - low < 0.02D || drift > 0.5D) {
            throw new AssertionError("Taking " + cargo + "'s weight in hover should sag and settle");
        }
        server.runCommand("ride @p dismount");
        context.waitFor(mc -> mc.player.getVehicle() == null);
        server.runCommand("kill @e[tag=sling_trial]");
        context.waitTicks(5);
    }

    private double[] fly(ClientGameTestContext context, TestServerContext server, String cargo) {
        server.runCommand("tp @p 0.5 -55 0.5 0 0");
        if (cargo != null) {
            server.runCommand("summon jeg:" + cargo + " 0.5 -60 10.5 {Tags:[\"sling_trial\"]}");
        }
        server.runCommand("summon jeg:ch47 0.5 -51.5 9.9 {Tags:[\"sling_trial\"]}");
        server.runCommand("ride @p mount @e[type=jeg:ch47,tag=sling_trial,limit=1]");
        context.waitFor(mc -> mc.player.getVehicle() instanceof ChinookEntity);
        context.waitTicks(25);
        context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
        context.waitTicks(75);
        if (cargo != null) {
            context.getInput().pressKey(KeyBindings.VEHICLE_TOW);
            context.waitTicks(40);
            server.computeOnServer(s -> {
                ChinookSling sling = this.chinook(s).sling();
                VehicleEntity load = sling.loadEntity();
                if (load == null || sling.weightScale() > 1.001D || Math.abs(sling.pull().y) > 0.00001D
                        || load.getY() > -59.9D) {
                    throw new AssertionError(cargo + " must be attached, grounded and carry no vertical rope load");
                }
                LOG.info("[ch47-weighted-sling] {} ground y {}, rope reach {}, length {}, pull {}, weight {}", cargo,
                        load.getY(), sling.hookWorld(1.0F).distanceTo(sling.endWorld()), sling.length(),
                        sling.pull(), sling.weightScale());
                return true;
            });
        } else {
            context.waitTicks(40);
        }
        Vec3 start = server.computeOnServer(s -> this.chinook(s).position());
        context.getInput().holdKey(options -> options.keyJump);
        double firstClimb = 0.0D, peakSpeed = 0.0D, takeUpDip = 0.0D, peakPull = 0.0D;
        int takeUpTick = -1;
        for (int tick = 1; tick <= 35; tick++) {
            context.waitTick();
            Vec3 sample = server.computeOnServer(s -> {
                ChinookEntity chinook = this.chinook(s);
                return new Vec3(chinook.getY() - start.y, chinook.getDeltaMovement().y, -chinook.sling().pull().y);
            });
            if (tick == 20) {
                firstClimb = sample.x;
            }
            if (takeUpTick < 0 && sample.z > 0.0001D) {
                takeUpTick = tick;
            }
            if (takeUpTick < 0) {
                peakSpeed = Math.max(peakSpeed, sample.y);
            } else {
                takeUpDip = Math.max(takeUpDip, peakSpeed - sample.y);
                peakPull = Math.max(peakPull, sample.z);
            }
        }
        context.waitTicks(25);
        context.getInput().releaseKey(options -> options.keyJump);
        double climb = server.computeOnServer(s -> this.chinook(s).getY() - start.y);
        LOG.info("[ch47-weighted-sling] {} take-up tick {}, speed dip {} m/s, peak downward pull {} blocks/tick^2",
                cargo == null ? "empty" : cargo, takeUpTick, takeUpDip * 20.0D, peakPull);
        if (cargo != null && takeUpTick < 0) {
            throw new AssertionError(cargo + " should take up the slack during the climb");
        }
        context.waitTicks(130);
        if (cargo != null) {
            this.checkSlingSync(context, server, true);
        }

        Vec3 beforeForward = server.computeOnServer(s -> this.chinook(s).position());
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(20);
        Vec3 initial = server.computeOnServer(s -> {
            ChinookEntity chinook = this.chinook(s);
            return new Vec3(chinook.position().subtract(beforeForward).horizontalDistance(),
                    cargo == null ? 0.0D : -boundedLoadAlong(chinook), 0.0D);
        });
        context.waitTicks(25);
        double trail = cargo == null ? 0.0D : -server.computeOnServer(s -> boundedLoadAlong(this.chinook(s)));
        context.getInput().releaseKey(options -> options.keyUp);
        double overswing = 0.0D;
        if (cargo != null) {
            this.captureSling(context, cargo + "_45t_forward");
            for (int i = 0; i < 24; i++) {
                context.waitTicks(5);
                overswing = Math.max(overswing, server.computeOnServer(s -> boundedLoadAlong(this.chinook(s))));
            }
        }
        LOG.info("[ch47-weighted-sling] {} climb at 20/60 ticks {} / {}, first 20 ticks forward {}, load trail at 20/45 ticks {} / {}, braking overswing {}",
                cargo == null ? "empty" : cargo, firstClimb, climb, initial.x, initial.y, trail, overswing);
        if (cargo != null && (trail < 2.5D || overswing < 0.10D)) {
            throw new AssertionError(cargo + " should trail by at least 2.5 blocks under acceleration and swing ahead under braking");
        }
        server.runCommand("ride @p dismount");
        context.waitFor(mc -> mc.player.getVehicle() == null);
        if (cargo != null) {
            context.waitTicks(20);
            this.checkSlingSync(context, server, false);
        }
        server.runCommand("kill @e[tag=sling_trial]");
        context.waitTicks(5);
        return new double[]{climb, initial.x};
    }

    private static double boundedLoadAlong(ChinookEntity chinook) {
        ChinookSling sling = chinook.sling();
        Vec3 offset = sling.endWorld().subtract(sling.hookWorld(1.0F));
        if (sling.loadEntity() == null || offset.length() > sling.length() + 0.05D) {
            throw new AssertionError("Airborne cargo must stay attached and inside the paid-out line");
        }
        double yaw = Math.toRadians(chinook.getYRot());
        Vec3 forward = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        return offset.dot(forward);
    }

    private void captureSling(ClientGameTestContext context, String name) {
        CameraType previousView = context.computeOnClient(mc -> mc.options.getCameraType());
        boolean previousHud = context.computeOnClient(mc -> mc.options.hideGui);
        context.runOnClient(mc -> {
            ChinookEntity chinook = (ChinookEntity) mc.player.getVehicle();
            Vec3 target = chinook.sling().hookWorld(1.0F).lerp(chinook.sling().clientEnd(1.0F), 0.5D);
            double yaw = Math.toRadians(chinook.getYRot());
            Vec3 offset = new Vec3(16.0D, 3.0D, -9.0D).yRot((float) -yaw);
            Vec3 position = target.add(offset);
            ArmorStand eye = new ArmorStand(mc.level, position.x, position.y, position.z);
            float viewYaw = (float) Math.toDegrees(Math.atan2(offset.x, -offset.z));
            float viewPitch = (float) Math.toDegrees(Math.atan2(offset.y + eye.getEyeHeight(), offset.horizontalDistance()));
            eye.snapTo(position.x, position.y, position.z, viewYaw, viewPitch);
            eye.setYHeadRot(viewYaw);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.options.hideGui = true;
            mc.gui.getChat().clearMessages(true);
            mc.setCameraEntity(eye);
        });
        try {
            context.waitTicks(2);
            context.takeScreenshot(name);
        } finally {
            context.runOnClient(mc -> {
                mc.setCameraEntity(mc.player);
                mc.options.setCameraType(previousView);
                mc.options.hideGui = previousHud;
            });
        }
    }

    private void checkSlingSync(ClientGameTestContext context, TestServerContext server, boolean pilot) {
        int id = server.computeOnServer(s -> this.chinook(s).getId());
        double maxOffsetError = 0.0D;
        for (int i = 0; i < 5; i++) {
            context.waitTicks(3);
            Vec3 offset = server.computeOnServer(s -> {
                ChinookSling sling = this.chinook(s).sling();
                return sling.endWorld().subtract(sling.hookWorld(1.0F));
            });
            maxOffsetError = Math.max(maxOffsetError, context.computeOnClient(mc -> {
                ChinookEntity chinook = (ChinookEntity) mc.level.getEntity(id);
                ChinookSling sling = chinook.sling();
                VehicleEntity load = sling.loadEntity();
                if ((mc.player.getVehicle() == chinook) != pilot || load == null || sling.weightScale() <= 1.0D
                        || sling.pull().y >= 0.0D) {
                    throw new AssertionError("Missing synced sling state, weight or pull");
                }
                Vec3 end = sling.clientEnd(1.0F);
                Vec3 rendered = ChinookSling.clientLoadPosition(load, 1.0F);
                if (rendered == null || rendered.add(0, load.slingLiftHeight(), 0).distanceTo(end) > 0.00001D) {
                    throw new AssertionError("Rendered cargo must use the rope endpoint");
                }
                return end.subtract(sling.hookWorld(1.0F)).distanceTo(offset);
            }));
        }
        LOG.info("[ch47-weighted-sling] {} max client/server endpoint offset error {}", pilot ? "pilot" : "observer", maxOffsetError);
        if (maxOffsetError > 0.6D) {
            throw new AssertionError("Client rope endpoint diverged from the server by " + maxOffsetError);
        }
    }

    private ChinookEntity chinook(net.minecraft.server.MinecraftServer server) {
        for (var level : server.getAllLevels()) {
            for (var entity : level.getAllEntities()) {
                if (entity instanceof ChinookEntity chinook) {
                    return chinook;
                }
            }
        }
        throw new AssertionError("no Chinook");
    }
}
