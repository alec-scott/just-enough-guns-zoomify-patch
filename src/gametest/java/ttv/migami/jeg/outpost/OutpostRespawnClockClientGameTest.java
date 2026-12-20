package ttv.migami.jeg.outpost;

import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

public final class OutpostRespawnClockClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        if (!"1".equals(System.getenv("JEG_OUTPOST_CLOCK"))) return;
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("gamerule spawn_mobs true");
            server.runOnServer(s -> {
                var level = s.overworld();
                OutpostRepairClientGameTest.place(level);
                for (var site : OutpostSites.get(level).all.values()) site.staffed = site.expandedRoster = true;
            });
            context.waitTicks(60);
            server.runCommand("difficulty normal");
            var done = new AtomicBoolean();
            long[] ticks = {-1, -1, -1, -1};
            server.runOnServer(s -> {
                var level = s.overworld();
                var sites = OutpostSites.get(level).loaded;
                var quiet = sites.stream().filter(site -> site.variant == 1).findFirst().orElseThrow();
                var busy = sites.stream().filter(site -> site.variant == 2).findFirst().orElseThrow();
                OutpostVehicles.tick(level, quiet, false);
                OutpostVehicles.tick(level, busy, false);
                var first = quiet.assets.get("yx100");
                var second = busy.assets.get("yx100");
                level.getEntity(first).discard();
                level.getEntity(second).discard();
                long start = level.getGameTime();
                ServerTickEvents.END_LEVEL_TICK.register(current -> {
                    if (done.get() || current != level) return;
                    long elapsed = current.getGameTime() - start;
                    if (elapsed == 5999) {
                        OutpostGuards.alert(level, busy);
                        ticks[0] = quiet.replaceAfter - start;
                        ticks[1] = busy.replaceAfter - start;
                    }
                    if (!first.equals(quiet.assets.get("yx100")) && ticks[2] < 0) ticks[2] = elapsed;
                    if (!second.equals(busy.assets.get("yx100")) && ticks[3] < 0) ticks[3] = elapsed;
                    if (elapsed >= 6030) done.set(true);
                });
            });
            // Leave the final 30 ticks at normal speed before closing the world.
            server.runCommand("tick sprint 6000");
            context.waitFor(mc -> done.get(), 12000);
            String timing = "deadline, restarted deadline, quiet spawn, busy spawn (-1 pending) "
                    + java.util.Arrays.toString(ticks);
            if (ticks[0] != 6000 || ticks[1] != 11999 || ticks[2] < 6000 || ticks[2] > 6009 || ticks[3] != -1)
                throw new AssertionError(timing);
            System.out.println("RESPAWN CLOCK PASS " + timing);
        }
    }
}
