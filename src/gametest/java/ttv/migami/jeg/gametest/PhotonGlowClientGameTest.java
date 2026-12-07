package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.compat.ShaderPacks;
import ttv.migami.jeg.client.render.MissileBlastRenderer;
import ttv.migami.jeg.network.MissileBlastPayload;
import ttv.migami.jeg.vehicle.entity.MortarEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;

/**
 * The additive glows drawn in the lightning pass (blast firelight and sparks, missile trail halo and flame, the mortar
 * impact ring and its beam) by day and by night, with whatever shader state the run has (the pack run: Photon on; -PpackExclude=shaders: off). Screenshots only
 * (glow_SCENE_t_MODE_TIME): the picture is judged by eye. Logs whether a shader pack was in use for each mode.
 */
public class PhotonGlowClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final double GROUND = -60.0D;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.renderDistance().set(8));
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(100);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("weather clear");
            context.runOnClient(mc -> mc.options.hideGui = true);
            String mode = context.computeOnClient(mc -> ShaderPacks.inUse()) ? "on" : "off";
            LOG.info("[photon-glow] shader pack in use: {}", mode);
            for (String time : new String[] {"noon", "midnight"}) {
                server.runCommand("time set " + time);
                this.blast(context, server, mode, time);
                this.trail(context, server, mode, time);
            }
            this.mortar(context, server, mode);
            context.runOnClient(mc -> mc.options.hideGui = false);
        }
        LOG.info("[photon-glow] COMPLETE");
    }

    /** A large blast on the ground close ahead (the report repro), frozen at tick 3, then 8. */
    private void blast(ClientGameTestContext context, TestServerContext server, String mode, String time) {
        server.runCommand("tp @p 0.5 -55 -15.5 0 10");
        context.runOnClient(mc -> {
            MissileBlastRenderer.clear();
            mc.options.setCameraType(CameraType.FIRST_PERSON);
        });
        context.waitTicks(10);
        for (int hold : new int[] {3, 8}) {
            context.runOnClient(mc -> {
                MissileBlastRenderer.clear();
                MissileBlastRenderer.holdAge = hold;
                MissileBlastRenderer.add(new MissileBlastPayload(new Vec3(0.5D, GROUND + 0.5D, 16.5D), 14.0F, 24.0F, false, true));
            });
            context.waitTicks(hold + 6);
            context.takeScreenshot("glow_blast_t" + hold + "_" + mode + "_" + time);
        }
        context.runOnClient(mc -> {
            MissileBlastRenderer.holdAge = -1;
            MissileBlastRenderer.clear();
        });
        context.waitTicks(5);
    }

    /** An AGM-65G flying across the view a few blocks off, its motor halo and flame beside the camera. */
    private void trail(ClientGameTestContext context, TestServerContext server, String mode, String time) {
        server.runCommand("tp @p 0.5 -45 0.5 0 0");
        context.waitTicks(10);
        server.runOnServer(s -> {
            var level = s.overworld();
            var owner = EntityType.MARKER.create(level, EntitySpawnReason.COMMAND);
            owner.setPos(-14.0D, -35.0D, 22.0D);
            level.addFreshEntity(owner);
            level.addFreshEntity(new VehicleMissileEntity(level, owner, null, new Vec3(-4.0D, -45.0D, 12.0D), new Vec3(1.2D, 0.0D, 0.0D),
                    Reference.id("vehicle_agm65g_missile")));
        });
        context.waitTicks(5);
        context.runOnClient(mc -> {
            mc.player.setYRot(-45.0F);
            mc.player.setXRot(0.0F);
        });
        context.waitTicks(4);
        context.takeScreenshot("glow_trail_" + mode + "_" + time);
        context.waitTicks(40);
        server.runCommand("kill @e[type=jeg:vehicle_agm65g_missile]");
        server.runCommand("kill @e[type=minecraft:marker]");
        context.waitTicks(5);
    }

    /** The mortar gunner with the tube up at 85 degrees: the impact ring and its beam, by day and night. */
    private void mortar(ClientGameTestContext context, TestServerContext server, String mode) {
        server.runCommand("time set noon");
        server.runCommand("tp @a 0.5 -60 0.5 0 55");
        server.runCommand("give @a jeg:mortar 1");
        context.runOnClient(mc -> {
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.player.getInventory().setSelectedSlot(0);
        });
        context.waitTicks(40);
        context.getInput().pressKey(options -> options.keyUse);
        context.waitTicks(5);
        int id = server.computeOnServer(s -> {
            for (var entity : s.overworld().getAllEntities()) {
                if (entity instanceof MortarEntity mortar) {
                    return mortar.getId();
                }
            }
            throw new AssertionError("the mortar was not deployed");
        });
        context.waitTicks(MortarEntity.SETUP_TICKS + 2);
        server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).startRiding(s.overworld().getEntity(id), true, true));
        server.runOnServer(s -> ((MortarEntity) s.overworld().getEntity(id)).setElevation(82.0F));
        context.waitTicks(40);
        for (String time : new String[] {"noon", "midnight"}) {
            server.runCommand("time set " + time);
            for (CameraType view : new CameraType[] {CameraType.FIRST_PERSON, CameraType.THIRD_PERSON_BACK}) {
                context.runOnClient(mc -> {
                    mc.options.setCameraType(view);
                    // Face the predicted impact so the ring and beam are on screen.
                    var mortar = (MortarEntity) mc.player.getVehicle();
                    Vec3 impact = ttv.migami.jeg.vehicle.client.MortarAim.predict(mortar, 1.0F).impact();
                    Vec3 eye = mc.player.getEyePosition();
                    Vec3 d = impact.subtract(eye);
                    mc.player.setYRot((float) (Math.toDegrees(Math.atan2(-d.x, d.z))));
                    mc.player.setXRot((float) (-Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)))));
                });
                context.waitTicks(6);
                context.takeScreenshot("glow_mortar_" + (view == CameraType.FIRST_PERSON ? "1p" : "f5") + "_" + mode + "_" + time);
            }
        }
    }
}
