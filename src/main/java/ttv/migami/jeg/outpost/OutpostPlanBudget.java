package ttv.migami.jeg.outpost;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;

/**
 * Spreads {@link OutpostPursuit} route searches across ticks, so that drivers wanting one on the same tick (every yard
 * in a level when players cross the replan distance together) never search all at once. Server thread only.
 *
 * <p>Each level grants at most {@value #PER_TICK} searches a tick, whatever the number of yards or drivers. Requests
 * queue first come, first served: a driver is granted only while it is among the first {@value #PER_TICK} live
 * requests, so with {@code n} drivers waiting none waits much more than {@code n / PER_TICK} ticks and nobody can
 * jump the queue. A driver asks again every tick while it waits. A request not renewed for a tick (the driver
 * stopped, was released or no longer needs a search) is dropped. A level's queue is dropped once it goes a tick
 * without requests, and queues are held weakly by level, so idle or unloaded levels keep nothing. While a search waits, the driver
 * keeps driving its current route under the per-tick swept-hull check.
 */
final class OutpostPlanBudget {
    static final int PER_TICK = 2;
    private static final Map<ServerLevel, Queue> QUEUES = new WeakHashMap<>();

    private static final class Queue {
        long tick = Long.MIN_VALUE;
        int used;
        /** Waiting drivers in arrival order, with the last tick each asked. */
        final LinkedHashMap<Object, Long> waiting = new LinkedHashMap<>();
    }

    private OutpostPlanBudget() {}

    /** Whether {@code who} may run its search now. Call once a tick while it wants one, until granted. */
    static boolean grant(ServerLevel level, long now, Object who) {
        Queue q = QUEUES.get(level);
        if (q == null || q.tick != now) {
            // A new tick: drop queues of other levels that went quiet, with their stale requests.
            QUEUES.values().removeIf(other -> other.tick < now - 1);
            q = QUEUES.computeIfAbsent(level, l -> new Queue());
            if (q.tick != now) {
                q.tick = now;
                q.used = 0;
                q.waiting.values().removeIf(asked -> asked < now - 1);
            }
        }
        q.waiting.put(who, now);
        boolean granted = false;
        if (q.used < PER_TICK) {
            int ahead = 0;
            for (Iterator<Map.Entry<Object, Long>> it = q.waiting.entrySet().iterator(); it.hasNext() && ahead < PER_TICK - q.used; ) {
                Map.Entry<Object, Long> e = it.next();
                if (e.getKey() == who) {
                    it.remove();
                    q.used++;
                    granted = true;
                    break;
                }
                ahead++;
            }
        }
        return granted;
    }

    /** Requests waiting in a level, for reports and checks. */
    static int waiting(ServerLevel level) {
        Queue q = QUEUES.get(level);
        return q == null ? 0 : q.waiting.size();
    }
}
