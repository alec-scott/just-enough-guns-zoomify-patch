package ttv.migami.jeg.gametest;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Locale;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling;
import ttv.migami.jeg.vehicle.entity.SupportVehicleEntity;

/**
 * The lamp-spill cache (2026-12-03: a parked FSV-6 and CH-47 with their lamps on took a quarter of the render thread's
 * work at the player's base, every face's light worked out again each frame): with an FSV-6 set up at night, its
 * generator running its awning light and mast floodlights, nearly every spill face's light must come from the cache
 * once it has been seen, the picture must be the same with the cache off, and past the spill's range (48 blocks)
 * nothing is drawn for it at all. (A parked CH-47 until its cabin lamps became the cabin's light and its lamps went
 * out with nobody aboard, 2026-12-03.) Screenshots: spill_cache_{on,off}.
 */
public class SpillCacheClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final double GROUND = -60.0D;
    /** Share of the spill faces that must come from the cache on a parked vehicle. */
    private static final double MIN_REUSED = 0.9D;
    /** Without shaders: share of pixels allowed to differ by more than {@link #TOLERANCE}. */
    private static final double MAX_DIFFERENT = 0.001D;
    private static final int TOLERANCE = 6;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule doDaylightCycle false");
            server.runCommand("gamerule doMobSpawning false");
            server.runCommand("gamerule doWeatherCycle false");
            server.runCommand("gamemode creative @a");
            server.runCommand("time set midnight");
            server.runOnServer(s -> {
                SupportVehicleEntity truck = ModEntities.TRUCK.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                if (truck == null) {
                    throw new AssertionError("could not create the FSV-6");
                }
                truck.snapTo(0.0D, GROUND, 0.0D, 0.0F, 0.0F);
                truck.addEnergy(truck.maxVehicleEnergy());
                s.overworld().addFreshEntity(truck);
                this.truckId = truck.getUUID();
            });
            context.waitTicks(20);
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                player.teleportTo(s.overworld(), 6.0D, GROUND, -6.0D, java.util.Set.of(), 0.0F, 0.0F, true);
            });
            context.waitTicks(5);
            String deploy = server.computeOnServer(s -> this.truck(s).requestDeploy(s.getPlayerList().getPlayers().getFirst()).name());
            context.waitTicks(ttv.migami.jeg.vehicle.util.SupportRig.DEPLOY_TICKS + 30);
            boolean lit = server.computeOnServer(s -> this.truck(s).isDeployed() && this.truck(s).generatorRunning());
            LOGGER.info("[spill-cache] FSV-6 deploy {}: deployed and on its generator {}", deploy, lit);
            server.runCommand("gamemode spectator @a");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
                mc.options.cloudStatus().set(CloudStatus.OFF);
                mc.options.particles().set(ParticleStatus.MINIMAL);
            });
            VehicleDrawCulling.set(true);
            VehicleDrawCulling.spillCheck = false;

            // Close by, under the awning: its light strip lights the slide-out's wall and the awning cell by cell.
            view(server, 9.0D);
            context.waitTicks(40);
            VehicleDrawCulling.spillFacesReused = 0;
            VehicleDrawCulling.spillFacesWorkedOut = 0;
            context.waitTicks(40);
            long reused = VehicleDrawCulling.spillFacesReused;
            long workedOut = VehicleDrawCulling.spillFacesWorkedOut;
            double share = reused + workedOut == 0 ? 0.0D : (double) reused / (reused + workedOut);
            LOGGER.info("[spill-cache] FSV-6 set up at night, 2 s: {} spill faces from the cache, {} worked out ({}% reused)",
                    reused, workedOut, String.format(Locale.ROOT, "%.1f", share * 100.0D));
            if (reused + workedOut == 0) {
                throw new AssertionError("no lamp-spill faces drawn: the FSV-6's awning and mast lights lit nothing");
            }
            if (share < MIN_REUSED) {
                throw new AssertionError("only " + String.format(Locale.ROOT, "%.1f", share * 100.0D)
                        + "% of the set-up FSV-6's spill faces came from the cache (want at least " + (int) (MIN_REUSED * 100) + "%)");
            }

            // The same picture with the cache off.
            boolean exact = !context.computeOnClient(mc -> ttv.migami.jeg.client.compat.ShaderPacks.inUse());
            Path on = context.takeScreenshot("spill_cache_on");
            VehicleDrawCulling.spillCache = false;
            context.waitTicks(10);
            Path off = context.takeScreenshot("spill_cache_off");
            VehicleDrawCulling.spillCache = true;
            context.waitTicks(10);
            Path onAgain = context.takeScreenshot("spill_cache_on_again");
            double changed = differentShare(on, off);
            double noise = differentShare(on, onAgain);
            LOGGER.info("[spill-cache] cache on vs off: {}% of pixels differ (on vs on again: {}%; {})",
                    pct(changed), pct(noise), exact ? "no shaders, must match" : "shader pack, for reference");
            if (exact && changed > MAX_DIFFERENT) {
                throw new AssertionError("the cache changed the picture: " + pct(changed) + "% of pixels (see spill_cache_*)");
            }

            // For reference: the spill pass's time and the frame rate here with the cache on and off.
            double[] on1 = timed(context);
            VehicleDrawCulling.spillCache = false;
            double[] off1 = timed(context);
            VehicleDrawCulling.spillCache = true;
            double[] on2 = timed(context);
            LOGGER.info("[spill-cache] at 9 blocks, spill pass per frame: {} ms and {} quads with the cache ({} fps), {} ms and {} quads without ({} fps), {} ms with again ({} fps)",
                    ms(on1[0]), (int) on1[2], (int) on1[1], ms(off1[0]), (int) off1[2], (int) off1[1], ms(on2[0]), (int) on2[1]);

            // For a person to look at: the spill at each cell size (fine, twice and four times as large).
            for (double distance : new double[]{12.0D, 24.0D, 40.0D}) {
                view(server, distance);
                context.waitTicks(30);
                context.takeScreenshot("spill_cache_at_" + (int) distance);
            }

            // Past the spill's range: nothing drawn for it.
            view(server, 60.0D);
            context.waitTicks(30);
            long before = VehicleDrawCulling.spillFacesReused + VehicleDrawCulling.spillFacesWorkedOut;
            context.waitTicks(20);
            long far = VehicleDrawCulling.spillFacesReused + VehicleDrawCulling.spillFacesWorkedOut - before;
            LOGGER.info("[spill-cache] at 60 blocks: {} spill faces drawn in 1 s", far);
            if (far != 0) {
                throw new AssertionError(far + " spill faces drawn for an FSV-6 60 blocks away (the spill ends at 48)");
            }
        } finally {
            VehicleDrawCulling.set(true);
        }
    }

    /**
     * Spill time per draw (ms) and draws per second over two seconds, after one to settle. With the one FSV-6 in view,
     * a draw is a frame.
     */
    private static double[] timed(ClientGameTestContext context) {
        context.waitTicks(20);
        long nanos = VehicleDrawCulling.spillNanos;
        long draws = VehicleDrawCulling.spillDraws;
        long quads = VehicleDrawCulling.spillQuads;
        long start = System.nanoTime();
        context.waitTicks(40);
        double seconds = (System.nanoTime() - start) / 1.0E9D;
        long drawn = VehicleDrawCulling.spillDraws - draws;
        double perDraw = drawn == 0 ? 0.0D : (VehicleDrawCulling.spillNanos - nanos) / 1.0E6D / drawn;
        return new double[]{perDraw, drawn / seconds, drawn == 0 ? 0.0D : (double) (VehicleDrawCulling.spillQuads - quads) / drawn};
    }

    private static String ms(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    /** The camera {@code distance} blocks out from the FSV-6's awning side, a little behind, looking at the awning. */
    private void view(TestServerContext server, double distance) {
        server.runOnServer(s -> {
            SupportVehicleEntity truck = this.truck(s);
            Vec3 at = ttv.migami.jeg.vehicle.util.SupportRig.world(truck, 40.0D + distance * 16.0D * 0.94D, 24.0D, 16.0D + distance * 16.0D * 0.35D);
            Vec3 target = ttv.migami.jeg.vehicle.util.SupportRig.world(truck, 36.0D, 36.0D, 16.0D);
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), String.format(Locale.ROOT,
                    "tp @a %.2f %.2f %.2f facing %.2f %.2f %.2f", at.x, at.y, at.z, target.x, target.y, target.z));
        });
    }

    private java.util.UUID truckId;

    private SupportVehicleEntity truck(net.minecraft.server.MinecraftServer server) {
        return (SupportVehicleEntity) server.overworld().getEntity(this.truckId);
    }

    private static String pct(double share) {
        return String.format(Locale.ROOT, "%.4f", share * 100.0D);
    }

    private static double differentShare(Path a, Path b) {
        try {
            BufferedImage first = ImageIO.read(a.toFile());
            BufferedImage second = ImageIO.read(b.toFile());
            if (first.getWidth() != second.getWidth() || first.getHeight() != second.getHeight()) {
                return 1.0D;
            }
            long different = 0;
            for (int y = 0; y < first.getHeight(); y++) {
                for (int x = 0; x < first.getWidth(); x++) {
                    int p = first.getRGB(x, y);
                    int q = second.getRGB(x, y);
                    if (Math.abs(((p >> 16) & 0xFF) - ((q >> 16) & 0xFF)) > TOLERANCE
                            || Math.abs(((p >> 8) & 0xFF) - ((q >> 8) & 0xFF)) > TOLERANCE
                            || Math.abs((p & 0xFF) - (q & 0xFF)) > TOLERANCE) {
                        different++;
                    }
                }
            }
            return (double) different / ((long) first.getWidth() * first.getHeight());
        } catch (java.io.IOException e) {
            throw new AssertionError("could not read screenshots " + a + ", " + b, e);
        }
    }
}
