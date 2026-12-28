package ttv.migami.jeg.entity.monster.phantom;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.LoggerFactory;

final class TerrorRaidScheduler {
    private static final Map<ServerLevel, List<ScheduledTask>> TASKS = new ConcurrentHashMap<>();
    private static boolean registered;

    private TerrorRaidScheduler() {}

    enum Failure {
        DEFEAT, DEATH_IMPACT, SCHEDULED_ACTION;

        private long lastWarning;
        private boolean warned;

        synchronized void warn(ServerLevel level, Object context, Exception cause) {
            long now = System.nanoTime();
            if (warned && now - lastWarning < 60_000_000_000L) {
                return;
            }
            warned = true;
            lastWarning = now;
            LoggerFactory.getLogger(TerrorRaidScheduler.class).warn(
                    "Terror raid failed during {} in {} ({}). Suppressing repeats for 60s",
                    this, level.dimension(), context, cause);
        }
    }

    static void schedule(ServerLevel level, int delayTicks, Runnable action) {
        ensureRegistered();

        if (delayTicks <= 0) {
            action.run();
            return;
        }

        List<ScheduledTask> levelTasks = TASKS.computeIfAbsent(level, ignored -> new CopyOnWriteArrayList<>());
        levelTasks.add(new ScheduledTask(delayTicks, action));
    }

    private static void ensureRegistered() {
        if (!registered) {
            ServerTickEvents.END_SERVER_TICK.register(TerrorRaidScheduler::onServerTick);
            registered = true;
        }
    }

    private static void onServerTick(MinecraftServer server) {
        Iterator<Map.Entry<ServerLevel, List<ScheduledTask>>> iterator = TASKS.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ServerLevel, List<ScheduledTask>> entry = iterator.next();
            ServerLevel level = entry.getKey();
            if (level.getServer() != server) {
                continue;
            }

            List<ScheduledTask> tasks = entry.getValue();
            for (ScheduledTask task : tasks) {
                task.ticks--;
                if (task.ticks <= 0) {
                    try {
                        task.action.run();
                    } catch (Exception e) {
                        Failure.SCHEDULED_ACTION.warn(level, task.action.getClass().getName(), e);
                    }
                    tasks.remove(task);
                }
            }
            if (tasks.isEmpty()) {
                iterator.remove();
            }
        }
    }

    private static final class ScheduledTask {
        private int ticks;
        private final Runnable action;

        private ScheduledTask(int ticks, Runnable action) {
            this.ticks = ticks;
            this.action = action;
        }

        @Override
        public String toString() {
            return "ScheduledTask{ticks=" + ticks + ", action=" + action.getClass().getSimpleName() + "}";
        }
    }
}
