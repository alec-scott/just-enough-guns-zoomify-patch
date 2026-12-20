package ttv.migami.jeg.vehicle.client.audio;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModSounds;
import ttv.migami.jeg.network.GunReportPayload;

/**
 * A gun's report (the mortar, the Mk42), heard as the aircraft guns are (guide section 7): on the shared distance curve
 * out to 1024 blocks, the full recording crossfading into the muffled distant one, and arriving a tick per 17 blocks
 * after the shot. The gun's own crew hears its interior recording at once, centred, when it has one; each new round
 * ducks the rounds still ringing from the same gun, so the shot just fired stays in front of a salvo's tails and the
 * takes can sit at a single shot's level instead of leaving room for four overlapping (the BL-132, 2026-12-09).
 */
public final class GunReportAudio {
    private static final double SOUND_SPEED = 17.15D;
    private static final List<Pending> PENDING = new ArrayList<>();
    /** How far a crew report's tail drops when the same gun fires again, eased in over two ticks. */
    static final float CREW_TAIL_DUCK = 0.355F;
    private static final List<CrewReport> CREW = new ArrayList<>();
    /** For game tests: reports played, and the volume of the last near, distant and interior layers. */
    private static int played;
    private static float lastNear;
    private static float lastDistant;
    private static float lastInterior;

    private GunReportAudio() {}

    public static void report(GunReportPayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.getCameraEntity() == null) {
            return;
        }
        ttv.migami.jeg.client.render.MissileBlastRenderer.gunFired(payload);
        if (Ac130GunAudio.report(minecraft, payload)) {
            return;
        }
        if (minecraft.player != null && minecraft.player.getVehicle() != null
                && minecraft.player.getVehicle().getId() == payload.gunId()
                && ModSounds.ALL.containsKey(Reference.id(payload.sound() + ".fire_interior"))) {
            played++;
            lastNear = 0.0F;
            lastDistant = 0.0F;
            lastInterior = 1.0F;
            var sound = ModSounds.ALL.get(Reference.id(payload.sound() + ".fire_interior")).get();
            float pitch = 0.96F + minecraft.level.getRandom().nextFloat() * 0.08F;
            CREW.removeIf(earlier -> !minecraft.getSoundManager().isActive(earlier));
            for (CrewReport earlier : CREW) {
                if (earlier.gunId == payload.gunId()) {
                    earlier.duck();
                }
            }
            CrewReport crew = new CrewReport(sound, pitch, payload.gunId());
            CREW.add(crew);
            minecraft.getSoundManager().play(crew);
            return;
        }
        double distance = minecraft.getCameraEntity().position().distanceTo(payload.muzzle());
        long due = minecraft.level.getGameTime() + Math.round(distance / SOUND_SPEED);
        var gun = minecraft.level.getEntity(payload.gunId());
        PENDING.add(new Pending(payload, due, gun == null ? Vec3.ZERO : gun.position().subtract(gun.xo, gun.yo, gun.zo)));
    }

    public static void tick(Minecraft minecraft) {
        Ac130GunAudio.tick(minecraft);
        if (minecraft.level == null) {
            PENDING.clear();
            return;
        }
        long now = minecraft.level.getGameTime();
        PENDING.removeIf(pending -> {
            if (pending.due > now) {
                return false;
            }
            play(minecraft, pending.report, pending.sourceVelocity);
            return true;
        });
    }

    /**
     * Doppler for a report from a moving gun (the AC-130's): c / (c - v_rel . r), v_rel the gun's velocity when it fired
     * less the listener's now, r the unit vector from the muzzle to the listener; 1.0 for a gun standing still.
     */
    static float doppler(Vec3 sourceVelocity, Vec3 listenerVelocity, Vec3 muzzle, Vec3 listener) {
        Vec3 toListener = listener.subtract(muzzle);
        if (sourceVelocity.lengthSqr() < 1.0E-6D || toListener.lengthSqr() < 1.0E-6D) {
            return 1.0F;
        }
        double closing = sourceVelocity.subtract(listenerVelocity).dot(toListener.normalize());
        return (float) net.minecraft.util.Mth.clamp(SOUND_SPEED / (SOUND_SPEED - closing), 0.5D, 2.0D);
    }

    private static void play(Minecraft minecraft, GunReportPayload report, Vec3 sourceVelocity) {
        if (minecraft.getCameraEntity() == null) {
            return;
        }
        Vec3 muzzle = report.muzzle();
        double distance = minecraft.getCameraEntity().position().distanceTo(muzzle);
        float volume = AircraftSoundRange.volume(distance, report.loudness());
        lastNear = volume * AircraftSoundRange.nearShare(distance);
        lastDistant = volume * AircraftSoundRange.distantShare(distance);
        lastInterior = 0.0F;
        played++;
        var camera = minecraft.getCameraEntity();
        float shift = doppler(sourceVelocity, camera.position().subtract(camera.xo, camera.yo, camera.zo), muzzle, camera.position());
        layer(minecraft, report.sound() + ".fire", lastNear, muzzle, shift);
        layer(minecraft, report.sound() + ".fire_distant", lastDistant, muzzle, shift);
    }

    private static void layer(Minecraft minecraft, String name, float volume, Vec3 at, float shift) {
        var holder = ModSounds.ALL.get(Reference.id(name));
        if (holder == null || volume < 0.005F) {
            return;
        }
        SoundEvent sound = holder.get();
        float pitch = (0.96F + minecraft.level.getRandom().nextFloat() * 0.08F) * shift;
        minecraft.getSoundManager().play(new SimpleSoundInstance(sound.location(), SoundSource.PLAYERS, volume, pitch,
                SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, at.x, at.y, at.z, false));
    }

    public static int played() {
        return played;
    }

    public static float lastNear() {
        return lastNear;
    }

    public static float lastDistant() {
        return lastDistant;
    }

    public static float lastInterior() {
        return lastInterior;
    }

    private record Pending(GunReportPayload report, long due, Vec3 sourceVelocity) {}

    /** A crew report: centred, full level until the same gun fires again, then its tail eases down. */
    static final class CrewReport extends AbstractTickableSoundInstance {
        private final int gunId;
        private float target = 1.0F;

        private CrewReport(SoundEvent sound, float pitch, int gunId) {
            super(sound, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            this.gunId = gunId;
            this.volume = 1.0F;
            this.pitch = pitch;
            this.relative = true;
            this.attenuation = Attenuation.NONE;
        }

        private void duck() {
            this.target *= CREW_TAIL_DUCK;
        }

        @Override
        public void tick() {
            this.volume = Math.max(this.target, this.volume * 0.6F);
        }
    }
}
