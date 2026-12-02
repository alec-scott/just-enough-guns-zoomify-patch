package ttv.migami.jeg.vehicle.radio;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;

/**
 * Batched 20 ms Opus frames (48 kHz) broadcast from a vehicle's radio to players within earshot, carrying
 * the vehicle's world position, velocity, loudness, and cab-enclosure flag so listeners beyond entity
 * tracking range (192 blocks on yftm) hear the same stream with zero handover jump.
 */
public record RadioAudioFramePayload(
        int entityId,
        int generation,
        int sequence,
        Vec3 position,
        Vec3 velocity,
        float radioVolume,
        float externalLoudness,
        boolean paMode,
        boolean enclosedCab,
        List<byte[]> opusFrames
) implements CustomPacketPayload {
    public static final Type<RadioAudioFramePayload> TYPE = new Type<>(Reference.id("vehicle_radio_audio"));
    /** Most 20 ms frames one packet carries (a lagging server sends bigger batches to keep real time). */
    public static final int MAX_FRAMES = 16;

    public static final StreamCodec<RegistryFriendlyByteBuf, RadioAudioFramePayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.entityId);
                buf.writeVarInt(p.generation);
                buf.writeVarInt(p.sequence);
                buf.writeDouble(p.position.x);
                buf.writeDouble(p.position.y);
                buf.writeDouble(p.position.z);
                buf.writeFloat((float) p.velocity.x);
                buf.writeFloat((float) p.velocity.y);
                buf.writeFloat((float) p.velocity.z);
                buf.writeFloat(p.radioVolume);
                buf.writeFloat(p.externalLoudness);
                int flags = (p.paMode ? 1 : 0) | (p.enclosedCab ? 2 : 0);
                buf.writeByte(flags);
                int count = Math.min(MAX_FRAMES, p.opusFrames.size());
                buf.writeByte(count);
                for (int i = 0; i < count; i++) {
                    byte[] frame = p.opusFrames.get(i);
                    buf.writeByteArray(frame);
                }
            },
            buf -> {
                int entityId = buf.readVarInt();
                int generation = buf.readVarInt();
                int sequence = buf.readVarInt();
                Vec3 pos = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
                Vec3 vel = new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat());
                float radioVolume = buf.readFloat();
                float externalLoudness = buf.readFloat();
                int flags = buf.readUnsignedByte();
                boolean paMode = (flags & 1) != 0;
                boolean enclosedCab = (flags & 2) != 0;
                int count = Math.min(MAX_FRAMES, buf.readUnsignedByte());
                List<byte[]> frames = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    frames.add(buf.readByteArray(4096));
                }
                return new RadioAudioFramePayload(
                        entityId, generation, sequence, pos, vel,
                        radioVolume, externalLoudness, paMode, enclosedCab, List.copyOf(frames)
                );
            }
    );

    @Override
    public Type<RadioAudioFramePayload> type() {
        return TYPE;
    }
}
