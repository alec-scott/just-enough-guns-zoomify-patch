package ttv.migami.jeg.gametest;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Screenshot;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.client.render.AircraftLights;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;
import ttv.migami.jeg.vehicle.flight.Ac130ScenicFlight;

public final class Ac130LightsClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final Identifier AC130_TEX = Reference.id("textures/entity/vehicle/ac130.png");
    private static final Identifier AC130_GLOW = Reference.id("textures/entity/vehicle/ac130_glow.png");
    private static final BlockPos ORBIT_START = new BlockPos(0, -29, 32);

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamemode creative @a");
            server.runCommand("tp @a 0.5 220.0 0.5");
            server.runCommand("time set midnight");
            context.waitTicks(15);

            context.runOnClient(mc -> verifyTextures(mc.getResourceManager()));

            int[] ids = server.computeOnServer(s -> {
                var level = s.overworld();
                VehicleEntity ac130 = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
                ac130.snapTo(0.5D, 220.0D, 0.5D, 0.0F, 0.0F);
                ac130.setNoGravity(true);
                level.addFreshEntity(ac130);

                VehicleEntity a10 = ModEntities.A10.get().create(level, EntitySpawnReason.COMMAND);
                a10.snapTo(60.5D, 220.0D, 0.5D, 0.0F, 0.0F);
                a10.setNoGravity(true);
                level.addFreshEntity(a10);

                s.getPlayerList().getPlayers().getFirst().startRiding(ac130, true, true);
                return new int[]{ac130.getId(), a10.getId()};
            });
            context.waitTicks(25);

            context.runOnClient(mc -> {
                VehicleEntity ac130 = (VehicleEntity) mc.level.getEntity(ids[0]);
                VehicleEntity a10 = (VehicleEntity) mc.level.getEntity(ids[1]);
                verifyLightSetsAndFlashMath(ac130, a10);
                verifyFlashRangeSize();
                if (AircraftLights.nightSwitch(1.0F) < 0.99F) {
                    throw new AssertionError("Night switch did not ramp on at midnight");
                }
            });

            int seen = 0;
            for (int tick = 0; tick < 48; tick++) {
                seen |= context.computeOnClient(mc -> {
                    VehicleEntity ac130 = (VehicleEntity) mc.level.getEntity(ids[0]);
                    var lights = AircraftLights.forVehicle(ac130).lights();
                    int strobeSpots = 0;
                    int navStates = 0;
                    float seconds = mc.level.getGameTime() / 20.0F;
                    float seed = AircraftLights.seed(ac130);
                    for (int slot = 0; slot < lights.size(); slot++) {
                        var lamp = lights.get(slot);
                        if (lamp.kind() == AircraftLights.Kind.STROBE
                                && AircraftLights.hasAc130LampSpot(ac130, slot)) {
                            strobeSpots++;
                        }
                        if (lamp.kind() == AircraftLights.Kind.BEACON && Math.abs(lamp.x()) > 320.0F) {
                            boolean on = AircraftLights.flash(ac130, lamp, seconds, seed) > 0.3F;
                            navStates |= (on ? 1 : 2) << (lamp.x() < 0.0F ? 2 : 4);
                        }
                    }
                    if (strobeSpots != 0 && strobeSpots != 3) {
                        throw new AssertionError("Expected all three AC-130 strobe spots to flash together, got " + strobeSpots);
                    }
                    return navStates | (strobeSpots == 3 ? 1 : 2);
                });
                context.waitTick();
            }
            if (seen != 0b11_11_11) {
                throw new AssertionError("Expected both lit and dark ticks for the strobes, red port lamp and green"
                        + " starboard lamp, observed state bits=" + Integer.toBinaryString(seen));
            }

            server.runCommand("time set noon");
            context.waitTicks(20);
            int daySpots = context.computeOnClient(mc -> {
                VehicleEntity ac130 = (VehicleEntity) mc.level.getEntity(ids[0]);
                var lights = AircraftLights.forVehicle(ac130).lights();
                int count = 0;
                for (int slot = 0; slot < lights.size(); slot++) {
                    var lamp = lights.get(slot);
                    if ((lamp.kind() == AircraftLights.Kind.STROBE || Math.abs(lamp.x()) > 320.0F)
                            && AircraftLights.hasAc130LampSpot(ac130, slot)) count++;
                }
                return count;
            });
            if (daySpots != 0) {
                throw new AssertionError("Expected 0 dynamic spots at noon, got " + daySpots);
            }
            if ("1".equals(System.getenv("JEG_AC130_ORBIT_EVIDENCE"))) {
                captureOrbit(context, server);
            }
        }
    }

    private static void captureOrbit(ClientGameTestContext context, TestServerContext server) {
        int[] display = context.computeOnClient(mc -> new int[]{
                mc.getWindow().getWidth(), mc.getWindow().getHeight(), mc.options.renderDistance().get()});
        boolean shaders = context.computeOnClient(mc -> IrisApi.getInstance().getConfig().areShadersEnabled());
        boolean hideGui = context.computeOnClient(mc -> mc.options.hideGui);
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(12);
            mc.getWindow().setWindowed(1920, 1080);
            mc.options.hideGui = true;
        });
        try {
            server.runCommand("ride @a[limit=1] dismount");
            server.runCommand("tp @a 24.5 -59.0 104.5");
            server.runCommand("time set midnight");
            for (boolean enabled : new boolean[]{true, false}) {
                context.runOnClient(mc -> IrisApi.getInstance().getConfig().setShadersEnabledAndApply(enabled));
                context.waitTicks(30);
                if (context.computeOnClient(mc -> IrisApi.getInstance().isShaderPackInUse()) != enabled) {
                    throw new AssertionError("Orbit capture failed to switch renderer");
                }
                ChunkPos startChunk = ChunkPos.containing(ORBIT_START);
                context.waitFor(mc -> mc.level.getChunkSource().hasChunk(startChunk.x(), startChunk.z()), 100);
                captureOrbitBurst(context, server, enabled ? "photon" : "vanilla");
            }
        } finally {
            context.runOnClient(mc -> {
                IrisApi.getInstance().getConfig().setShadersEnabledAndApply(shaders);
                mc.options.renderDistance().set(display[2]);
                mc.getWindow().setWindowed(display[0], display[1]);
                mc.options.hideGui = hideGui;
            });
        }
    }

    private static void captureOrbitBurst(ClientGameTestContext context, TestServerContext server, String mode) {
        BlockPos center = new BlockPos(260, -29, 32);
        int[] ids = server.computeOnServer(s -> {
            var level = s.overworld();
            Ac130Entity plane = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
            var pilot = EntityType.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            plane.snapTo(ORBIT_START.getX() + 0.5, ORBIT_START.getY() + 0.5, ORBIT_START.getZ() + 0.5, 0.0F, -3.0F);
            plane.setDeltaMovement(0.0, 0.0, 2.6);
            level.addFreshEntity(plane);
            pilot.setNoAi(true);
            pilot.setSilent(true);
            pilot.addTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
            pilot.snapTo(plane.getX(), plane.getY(), plane.getZ(), 0.0F, 0.0F);
            level.addFreshEntity(pilot);
            pilot.startRiding(plane, true, true);
            plane.setAiVehicleInput(Ac130ScenicFlight.fly(plane, center, VehicleInput.EMPTY));
            return new int[]{plane.getId(), pilot.getId()};
        });
        context.waitFor(mc -> mc.level.getEntity(ids[0]) instanceof Ac130Entity plane && plane.isVehicle(), 40);
        int captures = 0;
        float maxTurn = 0.0F;
        server.runCommand("tick freeze");
        try {
            for (int tick = 0; tick < 72 && captures < 12; tick++) {
                server.runOnServer(s -> {
                    var plane = (Ac130Entity) s.overworld().getEntity(ids[0]);
                    plane.setAiVehicleInput(Ac130ScenicFlight.fly(plane, center, VehicleInput.EMPTY));
                });
                server.runCommand("tick step 1");
                context.waitTicks(2);
                float heading = server.computeOnServer(s -> s.overworld().getEntity(ids[0]).getYRot());
                maxTurn = Math.max(maxTurn, Math.abs(heading));
                if (Math.abs(heading) <= 8.0F) continue;
                int distance = context.computeOnClient(mc -> {
                    if (!(mc.level.getEntity(ids[0]) instanceof Ac130Entity plane) || !plane.isVehicle()) return -1;
                    mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, plane.position().add(0.0, 3.0, 0.0));
                    mc.gui.getChat().clearMessages(true);
                    return (int) Math.round(mc.player.getEyePosition().distanceTo(plane.position()));
                });
                if (distance >= 0) {
                    captureRenderedFrame(context, "ac130_ground_burst_" + mode + "_" + tick + "_" + distance + "b.png");
                    captures++;
                }
            }
        } finally {
            server.runOnServer(s -> {
                s.overworld().getEntity(ids[1]).discard();
                s.overworld().getEntity(ids[0]).discard();
            });
            server.runCommand("tick unfreeze");
        }
        if (captures < 12) {
            throw new AssertionError(mode + " orbit only yielded " + captures + " tracked frames, turn " + maxTurn);
        }
        LOGGER.info("AC-130 {} orbit captured {} tracked frames, max turn {} degrees", mode, captures, maxTurn);
    }

    private static void captureRenderedFrame(ClientGameTestContext context, String filename) {
        // Read the normal frame so Sodium's terrain uniforms are prepared by its render loop.
        context.waitTicks(2);
        var saved = new AtomicBoolean();
        var path = context.computeOnClient(mc -> {
            var target = mc.gameDirectory.toPath().resolve("screenshots").resolve(filename);
            try {
                Files.deleteIfExists(target);
            } catch (IOException e) {
                throw new AssertionError("Could not clear orbit frame " + filename, e);
            }
            Screenshot.grab(mc.gameDirectory, filename, mc.getMainRenderTarget(), 1, message -> saved.set(true));
            return target;
        });
        context.waitFor(mc -> saved.get(), 100);
        if (!Files.isRegularFile(path)) {
            throw new AssertionError("Missing orbit frame " + filename);
        }
    }

    private static void verifyFlashRangeSize() {
        try {
            var layer = Class.forName(AircraftLights.class.getPackageName() + ".VehicleLightsLayer");
            var halfSize = layer.getDeclaredMethod("lampHalfSize", float.class, float.class, boolean.class);
            halfSize.setAccessible(true);
            for (float distance : new float[]{3.0F, 22.0F, 32.0F, 150.0F, 300.0F, 500.0F}) {
                float standard = (float) halfSize.invoke(null, 0.16F, distance, false);
                float flash = (float) halfSize.invoke(null, 0.16F, distance, true);
                if (standard != Math.max(0.16F * 0.7F, distance * 0.006F)) {
                    throw new AssertionError("Standard lamp size changed at " + distance + " blocks");
                }
                if (distance <= 32.0F && flash != standard) {
                    throw new AssertionError("Close flash size changed at " + distance + " blocks");
                }
                if (distance >= 150.0F && distance <= 300.0F
                        && (flash / distance < 0.014F || flash / distance > 0.017F)) {
                    throw new AssertionError("Unexpected AC-130 flash angular size at " + distance + " blocks");
                }
                if (distance == 500.0F && flash != 4.8F) {
                    throw new AssertionError("AC-130 flash did not reach its size cap");
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Could not check VehicleLightsLayer sprite sizing", e);
        }
    }

    private static void verifyTextures(net.minecraft.server.packs.resources.ResourceManager rm) {
        int[][] clearedRects = {
                {541, 2138, 565, 2142},
                {573, 2138, 597, 2142},
                {2659, 2100, 2677, 2105},
                {2581, 2100, 2599, 2105},
                {2684, 1725, 2718, 1756},
                {2726, 1725, 2760, 1756},
                {3659, 2041, 3711, 2049},
                {2271, 2100, 2291, 2105}
        };
        int[][] keptBeaconRects = {
                {29, 2174, 35, 2177},
                {85, 2174, 91, 2177}
        };
        try (InputStream baseIn = rm.getResourceOrThrow(AC130_TEX).open();
             InputStream glowIn = rm.getResourceOrThrow(AC130_GLOW).open();
             NativeImage base = NativeImage.read(baseIn);
             NativeImage glow = NativeImage.read(glowIn)) {
            for (int[] r : clearedRects) {
                for (int y = r[1]; y < r[3]; y++) {
                    for (int x = r[0]; x < r[2]; x++) {
                        int ga = (glow.getPixel(x, y) >>> 24) & 0xFF;
                        if (ga != 0) {
                            throw new AssertionError("Baked glow left at (" + x + "," + y + ") alpha=" + ga);
                        }
                        int px = base.getPixel(x, y);
                        int pa = (px >>> 24) & 0xFF;
                        int pr = (px >>> 16) & 0xFF;
                        int pg = (px >>> 8) & 0xFF;
                        int pb = px & 0xFF;
                        if (pa != 255 || Math.max(pr, Math.max(pg, pb)) > 130) {
                            throw new AssertionError("Unpainted or non-opaque lens/tip texel at (" + x + "," + y + ") argb="
                                    + Integer.toHexString(px));
                        }
                    }
                }
            }
            for (int[] r : keptBeaconRects) {
                int lit = 0;
                for (int y = r[1]; y < r[3]; y++) {
                    for (int x = r[0]; x < r[2]; x++) {
                        if (((glow.getPixel(x, y) >>> 24) & 0xFF) > 200) lit++;
                    }
                }
                if (lit == 0) {
                    throw new AssertionError("Dorsal/ventral beacon emissive texels missing in ac130_glow.png");
                }
            }
        } catch (Exception e) {
            throw new AssertionError("Failed to verify AC-130 textures", e);
        }
    }

    private static void verifyLightSetsAndFlashMath(VehicleEntity ac130, VehicleEntity a10) {
        var set = AircraftLights.forVehicle(ac130);
        var lights = set.lights();
        if (lights.get(3).kind() != AircraftLights.Kind.BEACON || Math.abs(lights.get(3).y() - 80.2F) > 0.01F
                || lights.get(4).kind() != AircraftLights.Kind.BEACON || Math.abs(lights.get(4).y() - 9.1F) > 0.01F) {
            throw new AssertionError("Indices 3 and 4 must remain dorsal and ventral beacons for Ac130Renderer.poseLamps");
        }
        AircraftLights.PointLight portNav = null, stbdNav = null, tailStrobe = null, portStrobe = null, stbdStrobe = null;
        for (int i = 0; i < lights.size(); i++) {
            var l = lights.get(i);
            if (l.kind() == AircraftLights.Kind.POSITION) {
                throw new AssertionError("AC-130 still has steady POSITION light at index " + i);
            }
            if (i == 3 || i == 4 || l.kind() == AircraftLights.Kind.COCKPIT) continue;
            if (l.size() > 0.16F) {
                throw new AssertionError("AC-130 wing/tail flashing lamp must be small (<=0.16), got " + l.size());
            }
            if (l.kind() == AircraftLights.Kind.BEACON && l.x() < -320.0F) portNav = l;
            else if (l.kind() == AircraftLights.Kind.BEACON && l.x() > 320.0F) stbdNav = l;
            else if (l.kind() == AircraftLights.Kind.STROBE && l.z() > 275.0F) tailStrobe = l;
            else if (l.kind() == AircraftLights.Kind.STROBE && l.x() < -320.0F) portStrobe = l;
            else if (l.kind() == AircraftLights.Kind.STROBE && l.x() > 320.0F) stbdStrobe = l;
        }
        if (portNav == null || stbdNav == null || tailStrobe == null || portStrobe == null || stbdStrobe == null) {
            throw new AssertionError("Missing one or more required AC-130 wingtip/tail flashing lamps");
        }

        if (portNav.colour() != 0xFF2A1A || stbdNav.colour() != 0x2AFF6A) {
            throw new AssertionError("Expected red port and green starboard wingtip lamps");
        }

        int navOn = 0, navOff = 0, strobePeaks = 0, strobeOff = 0;
        int fullNav = 0, fullWhite = 0;
        boolean prevStrobe = false;
        for (int k = 0; k < 240; k++) {
            float sec = (k / 240.0F) * 1.2F;
            float r = AircraftLights.flash(ac130, portNav, sec, 0.0F);
            float g = AircraftLights.flash(ac130, stbdNav, sec, 0.0F);
            float sw = AircraftLights.flash(ac130, portStrobe, sec, 0.0F);
            float tw = AircraftLights.flash(ac130, tailStrobe, sec, 0.0F);
            if (Math.abs(r - g) > 1.0E-5F || Math.abs(sw - tw) > 1.0E-5F) {
                throw new AssertionError("Wingtip nav or strobe pairs out of step");
            }
            if (r > 0.01F && sw > 0.01F) {
                throw new AssertionError("Red/green wingtip blink overlaps white anti-collision strobe at sec=" + sec);
            }
            if (r == 1.0F) fullNav++;
            if (sw == 1.0F) fullWhite++;
            if (r > 0.5F) navOn++;
            if (r == 0.0F) navOff++;
            boolean curStrobe = sw > 0.5F;
            if (!prevStrobe && curStrobe) strobePeaks++;
            prevStrobe = curStrobe;
            if (sw == 0.0F) strobeOff++;
        }
        if (fullNav < 10 || fullWhite < 20 || navOn == 0 || navOff < 200 || strobePeaks != 2 || strobeOff < 170) {
            throw new AssertionError("Unexpected flash duty cycle: fullNav=" + fullNav + " fullWhite=" + fullWhite + " navOn=" + navOn + " navOff=" + navOff
                    + " strobePeaks=" + strobePeaks + " strobeOff=" + strobeOff);
        }

        var a10Lights = AircraftLights.forVehicle(a10).lights();
        long a10Steady = a10Lights.stream().filter(l -> l.kind() == AircraftLights.Kind.POSITION).count();
        long a10Strobe = a10Lights.stream().filter(l -> l.kind() == AircraftLights.Kind.STROBE && Math.abs(l.size() - 1.5F) < 1e-4F).count();
        if (a10Lights.size() != 10 || a10Steady != 3 || a10Strobe != 2) {
            throw new AssertionError("A-10 light set unexpectedly altered");
        }
    }
}
