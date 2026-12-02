package ttv.migami.jeg.vehicle.radio;

import com.sedmelluq.discord.lavaplayer.format.StandardAudioDataFormats;
import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayer;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.player.DefaultAudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.player.event.AudioEventAdapter;
import com.sedmelluq.discord.lavaplayer.source.bandcamp.BandcampAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.source.http.HttpAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.source.soundcloud.SoundCloudAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.tools.http.ExtendedHttpClientBuilder;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackEndReason;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import com.sedmelluq.discord.lavaplayer.track.playback.AudioFrame;
import dev.lavalink.youtube.YoutubeAudioSourceManager;
import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusEncoder;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.annotation.Nullable;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.GroundVehicleSounds;

/**
 * Server-side vehicle radio streamer.
 * <p>
 * Accepts Spotify track/album/playlist URLs, YouTube / YouTube Music video &amp; playlist URLs, SoundCloud / Bandcamp /
 * direct HTTP audio streams on the public internet, plain search queries, and an offline {@code jeg:test_*} scheme for
 * deterministic game tests. Streams 48 kHz Opus frames lazily on async workers (zero files downloaded to disk, zero
 * blocking on the Minecraft server tick thread) and broadcasts batched 20 ms frames to every player within hearing
 * range of the vehicle.
 * <p>
 * A session exists only while its radio is playing, paused or loading; a radio that finishes, fails or is stopped
 * gives its slot back on the next tick, and settings changed on a silent radio are stored on the vehicle alone.
 */
public final class VehicleRadioManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-radio");
    private static final double CAB_MAX_RANGE = 128.0D;
    private static final int MAX_QUEUE_SIZE = 200;
    /**
     * Most 20 ms frames sent in one tick. Real time needs 2.5 per tick at 20 TPS; the rest lets a lagging server catch
     * up (12 frames keeps up down to ~4 TPS). Must not exceed {@link RadioAudioFramePayload#MAX_FRAMES}.
     */
    private static final int MAX_FRAMES_PER_PACKET = 12;
    /** Tracks that may fail in a row before the radio gives up instead of hammering the search sources. */
    private static final int MAX_CONSECUTIVE_FAILURES = 8;
    private static final long MIN_ACTION_MS = 50L;
    private static final long MIN_SKIP_MS = 250L;
    private static final long MIN_LOAD_MS = 2_000L;
    private static final long YTDLP_RECHECK_MS = 5L * 60_000L;

    private static final Map<UUID, RadioSession> SESSIONS = new ConcurrentHashMap<>();
    private static final Map<String, String> RESOLVED_TRACK_CACHE = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_ACTION_MS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_SKIP_MS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_LOAD_MS = new ConcurrentHashMap<>();
    private static volatile AudioPlayerManager playerManager;
    private static volatile ExecutorService resolverExecutor;
    private static volatile boolean preferYtDlpForYoutube;
    private static volatile String cachedYtDlpExecutable;
    private static volatile String failedYtDlpExecutable;
    private static volatile long failedYtDlpAtMs;

    private VehicleRadioManager() {}

    private static synchronized AudioPlayerManager ensurePlayerManager() {
        if (playerManager == null) {
            DefaultAudioPlayerManager manager = new DefaultAudioPlayerManager();
            manager.getConfiguration().setOutputFormat(StandardAudioDataFormats.DISCORD_OPUS);
            manager.getConfiguration().setFrameBufferFactory(com.sedmelluq.discord.lavaplayer.track.playback.NonAllocatingAudioFrameBuffer::new);
            YoutubeAudioSourceManager youtube = new YoutubeAudioSourceManager(true,
                    new dev.lavalink.youtube.clients.Music(),
                    new dev.lavalink.youtube.clients.Tv(),
                    new dev.lavalink.youtube.clients.Ios(),
                    new dev.lavalink.youtube.clients.AndroidVr(),
                    new dev.lavalink.youtube.clients.Android(),
                    new dev.lavalink.youtube.clients.TvHtml5Simply(),
                    new dev.lavalink.youtube.clients.MWeb(),
                    new dev.lavalink.youtube.clients.Web(),
                    new dev.lavalink.youtube.clients.WebEmbedded());
            youtube.setPlaylistPageCount(3);
            String oauthToken = Config.VEHICLE_RADIO_YOUTUBE_OAUTH_TOKEN.get().trim();
            if (!oauthToken.isEmpty()) {
                youtube.useOauth2(oauthToken, true);
            }
            manager.registerSourceManager(youtube);
            manager.registerSourceManager(SoundCloudAudioSourceManager.createDefault());
            manager.registerSourceManager(new BandcampAudioSourceManager());
            HttpAudioSourceManager http = new HttpAudioSourceManager();
            http.configureBuilder(b -> {
                b.setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
                // Direct links come from players: every connection (redirects included) must dial a public address.
                if (b instanceof ExtendedHttpClientBuilder ext) {
                    ext.setPlainConnectionSocketFactory(PublicAddressGuard.plainFactory());
                    ext.setSslConnectionSocketFactory(PublicAddressGuard.sslFactory());
                } else {
                    LOGGER.warn("Vehicle radio could not guard direct-link connections ({}); links are only pre-checked",
                            b.getClass().getName());
                }
            });
            manager.registerSourceManager(http);
            playerManager = manager;
        }
        if (resolverExecutor == null || resolverExecutor.isShutdown()) {
            resolverExecutor = Executors.newFixedThreadPool(3, r -> {
                Thread t = new Thread(r, "jeg-vehicle-radio-resolver");
                t.setDaemon(true);
                return t;
            });
        }
        return playerManager;
    }

    public static void shutdown() {
        for (RadioSession session : SESSIONS.values()) {
            session.destroy();
        }
        SESSIONS.clear();
        RESOLVED_TRACK_CACHE.clear();
        LAST_ACTION_MS.clear();
        LAST_SKIP_MS.clear();
        LAST_LOAD_MS.clear();
        if (resolverExecutor != null) {
            resolverExecutor.shutdownNow();
            resolverExecutor = null;
        }
        if (playerManager != null) {
            try {
                playerManager.shutdown();
            } catch (Exception ignored) {
            }
            playerManager = null;
        }
    }

    /** Radios currently playing, paused or loading (each holds one of the server's {@code maxActiveRadios} slots). */
    public static int activeSessionCount() {
        return SESSIONS.size();
    }

    /** Whether this vehicle's radio currently holds a slot. */
    public static boolean hasSession(VehicleEntity vehicle) {
        return SESSIONS.containsKey(vehicle.getUUID());
    }

    /**
     * Test hook: loads a direct link through the radio's own LavaPlayer, skipping the pre-check, so a test can see the
     * connection-level guard refuse a private address. Returns "loaded", "no matches" or "failed: <reasons>".
     */
    public static String probeDirectLinkForTest(String url) throws Exception {
        CompletableFuture<String> result = new CompletableFuture<>();
        ensurePlayerManager().loadItem(url, new AudioLoadResultHandler() {
            @Override public void trackLoaded(AudioTrack track) { result.complete("loaded"); }
            @Override public void playlistLoaded(AudioPlaylist playlist) { result.complete("loaded"); }
            @Override public void noMatches() { result.complete("no matches"); }
            @Override public void loadFailed(FriendlyException exception) {
                StringBuilder reasons = new StringBuilder("failed:");
                for (Throwable t = exception; t != null; t = t.getCause()) {
                    reasons.append(' ').append(t.getMessage());
                }
                result.complete(reasons.toString());
            }
        });
        return result.get(20, TimeUnit.SECONDS);
    }

    /** True (and the action is dropped) when this player sent the same kind of action less than {@code minMs} ago. */
    private static boolean throttled(Map<UUID, Long> last, ServerPlayer player, long minMs) {
        long now = System.currentTimeMillis();
        Long previous = last.get(player.getUUID());
        if (previous != null && now - previous < minMs) {
            return true;
        }
        last.put(player.getUUID(), now);
        return false;
    }

    public static void handleAction(ServerPlayer player, RadioActionPayload payload) {
        if (!Config.VEHICLE_RADIO_ENABLED.get()) {
            return;
        }
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = level.getEntity(payload.entityId());
        if (!(entity instanceof VehicleEntity vehicle) || vehicle.isWrecked() || !vehicle.isAlive()) {
            sendState(player, deadState(payload.entityId()));
            return;
        }
        // Only occupants (driver, gunner, passenger, or CH-47 walk-in cabin crew) or someone standing right beside it
        // may see or control the radio.
        boolean aboard = isPlayerAboard(player, vehicle);
        boolean near = player.distanceToSqr(vehicle) <= 10.0D * 10.0D;
        if (!aboard && !near) {
            return;
        }
        RadioActionPayload.Action action = payload.action();
        RadioSession session = SESSIONS.get(vehicle.getUUID());
        if (action == RadioActionPayload.Action.REQUEST_STATE) {
            sendState(player, buildState(vehicle, session, true));
            return;
        }
        if (throttled(LAST_ACTION_MS, player, MIN_ACTION_MS)) {
            return;
        }
        if (action == RadioActionPayload.Action.STOP) {
            if (session != null) {
                SESSIONS.remove(vehicle.getUUID());
                session.destroy();
                broadcastState(level, vehicle, null, true);
            }
            return;
        }

        if (session == null) {
            // A silent radio: settings live on the vehicle alone, and only playing something takes a slot.
            switch (action) {
                case SET_VOLUME -> {
                    vehicle.setRadioSettings(vehicle.radioSourceUrl(), Mth.clamp(payload.value(), 0.0F, 1.0F),
                            vehicle.radioShuffle(), vehicle.radioRepeatMode(), vehicle.radioPaMode());
                    broadcastState(level, vehicle, null, false);
                    return;
                }
                case TOGGLE_PA -> {
                    vehicle.setRadioSettings(vehicle.radioSourceUrl(), vehicle.radioVolume(),
                            vehicle.radioShuffle(), vehicle.radioRepeatMode(), !vehicle.radioPaMode());
                    broadcastState(level, vehicle, null, false);
                    return;
                }
                case TOGGLE_SHUFFLE -> {
                    vehicle.setRadioSettings(vehicle.radioSourceUrl(), vehicle.radioVolume(),
                            !vehicle.radioShuffle(), vehicle.radioRepeatMode(), vehicle.radioPaMode());
                    broadcastState(level, vehicle, null, false);
                    return;
                }
                case CYCLE_REPEAT -> {
                    vehicle.setRadioSettings(vehicle.radioSourceUrl(), vehicle.radioVolume(),
                            vehicle.radioShuffle(), vehicle.radioRepeatMode() + 1, vehicle.radioPaMode());
                    broadcastState(level, vehicle, null, false);
                    return;
                }
                case LOAD_URL, PLAY_PAUSE -> {
                    String input = action == RadioActionPayload.Action.LOAD_URL ? payload.text().trim() : vehicle.radioSourceUrl();
                    if (input.isEmpty() || throttled(LAST_LOAD_MS, player, MIN_LOAD_MS)) {
                        return;
                    }
                    int maxActive = Config.VEHICLE_RADIO_MAX_ACTIVE.get();
                    if (SESSIONS.size() >= maxActive) {
                        sendState(player, new RadioStatePayload(
                                vehicle.getId(), false, false, false, vehicle.radioShuffle(), vehicle.radioRepeatMode(),
                                vehicle.radioPaMode(), vehicle.radioVolume(), vehicle.radioSourceUrl(), "",
                                "Server limit reached (" + maxActive + " active radios)", -1, "", "", 0L, 0L, 0, false, List.of()));
                        return;
                    }
                    RadioSession created = new RadioSession(level.dimension(), vehicle.getUUID(), vehicle.getId());
                    created.volume = vehicle.radioVolume();
                    created.shuffle = vehicle.radioShuffle();
                    created.repeatMode = vehicle.radioRepeatMode();
                    created.paMode = vehicle.radioPaMode();
                    SESSIONS.put(vehicle.getUUID(), created);
                    vehicle.setRadioSettings(input, created.volume, created.shuffle, created.repeatMode, created.paMode);
                    created.loadInput(input, level.getServer());
                    broadcastState(level, vehicle, created, true);
                    return;
                }
                default -> {
                    return;
                }
            }
        }

        switch (action) {
            case LOAD_URL -> {
                String url = payload.text().trim();
                if (url.isEmpty() || throttled(LAST_LOAD_MS, player, MIN_LOAD_MS)) return;
                vehicle.setRadioSettings(url, session.volume, session.shuffle, session.repeatMode, session.paMode);
                session.loadInput(url, level.getServer());
                broadcastState(level, vehicle, session, true);
            }
            case PLAY_PAUSE -> {
                if (session.isLiveBroadcast()) {
                    // Never reload the vehicle's saved URL over an active live Spotify broadcast;
                    // the broadcaster controls Spotify playback directly from their client.
                    return;
                }
                if (session.queueEmpty() && !vehicle.radioSourceUrl().isBlank()) {
                    if (throttled(LAST_LOAD_MS, player, MIN_LOAD_MS)) return;
                    session.loadInput(vehicle.radioSourceUrl(), level.getServer());
                } else {
                    session.togglePause();
                }
                broadcastState(level, vehicle, session, false);
            }
            case SKIP_NEXT, SKIP_PREV -> {
                if (session.isLiveBroadcast()) return;
                if (throttled(LAST_SKIP_MS, player, MIN_SKIP_MS)) return;
                session.skip(action == RadioActionPayload.Action.SKIP_NEXT ? +1 : -1, level.getServer());
                broadcastState(level, vehicle, session, false);
            }
            case JUMP_INDEX -> {
                if (session.isLiveBroadcast()) return;
                if (throttled(LAST_SKIP_MS, player, MIN_SKIP_MS)) return;
                session.jumpToOriginalIndex(payload.index(), level.getServer());
                broadcastState(level, vehicle, session, false);
            }
            case TOGGLE_SHUFFLE -> {
                session.toggleShuffle();
                session.saveSettingsTo(vehicle);
                broadcastState(level, vehicle, session, true);
            }
            case CYCLE_REPEAT -> {
                session.cycleRepeat();
                session.saveSettingsTo(vehicle);
                broadcastState(level, vehicle, session, false);
            }
            case SET_VOLUME -> {
                session.setVolume(payload.value());
                session.saveSettingsTo(vehicle);
                broadcastState(level, vehicle, session, false);
            }
            case TOGGLE_PA -> {
                session.togglePa();
                session.saveSettingsTo(vehicle);
                broadcastState(level, vehicle, session, false);
            }
            default -> {}
        }
    }

    /** Programmatic helper for server-side tests and commands. */
    public static void loadForVehicle(ServerLevel level, VehicleEntity vehicle, String input, boolean paMode) {
        RadioSession session = SESSIONS.computeIfAbsent(vehicle.getUUID(),
                uuid -> new RadioSession(level.dimension(), uuid, vehicle.getId()));
        synchronized (session) {
            session.paMode = paMode;
            session.volume = vehicle.radioVolume();
            session.shuffle = vehicle.radioShuffle();
            session.repeatMode = vehicle.radioRepeatMode();
        }
        vehicle.setRadioSettings(input, session.volume, session.shuffle, session.repeatMode, paMode);
        session.loadInput(input, level.getServer());
        broadcastState(level, vehicle, session, true);
    }

    /** Stops and removes any active radio session bound to a wrecked or removed vehicle. */
    public static void stopVehicle(ServerLevel level, VehicleEntity vehicle) {
        RadioSession removed = SESSIONS.remove(vehicle.getUUID());
        if (removed != null) {
            removed.destroy();
            broadcastState(level, vehicle, null, true);
        }
    }

    /** Stops any live client-app broadcast owned by a disconnecting player. */
    public static void onPlayerDisconnect(ServerPlayer player) {
        UUID uuid = player.getUUID();
        MinecraftServer server = player.level() instanceof ServerLevel sl ? sl.getServer() : null;
        for (Map.Entry<UUID, RadioSession> entry : SESSIONS.entrySet()) {
            RadioSession session = entry.getValue();
            if (!session.isLiveBroadcaster(uuid)) continue;
            SESSIONS.remove(entry.getKey());
            session.destroy();
            if (server != null) {
                ServerLevel level = server.getLevel(session.dimension);
                if (level != null && level.getEntity(session.vehicleUuid) instanceof VehicleEntity vehicle) {
                    broadcastState(level, vehicle, null, true);
                }
            }
        }
    }

    /**
     * Handles live Opus audio frames + metadata captured from a player's local Spotify app and relays them
     * to every <em>other</em> player within hearing range of the vehicle (never back to the broadcaster,
     * preventing double audio / echo).
     */
    public static void handleClientAudio(ServerPlayer player, RadioClientAudioPayload payload) {
        if (!Config.VEHICLE_RADIO_ENABLED.get() || !Config.VEHICLE_RADIO_CLIENT_STREAM_ENABLED.get()) {
            return;
        }
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = level.getEntity(payload.entityId());
        if (!(entity instanceof VehicleEntity vehicle) || vehicle.isWrecked() || !vehicle.isAlive()) {
            sendState(player, deadState(payload.entityId()));
            return;
        }
        UUID playerUuid = player.getUUID();
        RadioSession session = SESSIONS.get(vehicle.getUUID());
        if (!payload.active()) {
            if (session != null && session.isLiveBroadcaster(playerUuid)) {
                if (payload.playing() && session.handoffLiveToServer(
                        level.getServer(), payload.title(), payload.artist(),
                        payload.positionMs(), payload.durationMs())) {
                    broadcastState(level, vehicle, session, true);
                } else {
                    SESSIONS.remove(vehicle.getUUID());
                    session.destroy();
                    broadcastState(level, vehicle, null, true);
                }
            }
            return;
        }

        boolean aboard = isPlayerAboard(player, vehicle);
        double distSq = player.distanceToSqr(vehicle);
        boolean alreadyOwner = session != null && session.isLiveBroadcaster(playerUuid);
        if (alreadyOwner) {
            // Keep checking proximity continuously against the vehicle's audible range (128m Inside, 512m PA)
            // so the broadcaster can walk around and hear their own PA speakers, but cannot stream across the map.
            // If they leave range while a song is playing, hand off the remaining song to server-side playback.
            double maxBroadcastRange = maxAudibleRange(session.paModeSnapshot());
            if (!aboard && distSq > maxBroadcastRange * maxBroadcastRange) {
                if (session.handoffLiveToServer(
                        level.getServer(), payload.title(), payload.artist(),
                        payload.positionMs(), payload.durationMs())) {
                    broadcastState(level, vehicle, session, true);
                    // Always notify the broadcaster directly even if they flew past broadcastState's range.
                    sendState(player, buildState(vehicle, session, false));
                } else {
                    SESSIONS.remove(vehicle.getUUID());
                    session.destroy();
                    broadcastState(level, vehicle, null, true);
                    sendState(player, deadState(vehicle.getId()));
                }
                return;
            }
        } else {
            // Never let a second broadcaster silently hijack an active live stream (prevents ping-ponging);
            // send the current owner state back so the second client cleanly stops.
            if (session != null && session.isLiveBroadcast()) {
                sendState(player, buildState(vehicle, session, false));
                return;
            }
            if (!aboard && distSq > 10.0D * 10.0D) {
                return;
            }
            if (session == null) {
                int maxActive = Config.VEHICLE_RADIO_MAX_ACTIVE.get();
                if (SESSIONS.size() >= maxActive) {
                    sendState(player, new RadioStatePayload(
                            vehicle.getId(), false, false, false, vehicle.radioShuffle(), vehicle.radioRepeatMode(),
                            vehicle.radioPaMode(), vehicle.radioVolume(), vehicle.radioSourceUrl(), "",
                            "Server limit reached (" + maxActive + " active radios)", -1, "", "", 0L, 0L, 0, false, List.of()));
                    return;
                }
                session = new RadioSession(level.dimension(), vehicle.getUUID(), vehicle.getId());
                session.volume = vehicle.radioVolume();
                session.shuffle = vehicle.radioShuffle();
                session.repeatMode = vehicle.radioRepeatMode();
                session.paMode = vehicle.radioPaMode();
                SESSIONS.put(vehicle.getUUID(), session);
            }
            session.startLiveBroadcast(playerUuid, player.getName().getString(), payload.generation());
            broadcastState(level, vehicle, session, true);
        }

        String safeTitle = sanitizeClientText(payload.title(), 100);
        String safeArtist = sanitizeClientText(payload.artist(), 80);
        boolean metaChanged = session.updateLiveMetadata(
                payload.generation(),
                payload.playing(),
                safeTitle,
                safeArtist,
                payload.positionMs(),
                payload.durationMs()
        );
        if (metaChanged) {
            broadcastState(level, vehicle, session, false);
        }
        if (!payload.opusFrames().isEmpty()) {
            List<byte[]> allowed = session.acceptRateLimitedFrames(payload.opusFrames());
            if (!allowed.isEmpty()) {
                session.relayLiveAudioFrames(level, vehicle, playerUuid, allowed);
            }
        }
    }

    /** Strips Minecraft § formatting sequences, control chars, and extra whitespace from untrusted client metadata. */
    static String sanitizeClientText(@Nullable String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevSpace = false;
        for (int i = 0; i < raw.length() && sb.length() < maxLen; i++) {
            char c = raw.charAt(i);
            if (c == '\u00A7') {
                // Skip § and the formatting code character that follows it.
                if (i + 1 < raw.length()) i++;
                continue;
            }
            if (c < 0x20 || c == 0x7F) {
                continue;
            }
            if (Character.isWhitespace(c)) {
                if (sb.length() > 0 && !prevSpace) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(c);
                prevSpace = false;
            }
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') end--;
        return sb.substring(0, end);
    }

    /** For game tests: returns total live frames accepted from a client app stream on this vehicle. */
    public static long liveRelayedFrames(UUID vehicleUuid) {
        RadioSession session = SESSIONS.get(vehicleUuid);
        return session == null ? 0L : session.liveRelayedFrames;
    }

    /** For game tests: returns whether a vehicle currently has a live client-app broadcaster. */
    public static boolean isLiveClientStream(UUID vehicleUuid) {
        RadioSession session = SESSIONS.get(vehicleUuid);
        return session != null && session.isLiveBroadcast();
    }

    public static void onServerTick(MinecraftServer server) {
        if (SESSIONS.isEmpty()) return;
        for (Map.Entry<UUID, RadioSession> entry : SESSIONS.entrySet()) {
            RadioSession session = entry.getValue();
            ServerLevel level = server.getLevel(session.dimension);
            if (level == null) {
                SESSIONS.remove(entry.getKey());
                session.destroy();
                continue;
            }
            Entity entity = level.getEntity(session.vehicleUuid);
            if (!(entity instanceof VehicleEntity vehicle) || !vehicle.isAlive() || vehicle.isWrecked()) {
                SESSIONS.remove(entry.getKey());
                session.destroy();
                if (entity instanceof VehicleEntity dead) {
                    broadcastState(level, dead, null, true);
                } else {
                    broadcastDeadVehicle(level, session.entityId);
                }
                continue;
            }
            session.entityId = vehicle.getId();
            if (session.isLiveTimedOut()) {
                SESSIONS.remove(entry.getKey());
                session.destroy();
                broadcastState(level, vehicle, null, true);
                continue;
            }
            if (session.isIdle()) {
                // Finished, failed or ran off the end of the queue: tell listeners why, then give the slot back.
                session.stateDirty = false;
                session.queueDirty = false;
                broadcastState(level, vehicle, session, true);
                SESSIONS.remove(entry.getKey());
                session.destroy();
                continue;
            }
            if (session.stateDirty) {
                boolean sendQueue = session.queueDirty;
                session.stateDirty = false;
                session.queueDirty = false;
                broadcastState(level, vehicle, session, sendQueue);
            }
            session.tickAndBroadcastAudio(level, vehicle);
        }
    }

    private static boolean isPlayerAboard(ServerPlayer player, VehicleEntity vehicle) {
        return player.getRootVehicle() == vehicle
                || ttv.migami.jeg.vehicle.cabin.CabinNetwork.ownerAboard(player, vehicle);
    }

    /** Whether a vehicle has a closed hull/cab whose exterior music should sound muffled when doors are shut. */
    public static boolean isEnclosedCab(VehicleEntity vehicle) {
        GroundVehicleSounds ground = vehicle.groundSounds();
        if (ground != null) {
            return ground.cab();
        }
        var seats = vehicle.vehicleData().defaults().seats();
        if (seats != null && !seats.isEmpty()) {
            for (var seat : seats) {
                if (seat.driver() || seat.index() == 0) {
                    return seat.enclosed();
                }
            }
        }
        return vehicle.vehicleData().defaults().vehicleType() == VehicleType.AIRCRAFT;
    }

    /** Audible range (blocks) and external loudness multiplier for AircraftSoundRange. */
    public static double maxAudibleRange(boolean paMode) {
        return paMode ? Math.max(128.0D, Config.VEHICLE_RADIO_PA_MAX_RANGE.get()) : CAB_MAX_RANGE;
    }

    public static float externalLoudness(float volume, boolean paMode, boolean enclosedCab) {
        if (volume <= 0.001F) return 0.0F;
        if (paMode) {
            return 1.65F * volume;
        }
        return (enclosedCab ? 0.36F : 0.62F) * volume;
    }

    private static RadioStatePayload buildState(VehicleEntity vehicle, @Nullable RadioSession session, boolean includeQueue) {
        if (session == null) {
            return new RadioStatePayload(
                    vehicle.getId(), false, false, false,
                    vehicle.radioShuffle(), vehicle.radioRepeatMode(), vehicle.radioPaMode(), vehicle.radioVolume(),
                    vehicle.radioSourceUrl(), "", "", -1, "", "", 0L, 0L, 0, includeQueue, List.of());
        }
        synchronized (session) {
            if (session.liveBroadcasterUuid != null) {
                return new RadioStatePayload(
                        vehicle.getId(),
                        session.active,
                        session.livePlaying,
                        false,
                        session.shuffle,
                        session.repeatMode,
                        session.paMode,
                        session.volume,
                        liveSpotifySourceFor(session.liveBroadcasterUuid),
                        session.playlistName,
                        session.statusText,
                        -1,
                        session.liveTitle,
                        session.liveArtist,
                        session.livePositionMs,
                        session.liveDurationMs,
                        0,
                        includeQueue,
                        List.of()
                );
            }
            RadioTrackSpec current = session.currentTrack();
            long pos = session.currentPositionMs();
            long dur = current != null ? current.durationMs() : 0L;
            List<RadioStatePayload.TrackEntry> entries = List.of();
            if (includeQueue && !session.queue.isEmpty()) {
                int count = Math.min(100, session.queue.size());
                List<RadioStatePayload.TrackEntry> list = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    int origIdx = session.playOrder.get(i);
                    RadioTrackSpec t = session.queue.get(origIdx);
                    list.add(new RadioStatePayload.TrackEntry(origIdx, t.displayTitle(), t.displayArtist(), t.durationMs()));
                }
                entries = List.copyOf(list);
            }
            int currentOriginalIndex = session.currentOriginalIndex();
            return new RadioStatePayload(
                    vehicle.getId(),
                    session.active,
                    session.isPlaying(),
                    session.loading,
                    session.shuffle,
                    session.repeatMode,
                    session.paMode,
                    session.volume,
                    session.sourceUrl,
                    session.playlistName,
                    session.statusText,
                    currentOriginalIndex,
                    current == null ? "" : current.displayTitle(),
                    current == null ? "" : current.displayArtist(),
                    pos,
                    dur,
                    session.queue.size(),
                    includeQueue,
                    entries
            );
        }
    }

    private static void broadcastState(ServerLevel level, VehicleEntity vehicle, @Nullable RadioSession session, boolean includeQueue) {
        RadioStatePayload full = null;
        RadioStatePayload slim = null;
        boolean pa = session != null ? session.paModeSnapshot() : vehicle.radioPaMode();
        double range = maxAudibleRange(pa) + 64.0D;
        double rangeSq = range * range;
        for (ServerPlayer player : level.players()) {
            if (!ServerPlayNetworking.canSend(player, RadioStatePayload.TYPE)) continue;
            boolean close = isPlayerAboard(player, vehicle) || player.distanceToSqr(vehicle) <= 24.0D * 24.0D;
            if (!close && player.distanceToSqr(vehicle) > rangeSq) continue;
            if (includeQueue && close) {
                if (full == null) full = buildState(vehicle, session, true);
                ServerPlayNetworking.send(player, full);
            } else {
                if (slim == null) slim = buildState(vehicle, session, false);
                ServerPlayNetworking.send(player, slim);
            }
        }
    }

    private static void sendState(ServerPlayer player, RadioStatePayload payload) {
        if (ServerPlayNetworking.canSend(player, RadioStatePayload.TYPE)) {
            ServerPlayNetworking.send(player, payload);
        }
    }

    private static RadioStatePayload deadState(int entityId) {
        return new RadioStatePayload(
                entityId, false, false, false, false, RadioStatePayload.REPEAT_QUEUE, false, 0.85F,
                "", "", "", -1, "", "", 0L, 0L, 0, true, List.of());
    }

    private static void broadcastDeadVehicle(ServerLevel level, int entityId) {
        RadioStatePayload stopped = deadState(entityId);
        for (ServerPlayer player : level.players()) {
            sendState(player, stopped);
        }
    }

    private static boolean ytDlpConfigured() {
        return !Config.VEHICLE_RADIO_YTDLP_PATH.get().isBlank();
    }

    /** Whether a link's host is YouTube itself (only those are ever handed to yt-dlp). */
    static boolean isYoutubeUrl(@Nullable String url) {
        if (url == null) return false;
        try {
            String host = URI.create(url.trim()).getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            return host.equals("youtube.com") || host.endsWith(".youtube.com") || host.equals("youtu.be");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isToneSpec(@Nullable RadioTrackSpec spec) {
        return spec != null && spec.directIdentifier() != null && spec.directIdentifier().startsWith("jeg:test_tone");
    }

    /** Marker prefix identifying a live client-captured Spotify desktop stream (includes owner UUID). */
    public static final String LIVE_SPOTIFY_SOURCE_PREFIX = "spotify:local:";
    public static final String LIVE_SPOTIFY_SOURCE_ID = "spotify:local";
    private static final long LIVE_TIMEOUT_NANOS = 8_000_000_000L;
    private static final double LIVE_MAX_FRAMES_PER_SEC = 55.0D; // 50 fps real Opus + 10% jitter headroom
    private static final double LIVE_MAX_FRAME_BURST = 10.0D;

    public static String liveSpotifySourceFor(UUID broadcasterUuid) {
        return LIVE_SPOTIFY_SOURCE_PREFIX + broadcasterUuid;
    }

    public static boolean isLiveSpotifySource(@Nullable String sourceUrl) {
        return sourceUrl != null && (sourceUrl.equals(LIVE_SPOTIFY_SOURCE_ID) || sourceUrl.startsWith(LIVE_SPOTIFY_SOURCE_PREFIX));
    }

    /** Per-vehicle streaming session: owns its LavaPlayer instance, queue, shuffle permutation, and pre-warmer. */
    private static final class RadioSession {
        final ResourceKey<Level> dimension;
        final UUID vehicleUuid;
        volatile int entityId;
        final Random rng = new Random();

        @Nullable AudioPlayer player;
        @Nullable SyntheticToneSource synthetic;

        // Live client-captured Spotify desktop stream state (when active, replaces LavaPlayer/synthetic).
        @Nullable UUID liveBroadcasterUuid;
        String liveBroadcasterName = "";
        int liveClientGeneration = -1;
        boolean livePlaying;
        String liveTitle = "";
        String liveArtist = "";
        long livePositionMs;
        long liveDurationMs;
        long lastLivePacketNanos;
        long lastLiveStateBroadcastNanos;
        long lastLiveRateRefillNanos;
        double liveFrameTokens = LIVE_MAX_FRAME_BURST;
        volatile long liveRelayedFrames;

        final List<RadioTrackSpec> queue = new ArrayList<>();
        final List<Integer> playOrder = new ArrayList<>();
        int orderCursor = -1;

        boolean active;
        boolean paused;
        boolean loading;
        boolean shuffle;
        int repeatMode = RadioStatePayload.REPEAT_QUEUE;
        boolean paMode;
        float volume = 0.85F;
        String sourceUrl = "";
        String playlistName = "";
        String statusText = "";

        int generation = 1;
        int sequence;
        int loadToken;
        int consecutiveFailures;
        long lastFrameNanos;
        double fractionalFrames;

        volatile boolean stateDirty;
        volatile boolean queueDirty;

        // Pre-warmed next track (index in queue -> loaded LavaPlayer AudioTrack).
        int prewarmedIndex = -1;
        @Nullable AudioTrack prewarmedTrack;
        @Nullable CompletableFuture<?> prewarmTask;

        RadioSession(ResourceKey<Level> dimension, UUID vehicleUuid, int entityId) {
            this.dimension = dimension;
            this.vehicleUuid = vehicleUuid;
            this.entityId = entityId;
        }

        synchronized boolean isIdle() {
            return !this.active && !this.loading;
        }

        synchronized boolean isLiveBroadcast() {
            return this.liveBroadcasterUuid != null;
        }

        synchronized boolean isLiveBroadcaster(UUID uuid) {
            return this.liveBroadcasterUuid != null && this.liveBroadcasterUuid.equals(uuid);
        }

        synchronized boolean isLiveTimedOut() {
            return this.liveBroadcasterUuid != null
                    && this.lastLivePacketNanos != 0L
                    && (System.nanoTime() - this.lastLivePacketNanos) > LIVE_TIMEOUT_NANOS;
        }

        synchronized void startLiveBroadcast(UUID broadcasterUuid, String broadcasterName, int clientGen) {
            this.loadToken++;
            this.synthetic = null;
            this.clearPrewarm();
            if (this.player != null) {
                this.player.stopTrack();
            }
            this.queue.clear();
            this.playOrder.clear();
            this.orderCursor = -1;
            this.active = true;
            this.loading = false;
            this.paused = false;
            this.generation++;
            this.liveBroadcasterUuid = broadcasterUuid;
            this.liveBroadcasterName = broadcasterName == null ? "" : broadcasterName;
            this.liveClientGeneration = clientGen;
            this.livePlaying = true;
            this.sourceUrl = liveSpotifySourceFor(broadcasterUuid);
            this.playlistName = this.liveBroadcasterName.isBlank()
                    ? "Spotify App"
                    : "Spotify App (" + this.liveBroadcasterName + ")";
            this.statusText = "Spotify Live";
            long now = System.nanoTime();
            this.lastLivePacketNanos = now;
            this.lastLiveRateRefillNanos = now;
            this.liveFrameTokens = LIVE_MAX_FRAME_BURST;
            this.lastLiveStateBroadcastNanos = 0L;
        }

        /**
         * Hands off an active live Spotify desktop track to independent server-side playback (single track,
         * repeat off, seeking to the current timestamp) so a vehicle finishes its song even after the
         * broadcaster switches to another vehicle or leaves range.
         */
        synchronized boolean handoffLiveToServer(MinecraftServer server, @Nullable String rawTitle,
                                                 @Nullable String rawArtist, long rawPosMs, long rawDurMs) {
            if (this.liveBroadcasterUuid == null) return false;
            String title = sanitizeClientText(rawTitle, 100);
            if (title.isBlank()) title = this.liveTitle;
            String artist = sanitizeClientText(rawArtist, 80);
            if (artist.isBlank()) artist = this.liveArtist;
            if (title.isBlank() || title.equalsIgnoreCase("Spotify App") || title.equalsIgnoreCase("Spotify (Paused)")) {
                return false;
            }
            long posMs = rawPosMs > 0L ? rawPosMs : this.livePositionMs;
            long durMs = rawDurMs > 0L ? rawDurMs : this.liveDurationMs;
            if (durMs > 0L && posMs >= durMs - 2_000L) {
                return false;
            }

            final int myToken = ++this.loadToken;
            final long handoffStartedMs = System.currentTimeMillis();
            this.liveBroadcasterUuid = null;
            this.liveBroadcasterName = "";
            this.livePlaying = false;
            this.lastLivePacketNanos = 0L;

            String cacheKey = "spotify_handoff:" + artist.toLowerCase(Locale.ROOT) + ":" + title.toLowerCase(Locale.ROOT);
            RadioTrackSpec spec = new RadioTrackSpec(title, artist, durMs, null, null, cacheKey);
            this.queue.clear();
            this.queue.add(spec);
            this.playlistName = "Spotify";
            this.sourceUrl = "";
            this.repeatMode = RadioStatePayload.REPEAT_OFF;
            this.rebuildPlayOrder(-1);
            this.active = true;
            this.paused = false;
            this.loading = true;
            this.consecutiveFailures = 0;
            this.statusText = "Continuing...";
            this.generation++;
            this.synthetic = null;
            this.clearPrewarm();
            if (this.player != null) {
                this.player.stopTrack();
            }
            this.queueDirty = true;
            this.stateDirty = true;

            ensureLavaPlayer(server);
            final String finalTitle = title;
            final String finalArtist = artist;
            resolverExecutor.submit(() -> {
                try {
                    AudioTrack track = resolvePlayableTrack(spec);
                    if (track == null) {
                        failLoad(myToken, "Song ended");
                        return;
                    }
                    long elapsedMs = Math.max(0L, System.currentTimeMillis() - handoffStartedMs);
                    long seekMs = Math.max(0L, posMs) + elapsedMs;
                    long trackDur = track.getDuration();
                    if (trackDur > 0L && seekMs >= trackDur - 1_500L) {
                        failLoad(myToken, "Song finished");
                        return;
                    }
                    if (track.isSeekable() && seekMs > 1_000L) {
                        track.setPosition(seekMs);
                    }
                    synchronized (RadioSession.this) {
                        if (this.loadToken != myToken) return;
                        this.loading = false;
                        this.statusText = "";
                        this.generation++;
                        this.fractionalFrames = 0.0D;
                        this.lastFrameNanos = System.nanoTime();
                        if (this.player != null) {
                            this.player.setPaused(this.paused);
                            this.player.startTrack(track, false);
                        }
                        this.stateDirty = true;
                    }
                } catch (Exception e) {
                    LOGGER.warn("Spotify handoff failed for {} - {}: {}", finalArtist, finalTitle, e.getMessage());
                    failLoad(myToken, "Song ended");
                }
            });
            return true;
        }

        /** Token-bucket limiter capping client-uploaded Opus relay rate to ~55 fps (10 frame burst). */
        synchronized List<byte[]> acceptRateLimitedFrames(List<byte[]> incoming) {
            if (incoming.isEmpty()) return List.of();
            long now = System.nanoTime();
            double elapsedSec = this.lastLiveRateRefillNanos == 0L ? 0.05D
                    : Math.min(1.0D, Math.max(0.0D, (now - this.lastLiveRateRefillNanos) / 1_000_000_000.0D));
            this.lastLiveRateRefillNanos = now;
            this.liveFrameTokens = Math.min(LIVE_MAX_FRAME_BURST, this.liveFrameTokens + elapsedSec * LIVE_MAX_FRAMES_PER_SEC);
            int allowed = Math.min(incoming.size(), (int) Math.floor(this.liveFrameTokens));
            if (allowed <= 0) {
                return List.of();
            }
            this.liveFrameTokens -= allowed;
            return allowed == incoming.size() ? incoming : incoming.subList(0, allowed);
        }

        synchronized boolean updateLiveMetadata(int clientGen, boolean playing, String title, String artist,
                                                long posMs, long durMs) {
            long now = System.nanoTime();
            this.lastLivePacketNanos = now;
            boolean changed = false;
            if (this.liveClientGeneration != clientGen) {
                this.liveClientGeneration = clientGen;
                this.generation++;
                changed = true;
            }
            if (this.livePlaying != playing) {
                this.livePlaying = playing;
                this.statusText = playing ? "Spotify Live" : "Spotify Paused";
                changed = true;
            }
            String safeTitle = title == null ? "" : title;
            String safeArtist = artist == null ? "" : artist;
            if (!safeTitle.equals(this.liveTitle) || !safeArtist.equals(this.liveArtist) || this.liveDurationMs != durMs) {
                this.liveTitle = safeTitle;
                this.liveArtist = safeArtist;
                this.liveDurationMs = Math.max(0L, durMs);
                changed = true;
            }
            this.livePositionMs = Math.max(0L, posMs);
            if (!changed && (now - this.lastLiveStateBroadcastNanos) >= 1_000_000_000L) {
                changed = true;
            }
            if (changed) {
                this.lastLiveStateBroadcastNanos = now;
            }
            return changed;
        }

        void relayLiveAudioFrames(ServerLevel level, VehicleEntity vehicle, UUID broadcasterUuid, List<byte[]> frames) {
            int packetGeneration;
            int packetSequence;
            float packetVolume;
            boolean packetPa;
            synchronized (this) {
                if (!this.active || !broadcasterUuid.equals(this.liveBroadcasterUuid)) {
                    return;
                }
                packetGeneration = this.generation;
                packetSequence = this.sequence++;
                packetVolume = this.volume;
                packetPa = this.paMode;
                this.liveRelayedFrames += frames.size();
            }

            boolean enclosed = isEnclosedCab(vehicle);
            double range = maxAudibleRange(packetPa);
            double rangeSq = range * range;
            float extLoudness = externalLoudness(packetVolume, packetPa, enclosed);
            RadioAudioFramePayload packet = null;
            for (ServerPlayer player : level.players()) {
                // CRITICAL: never relay back to the broadcaster so they never hear double audio / echo!
                if (player.getUUID().equals(broadcasterUuid)) continue;
                if (!ServerPlayNetworking.canSend(player, RadioAudioFramePayload.TYPE)) continue;
                if (!isPlayerAboard(player, vehicle) && player.distanceToSqr(vehicle) > rangeSq) continue;
                if (packet == null) {
                    packet = new RadioAudioFramePayload(
                            vehicle.getId(),
                            packetGeneration,
                            packetSequence,
                            vehicle.position(),
                            vehicle.getDeltaMovement(),
                            packetVolume,
                            extLoudness,
                            packetPa,
                            enclosed,
                            frames
                    );
                }
                ServerPlayNetworking.send(player, packet);
            }
        }

        synchronized boolean queueEmpty() {
            return this.queue.isEmpty();
        }

        synchronized boolean paModeSnapshot() {
            return this.paMode;
        }

        synchronized void cycleRepeat() {
            this.repeatMode = (this.repeatMode + 1) % 3;
        }

        synchronized void setVolume(float value) {
            this.volume = Mth.clamp(value, 0.0F, 1.0F);
        }

        synchronized void togglePa() {
            this.paMode = !this.paMode;
        }

        synchronized void saveSettingsTo(VehicleEntity vehicle) {
            String urlToSave = this.liveBroadcasterUuid != null ? vehicle.radioSourceUrl() : this.sourceUrl;
            vehicle.setRadioSettings(urlToSave, this.volume, this.shuffle, this.repeatMode, this.paMode);
        }

        synchronized void ensureLavaPlayer(MinecraftServer server) {
            if (this.player != null) return;
            AudioPlayerManager manager = ensurePlayerManager();
            AudioPlayer p = manager.createPlayer();
            p.addListener(new AudioEventAdapter() {
                @Override
                public void onTrackEnd(AudioPlayer audioPlayer, AudioTrack track, AudioTrackEndReason endReason) {
                    if (endReason == AudioTrackEndReason.LOAD_FAILED) {
                        // Handled by onTrackException (which may invoke yt-dlp fallback before advancing).
                        return;
                    }
                    if (endReason.mayStartNext) {
                        advanceAfterEnd(server);
                    }
                }

                @Override
                public void onTrackException(AudioPlayer audioPlayer, AudioTrack track, FriendlyException exception) {
                    String uri = track == null || track.getInfo() == null ? null : track.getInfo().uri;
                    int myToken;
                    synchronized (RadioSession.this) {
                        myToken = loadToken;
                    }
                    // If LavaPlayer's built-in YouTube client hit a cipher/login block and the server admin installed
                    // yt-dlp, hand HttpAudioSourceManager a fresh direct audio stream URL without skipping the track.
                    if (isYoutubeUrl(uri) && !Boolean.TRUE.equals(track.getUserData()) && ytDlpConfigured()) {
                        ExecutorService exec = resolverExecutor;
                        if (exec != null && !exec.isShutdown()) {
                            synchronized (RadioSession.this) {
                                statusText = "Fallback stream...";
                                stateDirty = true;
                            }
                            exec.submit(() -> tryYtDlpFallback(uri, myToken, exception.getMessage(), server));
                            return;
                        }
                    }
                    failCurrentAndAdvance(server, "Stream error: " + shortError(exception.getMessage()), myToken);
                }
            });
            this.player = p;
        }

        private void tryYtDlpFallback(String uri, int myToken, @Nullable String originalError, MinecraftServer server) {
            try {
                AudioTrack direct = resolveViaYtDlp(uri);
                if (direct != null) {
                    preferYtDlpForYoutube = true;
                    direct.setUserData(Boolean.TRUE);
                    synchronized (RadioSession.this) {
                        if (this.loadToken != myToken) return;
                        this.loading = false;
                        this.statusText = "";
                        this.generation++;
                        this.fractionalFrames = 0.0D;
                        this.lastFrameNanos = System.nanoTime();
                        if (this.player != null) {
                            this.player.setPaused(this.paused);
                            this.player.startTrack(direct, false);
                        }
                        this.stateDirty = true;
                        this.schedulePrewarmNext();
                        return;
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("yt-dlp fallback failed for {}: {}", uri, e.getMessage());
            }
            LOGGER.warn("YouTube stream failed for {} ({}). Configure youtubeOauthRefreshToken or ytdlpPath.", uri, originalError);
            failCurrentAndAdvance(server, "YouTube blocked this track", myToken);
        }

        /**
         * The current track could not be played: count it and move on, or stop the radio once
         * {@link #MAX_CONSECUTIVE_FAILURES} tracks (or the whole queue, or a repeated single track) have failed in a
         * row, so an unplayable playlist never cycles forever. Ignored when {@code expectedToken} is stale.
         */
        private void failCurrentAndAdvance(MinecraftServer server, String status, int expectedToken) {
            synchronized (this) {
                if (this.loadToken != expectedToken || !this.active) return;
                this.loading = false;
                this.consecutiveFailures++;
                int limit = this.repeatMode == RadioStatePayload.REPEAT_TRACK
                        ? 1 : Math.max(1, Math.min(this.queue.size(), MAX_CONSECUTIVE_FAILURES));
                if (this.consecutiveFailures >= limit) {
                    this.loadToken++;
                    this.active = false;
                    this.synthetic = null;
                    this.clearPrewarm();
                    if (this.player != null) {
                        this.player.stopTrack();
                    }
                    this.statusText = limit == 1 ? status : "Stopped: nothing playable (" + status + ")";
                    this.stateDirty = true;
                    return;
                }
                this.statusText = status;
                this.stateDirty = true;
                advanceAfterEnd(server);
            }
        }

        synchronized boolean isPlaying() {
            if (!this.active || this.paused) return false;
            if (this.liveBroadcasterUuid != null) return this.livePlaying;
            if (this.synthetic != null) return true;
            return this.player != null && this.player.getPlayingTrack() != null && !this.player.isPaused();
        }

        @Nullable
        synchronized RadioTrackSpec currentTrack() {
            if (this.orderCursor < 0 || this.orderCursor >= this.playOrder.size()) return null;
            int idx = this.playOrder.get(this.orderCursor);
            return idx >= 0 && idx < this.queue.size() ? this.queue.get(idx) : null;
        }

        synchronized int currentOriginalIndex() {
            if (this.orderCursor < 0 || this.orderCursor >= this.playOrder.size()) return -1;
            return this.playOrder.get(this.orderCursor);
        }

        synchronized long currentPositionMs() {
            if (this.synthetic != null) return this.synthetic.positionMs();
            AudioTrack track = this.player == null ? null : this.player.getPlayingTrack();
            return track == null ? 0L : track.getPosition();
        }

        synchronized void togglePause() {
            if (!this.active) return;
            this.paused = !this.paused;
            if (this.player != null) {
                this.player.setPaused(this.paused);
            }
            this.statusText = this.paused ? "Paused" : "";
            this.stateDirty = true;
        }

        synchronized void stopPlayback() {
            this.loadToken++;
            this.active = false;
            this.loading = false;
            this.paused = false;
            this.generation++;
            this.synthetic = null;
            this.liveBroadcasterUuid = null;
            this.liveBroadcasterName = "";
            this.livePlaying = false;
            this.liveTitle = "";
            this.liveArtist = "";
            this.livePositionMs = 0L;
            this.liveDurationMs = 0L;
            this.lastLivePacketNanos = 0L;
            this.clearPrewarm();
            if (this.player != null) {
                this.player.stopTrack();
            }
            this.statusText = "";
        }

        synchronized void destroy() {
            this.stopPlayback();
            if (this.player != null) {
                this.player.destroy();
                this.player = null;
            }
        }

        synchronized void clearPrewarm() {
            this.prewarmedIndex = -1;
            this.prewarmedTrack = null;
            if (this.prewarmTask != null) {
                this.prewarmTask.cancel(true);
                this.prewarmTask = null;
            }
        }

        synchronized void toggleShuffle() {
            this.shuffle = !this.shuffle;
            int currentOrig = this.currentOriginalIndex();
            rebuildPlayOrder(currentOrig);
            this.clearPrewarm();
            if (this.active && !this.queue.isEmpty()) {
                schedulePrewarmNext();
            }
            this.stateDirty = true;
            this.queueDirty = true;
        }

        private void rebuildPlayOrder(int keepCurrentOrig) {
            this.playOrder.clear();
            int n = this.queue.size();
            for (int i = 0; i < n; i++) {
                this.playOrder.add(i);
            }
            if (this.shuffle && n > 1) {
                if (keepCurrentOrig >= 0 && keepCurrentOrig < n) {
                    this.playOrder.remove(Integer.valueOf(keepCurrentOrig));
                    Collections.shuffle(this.playOrder, this.rng);
                    this.playOrder.add(0, keepCurrentOrig);
                    this.orderCursor = 0;
                } else {
                    Collections.shuffle(this.playOrder, this.rng);
                    this.orderCursor = n > 0 ? 0 : -1;
                }
            } else {
                this.orderCursor = keepCurrentOrig >= 0 && keepCurrentOrig < n ? keepCurrentOrig : (n > 0 ? 0 : -1);
            }
        }

        synchronized void loadInput(String input, MinecraftServer server) {
            final int myToken = ++this.loadToken;
            this.liveBroadcasterUuid = null;
            this.liveBroadcasterName = "";
            this.livePlaying = false;
            this.lastLivePacketNanos = 0L;
            this.sourceUrl = input;
            this.active = true;
            this.paused = false;
            this.loading = true;
            this.consecutiveFailures = 0;
            this.statusText = "Tuning...";
            this.generation++;
            this.synthetic = null;
            this.clearPrewarm();
            if (this.player != null) {
                this.player.stopTrack();
            }
            this.stateDirty = true;

            // Built-in offline test streams for deterministic game tests (no internet needed).
            if (input.startsWith("jeg:test_")) {
                loadSyntheticTest(input, myToken, server);
                return;
            }

            ensureLavaPlayer(server);
            ExecutorService exec = resolverExecutor;
            exec.submit(() -> {
                try {
                    if (SpotifyPlaylistResolver.isSpotifyInput(input)) {
                        SpotifyPlaylistResolver.ResolvedSpotify resolved = SpotifyPlaylistResolver.resolve(input);
                        synchronized (RadioSession.this) {
                            if (this.loadToken != myToken) return;
                            this.queue.clear();
                            this.queue.addAll(resolved.tracks());
                            this.playlistName = resolved.name();
                            this.rebuildPlayOrder(-1);
                            this.queueDirty = true;
                            this.stateDirty = true;
                        }
                        playAtCursor(myToken, server);
                    } else {
                        String query = normalizeNonSpotifyInput(input);
                        if (query.startsWith("http://") || query.startsWith("https://")) {
                            String refusal = PublicAddressGuard.refusalFor(query);
                            if (refusal != null) {
                                failLoad(myToken, refusal);
                                return;
                            }
                        }
                        AudioPlayerManager mgr = ensurePlayerManager();
                        CompletableFuture<Void> done = new CompletableFuture<>();
                        mgr.loadItem(query, new AudioLoadResultHandler() {
                            @Override
                            public void trackLoaded(AudioTrack track) {
                                synchronized (RadioSession.this) {
                                    if (RadioSession.this.loadToken == myToken) {
                                        queue.clear();
                                        queue.add(specFromAudioTrack(track));
                                        playlistName = track.getInfo().title;
                                        rebuildPlayOrder(-1);
                                        startLoadedTrack(track);
                                        queueDirty = true;
                                    }
                                }
                                done.complete(null);
                            }

                            @Override
                            public void playlistLoaded(AudioPlaylist playlist) {
                                List<AudioTrack> list = playlist.getTracks();
                                if (list.isEmpty()) {
                                    noMatches();
                                    return;
                                }
                                synchronized (RadioSession.this) {
                                    if (RadioSession.this.loadToken == myToken) {
                                        if (playlist.isSearchResult()) {
                                            AudioTrack chosen = list.get(0);
                                            queue.clear();
                                            queue.add(specFromAudioTrack(chosen));
                                            playlistName = chosen.getInfo().title;
                                            rebuildPlayOrder(-1);
                                            startLoadedTrack(chosen);
                                        } else {
                                            queue.clear();
                                            int limit = Math.min(MAX_QUEUE_SIZE, list.size());
                                            for (int i = 0; i < limit; i++) {
                                                queue.add(specFromAudioTrack(list.get(i)));
                                            }
                                            playlistName = playlist.getName() == null ? "YouTube Playlist" : playlist.getName();
                                            int selected = playlist.getSelectedTrack() != null ? list.indexOf(playlist.getSelectedTrack()) : -1;
                                            rebuildPlayOrder(selected >= limit ? -1 : selected);
                                            int startOrig = currentOriginalIndex();
                                            startLoadedTrack(startOrig >= 0 && startOrig < limit ? list.get(startOrig) : list.get(0));
                                            schedulePrewarmNext();
                                        }
                                        queueDirty = true;
                                    }
                                }
                                done.complete(null);
                            }

                            @Override
                            public void noMatches() {
                                failLoad(myToken, "No playable audio found");
                                done.complete(null);
                            }

                            @Override
                            public void loadFailed(FriendlyException exception) {
                                failLoad(myToken, "Load failed: " + shortError(exception.getMessage()));
                                done.complete(null);
                            }
                        });
                        done.get(20, TimeUnit.SECONDS);
                    }
                } catch (Exception e) {
                    LOGGER.warn("Vehicle radio load failed for {}: {}", input, e.getMessage());
                    failLoad(myToken, shortError(e.getMessage()));
                }
            });
        }

        /** Starts a track LavaPlayer just loaded (caller holds the lock and has checked the token). */
        private void startLoadedTrack(AudioTrack track) {
            this.loading = false;
            this.statusText = "";
            this.generation++;
            this.fractionalFrames = 0.0D;
            this.lastFrameNanos = System.nanoTime();
            if (this.player != null) {
                this.player.setPaused(false);
                this.player.startTrack(track, false);
            }
            this.stateDirty = true;
        }

        /** A whole load (link, search or playlist) failed: the radio goes silent and gives its slot back. */
        private synchronized void failLoad(int myToken, String status) {
            if (this.loadToken != myToken) return;
            this.loading = false;
            this.active = false;
            this.statusText = status;
            this.stateDirty = true;
        }

        private synchronized void loadSyntheticTest(String input, int myToken, MinecraftServer server) {
            this.queue.clear();
            if (input.startsWith("jeg:test_playlist")) {
                this.playlistName = "Test Radio Playlist";
                this.queue.add(new RadioTrackSpec("Test Track Alpha (440 Hz)", "JEG Synth", 60_000L, null, "jeg:test_tone/440", "test:440"));
                this.queue.add(new RadioTrackSpec("Test Track Bravo (554 Hz)", "JEG Synth", 60_000L, null, "jeg:test_tone/554", "test:554"));
                this.queue.add(new RadioTrackSpec("Test Track Charlie (659 Hz)", "JEG Synth", 60_000L, null, "jeg:test_tone/659", "test:659"));
                this.queue.add(new RadioTrackSpec("Test Track Delta (880 Hz)", "JEG Synth", 60_000L, null, "jeg:test_tone/880", "test:880"));
            } else if (input.startsWith("jeg:test_broken_playlist")) {
                // Three tracks that never resolve: the radio must give up instead of retrying forever.
                this.playlistName = "Broken Test Playlist";
                for (int i = 1; i <= 3; i++) {
                    this.queue.add(new RadioTrackSpec("Broken Track " + i, "JEG Synth", 60_000L, null, "jeg:test_broken/" + i, "test:broken" + i));
                }
            } else if (input.startsWith("jeg:test_short_tone")) {
                // One-second tone with repeat off: the radio must finish and give its slot back.
                this.playlistName = "Short Test Tone";
                this.queue.add(new RadioTrackSpec("Short Tone (440 Hz)", "JEG Synth", 1_000L, null, "jeg:test_tone/440", "test:short"));
            } else {
                double hz = parseToneHz(input, 440.0D);
                this.playlistName = "Test Tone";
                this.queue.add(new RadioTrackSpec("Test Tone (" + Math.round(hz) + " Hz)", "JEG Synth", 120_000L, null, input, "test:" + hz));
            }
            this.rebuildPlayOrder(-1);
            this.queueDirty = true;
            this.stateDirty = true;
            if (isToneSpec(this.currentTrack())) {
                this.loading = false;
                this.statusText = "";
                this.startSyntheticAtCursor();
            } else {
                ensureLavaPlayer(server);
                resolverExecutor.submit(() -> playAtCursor(myToken, server));
            }
        }

        private void startSyntheticAtCursor() {
            RadioTrackSpec spec = this.currentTrack();
            if (spec == null) {
                this.synthetic = null;
                return;
            }
            double hz = parseToneHz(spec.directIdentifier(), 440.0D);
            this.synthetic = new SyntheticToneSource(hz, spec.durationMs());
            this.generation++;
            this.fractionalFrames = 0.0D;
            this.lastFrameNanos = System.nanoTime();
        }

        synchronized void skip(int delta, MinecraftServer server) {
            if (this.playOrder.isEmpty()) return;
            int size = this.playOrder.size();
            int next = this.orderCursor + delta;
            if (next < 0) {
                next = this.repeatMode == RadioStatePayload.REPEAT_QUEUE ? size - 1 : 0;
            } else if (next >= size) {
                if (this.repeatMode == RadioStatePayload.REPEAT_QUEUE) {
                    next = 0;
                } else {
                    stopPlayback();
                    this.stateDirty = true;
                    return;
                }
            }
            this.orderCursor = next;
            this.paused = false;
            this.active = true;
            this.consecutiveFailures = 0;
            playCursorNow(server);
        }

        synchronized void jumpToOriginalIndex(int origIndex, MinecraftServer server) {
            int cursor = this.playOrder.indexOf(origIndex);
            if (cursor < 0) return;
            this.orderCursor = cursor;
            this.paused = false;
            this.active = true;
            this.consecutiveFailures = 0;
            playCursorNow(server);
        }

        /** Starts whatever the cursor points at (caller holds the lock). */
        private void playCursorNow(MinecraftServer server) {
            int myToken = ++this.loadToken;
            if (isToneSpec(this.currentTrack())) {
                if (this.player != null) {
                    this.player.stopTrack();
                }
                this.loading = false;
                this.statusText = "";
                this.startSyntheticAtCursor();
                this.stateDirty = true;
                return;
            }
            this.synthetic = null;
            this.loading = true;
            this.statusText = "Tuning...";
            this.stateDirty = true;
            ensureLavaPlayer(server);
            resolverExecutor.submit(() -> playAtCursor(myToken, server));
        }

        private void advanceAfterEnd(MinecraftServer server) {
            synchronized (this) {
                if (!this.active || this.playOrder.isEmpty()) return;
                if (this.repeatMode == RadioStatePayload.REPEAT_TRACK) {
                    playCursorNow(server);
                    return;
                }
                int next = this.orderCursor + 1;
                if (next >= this.playOrder.size()) {
                    if (this.repeatMode == RadioStatePayload.REPEAT_QUEUE) {
                        next = 0;
                    } else {
                        this.loadToken++;
                        this.active = false;
                        this.loading = false;
                        this.synthetic = null;
                        this.statusText = "Playlist finished";
                        this.stateDirty = true;
                        return;
                    }
                }
                this.orderCursor = next;
                playCursorNow(server);
            }
        }

        private void playAtCursor(int myToken, MinecraftServer server) {
            RadioTrackSpec spec;
            int origIndex;
            AudioTrack cachedPrewarm = null;
            synchronized (this) {
                if (this.loadToken != myToken) return;
                origIndex = this.currentOriginalIndex();
                spec = this.currentTrack();
                if (spec == null) {
                    this.loading = false;
                    this.active = false;
                    this.statusText = "Nothing to play";
                    this.stateDirty = true;
                    return;
                }
                if (this.prewarmedIndex == origIndex && this.prewarmedTrack != null) {
                    cachedPrewarm = this.prewarmedTrack;
                    this.prewarmedIndex = -1;
                    this.prewarmedTrack = null;
                }
            }
            try {
                AudioTrack track = cachedPrewarm != null ? cachedPrewarm : resolvePlayableTrack(spec);
                if (track == null) {
                    failCurrentAndAdvance(server, "Skipped unavailable: " + spec.displayTitle(), myToken);
                    return;
                }
                synchronized (this) {
                    if (this.loadToken != myToken) return;
                    this.loading = false;
                    this.statusText = "";
                    this.generation++;
                    this.fractionalFrames = 0.0D;
                    this.lastFrameNanos = System.nanoTime();
                    if (this.player != null) {
                        this.player.setPaused(this.paused);
                        this.player.startTrack(track, false);
                    }
                    this.stateDirty = true;
                    this.schedulePrewarmNext();
                }
            } catch (Exception e) {
                LOGGER.warn("Failed resolving track {}: {}", spec.displayTitle(), e.getMessage());
                failCurrentAndAdvance(server, "Track error: " + shortError(e.getMessage()), myToken);
            }
        }

        private synchronized void schedulePrewarmNext() {
            if (this.playOrder.size() <= 1 || resolverExecutor == null || resolverExecutor.isShutdown()) return;
            int nextCursor = (this.orderCursor + 1) % this.playOrder.size();
            int nextOrig = this.playOrder.get(nextCursor);
            if (nextOrig == this.prewarmedIndex && this.prewarmedTrack != null) return;
            RadioTrackSpec nextSpec = this.queue.get(nextOrig);
            if (isToneSpec(nextSpec)) return;
            int tokenAtSchedule = this.loadToken;
            this.clearPrewarm();
            this.prewarmTask = CompletableFuture.runAsync(() -> {
                try {
                    AudioTrack resolved = resolvePlayableTrack(nextSpec);
                    synchronized (RadioSession.this) {
                        if (this.loadToken == tokenAtSchedule && resolved != null) {
                            this.prewarmedIndex = nextOrig;
                            this.prewarmedTrack = resolved;
                        }
                    }
                } catch (Exception ignored) {
                }
            }, resolverExecutor);
        }

        @Nullable
        private static AudioTrack resolvePlayableTrack(RadioTrackSpec spec) throws Exception {
            String direct = spec.directIdentifier();
            if (direct != null && direct.startsWith("jeg:test_broken")) {
                return null; // Offline test track that never resolves.
            }
            AudioPlayerManager mgr = ensurePlayerManager();
            if (direct == null || direct.isBlank()) {
                direct = RESOLVED_TRACK_CACHE.get(spec.cacheKey());
            }
            if (direct != null && !direct.isBlank()) {
                if (preferYtDlpForYoutube && isYoutubeUrl(direct)) {
                    AudioTrack viaYtDlp = resolveViaYtDlp(direct);
                    if (viaYtDlp != null) {
                        viaYtDlp.setUserData(Boolean.TRUE);
                        return viaYtDlp;
                    }
                }
                AudioTrack loaded = loadSingleTrack(mgr, direct);
                if (loaded != null) return loaded;
            }
            // Mirror Spotify track onto YouTube Music (ISRC first for exact studio recording, then artist + title).
            AudioTrack matched = null;
            if (spec.isrc() != null && !spec.isrc().isBlank()) {
                matched = searchBestMatch(mgr, "ytmsearch:\"" + spec.isrc() + "\"", spec.durationMs());
            }
            String query = (spec.displayArtist().isBlank() ? spec.displayTitle() : spec.displayArtist() + " - " + spec.displayTitle());
            if (matched == null) {
                matched = searchBestMatch(mgr, "ytmsearch:" + query, spec.durationMs());
            }
            if (matched == null) {
                matched = searchBestMatch(mgr, "ytsearch:" + query + " audio", spec.durationMs());
            }
            if (matched != null) {
                String uri = matched.getInfo().uri;
                if (uri != null) {
                    RESOLVED_TRACK_CACHE.put(spec.cacheKey(), uri);
                    if (preferYtDlpForYoutube && isYoutubeUrl(uri)) {
                        AudioTrack viaYtDlp = resolveViaYtDlp(uri);
                        if (viaYtDlp != null) {
                            viaYtDlp.setUserData(Boolean.TRUE);
                            return viaYtDlp;
                        }
                    }
                }
                return matched;
            }
            return null;
        }

        /**
         * Asks the admin-installed yt-dlp for a direct audio URL. Only YouTube links are passed to it, and the process
         * is killed if it takes longer than 18 s.
         */
        @Nullable
        private static AudioTrack resolveViaYtDlp(String uri) throws Exception {
            if (!isYoutubeUrl(uri)) return null;
            String exe = ytDlpExecutable();
            if (exe == null) return null;
            ProcessBuilder pb = new ProcessBuilder(exe, "-f", "bestaudio[ext=webm]/bestaudio", "--no-playlist",
                    "--no-warnings", "-g", "--", uri);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process proc = pb.start();
            if (!proc.waitFor(18, TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return null;
            }
            if (proc.exitValue() != 0) {
                return null;
            }
            String streamUrl;
            try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(proc.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                streamUrl = reader.readLine();
            }
            if (streamUrl == null || !streamUrl.startsWith("http")) {
                return null;
            }
            return loadSingleTrack(ensurePlayerManager(), streamUrl.trim());
        }

        /**
         * The yt-dlp the admin configured, if it runs. Nothing is ever downloaded: a blank {@code ytdlpPath} (the
         * default) turns the fallback off, and a path that fails to run is retried at most every five minutes.
         */
        @Nullable
        private static synchronized String ytDlpExecutable() {
            String configured = Config.VEHICLE_RADIO_YTDLP_PATH.get().trim();
            if (configured.isEmpty()) {
                return null;
            }
            if (configured.equals(cachedYtDlpExecutable)) {
                return configured;
            }
            long now = System.currentTimeMillis();
            if (configured.equals(failedYtDlpExecutable) && now - failedYtDlpAtMs < YTDLP_RECHECK_MS) {
                return null;
            }
            if (canRunExecutable(configured)) {
                cachedYtDlpExecutable = configured;
                return configured;
            }
            failedYtDlpExecutable = configured;
            failedYtDlpAtMs = now;
            LOGGER.warn("Vehicle radio ytdlpPath '{}' could not be run; the YouTube fallback is off until it can", configured);
            return null;
        }

        private static boolean canRunExecutable(String cmd) {
            try {
                ProcessBuilder pb = new ProcessBuilder(cmd, "--version");
                pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                pb.redirectError(ProcessBuilder.Redirect.DISCARD);
                Process p = pb.start();
                if (!p.waitFor(5, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    return false;
                }
                return p.exitValue() == 0;
            } catch (Exception e) {
                return false;
            }
        }

        @Nullable
        private static AudioTrack loadSingleTrack(AudioPlayerManager mgr, String identifier) throws Exception {
            CompletableFuture<AudioTrack> future = new CompletableFuture<>();
            mgr.loadItem(identifier, new AudioLoadResultHandler() {
                @Override public void trackLoaded(AudioTrack track) { future.complete(track); }
                @Override public void playlistLoaded(AudioPlaylist playlist) {
                    future.complete(playlist.getTracks().isEmpty() ? null : playlist.getTracks().get(0));
                }
                @Override public void noMatches() { future.complete(null); }
                @Override public void loadFailed(FriendlyException exception) { future.complete(null); }
            });
            return future.get(15, TimeUnit.SECONDS);
        }

        @Nullable
        private static AudioTrack searchBestMatch(AudioPlayerManager mgr, String searchQuery, long expectedDurationMs) throws Exception {
            CompletableFuture<List<AudioTrack>> future = new CompletableFuture<>();
            mgr.loadItem(searchQuery, new AudioLoadResultHandler() {
                @Override public void trackLoaded(AudioTrack track) { future.complete(List.of(track)); }
                @Override public void playlistLoaded(AudioPlaylist playlist) { future.complete(playlist.getTracks()); }
                @Override public void noMatches() { future.complete(List.of()); }
                @Override public void loadFailed(FriendlyException exception) { future.complete(List.of()); }
            });
            List<AudioTrack> results = future.get(15, TimeUnit.SECONDS);
            if (results.isEmpty()) return null;
            if (expectedDurationMs <= 0L) return results.get(0);
            AudioTrack best = results.get(0);
            long bestDiff = Math.abs(best.getDuration() - expectedDurationMs);
            int limit = Math.min(5, results.size());
            for (int i = 1; i < limit; i++) {
                AudioTrack candidate = results.get(i);
                long diff = Math.abs(candidate.getDuration() - expectedDurationMs);
                // Prefer candidates within 10s of Spotify's length (avoids live takes / 1-hour loops).
                if (diff + 2000L < bestDiff) {
                    best = candidate;
                    bestDiff = diff;
                }
            }
            return best;
        }

        /**
         * Called on the Minecraft server tick: drains the 20 ms Opus frames owed since the last tick (by wall clock, so
         * a lagging server sends bigger batches and the stream keeps real time) and sends them as one packet.
         */
        void tickAndBroadcastAudio(ServerLevel level, VehicleEntity vehicle) {
            List<byte[]> frames;
            int packetGeneration;
            int packetSequence;
            float packetVolume;
            boolean packetPa;
            synchronized (this) {
                if (this.liveBroadcasterUuid != null) return;
                if (!this.isPlaying()) return;
                long now = System.nanoTime();
                long elapsedNanos = this.lastFrameNanos == 0L ? 50_000_000L
                        : Math.min(250_000_000L, Math.max(0L, now - this.lastFrameNanos));
                this.lastFrameNanos = now;
                this.fractionalFrames = Math.min(MAX_FRAMES_PER_PACKET, this.fractionalFrames + elapsedNanos / 20_000_000.0D);
                int want = (int) Math.floor(this.fractionalFrames);
                if (want <= 0) return;

                frames = new ArrayList<>(want);
                if (this.synthetic != null) {
                    for (int i = 0; i < want; i++) {
                        byte[] encoded = this.synthetic.nextOpusFrame();
                        if (encoded == null) {
                            advanceAfterEnd(level.getServer());
                            break;
                        }
                        frames.add(encoded);
                    }
                } else if (this.player != null) {
                    for (int i = 0; i < want; i++) {
                        AudioFrame frame = this.player.provide();
                        if (frame == null) break;
                        frames.add(frame.getData());
                    }
                }
                this.fractionalFrames = Math.max(0.0D, this.fractionalFrames - frames.size());
                if (frames.isEmpty()) return;
                // Audio is actually flowing: whatever failed before this track is forgiven.
                this.consecutiveFailures = 0;
                packetGeneration = this.generation;
                packetSequence = this.sequence++;
                packetVolume = this.volume;
                packetPa = this.paMode;
            }

            boolean enclosed = isEnclosedCab(vehicle);
            double range = maxAudibleRange(packetPa);
            double rangeSq = range * range;
            float extLoudness = externalLoudness(packetVolume, packetPa, enclosed);
            RadioAudioFramePayload packet = null;
            for (ServerPlayer player : level.players()) {
                if (!ServerPlayNetworking.canSend(player, RadioAudioFramePayload.TYPE)) continue;
                if (!isPlayerAboard(player, vehicle) && player.distanceToSqr(vehicle) > rangeSq) continue;
                if (packet == null) {
                    packet = new RadioAudioFramePayload(
                            vehicle.getId(),
                            packetGeneration,
                            packetSequence,
                            vehicle.position(),
                            vehicle.getDeltaMovement(),
                            packetVolume,
                            extLoudness,
                            packetPa,
                            enclosed,
                            frames
                    );
                }
                ServerPlayNetworking.send(player, packet);
            }
        }
    }

    /** Offline 48 kHz stereo sine/chord Opus generator for deterministic game tests (no internet needed). */
    private static final class SyntheticToneSource {
        private static final int SAMPLE_RATE = 48_000;
        private static final int FRAME_SAMPLES = 960; // 20 ms
        private final double freqHz;
        private final long durationSamples;
        private long emittedSamples;
        private double phase;
        private final OpusEncoder encoder;
        private final short[] pcm = new short[FRAME_SAMPLES * 2];
        private final byte[] out = new byte[1024];

        SyntheticToneSource(double freqHz, long durationMs) {
            this.freqHz = Mth.clamp(freqHz, 80.0D, 4000.0D);
            this.durationSamples = Math.max(SAMPLE_RATE, (durationMs * SAMPLE_RATE) / 1000L);
            try {
                OpusEncoder enc = new OpusEncoder(SAMPLE_RATE, 2, OpusApplication.OPUS_APPLICATION_AUDIO);
                enc.setBitrate(64_000);
                this.encoder = enc;
            } catch (Exception e) {
                throw new IllegalStateException("Failed to initialize Concentus Opus encoder", e);
            }
        }

        long positionMs() {
            return (this.emittedSamples * 1000L) / SAMPLE_RATE;
        }

        @Nullable
        byte[] nextOpusFrame() {
            if (this.emittedSamples >= this.durationSamples) {
                return null;
            }
            double step = (2.0D * Math.PI * this.freqHz) / SAMPLE_RATE;
            for (int i = 0; i < FRAME_SAMPLES; i++) {
                // Fundamental + fifth harmonic so low-pass distant muffling has measurable high-frequency content.
                double s = 0.45D * Math.sin(this.phase) + 0.18D * Math.sin(this.phase * 5.0D);
                short sample = (short) Mth.clamp((int) Math.round(s * 24000.0D), -32767, 32767);
                this.pcm[i * 2] = sample;
                this.pcm[i * 2 + 1] = sample;
                this.phase += step;
                if (this.phase > 2.0D * Math.PI) this.phase -= 2.0D * Math.PI;
            }
            this.emittedSamples += FRAME_SAMPLES;
            try {
                int bytes = this.encoder.encode(this.pcm, 0, FRAME_SAMPLES, this.out, 0, this.out.length);
                byte[] copy = new byte[bytes];
                System.arraycopy(this.out, 0, copy, 0, bytes);
                return copy;
            } catch (Exception e) {
                return null;
            }
        }
    }

    private static RadioTrackSpec specFromAudioTrack(AudioTrack track) {
        AudioTrackInfo info = track.getInfo();
        String uri = info.uri != null ? info.uri : info.identifier;
        return new RadioTrackSpec(
                info.title == null ? "Unknown Track" : info.title,
                info.author == null ? "" : info.author,
                info.isStream ? 0L : Math.max(0L, info.length),
                info.isrc,
                uri,
                "lp:" + uri
        );
    }

    private static String normalizeNonSpotifyInput(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("ytsearch:") || lower.startsWith("ytmsearch:")
                || lower.startsWith("scsearch:")) {
            return input;
        }
        if (lower.startsWith("www.youtube.com/") || lower.startsWith("youtube.com/")
                || lower.startsWith("youtu.be/") || lower.startsWith("music.youtube.com/")) {
            return "https://" + input;
        }
        return "ytmsearch:" + input;
    }

    private static double parseToneHz(@Nullable String input, double fallback) {
        if (input == null) return fallback;
        int slash = input.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < input.length()) {
            try {
                return Double.parseDouble(input.substring(slash + 1));
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static String shortError(@Nullable String msg) {
        if (msg == null || msg.isBlank()) return "Unknown error";
        return msg.length() <= 110 ? msg : msg.substring(0, 107) + "...";
    }
}
