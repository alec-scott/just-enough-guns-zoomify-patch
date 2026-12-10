package ttv.migami.jeg.vehicle.client.audio;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.Nullable;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.radio.RadioClientAudioPayload;
import ttv.migami.jeg.vehicle.radio.RadioStatePayload;
import ttv.migami.jeg.vehicle.radio.VehicleRadioManager;

/**
 * Coordinates live desktop {@code Spotify.exe} broadcasting from this client to a vehicle radio:
 * <ul>
 *     <li>All blocking Windows COM audio routing and teardown runs on a single sequential background executor
 *     ({@code jeg-spotify-lifecycle}) so starting, stopping, or leaving a world never stalls the game main thread.</li>
 *     <li>Verifies (read-only) via {@link SpotifyAudioRouter} whether all active {@code Spotify.exe} render
 *     sessions are user-routed to a silent non-default virtual cable distinct from Minecraft's output before
 *     enabling local 3D vehicle radio playback; never alters Windows per-app audio settings or pauses Spotify on stop.</li>
 *     <li>Captures Spotify's unmuted audio via {@link SpotifyWasapiCapture} (WASAPI Process Loopback) and queries
 *     track info / sends Play-Pause-Skip via {@link SpotifyMediaBridge} (pure-FFM WinRT GSMTC, zero PowerShell).</li>
 *     <li>Checks exact broadcaster UUID ownership on server state updates so two players never fight over a vehicle.</li>
 * </ul>
 */
public final class SpotifyClientStreamer {
    private static final int HEARTBEAT_INTERVAL_TICKS = 15;
    private static final int ROUTE_REFRESH_TICKS = 20;
    private static final long NOTICE_DURATION_MS = 5_000L;
    private static final long STATE_TAKEOVER_GRACE_MS = 1_500L;

    /** Sequential background worker for read-only Windows audio verification & handle teardown (never blocks render/tick thread). */
    private static final ExecutorService LIFECYCLE = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "jeg-spotify-lifecycle");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean ISOLATION_CHECK_IN_FLIGHT = new AtomicBoolean(false);

    private static volatile int activeVehicleId = -1;
    private static volatile int generation = 1;
    private static volatile long startedAtMs;
    @Nullable
    private static volatile Vec3 lastKnownVehiclePos;
    private static int ticksSinceUpload;
    private static int ticksSinceRouteRefresh;
    private static volatile float smoothedSignal;
    private static volatile boolean inGameAudioActive;
    @Nullable
    private static volatile SpotifyWasapiCapture capture;
    @Nullable
    private static volatile SpotifyMediaBridge mediaBridge;

    private static volatile String noticeText = "";
    private static volatile long noticeUntilMs;

    private SpotifyClientStreamer() {}

    /** Starts or stops live Spotify app streaming on {@code vehicleId}. Non-blocking on the main thread. */
    public static synchronized boolean toggle(int vehicleId) {
        if (activeVehicleId == vehicleId && capture != null) {
            stop(true);
            return false;
        }
        return start(vehicleId);
    }

    /** Attempts to attach to {@code Spotify.exe} and broadcast to {@code vehicleId}. Non-blocking on main thread. */
    public static synchronized boolean start(int vehicleId) {
        // Seamless vehicle-to-vehicle switch: hand off the previous vehicle's current Spotify song to the server
        // so it finishes playing independently while we move live Spotify onto the new vehicle without pausing!
        if (activeVehicleId >= 0 && activeVehicleId != vehicleId && capture != null) {
            int prevId = activeVehicleId;
            int prevGen = generation;
            SpotifyMediaBridge.MediaSnapshot snap = liveSnapshot();
            if (ClientPlayNetworking.canSend(RadioClientAudioPayload.TYPE)) {
                if (snap.found() && snap.playing() && !snap.title().isBlank()) {
                    ClientPlayNetworking.send(RadioClientAudioPayload.handoff(
                            prevId, prevGen, snap.title(), snap.artist(),
                            snap.estimatedPositionMs(), snap.durationMs()));
                } else {
                    ClientPlayNetworking.send(RadioClientAudioPayload.stop(prevId, prevGen));
                }
            }
            VehicleRadioAudio.stopLocalPlayback(prevId);

            final int myGen = ++generation;
            activeVehicleId = vehicleId;
            startedAtMs = System.currentTimeMillis();
            lastKnownVehiclePos = null;
            ticksSinceUpload = HEARTBEAT_INTERVAL_TICKS;
            noticeText = "";
            VehicleRadioAudio.stopLocalPlayback(vehicleId);

            if (ClientPlayNetworking.canSend(RadioClientAudioPayload.TYPE)) {
                boolean playing = snap.found() ? snap.playing() : capture.isAudioFlowing();
                String title = snap.found() && !snap.title().isBlank() ? snap.title() : "Spotify App";
                String artist = snap.found() ? snap.artist() : "";
                ClientPlayNetworking.send(new RadioClientAudioPayload(
                        vehicleId, myGen, true, playing, title, artist,
                        snap.found() ? snap.estimatedPositionMs() : 0L,
                        snap.found() ? snap.durationMs() : 0L,
                        List.of()
                ));
            }
            return true;
        }
        if (activeVehicleId >= 0) {
            stop(true);
        }
        if (!SpotifyWasapiCapture.isWindows()) {
            setNotice("Spotify App streaming requires Windows 10/11");
            return false;
        }
        if (SpotifyWasapiCapture.findSpotifyRootPid() < 0L) {
            setNotice("Open Spotify on your PC first");
            return false;
        }
        String[] err = new String[1];
        SpotifyWasapiCapture cap = SpotifyWasapiCapture.tryStart(msg -> err[0] = msg);
        if (cap == null) {
            setNotice(err[0] != null ? err[0] : "Spotify app unavailable");
            return false;
        }

        final int myGen = ++generation;
        activeVehicleId = vehicleId;
        startedAtMs = System.currentTimeMillis();
        lastKnownVehiclePos = null;
        ticksSinceUpload = HEARTBEAT_INTERVAL_TICKS;
        ticksSinceRouteRefresh = 0;
        smoothedSignal = 0.0F;
        inGameAudioActive = false;
        capture = cap;
        mediaBridge = new SpotifyMediaBridge();
        noticeText = "";

        // Immediately clear any prior local RadioSound on this vehicle so zero double audio occurs.
        VehicleRadioAudio.stopLocalPlayback(vehicleId);

        // Verify read-only whether Spotify.exe is already user-routed to a silent virtual cable distinct from Minecraft.
        LIFECYCLE.execute(() -> {
            if (generation != myGen || activeVehicleId != vehicleId) return;
            boolean isolated = SpotifyAudioRouter.isolateSpotifyOutput();
            if (generation != myGen || activeVehicleId != vehicleId) {
                SpotifyAudioRouter.restoreSpotifyOutput();
                return;
            }
            inGameAudioActive = isolated;
        });

        // Claim the vehicle radio on the server immediately with an opening packet.
        if (ClientPlayNetworking.canSend(RadioClientAudioPayload.TYPE)) {
            ClientPlayNetworking.send(new RadioClientAudioPayload(
                    vehicleId, myGen, true, true, "Spotify App", "", 0L, 0L, List.of()
            ));
        }
        return true;
    }

    /**
     * Stops live Spotify app streaming immediately without blocking the Minecraft main thread.
     * Never pauses Spotify or modifies Windows audio routing; COM handle teardown runs sequentially on {@link #LIFECYCLE}.
     */
    public static synchronized void stop(boolean notifyServer) {
        int prevId = activeVehicleId;
        int prevGen = generation;
        generation++;
        activeVehicleId = -1;
        lastKnownVehiclePos = null;
        boolean wasIsolated = inGameAudioActive || SpotifyAudioRouter.isSpotifyIsolated();
        inGameAudioActive = false;
        smoothedSignal = 0.0F;

        SpotifyWasapiCapture oldCapture = capture;
        SpotifyMediaBridge oldBridge = mediaBridge;
        capture = null;
        mediaBridge = null;

        if (oldCapture != null) oldCapture.requestStop();
        if (oldBridge != null) oldBridge.requestStop();
        SpotifyAudioRouter.restoreSpotifyOutput();

        if (prevId >= 0) {
            VehicleRadioAudio.stopLocalPlayback(prevId);
        }
        if (notifyServer && prevId >= 0 && ClientPlayNetworking.canSend(RadioClientAudioPayload.TYPE)) {
            ClientPlayNetworking.send(RadioClientAudioPayload.stop(prevId, prevGen));
        }

        if (oldCapture != null || oldBridge != null || wasIsolated) {
            LIFECYCLE.execute(() -> {
                if (oldCapture != null) oldCapture.close();
                if (oldBridge != null) oldBridge.close();
                SpotifyAudioRouter.restoreSpotifyOutput();
            });
        }
    }

    /** For game tests: waits briefly for any queued background start/stop routing task to settle. */
    public static void awaitLifecycleIdle() {
        try {
            LIFECYCLE.submit(() -> {}).get(3L, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    /** Whether this client is actively broadcasting its local Spotify app to {@code vehicleId}. */
    public static boolean isBroadcastingVehicle(int vehicleId) {
        return vehicleId >= 0 && activeVehicleId == vehicleId && capture != null;
    }

    /** Whether this client is broadcasting its local Spotify app to any vehicle. */
    public static boolean isBroadcasting() {
        return activeVehicleId >= 0 && capture != null;
    }

    /**
     * Whether {@code Spotify.exe} is silently isolated from the user's speakers so music is played locally
     * through Minecraft's 3D vehicle radio (with zero double audio).
     */
    public static boolean isInGameAudioActive() {
        return inGameAudioActive && activeVehicleId >= 0 && capture != null;
    }

    /** Friendly name of the silent sink isolating Spotify, or empty string. */
    public static String isolatedSinkName() {
        return SpotifyAudioRouter.activeSinkName();
    }

    /** Most recent read-only Core Audio isolation evaluation. */
    public static SpotifyAudioRouter.IsolationDecision isolationDecision() {
        return SpotifyAudioRouter.lastDecision();
    }

    /** Live smoothed signal level (0..1) from {@code Spotify.exe} for the radio UI level meter. */
    public static float signalLevel() {
        return smoothedSignal;
    }

    /** Live media snapshot from Windows GSMTC (or empty when not broadcasting). */
    public static SpotifyMediaBridge.MediaSnapshot liveSnapshot() {
        SpotifyMediaBridge bridge = mediaBridge;
        return bridge == null ? SpotifyMediaBridge.MediaSnapshot.EMPTY : bridge.snapshot();
    }

    /** Recent transient error/status notice for the UI, or empty string if expired. */
    public static String lastNotice() {
        if (noticeText.isEmpty() || System.currentTimeMillis() > noticeUntilMs) {
            return "";
        }
        return noticeText;
    }

    public static void togglePlayPause() {
        SpotifyMediaBridge bridge = mediaBridge;
        if (bridge != null) bridge.togglePlayPause();
    }

    public static void nextTrack() {
        SpotifyMediaBridge bridge = mediaBridge;
        if (bridge != null) bridge.nextTrack();
    }

    public static void previousTrack() {
        SpotifyMediaBridge bridge = mediaBridge;
        if (bridge != null) bridge.previousTrack();
    }

    /**
     * Called when a server {@link RadioStatePayload} arrives: stops our capture immediately if another player
     * already owns this vehicle's live stream, or if the radio was stopped/replaced after our startup grace window.
     */
    public static synchronized void onServerState(RadioStatePayload payload) {
        if (activeVehicleId != payload.entityId() || capture == null) return;
        Minecraft mc = Minecraft.getInstance();
        String mySource = mc.player == null ? "" : VehicleRadioManager.liveSpotifySourceFor(mc.player.getUUID());
        boolean ownedBySomeoneElse = payload.active()
                && VehicleRadioManager.isLiveSpotifySource(payload.sourceUrl())
                && !mySource.equals(payload.sourceUrl());
        if (ownedBySomeoneElse) {
            setNotice("In use by " + (payload.playlistName().isBlank() ? "another player" : payload.playlistName()));
            stop(false);
            return;
        }
        if (System.currentTimeMillis() - startedAtMs < STATE_TAKEOVER_GRACE_MS) return;
        if (!payload.active() || !mySource.equals(payload.sourceUrl())) {
            stop(false);
        }
    }

    /** Called once per client tick (20 Hz) from {@link VehicleRadioAudio#tick(Minecraft)}. */
    public static synchronized void tick(Minecraft mc) {
        SpotifyWasapiCapture cap = capture;
        int vid = activeVehicleId;
        if (vid < 0 || cap == null) {
            smoothedSignal = 0.0F;
            return;
        }
        if (mc.level == null || mc.player == null || mc.getConnection() == null) {
            stop(false);
            return;
        }
        Entity tracked = mc.level.getEntity(vid);
        if (tracked instanceof VehicleEntity v) {
            if (v.isRemoved() || !v.isAlive() || v.isWrecked()) {
                stop(true);
                return;
            }
            lastKnownVehiclePos = v.position();
        } else if (lastKnownVehiclePos != null && mc.player.position().distanceToSqr(lastKnownVehiclePos) < 128.0D * 128.0D) {
            // Vehicle disappeared while within tracking range (exploded / crashed / discarded).
            stop(true);
            return;
        }
        String failure = cap.failureReason();
        if (failure != null) {
            setNotice(failure);
            stop(true);
            return;
        }

        ticksSinceRouteRefresh++;
        if (ticksSinceRouteRefresh >= ROUTE_REFRESH_TICKS) {
            ticksSinceRouteRefresh = 0;
            if (ISOLATION_CHECK_IN_FLIGHT.compareAndSet(false, true)) {
                final int myGen = generation;
                LIFECYCLE.execute(() -> {
                    try {
                        if (generation != myGen || activeVehicleId != vid) return;
                        boolean isolated = SpotifyAudioRouter.refreshSpotifyIsolation();
                        if (generation != myGen || activeVehicleId != vid) {
                            SpotifyAudioRouter.restoreSpotifyOutput();
                            return;
                        }
                        inGameAudioActive = isolated;
                    } finally {
                        ISOLATION_CHECK_IN_FLIGHT.set(false);
                    }
                });
            }
        }
        if (!inGameAudioActive) {
            // Keep local Minecraft radio muted whenever Spotify is not verified isolated on a silent cable.
            VehicleRadioAudio.stopLocalPlayback(vid);
        }

        float targetLevel = Mth.clamp(cap.signalRms() * 3.2F, 0.0F, 1.0F);
        smoothedSignal = Mth.lerp(targetLevel > smoothedSignal ? 0.45F : 0.20F, smoothedSignal, targetLevel);

        List<byte[]> frames = cap.drainOpusFrames(RadioClientAudioPayload.MAX_FRAMES_PER_PACKET);

        // When Spotify is silently isolated, feed captured Opus frames into our local 3D Minecraft radio
        // strictly at the vehicle's real position (NEVER fallback to mc.player.position() when far away!).
        if (inGameAudioActive && !frames.isEmpty()) {
            RadioStatePayload state = VehicleRadioAudio.stateFor(vid);
            Entity entity = mc.level.getEntity(vid);
            VehicleEntity vehicle = entity instanceof VehicleEntity v && !v.isRemoved() && v.isAlive() && !v.isWrecked() ? v : null;
            Vec3 pos = vehicle != null ? vehicle.position() : lastKnownVehiclePos;
            boolean pa = state != null ? state.paMode() : (vehicle != null && vehicle.radioPaMode());
            double maxRange = VehicleRadioManager.maxAudibleRange(pa);
            boolean aboard = (mc.player.getRootVehicle() instanceof VehicleEntity rv && rv.getId() == vid)
                    || ttv.migami.jeg.vehicle.cabin.CabinClient.aboardVehicle() == vid;
            if (pos == null || (!aboard && mc.player.position().distanceToSqr(pos) > maxRange * maxRange)) {
                VehicleRadioAudio.stopLocalPlayback(vid);
            } else {
                Vec3 vel = vehicle != null ? vehicle.getDeltaMovement() : Vec3.ZERO;
                float vol = state != null ? state.volume() : (vehicle != null ? vehicle.radioVolume() : 0.85F);
                boolean enclosed = vehicle != null && VehicleRadioManager.isEnclosedCab(vehicle);
                float extLoudness = VehicleRadioManager.externalLoudness(vol, pa, enclosed);
                VehicleRadioAudio.onLocalSpotifyFrames(
                        vid, generation, pos, vel, vol, extLoudness, pa, enclosed, frames
                );
            }
        }

        ticksSinceUpload++;
        if (frames.isEmpty() && ticksSinceUpload < HEARTBEAT_INTERVAL_TICKS) {
            return;
        }
        ticksSinceUpload = 0;

        SpotifyMediaBridge.MediaSnapshot snap = liveSnapshot();
        boolean playing = snap.found() ? snap.playing() : cap.isAudioFlowing();
        String title = snap.found() && !snap.title().isBlank() ? snap.title()
                : (playing ? "Spotify App" : "Spotify (Paused)");
        String artist = snap.found() ? snap.artist() : "";
        long posMs = snap.found() ? snap.estimatedPositionMs() : 0L;
        long durMs = snap.found() ? snap.durationMs() : 0L;

        if (ClientPlayNetworking.canSend(RadioClientAudioPayload.TYPE)) {
            ClientPlayNetworking.send(new RadioClientAudioPayload(
                    vid, generation, true, playing,
                    title, artist, posMs, durMs, frames
            ));
        }
    }

    private static void setNotice(String message) {
        noticeText = message == null ? "" : message;
        noticeUntilMs = System.currentTimeMillis() + NOTICE_DURATION_MS;
    }
}
