package ttv.migami.jeg.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;
import ttv.migami.jeg.vehicle.util.VehicleMissileProfile;

/**
 * The LAV-AD (design/lavad/BRIEF.md), the numbers that must not regress: the LAV-25 hull's 7.75-block turning radius
 * (within 10 %, measured as arc over angle, {@link TurningCircle}); the Blazer turret's 57 degrees a second (2.865 a tick)
 * in traverse and elevation; the Stinger locking an AH-6 flying across 120 blocks off with the gunner holding the seek key
 * (no lock with the key up) and the missile following it until it hits, fired while the turret is still slewing from the
 * rate check (the pods about 90 degrees off: it must go to the held lock, not search along the pods); the gun's lay to
 * 40 degrees up (the seats' view pitch once capped it at 8); and a Stinger fired level with no lock flying its
 * full range (the Igla's: 160 ticks at up to 3.8 blocks a tick). The GAU-12's reach is in VehicleGunReachClientGameTest,
 * the parked and seeking cost in VehicleServerCostClientGameTest.
 */
public class LavadClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final double RADIUS = 7.75D;
    private static final double TURRET_RATE = 2.865D;
    /** A firing range high above the (normal) test world's terrain. */
    private static final int G = 200;
    private int lavId = -1;

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder report = new StringBuilder("LAV-AD report\n");
        StringBuilder failures = new StringBuilder();
        int[] previous = context.computeOnClient(mc -> new int[] {mc.options.renderDistance().get(), mc.options.simulationDistance().get()});
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(10);
            mc.options.simulationDistance().set(8);
        });
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false).create()) {
            context.waitTicks(100);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("time set noon");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("forceload add -48 -48 48 160");
            context.waitTicks(40);
            server.runCommand("fill -40 " + (G - 1) + " -40 40 " + (G - 1) + " 40 minecraft:stone");
            server.runCommand("tp @a 0.5 " + G + " 0.5 0 0");
            context.waitTicks(40);

            // 0. Every Stinger tube muzzle point lies on its pod's front-face box.
            this.verifyTubeMuzzles(context, failures);

            // 1. Turning circle from a crawl, full left lock.
            this.spawn(context, server, 0.5D, G, 0.5D, 180.0F);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            TurningCircle.Result circle = TurningCircle.measure(context, server, this.lavId);
            report.append("circle: ").append(circle.describe()).append('\n');
            double radius = circle.radius();
            if (circle.invalid() != null) failures.append(circle.invalid()).append('\n');
            if (radius < RADIUS * 0.9D || radius > RADIUS * 1.1D) {
                failures.append(String.format(Locale.ROOT, "turning radius %.2f, not 7.75 within 10 %%%n", radius));
            }

            // 2. The turret's rates: the gunner looks far off to the side and up.
            this.respawn(context, server, 0.5D, G, 0.5D, 0.0F);
            this.changeSeat(context, server, 1, failures);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            context.waitTicks(10);
            context.runOnClient(mc -> {
                mc.player.setYRot(-120.0F);
                mc.player.setXRot(-40.0F);
            });
            double[] last = server.computeOnServer(s -> new double[] {this.lav(s).turretYaw(), this.lav(s).turretPitch()});
            double yawRate = 0.0D, pitchRate = 0.0D;
            for (int tick = 0; tick < 80; tick++) {
                context.waitTick();
                double[] now = server.computeOnServer(s -> new double[] {this.lav(s).turretYaw(), this.lav(s).turretPitch()});
                yawRate = Math.max(yawRate, Math.abs(Mth.wrapDegrees((float) (now[0] - last[0]))));
                pitchRate = Math.max(pitchRate, Math.abs(now[1] - last[1]));
                last = now;
            }
            report.append(String.format(Locale.ROOT, "turret: peak traverse %.2f deg/tick, peak elevation %.2f (57.3 deg/s = 2.865), ended at %.1f / %.1f%n",
                    yawRate, pitchRate, last[0], last[1]));
            if (Math.abs(yawRate - TURRET_RATE) > 0.15D) failures.append(String.format(Locale.ROOT, "traverse %.2f deg/tick, not 2.865%n", yawRate));
            if (last[1] > -39.0D) failures.append(String.format(Locale.ROOT, "the gun stopped at %.1f degrees up, not the 40 looked at%n", -last[1]));
            if (Math.abs(pitchRate - TURRET_RATE) > 0.15D) failures.append(String.format(Locale.ROOT, "elevation %.2f deg/tick, not 2.865%n", pitchRate));

            // 3. Stingers loaded, selected by the gunner.
            server.runOnServer(s -> this.lav(s).vehicleInventory().setItem(0,
                    new ItemStack(ModItems.AMMO.get(Reference.id("medium_anti_air_missile")).get(), 16)));
            for (int press = 0; press < 3 && !"vehicle_fim92_missile".equals(this.selectedWeapon(context)); press++) {
                context.getInput().pressKey(options -> KeyBindings.VEHICLE_SWITCH_WEAPON);
                context.waitTicks(5);
            }
            if (!"vehicle_fim92_missile".equals(this.selectedWeapon(context))) {
                failures.append("the gunner could not select the Stinger: ").append(this.selectedWeapon(context)).append('\n');
            }
            context.getInput().pressKey(options -> KeyBindings.RELOAD);
            context.waitTicks(300);
            int loaded = server.computeOnServer(s -> this.lav(s).vehicleWeaponSlotAmmo(1));
            report.append("stingers loaded: ").append(loaded).append('\n');
            if (loaded != 8) failures.append("the pods did not load eight Stingers: ").append(loaded).append('\n');

            // 4. An AH-6 flying across at 1 block a tick (72 km/h), 120 blocks ahead and 40 up. No lock with the key up;
            // a lock with the seek key held; fire; the missile follows and hits.
            int heliId = server.computeOnServer(s -> {
                VehicleEntity heli = ModEntities.AH6.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                heli.snapTo(-30.5D, G + 40.0D, 120.5D, 90.0F, 0.0F);
                heli.setNoGravity(true);
                s.overworld().addFreshEntity(heli);
                return heli.getId();
            });
            context.waitTicks(5);
            float heliBefore = server.computeOnServer(s -> this.heli(s, heliId).vehicleHealth());
            boolean lockedKeyUp = false;
            for (int tick = 0; tick < 12; tick++) {
                this.fly(server, heliId);
                this.lookAt(context, server.computeOnServer(s -> this.heli(s, heliId).getBoundingBox().getCenter()));
                context.waitTick();
                lockedKeyUp |= server.computeOnServer(s -> this.lav(s).hasMissileLock());
            }
            if (lockedKeyUp) failures.append("a lock formed with the seek key up\n");
            context.getInput().holdKey(options -> KeyBindings.VEHICLE_SEEK);
            int lockTick = -1;
            for (int tick = 0; tick < 40 && lockTick < 0; tick++) {
                this.fly(server, heliId);
                this.lookAt(context, server.computeOnServer(s -> this.heli(s, heliId).getBoundingBox().getCenter()));
                context.waitTick();
                if (server.computeOnServer(s -> this.lav(s).missileLockTargetId()) == heliId) lockTick = tick;
            }
            report.append("lock on the AH-6 after ").append(lockTick).append(" ticks of the seek key\n");
            if (lockTick < 0) failures.append("no lock on the flying AH-6 with the seek key held\n");
            context.takeScreenshot("lavad_stinger_lock");
            context.getInput().holdKey(options -> options.keyAttack);
            VehicleMissileEntity[] missile = {null};
            int launchTick = -1, hitTick = -1;
            double closest = 1.0E9D;
            Vec3 muzzle = null;
            StringBuilder path = new StringBuilder();
            for (int tick = 0; tick < 200 && hitTick < 0; tick++) {
                this.fly(server, heliId);
                this.lookAt(context, server.computeOnServer(s -> this.heli(s, heliId) == null ? Vec3.ZERO : this.heli(s, heliId).getBoundingBox().getCenter()));
                if (tick == 4) context.getInput().releaseKey(options -> options.keyAttack);
                context.waitTick();
                boolean first = missile[0] == null;
                Object[] seen = server.computeOnServer(s -> {
                    if (missile[0] == null) {
                        for (VehicleMissileEntity m : s.overworld().getEntitiesOfClass(VehicleMissileEntity.class, this.lav(s).getBoundingBox().inflate(200.0D))) {
                            missile[0] = m;
                        }
                    }
                    VehicleMissileEntity found = missile[0] == null || missile[0].isRemoved() ? null : missile[0];
                    VehicleEntity heli = this.heli(s, heliId);
                    return new Object[] {found == null ? -1 : found.getId(), found == null ? null : found.position(),
                            heli == null ? null : heli.getBoundingBox().getCenter(), heli == null ? 0.0F : heli.vehicleHealth()};
                });
                if (missile[0] != null && path.length() < 1500) {
                    path.append(String.format(Locale.ROOT, " t%d %s %s;", tick, seen[1] == null ? "gone" : String.format(Locale.ROOT, "%.1f,%.1f,%.1f", ((Vec3) seen[1]).x, ((Vec3) seen[1]).y, ((Vec3) seen[1]).z),
                            seen[1] == null ? server.computeOnServer(s -> String.valueOf(missile[0].getRemovalReason())) : ""));
                }
                if (first && missile[0] != null) {
                    launchTick = tick;
                    muzzle = (Vec3) seen[1];
                }
                if (seen[1] != null && seen[2] != null) closest = Math.min(closest, ((Vec3) seen[1]).distanceTo((Vec3) seen[2]));
                if ((Float) seen[3] < heliBefore) hitTick = tick;
                if (missile[0] != null && seen[1] == null && hitTick < 0 && tick > launchTick + 3) break;
            }
            context.getInput().releaseKey(options -> KeyBindings.VEHICLE_SEEK);
            float heliAfter = server.computeOnServer(s -> this.heli(s, heliId) == null ? 0.0F : this.heli(s, heliId).vehicleHealth());
            Vec3 lavPos = server.computeOnServer(s -> this.lav(s).position());
            report.append("stinger path:").append(path).append('\n');
            report.append(String.format(Locale.ROOT, "stinger: left tick %d from %s (hull at %s), closest %.1f blocks, AH-6 %.0f -> %.0f at tick %d%n",
                    launchTick, muzzle, lavPos, closest, heliBefore, heliAfter, hitTick));
            if (launchTick < 0) failures.append("no Stinger left the pods\n");
            if (muzzle != null && (muzzle.y - lavPos.y < 2.2D || muzzle.y - lavPos.y > 3.6D)) {
                failures.append("the Stinger did not leave from the pods' height: ").append(muzzle).append('\n');
            }
            if (hitTick < 0) failures.append("the Stinger did not hit the AH-6 flying across\n");
            server.runOnServer(s -> {
                if (this.heli(s, heliId) != null) this.heli(s, heliId).discard();
            });

            // 5. Full range: a Stinger fired level along +Z with nothing to lock, followed until it is gone.
            context.waitTicks(40);
            this.lookAt(context, server.computeOnServer(s -> this.lav(s).position().add(0.0D, 2.8D, 400.0D)));
            server.runOnServer(s -> {
                for (int cz = 0; cz <= 50; cz++) {
                    s.overworld().setChunkForced(0, cz, true);
                }
            });
            context.waitTicks(60);
            this.lookAt(context, server.computeOnServer(s -> this.lav(s).position().add(0.0D, 2.8D, 400.0D)));
            int stingersLeft = server.computeOnServer(s -> this.lav(s).vehicleWeaponSlotAmmo(1));
            report.append("before the range shot: ").append(stingersLeft).append(" Stingers loaded, selected ")
                    .append(this.selectedWeapon(context)).append('\n');
            context.getInput().holdKey(options -> options.keyAttack);
            VehicleMissileEntity[] round = {null};
            for (int tick = 0; tick < 40 && round[0] == null; tick++) {
                context.waitTick();
                if (tick == 4) context.getInput().releaseKey(options -> options.keyAttack);
                round[0] = server.computeOnServer(s -> {
                    VehicleMissileEntity found = null;
                    for (VehicleMissileEntity m : s.overworld().getEntitiesOfClass(VehicleMissileEntity.class, this.lav(s).getBoundingBox().inflate(300.0D))) {
                        found = m;
                    }
                    return found;
                });
            }
            context.getInput().releaseKey(options -> options.keyAttack);
            if (round[0] == null) {
                failures.append("no Stinger left for the range shot\n");
            } else {
                Vec3 start = server.computeOnServer(s -> round[0].position());
                double flown = 0.0D;
                int gone = -1;
                for (int tick = 0; tick < 260; tick++) {
                    context.waitTick();
                    Vec3 now = server.computeOnServer(s -> round[0].isRemoved() ? null : round[0].position());
                    if (now == null) {
                        gone = tick;
                        break;
                    }
                    flown = Math.max(flown, now.z - start.z);
                }
                VehicleMissileProfile profile = VehicleMissileProfile.get(Reference.id("vehicle_fim92_missile"));
                double full = profile.lifeTicks() * profile.maxSpeed();
                report.append(String.format(Locale.ROOT, "range: flew %.0f blocks, gone after %d ticks (life %d at up to %.1f a tick: %.0f)%n",
                        flown, gone, profile.lifeTicks(), profile.maxSpeed(), full));
                String removed = server.computeOnServer(sv -> String.valueOf(round[0].getRemovalReason()));
                report.append("range shot removed: ").append(removed).append('\n');
                if (flown < full * 0.75D) failures.append(String.format(Locale.ROOT, "the Stinger flew %.0f blocks, not its range (%.0f)%n", flown, full));
            }

            // 6. Outside camera (6-7 blocks away) shots of a full 8-round magazine at level aim and high elevation.
            this.captureLaunchViews(context, server, G);
        } finally {
            context.runOnClient(mc -> {
                mc.setCameraEntity(mc.player);
                mc.options.hideGui = false;
                mc.options.renderDistance().set(previous[0]);
                mc.options.simulationDistance().set(previous[1]);
            });
        }
        LOG.info(report.toString());
        if (failures.length() > 0) {
            LOG.error("[lavad] FAILED: {}", failures);
            throw new AssertionError(failures + report.toString());
        }
        LOG.info("[lavad] COMPLETE");
    }

    private void fly(TestServerContext server, int heliId) {
        server.runOnServer(s -> {
            VehicleEntity heli = this.heli(s, heliId);
            if (heli != null) {
                heli.setDeltaMovement(Vec3.ZERO);
                heli.snapTo(heli.getX() + 1.0D, heli.getY(), heli.getZ(), 90.0F, 0.0F);
            }
        });
    }

    private void changeSeat(ClientGameTestContext context, TestServerContext server, int seat, StringBuilder failures) {
        for (int press = 0; press < 3 && this.seat(server) != seat; press++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
            context.waitTicks(10);
        }
        if (this.seat(server) != seat) failures.append("the player could not reach seat ").append(seat).append('\n');
    }

    private int seat(TestServerContext server) {
        return server.computeOnServer(s -> this.lav(s).getSeatIndex(s.getPlayerList().getPlayers().getFirst()));
    }

    private String selectedWeapon(ClientGameTestContext context) {
        return context.computeOnClient(mc -> {
            VehicleEntity v = vehicle(mc);
            return v == null || v.selectedVehicleWeaponId(mc.player) == null ? "none" : v.selectedVehicleWeaponId(mc.player).getPath();
        });
    }

    private void lookAt(ClientGameTestContext context, Vec3 point) {
        context.runOnClient(mc -> {
            Vec3 eye = mc.gameRenderer.getMainCamera().position();
            Vec3 to = point.subtract(eye);
            float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(to.y, to.horizontalDistance()));
            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.player.yRotO = yaw;
            mc.player.xRotO = pitch;
        });
    }

    private void spawn(ClientGameTestContext context, TestServerContext server, double x, double y, double z, float yaw) {
        this.lavId = server.computeOnServer(s -> {
            VehicleEntity lav = ModEntities.LAVAD.get().create(s.overworld(), EntitySpawnReason.COMMAND);
            lav.snapTo(x, y, z, yaw, 0.0F);
            lav.addEnergy(lav.maxVehicleEnergy());
            s.overworld().addFreshEntity(lav);
            return lav.getId();
        });
        context.waitTicks(20);
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            player.teleportTo(x, y + 1.0D, z);
            player.startRiding(this.lav(s), true, true);
        });
        context.waitTicks(70);
    }

    private void respawn(ClientGameTestContext context, TestServerContext server, double x, double y, double z, float yaw) {
        server.runOnServer(s -> {
            s.getPlayerList().getPlayers().getFirst().stopRiding();
            this.lav(s).discard();
        });
        context.waitTicks(5);
        this.spawn(context, server, x, y, z, yaw);
    }

    private VehicleEntity lav(MinecraftServer server) {
        return (VehicleEntity) server.overworld().getEntity(this.lavId);
    }

    private VehicleEntity heli(MinecraftServer server, int id) {
        return server.overworld().getEntity(id) instanceof VehicleEntity v ? v : null;
    }

    private void verifyTubeMuzzles(ClientGameTestContext context, StringBuilder failures) {
        String error = context.computeOnClient(mc -> {
            try {
                JsonObject data;
                try (var in = LavadClientGameTest.class.getResourceAsStream("/data/jeg/vehicles/lavad.json");
                     var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    data = JsonParser.parseReader(reader).getAsJsonObject();
                }
                JsonObject geo;
                try (var in = mc.getResourceManager().open(Reference.id("geckolib/models/entity/vehicle/lavad.geo.json"));
                     var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    geo = JsonParser.parseReader(reader).getAsJsonObject();
                }
                JsonArray tubes = data.getAsJsonArray("weapons").get(1).getAsJsonObject()
                        .getAsJsonObject("muzzle").getAsJsonArray("tubes");
                if (tubes.size() != 8) return "expected 8 Stinger tubes, got " + tubes.size();
                JsonArray bones = geo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonArray("bones");
                double[] leftBox = podBox(bones, "stinger_pod_left");
                double[] rightBox = podBox(bones, "stinger_pod_right");
                for (int i = 0; i < 8; i++) {
                    JsonArray t = tubes.get(i).getAsJsonArray();
                    double mx = t.get(0).getAsDouble() * 16.0D;
                    double my = t.get(1).getAsDouble() * 16.0D;
                    double mz = -t.get(2).getAsDouble() * 16.0D;
                    double[] box = i < 4 ? leftBox : rightBox;
                    if (mx < box[0] || mx > box[0] + box[3] || my < box[1] || my > box[1] + box[4] || Math.abs(mz - box[2]) > 0.05D) {
                        return String.format(Locale.ROOT, "tube %d (%.2f, %.2f, %.2f px) outside pod box [%.2f..%.2f, %.2f..%.2f, z=%.2f]",
                                i, mx, my, mz, box[0], box[0] + box[3], box[1], box[1] + box[4], box[2]);
                    }
                }
                return null;
            } catch (Exception e) {
                return "muzzle check failed: " + e.getMessage();
            }
        });
        if (error != null) failures.append(error).append('\n');
    }

    private static double[] podBox(JsonArray bones, String name) {
        for (JsonElement el : bones) {
            JsonObject bone = el.getAsJsonObject();
            if (!name.equals(bone.get("name").getAsString())) continue;
            for (JsonElement ce : bone.getAsJsonArray("cubes")) {
                JsonObject cube = ce.getAsJsonObject();
                JsonArray s = cube.getAsJsonArray("size");
                if (Math.max(s.get(0).getAsDouble(), Math.max(s.get(1).getAsDouble(), s.get(2).getAsDouble())) > 20.0D) {
                    JsonArray o = cube.getAsJsonArray("origin");
                    return new double[] {o.get(0).getAsDouble(), o.get(1).getAsDouble(), o.get(2).getAsDouble(),
                            s.get(0).getAsDouble(), s.get(1).getAsDouble(), s.get(2).getAsDouble()};
                }
            }
        }
        throw new IllegalStateException("missing simplified pod box for " + name);
    }

    private void captureLaunchViews(ClientGameTestContext context, TestServerContext server, int groundY) {
        this.respawn(context, server, 0.5D, groundY, 0.5D, 0.0F);
        this.changeSeat(context, server, 1, new StringBuilder());
        for (int press = 0; press < 3 && !"vehicle_fim92_missile".equals(this.selectedWeapon(context)); press++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);
        }
        int camId = server.computeOnServer(s -> {
            var cam = net.minecraft.world.entity.EntityType.ARMOR_STAND.create(s.overworld(), EntitySpawnReason.COMMAND);
            cam.setInvisible(true);
            cam.setNoGravity(true);
            cam.snapTo(-2.5D, groundY + 3.4D, 7.0D, -155.0F, 5.0F);
            cam.setYHeadRot(-155.0F);
            s.overworld().addFreshEntity(cam);
            return cam.getId();
        });
        context.waitTicks(5);
        context.runOnClient(mc -> {
            mc.options.hideGui = true;
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            Entity cam = mc.level.getEntity(camId);
            if (cam == null) throw new IllegalStateException("camera armor stand not synced to client");
            mc.setCameraEntity(cam);
        });
        for (String pose : new String[] {"level", "high"}) {
            float pitch = "level".equals(pose) ? 0.0F : -35.0F;
            server.runOnServer(s -> this.lav(s).vehicleInventory().setItem(0,
                    new ItemStack(ModItems.AMMO.get(Reference.id("medium_anti_air_missile")).get(), 16)));
            context.getInput().pressKey(options -> KeyBindings.RELOAD);
            context.waitTicks(305);
            // Front-quarter camera (7.1 blocks ahead-right) for shots 1-4
            server.runOnServer(s -> {
                if (s.overworld().getEntity(camId) instanceof net.minecraft.world.entity.LivingEntity cam) {
                    cam.snapTo(-2.5D, groundY + 3.4D, 7.0D, -155.0F, 5.0F);
                    cam.setYHeadRot(-155.0F);
                }
            });
            context.runOnClient(mc -> {
                mc.player.setYRot(0.0F);
                mc.player.setXRot(pitch);
            });
            context.waitTicks(35);
            for (int i = 1; i <= 4; i++) {
                context.getInput().holdKey(options -> options.keyAttack);
                context.waitTicks(3);
                context.getInput().releaseKey(options -> options.keyAttack);
                context.takeScreenshot("lavad_launch_front_" + pose + "_" + i);
                context.waitTicks(12);
            }
            // Side camera (7.0 blocks to the right) for shots 5-8
            server.runOnServer(s -> {
                if (s.overworld().getEntity(camId) instanceof net.minecraft.world.entity.LivingEntity cam) {
                    cam.snapTo(-6.5D, groundY + 3.3D, 0.5D, -90.0F, 4.0F);
                    cam.setYHeadRot(-90.0F);
                }
            });
            context.waitTicks(5);
            for (int i = 5; i <= 8; i++) {
                context.getInput().holdKey(options -> options.keyAttack);
                context.waitTicks(3);
                context.getInput().releaseKey(options -> options.keyAttack);
                context.takeScreenshot("lavad_launch_side_" + pose + "_" + i);
                context.waitTicks(12);
            }
        }
        context.runOnClient(mc -> {
            mc.setCameraEntity(mc.player);
            mc.options.hideGui = false;
        });
        server.runOnServer(s -> {
            Entity cam = s.overworld().getEntity(camId);
            if (cam != null) cam.discard();
        });
    }

    private static VehicleEntity vehicle(Minecraft mc) {
        return mc.player != null && mc.player.getVehicle() instanceof VehicleEntity v ? v : null;
    }
}
