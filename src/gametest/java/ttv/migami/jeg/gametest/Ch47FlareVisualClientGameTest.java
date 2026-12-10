package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.compat.ShaderPacks;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleDecoyEntity;

public class Ch47FlareVisualClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final double X = 0.5D;
    private static final double Y = -48.0D;
    private static final double Z = 0.5D;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(10);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.options.hideGui = true;
        });
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender(false, 2400);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode spectator @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("fill -24 -61 -24 24 -61 24 minecraft:smooth_stone");
            context.waitTicks(10);

            int ch47Id = server.computeOnServer(s -> {
                var level = s.overworld();
                ChinookEntity ch47 = ModEntities.CH47.get().create(level, EntitySpawnReason.COMMAND);
                ch47.snapTo(X, Y, Z, 0.0F, 0.0F);
                ch47.setNoGravity(true);
                ch47.addEnergy(ch47.maxVehicleEnergy());
                level.addFreshEntity(ch47);
                return ch47.getId();
            });
            context.waitTicks(10);

            boolean shaders = context.computeOnClient(mc -> ShaderPacks.inUse());
            String mode = shaders ? "photon" : "vanilla";
            LOGGER.info("[ch47-flares] shaders={}", shaders);

            String[][] shots = {{"dusk", "12800", "0.5"}, {"day", "6000", "80.5"}};
            for (String[] shot : shots) {
                String label = shot[0];
                double cx = Double.parseDouble(shot[2]);
                server.runCommand("time set " + shot[1]);
                server.runOnServer(s -> {
                    var e = s.overworld().getEntity(ch47Id);
                    if (e != null) {
                        e.snapTo(cx, Y, Z, 0.0F, 0.0F);
                    }
                });
                this.lookAt(context, server, cx, Y + 4.2D, Z - 15.5D, cx, Y + 0.4D, Z - 3.0D);
                context.waitTicks(8);

                int fired = this.salvo(server, cx);
                context.waitTicks(6);
                context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
                context.waitTicks(1);
                context.takeScreenshot("ch47_flares_" + mode + "_" + label + "_a");
                context.waitTicks(7);
                context.takeScreenshot("ch47_flares_" + mode + "_" + label + "_b");

                // Close frame looking directly at a near burning flare and its tapered flame into smoke.
                Vec3 flarePos = context.computeOnClient(mc -> {
                    for (VehicleDecoyEntity flare : mc.level.getEntitiesOfClass(
                            VehicleDecoyEntity.class, mc.player.getBoundingBox().inflate(128.0D))) {
                        if (flare.getX() > cx + 2.0D) {
                            return flare.position();
                        }
                    }
                    return null;
                });
                if (flarePos != null) {
                    this.lookAt(context, server,
                            flarePos.x - 1.5D, flarePos.y + 1.8D, flarePos.z - 4.5D,
                            flarePos.x, flarePos.y, flarePos.z);
                    context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
                    context.waitTicks(2);
                    context.takeScreenshot("ch47_flares_" + mode + "_" + label + "_close");
                }

                float burn = context.computeOnClient(mc -> {
                    float best = 0.0F;
                    for (VehicleDecoyEntity flare : mc.level.getEntitiesOfClass(
                            VehicleDecoyEntity.class, mc.player.getBoundingBox().inflate(128.0D))) {
                        best = Math.max(best, flare.flareBurn(1.0F));
                    }
                    return best;
                });
                LOGGER.info("[ch47-flares] {} ({}): fired={} brightest={}", label, mode, fired, burn);
                if (fired < 6 || burn < 0.85F) {
                    throw new AssertionError("Flares failed for " + label + " (" + mode + "): fired=" + fired + " burn=" + burn);
                }

                server.runOnServer(s -> {
                    for (VehicleDecoyEntity flare : s.overworld().getEntitiesOfClass(
                            VehicleDecoyEntity.class, s.getPlayerList().getPlayers().getFirst().getBoundingBox().inflate(256.0D))) {
                        flare.discard();
                    }
                });
                context.waitTicks(4);
            }
            LOGGER.info("[ch47-flares] COMPLETE");
        } finally {
            context.runOnClient(mc -> mc.options.hideGui = false);
        }
    }

    private int salvo(TestServerContext server, double cx) {
        return server.computeOnServer(s -> {
            var level = s.overworld();
            var player = s.getPlayerList().getPlayers().getFirst();
            int count = 0;
            double[][] dirs = {
                    {-0.95D, -0.05D, -0.35D},
                    {0.95D, -0.05D, -0.35D},
                    {-0.75D, -0.18D, -0.55D},
                    {0.75D, -0.18D, -0.55D},
                    {-0.55D, -0.28D, -0.65D},
                    {0.55D, -0.28D, -0.65D}
            };
            for (int i = 0; i < dirs.length; i++) {
                double side = dirs[i][0] < 0 ? -1.8D : 1.8D;
                Vec3 from = new Vec3(cx + side, Y + 1.4D, Z - 4.5D - (i / 2) * 0.4D);
                Vec3 dir = new Vec3(dirs[i][0], dirs[i][1], dirs[i][2]);
                VehicleDecoyEntity flare = VehicleDecoyEntity.flare(level, player, from, dir, 0.55F + 0.08F * (i / 2), 1.5F);
                if (level.addFreshEntity(flare)) {
                    count++;
                }
            }
            return count;
        });
    }

    private void lookAt(ClientGameTestContext context, TestServerContext server,
                        double ex, double ey, double ez, double tx, double ty, double tz) {
        double dx = tx - ex;
        double dy = ty - ey;
        double dz = tz - ez;
        float yaw = (float) (Mth.atan2(-dx, dz) * Mth.RAD_TO_DEG);
        float pitch = (float) (-Mth.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * Mth.RAD_TO_DEG);
        server.runCommand(String.format(java.util.Locale.ROOT, "tp @a %.2f %.2f %.2f %.2f %.2f", ex, ey, ez, yaw, pitch));
        context.waitTicks(2);
    }
}
