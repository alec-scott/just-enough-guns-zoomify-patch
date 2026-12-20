package ttv.migami.jeg.outpost;

import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostPatrolClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        geometry();
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("tp @a 0.5 -60 0.5");
            server.runCommand("gamerule spawn_mobs true");
            context.waitTicks(40);
            server.runOnServer(s -> place(s.overworld()));
            context.waitTicks(80);
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("tick rate 100");
            for (boolean interrupt : new boolean[]{false, true}) {
                var trip = new Trip();
                server.runOnServer(s -> trip.start(s.overworld()));
                for (int n = 0; n < 650 && !trip.home; n++) {
                    context.waitTicks(5);
                    server.runOnServer(s -> trip.observe(s.overworld(), interrupt));
                }
                check(trip.outside && trip.home && trip.flank != interrupt, "patrol " + trip.last);
                System.out.println("PATROL PASS Airfield CCW90 interrupt=" + interrupt + " " + trip.last);
            }
            server.runCommand("tick rate 20");
        }
    }

    private static void geometry() {
        var random = RandomSource.create(17);
        for (int variant = 0; variant <= 4; variant++) for (var rotation : Rotation.values()) {
            var site = new Site(BlockPos.ZERO, rotation, Map.of(), true, 0, 0, variant, Map.of());
            for (boolean east : new boolean[]{false, true}) {
                int delay = OutpostPatrol.delay(random);
                check(delay >= 3600 && delay <= 7200, "quiet interval");
                var route = OutpostPatrol.route(site, east, 4, true);
                int edge = variant == Outposts.AIRFIELD ? 16 : 0;
                check(route.contains(site.at(-edge - 4, 1, -2 * edge - 4))
                        && route.contains(site.at(51 + edge, 1, -2 * edge - 4)), "outer wall " + variant);
                check((OutpostGuards.local(site, route.get(3)).getX() > 24) == east, "direction");
                check(route.getFirst().equals(route.getLast()), "gate return");
            }
        }
    }

    private static void place(ServerLevel level) {
        var rotation = Rotation.COUNTERCLOCKWISE_90;
        var origin = new BlockPos(0, -61, 0).subtract(new BlockPos(24, 0, 64).rotate(rotation));
        var start = origin.subtract(new BlockPos(16, 0, 32).rotate(rotation));
        var template = level.getStructureManager().get(Reference.id("outpost/yard_airfield")).orElseThrow();
        check(template.placeInWorld(level, start, start, new StructurePlaceSettings().setRotation(rotation)
                .setIgnoreEntities(true), level.getRandom(), Block.UPDATE_CLIENTS), "airfield");
        var site = OutpostSites.get(level).register(level, origin, rotation, Outposts.AIRFIELD, true);
        OutpostScenery.install(level, site);
        OutpostGuards.staff(level, site);
    }

    private static final class Trip {
        Site site;
        Pillager guard;
        boolean outside, flank, home;
        String last;

        void start(ServerLevel level) {
            site = OutpostSites.get(level).loaded.iterator().next();
            check(site.staffed && site.homes.size() == 12, "staff " + site.homes.size());
            long now = level.getGameTime();
            OutpostPatrol.scan(level, site, now);
            OutpostPatrol.scan(level, site, now + 7201);
            for (var id : site.homes.keySet()) {
                var p = (Pillager) level.getEntity(id);
                if (OutpostPatrol.current(site, p) != null) {
                    check(guard == null, "multiple patrol guards");
                    guard = p;
                }
            }
            check(guard != null, "no patrol");
        }

        void observe(ServerLevel level, boolean interrupt) {
            var local = OutpostGuards.local(site, guard.blockPosition());
            if (!outside && local.getZ() >= 49) {
                outside = true;
                if (interrupt) site.attackedUntil = level.getGameTime() + 600;
            }
            if (local.getX() < -16 || local.getX() > 63) flank = true;
            home = OutpostPatrol.current(site, guard) == null
                    && site.homes.get(guard.getUUID()).closerToCenterThan(guard.position(), 1.6);
            last = local.toShortString() + " outside=" + outside + " flank=" + flank + " home=" + home;
            if (level.getGameTime() % 100 == 0) System.out.println("PATROL " + last);
            check(guard.isAlive() && site.homes.size() == 12, "roster changed");
        }
    }

    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
