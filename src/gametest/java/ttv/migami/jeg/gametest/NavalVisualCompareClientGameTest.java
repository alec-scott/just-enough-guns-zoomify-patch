package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.client.compat.ShaderPacks;
import ttv.migami.jeg.client.render.MissileBlastRenderer;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.network.MissileBlastPayload;
import ttv.migami.jeg.vehicle.client.ShellGunAim;
import ttv.migami.jeg.vehicle.entity.Bl132Entity;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;

/**
 * Captures naval gun (Mk42 and BL-132) muzzle firing, shell impact (both live and tick-frozen KIND_SHELL),
 * and impact marker visuals under Photon for before/after visual comparison.
 */
public class NavalVisualCompareClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final double GROUND = -60.0D;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.renderDistance().set(10));
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(80);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("weather clear");
            server.runCommand("time set noon");
            context.runOnClient(mc -> {
                mc.options.hideGui = true;
                mc.gui.getChat().clearMessages(true);
            });
            String mode = context.computeOnClient(mc -> ShaderPacks.inUse()) ? "photon" : "vanilla";
            LOG.info("[naval-visual] shader mode: {}", mode);

            this.frozenShellImpacts(context, server, mode);
            this.shockRingDelay(context, server, mode);
            this.mk42LiveAndMarker(context, server, mode);
            this.bl132Salvo(context, server, mode);

            context.runOnClient(mc -> {
                MissileBlastRenderer.holdAge = -1;
                MissileBlastRenderer.clear();
                mc.options.hideGui = false;
            });
        }
        LOG.info("[naval-visual] COMPLETE");
    }

    private void frozenShellImpacts(ClientGameTestContext context, TestServerContext server, String mode) {
        for (String time : new String[] {"noon", "midnight"}) {
            server.runCommand("time set " + time);
            server.runCommand("tp @p 0.5 -55 -8.5 0 11");
            context.runOnClient(mc -> {
                MissileBlastRenderer.clear();
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.gui.getChat().clearMessages(true);
            });
            context.waitTicks(12);
            // Mk42 HE: explosionPower=6.0, blastRadius=10.0, KIND_SHELL.
            for (int hold : new int[] {2, 4, 8, 16}) {
                context.runOnClient(mc -> {
                    MissileBlastRenderer.clear();
                    MissileBlastRenderer.holdAge = hold;
                    MissileBlastRenderer.add(new MissileBlastPayload(new Vec3(0.5D, GROUND + 0.5D, 18.5D), 6.0F, 10.0F, false, true)
                            .moving(new Vec3(0.0D, -2.0D, 6.0D), MissileBlastPayload.KIND_NAVAL_SHELL));
                });
                context.waitTicks(hold + 6);
                context.takeScreenshot("naval_mk42_impact_t" + hold + "_" + mode + "_" + time);
            }
            // BL-132 HE: explosionPower=6.5, blastRadius=11.0, KIND_SHELL.
            for (int hold : new int[] {3, 8}) {
                context.runOnClient(mc -> {
                    MissileBlastRenderer.clear();
                    MissileBlastRenderer.holdAge = hold;
                    MissileBlastRenderer.add(new MissileBlastPayload(new Vec3(0.5D, GROUND + 0.5D, 18.5D), 6.5F, 11.0F, false, true)
                            .moving(new Vec3(0.0D, -2.0D, 6.0D), MissileBlastPayload.KIND_NAVAL_SHELL));
                });
                context.waitTicks(hold + 6);
                context.takeScreenshot("naval_bl132_impact_t" + hold + "_" + mode + "_" + time);
            }
        }
        context.runOnClient(mc -> {
            MissileBlastRenderer.holdAge = -1;
            MissileBlastRenderer.clear();
        });
        context.waitTicks(5);
    }

    /** Measures and captures the 2-tick visual delay on the air compression ring (fireball at t=1..2, ring from t=3+). */
    private void shockRingDelay(ClientGameTestContext context, TestServerContext server, String mode) {
        server.runCommand("time set noon");
        server.runCommand("tp @p 0.5 -55 -8.5 0 11");
        context.runOnClient(mc -> {
            MissileBlastRenderer.clear();
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.gui.getChat().clearMessages(true);
        });
        context.waitTicks(10);
        float[] radii = new float[5];
        int[] counts = new int[5];
        for (int hold = 1; hold <= 4; hold++) {
            int tick = hold;
            context.runOnClient(mc -> {
                MissileBlastRenderer.clear();
                MissileBlastRenderer.holdAge = tick;
                MissileBlastRenderer.add(new MissileBlastPayload(new Vec3(0.5D, GROUND + 0.5D, 18.5D), 6.0F, 10.0F, false, true)
                        .moving(new Vec3(0.0D, -2.0D, 6.0D), MissileBlastPayload.KIND_NAVAL_SHELL));
            });
            context.waitTicks(hold + 4);
            float[] res = context.computeOnClient(mc -> {
                float[] out = new float[4 * 24];
                int n = MissileBlastRenderer.collectShockFronts(out, 4, mc.gameRenderer.getMainCamera().position(), 0.0F);
                return new float[] {n, n > 0 ? out[3] : 0.0F};
            });
            counts[hold] = (int) res[0];
            radii[hold] = res[1];
            LOG.info("[naval-visual] shock delay ({}) t={}: fronts={} radius={}", mode, hold, counts[hold], String.format(java.util.Locale.ROOT, "%.2f", radii[hold]));
            context.takeScreenshot("naval_shock_delay_t" + hold + "_" + mode);
        }
        context.runOnClient(mc -> {
            MissileBlastRenderer.holdAge = -1;
            MissileBlastRenderer.clear();
        });
        if (counts[1] != 0 || counts[2] != 0) {
            throw new AssertionError("expected air compression ring delayed through t=2, got fronts t1=" + counts[1] + " t2=" + counts[2]);
        }
        if (counts[3] < 1 || counts[4] < 1 || !(radii[4] > radii[3] && radii[3] > 0.0F)) {
            throw new AssertionError("expected expanding compression ring at t=3..4, got counts=" + counts[3] + "/" + counts[4]
                    + " radii=" + radii[3] + "/" + radii[4]);
        }
    }

    private void mk42LiveAndMarker(ClientGameTestContext context, TestServerContext server, String mode) {
        server.runCommand("time set noon");
        // Target wall 42 blocks ahead along +Z so live HE shell impacts right in frame.
        server.runCommand("fill -4 -60 42 5 -52 44 minecraft:stone_bricks");
        server.runCommand("summon jeg:mk42 0.5 -60 0.5 {Rotation:[0f,0f]}");
        context.waitTicks(15);
        int gunId = server.computeOnServer(s -> {
            for (var entity : s.overworld().getAllEntities()) {
                if (entity instanceof Mk42Entity gun) {
                    gun.vehicleInventory().setItem(0, new ItemStack(ModItems.SHELL_5IN_HE.get(), 16));
                    return gun.getId();
                }
            }
            throw new AssertionError("Mk42 not summoned");
        });
        server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).startRiding(s.overworld().getEntity(gunId), true, true));
        context.runOnClient(mc -> {
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.player.setYRot(0.0F);
            mc.player.setXRot(-2.0F);
            mc.gui.getChat().clearMessages(true);
        });
        context.waitTicks(15);
        context.getInput().pressKey(KeyBindings.RELOAD);
        context.waitTicks(140);

        // Live fire: capture muzzle flare + smoke + live impact.
        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(1);
        context.takeScreenshot("naval_mk42_muzzle_t1_" + mode);
        context.waitTicks(1);
        context.takeScreenshot("naval_mk42_muzzle_t2_" + mode);
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(2);
        context.takeScreenshot("naval_mk42_muzzle_t4_" + mode);
        context.waitTicks(3);
        context.takeScreenshot("naval_mk42_live_impact_t7_" + mode);
        context.waitTicks(4);
        context.takeScreenshot("naval_mk42_live_impact_t11_" + mode);
        context.waitTicks(20);

        // Impact marker at high elevation so ring + beam appear on ground ahead.
        context.runOnClient(mc -> {
            mc.player.setYRot(0.0F);
            mc.player.setXRot(-84.0F);
            mc.gui.getChat().clearMessages(true);
        });
        context.waitTicks(80);
        for (String time : new String[] {"noon", "midnight"}) {
            server.runCommand("time set " + time);
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                var gun = (Mk42Entity) mc.player.getVehicle();
                Vec3 impact = ShellGunAim.predict(gun, 1.0F).impact();
                Vec3 eye = mc.player.getEyePosition();
                Vec3 d = impact.subtract(eye);
                mc.player.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
                mc.player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
                mc.gui.getChat().clearMessages(true);
            });
            context.waitTicks(6);
            context.takeScreenshot("naval_mk42_marker_" + mode + "_" + time);
        }
        server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).stopRiding());
        server.runCommand("kill @e[type=jeg:mk42]");
        context.waitTicks(10);
    }

    private void bl132Salvo(ClientGameTestContext context, TestServerContext server, String mode) {
        server.runCommand("time set noon");
        server.runCommand("fill 16 -60 42 25 -52 44 minecraft:stone_bricks");
        server.runCommand("summon jeg:bl132 20.5 -60 0.5 {Rotation:[0f,0f]}");
        context.waitTicks(15);
        int gunId = server.computeOnServer(s -> {
            for (var entity : s.overworld().getAllEntities()) {
                if (entity instanceof Bl132Entity gun) {
                    gun.vehicleInventory().setItem(0, new ItemStack(ModItems.SHELL_5IN_HE.get(), 16));
                    return gun.getId();
                }
            }
            throw new AssertionError("BL-132 not summoned");
        });
        server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).startRiding(s.overworld().getEntity(gunId), true, true));
        context.runOnClient(mc -> {
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            mc.player.setYRot(0.0F);
            mc.player.setXRot(-2.0F);
            mc.gui.getChat().clearMessages(true);
        });
        context.waitTicks(15);
        context.getInput().pressKey(KeyBindings.RELOAD);
        context.waitTicks(110);

        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(2);
        context.takeScreenshot("naval_bl132_muzzle_t2_" + mode);
        context.waitTicks(4);
        context.takeScreenshot("naval_bl132_muzzle_t6_" + mode);
        context.waitTicks(6);
        context.getInput().releaseKey(options -> options.keyAttack);
        context.takeScreenshot("naval_bl132_live_impact_t12_" + mode);
        context.waitTicks(15);
        server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).stopRiding());
        server.runCommand("kill @e[type=jeg:bl132]");
    }
}
