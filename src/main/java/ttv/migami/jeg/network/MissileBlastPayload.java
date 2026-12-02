package ttv.migami.jeg.network;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;

/**
 * A missile warhead going off: clients draw its fireball, smoke, shockwave and debris. {@code power} is the explosion
 * power the blast was made with; {@code blastRadius} how far its damage reaches. With {@code boom} each client plays the
 * blast's sound itself as the shockwave reaches it (flash first, bang later), instead of the server playing it at once.
 * <p>
 * {@code velocity} (blocks per tick, zero for a still charge) and {@code kind} shape the blast by the hit: a moving warhead
 * pushes its blast ahead, a shallow hit throws debris downrange, a shell sprays fragments sideways and a shaped charge fires
 * a jet ahead. {@code shockScale} scales only the drawn shockwave (the Kh-39's is a little smaller than the AGM-65G's).
 */
public record MissileBlastPayload(Vec3 position, float power, float blastRadius, boolean incendiary, boolean boom, Vec3 velocity,
                                  byte kind, float shockScale) implements CustomPacketPayload {
    public static final Type<MissileBlastPayload> TYPE = new Type<>(Reference.id("missile_blast"));
    /** A high-explosive warhead. */
    public static final byte KIND_HE = 0;
    /** A shaped charge (an anti-tank missile): a jet of fire straight ahead. */
    public static final byte KIND_SHAPED = 1;
    /** A shell: its casing sprays fragments out to the sides. */
    public static final byte KIND_SHELL = 2;

    public static final StreamCodec<RegistryFriendlyByteBuf, MissileBlastPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeDouble(payload.position.x);
                buf.writeDouble(payload.position.y);
                buf.writeDouble(payload.position.z);
                buf.writeFloat(payload.power);
                buf.writeFloat(payload.blastRadius);
                buf.writeBoolean(payload.incendiary);
                buf.writeBoolean(payload.boom);
                buf.writeFloat((float) payload.velocity.x);
                buf.writeFloat((float) payload.velocity.y);
                buf.writeFloat((float) payload.velocity.z);
                buf.writeByte(payload.kind);
                buf.writeFloat(payload.shockScale);
            },
            buf -> new MissileBlastPayload(new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                    buf.readFloat(), buf.readFloat(), buf.readBoolean(), buf.readBoolean(),
                    new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()), buf.readByte(), buf.readFloat())
    );

    public MissileBlastPayload(Vec3 position, float power, float blastRadius, boolean incendiary, boolean boom) {
        this(position, power, blastRadius, incendiary, boom, Vec3.ZERO, KIND_HE, 1.0F);
    }

    public MissileBlastPayload(Vec3 position, float power, float blastRadius, boolean incendiary) {
        this(position, power, blastRadius, incendiary, false);
    }

    /** The same blast from a warhead moving at {@code velocity} (blocks per tick). */
    public MissileBlastPayload moving(Vec3 velocity, byte kind) {
        return new MissileBlastPayload(this.position, this.power, this.blastRadius, this.incendiary, this.boom, velocity, kind, this.shockScale);
    }

    /** The same blast with its drawn shockwave scaled. */
    public MissileBlastPayload withShockScale(float scale) {
        return new MissileBlastPayload(this.position, this.power, this.blastRadius, this.incendiary, this.boom, this.velocity, this.kind, scale);
    }

    @Override
    public Type<MissileBlastPayload> type() {
        return TYPE;
    }
}
