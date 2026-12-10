package ttv.migami.jeg.gametest;

import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public class A10PartCollisionClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("forceload add -16 -16 64 32");
            for (float yaw : new float[]{0.0F, 37.0F}) {
                UUID id = server.computeOnServer(s -> {
                    var jet = ModEntities.A10.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                    jet.snapTo(yaw == 0.0F ? 0.5D : 32.5D, -60.0D, 0.5D, yaw, 0.0F);
                    s.overworld().addFreshEntity(jet);
                    return jet.getUUID();
                });
                context.waitTicks(15);
                for (int side : new int[]{-1, 1}) {
                    this.checkLanding(context, server, id, "wing " + side, side * 8.0D, -0.6D, 2.74D, failures);
                    this.checkLanding(context, server, id, "nacelle " + side, side * 1.8D, -3.5D, 4.21D, failures);
                    this.checkApproach(context, server, id, "wing " + side, side * 8.0D, 1.6D, -3.5D, -2.0D, true, failures);
                    this.checkApproach(context, server, id, "nacelle " + side, side * 1.8D, 3.4D, -6.5D, -5.05D, true, failures);
                }
                this.checkApproach(context, server, id, "open air", 4.5D, 2.8D, -6.5D, -3.7D, false, failures);
                this.checkMountAndTaxi(context, server, id, failures);
                server.runOnServer(s -> s.overworld().getEntity(id).discard());
                context.waitTicks(4);
            }
        }
        if (!failures.isEmpty()) {
            throw new AssertionError(failures.toString());
        }
    }

    private void checkLanding(ClientGameTestContext context, TestServerContext server, UUID id, String part,
                              double x, double z, double surface, StringBuilder failures) {
        this.placePlayer(server, id, new Vec3(x, surface + 0.6D, z), false, 0.0F);
        context.waitTicks(15);
        double lowest = Double.POSITIVE_INFINITY;
        double highest = Double.NEGATIVE_INFINITY;
        for (int tick = 0; tick < 6; tick++) {
            double height = this.playerHeightAboveJet(server, id);
            lowest = Math.min(lowest, height);
            highest = Math.max(highest, height);
            context.waitTick();
        }
        context.getInput().holdKey(options -> options.keyJump);
        context.waitTicks(6);
        context.getInput().releaseKey(options -> options.keyJump);
        double jumped = this.playerHeightAboveJet(server, id);
        float yaw = server.computeOnServer(s -> s.overworld().getEntity(id).getYRot());
        LOGGER.info("A-10 yaw {} landing on {}: heights {} to {}, jumped to {}", yaw, part, lowest, highest, jumped);
        if (lowest < surface - 0.08D || highest > surface + 0.08D || jumped < surface + 0.5D) {
            failures.append(String.format(Locale.ROOT, "yaw %.1f could not stand and jump on %s at height %.2f to %.2f (jump %.2f)%n",
                    yaw, part, lowest, highest, jumped));
        }
    }

    private double playerHeightAboveJet(TestServerContext server, UUID id) {
        return server.computeOnServer(s -> {
            var jet = (VehicleEntity) s.overworld().getEntity(id);
            var player = s.getPlayerList().getPlayers().getFirst();
            return player.getY() - jet.getY();
        });
    }

    private void checkApproach(ClientGameTestContext context, TestServerContext server, UUID id, String part,
                               double x, double y, double start, double boundary, boolean solid, StringBuilder failures) {
        this.placePlayer(server, id, new Vec3(x, y, start), true, 0.0F);
        context.waitTicks(5);
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(18);
        context.getInput().releaseKey(options -> options.keyUp);
        context.waitTicks(3);
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            var jet = (VehicleEntity) s.overworld().getEntity(id);
            double forward = player.position().subtract(jet.position()).dot(Vec3.directionFromRotation(0.0F, jet.getYRot()));
            LOGGER.info("A-10 yaw {} approach {}: local Z {}", jet.getYRot(), part, forward);
            if (forward <= start + 0.6D || solid != (forward < boundary) || player.isPassenger()) {
                failures.append(String.format(Locale.ROOT, "yaw %.1f approach %s ended at local Z %.2f%n", jet.getYRot(), part, forward));
            }
        });
    }

    private void checkMountAndTaxi(ClientGameTestContext context, TestServerContext server, UUID id, StringBuilder failures) {
        this.placePlayer(server, id, new Vec3(2.8D, 0.0D, 2.2D), false, 107.0F);
        context.waitTicks(6);
        context.getInput().pressKey(options -> options.keyUse);
        context.waitTicks(8);
        boolean mounted = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().getVehicle() == s.overworld().getEntity(id));
        if (!mounted) {
            failures.append("right-click mounting failed\n");
            return;
        }
        context.waitTicks(120);
        Vec3 start = server.computeOnServer(s -> s.overworld().getEntity(id).position());
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(48);
        context.getInput().releaseKey(options -> options.keyUp);
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().getFirst();
            var jet = (VehicleEntity) s.overworld().getEntity(id);
            double moved = jet.position().distanceTo(start);
            LOGGER.info("A-10 yaw {} right-click mount {}, taxi distance {}, grounded {}", jet.getYRot(), player.getVehicle() == jet,
                    moved, jet.onGround());
            if (player.getVehicle() != jet || moved < 0.25D || !jet.onGround()) {
                failures.append("right-click mounting or initial ground taxi failed\n");
            }
        });
    }

    private void placePlayer(TestServerContext server, UUID id, Vec3 offset, boolean flying, float yawOffset) {
        server.runOnServer(s -> {
            var jet = s.overworld().getEntity(id);
            var player = s.getPlayerList().getPlayers().getFirst();
            Vec3 at = jet.position().add(offset.yRot((float) -Math.toRadians(jet.getYRot())));
            player.getAbilities().flying = flying;
            player.onUpdateAbilities();
            player.teleportTo(s.overworld(), at.x, at.y, at.z, java.util.Set.of(), jet.getYRot() + yawOffset, 0.0F, true);
            player.resetFallDistance();
        });
    }
}
