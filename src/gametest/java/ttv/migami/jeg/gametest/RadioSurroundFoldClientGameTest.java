package ttv.migami.jeg.gametest;

import java.lang.reflect.Field;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL10;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.vehicle.client.audio.AudioOutputLayout;
import ttv.migami.jeg.vehicle.client.audio.VehicleRadioAudio;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.radio.RadioActionPayload;

/**
 * A parked radio heard from outside, facing it, side-on and facing away (2026-12-08). On a surround device without
 * HRTF the radio's OpenAL source stays inside the front speakers' 30 degrees at its real distance, on the same side,
 * at the same gain behind as in front; on stereo or HRTF it sits at its real position. The device is never reopened.
 *
 * <p>Only Records plays (the other categories are turned down for the run), and each listening phase is separated by
 * a second of near-silence, so an OpenAL wave-writer capture ({@code ALSOFT_CONF}, see the vehicle guide) can be cut
 * into phases: fold on at bearings 0, 90, 180, 270, then the same with the client option {@code vehicleRadioSurroundFrontFold} off.
 */
public class RadioSurroundFoldClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final float[] YAWS = {0.0F, -90.0F, 180.0F, 90.0F};

    @Override
    public void runTest(ClientGameTestContext context) {
        boolean foldSetting = Config.VEHICLE_RADIO_SURROUND_FRONT_FOLD.get();
        Map<SoundSource, Double> saved = context.computeOnClient(mc -> {
            Map<SoundSource, Double> map = new EnumMap<>(SoundSource.class);
            for (SoundSource source : SoundSource.values()) {
                map.put(source, mc.options.getSoundSourceOptionInstance(source).get());
            }
            return map;
        });
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender(false, 2400);
            var server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("forceload add -16 -16 16 16");
            server.runCommand("summon jeg:pickup 0.5 -60 0.5 {Rotation:[0f,0f]}");
            server.runCommand("tp @a 0.5 -60 -6.5 0 0");
            context.waitTicks(10);
            int vehicleId = server.computeOnServer(s -> {
                VehicleEntity v = s.overworld().getEntitiesOfClass(VehicleEntity.class, new AABB(-8, -64, -8, 8, -50, 8)).getFirst();
                v.addEnergy(v.maxVehicleEnergy());
                return v.getId();
            });
            context.runOnClient(mc -> {
                for (SoundSource source : SoundSource.values()) {
                    if (source != SoundSource.MASTER && source != SoundSource.RECORDS) {
                        mc.options.getSoundSourceOptionInstance(source).set(0.0D);
                    }
                }
                ClientPlayNetworking.send(RadioActionPayload.loadUrl(vehicleId, "jeg:test_tone/440"));
            });
            context.waitTicks(60);

            long device = context.computeOnClient(RadioSurroundFoldClientGameTest::device);
            int mode = AudioOutputLayout.outputMode();
            boolean surround = AudioOutputLayout.surround();
            boolean directional = context.computeOnClient(mc -> mc.options.directionalAudio().get());
            LOG.info("[radio-fold] output mode=0x{} surround={} directional={}", Integer.toHexString(mode), surround, directional);

            double records = saved.get(SoundSource.RECORDS);
            float[][] gains = new float[2][4];
            for (int pass = 0; pass < 2; pass++) {
                boolean fold = pass == 0;
                Config.VEHICLE_RADIO_SURROUND_FRONT_FOLD.set(fold);
                for (int i = 0; i < YAWS.length; i++) {
                    float yaw = YAWS[i];
                    context.runOnClient(mc -> {
                        mc.options.getSoundSourceOptionInstance(SoundSource.RECORDS).set(0.001D);
                        mc.player.setYRot(yaw);
                        mc.player.setYHeadRot(yaw);
                        mc.player.setXRot(0.0F);
                    });
                    context.waitTicks(20);
                    context.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(SoundSource.RECORDS).set(records));
                    context.waitTicks(30);
                    Phase p = context.computeOnClient(mc -> phase(mc, vehicleId));
                    gains[pass][i] = p.gain;
                    LOG.info("[radio-fold] phase fold={} yaw={} t={} trueBearing={} heardBearing={} trueDist={} heardDist={} gain={}",
                            fold, yaw, System.currentTimeMillis(), fmt(p.trueBearing), fmt(p.heardBearing), fmt(p.trueDist),
                            fmt(p.heardDist), p.gain);
                    context.waitTicks(30);
                    check(p.playing, "radio stopped playing at yaw " + yaw);
                    check(Math.abs(p.heardDist - p.trueDist) < 0.05D, "heard distance moved: " + p.heardDist + " vs " + p.trueDist);
                    if (surround && fold) {
                        check(Math.abs(p.heardBearing) <= 30.5D, "surround radio left the front arc: " + p.heardBearing);
                        double expected = 30.0D * Math.sin(Math.toRadians(p.trueBearing));
                        check(Math.abs(p.heardBearing - expected) < 1.0D, "surround radio at " + p.heardBearing + ", expected " + expected);
                        check(Math.abs(Math.sin(Math.toRadians(p.trueBearing))) < 0.02D || Math.signum(p.heardBearing) == Math.signum(p.trueBearing),
                                "surround radio swapped sides: " + p.trueBearing + " -> " + p.heardBearing);
                    } else {
                        check(Math.abs(p.heardBearing - p.trueBearing) < 1.0D
                                        || Math.abs(Math.abs(p.heardBearing - p.trueBearing) - 360.0D) < 1.0D,
                                "radio not at its real bearing: " + p.heardBearing + " vs " + p.trueBearing);
                    }
                }
            }
            Config.VEHICLE_RADIO_SURROUND_FRONT_FOLD.set(foldSetting);
            double rearDb = 20.0D * Math.log10(gains[0][2] / gains[0][0]);
            LOG.info("[radio-fold] fold-on gain behind vs in front: {} dB", fmt(rearDb));
            if (surround) {
                check(Math.abs(rearDb) < 0.5D, "surround radio gain behind differs from in front by " + rearDb + " dB");
            } else {
                double expected = directional ? 2.0D : 3.4D;
                check(Math.abs(rearDb - expected) < 0.5D, "rear compensation " + rearDb + " dB, expected " + expected);
            }
            long deviceAfter = context.computeOnClient(RadioSurroundFoldClientGameTest::device);
            check(deviceAfter == device && AudioOutputLayout.outputMode() == mode, "the sound device was reopened or renegotiated");
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.STOP)));
            context.waitTicks(10);
            LOG.info("[radio-fold] COMPLETE");
        } finally {
            Config.VEHICLE_RADIO_SURROUND_FRONT_FOLD.set(foldSetting);
            context.runOnClient(mc -> saved.forEach((source, value) -> mc.options.getSoundSourceOptionInstance(source).set(value)));
        }
    }

    private record Phase(boolean playing, double trueBearing, double heardBearing, double trueDist, double heardDist, float gain) {}

    private static String fmt(double v) {
        return String.format("%.2f", v);
    }

    /** Bearing in degrees from the camera's forward, positive to its right. */
    private static double bearing(Minecraft mc, Vec3 to) {
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 forward = Vec3.directionFromRotation(0.0F, camera.yRot());
        Vec3 right = forward.cross(new Vec3(0.0D, 1.0D, 0.0D));
        return Math.toDegrees(Math.atan2(to.dot(right), to.dot(forward)));
    }

    private static Phase phase(Minecraft mc, int vehicleId) {
        Vec3 listener = mc.gameRenderer.getMainCamera().position();
        Vec3 speaker = mc.level.getEntity(vehicleId).position().add(0.0D, 1.8D, 0.0D);
        float[] pos = new float[3];
        boolean[] playing = new boolean[1];
        float[] gain = new float[1];
        channel(mc, vehicleId, src -> {
            AL10.alGetSourcefv(src, AL10.AL_POSITION, pos);
            playing[0] = AL10.alGetSourcei(src, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING;
            gain[0] = AL10.alGetSourcef(src, AL10.AL_GAIN);
        });
        Vec3 heard = new Vec3(pos[0], pos[1], pos[2]);
        return new Phase(playing[0], bearing(mc, speaker.subtract(listener)), bearing(mc, heard.subtract(listener)),
                listener.distanceTo(speaker), listener.distanceTo(heard), gain[0]);
    }

    private static void channel(Minecraft mc, int vehicleId, java.util.function.IntConsumer read) {
        try {
            SoundInstance sound = VehicleRadioAudio.activeSound(vehicleId);
            check(sound != null, "no active radio sound");
            Field engineField = SoundManager.class.getDeclaredField("soundEngine");
            engineField.setAccessible(true);
            SoundEngine engine = (SoundEngine) engineField.get(mc.getSoundManager());
            Field mapField = SoundEngine.class.getDeclaredField("instanceToChannel");
            mapField.setAccessible(true);
            ChannelAccess.ChannelHandle handle = (ChannelAccess.ChannelHandle) ((Map<?, ?>) mapField.get(engine)).get(sound);
            check(handle != null && !handle.isStopped(), "radio sound has no OpenAL channel");
            CompletableFuture<Void> done = new CompletableFuture<>();
            handle.execute(channel -> {
                try {
                    Field f = channel.getClass().getDeclaredField("source");
                    f.setAccessible(true);
                    read.accept(f.getInt(channel));
                    done.complete(null);
                } catch (Throwable t) {
                    done.completeExceptionally(t);
                }
            });
            done.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("cannot read the radio's OpenAL source", e);
        }
    }

    private static long device(Minecraft mc) {
        try {
            Field engineField = SoundManager.class.getDeclaredField("soundEngine");
            engineField.setAccessible(true);
            Object engine = engineField.get(mc.getSoundManager());
            Field lib = engine.getClass().getDeclaredField("library");
            lib.setAccessible(true);
            Object library = lib.get(engine);
            Field dev = library.getClass().getDeclaredField("currentDevice");
            dev.setAccessible(true);
            return dev.getLong(library);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            LOG.error("[radio-fold] FAILED: {}", message);
            throw new AssertionError(message);
        }
    }
}
