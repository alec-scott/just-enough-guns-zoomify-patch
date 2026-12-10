package ttv.migami.jeg.gametest;

import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector4d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.collision.VehicleBodyCollision;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * On-foot collision with the fitted, posed vehicle parts (VehicleBodyCollision; the user, 2026-12-10: hitboxes that hug
 * the model). Walks a player with the forward key and records where they stop, on the client and the server:
 * <ul>
 *     <li>LAV-25 turned 45 degrees: into the empty corner of its old entity box (passes), into its side (stops at the
 *     hull, not the old box), standing on the hull top, walking along the turned side (slides at walking pace), the
 *     turret turned 90 degrees (the stop moves with it) and turned back into the player (pushed out).</li>
 *     <li>A-10 turned 45 degrees: under the tailplane where there is headroom (passes) until the wing root (stops),
 *     into the wing's leading edge (stops), and from the wing's top into the engine nacelle (stops, still on the wing).</li>
 *     <li>CH-47: the shut ramp stops someone walking into it from behind.</li>
 * </ul>
 */
public class VehicleOnFootCollisionClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final double GROUND = -60.0D;
    /** How close (blocks) a stopped player's box must be to a part to count as stopped by it. */
    private static final double TOUCH = 0.12D;

    private final StringBuilder failures = new StringBuilder();

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("effect give @a resistance infinite 255 true");
            server.runCommand("time set noon");
            server.runCommand("gamerule doMobSpawning false");
            server.runCommand("summon jeg:lav25 0.5 " + GROUND + " 20.5 {Rotation:[45f,0f]}");
            server.runCommand("summon jeg:a10 40.5 " + GROUND + " 40.5 {Rotation:[45f,0f]}");
            server.runCommand("summon jeg:ch47 -30.5 " + GROUND + " 40.5 {Rotation:[0f,0f]}");
            server.runCommand("summon jeg:tom6 -20.5 " + GROUND + " 0.5 {Rotation:[45f,0f]}");
            server.runCommand("tp @p 0.5 " + GROUND + " 10.5");
            context.waitTicks(60);

            this.lav25(context, server);
            this.a10(context, server);
            this.ch47(context, server);
            this.mobUnchanged(context, server);

            if (!this.failures.isEmpty()) {
                throw new AssertionError(this.failures.toString());
            }
        }
    }

    private void lav25(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "lav25");
        LOG.info("[vehicle-on-foot] lav25 at {} yaw {} pitch {}; local origin in the world {}",
                context.computeOnClient(mc -> mc.level.getEntity(id).position()),
                context.computeOnClient(mc -> mc.level.getEntity(id).getYRot()),
                context.computeOnClient(mc -> mc.level.getEntity(id).getXRot()), this.world(context, id, 0.0D, 0.0D, 0.0D));
        // The old entity box's corner: empty beside the turned hull. Walk in along the diagonal.
        AABB box = context.computeOnClient(mc -> mc.level.getEntity(id).getBoundingBox());
        Vec3 corner = new Vec3(box.minX, GROUND, box.minZ);
        Vec3 diagonal = new Vec3(1.0D, 0.0D, 1.0D).normalize();
        Walk corner45 = this.walk(context, server, id, corner.subtract(diagonal.scale(1.2D)), corner.add(diagonal.scale(4.0D)), 30, false);
        double inside = Math.min(corner45.end.x - box.minX, corner45.end.z - box.minZ) + 0.3D;
        this.log("lav25 45deg: into the old box's empty corner", corner45, "reached " + fmt(inside) + " into the old box");
        this.expect(inside >= 0.5D, "LAV-25: the player should get at least 0.5 into the empty corner of the old box, got " + fmt(inside));
        this.expect(!corner45.overlapping, "LAV-25: the player overlaps the hull in the corner");

        // Into the turned hull's side: stops at the hull (local x 1.32 + the turned player box's 0.42), not the old box.
        Walk side = this.walk(context, server, id, this.ground(context, id, 4.0D, 0.2D), this.ground(context, id, 0.0D, 0.2D), 30, true);
        Vec3 sideLocal = this.local(context, id, side.end);
        this.log("lav25 45deg: into the side", side, "local x " + fmt(sideLocal.x));
        this.expect(side.touching && !side.overlapping, "LAV-25: walking into the side should stop against the hull");
        this.expect(sideLocal.x > 1.6D && sideLocal.x < 1.9D, "LAV-25: should stop at the hull side (local x 1.6-1.9), stopped at " + fmt(sideLocal.x));
        this.expect(Math.abs(side.end.y - GROUND) < 0.01D, "LAV-25: walking into the side should stay on the ground, y " + side.end.y);

        // Along the turned side, pressing into it: the stepped side must not snag (a smooth slide at walking pace).
        Vec3 along0 = this.ground(context, id, 1.9D, -2.6D);
        Vec3 along1 = this.ground(context, id, 1.0D, 2.6D);
        Walk along = this.walk(context, server, id, along0, along1, 25, false);
        Vec3 alongLocal = this.local(context, id, along.end);
        double travelled = alongLocal.z - this.local(context, id, along0).z;
        this.log("lav25 45deg: along the side, pressing in", along, "travelled " + fmt(travelled) + " along the hull");
        this.expect(travelled > 2.4D, "LAV-25: sliding along the turned side should cover over 2.4 in 25 ticks, covered " + fmt(travelled));
        this.expect(!along.overlapping, "LAV-25: sliding along the side overlaps the hull");

        // Standing on the hull top (2.03 over the ground).
        Vec3 drop = this.world(context, id, 0.5D, 3.2D, 2.8D);
        this.teleport(context, server, drop, 0.0F);
        context.waitTicks(30);
        Walk stand = this.settle(context, server, id);
        this.log("lav25: dropped onto the hull top", stand, "height " + fmt(stand.end.y - GROUND));
        this.expect(Math.abs(stand.end.y - GROUND - 2.03D) < 0.06D, "LAV-25: should stand on the hull top at 2.03, stands at " + fmt(stand.end.y - GROUND));

        // The turret's pose carries its collision: on the front deck walking aft into it, turret ahead, then across.
        Vec3 deck0 = this.world(context, id, 0.7D, 2.1D, 2.7D);
        Vec3 deck1 = this.world(context, id, 0.7D, 2.1D, -3.0D);
        this.aim(server, id, 0.0F);
        context.waitTicks(5);
        Walk rest = this.walk(context, server, id, deck0, deck1, 25, true);
        double restZ = this.local(context, id, rest.end).z;
        this.aim(server, id, 90.0F);
        context.waitTicks(5);
        float turned = context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(id)).turretYaw());
        Walk across = this.walk(context, server, id, deck0, deck1, 25, true);
        double acrossZ = this.local(context, id, across.end).z;
        this.log("lav25: turret at 0 then " + turned, across, "stopped at local z " + fmt(restZ) + " then " + fmt(acrossZ));
        this.expect(rest.touching && across.touching, "LAV-25: the turret should stop the player in both poses");
        this.expect(Math.abs(restZ - acrossZ) > 0.05D, "LAV-25: turned across, the turret's stop should move (stop " + fmt(restZ) + " -> " + fmt(acrossZ) + ")");
        // Turned back into the player standing at the across-stop: pushed clear.
        this.aim(server, id, 0.0F);
        context.waitTicks(10);
        Walk pushed = this.settle(context, server, id);
        this.log("lav25: turret turned back into the player", pushed, "local " + this.local(context, id, pushed.end));
        this.expect(!pushed.overlapping, "LAV-25: the turret turned into the player should push them clear");
        this.teleport(context, server, new Vec3(0.5D, GROUND, 10.5D), 0.0F);
    }

    private void a10(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "a10");
        // Under the tailplane (2.15 over the ground) beside the tail cone, forward until the wing root (bottom 1.15).
        Walk under = this.walk(context, server, id, this.ground(context, id, 1.75D, -11.0D), this.ground(context, id, 1.75D, 2.0D), 60, true);
        double underZ = this.local(context, id, under.end).z;
        this.log("a10 45deg: under the tailplane to the wing root", under, "local z " + fmt(underZ));
        this.expect(underZ > -3.4D, "A-10: should pass under the tailplane to the wing root (local z > -3.4), stopped at " + fmt(underZ));
        this.expect(underZ < -1.9D && under.touching, "A-10: the wing root should stop the player (local z -3.3 to -1.9), at " + fmt(underZ));
        this.expect(Math.abs(under.end.y - GROUND) < 0.01D, "A-10: under the tailplane should stay on the ground, y " + under.end.y);

        // Into the wing's leading edge (its root fairing, 1.40-2.16 over the ground).
        Walk wing = this.walk(context, server, id, this.ground(context, id, 5.2D, 4.0D), this.ground(context, id, 5.2D, -1.0D), 30, true);
        double wingZ = this.local(context, id, wing.end).z;
        this.log("a10 45deg: into the wing", wing, "local z " + fmt(wingZ));
        this.expect(wing.touching && wingZ > 1.6D && wingZ < 2.1D, "A-10: the wing should stop the player near local z 1.9, at " + fmt(wingZ));

        // On the wing's top (2.40), aft into the engine nacelle (bottom 2.49).
        Walk engine = this.walk(context, server, id, this.world(context, id, 2.2D, 2.45D, 0.8D), this.world(context, id, 2.2D, 2.45D, -5.0D), 30, true);
        Vec3 engineLocal = this.local(context, id, engine.end);
        this.log("a10 45deg: along the wing top into the engine", engine, "local " + engineLocal);
        this.expect(engine.touching && engineLocal.z > -1.65D && engineLocal.z < -1.05D,
                "A-10: the engine nacelle should stop the player on the wing near local z -1.4, at " + fmt(engineLocal.z));
        this.expect(Math.abs(engineLocal.y - 2.40D) < 0.06D, "A-10: should still stand on the wing top (2.40), at " + fmt(engineLocal.y));
        this.teleport(context, server, new Vec3(0.5D, GROUND, 10.5D), 0.0F);
    }

    private void ch47(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "ch47");
        Walk ramp = this.walk(context, server, id, this.ground(context, id, 0.0D, -9.0D), this.ground(context, id, 0.0D, 0.0D), 40, true);
        double rampZ = this.local(context, id, ramp.end).z;
        this.log("ch47: into the shut ramp from behind", ramp, "local z " + fmt(rampZ));
        this.expect(ramp.touching && rampZ < -4.6D && rampZ > -5.4D, "CH-47: the shut ramp should stop the player near local z -4.9, at " + fmt(rampZ));
        this.teleport(context, server, new Vec3(0.5D, GROUND, 10.5D), 0.0F);
    }

    /** Creatures keep the entity box (only players use the fitted parts): a cow dropped on a TOM-6 rests on its box. */
    private void mobUnchanged(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "tom6");
        double[] top = server.computeOnServer(s -> {
            for (var level : s.getAllLevels()) {
                if (level.getEntity(id) instanceof VehicleEntity vehicle) {
                    AABB box = vehicle.getBoundingBox();
                    return new double[]{box.getCenter().x, box.maxY, box.getCenter().z};
                }
            }
            throw new AssertionError("no TOM-6 on the server");
        });
        server.runCommand(String.format(java.util.Locale.ROOT, "summon minecraft:cow %.3f %.3f %.3f {Tags:[\"probe\"]}",
                top[0], top[1] + 0.6D, top[2]));
        context.waitTicks(15);
        double cowY = server.computeOnServer(s -> {
            for (var level : s.getAllLevels()) {
                for (var cow : level.getEntities(net.minecraft.world.entity.EntityType.COW, cow -> cow.entityTags().contains("probe"))) {
                    return cow.getY();
                }
            }
            return Double.NaN;
        });
        LOG.info("[vehicle-on-foot] cow dropped on the TOM-6's entity box (top {}): rests at {}", fmt(top[1]), fmt(cowY));
        this.expect(Math.abs(cowY - top[1]) < 0.05D, "a cow should still rest on the TOM-6's entity box top " + fmt(top[1]) + ", it is at " + fmt(cowY));
        server.runCommand("kill @e[type=minecraft:cow,tag=probe]");
    }

    // ---- Walking and measuring.

    private record Walk(Vec3 end, Vec3 serverEnd, boolean touching, boolean overlapping) {
    }

    /** From {@code from}, facing {@code to}, the forward key held for {@code ticks}; then where it ended. */
    private Walk walk(ClientGameTestContext context, TestServerContext server, int id, Vec3 from, Vec3 to, int ticks, boolean expectTouch) {
        float yaw = (float) Math.toDegrees(Math.atan2(-(to.x - from.x), to.z - from.z));
        this.teleport(context, server, from, yaw);
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(ticks);
        context.getInput().releaseKey(options -> options.keyUp);
        context.waitTicks(8);
        Walk walk = this.settle(context, server, id);
        if (expectTouch && !walk.touching) {
            LOG.info("[vehicle-on-foot] (not touching any part at {})", walk.end);
        }
        return walk;
    }

    private Walk settle(ClientGameTestContext context, TestServerContext server, int id) {
        Vec3 end = context.computeOnClient(mc -> mc.player.position());
        Vec3 serverEnd = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().position());
        boolean[] contact = context.computeOnClient(mc -> {
            VehicleEntity vehicle = (VehicleEntity) mc.level.getEntity(id);
            AABB body = mc.player.getBoundingBox();
            List<AABB> parts = VehicleBodyCollision.columns(vehicle, body.inflate(1.0D));
            boolean overlap = false;
            boolean touch = false;
            AABB inner = body.deflate(1.0E-3D);
            AABB near = body.inflate(TOUCH, 0.0D, TOUCH);
            for (AABB part : parts) {
                overlap |= part.intersects(inner);
                touch |= part.intersects(near) && part.maxY > body.minY + 1.0E-3D;
            }
            return new boolean[]{touch, overlap};
        });
        double drift = end.distanceTo(serverEnd);
        if (drift > 0.05D) {
            this.failures.append("client and server disagree by ").append(fmt(drift)).append(": client ").append(end)
                    .append(", server ").append(serverEnd).append('\n');
        }
        return new Walk(end, serverEnd, contact[0], contact[1]);
    }

    private void teleport(ClientGameTestContext context, TestServerContext server, Vec3 at, float yaw) {
        server.runCommand(String.format(java.util.Locale.ROOT, "tp @p %.4f %.4f %.4f %.2f 0", at.x, at.y, at.z, yaw));
        context.waitTicks(4);
        context.runOnClient(mc -> {
            mc.player.setYRot(yaw);
            mc.player.setXRot(0.0F);
            mc.player.setDeltaMovement(Vec3.ZERO);
        });
        context.waitTicks(4);
    }

    private void aim(TestServerContext server, int id, float turretYaw) {
        server.runOnServer(s -> {
            for (var level : s.getAllLevels()) {
                if (level.getEntity(id) instanceof VehicleEntity vehicle) {
                    vehicle.setAiTurretAim(turretYaw, 0.0F);
                }
            }
        });
    }

    private Vec3 world(ClientGameTestContext context, int id, double x, double y, double z) {
        return context.computeOnClient(mc -> {
            Matrix4d pose = ((VehicleEntity) mc.level.getEntity(id)).localToWorld(1.0F);
            Vector4d at = pose.transform(new Vector4d(x, y, z, 1.0D));
            return new Vec3(at.x, at.y, at.z);
        });
    }

    /** A point of the vehicle's frame, on the ground under it. */
    private Vec3 ground(ClientGameTestContext context, int id, double x, double z) {
        Vec3 at = this.world(context, id, x, 0.0D, z);
        return new Vec3(at.x, GROUND, at.z);
    }

    private Vec3 local(ClientGameTestContext context, int id, Vec3 at) {
        return context.computeOnClient(mc -> {
            Matrix4d inverse = ((VehicleEntity) mc.level.getEntity(id)).localToWorld(1.0F).invert(new Matrix4d());
            Vector4d local = inverse.transform(new Vector4d(at.x, at.y, at.z, 1.0D));
            return new Vec3(local.x, local.y, local.z);
        });
    }

    private int find(ClientGameTestContext context, String kind) {
        return context.computeOnClient(mc -> {
            for (var entity : mc.level.entitiesForRendering()) {
                if (entity instanceof VehicleEntity vehicle && vehicle.vehicleDataId().getPath().equals(kind)) {
                    return vehicle.getId();
                }
            }
            throw new AssertionError("no " + kind);
        });
    }

    private void log(String what, Walk walk, String detail) {
        LOG.info("[vehicle-on-foot] {}: client {} server {} touching {} overlapping {}; {}", what, walk.end, walk.serverEnd,
                walk.touching, walk.overlapping, detail);
    }

    private void expect(boolean ok, String failure) {
        if (!ok) {
            this.failures.append(failure).append('\n');
        }
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}
