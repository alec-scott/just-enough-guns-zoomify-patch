package ttv.migami.jeg.vehicle.client.audio;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModSounds;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.GroundVehicleSounds;

/**
 * The armoured vehicles' engines (fleet plan Phase 0.1), heard the way the aircraft and the BD-40 are (see
 * {@link AircraftSoundRange}): the engine is one voice crossfaded between its idle and working loops as it speeds up, a
 * tracked hull adds the track clank by the tracks' speed, and an enclosed crew in first person hears the muffled cab loop
 * instead. Outside, every loop fades on the shared distance curve out to 1024 blocks, crossfades into the distant loop,
 * and is heard as the vehicle was when the sound left it (a tick per 17 blocks), with Doppler; past entity range
 * {@link FarAircraftAudio} carries on from the server's tracks. Loops are static buffers that survive view changes
 * (DynamicRelativeSound). The engine winds up over a second when a driver takes the controls and runs down when they
 * leave. Which vehicles, and how loud: {@link GroundVehicleSounds}.
 */
public final class GroundVehicleAudio {
    private static final Map<Integer, Group> GROUPS = new HashMap<>();
    private static final Map<Integer, Boolean> LAST_RUNNING = new HashMap<>();
    /**
     * The pickup's cab doors, heard as they swing ({@link VehicleEntity#doorOpen}: open over 10 ticks while someone
     * boards or leaves, held 40, shut over 15): per vehicle, the passenger count last seen and the tick the slam is due.
     */
    private static final Map<Integer, int[]> DOORS = new HashMap<>();
    private static final int DOOR_SLAM_TICKS = 62;
    private static final String[] LOOPS = {"engine_idle", "engine_load", "engine_cab", "engine_cab_idle", "engine_distant", "tracks", "tyres", "hull"};
    private static final double SOUND_SPEED = 343.0D / 20.0D;
    private static final int HISTORY = 70;
    private static final float TRACK_LOUDNESS = 0.9F;
    private static final float TYRE_LOUDNESS = 0.7F;
    /** Water rushing and slapping along a hull making way: a boat on the plane, an amphibious hull swimming. */
    private static final float HULL_LOUDNESS = 0.8F;
    private static final int WIND_UP_TICKS = 24;

    private GroundVehicleAudio() {}

    /**
     * The vehicle's sound-making state one tick, kept so listeners further off hear it as it was.
     *
     * @param rpm  engine speed, 0 (stopped) to 1 (governed): 0.15 at idle
     * @param load how hard the engine works, 0 (idling, coasting) to 1 (pulling flat out): crossfades idle into load
     */
    private record State(Vec3 position, Vec3 motion, float rpm, float track, float power, float water, float load) {}

    private static final class Group {
        final VehicleEntity entity;
        final GroundVehicleSounds profile;
        final Map<String, Layer> layers = new HashMap<>();
        final ArrayDeque<State> history = new ArrayDeque<>();
        final java.util.List<OneShot> shots = new java.util.ArrayList<>();
        Vec3 lastPosition;
        float lastTrack, rpm, track, power, water, load;
        int sinceStart;
        /** The gearbox (geared profiles): the gear engaged, ticks left in a change, and the last road speed. */
        int gear = 1, shifting;
        double lastMoved;

        void shot(Minecraft mc, String kind) {
            // A crew in first person in a closed hull hears the muffled version, as they hear the cab loop.
            boolean cab = this.profile.cab() && firstPersonAboard(this.entity);
            OneShot sound = new OneShot(this, kind, cab);
            this.shots.add(sound);
            mc.getSoundManager().play(sound);
        }

        Group(VehicleEntity entity, GroundVehicleSounds profile) {
            this.entity = entity;
            this.profile = profile;
            this.lastPosition = entity.position();
            this.lastTrack = entity.trackTravel(true, 1.0F);
        }

        State heard(double distance) {
            int delay = Mth.clamp((int) Math.round(distance / SOUND_SPEED), 0, Math.max(0, this.history.size() - 1));
            int i = 0;
            for (State state : this.history) if (i++ == delay) return state;
            return this.history.peekFirst();
        }

        void stop(Minecraft mc) {
            for (Layer layer : this.layers.values()) {
                layer.halt();
                mc.getSoundManager().stop(layer);
            }
            this.layers.clear();
            for (OneShot shot : this.shots) {
                shot.halt();
                mc.getSoundManager().stop(shot);
            }
            this.shots.clear();
        }
    }

    public static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            clear(mc);
            return;
        }
        var seen = new HashSet<Integer>();
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof VehicleEntity vehicle)) continue;
            if (vehicle.vehicleDataId().getPath().startsWith("pickup")) cabDoors(mc, vehicle);
            GroundVehicleSounds profile = vehicle.groundSounds();
            if (profile == null || distanceSq(vehicle) > AircraftSoundRange.MAX_RANGE * AircraftSoundRange.MAX_RANGE) continue;
            Group group = GROUPS.get(vehicle.getId());
            if (group != null && group.entity != vehicle) {
                group.stop(mc);
                GROUPS.remove(vehicle.getId());
                group = null;
            }
            boolean running = vehicle.groundEngineRunning();
            // Whether the engine was running when this client last looked: a start or stop is heard only when it is seen
            // to happen, never by a player arriving at a vehicle already running.
            Boolean before = LAST_RUNNING.put(vehicle.getId(), running);
            boolean started = before != null && !before && running;
            boolean stopped = before != null && before && !running;
            if (group == null) {
                if (!running) continue;
                group = new Group(vehicle, profile);
                group.sinceStart = started ? 0 : Integer.MAX_VALUE / 2;
                GROUPS.put(vehicle.getId(), group);
            } else if (started) {
                group.sinceStart = 0;
            }
            seen.add(vehicle.getId());
            if (profile.hasStart()) {
                if (started) group.shot(mc, "engine_start");
                if (stopped) group.shot(mc, "engine_stop");
            }
            group.sinceStart++;
            group.shots.removeIf(OneShot::isStopped);
            // Engine speed from how fast the hull moves (any client sees that, driver or not), eased as an engine's is.
            double maxSpeed = Math.max(0.05D, topSpeed(vehicle.vehicleData().defaults().engine()));
            double moved = vehicle.position().subtract(group.lastPosition).horizontalDistance();
            group.lastPosition = vehicle.position();
            if (profile.geared()) {
                gearbox(mc, group, vehicle, running, moved, maxSpeed);
            } else {
                float target = running ? 0.15F + 0.85F * (float) Mth.clamp(moved / maxSpeed, 0.0D, 1.0D) : 0.0F;
                group.rpm = Mth.lerp(0.12F, group.rpm, target);
                group.load = Mth.clamp((group.rpm - 0.15F) / 0.85F, 0.0F, 1.0F);
            }
            float travel = vehicle.trackTravel(true, 1.0F);
            // Tracks by how fast they run; tyres (a wheeled hull) by how fast the hull rolls over the ground.
            float trackRate = profile.tracked() ? Math.abs(travel - group.lastTrack) / (float) (maxSpeed * 16.0D)
                    : vehicle.onGround() ? (float) (moved / maxSpeed) : 0.0F;
            group.lastTrack = travel;
            group.track = Mth.lerp(0.3F, group.track, Mth.clamp(trackRate, 0.0F, 1.0F));
            // Way through the water, against the hull's own top speed there (a swimming land hull's is its swim speed).
            double waterTop = vehicle.vehicleData().amphibious().swims() ? vehicle.vehicleData().amphibious().maxSpeed() : maxSpeed;
            boolean wet = vehicle.isInWater() || vehicle.level().getFluidState(net.minecraft.core.BlockPos.containing(
                    vehicle.getX(), vehicle.getY() - 0.6D, vehicle.getZ())).is(net.minecraft.tags.FluidTags.WATER);
            float waterRate = wet ? (float) (moved / Math.max(0.03D, waterTop)) : 0.0F;
            group.water = Mth.lerp(0.2F, group.water, Mth.clamp(waterRate, 0.0F, 1.0F));
            // With a real start, the loops wind up only once the engine has caught in the recording.
            boolean caught = !profile.hasStart() || group.sinceStart >= profile.startCatchTicks();
            group.power = Mth.clamp(group.power + (running && caught ? 1.0F : running ? 0.0F : -1.5F) / WIND_UP_TICKS, 0.0F, 1.0F);
            group.history.addFirst(new State(vehicle.position(), vehicle.getDeltaMovement(), group.rpm, group.track, group.power, group.water, group.load));
            while (group.history.size() > HISTORY) group.history.removeLast();
            if (group.layers.isEmpty() && group.power > 0.0F) {
                for (String name : LOOPS) {
                    if (name.equals("tracks") && !profile.tracked() || name.startsWith("engine_cab") && !profile.cab()) continue;
                    if (name.equals("tyres") && (profile.tracked() || vehicle.vehicleData().wheels() == null)) continue;
                    if (name.equals("hull") && !takesWater(vehicle)) continue;
                    Layer sound = new Layer(group, name);
                    group.layers.put(name, sound);
                    mc.getSoundManager().play(sound);
                }
            }
            if (group.power <= 0.0F && !running && !group.layers.isEmpty() && group.history.size() >= HISTORY && group.shots.isEmpty()) {
                // Wound down and heard everywhere it will be: stop the buffers until a driver comes back.
                group.stop(mc);
            }
        }
        var it = GROUPS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Group group = entry.getValue();
            if (!seen.contains(entry.getKey()) || group.entity.isRemoved() || group.entity.level() != mc.level) {
                group.stop(mc);
                it.remove();
            }
        }
        LAST_RUNNING.keySet().removeIf(id -> {
            var entity = mc.level.getEntity(id);
            return entity == null || entity.isRemoved();
        });
        DOORS.keySet().removeIf(key -> {
            var entity = mc.level.getEntity(Math.floorDiv(key, 4));
            return entity == null || entity.isRemoved();
        });
    }

    /** Each gear's share of the top road speed at the governed engine speed (a close-ratio box, the top gear longest). */
    private static float gearTop(int gear, int gears) {
        float x = gear / (float) gears;
        return 0.1F + 0.9F * x * (0.55F + 0.45F * x);
    }

    /**
     * The engine heard through its gearbox: it climbs through each gear as the hull gathers speed, changes up near the
     * governor under power (earlier when only cruising), lifting off for the change while the revs fall to the next gear's,
     * and changes down as the hull slows. Load comes from the driver's throttle for the driver's own client and from the
     * hull's acceleration for everyone else (the input isn't sent to them). rpm 0.15 is idle, 1 the governor.
     */
    private static void gearbox(Minecraft mc, Group group, VehicleEntity vehicle, boolean running, double moved, double maxSpeed) {
        GroundVehicleSounds profile = group.profile;
        float share = (float) Mth.clamp(moved / maxSpeed, 0.0D, 1.0D);
        double accel = moved - group.lastMoved;
        group.lastMoved = moved;
        boolean driving = mc.player != null && vehicle.getControllingPassenger() == mc.player;
        float throttle;
        if (!running || vehicle.groundStartupHolding()) {
            throttle = 0.0F;
        } else if (driving) {
            boolean pressed = mc.options.keyUp.isDown() || mc.options.keyDown.isDown();
            throttle = pressed ? 1.0F : share > 0.05F ? 0.12F : 0.0F;
        } else {
            // Gaining speed: working hard; holding it: part throttle; losing it: off the throttle.
            throttle = accel > maxSpeed * 0.004D ? 1.0F : share > 0.05F && accel > -maxSpeed * 0.004D ? 0.45F : 0.0F;
        }
        int gears = profile.gears();
        if (group.shifting > 0) {
            group.shifting--;
            throttle *= 0.15F;
        } else if (running && share > 0.02F) {
            float inGear = share / gearTop(group.gear, gears);
            float upAt = throttle > 0.5F ? 0.92F : 0.62F;
            if (group.gear < gears && inGear > upAt) {
                group.gear++;
                group.shifting = profile.shiftTicks();
            } else if (group.gear > 1 && share / gearTop(group.gear - 1, gears) < (throttle > 0.5F ? 0.55F : 0.4F)) {
                group.gear--;
                group.shifting = Math.max(2, profile.shiftTicks() / 2);
            }
        } else if (share <= 0.02F) {
            group.gear = 1;
        }
        // Engine speed: the road speed through the gear, never under idle; pulling away the clutch slips it up.
        float inGear = Mth.clamp(share / gearTop(group.gear, gears), 0.0F, 1.0F);
        float target = !running ? 0.0F : Math.max(0.15F + 0.85F * inGear, throttle > 0.5F && group.gear == 1 ? 0.42F : 0.15F);
        // A change: the revs swing to the new gear's over the change, not at once (the clutch, the box's synchro).
        float rate = group.shifting > 0 ? 0.35F : throttle > 0.5F ? 0.22F : 0.12F;
        group.rpm = Mth.lerp(rate, group.rpm, target);
        group.load = Mth.lerp(throttle > group.load ? 0.3F : 0.2F, group.load, running ? throttle : 0.0F);
    }

    /** For game tests and play-tests: the gear a geared engine is heard in (0 for none). */
    public static int gear(int entityId) {
        Group g = GROUPS.get(entityId);
        return g == null || !g.profile.geared() ? 0 : g.gear;
    }

    /** For game tests and play-tests: the engine speed and load heard now, {rpm, load}. */
    public static float[] engine(int entityId) {
        Group g = GROUPS.get(entityId);
        return g == null ? new float[]{0.0F, 0.0F} : new float[]{g.rpm, g.load};
    }

    /**
     * The speed a land vehicle settles at flat out (blocks a tick): each tick adds 0.15 x max_forward_speed and ground
     * friction keeps f of it, so it levels off at 0.15 x max x f / (1 - f), under the cap. Engine speed is measured
     * against this, so flat out is full load.
     */
    static double topSpeed(ttv.migami.jeg.vehicle.data.subdata.EngineInfo engine) {
        double f = Mth.clamp(engine.friction(), 0.0D, 0.99D);
        return Math.min(engine.maxForwardSpeed(), 0.15D * engine.maxForwardSpeed() * f / (1.0D - f));
    }

    public static void clear(Minecraft mc) {
        GROUPS.values().forEach(g -> g.stop(mc));
        GROUPS.clear();
        LAST_RUNNING.clear();
        DOORS.clear();
    }

    /** For game tests: the one-shots (engine_start, engine_stop) a vehicle is playing now, by name. */
    public static java.util.List<String> shots(int entityId) {
        Group g = GROUPS.get(entityId);
        return g == null ? java.util.List.of() : g.shots.stream().filter(s -> !s.isStopped()).map(s -> s.kind).toList();
    }

    /** For game tests: a vehicle's playing loops by name, and one's volume. */
    public static Map<String, SoundInstance> loops(int entityId) {
        Group g = GROUPS.get(entityId);
        return g == null ? Map.of() : Map.copyOf(g.layers);
    }

    public static float loopVolume(int entityId, String name) {
        Group g = GROUPS.get(entityId);
        Layer layer = g == null ? null : g.layers.get(name);
        return layer == null ? 0.0F : layer.getVolume();
    }

    /** The local player is riding this vehicle (in any camera view). */
    public static boolean aboard(VehicleEntity entity) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.getRootVehicle() == entity;
    }

    /** Aboard in first person: the crew hears the vehicle around them rather than from a point. */
    public static boolean firstPersonAboard(VehicleEntity entity) {
        return aboard(entity) && Minecraft.getInstance().options.getCameraType().isFirstPerson();
    }

    private static double distanceSq(VehicleEntity entity) {
        return Minecraft.getInstance().gameRenderer.getMainCamera().position().distanceToSqr(entity.position());
    }

    /** A hull that makes way through water: a boat, or a land vehicle that swims. */
    private static boolean takesWater(VehicleEntity vehicle) {
        return vehicle.vehicleData().defaults().vehicleType() == ttv.migami.jeg.vehicle.data.subdata.VehicleType.BOAT
                || vehicle.vehicleData().amphibious().swims();
    }

    /** Vehicles that share one engine's recordings: the pickup and its technicals; the LAV-25 and the LAV-AD. */
    private static String soundFamily(String id) {
        return id.startsWith("pickup") ? "pickup" : id.equals("lavad") ? "lav25" : id;
    }

    /**
     * A door's latch as a cab door swings open for someone boarding or leaving on its side, and its slam as it shuts:
     * each side's door on its own (the renderer opens only that side's).
     */
    private static void cabDoors(Minecraft mc, VehicleEntity vehicle) {
        for (int side : new int[]{1, -1}) {
            int count = vehicle.cabDoorEvents(side);
            int[] state = DOORS.computeIfAbsent(vehicle.getId() * 4 + side + 1, id -> new int[]{count, Integer.MIN_VALUE});
            if (count != state[0]) {
                // Already open (a second person within the hold): no second latch, the slam waits for the last.
                if (state[1] == Integer.MIN_VALUE) {
                    door(mc, vehicle, "door_open", side);
                }
                state[0] = count;
                state[1] = vehicle.tickCount + DOOR_SLAM_TICKS;
            } else if (state[1] != Integer.MIN_VALUE && vehicle.tickCount >= state[1]) {
                door(mc, vehicle, "door_close", side);
                state[1] = Integer.MIN_VALUE;
            }
        }
    }

    private static void door(Minecraft mc, VehicleEntity vehicle, String kind, int side) {
        SoundEvent sound = ModSounds.ALL.get(Reference.id("vehicle." + soundFamily(vehicle.vehicleDataId().getPath()) + "." + kind)).get();
        // At that side's door: a block out from the centre line, a little ahead of the middle.
        Vec3 at = vehicle.position().add(new Vec3(0.95D * side, 1.0D, 0.6D).yRot(-vehicle.getYRot() * Mth.DEG_TO_RAD));
        mc.level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.NEUTRAL, 1.0F,
                0.96F + vehicle.getRandom().nextFloat() * 0.08F, false);
    }

    private static SoundEvent sound(VehicleEntity vehicle, String kind) {
        String id = kind.equals("tracks") ? "vehicle.tracks.clank" : kind.equals("tyres") ? "vehicle.tyres.gravel"
                : kind.equals("hull") ? "vehicle.water.hull"
                : "vehicle." + soundFamily(vehicle.vehicleDataId().getPath()) + "." + kind;
        return ModSounds.ALL.get(Reference.id(id)).get();
    }

    /**
     * A real engine start or stop: heard as the loops are (on the camera for the crew in first person, muffled in a closed
     * hull; outside, on the shared distance curve, arriving a tick per 17 blocks), following the vehicle as it plays.
     */
    private static final class OneShot extends AbstractTickableSoundInstance implements DynamicRelativeSound {
        final Group group;
        final String kind;
        final boolean cab;

        OneShot(Group group, String kind, boolean cab) {
            super(sound(group.entity, cab ? kind + "_cab" : kind), SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
            this.group = group;
            this.kind = kind;
            this.cab = cab;
            this.looping = false;
            this.attenuation = Attenuation.NONE;
            boolean inside = aboard(group.entity);
            this.delay = inside ? 0 : Mth.clamp((int) Math.round(Math.sqrt(distanceSq(group.entity)) / SOUND_SPEED), 0, HISTORY);
            this.volume = this.target();
            this.follow();
        }

        void halt() {
            this.stop();
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        private float target() {
            VehicleEntity v = this.group.entity;
            if (aboard(v)) {
                return this.cab ? 0.75F : 0.65F;
            }
            return Math.max(0.001F, AircraftSoundRange.volume(Math.sqrt(distanceSq(v)), this.group.profile.idleLoudness() * 1.15F));
        }

        private void follow() {
            boolean onCamera = firstPersonAboard(this.group.entity);
            this.relative = onCamera;
            Vec3 at = onCamera ? Vec3.ZERO : this.group.entity.position().add(0.0D, 1.6D, 0.0D);
            this.x = at.x;
            this.y = at.y;
            this.z = at.z;
        }

        @Override
        public void tick() {
            if (this.group.entity.isRemoved()) {
                this.stop();
                return;
            }
            this.volume = this.target();
            this.follow();
        }
    }

    private static final class Layer extends AbstractTickableSoundInstance implements DynamicRelativeSound {
        final Group group;
        final String kind;
        float smoothed;

        Layer(Group group, String kind) {
            super(sound(group.entity, kind), SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
            this.group = group;
            this.kind = kind;
            this.looping = true;
            this.delay = 0;
            this.attenuation = Attenuation.NONE;
            this.volume = 0.001F;
            this.pitch = 1.0F;
            this.follow(group.entity.position(), firstPersonAboard(group.entity));
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        void halt() {
            this.stop();
        }

        @Override
        public void tick() {
            VehicleEntity v = this.group.entity;
            if (v.isRemoved()) {
                this.stop();
                return;
            }
            boolean inside = aboard(v);
            boolean cabView = this.group.profile.cab() && firstPersonAboard(v);
            double distance = inside ? 0.0D : Math.sqrt(distanceSq(v));
            State s = this.group.heard(distance);
            if (s == null) return;
            this.follow(s.position(), firstPersonAboard(v));
            float rpm = s.rpm();
            boolean geared = this.group.profile.geared();
            // A geared engine crossfades by how hard it works and sounds louder the faster it turns; otherwise both
            // follow the road speed.
            float throttle = geared ? Mth.clamp(s.load(), 0.0F, 1.0F) : Mth.clamp((rpm - 0.15F) / 0.85F, 0.0F, 1.0F);
            float revs = Mth.clamp((rpm - 0.15F) / 0.85F, 0.0F, 1.0F);
            float loudness = this.group.profile.loudness(geared ? Math.max(throttle, revs * 0.6F) : throttle);
            float near = inside ? 1.0F : AircraftSoundRange.nearShare(distance);
            float far = inside ? 0.0F : AircraftSoundRange.distantShare(distance);
            float swing = throttle * Mth.HALF_PI;
            boolean pickup = soundFamily(v.vehicleDataId().getPath()).equals("pickup");
            float target = switch (this.kind) {
                case "engine_idle" -> cabView ? 0.0F : level(inside, 0.55F, loudness, distance) * Mth.cos(swing) * near;
                case "engine_load" -> cabView ? 0.0F : level(inside, 0.65F, loudness, distance) * Mth.sin(swing) * near;
                // In the cab: the real idle at rest, crossfading into the working engine as the hull pulls (the idle
                // was the driving take slowed, so a hull at rest sounded on the move: the user's review, 2026-11-18).
                case "engine_cab_idle" -> cabView ? (pickup ? 0.52F : 0.42F) * Mth.cos(swing) : 0.0F;
                case "engine_cab" -> cabView ? (0.35F + 0.4F * throttle) * Mth.sin(swing) : 0.0F;
                case "engine_distant" -> inside ? 0.0F : AircraftSoundRange.volume(distance, loudness) * far;
                case "tracks" -> level(inside, cabView ? 0.18F : 0.3F, TRACK_LOUDNESS, distance) * s.track() * near;
                // Tyres on gravel: quieter than a track run, muffled in the cab by the hull, rising with speed.
                case "tyres" -> level(inside, cabView ? 0.12F : 0.26F, TYRE_LOUDNESS, distance) * Math.min(1.0F, s.track() * 1.3F) * near;
                // The hull through water: loudest on the plane; under a closed hull, muffled.
                case "hull" -> level(inside, cabView ? 0.14F : 0.32F, HULL_LOUDNESS, distance) * Math.min(1.0F, s.water() * 1.2F) * near;
                default -> 0.0F;
            };
            target *= s.power();
            this.smoothed = Mth.lerp(0.25F, this.smoothed, target);
            this.volume = Math.max(0.001F, this.smoothed);
            float doppler = 1.0F;
            var listener = Minecraft.getInstance().getCameraEntity();
            if (!inside && listener != null && listener.getRootVehicle() != v) {
                doppler = Mth.clamp(VehicleDoppler.multiplier(s.position(), s.motion(), listener.position(), listener.getDeltaMovement()), 0.95F, 1.05F);
            }
            // Winding up and down, the engine's pitch follows its power.
            float wind = 0.7F + 0.3F * s.power();
            if (geared) {
                // Keep the pickup family in a lower, torquey band (0.76..1.12) so its 5-speed box doesn't push
                // mid-rev recordings into motorbike pitch; other geared hulls (LAV-25/LAV-AD) keep 0.8..1.45.
                this.pitch = doppler * switch (this.kind) {
                    case "engine_idle", "engine_cab_idle" -> wind * (pickup ? 0.92F + revs * 0.28F : 0.94F + revs * 0.45F);
                    case "engine_load", "engine_cab" -> wind * (pickup ? 0.76F + revs * 0.36F : 0.8F + revs * 0.65F);
                    case "engine_distant" -> wind * (pickup ? 0.82F + revs * 0.28F : 0.85F + revs * 0.45F);
                    case "tyres" -> 0.85F + s.track() * 0.3F;
                    case "hull" -> 0.8F + s.water() * 0.35F;
                    default -> 1.0F;
                };
                return;
            }
            this.pitch = doppler * switch (this.kind) {
                case "engine_idle" -> wind * (0.92F + rpm * 0.3F);
                case "engine_load" -> wind * (0.82F + rpm * 0.24F);
                case "engine_cab" -> wind * (0.86F + rpm * 0.26F);
                case "engine_cab_idle" -> wind * (0.95F + rpm * 0.2F);
                case "engine_distant" -> wind * (0.9F + rpm * 0.18F);
                case "tracks" -> 0.8F + s.track() * 0.4F;
                case "tyres" -> 0.85F + s.track() * 0.3F;
                case "hull" -> 0.8F + s.water() * 0.35F;
                default -> 1.0F;
            };
        }

        /** Centred level aboard; outside, the aircraft distance curve at this source's loudness. */
        private static float level(boolean inside, float aboard, float loudness, double distance) {
            return inside ? aboard : AircraftSoundRange.volume(distance, loudness);
        }

        private void follow(Vec3 position, boolean onCamera) {
            this.relative = onCamera;
            Vec3 at = onCamera ? Vec3.ZERO : position.add(0.0D, 1.6D, 0.0D);
            this.x = at.x;
            this.y = at.y;
            this.z = at.z;
        }
    }
}
