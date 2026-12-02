package ttv.migami.jeg.vehicle.radio;

import javax.annotation.Nullable;

/**
 * One track entry in a vehicle's radio queue. For YouTube/HTTP tracks {@code directIdentifier} is already
 * directly loadable by LavaPlayer; for Spotify tracks it is null until lazily matched onto YouTube Music.
 */
public record RadioTrackSpec(
        String title,
        String artist,
        long durationMs,
        @Nullable String isrc,
        @Nullable String directIdentifier,
        String cacheKey
) {
    public String displayTitle() {
        return this.title == null || this.title.isBlank() ? "Unknown Track" : this.title;
    }

    public String displayArtist() {
        return this.artist == null ? "" : this.artist;
    }
}
