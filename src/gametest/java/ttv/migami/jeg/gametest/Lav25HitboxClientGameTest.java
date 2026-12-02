package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

/**
 * The LAV-25's shots are tested against its seven fitted boxes, not its whole entity box (review round 1, blocker 2: a shot
 * past the turret and over the hull, or through the empty corner of the box with the hull turned 45 degrees, hit the
 * vehicle). Rounds are real {@link BulletEntity}s from the 25 mm cannon and the M240, each flown the ordinary way and as
 * a long-range round (the two paths in BulletEntity), through the empty envelope (must pass) and into the hull and the
 * turret, which is also turned 90 degrees (must be stopped).
 */
public class Lav25HitboxClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final double X = 0.5D, Y = -58.0D, Z = 0.5D;
    /** How far from the hull's middle each round starts, along its line of flight. */
    private static final double START = 9.0D;

    /**
     * A shot in the vehicle's own frame: the point on its line that is level with the hull's middle ({@code across} is
     * the sideways offset when it flies along the hull's length, {@code along} the lengthways offset when it flies across
     * it), its height, and which way it flies.
     */
    private record Shot(String label, double across, double height, boolean alongHull, boolean hits) {
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("forceload add -48 -48 48 48");
            server.runCommand("fill -40 -61 -40 40 -59 40 minecraft:dirt");
            // The owner stands well clear of the lines of fire.
            server.runCommand("tp @a 36.5 -58 36.5 0 0");
            context.waitTicks(20);

            // The LAV-25's own guns all fly BulletEntity's trail path (findClosestEntityHit); the 70 mm rocket, which other
            // vehicles' guns and a player could aim at it, flies the other one (ProjectileUtil.getHitResultOnMoveVector).
            String[] weapons = {"vehicle_m240_machine_gun", "vehicle_25mm_cannon", "vehicle_25mm_cannon_he", "vehicle_70mm_rocket"};
            for (String weapon : weapons) {
                for (boolean longRange : new boolean[]{false, true}) {
                    // Hull at rest: through the empty space beside the turret over the hull, into the hull and the turret.
                    this.volley(context, server, weapon, longRange, 0.0F, 0.0F, "rest", List.of(
                            new Shot("beside the turret, above the hull, right", 1.15D, 3.0D, true, false),
                            new Shot("beside the turret, above the hull, left", -1.15D, 3.0D, true, false),
                            new Shot("just outside the turret's right edge", 1.08D, 3.0D, true, false),
                            new Shot("through the hull", 0.0D, 1.2D, true, true),
                            new Shot("into the turret, from the side", -0.93D, 3.0D, false, true)), failures);
                    // Hull turned 45 degrees: past its nose and tail, through the empty corners of the enclosing box
                    // (the box's corners are 3.3 blocks out each way; the hull ends at +3.4 and -3.0 lengthways).
                    this.volley(context, server, weapon, longRange, 45.0F, 0.0F, "hull 45", List.of(
                            new Shot("past the nose, through the box corner", 3.8D, 1.3D, false, false),
                            new Shot("past the tail, through the box corner", -3.6D, 1.3D, false, false),
                            new Shot("beside the hull, through the box", 1.5D, 1.3D, true, false),
                            new Shot("through the hull's middle", 0.0D, 1.3D, true, true)), failures);
                    // Turret turned 90 degrees: the line that missed at rest now crosses it.
                    this.volley(context, server, weapon, longRange, 0.0F, 90.0F, "turret 90", List.of(
                            new Shot("through the turned turret", 1.08D, 3.0D, true, true)), failures);
                }
            }
        }
        if (failures.length() > 0) {
            LOG.error("[lav25-hitbox] FAILED: {}", failures);
            throw new AssertionError("LAV-25 fitted hitbox:\n" + failures);
        }
        LOG.info("[lav25-hitbox] COMPLETE");
    }

    /** One LAV-25 at {@code yaw} with its turret at {@code turretYaw}, all of {@code shots} fired at once. */
    private void volley(ClientGameTestContext context, TestServerContext server, String weapon, boolean longRange, float yaw, float turretYaw,
                        String scene, List<Shot> shots, StringBuilder failures) {
        var stats = VehicleWeaponStats.get(Reference.id(weapon));
        int vehicleId = server.computeOnServer(s -> {
            VehicleEntity lav = ModEntities.LAV25.get().create(s.overworld(), EntitySpawnReason.COMMAND);
            lav.snapTo(X, Y, Z, yaw, 0.0F);
            s.overworld().addFreshEntity(lav);
            lav.setAiTurretAim(turretYaw, 0.0F);
            return lav.getId();
        });
        context.waitTicks(4);
        float turretNow = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(vehicleId)).turretYaw());
        if (Math.abs(Math.abs(turretNow) - Math.abs(turretYaw)) > 1.0F) {
            failures.append(String.format(Locale.ROOT, "SETUP: %s %s: the turret should be at %.0f degrees, it is at %.1f%n", weapon, scene, turretYaw, turretNow));
        }
        boolean legacyPath = BulletEntity.shouldSendTrailToClients(stats);
        List<Integer> bulletIds = new ArrayList<>();
        server.runOnServer(s -> {
            var owner = s.getPlayerList().getPlayers().get(0);
            for (Shot shot : shots) {
                double speed = stats.projectileSpeed();
                // The hull's frame turned into the world's (VehicleEntity.rotateLocalOffset): local x -> (cos, sin), local z -> (-sin, cos).
                double cos = Math.cos(Math.toRadians(yaw));
                double sin = Math.sin(Math.toRadians(yaw));
                double localX = shot.alongHull() ? shot.across() : -START;
                double localZ = shot.alongHull() ? -START : shot.across();
                Vec3 direction = shot.alongHull() ? new Vec3(-sin, 0.0D, cos) : new Vec3(cos, 0.0D, sin);
                Vec3 velocity = direction.scale(speed);
                Vec3 at = new Vec3(X + localX * cos - localZ * sin, Y + shot.height(), Z + localX * sin + localZ * cos);
                BulletEntity bullet = new BulletEntity(s.overworld(), owner, stats, velocity);
                if (longRange) {
                    bullet.setLongRangeRound();
                }
                bullet.initialisePosition(at);
                s.overworld().addFreshEntity(bullet);
                bulletIds.add(bullet.getId());
            }
        });
        context.waitTicks(5);
        float[] health = server.computeOnServer(s -> {
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(vehicleId);
            return new float[]{v.vehicleHealth(), v.maxVehicleHealth()};
        });
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < shots.size(); i++) {
            Shot shot = shots.get(i);
            int bulletId = bulletIds.get(i);
            boolean stopped = server.computeOnServer(s -> {
                var bullet = s.overworld().getEntity(bulletId);
                return bullet == null || bullet.isRemoved();
            });
            log.append(String.format(Locale.ROOT, " [%s: %s]", shot.label(), stopped ? "stopped" : "passed"));
            if (stopped != shot.hits()) {
                failures.append(String.format(Locale.ROOT, "%s%s %s, %s: the round %s %s%n", weapon, longRange ? " (long range)" : "", scene, shot.label(),
                        stopped ? "was stopped by" : "passed through", shot.hits() ? "the vehicle's hull or turret when it should hit" : "empty space that should be clear"));
            }
        }
        LOG.info("[lav25-hitbox] {} {} {} (trail path {}): health {}/{}{}", weapon, longRange ? "long range" : "ordinary", scene, legacyPath, health[0], health[1], log);
        server.runOnServer((MinecraftServer s) -> {
            for (int bulletId : bulletIds) {
                var bullet = s.overworld().getEntity(bulletId);
                if (bullet != null) {
                    bullet.discard();
                }
            }
            var lav = s.overworld().getEntity(vehicleId);
            if (lav != null) {
                lav.discard();
            }
        });
        context.waitTicks(2);
    }
}
