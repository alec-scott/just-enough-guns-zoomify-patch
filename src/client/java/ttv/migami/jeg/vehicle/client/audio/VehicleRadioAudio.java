package ttv.migami.jeg.vehicle.client.audio;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.util.valueproviders.ConstantFloat;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.cabin.CabinClient;
import ttv.migami.jeg.vehicle.cabin.CabinMath;
import ttv.migami.jeg.vehicle.client.audio.LivePcmAudioStream.AcousticProfile;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.radio.RadioAudioFramePayload;
import ttv.migami.jeg.vehicle.radio.RadioStatePayload;
import ttv.migami.jeg.vehicle.radio.VehicleRadioManager;

/**
 * Client-side 3D spatialized vehicle radio playback, dynamic acoustics, and state cache.
 * <p>
 * Each audible vehicle plays a mono {@link LivePcmAudioStream} through Minecraft's {@code SoundEngine}
 * ({@link SoundSource#RECORDS}) at OpenAL pitch {@code 1.0}. Doppler pitch shifting is performed inside
 * {@link LivePcmAudioStream}'s speed-of-sound delay line so OpenAL never starves or skips the live Opus stream.
 * <p>
 * Because Sound Physics Remastered skips {@link SoundSource#RECORDS} and moving sound re-evaluation under its default
 * configuration ({@code update_moving_sounds=false}) and cannot see entity-space cabin geometry, this class performs
 * lightweight client-side multi-ray wall occlusion, indoor building enclosure detection, and CH-47 Chinook cargo-bay /
 * bulkhead / ramp acoustics directly and feeds them into {@link LivePcmAudioStream}.
 */
public final class VehicleRadioAudio {
    private static final Identifier STREAM_ID = Reference.id("vehicle.radio.stream");
    private static final int STALE_TICKS = 45;
    /** Re-sample world wall occlusion and room enclosure every 3 ticks (150 ms) per audible vehicle. */
    private static final int ACOUSTIC_SAMPLE_INTERVAL = 3;
    private static final Map<Integer, ActiveRadio> ACTIVE = new HashMap<>();
    private static final Map<Integer, RadioStatePayload> STATES = new HashMap<>();
    /** When (Util.getMillis) each vehicle's last state arrived, so the track timer can run between updates. */
    private static final Map<Integer, Long> STATE_RECEIVED_MS = new HashMap<>();
    /** Ticks between attempts to restart a radio whose sound the engine dropped. */
    private static final int RESTART_RETRY_TICKS = 20;
    private static long clientTick;
    /** Boost for a radio straight behind the listener (see {@link #rearCompensation}). */
    private static final double REAR_COMP_STEREO_DB = 3.4D;
    private static final double REAR_COMP_HRTF_DB = 2.0D;
    /** Widest bearing a radio is panned to on a surround device: the front speakers' 30 degrees. */
    private static final double SURROUND_FRONT_DEG = 30.0D;

    private static final Vec3[] ROOM_DIRS = {
            new Vec3(1, 0, 0), new Vec3(-1, 0, 0), new Vec3(0, 0, 1), new Vec3(0, 0, -1),
            new Vec3(0.707, 0, 0.707), new Vec3(-0.707, 0, 0.707),
            new Vec3(0.707, 0, -0.707), new Vec3(-0.707, 0, -0.707)
    };

    private VehicleRadioAudio() {}

    public static void onState(RadioStatePayload payload) {
        STATE_RECEIVED_MS.put(payload.entityId(), net.minecraft.util.Util.getMillis());
        if (payload.includesQueue()) {
            STATES.put(payload.entityId(), payload);
        } else {
            // Preserve the last queue list if a slim broadcast arrives while the screen is open.
            RadioStatePayload prev = STATES.get(payload.entityId());
            if (prev != null && prev.includesQueue() && prev.queueSize() == payload.queueSize()
                    && prev.shuffle() == payload.shuffle() && prev.sourceUrl().equals(payload.sourceUrl())) {
                STATES.put(payload.entityId(), new RadioStatePayload(
                        payload.entityId(), payload.active(), payload.playing(), payload.loading(),
                        payload.shuffle(), payload.repeatMode(), payload.paMode(), payload.volume(),
                        payload.sourceUrl(), payload.playlistName(), payload.statusText(),
                        payload.currentIndex(), payload.currentTitle(), payload.currentArtist(),
                        payload.positionMs(), payload.durationMs(), payload.queueSize(),
                        true, prev.queue()
                ));
            } else {
                STATES.put(payload.entityId(), payload);
            }
        }
        if (!payload.active()) {
            ActiveRadio active = ACTIVE.remove(payload.entityId());
            if (active != null) {
                active.stop(Minecraft.getInstance());
            }
        }
        SpotifyClientStreamer.onServerState(payload);
    }

    @Nullable
    public static RadioStatePayload stateFor(int entityId) {
        return STATES.get(entityId);
    }

    /** Immediately stops local OpenAL playback for a vehicle without erasing its cached UI state. */
    public static void stopLocalPlayback(int entityId) {
        ActiveRadio active = ACTIVE.remove(entityId);
        if (active != null) {
            active.stop(Minecraft.getInstance());
        }
    }

    /**
     * The current track's position: the server's value from the last state update, run forward by the time since it
     * arrived while the radio plays (the server only sends state when something changes).
     */
    public static long positionMs(int entityId) {
        RadioStatePayload state = STATES.get(entityId);
        if (state == null) {
            return 0L;
        }
        long pos = state.positionMs();
        Long receivedAt = STATE_RECEIVED_MS.get(entityId);
        if (state.playing() && !state.loading() && receivedAt != null) {
            pos += Math.max(0L, net.minecraft.util.Util.getMillis() - receivedAt);
        }
        return state.durationMs() > 0L ? Math.min(pos, state.durationMs()) : pos;
    }

    public static void onAudioFrame(RadioAudioFramePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        // Server-relayed frames are ignored for a vehicle we are locally broadcasting from Spotify.exe;
        // if local Spotify is isolated on a silent sink, local playback is fed directly by onLocalSpotifyFrames().
        if (SpotifyClientStreamer.isBroadcastingVehicle(payload.entityId())) {
            if (!SpotifyClientStreamer.isInGameAudioActive()) {
                stopLocalPlayback(payload.entityId());
            }
            return;
        }
        if (mc.level.getEntity(payload.entityId()) instanceof VehicleEntity v
                && (v.isRemoved() || !v.isAlive() || v.isWrecked())) {
            stopLocalPlayback(payload.entityId());
            return;
        }
        ActiveRadio active = ACTIVE.computeIfAbsent(payload.entityId(), ActiveRadio::new);
        active.lastFrameTick = clientTick;
        active.lastPacketPos = payload.position();
        active.lastPacketVel = payload.velocity();
        active.radioVolume = payload.radioVolume();
        active.externalLoudness = payload.externalLoudness();
        active.paMode = payload.paMode();
        active.enclosedCab = payload.enclosedCab();
        // Start (or restart) first: a restart replaces a stream the engine closed, and these frames belong in the new one.
        active.ensurePlaying(mc);
        active.stream.pushFrames(payload.generation(), payload.opusFrames());
    }

    /**
     * Feeds locally captured {@code Spotify.exe} Opus frames directly into Minecraft's 3D vehicle radio
     * when {@link SpotifyAudioRouter} has silently isolated Spotify from the user's speakers.
     */
    public static void onLocalSpotifyFrames(int entityId, int generation, Vec3 pos, Vec3 vel,
                                            float radioVolume, float externalLoudness,
                                            boolean paMode, boolean enclosedCab,
                                            java.util.List<byte[]> opusFrames) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || opusFrames.isEmpty()) return;
        ActiveRadio active = ACTIVE.computeIfAbsent(entityId, ActiveRadio::new);
        active.lastFrameTick = clientTick;
        active.lastPacketPos = pos;
        active.lastPacketVel = vel;
        active.radioVolume = radioVolume;
        active.externalLoudness = externalLoudness;
        active.paMode = paMode;
        active.enclosedCab = enclosedCab;
        active.ensurePlaying(mc);
        active.stream.pushFrames(generation, opusFrames);
    }

    public static void tick(Minecraft mc) {
        clientTick++;
        if (mc.level == null || mc.player == null) {
            clear(mc);
            return;
        }
        SpotifyClientStreamer.tick(mc);
        Iterator<Map.Entry<Integer, ActiveRadio>> it = ACTIVE.entrySet().iterator();
        while (it.hasNext()) {
            ActiveRadio active = it.next().getValue();
            Entity ent = mc.level.getEntity(active.entityId);
            boolean vehicleDead = false;
            if (ent instanceof VehicleEntity v) {
                active.sawEntityLoaded = true;
                active.lastPacketPos = v.position();
                if (v.isRemoved() || !v.isAlive() || v.isWrecked()) {
                    vehicleDead = true;
                }
            } else if (active.sawEntityLoaded
                    && mc.player.position().distanceToSqr(active.lastPacketPos) < 128.0D * 128.0D) {
                // Vehicle disappeared while well within entity tracking range (crashed/exploded).
                vehicleDead = true;
            }
            if (vehicleDead || clientTick - active.lastFrameTick > STALE_TICKS) {
                active.stop(mc);
                it.remove();
            }
        }
    }

    public static void clear(Minecraft mc) {
        SpotifyClientStreamer.stop(false);
        for (ActiveRadio active : ACTIVE.values()) {
            active.stop(mc);
        }
        ACTIVE.clear();
        STATES.clear();
        STATE_RECEIVED_MS.clear();
    }

    /** For game tests: returns the active RadioSound for a vehicle, or null. */
    @Nullable
    public static SoundInstance activeSound(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null || active.sound == null || active.sound.isStopped() ? null : active.sound;
    }

    /** For game tests: live low-pass cutoff frequency (Hz) currently applied to this vehicle's radio stream. */
    public static float cutoffHz(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 0.0F : active.stream.cutoffHz();
    }

    /** For game tests: live high-pass cutoff frequency (Hz) currently applied (e.g. ~260 Hz in PA horn mode). */
    public static float highPassHz(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 0.0F : active.stream.highPassHz();
    }

    /** For game tests: live PA horn midrange presence boost in dB. */
    public static float paPresenceDb(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 0.0F : active.stream.paPresenceDb();
    }

    /** For game tests: live indoor / Chinook cargo-bay reverb mix (0..1). */
    public static float roomReverbMix(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 0.0F : active.stream.roomReverbMix();
    }

    /** For game tests: live delay-line Doppler resampling rate (>1 approaching, <1 receding, ~1 steady). */
    public static float dopplerRate(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 1.0F : active.stream.dopplerRate();
    }

    /** For game tests: measured wall/hull occlusion factor (0 = clear, 1 = heavily occluded). */
    public static float wallOcclusion(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 0.0F : active.smoothedOcclusion;
    }

    /** For game tests: measured indoor building/room enclosure factor (0 = outdoors, 1 = enclosed room). */
    public static float roomEnclosure(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 0.0F : active.smoothedEnclosure;
    }

    /** For game tests: RMS amplitude of the most recent DSP-processed PCM block. */
    public static float lastRms(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 0.0F : active.stream.lastRms();
    }

    /** For game tests: total Opus frames decoded for this vehicle. */
    public static long decodedFrames(int entityId) {
        ActiveRadio active = ACTIVE.get(entityId);
        return active == null ? 0L : active.stream.decodedFrames();
    }

    /**
     * Gain that cancels OpenAL's front/back level difference, so a radio sounds as loud behind the listener as in
     * front of it (turning your head beside a parked vehicle must not fade the music). OpenAL Soft 1.25 plays a source
     * straight behind 3.4 dB quieter on plain stereo panning; with Directional Audio (HRTF) the drop is smaller and
     * varies by band (about -1 dB at 300 Hz, -2 dB at 3 kHz, -2.6 dB K-weighted on pink noise), measured through its
     * loopback device and in the game's own output. The drop grows with the source's rearward component to the power
     * 1.5 (side-on is untouched), which matches the measured curve within 0.3 dB.
     */
    static float rearCompensation(Minecraft mc, Vec3 listenerPos, Vec3 speakerPos) {
        Vec3 to = speakerPos.subtract(listenerPos);
        double len = to.length();
        if (len < 0.5D) {
            return 1.0F;
        }
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        double back = Math.max(0.0D, -to.dot(look) / len);
        if (back <= 0.0D) {
            return 1.0F;
        }
        double fullDb = mc.options.directionalAudio().get() ? REAR_COMP_HRTF_DB : REAR_COMP_STEREO_DB;
        return (float) Math.pow(10.0D, fullDb * Math.pow(back, 1.5D) / 20.0D);
    }

    /**
     * On a surround output without HRTF (quad to 7.1), moves a radio's apparent position into the front speakers' arc:
     * same distance and height, bearing {@code 30 * sin(azimuth)} degrees to the same side. A player's headphone route
     * fed 7.1 played the rear channels about 12 dB down (2026-12-03), so the radio faded whenever they turned away from
     * it. The left/right balance follows the source's lateral offset as plain stereo panning does; only the front/back
     * cue, which that route cannot carry, is dropped. Vanilla sounds keep their real positions.
     * Players on real surround speakers turn it off with the client option {@code vehicleRadioSurroundFrontFold}.
     */
    static Vec3 foldIntoFront(Minecraft mc, Vec3 listenerPos, Vec3 speakerPos) {
        if (!AudioOutputLayout.surround() || !Config.VEHICLE_RADIO_SURROUND_FRONT_FOLD.get()) {
            return speakerPos;
        }
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 forward = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        Vec3 up = Vec3.directionFromRotation(camera.xRot() - 90.0F, camera.yRot());
        Vec3 right = forward.cross(up);
        Vec3 to = speakerPos.subtract(listenerPos);
        double lateral = to.dot(right);
        double ahead = to.dot(forward);
        double flat = Math.sqrt(lateral * lateral + ahead * ahead);
        if (flat < 1.0E-4D) {
            return speakerPos;
        }
        double bearing = Math.toRadians(SURROUND_FRONT_DEG) * (lateral / flat);
        return listenerPos.add(forward.scale(flat * Math.cos(bearing)))
                .add(right.scale(flat * Math.sin(bearing)))
                .add(up.scale(to.dot(up)));
    }

    private static float chinookOpenFactor(ChinookEntity chinook) {
        float ramp = Mth.clamp((ChinookEntity.RAMP_CLOSED - chinook.rampAngle(1.0F)) / ChinookEntity.RAMP_CLOSED, 0.0F, 1.0F);
        float door = Mth.clamp(chinook.doorOpen(1.0F), 0.0F, 1.0F);
        return Math.max(ramp, door * 0.65F);
    }

    /**
     * Multi-ray voxel occlusion between listener and speaker. Casts a centre ray plus four 0.65 m offset rays around
     * the listener so stepping into an open doorway or window lets sound diffract around the frame while solid walls
     * cleanly muffle the music.
     */
    private static float measureWorldOcclusion(ClientLevel level, Vec3 listenerPos, Vec3 speakerPos) {
        Vec3 delta = speakerPos.subtract(listenerPos);
        double totalDist = delta.length();
        if (totalDist < 1.2D) {
            return 0.0F;
        }
        // Trace at most 96 blocks from listener toward the vehicle so being indoors still occludes distant aircraft.
        double traceDist = Math.min(totalDist, 96.0D);
        Vec3 dir = delta.scale(1.0D / totalDist);
        Vec3 upRef = Math.abs(dir.y) > 0.92D ? new Vec3(1.0D, 0.0D, 0.0D) : new Vec3(0.0D, 1.0D, 0.0D);
        Vec3 right = dir.cross(upRef).normalize().scale(0.65D);
        Vec3 up = right.cross(dir).normalize().scale(0.55D);

        Vec3 target = listenerPos.add(dir.scale(traceDist));
        float r0 = traceRayOcclusion(level, listenerPos, target);
        float r1 = traceRayOcclusion(level, listenerPos.add(right), target);
        float r2 = traceRayOcclusion(level, listenerPos.subtract(right), target);
        float r3 = traceRayOcclusion(level, listenerPos.add(up), target);
        float r4 = traceRayOcclusion(level, listenerPos.subtract(up), target);

        float minRay = Math.min(r0, Math.min(Math.min(r1, r2), Math.min(r3, r4)));
        float avgRay = (r0 + r1 + r2 + r3 + r4) * 0.2F;
        // Favour the clearest path (diffraction around doorways/windows) while keeping broad wall shadow.
        return Mth.clamp(minRay * 0.62F + avgRay * 0.38F, 0.0F, 1.0F);
    }

    private static float traceRayOcclusion(ClientLevel level, Vec3 from, Vec3 to) {
        Vec3 delta = to.subtract(from);
        double dist = delta.length();
        if (dist < 0.5D) return 0.0F;
        double step = 0.5D;
        int steps = Math.min(192, (int) Math.ceil(dist / step));
        double dx = delta.x / steps;
        double dy = delta.y / steps;
        double dz = delta.z / steps;

        float acc = 0.0F;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int lastX = Integer.MIN_VALUE, lastY = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
        // Skip the very first/last 0.6 m so the emitter's own bounding spot or listener's edge doesn't self-occlude.
        for (int i = 1; i < steps - 1; i++) {
            int bx = Mth.floor(from.x + dx * i);
            int by = Mth.floor(from.y + dy * i);
            int bz = Mth.floor(from.z + dz * i);
            if (bx == lastX && by == lastY && bz == lastZ) continue;
            lastX = bx;
            lastY = by;
            lastZ = bz;
            pos.set(bx, by, bz);
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            float blockOcc = blockOcclusionWeight(level, pos, state);
            if (blockOcc > 0.0F) {
                acc += blockOcc;
                if (acc >= 1.15F) {
                    return 1.0F;
                }
            }
        }
        return Mth.clamp(acc, 0.0F, 1.0F);
    }

    private static float blockOcclusionWeight(ClientLevel level, BlockPos pos, BlockState state) {
        if (state.getCollisionShape(level, pos).isEmpty()) {
            return 0.0F;
        }
        boolean full = state.isCollisionShapeFullBlock(level, pos);
        SoundType soundType = state.getSoundType();
        if (soundType == SoundType.GLASS) {
            return full ? 0.24F : 0.16F;
        }
        if (soundType == SoundType.WOOL || soundType == SoundType.MOSS) {
            return full ? 0.62F : 0.25F;
        }
        if (soundType == SoundType.WOOD || soundType == SoundType.BAMBOO_WOOD || soundType == SoundType.CHERRY_WOOD) {
            return full ? 0.40F : 0.18F;
        }
        if (soundType == SoundType.GRASS || soundType == SoundType.AZALEA_LEAVES || soundType == SoundType.CHERRY_LEAVES) {
            return full ? 0.16F : 0.08F;
        }
        // Stone, bricks, metal, concrete, earth, terracotta, etc.
        return full ? 0.50F : 0.20F;
    }

    /**
     * Estimates how enclosed the listener is inside a building, room, or cave (0 = open sky, 1 = enclosed interior).
     */
    private static float measureRoomEnclosure(ClientLevel level, Vec3 listenerPos) {
        boolean hasCeiling = rayHitsSolid(level, listenerPos, new Vec3(0.0D, 1.0D, 0.0D), 10.0D);
        int wallHits = 0;
        for (Vec3 dir : ROOM_DIRS) {
            if (rayHitsSolid(level, listenerPos, dir, 10.0D)) {
                wallHits++;
            }
        }
        float wallShare = wallHits / (float) ROOM_DIRS.length;
        if (!hasCeiling) {
            // Open courtyard / alley between walls: only light reflections.
            return wallShare * 0.22F;
        }
        // Roofed room/building: strong indoor room feel as soon as walls surround most sides.
        return Mth.clamp(0.30F + wallShare * 0.70F, 0.0F, 1.0F);
    }

    private static boolean rayHitsSolid(ClientLevel level, Vec3 origin, Vec3 dir, double maxDist) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (double d = 0.8D; d <= maxDist; d += 0.75D) {
            pos.set(Mth.floor(origin.x + dir.x * d), Mth.floor(origin.y + dir.y * d), Mth.floor(origin.z + dir.z * d));
            BlockState state = level.getBlockState(pos);
            if (!state.isAir() && !state.getCollisionShape(level, pos).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static final class ActiveRadio {
        final int entityId;
        LivePcmAudioStream stream = new LivePcmAudioStream();
        @Nullable RadioSound sound;
        long lastPlayAttemptTick = Long.MIN_VALUE / 2;
        long lastFrameTick;
        long lastAcousticTick = -100L;
        Vec3 lastPacketPos = Vec3.ZERO;
        Vec3 lastPacketVel = Vec3.ZERO;
        float radioVolume = 0.85F;
        float externalLoudness = 0.5F;
        boolean paMode;
        boolean enclosedCab;
        boolean sawEntityLoaded;
        float rawOcclusion;
        float rawEnclosure;
        float smoothedOcclusion;
        float smoothedEnclosure;

        ActiveRadio(int entityId) {
            this.entityId = entityId;
        }

        /**
         * Keeps this radio's sound playing. Besides first start, this restarts a radio whose channel the sound engine
         * dropped on its own (no free streaming channel, a resource reload, /stopsound): dropping a channel closes its
         * stream, so a restart gets a fresh one. Retried at most once a second, and not while Records is muted.
         */
        void ensurePlaying(Minecraft mc) {
            SoundManager soundManager = mc.getSoundManager();
            if (this.sound != null && !this.sound.isStopped() && soundManager.isActive(this.sound)) return;
            if (clientTick - this.lastPlayAttemptTick < RESTART_RETRY_TICKS) return;
            if (mc.options.getSoundSourceVolume(SoundSource.RECORDS) <= 0.0F) return;
            this.lastPlayAttemptTick = clientTick;
            if (this.sound != null) {
                this.sound.halt();
                soundManager.stop(this.sound);
                this.sound = null;
            }
            if (this.stream.isClosed()) {
                this.stream = new LivePcmAudioStream();
            }
            this.sound = new RadioSound(this);
            soundManager.play(this.sound);
        }

        void stop(Minecraft mc) {
            if (this.sound != null) {
                this.sound.halt();
                mc.getSoundManager().stop(this.sound);
                this.sound = null;
            }
            this.stream.close();
        }
    }

    private static final class RadioSound extends AbstractTickableSoundInstance
            implements DynamicRelativeSound, CustomAudioStreamSound {
        private static final Sound SYNTHETIC_SOUND = new Sound(
                STREAM_ID, ConstantFloat.of(1.0F), ConstantFloat.of(1.0F), 1,
                Sound.Type.FILE, true, false, 16);

        private final ActiveRadio active;
        private float smoothedVolume = 0.001F;
        private float smoothedClosingSpeed = 0.0F;

        RadioSound(ActiveRadio active) {
            super(net.minecraft.sounds.SoundEvent.createVariableRangeEvent(STREAM_ID), SoundSource.RECORDS, SoundInstance.createUnseededRandom());
            this.active = active;
            this.looping = false;
            this.delay = 0;
            this.attenuation = Attenuation.NONE;
            this.volume = 0.001F;
            this.pitch = 1.0F;
            this.sound = SYNTHETIC_SOUND;
            this.update();
        }

        @Override
        public WeighedSoundEvents resolve(SoundManager soundManager) {
            this.sound = SYNTHETIC_SOUND;
            WeighedSoundEvents weighed = new WeighedSoundEvents(STREAM_ID, null);
            weighed.addSound(SYNTHETIC_SOUND);
            return weighed;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public CompletableFuture<AudioStream> openAudioStream() {
            return CompletableFuture.completedFuture(this.active.stream);
        }

        void halt() {
            this.stop();
        }

        @Override
        public void tick() {
            this.update();
        }

        private void update() {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) return;

            Entity entity = mc.level.getEntity(this.active.entityId);
            VehicleEntity vehicle = entity instanceof VehicleEntity v && !v.isRemoved() ? v : null;
            Vec3 vehiclePos;
            if (vehicle != null) {
                vehiclePos = vehicle.position();
            } else {
                long age = Math.min(20L, Math.max(0L, clientTick - this.active.lastFrameTick));
                vehiclePos = this.active.lastPacketPos.add(this.active.lastPacketVel.scale(age));
            }

            boolean seatedOnThis = mc.player.getRootVehicle() instanceof VehicleEntity v && v.getId() == this.active.entityId;
            boolean inThisChinookCabin = CabinClient.aboardVehicle() == this.active.entityId;
            boolean aboard = seatedOnThis || inThisChinookCabin;
            boolean firstPerson = mc.options.getCameraType().isFirstPerson();

            boolean isPilotSeat = false;
            boolean isChinookCargo = false;
            if (seatedOnThis && vehicle != null) {
                if (vehicle instanceof ChinookEntity chinook) {
                    int seat = chinook.seatOf(mc.player);
                    isPilotSeat = seat == 0 || seat == 1 || chinook.getControllingPassenger() == mc.player;
                    isChinookCargo = !isPilotSeat; // Door gunners sit in the forward cargo bay
                } else {
                    isPilotSeat = vehicle.getControllingPassenger() == mc.player || vehicle.seatOf(mc.player) == 0;
                }
            } else if (inThisChinookCabin) {
                isChinookCargo = true;
            }

            Vec3 listenerPos = mc.gameRenderer.getMainCamera().position();
            float clientMaster = (float) Mth.clamp(Config.VEHICLE_RADIO_CLIENT_VOLUME.get(), 0.0D, 1.0D);

            AcousticProfile profile;
            double distance;
            double delayBlocks;
            float dopplerRate = 1.0F;
            float cabinOpen = 0.0F;
            boolean effectiveEnclosed = this.active.enclosedCab;
            float targetVol;

            if (aboard && firstPerson && !isChinookCargo) {
                // Seated inside cockpit / cab in first person: centered on listener, loud & crisp (loudest in pilot seat).
                this.relative = true;
                this.x = 0.0D;
                this.y = 0.0D;
                this.z = 0.0D;
                profile = isPilotSeat ? AcousticProfile.PILOT_HEADSET : AcousticProfile.CAB_PASSENGER;
                distance = 0.0D;
                delayBlocks = 0.0D;
                this.smoothedClosingSpeed = 0.0F;
                this.active.rawOcclusion = 0.0F;
                this.active.rawEnclosure = 0.0F;
                float seatGain = isPilotSeat ? 1.00F : 0.92F;
                targetVol = seatGain * this.active.radioVolume * clientMaster;
            } else if (aboard && firstPerson && vehicle instanceof ChinookEntity chinook) {
                // Standing in the back of the CH-47 Chinook (or at a door gun): 3D speaker at the cockpit bulkhead,
                // metallic cargo-bay acoustics, responsive to distance from bulkhead and ramp/door opening.
                Vec3 speakerWorld = CabinMath.toWorld(chinook.localToWorld(1.0F),
                        new Vec3(0.0D, 3.30D, ChinookEntity.BULKHEAD_Z - 0.35D));
                this.relative = false;
                this.x = speakerWorld.x;
                this.y = speakerWorld.y;
                this.z = speakerWorld.z;
                profile = AcousticProfile.CHINOOK_CARGO;
                distance = listenerPos.distanceTo(speakerWorld);
                delayBlocks = 0.0D;
                this.smoothedClosingSpeed = 0.0F;
                cabinOpen = chinookOpenFactor(chinook);
                // Check if player-placed blocks inside the cabin grid partition the speaker from the listener.
                float cabinWall = 0.0F;
                var grid = CabinClient.grid(chinook.getId());
                if (!grid.isEmpty()) {
                    var pose = chinook.localToWorld(1.0F);
                    Vec3 fromLocal = CabinMath.toLocal(pose, listenerPos);
                    Vec3 toLocal = new Vec3(0.0D, 3.30D, ChinookEntity.BULKHEAD_Z - 0.35D);
                    CabinMath.Hit hit = CabinMath.clip(fromLocal, toLocal, java.util.List.of(), grid, chinook.cabinLayout(), false);
                    if (hit != null && hit.cell() != null) {
                        cabinWall = 0.55F;
                    }
                }
                this.active.rawOcclusion = cabinWall;
                this.active.rawEnclosure = 0.90F * (1.0F - cabinOpen * 0.45F);
                float distFade = (float) Mth.clamp(distance / 9.5D, 0.0D, 1.0D);
                float cargoGain = Mth.lerp(distFade, 0.90F, 0.68F) * Mth.lerp(cabinWall, 1.0F, 0.65F);
                targetVol = cargoGain * this.active.radioVolume * clientMaster;
            } else if (aboard) {
                // Third-person (F5) while riding or in cabin: camera is outside the vehicle, so play world-positioned
                // with external PA horn character when PA is on (no Doppler/delay since moving with own vehicle).
                Vec3 speakerWorld = vehiclePos.add(0.0D, 1.8D, 0.0D);
                this.relative = false;
                this.x = speakerWorld.x;
                this.y = speakerWorld.y;
                this.z = speakerWorld.z;
                distance = listenerPos.distanceTo(speakerWorld);
                delayBlocks = 0.0D;
                this.smoothedClosingSpeed = 0.0F;
                profile = this.active.paMode ? AcousticProfile.EXTERIOR_PA : AcousticProfile.EXTERIOR_CAB;
                // Keep F5 listening pleasant for the vehicle's own crew while still letting PA horn shine.
                this.active.rawOcclusion = 0.0F;
                this.active.rawEnclosure = 0.0F;
                float f5Gain = this.active.paMode ? 1.00F : (isPilotSeat ? 0.94F : 0.86F);
                targetVol = f5Gain * this.active.radioVolume * clientMaster;
            } else {
                // Outside listener: full 3D world position, true entity-velocity Doppler (immune to camera snaps/F5
                // and gated so walking/sprinting/creative-flying around a parked vehicle never warbles music),
                // PA horn or cab stereo, plus wall/room occlusion.
                Vec3 speakerWorld = vehiclePos.add(0.0D, 1.8D, 0.0D);
                this.relative = false;
                this.x = speakerWorld.x;
                this.y = speakerWorld.y;
                this.z = speakerWorld.z;
                distance = listenerPos.distanceTo(speakerWorld);
                delayBlocks = distance;

                Entity listenerEntity = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
                Vec3 listenerEntityPos = listenerEntity.position();
                Vec3 listenerVel = listenerEntity.getRootVehicle().getDeltaMovement();
                Vec3 vehicleVel = vehicle != null ? vehicle.getDeltaMovement() : this.active.lastPacketVel;
                Vec3 toSource = speakerWorld.subtract(listenerEntityPos);
                double sepLen = toSource.length();
                double vehicleSpeedMs = vehicleVel.length() * 20.0D;
                double listenerSpeedMs = listenerVel.length() * 20.0D;
                float rawClosing = 0.0F;
                if (sepLen > 2.0D && (vehicleSpeedMs >= 5.0D || listenerSpeedMs >= 18.0D)) {
                    Vec3 dir = toSource.scale(1.0D / sepLen);
                    rawClosing = (float) ((listenerVel.dot(dir) - vehicleVel.dot(dir)) * 20.0D);
                }
                this.smoothedClosingSpeed = Mth.lerp(0.22F, this.smoothedClosingSpeed, rawClosing);
                float absSpeed = Math.abs(this.smoothedClosingSpeed);
                float dopplerStrength = (float) Mth.clamp(Config.VEHICLE_RADIO_DOPPLER_STRENGTH.get(), 0.0D, 1.5D);
                if (absSpeed > 10.0F && dopplerStrength > 0.001F) {
                    // Smoothstep onset from 10 m/s (~36 km/h) to 22 m/s (~80 km/h) so slow motion never warbles vocals.
                    float t = Mth.clamp((absSpeed - 10.0F) / 12.0F, 0.0F, 1.0F);
                    float onset = t * t * (3.0F - 2.0F * t);
                    // Taper gently inside 2..6 blocks so passing right next to a vehicle never snaps sharp -> flat.
                    float distTaper = (float) Mth.clamp((sepLen - 2.0D) / 4.0D, 0.0D, 1.0D);
                    float physical = 343.0F / Math.max(200.0F, 343.0F - this.smoothedClosingSpeed);
                    dopplerRate = Mth.clamp(1.0F + (physical - 1.0F) * onset * distTaper * dopplerStrength, 0.88F, 1.14F);
                }
                profile = this.active.paMode ? AcousticProfile.EXTERIOR_PA : AcousticProfile.EXTERIOR_CAB;

                if (vehicle instanceof ChinookEntity ch && !this.active.paMode) {
                    // If an outside Chinook opens its ramp/door, its cab stereo bleeds out much clearer.
                    effectiveEnclosed = chinookOpenFactor(ch) < 0.35F;
                }

                if (clientTick - this.active.lastAcousticTick >= ACOUSTIC_SAMPLE_INTERVAL) {
                    this.active.lastAcousticTick = clientTick;
                    float occ = measureWorldOcclusion(mc.level, listenerPos, speakerWorld);
                    float enc = measureRoomEnclosure(mc.level, listenerPos);

                    // Underwater camera muffling.
                    if (mc.level.getFluidState(BlockPos.containing(listenerPos)).is(FluidTags.WATER)) {
                        occ = Math.max(occ, 0.88F);
                    }

                    // Listener inside a DIFFERENT vehicle's cabin or closed cab (e.g. inside a Chinook's cargo bay
                    // while another vehicle blasts music outside).
                    int otherCabinId = CabinClient.aboardVehicle();
                    if (otherCabinId >= 0 && otherCabinId != this.active.entityId
                            && mc.level.getEntity(otherCabinId) instanceof ChinookEntity otherChinook) {
                        float open = chinookOpenFactor(otherChinook);
                        occ = Mth.clamp(occ + 0.68F * (1.0F - open * 0.80F), 0.0F, 1.0F);
                        enc = Math.max(enc, 0.88F * (1.0F - open * 0.45F));
                    } else if (mc.player.getRootVehicle() instanceof VehicleEntity otherVehicle
                            && otherVehicle.getId() != this.active.entityId) {
                        if (otherVehicle instanceof ChinookEntity otherChinook) {
                            int seat = otherChinook.seatOf(mc.player);
                            float open = (seat == 0 || seat == 1) ? 0.0F : chinookOpenFactor(otherChinook);
                            occ = Mth.clamp(occ + 0.60F * (1.0F - open * 0.75F), 0.0F, 1.0F);
                            enc = Math.max(enc, 0.78F * (1.0F - open * 0.40F));
                        } else if (VehicleRadioManager.isEnclosedCab(otherVehicle)) {
                            occ = Mth.clamp(occ + 0.48F, 0.0F, 1.0F);
                            enc = Math.max(enc, 0.55F);
                        }
                    }

                    this.active.rawOcclusion = occ;
                    this.active.rawEnclosure = enc;
                }

                float occAtten = Mth.lerp(this.active.smoothedOcclusion, 1.0F, 0.34F);
                double maxRange = VehicleRadioManager.maxAudibleRange(this.active.paMode);
                float rangeEdge = (float) Mth.clamp((maxRange - distance) / Math.max(24.0D, maxRange * 0.18D), 0.0D, 1.0D);
                targetVol = AircraftSoundRange.volume(distance, this.active.externalLoudness) * occAtten * rangeEdge * clientMaster;
            }

            if (!this.relative) {
                Vec3 heard = foldIntoFront(mc, listenerPos, new Vec3(this.x, this.y, this.z));
                this.x = heard.x;
                this.y = heard.y;
                this.z = heard.z;
                targetVol *= rearCompensation(mc, listenerPos, heard);
            }

            this.active.smoothedOcclusion = Mth.lerp(0.28F, this.active.smoothedOcclusion, this.active.rawOcclusion);
            this.active.smoothedEnclosure = Mth.lerp(0.24F, this.active.smoothedEnclosure, this.active.rawEnclosure);

            this.active.stream.setAcoustics(
                    profile, distance, delayBlocks, dopplerRate, effectiveEnclosed,
                    this.active.smoothedOcclusion, this.active.smoothedEnclosure, cabinOpen
            );

            this.smoothedVolume = Mth.lerp(0.25F, this.smoothedVolume, targetVol);
            this.volume = Math.max(0.001F, this.smoothedVolume);
            // OpenAL always plays at 1.0 so it consumes the 48 kHz live stream at exact nominal rate;
            // all Doppler pitch shifting happens smoothly in LivePcmAudioStream's speed-of-sound delay line.
            this.pitch = 1.0F;
        }
    }
}
