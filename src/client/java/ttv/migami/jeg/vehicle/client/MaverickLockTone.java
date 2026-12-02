package ttv.migami.jeg.vehicle.client;

import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.registries.DeferredHolder;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModSounds;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The Mavericks' lock tone (order 2026-12-01-maverick-lock-tone), heard only by the pilot: while the hold-fire lock builds
 * (VehicleEntity#holdLockProgress) a short seeker beep sounds, and the beeps come faster as the lock closes; once it
 * holds, a steady higher tone loops until the missile leaves, the lock drops or fire is let go. A UI sound on the pilot's
 * own client, paced by game ticks from the client tick (not from the HUD draw, so it sounds with the HUD hidden too).
 * These are not the radar-warning sounds a locked target hears (VehicleSoundHelper#lockedWarning).
 */
public final class MaverickLockTone {
    /** Game ticks between beeps when the lock starts and when it is nearly there (2 ticks is 10 a second, the fastest a tick clock gives). */
    static final int SLOWEST_INTERVAL = 7;
    static final int FASTEST_INTERVAL = 2;
    /** The fraction of the lock at which the beeps reach their fastest, so the last fifth of it is a run of quick beeps. */
    static final float FASTEST_AT = 0.8F;
    private static final Identifier BEEP = Reference.id("vehicle.a10.maverick_seek_beep");
    private static final Identifier LOCKED = Reference.id("vehicle.a10.maverick_lock_tone");
    private static final float BEEP_VOLUME = 0.7F;
    private static final float LOCKED_VOLUME = 0.55F;
    /**
     * The steady tone sounds at least this long (0.3 s) once the lock completes: the missile leaves on the same tick, so a
     * tone that stopped with the lock would last one tick and not be heard.
     */
    static final int LOCKED_MIN_TICKS = 6;
    private static final int LOG_SIZE = 256;

    private static long lastBeepTick = Long.MIN_VALUE;
    private static LockedTone locked;
    /** The game tick before which the steady tone is not stopped by the lock clearing (LOCKED_MIN_TICKS after it began). */
    private static long lockedUntilTick;
    /** What has sounded, for the game test: the client game tick of each beep and how many times the steady tone started. */
    private static final long[] BEEP_LOG = new long[LOG_SIZE];
    private static int beeps;
    private static int lockedStarts;

    private MaverickLockTone() {}

    /** Ticks to wait after a beep, for a lock {@code progress} of the way (0..1) built: eased, so the speed-up is felt late. */
    public static int beepInterval(float progress) {
        float x = Mth.clamp(progress / FASTEST_AT, 0.0F, 1.0F);
        return Math.max(FASTEST_INTERVAL, Math.round(Mth.lerp(x * x, (float) SLOWEST_INTERVAL, (float) FASTEST_INTERVAL)));
    }

    /** Runs every client tick. */
    public static void tick(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || !(player.getVehicle() instanceof VehicleEntity jet) || jet.getControllingPassenger() != player) {
            silence(minecraft);
            return;
        }
        int needed = jet.selectedWeaponHoldLockTicks(player);
        int progress = jet.holdLockProgress();
        if (needed <= 0 || progress <= 0) {
            silence(minecraft);
            return;
        }
        if (progress >= needed) {
            if (locked == null || locked.isStopped()) {
                SoundEvent event = event(LOCKED);
                if (event != null) {
                    locked = new LockedTone(event);
                    minecraft.getSoundManager().play(locked);
                    lockedUntilTick = minecraft.level.getGameTime() + LOCKED_MIN_TICKS;
                    lockedStarts++;
                }
            }
            return;
        }
        stopLocked(minecraft);
        long now = minecraft.level.getGameTime();
        // The first beep of a lock has no last one: `now - Long.MIN_VALUE` would overflow negative and never beep.
        if (lastBeepTick == Long.MIN_VALUE || now - lastBeepTick >= beepInterval(progress / (float) needed)) {
            lastBeepTick = now;
            SoundEvent event = event(BEEP);
            if (event != null) {
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(event, 1.0F, BEEP_VOLUME));
                if (beeps < LOG_SIZE) {
                    BEEP_LOG[beeps] = now;
                }
                beeps++;
            }
        }
    }

    /**
     * No lock: stop the steady tone (once it has had its LOCKED_MIN_TICKS after the lock completed; at once when the pilot
     * is no longer in a jet's seat or the world is gone) and let the next lock begin with a beep.
     */
    private static void silence(Minecraft minecraft) {
        boolean confirming = minecraft.level != null && minecraft.player != null && minecraft.player.getVehicle() instanceof VehicleEntity
                && minecraft.level.getGameTime() < lockedUntilTick;
        if (!confirming) {
            stopLocked(minecraft);
        }
        lastBeepTick = Long.MIN_VALUE;
    }

    private static void stopLocked(Minecraft minecraft) {
        if (locked != null) {
            minecraft.getSoundManager().stop(locked);
            locked = null;
        }
    }

    private static SoundEvent event(Identifier id) {
        DeferredHolder<SoundEvent, SoundEvent> holder = ModSounds.ALL.get(id);
        return holder == null ? null : holder.get();
    }

    // ---- For the game test.

    /** The client game tick of each beep since {@link #resetLog()} (at most the first 256). */
    public static long[] beepTicks() {
        return Arrays.copyOf(BEEP_LOG, Math.min(beeps, LOG_SIZE));
    }

    /** How many times the steady locked tone started since {@link #resetLog()}. */
    public static int lockedToneStarts() {
        return lockedStarts;
    }

    /** Whether the steady locked tone is playing now. */
    public static boolean lockedToneActive() {
        return locked != null && !locked.isStopped();
    }

    public static void resetLog() {
        beeps = 0;
        lockedStarts = 0;
    }

    /** The steady tone: a short loop played over and over, on the pilot's own ears, until this stops being the current one. */
    private static final class LockedTone extends AbstractTickableSoundInstance {
        LockedTone(SoundEvent event) {
            super(event, SoundSource.UI, SoundInstance.createUnseededRandom());
            this.looping = true;
            this.relative = true;
            this.attenuation = Attenuation.NONE;
            this.delay = 0;
            this.volume = LOCKED_VOLUME;
        }

        @Override
        public void tick() {
            if (locked != this) {
                this.stop();
            }
        }
    }
}
