package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.data.subdata.OBBInfo.Effect;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

import java.util.UUID;

/**
 * Visual fixture for AH-6 damage: one reproducible sequence with matched close three-quarter ("close_") and gameplay
 * ("pilot_", third person behind the pilot) frames. Hull-only HP stages, then real positional hits (the normal
 * armour/part path, not the repair-tool bypass) that break the tail rotor and then the main rotor while the rotor spins
 * and the aircraft moves, a repair-kit repair, and finally a kill in the air through wreck, blast and burn. A second,
 * untouched AH-6 stands in frame throughout and is asserted intact at every stage.
 *
 * Screenshots: build/run/clientGameTest/screenshots/ah6dmg_NN_view_stage.png (numbered in sequence order).
 * Run: ./gradlew runClientGameTest -PgameTests=Ah6DamageVisual -PwithPack -Pminecraft_version=26.1.2
 * -Pfabric_version=0.155.3+26.1.2 -Ploader_version=0.20.1
 */
public class Ah6DamageVisualClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int GROUND = -60;

    /** {eye, aim} in the subject's local frame for every angle view; left/right pairs are exact mirrors in x. */
    private static final Vec3[][] ANGLE_CAMERAS = {
            {new Vec3(7.0, 3.6, 4.5), new Vec3(0, 1.8, -2.2)}, {new Vec3(-7.0, 3.6, 4.5), new Vec3(0, 1.8, -2.2)},
            {new Vec3(-5.5, 2.8, 7.5), new Vec3(0, 1.6, 0.5)}, {new Vec3(5.5, 2.8, 7.5), new Vec3(0, 1.6, 0.5)},
            {new Vec3(9.5, 2.2, 0.0), new Vec3(0, 1.8, -0.5)}, {new Vec3(-9.5, 2.2, 0.0), new Vec3(0, 1.8, -0.5)},
            {new Vec3(0.0, 2.4, 9.0), new Vec3(0, 1.8, 0.5)},
            // Rear cabin and engine cover, square-on from each side (sky/ground background, control well behind the camera).
            {new Vec3(8.0, 2.6, -3.0), new Vec3(0, 2.0, -3.0)}, {new Vec3(-8.0, 2.6, -3.0), new Vec3(0, 2.0, -3.0)}};

    private UUID subject, control, camera;
    private Vec3 camEye = new Vec3(7.0, 3.6, 4.5), camAim = new Vec3(0, 1.8, -2.2);
    private int shot;

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder report = new StringBuilder("AH6 DAMAGE VISUAL\n");
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("weather clear");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule show_advancement_messages false");
            context.runOnClient(mc -> {
                mc.options.hideGui = true;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
            });

            server.runOnServer(s -> {
                var level = s.overworld();
                var player = s.getPlayerList().getPlayers().getFirst();
                player.teleportTo(0.5, GROUND, -6.5);
                var subjectHeli = spawn(level, 0.5, 0.5, 0F);
                this.subject = subjectHeli.getUUID();
                // Local +16 ahead of the nose: behind every angle camera (all look toward -z or sideways at z <= 9), on
                // neither the right nor the left sightline.
                Vec3 side = subjectHeli.position().add(subjectHeli.vehiclePoseOffset(0, 0, 16.0, 1F));
                this.control = spawn(level, side.x, side.z, 20F).getUUID();
                var stand = new ArmorStand(EntityType.ARMOR_STAND, level);
                stand.setInvisible(true);
                stand.setNoGravity(true);
                stand.setInvulnerable(true);
                level.addFreshEntity(stand);
                this.camera = stand.getUUID();
            });
            context.waitTicks(20);
            server.runOnServer(s -> {
                // The control must not sit on the camera-to-subject line.
                VehicleEntity h = heli(s, this.subject), c = heli(s, this.control);
                for (Vec3[] cam : ANGLE_CAMERAS) {
                    Vec3 eye = h.position().add(h.vehiclePoseOffset(cam[0].x, cam[0].y, cam[0].z, 1F));
                    Vec3 aim = h.position().add(h.vehiclePoseOffset(cam[1].x, cam[1].y, cam[1].z, 1F));
                    Vec3 dir = aim.subtract(eye).normalize(), toControl = c.position().add(0, 1.0, 0).subtract(eye).normalize();
                    check(c.getBoundingBox().inflate(1.0).clip(eye, aim).isEmpty() && c.distanceTo(h) > 6F
                                    && dir.dot(toControl) < Math.cos(Math.toRadians(60)),
                            "control AH-6 is in the view from " + cam[0]);
                }
            });

            // 1. Hull-only HP stages: the hull drops, no part may break.
            float max = server.computeOnServer(s -> heli(s, this.subject).maxVehicleHealth());
            this.both(context, server, "hp100");
            this.angles(context, server, "hp100");
            for (float stage : new float[]{0.8F, 0.75F, 0.6F, 0.5F, 0.4F, 0.36F, 0.34F, 0.3F, 0.25F, 0.1F}) {
                // Camera placed before the change so the first frames are the client's first ticks at the new HP.
                this.placeCamera(context, server);
                server.runOnServer(s -> {
                    VehicleEntity h = heli(s, this.subject);
                    h.hurtWithRepairTool(s.overworld().damageSources().generic(), h.vehicleHealth() - max * stage);
                    check(Math.abs(h.vehicleHealth() - max * stage) < 0.01F && h.brokenPartMask() == 0
                            && h.partAuthority(Effect.LIFT) == 1F && h.partAuthority(Effect.YAW) == 1F,
                            "hull-only stage " + stage + " hp=" + h.vehicleHealth() + " mask=" + h.brokenPartMask());
                    this.controlIntact(s);
                });
                int pct = Math.round(stage * 100);
                int sid = this.clientId(server, this.subject);
                context.waitFor(mc -> mc.level.getEntity(sid) instanceof VehicleEntity v
                        && Math.abs(v.vehicleHealth() - max * stage) < 0.01F);
                this.capture(context, "close", "hp" + pct + "_client0");
                int waited = 0;
                for (int at : new int[]{1, 2, 4}) {
                    context.waitTicks(at - waited);
                    waited = at;
                    this.capture(context, "close", "hp" + pct + "_client" + at);
                }
                context.waitTicks(30);
                this.both(context, server, "hp" + pct);
                if (pct == 75 || pct == 50 || pct == 25 || pct == 40 || pct == 36 || pct == 34 || pct == 10) this.angles(context, server, "hp" + pct);
            }
            server.runOnServer(s -> check(heli(s, this.subject).repairWithTool(max, 0F)
                    && heli(s, this.subject).vehicleHealth() == max, "hull repair before part phase"));
            context.waitTicks(20);
            this.both(context, server, "hull_repaired");
            this.angles(context, server, "hull_repaired");

            // 2. Spin up as pilot, lift off and move forward.
            server.runCommand("ride @p mount " + this.subject);
            context.waitFor(mc -> mc.player.getVehicle() instanceof VehicleEntity v && v.getUUID().equals(this.subject));
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            int startup = context.computeOnClient(mc -> ((VehicleEntity) mc.player.getVehicle()).helicopterStartupTicks());
            context.getInput().holdKey(o -> o.keyJump);
            context.waitTicks(startup + 30);
            context.getInput().releaseKey(o -> o.keyJump);
            context.waitTicks(40);
            float spin = context.computeOnClient(mc -> ((VehicleEntity) mc.player.getVehicle()).propellerSpeed());
            double lift = server.computeOnServer(s -> heli(s, this.subject).getY() - GROUND);
            check(spin > 0.06F && lift > 1.0D, "not flying before part loss: rotor=" + spin + " height=" + lift);
            report.append(String.format("airborne %.1f blocks, rotor %.3f%n", lift, spin));

            // 3. Tail rotor loss in motion: sub-threshold hit (no break), then the breaking hit.
            this.hit(server, 0.38, 2.1, -6.15, 21F);
            server.runOnServer(s -> check(heli(s, this.subject).brokenPartMask() == 0, "tail broke below 23"));
            // Side view from the rear quarter, camera set once so the spin after the break is not re-framed.
            camEye = new Vec3(10.0, 3.5, -3.0);
            camAim = new Vec3(0, 2.0, -3.0);
            this.lossFrames(context, server, "tail", 0.38, 2.1, -6.15, 2F, 1, Effect.YAW, 0.55F);
            this.kitRepair(context, server, "tail");

            // 4. Main rotor loss at a low hover (survivable), then the repair kit, then land.
            camEye = new Vec3(11.0, 4.5, 3.0);
            camAim = new Vec3(0, 2.8, -1.0);
            this.hit(server, 0, 3.3, -0.5, 23F);
            server.runOnServer(s -> check(heli(s, this.subject).partAuthority(Effect.LIFT) == 1F, "rotor broke below 35"));
            this.lossFrames(context, server, "rotor", 0, 3.3, -0.5, 12F, 1, Effect.LIFT, 0.42F);
            float hullAfterParts = server.computeOnServer(s -> heli(s, this.subject).vehicleHealth());
            report.append(String.format("hull after tail then rotor breaks %.1f/%.0f (parts broken and repaired one kit each, hull not destroyed)%n", hullAfterParts, max));
            check(hullAfterParts > 0F, "part hits destroyed the hull");
            context.waitTicks(60);
            server.runOnServer(s -> check(heli(s, this.subject).wreckState() == VehicleEntity.WRECK_NONE
                    && heli(s, this.subject).vehicleHealth() > 0F, "subject wrecked before the rotor kit repair"));
            camEye = new Vec3(13.0, 5.5, 8.0);
            camAim = new Vec3(0, 1.0, -1.0);
            this.close(context, server, "rotor_landed");
            this.kitRepair(context, server, "rotor");
            context.getInput().releaseKey(o -> o.keyUp);
            server.runCommand("ride @p dismount");
            context.waitTicks(20);
            camEye = new Vec3(13.0, 5.5, 8.0);
            camAim = new Vec3(0, 1.0, -1.0);
            this.both(context, server, "repaired");
            camEye = new Vec3(7.0, 3.6, 4.5);
            camAim = new Vec3(0, 1.8, -2.2);

            // 6. Kill in the air: going down, blast, burning; the control stays intact.
            server.runOnServer(s -> {
                VehicleEntity h = heli(s, this.subject);
                check(h.getPassengers().isEmpty() && h.wreckState() == VehicleEntity.WRECK_NONE, "wreck step not clear");
                h.snapTo(h.getX(), GROUND + 25, h.getZ(), h.getYRot(), 0F);
                h.setDeltaMovement(Vec3.ZERO);
            });
            context.waitTicks(2);
            server.runOnServer(s -> {
                VehicleEntity h = heli(s, this.subject);
                h.hurtWithRepairTool(s.overworld().damageSources().generic(), h.maxVehicleHealth() * 2F);
                check(h.wreckState() == VehicleEntity.WRECK_GOING_DOWN, "air kill state " + h.wreckState());
            });
            context.waitTicks(8);
            this.close(context, server, "wreck_falling");
            int ticks = 0;
            while (ticks < 260 && server.computeOnServer(s -> heli(s, this.subject) != null
                    && heli(s, this.subject).wreckState() == VehicleEntity.WRECK_GOING_DOWN)) {
                context.waitTick();
                ticks++;
            }
            context.waitTicks(5);
            this.close(context, server, "wreck_blast");
            context.waitTicks(40);
            int burning = server.computeOnServer(s -> heli(s, this.subject) == null ? -1 : heli(s, this.subject).wreckState());
            check(burning == VehicleEntity.WRECK_BURNING, "wreck not burning: " + burning);
            this.close(context, server, "wreck_burning");
            server.runOnServer(this::controlIntact);
            report.append("wreck down after ").append(ticks).append(" ticks; burning; control intact\n");
            context.runOnClient(mc -> {
                mc.setCameraEntity(mc.player);
                mc.options.hideGui = false;
                mc.options.setCameraType(CameraType.FIRST_PERSON);
            });
        }
        LOGGER.info(report + "AH6 DAMAGE VISUAL PASS shots=" + this.shot);
    }

    private static VehicleEntity spawn(ServerLevel level, double x, double z, float yaw) {
        var h = ModEntities.AH6.get().create(level, EntitySpawnReason.COMMAND);
        h.snapTo(x, GROUND, z, yaw, 0F);
        check(level.addFreshEntity(h), "spawn ah6");
        return h;
    }

    /** Before, the breaking hit's tick and after frames for one part, close view, then the pilot view. */
    private void lossFrames(ClientGameTestContext context, TestServerContext server, String name, double x, double y,
                            double z, float amount, int broken, Effect effect, float remaining) {
        this.placeCamera(context, server);
        this.capture(context, "close", name + "_before");
        this.hit(server, x, y, z, amount);
        server.runOnServer(s -> {
            VehicleEntity h = heli(s, this.subject);
            check(Integer.bitCount(h.brokenPartMask()) == broken && h.partAuthority(effect) == remaining && h.vehicleHealth() > 0F
                    && h.wreckState() == VehicleEntity.WRECK_NONE, name + " loss mask=" + h.brokenPartMask()
                    + " authority=" + h.partAuthority(effect) + " hp=" + h.vehicleHealth());
            this.controlIntact(s);
        });
        int id = this.clientId(server, this.subject);
        context.waitFor(mc -> mc.level.getEntity(id) instanceof VehicleEntity v
                && Integer.bitCount(v.brokenPartMask()) == broken);
        this.capture(context, "close", name + "_client0");
        int waited = 0;
        for (int at : new int[]{1, 2, 4, 10}) {
            context.waitTicks(at - waited);
            waited = at;
            this.capture(context, "close", name + "_client" + at);
        }
        context.runOnClient(mc -> {
            mc.setCameraEntity(mc.player);
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        });
        context.waitTicks(2);
        this.capture(context, "pilot", name + "_after");
    }

    /** One repair kit on the living subject restores the broken part (survival, so the kit is consumed). */
    private void kitRepair(ClientGameTestContext context, TestServerContext server, String name) {
        server.runOnServer(s -> {
            VehicleEntity h = heli(s, this.subject);
            var player = s.getPlayerList().getPlayers().getFirst();
            player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
            var kits = new ItemStack(ModItems.REPAIR_KIT.get(), 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, kits);
            check(h.wreckState() == VehicleEntity.WRECK_NONE && h.vehicleHealth() > 0F && h.brokenPartMask() != 0,
                    name + " kit precondition wrecked=" + h.isWrecked() + " hp=" + h.vehicleHealth());
            h.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
            check(kits.getCount() == 1 && h.brokenPartMask() == 0 && h.partAuthority(Effect.LIFT) == 1F
                    && h.partAuthority(Effect.YAW) == 1F, name + " kit repair mask=" + h.brokenPartMask() + " kits=" + kits.getCount());
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
            this.controlIntact(s);
        });
        context.waitTicks(10);
        this.capture(context, "close", name + "_kit_repaired");
    }

    private void hit(TestServerContext server, double x, double y, double z, float amount) {
        server.runOnServer(s -> {
            VehicleEntity h = heli(s, this.subject);
            var level = s.overworld();
            Vec3 point = h.position().add(h.vehiclePoseOffset(x, y, z, 1F));
            check(h.hurtServer(level, new DamageSource(level.damageSources().generic().typeHolder(), point), amount),
                    "hit rejected at " + point);
        });
    }

    /** Front quarter and side close views of the current state, then back to the default view. */
    private void angles(ClientGameTestContext context, TestServerContext server, String stage) {
        Vec3 eye = camEye, aim = camAim;
        String[] names = {"right34", "left34", "frontL", "frontR", "sideR", "sideL", "nose", "rearR", "rearL"};
        for (int i = 1; i < ANGLE_CAMERAS.length; i++) {
            camEye = ANGLE_CAMERAS[i][0];
            camAim = ANGLE_CAMERAS[i][1];
            this.close(context, server, stage + "_" + names[i]);
        }
        camEye = eye;
        camAim = aim;
    }

    /** Close three-quarter then pilot (or ground third-person) view of the same state. */
    private void both(ClientGameTestContext context, TestServerContext server, String stage) {
        this.close(context, server, stage);
        context.runOnClient(mc -> {
            mc.setCameraEntity(mc.player);
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        });
        context.waitTicks(2);
        this.capture(context, "pilot", stage);
    }

    private void close(ClientGameTestContext context, TestServerContext server, String stage) {
        this.placeCamera(context, server);
        this.capture(context, "close", stage);
    }

    /** Puts the invisible stand about 9 blocks off the subject's front-left quarter, looking at it, and views through it. */
    private int settle = 8;

    private void placeCamera(ClientGameTestContext context, TestServerContext server) {
        int id = server.computeOnServer(s -> {
            VehicleEntity h = heli(s, this.subject);
            Entity stand = s.overworld().getEntity(this.camera);
            Vec3 target = h.position().add(h.vehiclePoseOffset(camAim.x, camAim.y, camAim.z, 1F));
            Vec3 eye = h.position().add(h.vehiclePoseOffset(camEye.x, camEye.y, camEye.z, 1F));
            Vec3 d = target.subtract(eye);
            float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
            stand.snapTo(eye.x, eye.y - stand.getEyeHeight(), eye.z, yaw, pitch);
            stand.setYHeadRot(yaw);
            return stand.getId();
        });
        context.waitTicks(2);
        context.runOnClient(mc -> {
            Entity stand = mc.level.getEntity(id);
            check(stand != null, "camera stand not on client");
            mc.setCameraEntity(stand);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
        });
        // Let the stand and camera interpolation settle on the new pose before any frame is taken.
        context.waitTicks(settle);
    }

    private void capture(ClientGameTestContext context, String view, String stage) {
        context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
        context.takeScreenshot(String.format("ah6dmg_%02d_%s_%s", ++this.shot, view, stage));
    }

    private int clientId(TestServerContext server, UUID id) {
        return server.computeOnServer(s -> heli(s, id).getId());
    }

    private void controlIntact(MinecraftServer s) {
        VehicleEntity c = heli(s, this.control);
        check(c != null && c.vehicleHealth() == c.maxVehicleHealth() && c.brokenPartMask() == 0
                && c.wreckState() == VehicleEntity.WRECK_NONE, "control AH-6 was damaged");
    }

    private static VehicleEntity heli(MinecraftServer s, UUID id) {
        return s.overworld().getEntity(id) instanceof VehicleEntity v ? v : null;
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
