package ttv.migami.jeg.vehicle.client.audio;

import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;

final class Ac130CrewChatter {
    private static Ac130Entity aircraft;
    private static SimpleSoundInstance playing;
    private static int waitTicks;
    private static int last;
    private static int previous;

    private Ac130CrewChatter() {}

    static void tick(Minecraft mc) {
        Ac130Entity current = mc.level != null && mc.player != null && mc.player.isAlive()
                && mc.player.getVehicle() instanceof Ac130Entity plane && plane.level() == mc.level
                && plane.isAlive() && plane.gunner() == mc.player ? plane : null;
        var random = ThreadLocalRandom.current();
        if (current != aircraft) {
            stop(mc);
            aircraft = current;
            waitTicks = random.nextInt(80, 161);
        }
        if (current == null || mc.isPaused()) return;
        if (current.jetPullUpWarning() || current.jetStallWarning()) {
            quiet(mc);
            return;
        }
        if (playing != null) {
            if (mc.getSoundManager().isActive(playing)) return;
            playing = null;
        }
        if (--waitTicks > 0) return;
        int clip;
        do {
            clip = random.nextInt(1, 7);
        } while (clip == last || clip == previous);
        previous = last;
        last = clip;
        playing = new SimpleSoundInstance(Reference.id("vehicle.ac130.crew.radio_" + clip),
                SoundSource.PLAYERS, .30F, 1F, SoundInstance.createUnseededRandom(), false, 0,
                SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        mc.getSoundManager().play(playing);
        waitTicks = random.nextInt(300, 621);
    }

    static void quiet(Minecraft mc) {
        stop(mc);
        waitTicks = Math.max(waitTicks, 80);
    }

    private static void stop(Minecraft mc) {
        if (playing != null) mc.getSoundManager().stop(playing);
        playing = null;
    }
}
