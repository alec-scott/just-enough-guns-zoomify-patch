package ttv.migami.jeg.gametest;

/**
 * Work counters for the server-cost test, bumped by {@code VehicleEntityCostMixin} on the server thread and read by the
 * test through {@code computeOnServer}: how often the per-tick ammo recompute and the lock search ran, and the time spent
 * in the two per-tick collision queries while {@link #timing} is on.
 */
public final class CostCounters {
    public static long rifleAmmoCounts;
    public static long lookTargetSearches;
    public static long heldLockChecks;
    public static long collisionNanos;
    public static boolean timing;
    public static long collisionStart;

    private CostCounters() {}
}
