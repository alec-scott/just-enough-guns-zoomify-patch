package ttv.migami.jeg.vehicle.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ttv.migami.jeg.Reference;

/**
 * A player became a helicopter's pilot: the server's whole state of it at that moment, sent once to that player only
 * (NetworkHandler.broadcastTakeoverVehicleState). The new pilot's client applies all of it and starts its flight from it
 * (VehicleEntity.beginHelicopterTakeover), as the server seeded its own flight state from the same values. Everyone else
 * gets the ordinary vehicle state, so VehicleStatePayload's wire layout is unchanged.
 */
public record VehicleTakeoverPayload(int vehicleId, double x, double y, double z, double motionX, double motionY, double motionZ,
                                     float yaw, float pitch, float roll) implements CustomPacketPayload {
    public static final Type<VehicleTakeoverPayload> TYPE = new Type<>(Reference.id("vehicle_takeover"));
    public static final StreamCodec<RegistryFriendlyByteBuf, VehicleTakeoverPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeInt(payload.vehicleId());
                buf.writeDouble(payload.x());
                buf.writeDouble(payload.y());
                buf.writeDouble(payload.z());
                buf.writeDouble(payload.motionX());
                buf.writeDouble(payload.motionY());
                buf.writeDouble(payload.motionZ());
                buf.writeFloat(payload.yaw());
                buf.writeFloat(payload.pitch());
                buf.writeFloat(payload.roll());
            },
            buf -> new VehicleTakeoverPayload(
                    buf.readInt(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readDouble(),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readFloat()
            )
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
