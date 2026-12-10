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
 * {@code sizedWarhead} marks a warhead fired from medium or large missile ammunition: its blast always shows the
 * expanding air blast (see {@link #showsAirBlast()}).
 */
public record MissileBlastPayload(Vec3 position, float power, float blastRadius, boolean incendiary, boolean boom, Vec3 velocity,
                                  byte kind, float shockScale, boolean sizedWarhead) implements CustomPacketPayload {
    public static final Type<MissileBlastPayload> TYPE = new Type<>(Reference.id("missile_blast"));
    /** A high-explosive warhead. */
    public static final byte KIND_HE = 0;
    /** A shaped charge (an anti-tank missile): a jet of fire straight ahead. */
    public static final byte KIND_SHAPED = 1;
    /** A shell: its casing sprays fragments out to the sides. */
    public static final byte KIND_SHELL = 2;
    /** A naval gun shell (Mk42, BL-132): same directional spray as {@link #KIND_SHELL}, scoped for naval Photon visuals. */
    public static final byte KIND_NAVAL_SHELL = 3;

    public static boolean isShell(byte kind) {
        return kind == KIND_SHELL || kind == KIND_NAVAL_SHELL;
    }

    /** The least power at which a blast without a size label (shells, rockets, grenades, wrecks) shows the air blast. */
    public static final float HEAVY_BLAST_POWER = 8.0F;

    /**
     * Whether the blast draws the expanding air blast (the bent-light pressure front, its white condensation and the
     * dev-only rim and band). Only medium and large missiles do, by their ammunition, plus heavy unlabelled blasts (the
     * howitzer's and mortar's 8); naval shells never do, and small blasts (rockets, cannon HE, grenades, wrecks, a
     * Maverick's secondary blasts) are judged by their own power (the user, 2026-12-08). The fireball, smoke, dust, boom and
     * jolt are drawn for every blast.
     */
    public boolean showsAirBlast() {
        return this.sizedWarhead || (this.kind != KIND_NAVAL_SHELL && this.power >= HEAVY_BLAST_POWER);
    }

    /** Packed into the kind byte so the packet keeps its original length and older payloads still decode. */
    private static final int SIZED_WARHEAD_FLAG = 0x40;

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
                buf.writeByte(payload.kind | (payload.sizedWarhead ? SIZED_WARHEAD_FLAG : 0));
                buf.writeFloat(payload.shockScale);
            },
            buf -> {
                Vec3 position = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
                float power = buf.readFloat();
                float blastRadius = buf.readFloat();
                boolean incendiary = buf.readBoolean();
                boolean boom = buf.readBoolean();
                Vec3 velocity = new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat());
                byte kind = buf.readByte();
                return new MissileBlastPayload(position, power, blastRadius, incendiary, boom, velocity,
                        (byte) (kind & ~SIZED_WARHEAD_FLAG), buf.readFloat(), (kind & SIZED_WARHEAD_FLAG) != 0);
            }
    );

    public MissileBlastPayload(Vec3 position, float power, float blastRadius, boolean incendiary, boolean boom) {
        this(position, power, blastRadius, incendiary, boom, Vec3.ZERO, KIND_HE, 1.0F, false);
    }

    public MissileBlastPayload(Vec3 position, float power, float blastRadius, boolean incendiary) {
        this(position, power, blastRadius, incendiary, false);
    }

    /** The same blast from a warhead moving at {@code velocity} (blocks per tick). */
    public MissileBlastPayload moving(Vec3 velocity, byte kind) {
        return new MissileBlastPayload(this.position, this.power, this.blastRadius, this.incendiary, this.boom, velocity, kind, this.shockScale,
                this.sizedWarhead);
    }

    /** The same blast with its drawn shockwave scaled. */
    public MissileBlastPayload withShockScale(float scale) {
        return new MissileBlastPayload(this.position, this.power, this.blastRadius, this.incendiary, this.boom, this.velocity, this.kind, scale,
                this.sizedWarhead);
    }

    /** The same blast, marked as from medium or large missile ammunition (or not). */
    public MissileBlastPayload withSizedWarhead(boolean sized) {
        return new MissileBlastPayload(this.position, this.power, this.blastRadius, this.incendiary, this.boom, this.velocity, this.kind,
                this.shockScale, sized);
    }

    @Override
    public Type<MissileBlastPayload> type() {
        return TYPE;
    }
}
