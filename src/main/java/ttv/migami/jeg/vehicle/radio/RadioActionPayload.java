package ttv.migami.jeg.vehicle.radio;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ttv.migami.jeg.Reference;

/**
 * Client-to-server vehicle radio control: load a Spotify/YouTube/HTTP URL or search query, skip, shuffle,
 * toggle play/pause, switch cab stereo vs external PA speaker, or request the full queue state.
 */
public record RadioActionPayload(int entityId, Action action, String text, int index, float value)
        implements CustomPacketPayload {
    public static final Type<RadioActionPayload> TYPE = new Type<>(Reference.id("vehicle_radio_action"));

    public enum Action {
        LOAD_URL,
        PLAY_PAUSE,
        STOP,
        SKIP_NEXT,
        SKIP_PREV,
        JUMP_INDEX,
        TOGGLE_SHUFFLE,
        CYCLE_REPEAT,
        SET_VOLUME,
        TOGGLE_PA,
        REQUEST_STATE;

        static Action byOrdinal(int ordinal) {
            Action[] all = values();
            return ordinal >= 0 && ordinal < all.length ? all[ordinal] : REQUEST_STATE;
        }
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, RadioActionPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.entityId);
                buf.writeByte(p.action.ordinal());
                buf.writeUtf(p.text == null ? "" : p.text, 512);
                buf.writeVarInt(p.index);
                buf.writeFloat(p.value);
            },
            buf -> new RadioActionPayload(
                    buf.readVarInt(),
                    Action.byOrdinal(buf.readUnsignedByte()),
                    buf.readUtf(512),
                    buf.readVarInt(),
                    buf.readFloat()
            )
    );

    public static RadioActionPayload simple(int entityId, Action action) {
        return new RadioActionPayload(entityId, action, "", 0, 0.0F);
    }

    public static RadioActionPayload loadUrl(int entityId, String url) {
        return new RadioActionPayload(entityId, Action.LOAD_URL, url == null ? "" : url, 0, 0.0F);
    }

    public static RadioActionPayload jump(int entityId, int index) {
        return new RadioActionPayload(entityId, Action.JUMP_INDEX, "", index, 0.0F);
    }

    public static RadioActionPayload volume(int entityId, float volume) {
        return new RadioActionPayload(entityId, Action.SET_VOLUME, "", 0, volume);
    }

    @Override
    public Type<RadioActionPayload> type() {
        return TYPE;
    }
}
