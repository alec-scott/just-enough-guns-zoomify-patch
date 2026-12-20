package ttv.migami.jeg.vehicle.client.audio;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.client.GunCameraSwayHandler;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleSoundHelper;

/**
 * A jet's sounds on each client, built like the helicopters': the engines' start-up plays as they light, and the engine
 * loop (the A-10's own TF34s) fades in under it and from then on follows the engine spool, its pitch and volume rising
 * as the throttle goes up and falling as it comes back, with Doppler for anyone it passes. In the cockpit the rush of air
 * grows with airspeed; the tyres rumble while it rolls on the ground; anyone it races past low hears a real A-10 flyby;
 * and its pilot hears the stall warble and feels the GAU-8 shake the airframe.
 * <p>
 * From outside, the engines and the gun carry a long way and fade with distance as AircraftSoundRange has it, giving way
 * to muffled distant versions further off; past entity range FarAircraftAudio carries on with those.
 */
public final class JetAudio {
    private static final double AUDIBLE_RANGE_SQR = AircraftSoundRange.MAX_RANGE * AircraftSoundRange.MAX_RANGE;
    /** How loud the GAU-8 is heard from outside, before distance (AircraftSoundRange#volume): it carries further than the engines. */
    static final float GUN_LOUDNESS = 4.0F;
    private static final double FLYBY_RANGE = 64.0D;
    /** The share of its top speed a jet needs to be doing for a flyby. */
    private static final double FLYBY_MIN_SPEED_SHARE = 0.45D;
    private static final int FLYBY_COOLDOWN_TICKS = 80;
    /** The AC-130's flyby plays again only after it has been this many flyby ranges away. */
    private static final double FLYBY_REARM = 1.5D;
    private static final java.util.Set<Integer> FLYBY_ARMED = new java.util.HashSet<>();
    /** Jets whose engines a listener has heard start (cleared once they have stopped again). */
    private static final java.util.Set<Integer> STARTED = new java.util.HashSet<>();

    private static final Map<Integer, Layer> ENGINES = new HashMap<>();
    /**
     * A propeller aircraft's low-power engine (its own "engine_idle"): the real idle of a light aircraft's engine, heard
     * taxiing and on the landing approach, crossfading into the full-power loop as the throttle comes up, so take-off,
     * cruise and landing sound different (the bush plane, the user's review, 2026-11-18).
     */
    private static final Map<Integer, Layer> IDLES = new HashMap<>();
    private static final Map<Integer, Layer> COCKPITS = new HashMap<>();
    /** A propeller aircraft's rush of air, as a share of the A-10's. */
    static final float PROP_AIRFLOW_SHARE = 0.15F;
    private static final Map<Integer, Layer> ROLLS = new HashMap<>();
    /** Outside the jet: its gun as heard from here, a moment after it fired. */
    private static final Map<Integer, Layer> GUNS = new HashMap<>();
    /** Outside the jet: the muffled distant versions of its engines and gun, taking over from the full ones with distance. */
    private static final Map<Integer, Layer> DISTANT_ENGINES = new HashMap<>();
    private static final Map<Integer, Layer> DISTANT_GUNS = new HashMap<>();
    /** Speed of sound, blocks per tick (343 m/s). */
    private static final double SOUND_SPEED = 343.0D / 20.0D;
    private static final int HISTORY_TICKS = 64;
    /** What each jet was doing each of the last few seconds, newest first: sound from it reaches a listener that late. */
    private static final Map<Integer, History> HISTORY = new HashMap<>();
    private static Layer pullUpWarning;

    /** Where a jet was, how fast it went, and whether its gun was firing, one tick. */
    private record Snapshot(Vec3 position, Vec3 velocity, boolean firing) {}

    private static final class History {
        private final VehicleEntity jet;
        private final Snapshot[] samples = new Snapshot[HISTORY_TICKS];
        private int newest;
        private int size;

        History(VehicleEntity jet) {
            this.jet = jet;
        }

        void add(Vec3 position, Vec3 velocity, boolean firing) {
            newest = (newest + 1) % HISTORY_TICKS;
            samples[newest] = new Snapshot(position, velocity, firing);
            if (size < HISTORY_TICKS) size++;
        }

        Snapshot at(int age) {
            return samples[(newest + HISTORY_TICKS - age) % HISTORY_TICKS];
        }

        // A correction can make the distances non-monotonic. Keep the newest arrival.
        int delay(Vec3 listener) {
            for (int age = 0; age < size - 1; age++) {
                if (age * SOUND_SPEED >= at(age).position().distanceTo(listener)) return age;
            }
            return size - 1;
        }
    }

    private static History historyOf(VehicleEntity jet) {
        History history = HISTORY.get(jet.getId());
        return history != null && history.jet == jet ? history : null;
    }

    private static Snapshot heard(VehicleEntity jet, Vec3 listener) {
        History history = historyOf(jet);
        return history == null ? new Snapshot(jet.position(), jet.getDeltaMovement(), jet.isJetGunFiring())
                : history.at(history.delay(listener));
    }

    /** For game tests: what a listener at the camera hears of this jet now. */
    public static String describe(VehicleEntity jet) {
        Entity listener = Minecraft.getInstance().getCameraEntity();
        History history = historyOf(jet);
        int delay = listener == null ? -1 : history == null ? 0 : history.delay(listener.position());
        Layer engine = ENGINES.get(jet.getId());
        Layer gun = GUNS.get(jet.getId());
        Layer distantEngine = DISTANT_ENGINES.get(jet.getId());
        Layer distantGun = DISTANT_GUNS.get(jet.getId());
        return String.format(java.util.Locale.ROOT, "delay=%d engine=%s pitch=%.3f gun=%s gunPitch=%.3f engineVol=%.3f distantEngineVol=%.3f gunVol=%.3f distantGunVol=%.3f",
                delay, engine != null && !engine.isStopped(), engine == null ? 0.0F : engine.getPitch(),
                gun != null && !gun.isStopped(), gun == null ? 0.0F : gun.getPitch(), playingVolume(engine), playingVolume(distantEngine),
                playingVolume(gun), playingVolume(distantGun));
    }

    private static float playingVolume(Layer layer) {
        return layer == null || layer.isStopped() ? 0.0F : layer.getVolume();
    }
    private static final Map<Integer, Float> LAST_SPOOL = new HashMap<>();
    private static final Map<Integer, Double> LAST_DISTANCE = new HashMap<>();
    private static final Map<Integer, Integer> FLYBY_COOLDOWN = new HashMap<>();
    /** For the jet the player flies: its gear position, ticks off the ground and vertical speed, last tick. */
    private static final Map<Integer, Float> LAST_GEAR = new HashMap<>();
    private static final Map<Integer, Integer> AIRBORNE = new HashMap<>();
    private static final Map<Integer, Double> LAST_VERTICAL = new HashMap<>();
    private static Layer stallWarning;

    private JetAudio() {}

    public static void tick(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) {
            clear(minecraft);
            return;
        }
        HISTORY.entrySet().removeIf(entry -> {
            VehicleEntity jet = entry.getValue().jet;
            if (inRange(minecraft, jet) && jet.isJet()) return false;
            Integer id = entry.getKey();
            STARTED.remove(id);
            LAST_SPOOL.remove(id);
            LAST_DISTANCE.remove(id);
            LAST_GEAR.remove(id);
            AIRBORNE.remove(id);
            LAST_VERTICAL.remove(id);
            FLYBY_COOLDOWN.remove(id);
            FLYBY_ARMED.remove(id);
            return true;
        });
        Ac130Audio.prune(minecraft);
        prune(minecraft, ENGINES);
        prune(minecraft, IDLES);
        prune(minecraft, COCKPITS);
        prune(minecraft, ROLLS);
        prune(minecraft, GUNS);
        prune(minecraft, DISTANT_ENGINES);
        prune(minecraft, DISTANT_GUNS);
        FLYBY_COOLDOWN.replaceAll((id, ticks) -> ticks - 1);
        FLYBY_COOLDOWN.values().removeIf(ticks -> ticks <= 0);
        for (Entity entity : minecraft.level.entitiesForRendering()) {
            if (!(entity instanceof VehicleEntity jet) || !jet.isJet() || !inRange(minecraft, jet)) {
                continue;
            }
            History history = HISTORY.get(jet.getId());
            if (history == null) {
                history = new History(jet);
                HISTORY.put(jet.getId(), history);
            }
            Vec3 velocity = jet.getDeltaMovement();
            if (Ac130Audio.matches(jet) && jet.getControllingPassenger() != minecraft.player && history.size >= 2) {
                // Remote aircraft can move by interpolation alone, with zero packet velocity on rollout.
                Vec3 measured = jet.position().subtract(history.at(1).position()).scale(.5D);
                if (measured.length() <= jet.vehicleData().defaults().engine().jetMaxDiveSpeed()) velocity = measured;
            }
            history.add(jet.position(), velocity, jet.isJetGunFiring());
            if (!aboard(jet)) {
                tickHeardGun(minecraft, jet);
            }
            float spool = jet.jetSpool();
            float lastSpool = LAST_SPOOL.getOrDefault(jet.getId(), spool);
            LAST_SPOOL.put(jet.getId(), spool);
            if (Ac130Audio.matches(jet)) {
                tickAc130Engine(minecraft, jet, lastSpool, spool);
            } else if (spool <= 5.0E-4F) {
                if (STARTED.remove(jet.getId())) {
                    String clip = aboard(jet) ? "engine_shutdown_cockpit" : "engine_shutdown";
                    playAt(minecraft, jet, VehicleSoundHelper.jetOwnSound(jet, clip), aboard(jet) ? 0.85F : 2.5F, 1.0F);
                }
            } else if (spool > lastSpool && lastSpool < 0.04F && STARTED.add(jet.getId())) {
                // Lighting up from cold: once, as the spool starts to climb.
                playAt(minecraft, jet, aboard(jet) ? VehicleSoundHelper.jetCockpitSound(jet, "engine_start") : VehicleSoundHelper.jetSound(jet, "engine_start"),
                        aboard(jet) ? 0.85F : 2.5F, 1.0F);
            }
            // Aboard, every layer is the cockpit version: the same sound muffled through the airframe.
            ensure(minecraft, ENGINES, jet, aboard(jet) ? VehicleSoundHelper.jetCockpitSound(jet, "engine") : VehicleSoundHelper.engineSound(jet),
                    JetAudio::engineRunning, Kind.ENGINE);
            if (hasIdle(jet)) {
                ensure(minecraft, IDLES, jet, aboard(jet) ? VehicleSoundHelper.jetOwnSound(jet, "engine_idle_cockpit")
                        : VehicleSoundHelper.jetOwnSound(jet, "engine_idle"), JetAudio::engineRunning, Kind.IDLE_ENGINE);
            }
            if (!aboard(jet)) {
                ensure(minecraft, DISTANT_ENGINES, jet, AircraftSoundRange.distantSound(jet.vehicleDataId().getPath(), "engine"),
                        JetAudio::engineRunning, Kind.DISTANT_ENGINE);
            }
            if (aboard(jet)) {
                ensure(minecraft, COCKPITS, jet, VehicleSoundHelper.jetSound(jet, "cockpit_flight"), JetAudio::flying, Kind.COCKPIT);
            }
            ensure(minecraft, ROLLS, jet, aboard(jet) ? VehicleSoundHelper.jetCockpitSound(jet, "runway_roll") : VehicleSoundHelper.jetSound(jet, "runway_roll"),
                    JetAudio::rolling, Kind.ROLL);
            tickFlyby(minecraft, jet);
            if (Ac130Audio.matches(jet)) {
                Ac130Audio.tick(minecraft, jet);
            } else if (jet.getControllingPassenger() == minecraft.player) {
                tickPilotEvents(minecraft, jet);
            }
        }
        VehicleEntity riding = minecraft.player.getVehicle() instanceof VehicleEntity jet && jet.isJet()
                && jet.getControllingPassenger() == minecraft.player ? jet : null;
        if (riding != null && riding.isJetGunFiring()) {
            // The GAU-8 shakes the whole airframe.
            GunCameraSwayHandler.addShake(0.13F);
        }
        if (riding != null && (riding.isRemoved() || minecraft.level.getEntity(riding.getId()) != riding)) riding = null;
        if (pullUpWarning != null && pullUpWarning.jet != riding) {
            minecraft.getSoundManager().stop(pullUpWarning);
            pullUpWarning = null;
        }
        if (stallWarning != null && stallWarning.jet != riding) {
            minecraft.getSoundManager().stop(stallWarning);
            stallWarning = null;
        }
        boolean pullUp = riding != null && riding.jetPullUpWarning();
        if (pullUp && (pullUpWarning == null || pullUpWarning.isStopped())) {
            // A spoken warning is the A-10's own: a bush plane has none.
            SoundEvent sound = VehicleSoundHelper.jetOwnSound(riding, "pull_up");
            if (sound != null) {
                pullUpWarning = new Layer(riding, sound, Kind.STALL, VehicleEntity::jetPullUpWarning);
                minecraft.getSoundManager().play(pullUpWarning);
            }
        } else if (!pullUp && pullUpWarning != null) {
            minecraft.getSoundManager().stop(pullUpWarning);
            pullUpWarning = null;
        }
        boolean warn = riding != null && riding.jetStallWarning() && (!pullUp || Ac130Audio.matches(riding));
        if (warn && (stallWarning == null || stallWarning.isStopped())) {
            SoundEvent sound = VehicleSoundHelper.jetSound(riding, "stall_warning");
            if (sound != null) {
                stallWarning = new Layer(riding, sound, Kind.STALL, VehicleEntity::jetStallWarning);
                minecraft.getSoundManager().play(stallWarning);
            }
        } else if (!warn && stallWarning != null) {
            minecraft.getSoundManager().stop(stallWarning);
            stallWarning = null;
        }
    }

    /**
     * The gun from outside: the BRRRT starts and stops as the gun did when that sound left it, so a distant listener sees
     * the rounds land and hears the gun after, and the roar rolls away from where the burst ended.
     */
    private static void tickHeardGun(Minecraft minecraft, VehicleEntity jet) {
        Entity listener = minecraft.getCameraEntity();
        if (listener == null) {
            return;
        }
        Snapshot heard = heard(jet, listener.position());
        Layer playing = GUNS.get(jet.getId());
        boolean sounding = playing != null && !playing.isStopped();
        if (heard.firing() && !sounding) {
            SoundEvent sound = VehicleSoundHelper.jetSound(jet, "fire");
            if (sound != null) {
                Layer gun = new Layer(jet, sound, Kind.GUN, ignored -> true);
                GUNS.put(jet.getId(), gun);
                minecraft.getSoundManager().play(gun);
            }
            SoundEvent distant = AircraftSoundRange.distantSound(jet.vehicleDataId().getPath(), "fire");
            if (distant != null) {
                Layer gun = new Layer(jet, distant, Kind.DISTANT_GUN, ignored -> true);
                Layer previous = DISTANT_GUNS.put(jet.getId(), gun);
                if (previous != null) {
                    minecraft.getSoundManager().stop(previous);
                }
                minecraft.getSoundManager().play(gun);
            }
        } else if (!heard.firing() && sounding) {
            minecraft.getSoundManager().stop(playing);
            GUNS.remove(jet.getId());
            Layer distant = DISTANT_GUNS.remove(jet.getId());
            if (distant != null) {
                minecraft.getSoundManager().stop(distant);
            }
            SoundEvent tail = VehicleSoundHelper.jetSound(jet, "gun_stop");
            Vec3 at = heard.position();
            double distance = at.distanceTo(listener.position());
            float volume = AircraftSoundRange.volume(distance, GUN_LOUDNESS) * AircraftSoundRange.nearShare(distance);
            if (tail != null && volume > 0.005F) {
                minecraft.getSoundManager().play(new SimpleSoundInstance(tail.location(), SoundSource.PLAYERS, volume, 1.0F, RandomSource.create(),
                        false, 0, SoundInstance.Attenuation.NONE, at.x, at.y, at.z, false));
            }
        }
    }

    /** Someone on the ground (or in another aircraft) the jet races past low hears a real A-10 go by. */
    private static void tickFlyby(Minecraft minecraft, VehicleEntity jet) {
        Entity listener = minecraft.getCameraEntity();
        if (listener == null || listener.getRootVehicle() == jet) {
            return;
        }
        double distance = listener.distanceTo(jet);
        Double last = LAST_DISTANCE.put(jet.getId(), distance);
        if (Ac130Audio.matches(jet) && distance > FLYBY_RANGE * FLYBY_REARM) FLYBY_ARMED.add(jet.getId());
        if (Ac130Audio.matches(jet)) {
            // A position correction can look like a fast pass for a couple of ticks.
            var history = HISTORY.get(jet.getId());
            if (history.size < 5) return;
            for (int age = 0; age < 5; age++) {
                if (history.at(age).velocity().length() < FLYBY_MIN_SPEED_SHARE * jet.jetTopSpeed()) return;
            }
        }
        double speed = velocity(jet).length();
        // Play it just before the closest approach, so the loudest part lands as it passes.
        Vec3 toListener = listener.position().subtract(jet.position());
        double closingTicks = speed > 0.1D ? toListener.dot(velocity(jet)) / (speed * speed) : -1.0D;
        double share = speed / jet.jetTopSpeed();
        if (last == null || distance > FLYBY_RANGE || share < FLYBY_MIN_SPEED_SHARE || FLYBY_COOLDOWN.containsKey(jet.getId())
                || closingTicks < 0.0D || closingTicks > 20.0D) {
            return;
        }
        if (Ac130Audio.matches(jet)) {
            // An orbit around the listener never closes and never leaves: it must not replay the pass on every turn.
            // The flyby is armed by leaving the area and fires only when the aircraft is really closing.
            boolean closing = last - distance >= .25D * speed;
            if (!closing || !FLYBY_ARMED.remove(jet.getId())) return;
        }
        float volume = (float) Mth.clamp(3.0D * (1.0D - distance / (FLYBY_RANGE * 1.5D)) * (share / 0.9D), 0.6D, 4.0D);
        playAt(minecraft, jet, VehicleSoundHelper.jetSound(jet, "flyby"), volume, 0.95F + jet.getRandom().nextFloat() * 0.1F);
        FLYBY_COOLDOWN.put(jet.getId(), FLYBY_COOLDOWN_TICKS);
    }

    private static void tickAc130Engine(Minecraft mc, VehicleEntity jet, float previous, float spool) {
        // Remote spool updates have a .004 deadband below the .08 idle target.
        var pilot = jet.getControllingPassenger();
        float idle = pilot != null && pilot != mc.player ? .076F : .08F;
        if (spool >= idle) STARTED.add(jet.getId());
        boolean coldStart = previous <= .0005F && spool > .0005F;
        boolean shutdown = spool <= .0005F && STARTED.remove(jet.getId());
        if (!coldStart && !shutdown && spool >= previous) return;
        boolean pairedStart = coldStart && jet.onGround() && Ac130Audio.hasGroundPair(mc);
        Ac130Audio.transition(mc, jet, coldStart && !pairedStart ? "engine_start" : shutdown ? "engine_shutdown" : null);
    }

    static SoundInstance playAt(Minecraft minecraft, VehicleEntity jet, SoundEvent sound, float volume, float pitch) {
        if (sound == null) {
            return null;
        }
        SoundInstance instance = aboard(jet)
                ? SimpleSoundInstance.forUI(sound, pitch, volume)
                : new SimpleSoundInstance(sound, SoundSource.AMBIENT, volume, pitch, RandomSource.create(), jet.getX(), jet.getY() + 2.5D, jet.getZ());
        minecraft.getSoundManager().play(instance);
        return instance;
    }

    public static void clear(Minecraft minecraft) {
        for (Map<Integer, Layer> layers : java.util.List.of(ENGINES, IDLES, COCKPITS, ROLLS, GUNS, DISTANT_ENGINES, DISTANT_GUNS)) {
            layers.values().forEach(layer -> minecraft.getSoundManager().stop(layer));
            layers.clear();
        }
        Ac130Audio.clear(minecraft);
        LAST_SPOOL.clear();
        HISTORY.clear();
        if (pullUpWarning != null) {
            minecraft.getSoundManager().stop(pullUpWarning);
            pullUpWarning = null;
        }
        STARTED.clear();
        LAST_DISTANCE.clear();
        LAST_GEAR.clear();
        AIRBORNE.clear();
        LAST_VERTICAL.clear();
        FLYBY_COOLDOWN.clear();
        FLYBY_ARMED.clear();
        if (stallWarning != null) {
            minecraft.getSoundManager().stop(stallWarning);
            stallWarning = null;
        }
    }

    private static boolean engineRunning(VehicleEntity jet) {
        return jet.jetSpool() > 0.003F;
    }

    private static boolean flying(VehicleEntity jet) {
        return jet.getDeltaMovement().length() > 0.3D;
    }

    static Vec3 velocity(VehicleEntity jet) {
        if (!Ac130Audio.matches(jet)) return jet.getDeltaMovement();
        History history = historyOf(jet);
        return history == null ? jet.getDeltaMovement() : history.at(0).velocity();
    }

    private static boolean rolling(VehicleEntity jet) {
        return jet.onGround() && velocity(jet).horizontalDistance() > 0.04D;
    }

    static boolean inRange(Minecraft minecraft, VehicleEntity jet) {
        return jet.level() == minecraft.level && !jet.isRemoved() && jet.isAlive() && !jet.isWrecked()
                && minecraft.level.getEntity(jet.getId()) == jet && minecraft.player.distanceToSqr(jet) <= AUDIBLE_RANGE_SQR;
    }

    private static boolean aboard(VehicleEntity jet) {
        return inCockpit(jet);
    }

    /**
     * Whether the player hears this jet from inside its cockpit: riding it and looking out of it (first person, the
     * targeting pod included). From a third-person camera it sounds as it does outside.
     */
    public static boolean inCockpit(VehicleEntity jet) {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player != null && minecraft.player.getRootVehicle() == jet && minecraft.options.getCameraType().isFirstPerson();
    }

    /**
     * The gear and touchdown of the jet the player flies, which the server leaves to the pilot's client: the cockpit
     * versions from the cockpit, the outside ones from a chase camera.
     */
    private static void tickPilotEvents(Minecraft minecraft, VehicleEntity jet) {
        float gear = jet.jetGear();
        Float lastGear = LAST_GEAR.put(jet.getId(), gear);
        if (lastGear != null) {
            if (lastGear >= 0.999F && gear < lastGear) {
                playPilot(minecraft, jet, "gear", 1.6F, 1.0F);
            } else if (lastGear <= 0.001F && gear > lastGear) {
                playPilot(minecraft, jet, "gear", 1.6F, 0.9F);
            }
        }
        boolean grounded = jet.onGround();
        int airborne = AIRBORNE.getOrDefault(jet.getId(), 0);
        double sink = Math.max(0.0D, -LAST_VERTICAL.getOrDefault(jet.getId(), 0.0D));
        double scale = jet.jetTopSpeed() / 3.4D;
        if (grounded && airborne >= 3 && jet.getDeltaMovement().horizontalDistance() > 0.5D * scale) {
            float volume = (float) Mth.clamp(0.8D + jet.getDeltaMovement().horizontalDistance() / scale * 0.6D + sink / Math.max(0.4D, scale) * 2.0D, 0.8D, 3.0D);
            playPilot(minecraft, jet, "touchdown", volume, 0.9F + jet.getRandom().nextFloat() * 0.2F);
        }
        AIRBORNE.put(jet.getId(), grounded ? 0 : airborne + 1);
        LAST_VERTICAL.put(jet.getId(), jet.getDeltaMovement().y);
    }

    private static void playPilot(Minecraft minecraft, VehicleEntity jet, String name, float volume, float pitch) {
        SoundEvent sound = inCockpit(jet) ? VehicleSoundHelper.jetCockpitSound(jet, name) : VehicleSoundHelper.jetSound(jet, name);
        playAt(minecraft, jet, sound, inCockpit(jet) ? Math.min(1.0F, volume) : volume, pitch);
    }

    private static void prune(Minecraft minecraft, Map<Integer, Layer> layers) {
        layers.entrySet().removeIf(entry -> {
            Layer layer = entry.getValue();
            if (layer.isStopped() || !inRange(minecraft, layer.jet)
                    || layer.relativeMode() != aboard(layer.jet)) {
                minecraft.getSoundManager().stop(layer);
                return true;
            }
            return false;
        });
    }

    /** Whether this aircraft has a low-power engine recording of its own (a propeller aircraft's idle). */
    private static boolean hasIdle(VehicleEntity jet) {
        return VehicleSoundHelper.jetOwnSound(jet, "engine_idle") != null;
    }

    /** How far the engine is from idle (0) to full power (1). */
    private static float power(VehicleEntity jet) {
        return Mth.clamp(jet.jetSpool(), 0.0F, 1.0F);
    }

    private static void ensure(Minecraft minecraft, Map<Integer, Layer> layers, VehicleEntity jet, SoundEvent sound,
                               Predicate<VehicleEntity> active, Kind kind) {
        if (mutedGroundLayer(minecraft, jet, kind)) return;
        if (sound == null || layers.containsKey(jet.getId()) || !active.test(jet)) {
            return;
        }
        Layer layer = new Layer(jet, sound, kind, active);
        layers.put(jet.getId(), layer);
        minecraft.getSoundManager().play(layer);
    }

    private static boolean mutedGroundLayer(Minecraft mc, VehicleEntity jet, Kind kind) {
        return (kind == Kind.ENGINE || kind == Kind.IDLE_ENGINE || kind == Kind.COCKPIT
                || kind == Kind.DISTANT_ENGINE || kind == Kind.ROLL)
                && jet.onGround() && Ac130Audio.matches(jet) && Ac130Audio.hasGroundPair(mc)
                && (kind == Kind.ROLL ? Ac130Audio.rollout(jet) <= 0F || !rolling(jet)
                        : Ac130Audio.flight(jet) == 0F);
    }

    enum Kind {
        AIRFRAME,
        ENGINE, IDLE_ENGINE, COCKPIT, ROLL, STALL, GUN, DISTANT_ENGINE, DISTANT_GUN;

        boolean gun() {
            return this == GUN || this == DISTANT_GUN;
        }
    }

    static final class Layer extends AbstractTickableSoundInstance {
        private final VehicleEntity jet;
        private final Kind kind;
        private final Predicate<VehicleEntity> active;
        private float gain = 0.001F;
        float airframeGain;
        float airframePitch = 1F;
        boolean departureBed;
        boolean groundRun;
        boolean tread;
        /** Which AC-130 engine this layer sounds from, or -1 for the airframe as a whole. */
        int engine = -1;

        Layer(VehicleEntity jet, SoundEvent sound, Kind kind, Predicate<VehicleEntity> active) {
            super(sound, kind == Kind.STALL || kind.gun() ? SoundSource.PLAYERS : SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
            this.jet = jet;
            this.kind = kind;
            this.active = active;
            this.looping = true;
            this.delay = 0;
            this.relative = kind == Kind.STALL || kind == Kind.COCKPIT || (kind == Kind.ENGINE || kind == Kind.IDLE_ENGINE || kind == Kind.AIRFRAME || kind == Kind.ROLL) && aboard(jet);
            // The engines and gun outside set their own fade with distance (AircraftSoundRange); the tyres fade as usual.
            this.attenuation = this.relative || kind != Kind.ROLL ? Attenuation.NONE : Attenuation.LINEAR;
            // SoundEngine discards a sound that opens silent; start barely audible and fade in.
            this.volume = 0.001F;
            this.update();
        }

        boolean relativeMode() {
            return this.kind != Kind.STALL && this.relative;
        }

        @Override
        public void tick() {
            if (this.jet.isRemoved() || mutedGroundLayer(Minecraft.getInstance(), jet, kind)) {
                this.stop();
                return;
            }
            boolean on = this.active.test(this.jet);
            this.update();
            if (!on && this.gain <= 0.01F) {
                this.stop();
            }
        }

        /** Where one of the four engines is in the world now. */
        static Vec3 engineWorld(VehicleEntity jet, int engine) {
            var point = jet.localToWorld(1F).transformPosition(new org.joml.Vector3d(
                    ttv.migami.jeg.vehicle.client.render.Ac130Props.lateral(engine), 4.7D,
                    ttv.migami.jeg.vehicle.client.render.Ac130Props.ahead(engine)));
            return new Vec3(point.x, point.y, point.z);
        }

        /**
         * Where an engine sits around the listener's head: {right, backward}, scaled to a small cabin.
         * Only the direction matters, so the cabin is wide without the sound leaving the head.
         */
        static double[] cabinPan(VehicleEntity jet, Entity listener, int engine) {
            Vec3 world = engineWorld(jet, engine).subtract(jet.position());
            double yaw = Math.toRadians(listener.getViewYRot(1F));
            double right = world.x * -Math.cos(yaw) + world.z * -Math.sin(yaw);
            double forward = world.x * -Math.sin(yaw) + world.z * Math.cos(yaw);
            double length = Math.max(1.0D, Math.hypot(right, forward));
            // A fixed share of the way to the side so the sound stays open however the pilot looks.
            return new double[]{right / length * .5D, -forward / length * .5D};
        }

        private void update() {
            // Outside the jet each sound comes from where the jet was when it set off, with that moment's Doppler.
            Entity listener = Minecraft.getInstance().getCameraEntity();
            Snapshot heard = !this.relative && listener != null ? heard(this.jet, listener.position()) : null;
            Vec3 source = heard == null ? this.jet.position() : heard.position();
            Vec3 sourceVelocity = heard == null ? this.jet.getDeltaMovement() : heard.velocity();
            this.x = this.relative ? 0.0D : source.x;
            this.y = this.relative ? 0.0D : source.y + 2.5D;
            this.z = this.relative ? 0.0D : source.z;
            if (this.engine >= 0 && listener != null) {
                if (this.relative) {
                    double[] pan = cabinPan(this.jet, listener, this.engine);
                    this.x = pan[0];
                    this.y = 0.0D;
                    this.z = pan[1];
                } else {
                    // Near the wing the engines are heard where they are; from far off they merge into one source.
                    Vec3 at = engineWorld(this.jet, this.engine);
                    double spread = 1.0D - Mth.clamp((listener.position().distanceTo(this.jet.position()) - 40.0D) / 120.0D, 0.0D, 1.0D);
                    this.x += (at.x - this.jet.getX()) * spread;
                    this.y += (at.y - this.jet.getY() - 2.5D) * spread;
                    this.z += (at.z - this.jet.getZ()) * spread;
                }
            }
            float doppler = 1.0F;
            if (heard != null && listener.getRootVehicle() != this.jet) {
                doppler = VehicleDoppler.multiplier(source, sourceVelocity, listener.position(), listener.getRootVehicle().getDeltaMovement());
            }
            double speed = this.jet.getDeltaMovement().length();
            double distance = listener == null ? 0.0D : listener.position().distanceTo(new Vec3(this.x, this.y, this.z));
            float loudness = VehicleSoundHelper.aircraftEngineLoudness(this.jet);
            float target;
            float pitch;
            switch (this.kind) {
                case AIRFRAME -> {
                    if (groundRun) loudness = Ac130GroundMix.exteriorLoudness(loudness);
                    target = this.airframeGain * (this.relative ? 1F
                            : AircraftSoundRange.volume(distance, loudness) * (groundRun ? 1F : AircraftSoundRange.nearShare(distance)));
                    if (groundRun && !this.relative) target = Ac130Audio.exteriorGroundGain(this.jet, target);
                    pitch = this.airframePitch;
                }
                case ENGINE -> {
                    // The recording is the TF34s at full power: idle plays it at 0.62 and full power at 1.0. While the
                    // engines wind up to idle the loop fades in under the start-up sound.
                    target = this.relative ? loudness * 0.42F
                            : AircraftSoundRange.volume(distance, loudness) * AircraftSoundRange.nearShare(distance);
                    pitch = VehicleSoundHelper.aircraftEnginePitch(this.jet);
                    if (hasIdle(this.jet)) {
                        float mix = Mth.sin(power(this.jet) * Mth.HALF_PI);
                        if (Ac130Audio.matches(this.jet)) {
                            mix *= .09F;
                        }
                        target *= mix;
                    }
                }
                case IDLE_ENGINE -> {
                    target = (this.relative ? loudness * 0.42F
                            : AircraftSoundRange.volume(distance, loudness) * AircraftSoundRange.nearShare(distance))
                            * Mth.cos(power(this.jet) * Mth.HALF_PI);
                    if (Ac130Audio.matches(this.jet)) {
                        target *= this.jet.onGround() && !Ac130Audio.hasGroundPair(Minecraft.getInstance()) ? .24F : .04F;
                        pitch = .97F + .05F * power(this.jet);
                    } else {
                        pitch = .92F + .3F * power(this.jet);
                    }
                }
                case DISTANT_ENGINE -> {
                    target = AircraftSoundRange.volume(distance, loudness) * AircraftSoundRange.distantShare(distance);
                    pitch = VehicleSoundHelper.aircraftEnginePitch(this.jet);
                }
                case COCKPIT -> {
                    float airspeed = (float) Mth.clamp(speed / this.jet.jetTopSpeed(), 0.0D, 1.3D);
                    // The air roars louder over the canopy in a hard bank.
                    float bank = Mth.clamp((Math.abs(Mth.wrapDegrees(this.jet.roll())) - 30.0F) / 50.0F, 0.0F, 1.0F);
                    target = 0.15F + 0.75F * airspeed * airspeed + 0.35F * bank * airspeed;
                    pitch = 0.85F + 0.25F * airspeed;
                    if (hasIdle(this.jet)) {
                        // A propeller aircraft borrows the A-10's canopy roar: at a fraction of it, and deeper, as a slow
                        // plane's air is under its engine (the bush plane; the user's review, 2026-11-19: "reduce the
                        // wind sound on the small plane dramatically").
                        target *= Ac130Audio.matches(this.jet) ? Ac130Audio.airflow(this.jet) : PROP_AIRFLOW_SHARE;
                        pitch *= 0.85F;
                    }
                }
                case ROLL -> {
                    float rolling = (float) Mth.clamp(velocity(this.jet).horizontalDistance() / (0.6D * this.jet.jetTopSpeed()), 0.0D, 1.0D);
                    target = this.jet.onGround() ? (0.3F + 1.6F * rolling) * (this.relative ? 0.75F : 1.0F) : 0.0F;
                    pitch = 0.7F + 0.6F * rolling;
                    if (Ac130Audio.matches(this.jet)) {
                        float rollout = Ac130Audio.rollout(this.jet);
                        target = this.jet.onGround() ? (.08F + .12F * rolling + .32F * rollout) : 0F;
                        if (this.jet.onGround() && Ac130Audio.hasGroundPair(Minecraft.getInstance())) {
                            target = Ac130GroundMix.landingRoll(rolling, rollout);
                        }
                        pitch = .68F + .52F * rolling + .08F * rollout;
                    }
                }
                case GUN -> {
                    target = AircraftSoundRange.volume(distance, GUN_LOUDNESS) * AircraftSoundRange.nearShare(distance);
                    pitch = 1.0F;
                }
                case DISTANT_GUN -> {
                    target = AircraftSoundRange.volume(distance, GUN_LOUDNESS) * AircraftSoundRange.distantShare(distance);
                    pitch = 1.0F;
                }
                default -> {
                    target = 0.7F;
                    pitch = 1.0F;
                }
            }
            if (!this.active.test(this.jet)) {
                target = 0.0F;
            }
            this.gain = this.kind.gun() || groundRun ? target : Mth.lerp(this.kind == Kind.ROLL || this.kind == Kind.AIRFRAME ? 0.3F : 0.12F, this.gain, target);
            float output = this.gain;
            if ((departureBed || kind == Kind.ENGINE || kind == Kind.IDLE_ENGINE || kind == Kind.COCKPIT
                    || kind == Kind.ROLL || kind == Kind.DISTANT_ENGINE) && Ac130Audio.matches(jet)) {
                if (kind != Kind.DISTANT_ENGINE) output *= Ac130Audio.background(jet);
                if (kind != Kind.ROLL && !tread) output *= Ac130Audio.flight(jet);
            }
            this.volume = Math.max(0.001F, output);
            this.pitch = Mth.clamp(pitch * (this.kind == Kind.STALL || this.kind == Kind.COCKPIT ? 1.0F : doppler), 0.5F, 2.0F);
        }
    }
}
