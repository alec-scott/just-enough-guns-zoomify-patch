package ttv.migami.jeg.vehicle.ai;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import javax.annotation.Nullable;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.network.EnemyContactsPayload;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Long-range enemy contacts: where each live enemy raid vehicle is, from the raid's own records, for aircraft crews out to
 * their seeker range (the A-10's 400 blocks, the Mi-28's 384). Far beyond the server's view and simulation distance the
 * vehicles themselves are not loaded, so nothing is read from the world: each enemy vehicle writes its own entry as it
 * ticks (and it is kept, frozen where the vehicle stopped, while its chunk is unloaded), and the entry goes when the
 * vehicle is killed or discarded. No chunk is ever loaded or kept loaded for a contact.
 * <p>
 * Once a second every player crewing an aircraft is sent the contacts within its seek range ({@link EnemyContactsPayload}):
 * the client draws a stand-in model and a HUD marker for each contact it has no real entity for, and the seek key and the
 * Mavericks' hold-fire lock can lock one as a point ({@link #find}): the missile flies to it, the missile's own chunk
 * ticket loads the ground ahead of it, and it homes on the real vehicle once that is loaded
 * (VehicleMissileEntity#setTargetContact).
 * <p>
 * Line of sight to a contact is checked through the chunks the server has loaded only; past them the lock is a radar lock
 * (reading an unloaded block would load its chunk).
 */
public final class EnemyContacts {
    public static final int SEND_INTERVAL_TICKS = 20;
    /** A contact whose chunk is loaded but whose vehicle has not been there for this long is dropped (killed while saved). */
    private static final int STALE_TICKS = 100;
    /** Moved this far since the last save mark: marked to save again. */
    private static final double SAVE_MOVE_SQR = 4.0D;
    private static int nextId = 1;
    /** Measured cost, for the server-cost check: nanoseconds spent in {@link #track} and {@link #send}, and calls. */
    public static long trackNanos, trackCalls, sendNanos, sendCalls, sentPackets;
    public static boolean measure;

    private EnemyContacts() {}

    /** One enemy vehicle as last seen. */
    public static final class Contact {
        public final int id;
        public final UUID uuid;
        Identifier kind;
        boolean air;
        double x, y, z;
        float yaw;
        float height;
        double savedX, savedY, savedZ;
        int missingTicks;

        Contact(UUID uuid, Identifier kind, boolean air, double x, double y, double z, float yaw, float height) {
            this.id = nextId++;
            this.uuid = uuid;
            this.kind = kind;
            this.air = air;
            this.x = this.savedX = x;
            this.y = this.savedY = y;
            this.z = this.savedZ = z;
            this.yaw = yaw;
            this.height = height;
        }

        public Identifier kind() {
            return this.kind;
        }

        public boolean air() {
            return this.air;
        }

        /** Where a lock on it aims: the middle of its hull box. */
        public Vec3 centre() {
            return new Vec3(this.x, this.y + this.height * 0.5D, this.z);
        }

        EnemyContactsPayload.Entry entry() {
            return new EnemyContactsPayload.Entry(this.id, this.uuid, this.kind.toString(), this.x, (float) this.y, this.z, this.yaw, this.height, this.air);
        }
    }

    /** Each enemy vehicle, every tick it ticks: its entry, made or moved. Allocates nothing once the entry exists. */
    public static void track(ServerLevel level, VehicleEntity vehicle) {
        long start = measure ? System.nanoTime() : 0L;
        Store store = store(level);
        Contact contact = store.contacts.get(vehicle.getUUID());
        if (contact == null) {
            VehicleType type = vehicle.vehicleData().defaults().vehicleType();
            contact = new Contact(vehicle.getUUID(), vehicle.vehicleDataId(), type == VehicleType.HELICOPTER || type == VehicleType.AIRCRAFT,
                    vehicle.getX(), vehicle.getY(), vehicle.getZ(), vehicle.getYRot(), vehicle.getBbHeight());
            store.contacts.put(contact.uuid, contact);
            store.setDirty();
        } else {
            contact.x = vehicle.getX();
            contact.y = vehicle.getY();
            contact.z = vehicle.getZ();
            contact.yaw = vehicle.getYRot();
            contact.missingTicks = 0;
            double dx = contact.x - contact.savedX, dy = contact.y - contact.savedY, dz = contact.z - contact.savedZ;
            if (dx * dx + dy * dy + dz * dz > SAVE_MOVE_SQR) {
                contact.savedX = contact.x;
                contact.savedY = contact.y;
                contact.savedZ = contact.z;
                store.setDirty();
            }
        }
        if (measure) {
            trackNanos += System.nanoTime() - start;
            trackCalls++;
        }
    }

    /** An enemy vehicle left its level: killed or discarded (or moved to another level) loses its entry; unloaded keeps it. */
    public static void onUnload(Entity entity, ServerLevel level) {
        if (!(entity instanceof VehicleEntity) || entity.getRemovalReason() == null) {
            return;
        }
        Entity.RemovalReason reason = entity.getRemovalReason();
        if (reason.shouldDestroy() || reason == Entity.RemovalReason.CHANGED_DIMENSION) {
            forget(level, entity.getUUID());
        }
    }

    public static void forget(ServerLevel level, UUID uuid) {
        Store store = store(level);
        if (store.contacts.remove(uuid) != null) {
            store.setDirty();
        }
    }

    @Nullable
    public static Contact get(ServerLevel level, UUID uuid) {
        return store(level).contacts.get(uuid);
    }

    /** The contacts in this level now, for checks. */
    public static List<Contact> all(ServerLevel level) {
        return new ArrayList<>(store(level).contacts.values());
    }

    /** End of each server tick: once a second, the contacts to each aircraft crew, and stale entries dropped. */
    public static void onServerTick(MinecraftServer server) {
        if (server.getTickCount() % SEND_INTERVAL_TICKS != 0) {
            return;
        }
        long start = measure ? System.nanoTime() : 0L;
        for (ServerLevel level : server.getAllLevels()) {
            send(level);
        }
        if (measure) {
            sendNanos += System.nanoTime() - start;
            sendCalls++;
        }
    }

    private static void send(ServerLevel level) {
        List<ServerPlayer> players = level.players();
        if (players.isEmpty()) {
            return;
        }
        Store store = store(level);
        if (!store.contacts.isEmpty()) {
            dropStale(level, store);
        }
        for (ServerPlayer player : players) {
            if (!(player.getRootVehicle() instanceof VehicleEntity aircraft) || !isAircraft(aircraft)
                    || !ServerPlayNetworking.canSend(player, EnemyContactsPayload.TYPE)) {
                continue;
            }
            double range = aircraft.contactRange();
            double rangeSqr = range * range;
            List<EnemyContactsPayload.Entry> entries = new ArrayList<>();
            for (Contact contact : store.contacts.values()) {
                if (contact.uuid.equals(aircraft.getUUID())) {
                    continue;
                }
                double dx = contact.x - aircraft.getX(), dy = contact.y - aircraft.getY(), dz = contact.z - aircraft.getZ();
                if (dx * dx + dy * dy + dz * dz <= rangeSqr) {
                    entries.add(contact.entry());
                }
            }
            ServerPlayNetworking.send(player, new EnemyContactsPayload(entries));
            sentPackets++;
        }
    }

    /** Entries whose chunk is loaded and ticking but whose vehicle is not there (removed while the world was saved). */
    private static void dropStale(ServerLevel level, Store store) {
        Iterator<Contact> it = store.contacts.values().iterator();
        while (it.hasNext()) {
            Contact contact = it.next();
            if (level.getEntity(contact.uuid) != null || !level.isPositionEntityTicking(BlockPos.containing(contact.x, contact.y, contact.z))) {
                contact.missingTicks = 0;
                continue;
            }
            contact.missingTicks += SEND_INTERVAL_TICKS;
            if (contact.missingTicks >= STALE_TICKS) {
                it.remove();
                store.setDirty();
            }
        }
    }

    public static boolean isAircraft(VehicleEntity vehicle) {
        VehicleType type = vehicle.vehicleData().defaults().vehicleType();
        return type == VehicleType.HELICOPTER || type == VehicleType.AIRCRAFT;
    }

    /**
     * The contact a lock looking along {@code view} from {@code eye} would take: inside the lock cone and range, nearest the
     * middle of the view, in sight through loaded terrain, and only one whose vehicle the server has not loaded (a loaded
     * one is found as an entity).
     */
    @Nullable
    public static Contact find(ServerLevel level, Entity self, Vec3 eye, Vec3 view, double range, double minDot, Predicate<Contact> lockable) {
        Store store = store(level);
        if (store.contacts.isEmpty()) {
            return null;
        }
        Contact best = null;
        double bestDot = minDot;
        for (Contact contact : store.contacts.values()) {
            if (contact.uuid.equals(self.getUUID()) || !lockable.test(contact)) {
                continue;
            }
            double dot = coneDot(contact, eye, view, range);
            if (dot > bestDot && level.getEntity(contact.uuid) == null && clearSight(level, eye, contact.centre())) {
                bestDot = dot;
                best = contact;
            }
        }
        return best;
    }

    /** A lock on {@code uuid} still holds: the contact is there, unloaded, inside the cone and range and in sight. */
    @Nullable
    public static Contact held(ServerLevel level, @Nullable UUID uuid, Vec3 eye, Vec3 view, double range, double minDot) {
        if (uuid == null) {
            return null;
        }
        Contact contact = store(level).contacts.get(uuid);
        if (contact == null || level.getEntity(uuid) != null || coneDot(contact, eye, view, range) <= minDot
                || !clearSight(level, eye, contact.centre())) {
            return null;
        }
        return contact;
    }

    private static double coneDot(Contact contact, Vec3 eye, Vec3 view, double range) {
        double dx = contact.x - eye.x, dy = contact.y + contact.height * 0.5D - eye.y, dz = contact.z - eye.z;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance <= 1.0D || distance > range) {
            return -2.0D;
        }
        return (dx * view.x + dy * view.y + dz * view.z) / distance;
    }

    /**
     * No solid block between the two points in the chunks the server has loaded. Unloaded chunks are taken as clear: reading
     * them would load them. Stops two blocks short of the target (the ground it stands on).
     */
    public static boolean clearSight(ServerLevel level, Vec3 from, Vec3 to) {
        Vec3 path = to.subtract(from);
        double length = path.length();
        if (length < 3.0D) {
            return true;
        }
        Vec3 step = path.scale(0.5D / length);
        int steps = Mth.floor((length - 2.0D) / 0.5D);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        long lastChunk = Long.MIN_VALUE;
        LevelChunk chunk = null;
        double x = from.x, y = from.y, z = from.z;
        for (int i = 0; i < steps; i++) {
            x += step.x;
            y += step.y;
            z += step.z;
            int bx = Mth.floor(x), by = Mth.floor(y), bz = Mth.floor(z);
            if (level.isOutsideBuildHeight(by)) {
                continue;
            }
            long key = ((long) (bx >> 4) << 32) ^ ((bz >> 4) & 0xFFFFFFFFL);
            if (key != lastChunk) {
                lastChunk = key;
                chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
            }
            if (chunk == null) {
                continue;
            }
            cursor.set(bx, by, bz);
            BlockState state = chunk.getBlockState(cursor);
            if (!state.isAir() && !state.getCollisionShape(level, cursor).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static final Map<ServerLevel, Store> STORES = new java.util.IdentityHashMap<>();

    private static Store store(ServerLevel level) {
        Store store = STORES.get(level);
        if (store == null) {
            store = level.getDataStorage().computeIfAbsent(Store.TYPE);
            STORES.put(level, store);
        }
        return store;
    }

    /** The server stopped: its levels' stores go with it. */
    public static void clear() {
        STORES.clear();
    }

    record Saved(UUID uuid, String kind, boolean air, double x, double y, double z, float yaw, float height) {
        static final Codec<Saved> CODEC = RecordCodecBuilder.create(i -> i.group(
                UUIDUtil.STRING_CODEC.fieldOf("uuid").forGetter(Saved::uuid),
                Codec.STRING.fieldOf("kind").forGetter(Saved::kind),
                Codec.BOOL.fieldOf("air").forGetter(Saved::air),
                Codec.DOUBLE.fieldOf("x").forGetter(Saved::x),
                Codec.DOUBLE.fieldOf("y").forGetter(Saved::y),
                Codec.DOUBLE.fieldOf("z").forGetter(Saved::z),
                Codec.FLOAT.fieldOf("yaw").forGetter(Saved::yaw),
                Codec.FLOAT.fieldOf("height").forGetter(Saved::height)).apply(i, Saved::new));
    }

    /** A level's contacts, saved with it so far enemies are still known after a restart. */
    static final class Store extends SavedData {
        static final Codec<Store> CODEC = Saved.CODEC.listOf().xmap(Store::new, Store::saved);
        static final SavedDataType<Store> TYPE = new SavedDataType<>(Reference.id("enemy_vehicle_contacts"), Store::new, CODEC, null);
        final Map<UUID, Contact> contacts = new HashMap<>();

        Store() {}

        Store(List<Saved> saved) {
            for (Saved s : saved) {
                Identifier kind = Identifier.tryParse(s.kind());
                if (kind != null) {
                    this.contacts.put(s.uuid(), new Contact(s.uuid(), kind, s.air(), s.x(), s.y(), s.z(), s.yaw(), s.height()));
                }
            }
        }

        List<Saved> saved() {
            List<Saved> out = new ArrayList<>(this.contacts.size());
            for (Contact c : this.contacts.values()) {
                out.add(new Saved(c.uuid, c.kind.toString(), c.air, c.x, c.y, c.z, c.yaw, c.height));
            }
            return out;
        }
    }
}
