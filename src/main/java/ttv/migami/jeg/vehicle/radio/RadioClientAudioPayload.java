package ttv.migami.jeg.vehicle.radio;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ttv.migami.jeg.Reference;

/**
 * Client-to-server live Opus audio batch captured locally from a player's desktop Spotify app
 * (Windows WASAPI process loopback + GSMTC metadata). The server relays the frames through
 * {@link RadioAudioFramePayload} to every <em>other</em> player in earshot — never back to the
 * broadcaster — so the broadcaster experiences zero double audio / echo.
 */
public record RadioClientAudioPayload(
        int entityId,
        int generation,
        boolean active,
        boolean playing,
        String title,
        String artist,
        long positionMs,
        long durationMs,
        List<byte[]> opusFrames
) implements CustomPacketPayload {
    public static final Type<RadioClientAudioPayload> TYPE = new Type<>(Reference.id("vehicle_radio_client_audio"));
    public static final int MAX_FRAMES_PER_PACKET = 6;
    public static final int MAX_FRAME_BYTES = 1024;

    public static final StreamCodec<RegistryFriendlyByteBuf, RadioClientAudioPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.entityId);
                buf.writeVarInt(p.generation);
                int flags = (p.active ? 1 : 0) | (p.playing ? 2 : 0);
                buf.writeByte(flags);
                buf.writeUtf(safe(p.title, 160), 160);
                buf.writeUtf(safe(p.artist, 128), 128);
                buf.writeVarLong(Math.max(0L, p.positionMs));
                buf.writeVarLong(Math.max(0L, p.durationMs));
                int count = Math.min(MAX_FRAMES_PER_PACKET, p.opusFrames.size());
                buf.writeByte(count);
                for (int i = 0; i < count; i++) {
                    byte[] frame = p.opusFrames.get(i);
                    buf.writeByteArray(frame.length <= MAX_FRAME_BYTES ? frame : new byte[0]);
                }
            },
            buf -> {
                int entityId = buf.readVarInt();
                int generation = buf.readVarInt();
                int flags = buf.readUnsignedByte();
                boolean active = (flags & 1) != 0;
                boolean playing = (flags & 2) != 0;
                String title = buf.readUtf(160);
                String artist = buf.readUtf(128);
                long positionMs = buf.readVarLong();
                long durationMs = buf.readVarLong();
                int count = Math.min(MAX_FRAMES_PER_PACKET, buf.readUnsignedByte());
                List<byte[]> frames = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    byte[] frame = buf.readByteArray(MAX_FRAME_BYTES);
                    if (frame.length > 0) {
                        frames.add(frame);
                    }
                }
                return new RadioClientAudioPayload(
                        entityId, generation, active, playing,
                        title, artist, positionMs, durationMs, List.copyOf(frames)
                );
            }
    );

    public static RadioClientAudioPayload stop(int entityId, int generation) {
        return new RadioClientAudioPayload(entityId, generation, false, false, "", "", 0L, 0L, List.of());
    }

    /**
     * Releases live client streaming on {@code entityId} and asks the server to hand off the currently playing
     * track to independent server-side playback so the vehicle finishes the song on its own (e.g. when switching
     * your Spotify stream to another vehicle).
     */
    public static RadioClientAudioPayload handoff(int entityId, int generation, String title, String artist,
                                                  long positionMs, long durationMs) {
        return new RadioClientAudioPayload(entityId, generation, false, true, title, artist, positionMs, durationMs, List.of());
    }

    private static String safe(String value, int maxLen) {
        if (value == null) return "";
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    @Override
    public Type<RadioClientAudioPayload> type() {
        return TYPE;
    }
}
