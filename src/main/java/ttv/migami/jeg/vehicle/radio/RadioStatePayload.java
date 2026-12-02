package ttv.migami.jeg.vehicle.radio;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ttv.migami.jeg.Reference;

/**
 * Server-to-client snapshot of a vehicle radio's playback state, active track, and (when requested or changed)
 * queue entries for the in-vehicle radio console and HUD.
 */
public record RadioStatePayload(
        int entityId,
        boolean active,
        boolean playing,
        boolean loading,
        boolean shuffle,
        int repeatMode,
        boolean paMode,
        float volume,
        String sourceUrl,
        String playlistName,
        String statusText,
        int currentIndex,
        String currentTitle,
        String currentArtist,
        long positionMs,
        long durationMs,
        int queueSize,
        boolean includesQueue,
        List<TrackEntry> queue
) implements CustomPacketPayload {
    public static final Type<RadioStatePayload> TYPE = new Type<>(Reference.id("vehicle_radio_state"));

    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_QUEUE = 1;
    public static final int REPEAT_TRACK = 2;

    public record TrackEntry(int index, String title, String artist, long durationMs) {}

    public static final StreamCodec<RegistryFriendlyByteBuf, RadioStatePayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.entityId);
                int flags = (p.active ? 1 : 0)
                        | (p.playing ? 2 : 0)
                        | (p.loading ? 4 : 0)
                        | (p.shuffle ? 8 : 0)
                        | (p.paMode ? 16 : 0)
                        | (p.includesQueue ? 32 : 0);
                buf.writeByte(flags);
                buf.writeByte(p.repeatMode);
                buf.writeFloat(p.volume);
                buf.writeUtf(safe(p.sourceUrl, 512), 512);
                buf.writeUtf(safe(p.playlistName, 128), 128);
                buf.writeUtf(safe(p.statusText, 160), 160);
                buf.writeVarInt(p.currentIndex);
                buf.writeUtf(safe(p.currentTitle, 160), 160);
                buf.writeUtf(safe(p.currentArtist, 128), 128);
                buf.writeVarLong(Math.max(0L, p.positionMs));
                buf.writeVarLong(Math.max(0L, p.durationMs));
                buf.writeVarInt(p.queueSize);
                if (p.includesQueue) {
                    int count = Math.min(100, p.queue.size());
                    buf.writeVarInt(count);
                    for (int i = 0; i < count; i++) {
                        TrackEntry e = p.queue.get(i);
                        buf.writeVarInt(e.index);
                        buf.writeUtf(safe(e.title, 128), 128);
                        buf.writeUtf(safe(e.artist, 96), 96);
                        buf.writeVarLong(Math.max(0L, e.durationMs));
                    }
                }
            },
            buf -> {
                int entityId = buf.readVarInt();
                int flags = buf.readUnsignedByte();
                boolean active = (flags & 1) != 0;
                boolean playing = (flags & 2) != 0;
                boolean loading = (flags & 4) != 0;
                boolean shuffle = (flags & 8) != 0;
                boolean paMode = (flags & 16) != 0;
                boolean includesQueue = (flags & 32) != 0;
                int repeatMode = buf.readUnsignedByte();
                float volume = buf.readFloat();
                String sourceUrl = buf.readUtf(512);
                String playlistName = buf.readUtf(128);
                String statusText = buf.readUtf(160);
                int currentIndex = buf.readVarInt();
                String currentTitle = buf.readUtf(160);
                String currentArtist = buf.readUtf(128);
                long positionMs = buf.readVarLong();
                long durationMs = buf.readVarLong();
                int queueSize = buf.readVarInt();
                List<TrackEntry> queue = List.of();
                if (includesQueue) {
                    int count = Math.min(100, buf.readVarInt());
                    List<TrackEntry> entries = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        entries.add(new TrackEntry(
                                buf.readVarInt(),
                                buf.readUtf(128),
                                buf.readUtf(96),
                                buf.readVarLong()
                        ));
                    }
                    queue = List.copyOf(entries);
                }
                return new RadioStatePayload(
                        entityId, active, playing, loading, shuffle, repeatMode, paMode, volume,
                        sourceUrl, playlistName, statusText, currentIndex, currentTitle, currentArtist,
                        positionMs, durationMs, queueSize, includesQueue, queue
                );
            }
    );

    private static String safe(String value, int maxLen) {
        if (value == null) return "";
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    @Override
    public Type<RadioStatePayload> type() {
        return TYPE;
    }
}
