package ttv.migami.jeg.gametest;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.client.audio.AudioOutputLayout;
import ttv.migami.jeg.vehicle.client.audio.Ac130RolloutSoundTest;
import ttv.migami.jeg.vehicle.client.audio.JetAudio;
import ttv.migami.jeg.vehicle.client.render.Ac130Renderer;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class Ac130SoundClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        Ac130RolloutSoundTest.verify();
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            var server = world.getServer();
            server.runCommand("summon jeg:ac130 0 -60 4");

            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            context.waitTicks(20);
            context.runOnClient(mc -> checkCold(mc));
            String mount = "ride @p mount @e[type=jeg:ac130,limit=1]";
            server.runCommand(mount);
            startCold(context, true);
            server.runCommand("ride @p dismount");
            context.waitTicks(100);
            context.runOnClient(mc -> checkCold(mc));
            server.runCommand(mount);
            startCold(context, true);
            server.runOnServer(mc -> {
                var player = mc.getPlayerList().getPlayers().getFirst();
                var plane = (VehicleEntity) player.getVehicle();
                if (!plane.onGround() || plane.getSeatIndex(player) != 0) throw new AssertionError("Expected grounded pilot");
                plane.changeSeat(player);
                if (plane.getSeatIndex(player) != 1) throw new AssertionError("Seat transfer failed");
            });
            boolean stopped = false;
            for (int tick = 1; tick <= 100; tick++) {
                context.waitTicks(1);
                boolean playing = context.computeOnClient(Ac130SoundClientGameTest::startupOnly);
                if (playing && (stopped || tick > 10)) throw new AssertionError("Startup after transfer at tick " + tick);
                if (!playing && !stopped) System.out.println("[ac130-audio] startup silent at transfer tick " + tick);
                stopped |= !playing;
            }
            context.runOnClient(mc -> {
                if (!(mc.player.getVehicle() instanceof VehicleEntity plane) || plane.getSeatIndex(mc.player) != 1)
                    throw new AssertionError("Passenger did not remain aboard");
                checkCold(mc);
                System.out.println("[ac130-audio] ground seat 0 to 1, 100 samples without duplicate or shutdown");
            });
            server.runCommand("ride @p dismount");
            context.waitTicks(10);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            server.runCommand(mount);
            startCold(context, false);
            context.waitTicks(129);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            context.waitTicks(24);
            context.runOnClient(mc -> probe(mc, true));
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitTicks(24);
            context.runOnClient(mc -> probe(mc, false));
            server.runCommand("ride @p dismount");
            for (int distance : new int[]{48, 64}) {
                server.runCommand("tp @p " + distance + " -60 4");
                context.waitTicks(16);
                context.runOnClient(mc -> {
                    for (var entity : mc.level.entitiesForRendering()) {
                        if (!(entity instanceof VehicleEntity jet) || !jet.isJet()) continue;
                        String state = JetAudio.describe(jet);
                        System.out.printf("[ac130-audio] distance=%d %s%n", distance, state);
                        int ticks = (int) Math.ceil(distance * 20.0 / 343.0);
                        if (!state.startsWith("delay=" + ticks + " ")) throw new AssertionError(state);
                        return;
                    }
                    throw new AssertionError("AC-130 missing at " + distance);
                });
            }
            server.runCommand("tp @p 0 -60 4");
            context.waitFor(mc -> gain(mc, "vehicle.ac130.engine_shutdown", false) > 0, 150);
            server.runCommand(mount);
            context.waitTicks(16);
            tapThrottle(context);
            context.waitTicks(141);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.getInput().holdKey(options -> options.keyUp);
            try {
                context.waitTicks(38);
                context.getInput().pressKey(KeyBindings.VEHICLE_DEPLOY_DECOY);
                context.waitTicks(4);
                context.runOnClient(mc -> checkBurst(mc, SoundEvents.FIREWORK_ROCKET_LAUNCH));
                context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
                context.waitTicks(12);
                context.runOnClient(mc -> checkBurst(mc, SoundEvents.FIRECHARGE_USE));
                for (int i = 0; i < 220; i++) {
                    if (context.computeOnClient(mc -> gain(mc, "vehicle.ac130.flaps_cockpit", true)) > 0) {
                        context.waitTicks(3);
                        context.runOnClient(mc -> {
                            float flapGain = gain(mc, "vehicle.ac130.flaps_cockpit", true);
                            if (flapGain <= .001F || flapGain > .135F)
                                throw new AssertionError("Unexpected cockpit flap gain " + flapGain);
                        });
                        break;
                    }
                    if (i == 219) throw new AssertionError("Missing flaps_cockpit during 220 ticks of acceleration");
                    context.waitTicks(1);
                }
            } finally {
                context.getInput().releaseKey(options -> options.keyUp);
            }
        }
    }

    private static void startCold(ClientGameTestContext context, boolean inside) {
        context.waitTicks(16);
        context.runOnClient(mc -> {
            if (!(mc.player.getVehicle() instanceof VehicleEntity plane) || plane.getSeatIndex(mc.player) != 0)
                throw new AssertionError("Expected pilot before applying throttle");
            checkCold(mc);
            checkProps(plane, false);
        });
        tapThrottle(context);
        context.waitTicks(12);
        context.runOnClient(mc -> {
            float spool = ((VehicleEntity) mc.player.getVehicle()).jetSpool();
            System.out.println("[ac130-audio] throttle 4 ticks + release 12 ticks, spool=" + spool);
            if (!(spool > 0 && spool < .08F)) throw new AssertionError("Expected gradual startup, spool=" + spool);
            requireSound(mc, inside ? "vehicle.ac130.engine_start_cockpit" : "vehicle.ac130.engine_start", inside);
        });
    }

    private static void tapThrottle(ClientGameTestContext context) {
        context.getInput().holdKey(options -> options.keyUp);
        try {
            context.waitTicks(4);
        } finally {
            context.getInput().releaseKey(options -> options.keyUp);
        }
    }

    private static void checkProps(VehicleEntity plane, boolean running) {
        for (int engine = 0; engine < 4; engine++) {
            float rate = Ac130Renderer.propDegreesPerTick(plane, engine);
            if (running ? !(rate > 0) : rate != 0)
                throw new AssertionError("Prop " + engine + " unexpected degrees/tick " + rate);
        }
        System.out.println("[ac130-audio] four props running=" + running + " spool=" + plane.jetSpool());
    }

    private static boolean startupOnly(Minecraft mc) {
        for (String suffix : new String[]{"", "_cockpit"}) {
            if (gain(mc, "vehicle.ac130.engine_shutdown" + suffix, !suffix.isEmpty()) > 0)
                throw new AssertionError("Shutdown during early seat transfer");
        }
        if (gain(mc, "vehicle.ac130.engine_start", false) > 0) throw new AssertionError("Unexpected exterior startup");
        return gain(mc, "vehicle.ac130.engine_start_cockpit", true) > 0;
    }

    private static void checkCold(Minecraft mc) {
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof VehicleEntity jet) || !jet.isJet()) continue;
            if (jet.jetSpool() != 0) throw new AssertionError("Cold spool " + jet.jetSpool());
            for (String clip : new String[]{"engine_start", "engine_shutdown", "engine_idle", "engine", "apu", "taxi", "runup"}) {
                if (gain(mc, "vehicle.ac130." + clip, false) > 0 || gain(mc, "vehicle.ac130." + clip + "_cockpit", true) > 0)
                    throw new AssertionError("Unexpected " + clip);
            }
            System.out.println("[ac130-audio] cold, no transition");
            return;
        }
        throw new AssertionError("AC-130 missing");
    }

    private static void checkBurst(Minecraft mc, SoundEvent expected) {
        var jet = (VehicleEntity) mc.player.getVehicle();
        double speed = jet.getDeltaMovement().horizontalDistance();
        System.out.printf("[ac130-audio] view=%s speed=%.3f%n", mc.options.getCameraType(), speed);
        if (speed <= .001 || jet.vehicleDecoyCooldown() <= 0) throw new AssertionError("Expected moving burst");
        requireSound(mc, expected.location().getPath(), true);
        if (gain(mc, SoundEvents.WIND_CHARGE_BURST.value().location().getPath(), true) > 0)
            throw new AssertionError("Unexpected wind burst during flare audio");
    }

    private static void requireSound(Minecraft mc, String path, boolean relative) {
        if (gain(mc, path, relative) <= 0) throw new AssertionError("Missing " + path);
    }

    private static float gain(Minecraft mc, String path, boolean relative) {
        try {
            var engine = SoundManager.class.getDeclaredField("soundEngine");
            engine.setAccessible(true);
            var field = SoundEngine.class.getDeclaredField("instanceToChannel");
            field.setAccessible(true);
            var channels = (Map<?, ?>) field.get(engine.get(mc.getSoundManager()));
            float max = 0;
            for (var entry : channels.entrySet()) {
                var sound = (SoundInstance) entry.getKey();
                var handle = (ChannelAccess.ChannelHandle) entry.getValue();
                if (sound.getIdentifier().getPath().equals(path) && !handle.isStopped()) {
                    float current = sourceGain(handle, path, relative);
                    if (path.startsWith("vehicle.ac130.engine_start") && max > 0 && current > 0)
                        throw new AssertionError("Duplicate " + path);
                    max = Math.max(max, current);
                }
            }
            return max;
        } catch (Exception e) {
            throw new AssertionError(path, e);
        }
    }

    private static float sourceGain(ChannelAccess.ChannelHandle handle, String path, boolean inside) throws Exception {
        var done = new CompletableFuture<Float>();
        handle.execute(channel -> {
            try {
                var id = channel.getClass().getDeclaredField("source");
                id.setAccessible(true);
                int source = id.getInt(channel);
                int type = AL10.alGetSourcei(source, AL11.AL_SOURCE_TYPE);
                int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
                boolean relative = AL10.alGetSourcei(source, AL10.AL_SOURCE_RELATIVE) != 0;
                float gain = AL10.alGetSourcef(source, AL10.AL_GAIN);
                System.out.printf("[ac130-audio] %s type=%d state=%d relative=%s gain=%.4f%n",
                        path, type, state, relative, gain);
                if (state == AL10.AL_STOPPED) {
                    done.complete(0F);
                    return;
                }
                if (type != AL11.AL_STATIC || state != AL10.AL_PLAYING || relative != inside) {
                    throw new AssertionError("Unexpected OpenAL source for " + path);
                }
                done.complete(gain);
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
        });
        return done.get(3, TimeUnit.SECONDS);
    }

    private static void probe(Minecraft mc, boolean inside) {
        checkProps((VehicleEntity) mc.player.getVehicle(), true);
        try {
            var engine = SoundManager.class.getDeclaredField("soundEngine");
            engine.setAccessible(true);
            var field = SoundEngine.class.getDeclaredField("instanceToChannel");
            field.setAccessible(true);
            var channels = (Map<?, ?>) field.get(engine.get(mc.getSoundManager()));
            var library = SoundEngine.class.getDeclaredField("library");
            library.setAccessible(true);
            Object audio = library.get(engine.get(mc.getSoundManager()));
            var current = audio.getClass().getDeclaredField("currentDevice");
            current.setAccessible(true);
            long device = current.getLong(audio);
            System.out.printf("[ac130-audio] HRTF=%d status=%d output=0x%x%n",
                    ALC10.alcGetInteger(device, AudioOutputLayout.ALC_HRTF_SOFT),
                    ALC10.alcGetInteger(device, AudioOutputLayout.ALC_HRTF_STATUS_SOFT),
                    AudioOutputLayout.outputMode());
            boolean idle = false;
            boolean apu = false;
            boolean taxi = false;
            for (var entry : channels.entrySet()) {
                var sound = (SoundInstance) entry.getKey();
                String path = sound.getIdentifier().getPath();
                if (!path.startsWith("vehicle.ac130.") || !sound.isLooping()) continue;
                var handle = (ChannelAccess.ChannelHandle) entry.getValue();
                if (handle.isStopped()) continue;
                float gain = sourceGain(handle, path, inside);
                String suffix = inside ? "_cockpit" : "";
                if (path.equals("vehicle.ac130.engine_idle" + suffix)) idle = gain > .025F;
                if (path.equals("vehicle.ac130.apu" + suffix)) apu = gain > .015F;
                if (path.equals("vehicle.ac130.taxi" + suffix)) taxi = gain > .025F;
            }
            if (!idle || !apu || !taxi) throw new AssertionError("AC-130 idle mix below gain floor, inside=" + inside
                    + " idle=" + idle + " apu=" + apu + " taxi=" + taxi);
        } catch (Exception e) {
            throw new AssertionError("AC-130 channel probe failed", e);
        }
    }
}
