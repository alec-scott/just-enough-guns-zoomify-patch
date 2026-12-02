package ttv.migami.jeg.vehicle.radio;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import ttv.migami.jeg.Config;

/**
 * Resolves public Spotify track, album, and playlist URLs into track metadata (title, artist, duration, and ISRC
 * when available) without downloading DRM audio. Uses configured Spotify Web API credentials or a custom anonymous
 * token endpoint when supplied, and automatically falls back to Spotify's zero-config embed page JSON.
 */
public final class SpotifyPlaylistResolver {
    private static final int MAX_TRACKS = 200;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern SPOTIFY_URL = Pattern.compile(
            "(?:https?://)?(?:open|play)\\.spotify\\.com/(?:intl-[a-zA-Z-]+/)?(?:embed/)?(track|playlist|album)/([A-Za-z0-9]+)");
    private static final Pattern SPOTIFY_URI = Pattern.compile(
            "spotify:(track|playlist|album):([A-Za-z0-9]+)");
    private static final Pattern SHORT_LINK = Pattern.compile(
            "(?:https?://)?(?:spotify\\.link|spoti\\.fi)/[A-Za-z0-9]+");
    private static final Pattern NEXT_DATA = Pattern.compile(
            "<script[^>]+id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", Pattern.DOTALL);

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static volatile String cachedToken;
    private static volatile long cachedTokenExpiresAtMs;

    private SpotifyPlaylistResolver() {}

    public record ResolvedSpotify(String name, List<RadioTrackSpec> tracks) {}

    public static boolean isSpotifyInput(String input) {
        if (input == null || input.isBlank()) return false;
        String trimmed = input.trim();
        return SPOTIFY_URL.matcher(trimmed).find()
                || SPOTIFY_URI.matcher(trimmed).find()
                || SHORT_LINK.matcher(trimmed).find();
    }

    public static ResolvedSpotify resolve(String rawInput) throws IOException, InterruptedException {
        String input = rawInput.trim();
        Matcher shortLink = SHORT_LINK.matcher(input);
        if (shortLink.find()) {
            // Follow only the matched spotify.link / spoti.fi part, rebuilt on https: the rest of what the player typed
            // never becomes the address the server fetches.
            String matched = shortLink.group().replaceFirst("^https?://", "");
            input = followRedirect("https://" + matched);
        }
        String type;
        String id;
        Matcher m = SPOTIFY_URL.matcher(input);
        if (m.find()) {
            type = m.group(1);
            id = m.group(2);
        } else {
            Matcher u = SPOTIFY_URI.matcher(input);
            if (!u.find()) {
                throw new IOException("Unsupported Spotify link (expected track, album, or playlist).");
            }
            type = u.group(1);
            id = u.group(2);
        }

        // 1. Try Spotify Web API first if server credentials or a custom token endpoint are configured.
        String token = tryAcquireApiToken();
        if (token != null) {
            try {
                ResolvedSpotify viaApi = resolveViaWebApi(type, id, token);
                if (!viaApi.tracks().isEmpty()) {
                    return viaApi;
                }
            } catch (Exception ignored) {
                // Fall through to zero-config embed resolution if the API returns 403/429.
            }
        }

        // 2. Zero-config Spotify Embed JSON (__NEXT_DATA__).
        try {
            ResolvedSpotify viaEmbed = resolveViaEmbed(type, id);
            if (!viaEmbed.tracks().isEmpty()) {
                return viaEmbed;
            }
        } catch (Exception e) {
            if (!"track".equals(type)) {
                throw new IOException("Could not load Spotify " + type + " (ensure it is Public): " + e.getMessage(), e);
            }
        }

        // 3. Final single-track fallback: Spotify oEmbed title.
        if ("track".equals(type)) {
            ResolvedSpotify viaOembed = resolveTrackViaOembed(id);
            if (!viaOembed.tracks().isEmpty()) {
                return viaOembed;
            }
        }
        throw new IOException("No tracks found in Spotify " + type + " (make sure the playlist is Public).");
    }

    private static String followRedirect(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<Void> resp = HTTP.send(req, HttpResponse.BodyHandlers.discarding());
        return resp.uri().toString();
    }

    @Nullable
    private static synchronized String tryAcquireApiToken() {
        long now = System.currentTimeMillis();
        if (cachedToken != null && now < cachedTokenExpiresAtMs - 30_000L) {
            return cachedToken;
        }
        String customEndpoint;
        String clientId;
        String clientSecret;
        try {
            customEndpoint = Config.VEHICLE_RADIO_SPOTIFY_TOKEN_ENDPOINT.get().trim();
            clientId = Config.VEHICLE_RADIO_SPOTIFY_CLIENT_ID.get().trim();
            clientSecret = Config.VEHICLE_RADIO_SPOTIFY_CLIENT_SECRET.get().trim();
        } catch (Throwable ignored) {
            return null;
        }
        if (!customEndpoint.isEmpty()) {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(customEndpoint))
                        .timeout(Duration.ofSeconds(8))
                        .header("User-Agent", USER_AGENT)
                        .GET()
                        .build();
                HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200) {
                    JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
                    String tok = stringOrNull(obj, "accessToken");
                    if (tok == null) tok = stringOrNull(obj, "access_token");
                    if (tok != null && !tok.isBlank()) {
                        long expiresAt = obj.has("accessTokenExpirationTimestampMs")
                                ? obj.get("accessTokenExpirationTimestampMs").getAsLong()
                                : now + 30 * 60_000L;
                        cachedToken = tok;
                        cachedTokenExpiresAtMs = expiresAt;
                        return tok;
                    }
                }
            } catch (Exception ignored) {
            }
        }

        if (clientId.isEmpty() || clientSecret.isEmpty()) {
            return null;
        }
        try {
            String basic = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://accounts.spotify.com/api/token"))
                    .timeout(Duration.ofSeconds(8))
                    .header("Authorization", "Basic " + basic)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials"))
                    .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200) {
                JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
                String tok = stringOrNull(obj, "access_token");
                int expiresIn = obj.has("expires_in") ? obj.get("expires_in").getAsInt() : 3600;
                if (tok != null && !tok.isBlank()) {
                    cachedToken = tok;
                    cachedTokenExpiresAtMs = now + expiresIn * 1000L;
                    return tok;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static ResolvedSpotify resolveViaWebApi(String type, String id, String token) throws IOException, InterruptedException {
        if ("track".equals(type)) {
            JsonObject obj = apiGet("https://api.spotify.com/v1/tracks/" + id, token);
            RadioTrackSpec spec = parseApiTrack(obj);
            return new ResolvedSpotify(spec.displayTitle(), List.of(spec));
        }
        if ("album".equals(type)) {
            JsonObject album = apiGet("https://api.spotify.com/v1/albums/" + id, token);
            String name = stringOrDefault(album, "name", "Spotify Album");
            List<RadioTrackSpec> tracks = new ArrayList<>();
            JsonObject tracksObj = album.getAsJsonObject("tracks");
            if (tracksObj != null && tracksObj.has("items")) {
                for (JsonElement el : tracksObj.getAsJsonArray("items")) {
                    if (tracks.size() >= MAX_TRACKS) break;
                    if (el.isJsonObject()) tracks.add(parseApiTrack(el.getAsJsonObject()));
                }
            }
            return new ResolvedSpotify(name, List.copyOf(tracks));
        }
        // Playlist with pagination up to MAX_TRACKS.
        JsonObject playlist = apiGet("https://api.spotify.com/v1/playlists/" + id
                + "?fields=name,tracks(items(track(id,name,duration_ms,artists(name),external_ids(isrc))),next)", token);
        String name = stringOrDefault(playlist, "name", "Spotify Playlist");
        List<RadioTrackSpec> tracks = new ArrayList<>();
        JsonObject page = playlist.has("tracks") && playlist.get("tracks").isJsonObject()
                ? playlist.getAsJsonObject("tracks") : null;
        while (page != null && tracks.size() < MAX_TRACKS) {
            if (page.has("items") && page.get("items").isJsonArray()) {
                for (JsonElement el : page.getAsJsonArray("items")) {
                    if (tracks.size() >= MAX_TRACKS) break;
                    if (!el.isJsonObject()) continue;
                    JsonObject item = el.getAsJsonObject();
                    if (!item.has("track") || !item.get("track").isJsonObject()) continue;
                    tracks.add(parseApiTrack(item.getAsJsonObject("track")));
                }
            }
            String next = stringOrNull(page, "next");
            page = (next != null && !next.isBlank() && tracks.size() < MAX_TRACKS) ? apiGet(next, token) : null;
        }
        return new ResolvedSpotify(name, List.copyOf(tracks));
    }

    private static JsonObject apiGet(String url, String token) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IOException("Spotify API HTTP " + resp.statusCode());
        }
        return JsonParser.parseString(resp.body()).getAsJsonObject();
    }

    private static RadioTrackSpec parseApiTrack(JsonObject track) {
        String id = stringOrDefault(track, "id", "");
        String title = stringOrDefault(track, "name", "Unknown Track");
        long durationMs = track.has("duration_ms") && !track.get("duration_ms").isJsonNull()
                ? track.get("duration_ms").getAsLong() : 0L;
        StringBuilder artists = new StringBuilder();
        if (track.has("artists") && track.get("artists").isJsonArray()) {
            for (JsonElement a : track.getAsJsonArray("artists")) {
                if (!a.isJsonObject()) continue;
                String aname = stringOrNull(a.getAsJsonObject(), "name");
                if (aname != null && !aname.isBlank()) {
                    if (!artists.isEmpty()) artists.append(", ");
                    artists.append(aname);
                }
            }
        }
        String isrc = null;
        if (track.has("external_ids") && track.get("external_ids").isJsonObject()) {
            isrc = stringOrNull(track.getAsJsonObject("external_ids"), "isrc");
        }
        String key = !id.isEmpty() ? "sp:" + id : "sp:" + (artists + " - " + title).toLowerCase(java.util.Locale.ROOT);
        return new RadioTrackSpec(title, artists.toString(), durationMs, isrc, null, key);
    }

    private static ResolvedSpotify resolveViaEmbed(String type, String id) throws IOException, InterruptedException {
        String embedUrl = "https://open.spotify.com/embed/" + type + "/" + id;
        HttpRequest req = HttpRequest.newBuilder(URI.create(embedUrl))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .GET()
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IOException("Spotify embed HTTP " + resp.statusCode());
        }
        Matcher m = NEXT_DATA.matcher(resp.body());
        if (!m.find()) {
            throw new IOException("Spotify embed page did not contain track data");
        }
        JsonObject root = JsonParser.parseString(m.group(1)).getAsJsonObject();
        JsonObject entity = navigate(root, "props", "pageProps", "state", "data", "entity");
        if (entity == null) {
            throw new IOException("Spotify embed JSON missing entity node");
        }
        String name = stringOrDefault(entity, "name", stringOrDefault(entity, "title", "Spotify"));
        List<RadioTrackSpec> tracks = new ArrayList<>();
        if (entity.has("trackList") && entity.get("trackList").isJsonArray()) {
            JsonArray list = entity.getAsJsonArray("trackList");
            for (JsonElement el : list) {
                if (tracks.size() >= MAX_TRACKS) break;
                if (!el.isJsonObject()) continue;
                JsonObject t = el.getAsJsonObject();
                String title = stringOrDefault(t, "title", "");
                if (title.isBlank()) continue;
                String artist = stringOrDefault(t, "subtitle", "");
                // Spotify embed uses non-breaking spaces in multi-artist subtitles sometimes.
                artist = artist.replace('\u00A0', ' ').trim();
                long duration = t.has("duration") && !t.get("duration").isJsonNull() ? t.get("duration").getAsLong() : 0L;
                String uri = stringOrDefault(t, "uri", "");
                String key = !uri.isBlank() ? uri : "sp:" + (artist + " - " + title).toLowerCase(java.util.Locale.ROOT);
                tracks.add(new RadioTrackSpec(title, artist, duration, null, null, key));
            }
        } else if ("track".equals(type)) {
            String title = stringOrDefault(entity, "name", stringOrDefault(entity, "title", ""));
            if (!title.isBlank()) {
                StringBuilder artists = new StringBuilder();
                if (entity.has("artists") && entity.get("artists").isJsonArray()) {
                    for (JsonElement a : entity.getAsJsonArray("artists")) {
                        if (!a.isJsonObject()) continue;
                        String aname = stringOrNull(a.getAsJsonObject(), "name");
                        if (aname != null && !aname.isBlank()) {
                            if (!artists.isEmpty()) artists.append(", ");
                            artists.append(aname);
                        }
                    }
                } else {
                    String sub = stringOrNull(entity, "subtitle");
                    if (sub != null) artists.append(sub.replace('\u00A0', ' ').trim());
                }
                long duration = entity.has("duration") && !entity.get("duration").isJsonNull()
                        ? entity.get("duration").getAsLong() : 0L;
                tracks.add(new RadioTrackSpec(title, artists.toString(), duration, null, null, "sp:" + id));
            }
        }
        return new ResolvedSpotify(name, List.copyOf(tracks));
    }

    private static ResolvedSpotify resolveTrackViaOembed(String id) throws IOException, InterruptedException {
        String encoded = URLEncoder.encode("https://open.spotify.com/track/" + id, StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://open.spotify.com/oembed?url=" + encoded))
                .timeout(Duration.ofSeconds(8))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            return new ResolvedSpotify("Spotify", List.of());
        }
        JsonObject obj = JsonParser.parseString(resp.body()).getAsJsonObject();
        String title = stringOrDefault(obj, "title", "").trim();
        if (title.isEmpty()) {
            return new ResolvedSpotify("Spotify", List.of());
        }
        return new ResolvedSpotify(title, List.of(new RadioTrackSpec(title, "", 0L, null, null, "sp:" + id)));
    }

    @Nullable
    private static JsonObject navigate(JsonObject root, String... keys) {
        JsonObject cur = root;
        for (String key : keys) {
            if (cur == null || !cur.has(key) || !cur.get(key).isJsonObject()) return null;
            cur = cur.getAsJsonObject(key);
        }
        return cur;
    }

    @Nullable
    private static String stringOrNull(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) return null;
        return obj.get(key).getAsString();
    }

    private static String stringOrDefault(JsonObject obj, String key, String fallback) {
        String value = stringOrNull(obj, key);
        return value == null ? fallback : value;
    }
}
