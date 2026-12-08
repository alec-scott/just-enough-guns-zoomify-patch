package ttv.migami.jeg.network;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import ttv.migami.jeg.Reference;

/**
 * Once a second, to a player crewing an aircraft: the enemy vehicles within its seek range (EnemyContacts), about 60 bytes
 * each. {@code uuid} matches the real vehicle when the client has it; {@code id} names the contact for a lock.
 */
public record EnemyContactsPayload(List<Entry> contacts) implements CustomPacketPayload {
    public static final Type<EnemyContactsPayload> TYPE = new Type<>(Reference.id("enemy_contacts"));
    private static final int MAX_CONTACTS = 64;

    public record Entry(int id, UUID uuid, String kind, double x, float y, double z, float yaw, float height, boolean air) {}

    public static final StreamCodec<RegistryFriendlyByteBuf, EnemyContactsPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                int count = Math.min(payload.contacts.size(), MAX_CONTACTS);
                buf.writeVarInt(count);
                for (int i = 0; i < count; i++) {
                    Entry e = payload.contacts.get(i);
                    buf.writeVarInt(e.id);
                    buf.writeUUID(e.uuid);
                    buf.writeUtf(e.kind, 64);
                    buf.writeDouble(e.x);
                    buf.writeFloat(e.y);
                    buf.writeDouble(e.z);
                    buf.writeFloat(e.yaw);
                    buf.writeFloat(e.height);
                    buf.writeBoolean(e.air);
                }
            },
            buf -> {
                int count = Math.min(buf.readVarInt(), MAX_CONTACTS);
                List<Entry> list = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    list.add(new Entry(buf.readVarInt(), buf.readUUID(), buf.readUtf(64), buf.readDouble(), buf.readFloat(),
                            buf.readDouble(), buf.readFloat(), buf.readFloat(), buf.readBoolean()));
                }
                return new EnemyContactsPayload(list);
            }
    );

    @Override
    public Type<EnemyContactsPayload> type() {
        return TYPE;
    }
}
