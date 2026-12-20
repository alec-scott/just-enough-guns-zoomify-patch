package ttv.migami.jeg.outpost;

import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/** An outpost helicopter whose pilot dies mid-air is detached as a prize and replaced at its pad after the quiet period. */
public final class OutpostAirbornePilotLossClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final String KEY = "helipad_west";

    private UUID asset, pilot;
    private long killedAt;
    private int lostBefore;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("forceload add -80 -112 48 32");
            server.runCommand("time set noon");
            server.runCommand("effect give @a minecraft:resistance infinite 4 true");
            server.runCommand("tp @a 0.5 -60 0.5 180 0");
            context.waitTicks(40);
            server.runCommand("execute as @p at @s run jeg outpost demo airfield");
            server.runCommand("gamerule spawn_mobs true");
            context.waitTicks(40);
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("tp @a -35.5 -60 -87.5");
            server.runOnServer(s -> asset = site(s.overworld()).assets.get(KEY));
            server.runCommand("gamemode survival @a");
            server.runCommand("execute as @p at @s run jeg outpost alert");

            boolean up = false;
            for (int i = 0; i < 400 && !up; i++) {
                context.waitTicks(2);
                up = server.computeOnServer(s -> {
                    var level = s.overworld();
                    var site = site(level);
                    var pad = site.at(8, 1, -16).getBottomCenter();
                    if (!(level.getEntity(asset) instanceof VehicleEntity heli)
                            || !(heli.getControllingPassenger() instanceof Pillager p) || heli.onGround()
                            || heli.getY() < pad.y + 8 || heli.position().subtract(pad).horizontalDistance() < 6) return false;
                    pilot = p.getUUID();
                    return true;
                });
            }
            check(up, "west helicopter never flew out");

            server.runOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                var heli = (VehicleEntity) level.getEntity(asset);
                var p = (Pillager) level.getEntity(pilot);
                lostBefore = site.lostAssets.size();
                check(!site.lostAssets.containsKey(asset) && heli.entityTags().contains("jeg_outpost_vehicle"), "already detached");
                killedAt = level.getGameTime();
                LOG.info("AIRBORNE KILL pos={} energy={}", heli.position(), heli.vehicleEnergy());
                p.kill(level);
            });
            context.waitTicks(2);
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                var heli = (VehicleEntity) level.getEntity(asset);
                check(!level.getEntity(pilot).isAlive() || level.getEntity(pilot) == null, "pilot survived");
                check(heli != null && heli.isAlive() && !heli.isWrecked(), "helicopter lost with its pilot");
                check(Boolean.TRUE.equals(site.lostAssets.get(asset)) && site.lostAssets.size() == lostBefore + 1,
                        "helicopter not recorded lost exactly once " + site.lostAssets);
                check(!heli.entityTags().contains("jeg_outpost_vehicle"), "helicopter still outpost-tagged");
                check(!OutpostHelicopter.ready(site, OutpostHelicopter.WEST, heli, level.getGameTime()), "still dispatchable");
                check(site.replaceAfter >= killedAt + OutpostReplacements.QUIET - 10, "quiet period not armed " + site.replaceAfter);
                check(site.assets.get(KEY).equals(asset), "slot reassigned too early");
            });

            // Measure what the unpiloted helicopter does.
            double[] top = {0};
            boolean grounded = false;
            for (int i = 0; i < 80 && !grounded; i++) {
                context.waitTicks(10);
                grounded = server.computeOnServer(s -> {
                    var level = s.overworld();
                    var site = site(level);
                    var heli = (VehicleEntity) level.getEntity(asset);
                    check(heli != null && !heli.isRemoved(), "stranded helicopter discarded while intact");
                    check(Boolean.TRUE.equals(site.lostAssets.get(asset)) && site.lostAssets.size() == lostBefore + 1,
                            "loss record changed " + site.lostAssets);
                    top[0] = Math.max(top[0], heli.getY());
                    LOG.info("UNPILOTED t={} pos={} v={} ground={} rotor={} wrecked={}", level.getGameTime() - killedAt,
                            heli.position(), heli.getDeltaMovement(), heli.onGround(), heli.propellerSpeed(), heli.isWrecked());
                    return heli.onGround() && heli.getDeltaMovement().length() < .02;
                });
            }
            final boolean settled = grounded;
            server.runOnServer(s -> {
                var heli = (VehicleEntity) s.overworld().getEntity(asset);
                LOG.info("UNPILOTED RESULT settled={} pos={} wrecked={} energy={} top={}", settled, heli.position(),
                        heli.isWrecked(), heli.vehicleEnergy(), top[0]);
                check(settled, "unpiloted helicopter never came down: " + heli.position());
                check(heli.isAlive() && !heli.isWrecked(), "unpiloted helicopter crashed " + heli.vehicleEnergy());
            });

            // A player can take the stranded helicopter.
            server.runCommand("gamemode creative @a");
            server.runOnServer(s -> {
                var level = s.overworld();
                site(level).alertUntil = 0;
                var player = level.players().getFirst();
                var heli = (VehicleEntity) level.getEntity(asset);
                player.teleportTo(heli.getX() + 2.5, heli.getY(), heli.getZ() + 2);
            });
            context.waitTicks(10);
            server.runOnServer(s -> {
                var level = s.overworld();
                var player = level.players().getFirst();
                var heli = (VehicleEntity) level.getEntity(asset);
                heli.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
                check(heli.getControllingPassenger() == player, "player could not take the stranded helicopter");
                LOG.info("STRANDED MOUNTED energy={}", heli.vehicleEnergy());
                player.stopRiding();
            });
            context.waitTicks(5);

            // Keep the apron free, wait out the other sortie, then let the quiet period lapse.
            server.runOnServer(s -> {
                var heli = (VehicleEntity) s.overworld().getEntity(asset);
                heli.teleportTo(heli.getX() + 70, heli.getY(), heli.getZ() + 70);
            });
            boolean quiet = false;
            for (int i = 0; i < 400 && !quiet; i++) {
                context.waitTicks(10);
                quiet = server.computeOnServer(s -> !OutpostResponse.engaged(s.overworld(), site(s.overworld())));
            }
            check(quiet, "site never went quiet");
            server.runCommand("gamerule spawn_mobs true");
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                site.replaceAfter = level.getGameTime();
                site.nextReplacementAttempt = 0;
            });
            boolean replaced = false;
            for (int i = 0; i < 100 && !replaced; i++) {
                context.waitTicks(10);
                replaced = server.computeOnServer(s -> !asset.equals(site(s.overworld()).assets.get(KEY)));
            }
            check(replaced, "no replacement was placed");
            context.waitTicks(40);
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                var fresh = (VehicleEntity) level.getEntity(site.assets.get(KEY));
                var old = (VehicleEntity) level.getEntity(asset);
                check(fresh != null && fresh != old && fresh.entityTags().contains("jeg_outpost_vehicle"), "bad replacement");
                check(OutpostHelicopter.ready(site, OutpostHelicopter.WEST, fresh, level.getGameTime()),
                        "replacement not ready " + fresh.position() + " ground=" + fresh.onGround());
                check(old != null && old.isAlive() && !old.entityTags().contains("jeg_outpost_vehicle"), "prize was discarded or retagged");
                LOG.info("AIRBORNE PILOT LOSS COMPLETE replacement={} pad={}", fresh.position(), site.at(8, 1, -16));
            });
        }
    }

    private static Site site(ServerLevel level) {
        Site site = OutpostSites.get(level).all.get(new BlockPos(-24, -61, -64));
        check(site != null && site.staffed, "airfield missing");
        return site;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
