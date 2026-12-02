package ttv.migami.jeg.vehicle.client.audio;

import io.github.jaredmdobson.concentus.OpusDecoder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.util.Mth;
import org.lwjgl.BufferUtils;

/**
 * Live 48 kHz mono 16-bit PCM {@link AudioStream} fed by server-relayed 20 ms Opus frames.
 * <p>
 * Runs a single zero-allocation real-time DSP pipeline on the OpenAL sound thread:
 * <ol>
 *     <li>Decodes stereo Opus via pure-Java Concentus and downmixes to mono so OpenAL performs full 3D panning.</li>
 *     <li>Reads from a 3-second ring buffer using Catmull-Rom cubic interpolation at the exact speed-of-sound delay
 *     ({@code distance / 343 m/s}). Because OpenAL always plays this stream at pitch {@code 1.0}, varying the
 *     propagation delay naturally produces physically accurate, continuous Doppler pitch shift with zero buffer
 *     starvation, zero double-Doppler conflict, and zero jump clicks.</li>
 *     <li>Applies environment-aware tone shaping and reverb:
 *         <ul>
 *             <li>Pilot / cockpit headset: clean, full-bandwidth, soft-limited makeup boost to cut through engines.</li>
 *             <li>External PA speaker: horn high-pass (~260 Hz), midrange presence peak (~1.5 kHz), warm horn-driver
 *             saturation, and open-air slapback/terrain echo.</li>
 *             <li>World wall &amp; building occlusion: steep low-pass muffling and indoor room reflections when behind
 *             walls, indoors, or underwater (Sound Physics Remastered skips {@code RECORDS} and moving sounds under
 *             its default config, so this handles dynamic occlusion cleanly on its own).</li>
 *             <li>CH-47 Chinook cargo bay: metallic short-tap cabin reflections and bulkhead/ramp-aware tone.</li>
 *         </ul>
 *     </li>
 * </ol>
 */
public final class LivePcmAudioStream implements AudioStream {
    public static final int SAMPLE_RATE = 48_000;
    public static final int OPUS_FRAME_SAMPLES = 960; // 20 ms at 48 kHz
    /** 50 ms per OpenAL streaming buffer (4 queued = 200 ms total: snappy flyby Doppler with solid hitch cushion). */
    public static final int CHUNK_SAMPLES = 2_400;
    public static final int CHUNK_BYTES = CHUNK_SAMPLES * 2;
    private static final int RING_CAPACITY = SAMPLE_RATE * 3; // 3.0 s history (~288 KB, covers >1000 m propagation)
    private static final int TARGET_JITTER_SAMPLES = SAMPLE_RATE / 4; // 250 ms cushion for network/WASAPI jitter & flybys
    private static final int MAX_DELAY_SAMPLES = (int) (SAMPLE_RATE * 1.8F);
    private static final AudioFormat FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);

    /** Listening context determined each tick by {@link VehicleRadioAudio}. */
    public enum AcousticProfile {
        /** Pilot / driver (or cockpit copilot) in first person: loud, crisp headset/cockpit stereo. */
        PILOT_HEADSET,
        /** Seated non-pilot passenger in first person: clear interior stereo. */
        CAB_PASSENGER,
        /** Standing in the CH-47 walk-in cargo bay or at a door gun hearing the Chinook's own radio. */
        CHINOOK_CARGO,
        /** Listening from outside (or F5 chase cam) while External PA speaker mode is active. */
        EXTERIOR_PA,
        /** Listening from outside (or F5 chase cam) while Cab Stereo mode is active. */
        EXTERIOR_CAB
    }

    private final OpusDecoder decoder;
    private final short[] stereoScratch = new short[OPUS_FRAME_SAMPLES * 2];
    private final short[] ring = new short[RING_CAPACITY];
    private long writePos;
    private double readPos;
    private boolean primed;
    private boolean closed;
    private int currentGeneration = -1;
    private int fadeInRemaining;

    // Live acoustic targets written on the client tick thread.
    private volatile float targetLowPassHz = 18_000.0F;
    private volatile float targetHighPassHz = 20.0F;
    private volatile float targetPaPeakDb = 0.0F;
    private volatile float targetPaDrive = 0.0F;
    private volatile float targetMakeupGain = 1.35F;
    private volatile float targetEchoMix = 0.0F;
    private volatile float targetRoomMix = 0.0F;
    private volatile float targetRoomBright = 0.25F;
    private volatile float targetDelaySamples = 0.0F;
    private volatile float targetDopplerRate = 1.0F;
    private volatile boolean targetMetallicRoom = false;

    // Stateful DSP state (accessed only on the OpenAL sound thread during read()).
    private float smoothedLowPassHz = 18_000.0F;
    private float smoothedHighPassHz = 20.0F;
    private float smoothedPaPeakDb = 0.0F;
    private float smoothedPaDrive = 0.0F;
    private float smoothedMakeupGain = 1.35F;
    private float smoothedEchoMix = 0.0F;
    private float smoothedRoomMix = 0.0F;
    private float smoothedRoomBright = 0.25F;
    private float smoothedDelaySamples = 0.0F;
    private float smoothedDopplerRate = 1.0F;
    private double currentStep = 1.0D;

    // Biquad 1: 2-pole Butterworth high-pass (PA horn & metallic cabin low-end rolloff).
    private double hpB0 = 1.0D, hpB1, hpB2, hpA1, hpA2;
    private double hpX1, hpX2, hpY1, hpY2;

    // Biquad 2: Peaking EQ @ 1500 Hz (PA horn midrange projection).
    private double pkB0 = 1.0D, pkB1, pkB2, pkA1, pkA2;
    private double pkX1, pkX2, pkY1, pkY2;

    // Biquad 3: 2-pole Butterworth low-pass (air absorption, closed cab, wall occlusion).
    private double lpB0 = 1.0D, lpB1, lpB2, lpA1, lpA2;
    private double lpX1, lpX2, lpY1, lpY2;

    // Outdoor terrain echo (135 ms + 225 ms dual tap).
    private final float[] echoLine = new float[12_000];
    private int echoCursor;
    private float echoLpState;

    // Short indoor building / Chinook aluminium cargo-bay reverb (up to 85 ms).
    private final float[] roomLine = new float[4_096];
    private int roomCursor;
    private float roomLpState;

    // Telemetry for game tests.
    private volatile float lastRms;
    private volatile long decodedFrames;
    private volatile float lastDopplerRate = 1.0F;
    private volatile float lastPaPresenceDb;
    private volatile float lastRoomMix;

    public LivePcmAudioStream() {
        try {
            this.decoder = new OpusDecoder(SAMPLE_RATE, 2);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize Concentus Opus decoder", e);
        }
        recalcFilters();
    }

    /** Byte size of one OpenAL streaming buffer for {@code VehicleAudioChannelMixin}. */
    public int bufferBytes() {
        return CHUNK_BYTES;
    }

    /**
     * Updates acoustic parameters from the client tick thread.
     *
     * @param profile             listening context (pilot headset, passenger, Chinook cargo bay, exterior PA or cab)
     * @param distanceBlocks      distance in blocks from speaker to camera (used for air absorption &amp; outdoor echo)
     * @param delayBlocks         propagation distance for speed-of-sound delay (0 while aboard own vehicle)
     * @param dopplerRate         physical Doppler ratio computed from radial closing speed (strictly 1.0 while aboard
     *                            or stationary outside)
     * @param enclosedCab         whether the emitting vehicle has an enclosed hull/cab
     * @param wallOcclusion       world/hull occlusion between speaker and listener (0 = clear, 1 = heavily blocked)
     * @param roomEnclosure       listener room/cabin enclosure factor (0 = open sky, 1 = enclosed room or cargo bay)
     * @param cabinOpenFactor     for CH-47 cargo bay: 0 = ramp &amp; doors shut, 1 = ramp/doors wide open
     */
    public void setAcoustics(AcousticProfile profile, double distanceBlocks, double delayBlocks, float dopplerRate,
                             boolean enclosedCab, float wallOcclusion, float roomEnclosure, float cabinOpenFactor) {
        float occ = Mth.clamp(wallOcclusion, 0.0F, 1.0F);
        float room = Mth.clamp(roomEnclosure, 0.0F, 1.0F);
        float open = Mth.clamp(cabinOpenFactor, 0.0F, 1.0F);
        float distantShare = AircraftSoundRange.distantShare(distanceBlocks);
        float clampedDoppler = Mth.clamp(dopplerRate, 0.88F, 1.14F);

        switch (profile) {
            case PILOT_HEADSET -> {
                // Crisp full-range headset/cockpit audio with strong soft-limited makeup boost to cut through rotors & jets.
                this.targetLowPassHz = 18_000.0F;
                this.targetHighPassHz = 20.0F;
                this.targetPaPeakDb = 0.0F;
                this.targetPaDrive = 0.0F;
                this.targetMakeupGain = 1.72F;
                this.targetEchoMix = 0.0F;
                this.targetRoomMix = 0.0F;
                this.targetRoomBright = 0.25F;
                this.targetMetallicRoom = false;
                this.targetDelaySamples = 0.0F;
                this.targetDopplerRate = 1.0F;
            }
            case CAB_PASSENGER -> {
                this.targetLowPassHz = 17_000.0F;
                this.targetHighPassHz = 25.0F;
                this.targetPaPeakDb = 0.0F;
                this.targetPaDrive = 0.0F;
                this.targetMakeupGain = 1.40F;
                this.targetEchoMix = 0.0F;
                this.targetRoomMix = 0.0F;
                this.targetRoomBright = 0.25F;
                this.targetMetallicRoom = false;
                this.targetDelaySamples = 0.0F;
                this.targetDopplerRate = 1.0F;
            }
            case CHINOOK_CARGO -> {
                // Back of the Chinook: heard from the cockpit bulkhead / overhead cargo speaker inside an aluminium fuselage.
                // Distinctly boxy/metallic compared to the dry pilot headset, shifting slightly as the rear ramp opens.
                float distFade = (float) Mth.clamp(distanceBlocks / 9.5D, 0.0D, 1.0D);
                float baseCutoff = Mth.lerp(distFade, 4_600.0F, 2_700.0F);
                // If ramp is open, some hull boxiness vents out and air rushes in.
                baseCutoff = Mth.lerp(open, baseCutoff, baseCutoff * 1.18F);
                this.targetLowPassHz = applyOcclusionCutoff(baseCutoff, occ * 0.4F);
                this.targetHighPassHz = Mth.lerp(open, 125.0F, 95.0F);
                // Subtle cabin intercom presence so it sounds like an interior speaker, not headphones.
                this.targetPaPeakDb = 2.0F;
                this.targetPaDrive = 0.15F;
                this.targetMakeupGain = Mth.lerp(distFade, 1.32F, 1.08F);
                this.targetEchoMix = 0.0F;
                this.targetRoomMix = Mth.lerp(open, 0.36F, 0.20F);
                this.targetRoomBright = 0.52F;
                this.targetMetallicRoom = true;
                this.targetDelaySamples = 0.0F;
                this.targetDopplerRate = 1.0F;
            }
            case EXTERIOR_PA -> {
                // Authentic vehicle-mounted PA horn loudspeaker: rolled-off sub-bass, strong 1.5 kHz projection,
                // ~5.4 kHz horn top end (darkening with distance), warm driver saturation, and outdoor slapback.
                double logNear = Math.log(5_400.0D);
                double logFar = Math.log(850.0D);
                float baseCutoff = (float) Math.exp(Mth.lerp(distantShare, logNear, logFar));
                this.targetLowPassHz = applyOcclusionCutoff(baseCutoff, occ);
                // Behind walls, high frequencies and horn glare get stripped while low-mids bleed through.
                this.targetHighPassHz = Mth.lerp(occ, 260.0F, 95.0F);
                this.targetPaPeakDb = 5.5F * (1.0F - occ * 0.85F);
                this.targetPaDrive = 0.55F * (1.0F - occ * 0.65F);
                this.targetMakeupGain = Mth.lerp(occ, 1.58F, 1.20F);
                float outdoorEcho = (0.07F + distantShare * 0.24F) * (1.0F - room * 0.80F);
                this.targetEchoMix = Math.max(0.0F, outdoorEcho);
                this.targetRoomMix = room * (0.28F + 0.12F * occ);
                this.targetRoomBright = Mth.lerp(occ, 0.32F, 0.16F);
                this.targetMetallicRoom = false;
                float acousticDelay = (float) ((Math.max(0.0D, delayBlocks) / 343.0D) * SAMPLE_RATE);
                this.targetDelaySamples = Mth.clamp(acousticDelay, 0.0F, MAX_DELAY_SAMPLES);
                this.targetDopplerRate = clampedDoppler;
            }
            case EXTERIOR_CAB -> {
                // Cab stereo heard from outside: enclosed cabs sound bassy & muffled; open vehicles sound brighter.
                float nearCutoff = enclosedCab ? 1_450.0F : 12_500.0F;
                float farCutoff = enclosedCab ? 540.0F : 760.0F;
                double logNear = Math.log(nearCutoff);
                double logFar = Math.log(farCutoff);
                float baseCutoff = (float) Math.exp(Mth.lerp(distantShare, logNear, logFar));
                this.targetLowPassHz = applyOcclusionCutoff(baseCutoff, occ);
                this.targetHighPassHz = 25.0F;
                this.targetPaPeakDb = 0.0F;
                this.targetPaDrive = 0.0F;
                this.targetMakeupGain = enclosedCab ? 1.25F : 1.32F;
                float outdoorEcho = (distantShare * 0.22F) * (1.0F - room * 0.80F);
                this.targetEchoMix = Math.max(0.0F, outdoorEcho);
                this.targetRoomMix = room * (0.26F + 0.12F * occ);
                this.targetRoomBright = Mth.lerp(occ, 0.26F, 0.14F);
                this.targetMetallicRoom = false;
                float acousticDelay = (float) ((Math.max(0.0D, delayBlocks) / 343.0D) * SAMPLE_RATE);
                this.targetDelaySamples = Mth.clamp(acousticDelay, 0.0F, MAX_DELAY_SAMPLES);
                this.targetDopplerRate = clampedDoppler;
            }
        }
    }

    private static float applyOcclusionCutoff(float baseCutoffHz, float occlusion) {
        if (occlusion <= 0.001F) {
            return baseCutoffHz;
        }
        // Logarithmic sweep down to ~290 Hz at full occlusion so walls produce an unmistakable warm muffle.
        double floorHz = Math.min(baseCutoffHz, 290.0D);
        return (float) Math.exp(Mth.lerp(occlusion, Math.log(baseCutoffHz), Math.log(floorHz)));
    }

    /** Pushes a batch of 20 ms Opus frames decoded into the ring buffer. */
    public synchronized void pushFrames(int generation, List<byte[]> opusFrames) {
        if (this.closed || opusFrames.isEmpty()) return;
        if (this.currentGeneration != generation) {
            this.currentGeneration = generation;
            this.writePos = 0L;
            this.readPos = 0.0D;
            this.primed = false;
            this.currentStep = 1.0D;
            this.fadeInRemaining = 480; // 10 ms de-click fade-in
            this.decoder.resetState();
        }
        for (byte[] packet : opusFrames) {
            if (packet == null || packet.length == 0) continue;
            try {
                int decoded = this.decoder.decode(packet, 0, packet.length, this.stereoScratch, 0, OPUS_FRAME_SAMPLES, false);
                for (int i = 0; i < decoded; i++) {
                    int mono = ((int) this.stereoScratch[i * 2] + (int) this.stereoScratch[i * 2 + 1]) >> 1;
                    this.ring[(int) (this.writePos % RING_CAPACITY)] = (short) mono;
                    this.writePos++;
                }
                this.decodedFrames++;
            } catch (Exception ignored) {
            }
        }
    }

    public float lastRms() {
        return this.lastRms;
    }

    public float cutoffHz() {
        return this.smoothedLowPassHz;
    }

    public float highPassHz() {
        return this.smoothedHighPassHz;
    }

    public float paPresenceDb() {
        return this.lastPaPresenceDb;
    }

    public float roomReverbMix() {
        return this.lastRoomMix;
    }

    public float dopplerRate() {
        return this.lastDopplerRate;
    }

    public long decodedFrames() {
        return this.decodedFrames;
    }

    @Override
    public AudioFormat getFormat() {
        return FORMAT;
    }

    @Override
    public ByteBuffer read(int size) throws IOException {
        if (this.closed) {
            return null;
        }
        int samples = Math.max(256, Math.min(CHUNK_SAMPLES, size / 2));
        ByteBuffer buf = BufferUtils.createByteBuffer(samples * 2).order(ByteOrder.LITTLE_ENDIAN);

        // Smooth acoustic parameters once per 50 ms block (20 Hz, log-smooth frequencies for natural ear perception).
        this.smoothedLowPassHz = (float) Math.exp(Mth.lerp(0.20F, Math.log(Math.max(100.0F, this.smoothedLowPassHz)),
                Math.log(Math.max(100.0F, this.targetLowPassHz))));
        this.smoothedHighPassHz = (float) Math.exp(Mth.lerp(0.20F, Math.log(Math.max(20.0F, this.smoothedHighPassHz)),
                Math.log(Math.max(20.0F, this.targetHighPassHz))));
        this.smoothedPaPeakDb = Mth.lerp(0.18F, this.smoothedPaPeakDb, this.targetPaPeakDb);
        this.smoothedPaDrive = Mth.lerp(0.18F, this.smoothedPaDrive, this.targetPaDrive);
        this.smoothedMakeupGain = Mth.lerp(0.18F, this.smoothedMakeupGain, this.targetMakeupGain);
        this.smoothedEchoMix = Mth.lerp(0.15F, this.smoothedEchoMix, this.targetEchoMix);
        this.smoothedRoomMix = Mth.lerp(0.18F, this.smoothedRoomMix, this.targetRoomMix);
        this.smoothedRoomBright = Mth.lerp(0.16F, this.smoothedRoomBright, this.targetRoomBright);
        this.smoothedDelaySamples = Mth.lerp(0.28F, this.smoothedDelaySamples, this.targetDelaySamples);
        this.smoothedDopplerRate = Mth.lerp(0.28F, this.smoothedDopplerRate, this.targetDopplerRate);
        if (Math.abs(this.targetDopplerRate - 1.0F) < 0.0005F && Math.abs(this.smoothedDopplerRate - 1.0F) < 0.001F) {
            this.smoothedDopplerRate = 1.0F;
        }
        boolean metallic = this.targetMetallicRoom;
        recalcFilters();

        this.lastPaPresenceDb = this.smoothedPaPeakDb;
        this.lastRoomMix = this.smoothedRoomMix;

        boolean useHp = this.smoothedHighPassHz > 30.0F;
        boolean usePk = Math.abs(this.smoothedPaPeakDb) > 0.08F;
        float makeup = this.smoothedMakeupGain;
        float paDrive = this.smoothedPaDrive;
        float echoWet = this.smoothedEchoMix;
        float roomWet = this.smoothedRoomMix;
        float roomBright = this.smoothedRoomBright;

        // Room reverb tap delays: tight metallic fuselage (Chinook) vs wider building interior.
        int rTap1 = metallic ? 528 : 864;   // 11 ms vs 18 ms
        int rTap2 = metallic ? 912 : 1_584; // 19 ms vs 33 ms
        int rTap3 = metallic ? 1_392 : 2_448; // 29 ms vs 51 ms
        int rTap4 = metallic ? 2_064 : 3_504; // 43 ms vs 73 ms
        float roomFeedback = metallic ? 0.36F : 0.32F;

        double sumSq = 0.0D;
        synchronized (this) {
            long available = this.writePos;
            double desiredLag = TARGET_JITTER_SAMPLES + this.smoothedDelaySamples;
            if (!this.primed) {
                if (available < TARGET_JITTER_SAMPLES) {
                    for (int i = 0; i < samples; i++) buf.putShort((short) 0);
                    buf.flip();
                    this.lastRms = 0.0F;
                    return buf;
                }
                this.readPos = Math.max(0.0D, available - desiredLag);
                this.currentStep = 1.0D;
                this.primed = true;
            }

            // Strictly decouple physical Doppler from jitter-buffer clock recovery:
            // - Doppler rate is driven ONLY by real listener-vs-vehicle radial closing speed (strictly 1.0 when aboard
            //   or stationary).
            // - Jitter-buffer recovery has a wide +/-180 ms deadband where clockTrim is exactly 0.0, so normal server,
            //   network, tick, or WASAPI capture jitter NEVER bends the music's pitch. Outside the deadband, only an
            //   inaudible +/-0.4% micro-trim is applied to prevent long-term clock drift.
            double headroom = available - this.readPos;
            double drift = (available - desiredLag) - this.readPos;
            if (headroom < 16.0D || headroom > SAMPLE_RATE * 2.5D) {
                this.readPos = Math.max(0.0D, available - TARGET_JITTER_SAMPLES);
                this.currentStep = 1.0D;
                this.fadeInRemaining = 480;
                headroom = available - this.readPos;
                drift = 0.0D;
            }
            double deadband = SAMPLE_RATE * 0.18D;
            double clockTrim = 0.0D;
            if (drift > deadband) {
                clockTrim = Mth.clamp((drift - deadband) / (SAMPLE_RATE * 20.0D), 0.0D, 0.004D);
            } else if (drift < -deadband) {
                clockTrim = Mth.clamp((drift + deadband) / (SAMPLE_RATE * 20.0D), -0.004D, 0.0D);
            }
            double targetStep = this.smoothedDopplerRate + clockTrim;
            // Never let approaching Doppler overtake the write pointer and starve OpenAL.
            if (headroom < SAMPLE_RATE * 0.06D && targetStep > 1.0D) {
                double availRatio = Mth.clamp((headroom - SAMPLE_RATE * 0.02D) / (SAMPLE_RATE * 0.04D), 0.0D, 1.0D);
                targetStep = 1.0D + (targetStep - 1.0D) * availRatio;
            }
            double startStep = this.currentStep;
            this.currentStep = targetStep;
            this.lastDopplerRate = (float) targetStep;

            int roomMask = this.roomLine.length - 1; // 4096 is a power of two.
            for (int i = 0; i < samples; i++) {
                double step = startStep + (targetStep - startStep) * (i / (double) samples);
                float raw;
                long idx = (long) this.readPos;
                if (idx >= 1L && idx + 2L < this.writePos && (this.writePos - idx) < RING_CAPACITY - 16) {
                    int i1 = (int) (idx % RING_CAPACITY);
                    int i0 = i1 == 0 ? RING_CAPACITY - 1 : i1 - 1;
                    int i2 = i1 + 1 == RING_CAPACITY ? 0 : i1 + 1;
                    int i3 = i2 + 1 == RING_CAPACITY ? 0 : i2 + 1;
                    float y0 = this.ring[i0];
                    float y1 = this.ring[i1];
                    float y2 = this.ring[i2];
                    float y3 = this.ring[i3];
                    float t = (float) (this.readPos - idx);
                    float c1 = 0.5F * (y2 - y0);
                    float c2 = y0 - 2.5F * y1 + 2.0F * y2 - 0.5F * y3;
                    float c3 = 0.5F * (y3 - y0) + 1.5F * (y1 - y2);
                    raw = (((c3 * t + c2) * t + c1) * t + y1) / 32768.0F;
                    this.readPos += step;
                } else if (idx >= 0L && idx < this.writePos && (this.writePos - idx) < RING_CAPACITY - 16) {
                    int i0 = (int) (idx % RING_CAPACITY);
                    int i1 = (i0 + 1) % RING_CAPACITY;
                    float frac = (float) (this.readPos - idx);
                    raw = Mth.lerp(frac, this.ring[i0], this.ring[i1]) / 32768.0F;
                    this.readPos += step;
                } else {
                    raw = 0.0F;
                }

                if (this.fadeInRemaining > 0) {
                    float f = 1.0F - (this.fadeInRemaining / 480.0F);
                    raw *= f;
                    this.fadeInRemaining--;
                }

                double sig = raw;

                // Stage 1: High-pass (external PA horn & metallic cabin low-end roll-off).
                if (useHp) {
                    double hp = this.hpB0 * sig + this.hpB1 * this.hpX1 + this.hpB2 * this.hpX2
                            - this.hpA1 * this.hpY1 - this.hpA2 * this.hpY2;
                    this.hpX2 = this.hpX1;
                    this.hpX1 = sig;
                    this.hpY2 = this.hpY1;
                    this.hpY1 = hp;
                    sig = hp;
                } else {
                    this.hpX2 = this.hpX1;
                    this.hpX1 = sig;
                    this.hpY2 = this.hpY1;
                    this.hpY1 = sig;
                }

                // Stage 2: Midrange horn presence peaking EQ (1.5 kHz).
                if (usePk) {
                    double pk = this.pkB0 * sig + this.pkB1 * this.pkX1 + this.pkB2 * this.pkX2
                            - this.pkA1 * this.pkY1 - this.pkA2 * this.pkY2;
                    this.pkX2 = this.pkX1;
                    this.pkX1 = sig;
                    this.pkY2 = this.pkY1;
                    this.pkY1 = pk;
                    sig = pk;
                } else {
                    this.pkX2 = this.pkX1;
                    this.pkX1 = sig;
                    this.pkY2 = this.pkY1;
                    this.pkY1 = sig;
                }

                // Stage 3: 2-pole Butterworth low-pass (distance air absorption, cab, wall occlusion).
                double lp = this.lpB0 * sig + this.lpB1 * this.lpX1 + this.lpB2 * this.lpX2
                        - this.lpA1 * this.lpY1 - this.lpA2 * this.lpY2;
                this.lpX2 = this.lpX1;
                this.lpX1 = sig;
                this.lpY2 = this.lpY1;
                this.lpY1 = lp;

                // Stage 4: Makeup gain + clean soft-knee limiter (or warm PA horn saturation).
                float driven = (float) lp * makeup;
                if (paDrive > 0.02F) {
                    float drive = 1.0F + paDrive * 1.45F;
                    driven = (float) (Math.tanh(driven * drive) / Math.tanh(drive));
                } else {
                    driven = softLimit(driven);
                }

                // Stage 5A: Outdoor ground/terrain echo (135 ms + 225 ms).
                int tap1 = (this.echoCursor - 6_480 + this.echoLine.length) % this.echoLine.length;
                int tap2 = (this.echoCursor - 10_800 + this.echoLine.length) % this.echoLine.length;
                float delayed = 0.62F * this.echoLine[tap1] + 0.38F * this.echoLine[tap2];
                this.echoLpState += 0.14F * (delayed - this.echoLpState);
                this.echoLine[this.echoCursor] = driven + this.echoLpState * 0.28F;
                this.echoCursor = (this.echoCursor + 1) % this.echoLine.length;

                // Stage 5B: Short indoor building / Chinook metallic cabin early reflections + reverb.
                float r1 = this.roomLine[(this.roomCursor - rTap1) & roomMask];
                float r2 = this.roomLine[(this.roomCursor - rTap2) & roomMask];
                float r3 = this.roomLine[(this.roomCursor - rTap3) & roomMask];
                float r4 = this.roomLine[(this.roomCursor - rTap4) & roomMask];
                float roomTap = 0.36F * r1 + 0.28F * r2 + 0.21F * r3 + 0.15F * r4;
                this.roomLpState += roomBright * (roomTap - this.roomLpState);
                this.roomLine[this.roomCursor] = driven + this.roomLpState * roomFeedback;
                this.roomCursor = (this.roomCursor + 1) & roomMask;

                float dryScale = Math.max(0.55F, 1.0F - echoWet * 0.30F - roomWet * 0.25F);
                float out = driven * dryScale + this.echoLpState * echoWet + this.roomLpState * roomWet;
                out = Mth.clamp(out, -0.98F, 0.98F);
                sumSq += out * out;
                buf.putShort((short) Math.round(out * 32767.0F));
            }
        }
        this.lastRms = (float) Math.sqrt(sumSq / samples);
        buf.flip();
        return buf;
    }

    /** Transparent below 0.72, smoothly saturating toward +/-0.97 above so loud music never clips harshly. */
    private static float softLimit(float x) {
        float ax = Math.abs(x);
        if (ax <= 0.72F) {
            return x;
        }
        float excess = (ax - 0.72F) / 0.26F;
        float limited = 0.72F + 0.26F * (float) Math.tanh(excess);
        return x >= 0.0F ? limited : -limited;
    }

    private void recalcFilters() {
        // 1. High-pass Butterworth (Q = 0.7071).
        double fhp = Mth.clamp(this.smoothedHighPassHz, 20.0F, 1_500.0F);
        double wHp = 2.0D * Math.PI * fhp / SAMPLE_RATE;
        double cosHp = Math.cos(wHp);
        double alphaHp = Math.sin(wHp) / Math.sqrt(2.0D);
        double a0Hp = 1.0D + alphaHp;
        this.hpB0 = ((1.0D + cosHp) * 0.5D) / a0Hp;
        this.hpB1 = -(1.0D + cosHp) / a0Hp;
        this.hpB2 = this.hpB0;
        this.hpA1 = (-2.0D * cosHp) / a0Hp;
        this.hpA2 = (1.0D - alphaHp) / a0Hp;

        // 2. Peaking EQ @ 1500 Hz (Q = 1.15) for PA horn presence.
        double gainDb = Mth.clamp(this.smoothedPaPeakDb, -6.0F, 9.0F);
        double aGain = Math.pow(10.0D, gainDb / 40.0D);
        double wPk = 2.0D * Math.PI * 1_500.0D / SAMPLE_RATE;
        double cosPk = Math.cos(wPk);
        double alphaPk = Math.sin(wPk) / (2.0D * 1.15D);
        double a0Pk = 1.0D + alphaPk / aGain;
        this.pkB0 = (1.0D + alphaPk * aGain) / a0Pk;
        this.pkB1 = (-2.0D * cosPk) / a0Pk;
        this.pkB2 = (1.0D - alphaPk * aGain) / a0Pk;
        this.pkA1 = this.pkB1;
        this.pkA2 = (1.0D - alphaPk / aGain) / a0Pk;

        // 3. Low-pass Butterworth (Q = 0.7071).
        double flp = Mth.clamp(this.smoothedLowPassHz, 200.0F, SAMPLE_RATE * 0.45F);
        double wLp = 2.0D * Math.PI * flp / SAMPLE_RATE;
        double cosLp = Math.cos(wLp);
        double alphaLp = Math.sin(wLp) / Math.sqrt(2.0D);
        double a0Lp = 1.0D + alphaLp;
        this.lpB0 = ((1.0D - cosLp) * 0.5D) / a0Lp;
        this.lpB1 = (1.0D - cosLp) / a0Lp;
        this.lpB2 = this.lpB0;
        this.lpA1 = (-2.0D * cosLp) / a0Lp;
        this.lpA2 = (1.0D - alphaLp) / a0Lp;
    }

    public synchronized boolean isClosed() {
        return this.closed;
    }

    @Override
    public synchronized void close() {
        this.closed = true;
    }
}
