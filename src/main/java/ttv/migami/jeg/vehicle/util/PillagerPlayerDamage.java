package ttv.migami.jeg.vehicle.util;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/** One trigger pull, including all its children. Only the server charges damage. */
public final class PillagerPlayerDamage {
    public interface Carrier {
        PillagerPlayerDamage attack();
    }

    public static final PillagerPlayerDamage NONE = new PillagerPlayerDamage(null, null);
    private static final float LIMIT = 6;
    private static final int WINDOW = 10;
    private static final int MAX_ENTRIES = 8192;
    private static final Codec<Map<String, Float>> SPENT = Codec.unboundedMap(Codec.STRING, Codec.FLOAT);
    private static final Map<MinecraftServer, History> HISTORY = new WeakHashMap<>();

    private record Pair(UUID shooter, UUID victim) {}

    private static final class History {
        final LinkedHashMap<Pair, Burst> bursts = new LinkedHashMap<>();
        final LinkedHashMap<UUID, PillagerPlayerDamage> shots = new LinkedHashMap<>();
    }

    private static final class Burst {
        final float[] amounts = new float[WINDOW];
        int last;

        float remaining(int tick) {
            int elapsed = tick - last;
            for (int i = 0; i < Math.min(elapsed, WINDOW); i++) {
                amounts[Math.floorMod(tick - i, WINDOW)] = 0;
            }
            last = tick;
            float left = LIMIT;
            for (float amount : amounts) left -= amount;
            return Math.max(0, left);
        }
    }

    private final UUID shooter;
    private final UUID id;
    private final Map<String, Float> spent = new HashMap<>();

    private PillagerPlayerDamage(UUID shooter, UUID id) {
        this.shooter = shooter;
        this.id = id;
    }

    public static PillagerPlayerDamage shot(Entity shooter) {
        return shooter instanceof Pillager ? ordered(shooter) : NONE;
    }

    public static PillagerPlayerDamage ordered(Entity mount) {
        return mount.level() instanceof ServerLevel ? new PillagerPlayerDamage(mount.getUUID(), UUID.randomUUID()) : NONE;
    }

    public static PillagerPlayerDamage from(DamageSource source) {
        if (source instanceof Carrier carrier) return carrier.attack();
        return source.getDirectEntity() instanceof Carrier carrier ? carrier.attack() : NONE;
    }

    public boolean applies(Entity target) {
        return this != NONE && target instanceof ServerPlayer;
    }

    public void ignite(Entity target, float seconds) {
        // Vanilla burn ticks lose their shooter. Never start an unbudgeted burn on a player.
        if (!applies(target)) target.igniteForSeconds(seconds);
    }

    public boolean hurt(Entity target, DamageSource source, float amount) {
        float damage = limit(target, source, amount);
        return damage > 0 && target.hurtServer((ServerLevel) target.level(), source, damage);
    }

    public float limit(Entity target, DamageSource source, float amount) {
        if (!applies(target) || amount <= 0) return amount;
        // VehiclePassengerDamageEvents redirects the entire hit into the hull.
        if (target.getVehicle() instanceof VehicleEntity vehicle && vehicle.shouldProtectPassenger(target)) return amount;
        ServerLevel level = (ServerLevel) target.level();
        MinecraftServer server = level.getServer();
        History history = HISTORY.computeIfAbsent(server, ignored -> new History());
        history.shots.putLast(id, this);
        if (history.shots.size() > MAX_ENTRIES) history.shots.pollFirstEntry();
        int tick = server.getTickCount();
        var bursts = history.bursts;
        while (!bursts.isEmpty() && tick - bursts.firstEntry().getValue().last >= WINDOW) bursts.pollFirstEntry();
        Pair pair = new Pair(shooter, target.getUUID());
        Burst burst = bursts.remove(pair);
        if (burst == null) burst = new Burst();
        if (bursts.size() >= MAX_ENTRIES) return 0;
        bursts.put(pair, burst);

        String victim = target.getStringUUID();
        float used = spent.getOrDefault(victim, 0F);
        float left = Math.min(LIMIT - used, burst.remaining(tick));
        if (left <= 0 || (used == 0 && spent.size() >= MAX_ENTRIES)) return 0;

        // Reserve before mitigation so a shield or armour can't be defeated by the next pellet.
        float cost = amount;
        if (source.scalesWithDifficulty()) {
            cost = switch (level.getDifficulty()) {
                case HARD -> amount * 1.5F;
                case EASY -> Math.min(amount, amount / 2 + 1);
                case PEACEFUL -> 0;
                default -> amount;
            };
        }
        float charged = Math.min(cost, left);
        spent.put(victim, used + charged);
        burst.amounts[Math.floorMod(tick, WINDOW)] += charged;
        if (cost <= left) return amount;
        if (!source.scalesWithDifficulty()) return left;
        return switch (level.getDifficulty()) {
            case HARD -> left / 1.5F;
            case EASY -> Math.max(left, (left - 1) * 2);
            default -> left;
        };
    }

    public void save(ValueOutput output) {
        if (this == NONE) return;
        output.store("PillagerShooter", UUIDUtil.CODEC, shooter);
        output.store("PillagerShot", UUIDUtil.CODEC, id);
        if (!spent.isEmpty()) output.store("PillagerSpent", SPENT, spent);
    }

    public static PillagerPlayerDamage load(Level level, ValueInput input) {
        UUID shooter = input.read("PillagerShooter", UUIDUtil.CODEC).orElse(null);
        UUID id = input.read("PillagerShot", UUIDUtil.CODEC).orElse(null);
        if (shooter == null || id == null || !(level instanceof ServerLevel serverLevel)) return NONE;
        var shots = HISTORY.computeIfAbsent(serverLevel.getServer(), ignored -> new History()).shots;
        var shot = shots.computeIfAbsent(id, key -> new PillagerPlayerDamage(shooter, key));
        if (shots.size() > MAX_ENTRIES) shots.pollFirstEntry();
        input.read("PillagerSpent", SPENT).ifPresent(values ->
                values.forEach((victim, amount) -> shot.spent.merge(victim, amount, Math::max)));
        return shot;
    }
}
