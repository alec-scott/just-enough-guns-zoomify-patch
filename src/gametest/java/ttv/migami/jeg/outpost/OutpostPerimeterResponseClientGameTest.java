package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.outpost.OutpostSites.Site;

/** Ground crews answer a hostile Survival player outside the old 32/64 radius, up to the footprint plus 32. */
public final class OutpostPerimeterResponseClientGameTest implements FabricClientGameTest {
    // x, z (world) of the player, whether a crew must deploy. The demo site centre is (0, -40).
    private record Spot(String name, String variant, int x, int z, boolean survival, boolean expect) {}

    private static final Spot[] SPOTS = {
            new Spot("field-45-east", "field", 45, -40, true, true),
            new Spot("field-45-east-creative", "field", 45, -40, false, false),
            new Spot("field-100-east", "field", 100, -40, true, false),
            new Spot("airfield-70-east", "airfield", 70, -40, true, true),
            new Spot("airfield-70-east-creative", "airfield", 70, -40, false, false),
            new Spot("airfield-100-east", "airfield", 100, -40, true, false),
    };

    @Override
    public void runTest(ClientGameTestContext context) {
        var failures = new ArrayList<String>();
        for (String variant : new String[]{"field", "airfield"}) {
            try (var world = context.worldBuilder().create()) {
                var server = world.getServer();
                server.runCommand("gamemode creative @a");
                server.runCommand("difficulty normal");
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("forceload add -48 -112 112 32");
                server.runCommand("time set noon");
                server.runCommand("tp @a 0.5 -60 0.5 180 0");
                context.waitTicks(40);
                server.runCommand("execute as @p at @s run jeg outpost demo " + variant);
                server.runCommand("gamerule spawn_mobs true");
                context.waitTicks(40);
                server.runCommand("gamerule spawn_mobs false");
                for (Spot spot : SPOTS) {
                    if (!spot.variant.equals(variant)) continue;
                    server.runCommand("tp @a " + spot.x + ".5 -60 " + spot.z + ".5");
                    server.runCommand("gamemode " + (spot.survival ? "survival" : "creative") + " @a");
                    boolean seen = false;
                    String status = "";
                    for (int t = 0; t < 400 && !seen; t += 10) {
                        context.waitTicks(10);
                        status = server.computeOnServer(s -> OutpostResponse.status(site(s.overworld())));
                        seen = !status.isEmpty();
                    }
                    LoggerFactory.getLogger("jeg-gametest").info("PERIMETER {} expect={} seen={} status={}",
                            spot.name, spot.expect, seen, status);
                    if (seen != spot.expect) failures.add(spot.name + " expected " + spot.expect + " got " + status);
                    server.runCommand("gamemode creative @a");
                    server.runCommand("tp @a 0.5 -60 30.5");
                    for (int t = 0; t < 1400 && !server.computeOnServer(
                            s -> OutpostResponse.status(site(s.overworld())).isEmpty()); t += 10) context.waitTicks(10);
                }
            }
        }
        if (!failures.isEmpty()) throw new AssertionError(failures.toString());
    }

    private static Site site(ServerLevel level) {
        Site site = OutpostSites.get(level).all.get(new BlockPos(-24, -61, -64));
        if (site == null || !site.staffed) throw new AssertionError("demo missing");
        return site;
    }
}
