package ttv.migami.jeg.gametest;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;
import ttv.migami.jeg.network.AircraftTrackPayload;
import ttv.migami.jeg.network.GunReportPayload;
import ttv.migami.jeg.vehicle.client.audio.AudioOutputLayout;
import ttv.migami.jeg.vehicle.client.audio.FarAircraftAudio;
import ttv.migami.jeg.vehicle.client.audio.GunReportAudio;
import ttv.migami.jeg.vehicle.client.overlay.Ac130Sensor;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;

public final class Ac130GunSoundClientGameTest implements FabricClientGameTest {
    private static final String RADIO = "vehicle.ac130.crew.radio_";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            var server = world.getServer();
            server.runCommand("summon jeg:ac130 0 -60 4");
            server.runCommand("ride @p mount @e[type=jeg:ac130,limit=1]");
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                var plane = (Ac130Entity) player.getVehicle();
                if (plane.getSeatIndex(player) != Ac130Entity.GUNNER_SEAT) plane.changeSeat(player);
            });
            context.waitTicks(45);
            awaitChatter(context);
            for (boolean inside : new boolean[]{true, false}) {
                context.runOnClient(mc -> mc.options.setCameraType(inside ? CameraType.FIRST_PERSON : CameraType.THIRD_PERSON_BACK));
                for (int i = 0; i < 120; i++) {
                    context.runOnClient(mc -> fire(mc, 20));
                    context.waitTicks(1);
                    if (i == 5) context.runOnClient(mc -> probe(mc, RADIO, true, true));
                    if (i % 25 == 24) context.runOnClient(mc -> probe(mc, 20, inside, false));
                }
                if (inside) {
                    verifySensorBurst(context);
                } else {
                    verifyMovingBurst(context, server);
                    verifyReports(context, false);
                }
                context.waitTicks(80);
            }
            awaitChatter(context);
            server.runCommand("ride @p dismount");
            context.waitTicks(8);
            context.runOnClient(mc -> probe(mc, RADIO, true, true));
            for (int gun : new int[]{20, 40, 105}) {
                for (int i = 0; i < (gun == 20 ? 12 : 1); i++) {
                    int dx = gun == 40 ? 2 : -2;
                    int distance = 514 + dx * i;
                    context.runOnClient(mc -> {
                        Vec3 at = mc.player.position().add(distance, 0, 0);
                        FarAircraftAudio.track(new AircraftTrackPayload(-gun, "ac130", at, new Vec3(dx, 0, 0), 0, 1, false));
                        GunReportAudio.report(new GunReportPayload(at, "vehicle.ac130.gun_" + gun,
                                gun == 20 ? 2.3F : gun == 40 ? 2.6F : 3F, -gun));
                    });
                    context.waitTicks(1);
                }
                context.waitTicks(10);
                context.runOnClient(mc -> probe(mc, gun, false, true));
                context.waitTicks(gun == 20 ? 14 : 25);
                context.runOnClient(mc -> probe(mc, gun, false, false));
            }
        }
    }

    private static void awaitChatter(ClientGameTestContext context) {
        for (int i = 0; i < 780; i++) {
            if (context.computeOnClient(mc -> channels(mc).keySet().stream()
                    .anyMatch(key -> ((SoundInstance) key).getIdentifier().getPath().startsWith(RADIO)))) {
                context.waitTicks(2);
                System.out.println("[ac130-audio] radio detected after " + i + " polling ticks");
                context.runOnClient(mc -> {
                    var radio = probe(mc, RADIO, true, false);
                    float volume = radio.sound().getVolume();
                    System.out.println("[ac130-audio] radio volume=" + volume + " output gain=" + radio.gain());
                    if (Math.abs(volume - .30F) > .001F) throw new AssertionError("Radio volume " + volume);
                });
                return;
            }
            context.waitTick();
        }
        throw new AssertionError("Missing AC-130 crew chatter");
    }

    private static Map<?, ?> channels(Minecraft mc) {
        try {
            var engine = SoundManager.class.getDeclaredField("soundEngine");
            engine.setAccessible(true);
            var field = SoundEngine.class.getDeclaredField("instanceToChannel");
            field.setAccessible(true);
            return (Map<?, ?>) field.get(engine.get(mc.getSoundManager()));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void verifySensorBurst(ClientGameTestContext context) {
        var before = context.computeOnClient(mc -> probe(mc, 20, true, false));
        context.runOnClient(mc -> {
            if (!(mc.player.getVehicle() instanceof Ac130Entity plane)
                    || plane.getSeatIndex(mc.player) != Ac130Entity.GUNNER_SEAT) {
                throw new AssertionError("Missing AC-130 gunner");
            }
            mc.options.keyUse.setDown(true);
            Ac130Sensor.tick(mc, plane, false);
            if (!Ac130Sensor.zoomed()) throw new AssertionError("AC-130 sensor did not zoom");
        });
        try {
            sustainSensorBurst(context, 16);
            if (!context.computeOnClient(mc -> Ac130Sensor.zoomed())) {
                throw new AssertionError("AC-130 sensor did not stay zoomed");
            }
            context.runOnClient(mc -> fire(mc, 20));
            context.waitTick();
            context.waitTicks(3);
            var during = context.computeOnClient(mc -> probe(mc, 20, true, false));
            context.runOnClient(mc -> fire(mc, 20));
            context.waitTick();
            var after = context.computeOnClient(mc -> probe(mc, 20, true, false));
            if (!before.equals(during) || !before.equals(after)) {
                throw new AssertionError("20 mm loop changed while entering zoom or across a short report gap");
            }

            context.waitTicks(12);
            context.runOnClient(mc -> probe(mc, 20, true, true));
            verifyReports(context, true);
            String loader = "vehicle.howitzer.load";
            context.runOnClient(mc -> {
                var jet = mc.player.getVehicle();
                GunReportAudio.report(new GunReportPayload(jet.position().add(5, 0, 0),
                        GunReportPayload.AC130_CREW_RELOAD + "jeg:" + loader, 2, jet.getId()));
            });
            context.waitTicks(5);
            context.runOnClient(mc -> probe(mc, loader, true, false));
            sustainSensorBurst(context, 2);
            var restarted = context.computeOnClient(mc -> probe(mc, 20, true, false));
            if (restarted.sound() == before.sound()) throw new AssertionError("20 mm loop did not restart after release");

            context.runOnClient(mc -> mc.options.keyUse.setDown(false));
            sustainSensorBurst(context, 10);
            context.runOnClient(mc -> {
                if (Ac130Sensor.zoomed()) throw new AssertionError("AC-130 sensor did not leave zoom");
                if (!restarted.equals(probe(mc, 20, true, false))) {
                    throw new AssertionError("20 mm loop changed while leaving zoom");
                }
            });
        } finally {
            context.runOnClient(mc -> mc.options.keyUse.setDown(false));
        }
    }

    private static void verifyReports(ClientGameTestContext context, boolean inside) {
        String prefix = "vehicle.ac130.gun_40.fire" + (inside ? "_interior_" : "_");
        Playback[] takes = new Playback[3];
        for (int tick = 0; tick < 100; tick++) {
            if (tick == 0 || tick == 11 || tick == 22) context.runOnClient(mc -> fire(mc, 40));
            context.waitTick();
            for (int i = 0; i < takes.length; i++) {
                String path = prefix + (i + 1);
                if (tick == 11 * i + 3) {
                    takes[i] = context.computeOnClient(mc -> probe(mc, path, inside, false));
                }
                Playback take = takes[i];
                if (take == null) continue;
                float offset = context.computeOnClient(mc -> playbackSeconds(take));
                if (offset >= 1.55F) {
                    System.out.printf("[ac130-audio] %s tail reached %.3fs%n", path, offset);
                    takes[i] = null;
                }
            }
            if (tick >= 25 && takes[0] == null && takes[1] == null && takes[2] == null) break;
            if (tick == 99) throw new AssertionError("40 mm playback stalled before tail");
        }
        context.runOnClient(mc -> fire(mc, 105));
        context.waitTicks(5);
        context.runOnClient(mc -> probe(mc, 105, inside, false));
    }

    private static float playbackSeconds(Playback take) {
        if (take.channel().isStopped()) throw new AssertionError("Early cutoff for " + take.sound().getIdentifier());
        var seconds = new CompletableFuture<Float>();
        take.channel().execute(channel -> {
            try {
                var id = channel.getClass().getDeclaredField("source");
                id.setAccessible(true);
                seconds.complete(AL10.alGetSourcef(id.getInt(channel), AL11.AL_SEC_OFFSET));
            } catch (ReflectiveOperationException e) {
                seconds.completeExceptionally(e);
            }
        });
        return seconds.orTimeout(3, TimeUnit.SECONDS).join();
    }

    private static void verifyMovingBurst(ClientGameTestContext context, TestServerContext server) {
        var held = context.computeOnClient(mc -> probe(mc, 20, false, false));
        Vec3 start = context.computeOnClient(mc -> mc.player.position());
        try {
            for (int tick = 0; tick < 40; tick++) {
                boolean zoom = tick >= 8 && tick < 28;
                server.runOnServer(s -> {
                    var plane = s.getPlayerList().getPlayers().getFirst().getVehicle();
                    plane.setPos(plane.position().add(0, 0, 1));
                });
                boolean gap = tick >= 18 && tick < 21;
                context.runOnClient(mc -> {
                    mc.options.keyUse.setDown(zoom);
                    if (!gap) fire(mc, 20);
                });
                context.waitTick();
                if (tick % 4 == 3 || tick == 20) {
                    context.runOnClient(mc -> {
                        var moving = probe(mc, 20, false, false);
                        if (!held.equals(moving)
                                || mc.options.getCameraType() != CameraType.THIRD_PERSON_BACK) {
                            throw new AssertionError("Third-person loop or level changed in motion");
                        }
                    });
                }
                if ((tick == 17 || tick == 39) && context.computeOnClient(mc -> Ac130Sensor.zoomed()) != zoom) {
                    throw new AssertionError("Third-person zoom transition missing");
                }
            }
            if (context.computeOnClient(mc -> mc.player.position().distanceTo(start)) < 10) {
                throw new AssertionError("Listener did not travel with aircraft");
            }
        } finally {
            context.runOnClient(mc -> mc.options.keyUse.setDown(false));
        }
        context.waitTicks(12);
        context.runOnClient(mc -> probe(mc, 20, false, true));
    }

    private static void sustainSensorBurst(ClientGameTestContext context, int ticks) {
        for (int i = 0; i < ticks; i++) {
            context.runOnClient(mc -> fire(mc, 20));
            context.waitTick();
        }
    }

    private static void fire(Minecraft mc, int gun) {
        var jet = mc.player.getVehicle();
        if (jet == null) throw new AssertionError("Missing aircraft");
        GunReportAudio.report(new GunReportPayload(jet.position(), "vehicle.ac130.gun_" + gun, 3, jet.getId()));
    }

    private record Playback(SoundInstance sound, ChannelAccess.ChannelHandle channel, float gain) {}

    private static Playback probe(Minecraft mc, int gun, boolean inside, boolean early) {
        return probe(mc, "vehicle.ac130.gun_" + gun + ".fire", inside, early);
    }

    private static Playback probe(Minecraft mc, String expectedPath, boolean inside, boolean early) {
        try {
            var engine = SoundManager.class.getDeclaredField("soundEngine");
            engine.setAccessible(true);
            var channels = channels(mc);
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
            boolean observer = mc.player.getVehicle() == null;
            int active = 0;
            Playback activeSound = null;

            for (var entry : channels.entrySet()) {
                var sound = (SoundInstance) entry.getKey();
                String path = sound.getIdentifier().getPath();
                if (!path.startsWith(expectedPath)) continue;
                var handle = (ChannelAccess.ChannelHandle) entry.getValue();
                if (handle.isStopped()) continue;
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
                        float pitch = AL10.alGetSourcef(source, AL10.AL_PITCH);
                        System.out.printf("[ac130-audio] %s type=%d state=%d relative=%s gain=%.4f pitch=%.4f%n",
                                path, type, state, relative, gain, pitch);
                        if (observer && (!path.contains("_distant")
                                || (path.startsWith("vehicle.ac130.gun_40.") ? pitch > .94F : pitch < 1.08F))) {
                            throw new AssertionError("Unexpected Doppler for " + path + " at " + pitch);
                        }
                        boolean onboardLoop = !observer && path.startsWith("vehicle.ac130.gun_20.fire");
                        if (onboardLoop && (!path.equals("vehicle.ac130.gun_20.fire" + (inside ? "_interior" : ""))
                                || Math.abs(pitch - 1F) > .001F)) {
                            throw new AssertionError("Wrong onboard loop or pitch for " + path);
                        }
                        if (type != AL11.AL_STATIC || state != AL10.AL_PLAYING || relative != (inside || onboardLoop)) {
                            throw new AssertionError("Unexpected OpenAL source for " + path);
                        }
                        if (onboardLoop) {
                            float[] xyz = new float[3];
                            AL10.alGetSourcefv(source, AL10.AL_POSITION, xyz);
                            if (xyz[0] != 0 || xyz[1] != 0 || xyz[2] != 0
                                    || AL10.alGetSourcei(source, AL10.AL_LOOPING) != AL10.AL_TRUE) {
                                throw new AssertionError("Expected a centered, looping OpenAL source for " + path);
                            }
                        }
                        if (relative && (sound.getX() != 0 || sound.getY() != 0 || sound.getZ() != 0)) {
                            throw new AssertionError("Onboard source is off-center for " + path);
                        }
                        done.complete(gain);
                    } catch (Throwable failure) {
                        done.completeExceptionally(failure);
                    }
                });
                float gain = done.get(3, TimeUnit.SECONDS);
                if (gain > .001F) {
                    active++;
                    activeSound = new Playback(sound, handle, gain);
                }
            }
            if (active != (early ? 0 : 1)) throw new AssertionError(expectedPath + " active channels " + active);
            return activeSound;
        } catch (Exception e) {
            throw new AssertionError("AC-130 gun probe failed", e);
        }
    }
}
