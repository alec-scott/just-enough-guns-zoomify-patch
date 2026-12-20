package ttv.migami.jeg.vehicle.client.audio;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.network.GunReportPayload;

public final class Ac130GunAudio {
    private static final String PREFIX = "vehicle.ac130.gun_";
    private static final String ROTARY = PREFIX + "20";
    // The full-scale interior start and body overlap, so leave headroom for their summed peaks.
    private static final float ROTARY_CABIN_GAIN = .70F;
    private static final int ROTARY_ONBOARD_RELEASE_TICKS = 5;
    private static final int ROTARY_RELEASE_TICKS = 3;
    private static final List<Arrival> QUEUE = new ArrayList<>();
    private static final Map<Integer, Burst> BURSTS = new HashMap<>();
    private static final Map<String, Integer> TAKES = new HashMap<>();
    private static ClientLevel level;

    private Ac130GunAudio() {}

    private record Arrival(GunReportPayload shot, long due, Vec3 velocity, boolean cabin, boolean aboard) {}

    private static void reset(Minecraft mc) {
        if (level == mc.level) return;
        BURSTS.values().forEach(Burst::stop);
        BURSTS.clear();
        QUEUE.clear();
        level = mc.level;
    }

    // The server sends these even outside entity tracking range. Use one clock for both audiences.
    public static boolean report(Minecraft mc, GunReportPayload shot) {
        if (shot.sound().startsWith(GunReportPayload.AC130_CREW_RELOAD)) {
            boolean cabin = mc.player != null && mc.player.getVehicle() != null
                    && mc.player.getVehicle().getId() == shot.gunId() && mc.options.getCameraType().isFirstPerson();
            Vec3 at = cabin ? Vec3.ZERO : shot.muzzle();
            Identifier sound = Identifier.parse(shot.sound().substring(GunReportPayload.AC130_CREW_RELOAD.length()));
            mc.getSoundManager().play(new SimpleSoundInstance(sound, SoundSource.PLAYERS, shot.loudness(), 1.0F,
                    SoundInstance.createUnseededRandom(), false, 0,
                    cabin ? SoundInstance.Attenuation.NONE : SoundInstance.Attenuation.LINEAR, at.x, at.y, at.z, cabin));
            return true;
        }
        if (!shot.sound().startsWith(PREFIX)) return false;
        reset(mc);
        var camera = mc.getCameraEntity();
        if (level == null || camera == null || mc.player == null) return true;
        var source = level.getEntity(shot.gunId());
        var vehicle = mc.player.getVehicle();
        boolean aboard = vehicle != null && vehicle.getId() == shot.gunId();
        if (aboard) Ac130CrewChatter.quiet(mc);
        boolean cabin = aboard && mc.options.getCameraType().isFirstPerson();
        Vec3 velocity = source == null ? FarAircraftAudio.motion(shot.gunId())
                : aboard ? Vec3.ZERO : source.position().subtract(source.xo, source.yo, source.zo);
        long delay = aboard ? 0 : Math.round(camera.position().distanceTo(shot.muzzle()) / 17.15);
        QUEUE.add(new Arrival(shot, level.getGameTime() + delay, velocity, cabin, aboard));
        return true;
    }

    public static void tick(Minecraft mc) {
        reset(mc);
        Ac130CrewChatter.tick(mc);
        if (level == null || mc.getCameraEntity() == null) return;
        long now = level.getGameTime();
        QUEUE.removeIf(event -> {
            if (event.due > now) return false;
            int id = event.shot.gunId();
            Mix mix = new Mix(mc, event);
            if (event.shot.sound().equals(ROTARY)) {
                BURSTS.computeIfAbsent(id, key -> new Burst()).update(mc, mix, now);
            } else {
                Burst previous = BURSTS.remove(id);
                if (previous != null) previous.release(mc);
                mix.play(mc, "fire", 1);
            }
            return true;
        });
        BURSTS.values().removeIf(burst -> {
            int releaseTicks = burst.mix.relative ? ROTARY_ONBOARD_RELEASE_TICKS : ROTARY_RELEASE_TICKS;
            if (now - burst.last < releaseTicks) return false;
            burst.release(mc);
            return true;
        });
    }

    private static final class Mix {
        final String name;
        final Vec3 at;
        final boolean cabin;
        final boolean relative;
        final float near;
        final float distant;
        final float pitch;

        Mix(Minecraft mc, Arrival event) {
            var camera = mc.getCameraEntity();
            name = event.shot.sound();
            cabin = event.cabin;
            // Packet positions can cross the interpolated chase camera between reports.
            relative = cabin || (event.aboard && name.equals(ROTARY));
            at = relative ? Vec3.ZERO : event.shot.muzzle();
            double distance = event.aboard ? 0 : at.distanceTo(camera.position());
            float gain = AircraftSoundRange.volume(distance, event.shot.loudness());
            if (cabin && name.equals(ROTARY)) gain *= ROTARY_CABIN_GAIN;
            near = gain * AircraftSoundRange.nearShare(distance);
            distant = gain * AircraftSoundRange.distantShare(distance);
            pitch = relative ? 1F : GunReportAudio.doppler(event.velocity, camera.position().subtract(camera.xo, camera.yo, camera.zo),
                    at, camera.position());
        }

        void play(Minecraft mc, String part, float gain) {
            String key = name + "." + part;
            int take = TAKES.merge(key, 1, (a, b) -> a % 3 + 1);
            float shift = pitch * (.981F + level.getRandom().nextFloat() * .038F);
            layer(mc, key + (cabin ? "_interior" : "") + "_" + take, near * gain, shift);
            layer(mc, key + "_distant_" + take, distant * gain, shift);
        }

        void layer(Minecraft mc, String path, float gain, float shift) {
            if (gain < .001F) return;
            mc.getSoundManager().play(new SimpleSoundInstance(Reference.id(path), SoundSource.PLAYERS, gain, shift,
                    SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, at.x, at.y, at.z, relative));
        }
    }

    private static final class Burst {
        long last;
        Mix mix;
        Loop body;
        Loop echo;

        void update(Minecraft mc, Mix next, long now) {
            if (mix == null) next.play(mc, "start", .76F);
            if (mix != null && (mix.cabin != next.cabin || mix.relative != next.relative)) stop();
            last = now;
            mix = next;
            body = refresh(mc, body, mix.cabin ? "_interior" : "", mix.near);
            echo = refresh(mc, echo, "_distant", mix.distant);
        }

        Loop refresh(Minecraft mc, Loop loop, String suffix, float gain) {
            if (gain < .001F) {
                if (loop != null) loop.fade();
                return null;
            }
            if (loop == null || loop.isStopped()) {
                loop = new Loop(mix, suffix, gain);
                mc.getSoundManager().play(loop);
            } else {
                loop.update(mix, gain);
            }
            return loop;
        }

        void stop() {
            if (body != null) body.fade();
            if (echo != null) echo.fade();
            body = echo = null;
        }

        void release(Minecraft mc) {
            stop();
            mix.play(mc, "stop", .83F);
        }
    }

    private static final class Loop extends AbstractTickableSoundInstance {
        private boolean fading;

        Loop(Mix mix, String suffix, float gain) {
            super(SoundEvent.createVariableRangeEvent(Reference.id(mix.name + ".fire" + suffix)),
                    SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            looping = true;
            relative = mix.relative;
            attenuation = Attenuation.NONE;
            update(mix, gain);
        }

        void update(Mix mix, float gain) {
            x = mix.at.x;
            y = mix.at.y;
            z = mix.at.z;
            volume = gain;
            pitch = mix.pitch;
        }

        void fade() {
            fading = true;
        }

        @Override
        public void tick() {
            if (fading && (volume *= .28F) < .008F) stop();
        }
    }
}
