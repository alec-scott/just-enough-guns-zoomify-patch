package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * A Survival player sits in a pickup right in front of the gate (template-local x 24, z 50 to 58). A crew must drive
 * out through the gate toward it without touching it. At z52 the player first blocks the exit, then moves
 * beyond the apron. The same vehicle must follow through the gate. Set -Djeg.gate.spots=52,58 to focus.
 */
public final class OutpostGateFrontClientGameTest implements FabricClientGameTest {
    private static final class Contact {
        double gap = Double.MAX_VALUE;
        double south = Double.NEGATIVE_INFINITY;
        UUID leader;
        double follow = Double.NEGATIVE_INFINITY;
        boolean moved;
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        var failures = new ArrayList<String>();
        String variant = System.getProperty("jeg.gate.variant", "field");
        for (String spotText : System.getProperty("jeg.gate.spots", "50,52,54,58").split(",")) {
            int localZ = Integer.parseInt(spotText.trim());
            try (var world = context.worldBuilder().create()) {
                var server = world.getServer();
                server.runCommand("gamemode creative @a");
                server.runCommand("difficulty normal");
                server.runCommand("gamerule spawn_mobs false");
                server.runCommand("forceload add -96 -144 143 79");
                server.runCommand("time set noon");
                server.runCommand("tp @a 0.5 -60 0.5 180 0");
                context.waitTicks(40);
                server.runCommand("execute as @p at @s run jeg outpost demo " + variant);
                server.runCommand("gamerule spawn_mobs true");
                context.waitTicks(40);
                server.runCommand("gamerule spawn_mobs false");
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = site(level);
                    BlockPos at = site.at(24, 1, localZ);
                    var pickup = ModEntities.PICKUP.get().create(level, EntitySpawnReason.COMMAND);
                    pickup.snapTo(new BlockPos(at.getX(), -60, at.getZ()), 0F, 0);
                    pickup.refreshDimensions();
                    level.addFreshEntity(pickup);
                });
                context.waitTicks(10);
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = site(level);
                    BlockPos at = site.at(24, 1, localZ);
                    var player = level.players().getFirst();
                    player.setGameMode(GameType.SURVIVAL);
                    var pickup = level.getEntitiesOfClass(VehicleEntity.class,
                            new AABB(at.getX() - 4, -64, at.getZ() - 4, at.getX() + 4, -56, at.getZ() + 4)).getFirst();
                    if (!player.startRiding(pickup)) throw new AssertionError("could not board");
                    pickup.setInvulnerable(true);
                });
                server.runCommand("effect give @a minecraft:resistance infinite 5 true");
                server.runCommand("effect give @a minecraft:regeneration infinite 5 true");
                var contact = new Contact();
                for (int t = 0; t < 1200; t += 20) {
                    context.waitTicks(20);
                    int sample = t + 20;
                    server.runOnServer(s -> {
                        var level = s.overworld();
                        var site = site(level);
                        if (level.players().isEmpty()) throw new AssertionError("player died or left");
                        var player = level.players().getFirst();
                        if (!player.isAlive() || player.isCreative() || player.isSpectator()
                                || !(player.getVehicle() instanceof VehicleEntity ride) || ride.getControllingPassenger() != player)
                            throw new AssertionError("Lost Survival driver");

                        var line = new StringBuilder();
                        for (var bay : OutpostDrivers.BAYS) {
                            var id = site.assets.get(bay.key());
                            if (id == null || !(level.getEntity(id) instanceof VehicleEntity v)) continue;
                            double x = v.getX() - site.origin.getX(), z = v.getZ() - site.origin.getZ();
                            line.append(String.format(Locale.ROOT, " %s %.1f,%.1f %s", bay.key(), x, z, OutpostResponse.routeStatus(v)));
                            if (v.isVehicle()) {
                                contact.south = Math.max(contact.south, z);
                                double gap = v.distanceTo(ride);
                                contact.gap = Math.min(contact.gap, gap);
                                if (v.getBoundingBox().intersects(ride.getBoundingBox()))
                                    throw new AssertionError("Player vehicle contact " + bay.key() + " at " + x + "," + z);
                                if (localZ == 52 && !contact.moved && gap <= OutpostPursuit.GAP + 3 && z >= 42)
                                    contact.leader = id;
                                if (contact.moved && id.equals(contact.leader)) contact.follow = Math.max(contact.follow, z);
                            }
                        }
                        if (contact.leader != null && !contact.moved) {
                            var far = site.at(24, 1, 72);
                            ride.teleportTo(far.getX() + .5, far.getY(), far.getZ() + .5);
                            contact.moved = true;
                        }
                        LoggerFactory.getLogger("jeg-gametest").info("GATE {} z{} {} gap={}{}", variant, localZ, sample,
                                String.format(Locale.ROOT, "%.1f", contact.gap), line);
                    });
                }
                boolean out = contact.south >= 49 && (localZ != 52 || contact.moved && contact.follow >= 58);
                boolean spaced = contact.gap >= 3.5;
                LoggerFactory.getLogger("jeg-gametest").info("GATE RESULT {} z{} out={} farthestSouth={} closestGap={} followedTo={}", variant, localZ, out,
                        String.format(Locale.ROOT, "%.1f", contact.south), String.format(Locale.ROOT, "%.1f", contact.gap), contact.moved ? contact.follow : "n/a");
                if (!out || !spaced) failures.add(variant + " z" + localZ + " out=" + out + " south=" + contact.south + " gap=" + contact.gap);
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
