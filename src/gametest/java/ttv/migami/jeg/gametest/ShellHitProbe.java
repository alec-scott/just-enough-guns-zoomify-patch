package ttv.migami.jeg.gametest;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;

/**
 * Dev game tests only. Read-only record of every hurtServer call on a JEG vehicle whose direct damage entity is a cannon
 * shell: victim, shell, launcher and the hull health before and after. It never alters a return value or an amount.
 */
public final class ShellHitProbe {
    public record Hit(long tick, UUID victim, int victimId, String victimType, UUID shell, int shellId, int launcherId,
                      int ownerId, float amount, float before, float after, boolean returned, boolean removed) {
        public boolean applied() {
            return returned && (after < before || removed);
        }
    }

    public static volatile boolean active;
    public static final List<Hit> HITS = new CopyOnWriteArrayList<>();
    private static final ThreadLocal<Deque<Object[]>> PENDING = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Field LAUNCHER = field("launcherId");
    private static final Field OWNER = field("ownerId");

    private ShellHitProbe() {}

    public static void begin(VehicleEntity victim, DamageSource source, float amount) {
        if (!active || !(source.getDirectEntity() instanceof ShellEntity shell)) {
            PENDING.get().push(new Object[0]);
            return;
        }
        PENDING.get().push(new Object[]{shell, amount, victim.vehicleHealth()});
    }

    public static void end(VehicleEntity victim, boolean returned) {
        Object[] pending = PENDING.get().poll();
        if (pending == null || pending.length == 0) return;
        ShellEntity shell = (ShellEntity) pending[0];
        HITS.add(new Hit(victim.level().getGameTime(), victim.getUUID(), victim.getId(), victim.getType().toShortString(), shell.getUUID(),
                shell.getId(), read(LAUNCHER, shell), read(OWNER, shell), (float) pending[1], (float) pending[2], victim.vehicleHealth(),
                returned, victim.isRemoved() || victim.isWrecked()));
    }

    private static Field field(String name) {
        try {
            Field f = ShellEntity.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static int read(Field f, Entity shell) {
        try {
            return (int) f.get(shell);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }
}
