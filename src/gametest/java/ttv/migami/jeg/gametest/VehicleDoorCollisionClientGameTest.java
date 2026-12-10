package ttv.migami.jeg.gametest;

import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector4d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.collision.VehicleBodyCollision;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Doors that swing open carry their collision, and a player crouched under a low part can't stand up into it
 * (VehicleBodyCollision, VehicleDoorLeaves, PlayerVehicleBodyPoseMixin). On the client and the server:
 * <ul>
 *     <li>Pickup turned 30 degrees, its driver's cab door opened by a villager boarding: walking aft along the cab side
 *     stops at the door's front face, walking forward stops at its back, walking at the open doorway stops at the cab;
 *     the right door likewise for a second villager. Shut, the same walks pass along the side.</li>
 *     <li>LAV-25: walking across behind the hull stops at the swung-out rear door; from between the open doors outward
 *     it stops at the door's inner face; walking in between them reaches the hull. Shut, the walk across passes.</li>
 *     <li>A-10 (square on): crouched under the outer wing's low fairing (bottom 1.65), letting go of sneak keeps the player crouched;
 *     walking out they stand up once clear. A control spot clear of the wing stands up at once.</li>
 *     <li>LAV-25 roof: sneaking off the edge holds the player on the roof.</li>
 * </ul>
 */
public class VehicleDoorCollisionClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final double GROUND = -60.0D;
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
            server.runCommand("summon jeg:pickup 0.5 " + GROUND + " 20.5 {Rotation:[30f,0f],Tags:[\"doors\"]}");
            server.runCommand("summon jeg:lav25 20.5 " + GROUND + " 20.5 {Rotation:[0f,0f],Tags:[\"doors\"]}");
            server.runCommand("summon jeg:a10 40.5 " + GROUND + " 40.5 {Rotation:[0f,0f]}");
            server.runCommand("summon minecraft:villager 0.5 " + GROUND + " 10.5 {NoAI:1b,Tags:[\"riderA\",\"JEGEnemyVehicleCrew\"]}");
            server.runCommand("summon minecraft:villager 0.5 " + GROUND + " 10.5 {NoAI:1b,Tags:[\"riderB\"]}");
            server.runCommand("tp @p 0.5 " + GROUND + " 10.5");
            context.waitTicks(60);

            this.pickup(context, server);
            this.lav25(context, server);
            this.standUp(context, server);
            this.sneakEdge(context, server);
            this.turretRoof(context, server);

            if (!this.failures.isEmpty()) {
                throw new AssertionError(this.failures.toString());
            }
        }
    }

    private void pickup(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "pickup");
        String pickup = "@e[type=jeg:pickup,tag=doors,limit=1]";
        // Shut: along the left (driver's) side, aft then forward, at local x 1.6 (the cab is 1.15 wide each side).
        Walk shutAft = this.walk(context, server, id, this.ground(context, id, 1.6D, 3.6D), this.ground(context, id, 1.6D, -3.0D), 30, null);
        Walk shutFwd = this.walk(context, server, id, this.ground(context, id, 1.6D, -1.5D), this.ground(context, id, 1.6D, 5.0D), 30, null);
        double shutAftZ = this.local(context, id, shutAft.end).z, shutFwdZ = this.local(context, id, shutFwd.end).z;
        this.log("pickup shut: along the left side aft, then forward", shutFwd, "reached local z " + fmt(shutAftZ) + " then " + fmt(shutFwdZ));
        this.expect(shutAftZ < -1.0D && shutFwdZ > 3.0D, "pickup: with the doors shut the side walks should pass (z " + fmt(shutAftZ) + ", " + fmt(shutFwdZ) + ")");

        // The driver's door opened by a villager boarding the driver's seat (and again before each walk, to hold it).
        Runnable openLeft = () -> {
            server.runCommand("ride @e[tag=riderA,limit=1] dismount");
            context.waitTicks(2);
            server.runCommand("ride @e[tag=riderA,limit=1] mount " + pickup);
        };
        // Control, oblique: along the side aft into the open door near its tip. The angled face may stop the player or slide
        // them out round the tip, but never let them through it (the swept check in walk() fails any overlap).
        Walk aft = this.walk(context, server, id, this.ground(context, id, 1.5D, 3.6D), this.ground(context, id, 1.5D, -3.0D), 20, openLeft);
        Vec3 aftEnd = this.local(context, id, aft.end);
        this.log("pickup driver's door open: oblique, along the side aft at its tip", aft, "local " + fmt(aftEnd.x) + ", " + fmt(aftEnd.z) + this.doors(context, server, id));
        this.expect(aftEnd.z > 1.35D || aftEnd.x > 1.93D + 0.2D,
                "pickup: aft along the side the open door should stop the player or turn them round its tip, at " + aftEnd);
        Walk fwd = this.walk(context, server, id, this.ground(context, id, 1.6D, -1.5D), this.ground(context, id, 1.6D, 5.0D), 20, openLeft);
        double fwdZ = this.local(context, id, fwd.end).z;
        this.log("pickup driver's door open: along the side forward into its back", fwd, "local z " + fmt(fwdZ) + this.doors(context, server, id));
        this.expect(fwd.touching && fwdZ > 0.4D && fwdZ < 0.85D, "pickup: the open driver's door should stop the player near local z 0.61, at " + fmt(fwdZ));
        Walk doorway = this.walk(context, server, id, this.ground(context, id, 3.5D, 0.5D), this.ground(context, id, -2.0D, 0.5D), 20, openLeft);
        double doorwayX = this.local(context, id, doorway.end).x;
        this.log("pickup driver's door open: into the doorway", doorway, "local x " + fmt(doorwayX) + this.doors(context, server, id));
        this.expect(doorway.touching && doorwayX > 1.3D && doorwayX < 1.6D, "pickup: the open doorway leads to the cab side (x ~1.45), at " + fmt(doorwayX));

        // Head-on into the middle of the open driver's door's outer face, the face and its normal taken from the collision
        // leaf itself (VehicleDoorLeaves, corners ordered along/up/out bits). A blocked player stops with the face
        // 0.3 * (|nx| + |nz|) from their centre (plus up to a 1/16 column). The pickup stands at 30 degrees, so the panel
        // meets the player as 1/16 stair steps: what is left of the push along a world axis the steps don't block creeps
        // them along the face (0.2 or so over the walk); the limit is that creep, well short of the panel's half length.
        Vec3[] leaf = ttv.migami.jeg.vehicle.collision.VehicleDoorLeaves.leaves("pickup").getFirst().corners(1.0F);
        double mx = (leaf[4].x + leaf[5].x) / 2.0D, mz = (leaf[4].z + leaf[5].z) / 2.0D;
        double nx = leaf[4].x - leaf[0].x, nz = leaf[4].z - leaf[0].z, nl = Math.hypot(nx, nz);
        nx /= nl;
        nz /= nl;
        double contact = 0.3D * (Math.abs(nx) + Math.abs(nz));
        Walk square = this.walk(context, server, id, this.ground(context, id, mx + 2.2D * nx, mz + 2.2D * nz),
                this.ground(context, id, mx - 1.0D * nx, mz - 1.0D * nz), 20, openLeft);
        Vec3 sq = this.local(context, id, square.end);
        double off = (sq.x - mx) * nx + (sq.z - mz) * nz, along = (sq.x - mx) * nz - (sq.z - mz) * nx;
        this.log("pickup driver's door open: head-on into the middle of its outer face (normal " + fmt(nx) + ", " + fmt(nz) + ", middle "
                + fmt(mx) + ", " + fmt(mz) + ")", square, "face distance " + fmt(off) + " (contact " + fmt(contact) + ") along " + fmt(along) + this.doors(context, server, id));
        this.expect(square.touching && off > contact - 0.07D && off < contact + 0.12D && Math.abs(along) < 0.35D,
                "pickup: head-on the open door should stop the player " + fmt(contact) + " off its face without sliding, at " + fmt(off) + " along " + fmt(along));

        // The passenger's door, for a second villager taking the passenger's seat.
        server.runCommand("ride @e[tag=riderB,limit=1] mount " + pickup);
        Runnable openRight = () -> {
            server.runCommand("ride @e[tag=riderB,limit=1] dismount");
            context.waitTicks(2);
            server.runCommand("ride @e[tag=riderB,limit=1] mount " + pickup);
        };
        Walk right = this.walk(context, server, id, this.ground(context, id, -1.5D, 3.6D), this.ground(context, id, -1.5D, -3.0D), 20, openRight);
        double rightZ = this.local(context, id, right.end).z;
        this.log("pickup passenger's door open: along the right side aft", right, "local z " + fmt(rightZ) + this.doors(context, server, id));
        this.expect(right.touching && rightZ > 1.35D && rightZ < 1.8D, "pickup: the open passenger's door should stop the player near local z 1.57, at " + fmt(rightZ));
        server.runCommand("ride @e[tag=riderA,limit=1] dismount");
        server.runCommand("ride @e[tag=riderB,limit=1] dismount");
        server.runCommand("tp @e[tag=riderA] 0.5 " + GROUND + " 10.5");
        server.runCommand("tp @e[tag=riderB] 0.5 " + GROUND + " 10.5");
        this.teleport(context, server, new Vec3(0.5D, GROUND, 10.5D), 0.0F);
    }

    private void lav25(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "lav25");
        String lav = "@e[type=jeg:lav25,tag=doors,limit=1]";
        context.waitTicks(70);
        Walk shut = this.walk(context, server, id, this.ground(context, id, 3.0D, -3.35D), this.ground(context, id, -3.0D, -3.35D), 30, null);
        double shutX = this.local(context, id, shut.end).x;
        this.log("lav25 shut: across behind the rear doors", shut, "local x " + fmt(shutX));
        this.expect(shutX < -1.5D, "LAV-25: with the doors shut the walk across the rear should pass, stopped at x " + fmt(shutX));

        Runnable open = () -> {
            server.runCommand("ride @e[tag=riderA,limit=1] dismount");
            context.waitTicks(2);
            server.runCommand("ride @e[tag=riderA,limit=1] mount " + lav);
        };
        Walk across = this.walk(context, server, id, this.ground(context, id, 3.0D, -3.35D), this.ground(context, id, -3.0D, -3.35D), 20, open);
        double acrossX = this.local(context, id, across.end).x;
        this.log("lav25 doors open: across behind the hull into the left door", across, "local x " + fmt(acrossX) + this.doors(context, server, id));
        this.expect(across.touching && acrossX > 1.0D && acrossX < 1.4D, "LAV-25: the open left rear door should stop the player near x 1.2, at " + fmt(acrossX));
        Walk inner = this.walk(context, server, id, this.ground(context, id, 0.0D, -3.35D), this.ground(context, id, 3.0D, -3.35D), 15, open);
        double innerX = this.local(context, id, inner.end).x;
        this.log("lav25 doors open: from between the doors outward into the left door's inside", inner, "local x " + fmt(innerX) + this.doors(context, server, id));
        this.expect(inner.touching && innerX > 0.1D && innerX < 0.45D, "LAV-25: the open door's inner face should stop the player near x 0.27, at " + fmt(innerX));
        Walk doorway = this.walk(context, server, id, this.ground(context, id, 0.0D, -6.0D), this.ground(context, id, 0.0D, 0.0D), 20, open);
        double doorwayZ = this.local(context, id, doorway.end).z;
        this.log("lav25 doors open: into the doorway between them", doorway, "local z " + fmt(doorwayZ) + this.doors(context, server, id));
        this.expect(doorway.touching && doorwayZ > -3.45D && doorwayZ < -3.2D, "LAV-25: between the open doors the player should reach the hull (z ~-3.3), at " + fmt(doorwayZ));
        server.runCommand("ride @e[tag=riderA,limit=1] dismount");
        this.teleport(context, server, new Vec3(0.5D, GROUND, 10.5D), 0.0F);
    }

    /** Crouched under the A-10's outer wing fairing (local x 4.94..6.93, y 1.65..1.90, z -1.27..-0.02). */
    private void standUp(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "a10");
        Vec3 under = this.ground(context, id, 5.97D, -0.65D);
        Vec3 clear = this.ground(context, id, 5.97D, -3.0D);
        float aft = this.yawTowards(under, clear);
        context.getInput().holdKey(options -> options.keyShift);
        context.waitTicks(5);
        this.teleport(context, server, under, aft);
        context.waitTicks(10);
        context.getInput().releaseKey(options -> options.keyShift);
        context.waitTicks(15);
        Pose[] held = this.poses(context, server);
        Walk stay = this.settle(context, server, id);
        this.log("a10: crouched under the wing fairing, sneak let go", stay, "pose client " + held[0] + " server " + held[1]);
        this.expect(held[0] == Pose.CROUCHING && held[1] == Pose.CROUCHING,
                "A-10: under the fairing the player should stay crouched, client " + held[0] + " server " + held[1]);
        this.expect(!stay.overlapping, "A-10: crouched under the fairing the player overlaps it");

        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(30);
        context.getInput().releaseKey(options -> options.keyUp);
        context.waitTicks(10);
        Pose[] out = this.poses(context, server);
        Walk walked = this.settle(context, server, id);
        double outZ = this.local(context, id, walked.end).z;
        this.log("a10: walked out from under the fairing", walked, "local z " + fmt(outZ) + ", pose client " + out[0] + " server " + out[1]);
        this.expect(outZ < -1.6D && out[0] == Pose.STANDING && out[1] == Pose.STANDING,
                "A-10: clear of the fairing the player should stand up, at z " + fmt(outZ) + " client " + out[0] + " server " + out[1]);

        // Control: crouched and let go beside the wing, in the open: stands at once.
        context.getInput().holdKey(options -> options.keyShift);
        context.waitTicks(5);
        this.teleport(context, server, clear, aft);
        context.getInput().releaseKey(options -> options.keyShift);
        context.waitTicks(10);
        Pose[] open = this.poses(context, server);
        LOG.info("[vehicle-doors] a10: control, crouched clear of the wing then let go: client {} server {}", open[0], open[1]);
        this.expect(open[0] == Pose.STANDING && open[1] == Pose.STANDING, "A-10: clear of the wing the player should stand up, client " + open[0] + " server " + open[1]);
        this.teleport(context, server, new Vec3(0.5D, GROUND, 10.5D), 0.0F);
    }

    /** Sneaking along the LAV-25's roof (2.03 up) and off its side: held at the edge, as on a block. */
    private void sneakEdge(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "lav25");
        Vec3 roof = this.world(context, id, 0.6D, 2.1D, 2.4D);
        Vec3 off = this.world(context, id, 4.0D, 2.1D, 2.4D);
        context.getInput().holdKey(options -> options.keyShift);
        context.waitTicks(5);
        this.teleport(context, server, roof, this.yawTowards(roof, off));
        context.waitTicks(10);
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(40);
        context.getInput().releaseKey(options -> options.keyUp);
        context.waitTicks(5);
        Walk edge = this.settle(context, server, id);
        context.getInput().releaseKey(options -> options.keyShift);
        Vec3 local = this.local(context, id, edge.end);
        this.log("lav25: sneaking off the roof's side", edge, "local " + local);
        this.expect(Math.abs(local.y - 2.03D) < 0.08D && local.x > 1.2D && local.x < 1.75D,
                "LAV-25: sneaking should hold the player at the roof's edge (y 2.03, x ~1.3-1.6), at " + local);
        this.teleport(context, server, new Vec3(0.5D, GROUND, 10.5D), 0.0F);
    }

    /**
     * The LAV-25's turret: people land on its roof (2.69), not on the antenna tips its shot box reaches (3.79), and on
     * the hull roof the turret's side still stops them.
     */
    private void turretRoof(ClientGameTestContext context, TestServerContext server) {
        int id = this.find(context, "lav25");
        this.teleport(context, server, this.world(context, id, 0.1D, 4.3D, -1.1D), 180.0F);
        context.waitTicks(30);
        Walk landed = this.settle(context, server, id);
        Vec3 roof = this.local(context, id, landed.end);
        this.log("lav25: dropped onto the turret roof", landed, "local " + roof);
        this.expect(Math.abs(roof.y - 2.69D) < 0.08D, "LAV-25: the player should land on the turret roof (y 2.69), at " + roof);

        Walk side = this.walk(context, server, id, this.world(context, id, -0.5D, 2.1D, 2.4D), this.world(context, id, -0.5D, 2.1D, -1.5D), 25, null);
        Vec3 stop = this.local(context, id, side.end);
        this.log("lav25: along the hull roof into the turret's front", side, "local " + stop);
        this.expect(side.touching && Math.abs(stop.y - 2.03D) < 0.08D && stop.z > 0.1D && stop.z < 0.6D,
                "LAV-25: the turret's front should stop the player on the hull roof (z ~0.4), at " + stop);
        this.teleport(context, server, new Vec3(0.5D, GROUND, 10.5D), 0.0F);
    }

    // ---- Walking and measuring (as VehicleOnFootCollisionClientGameTest).

    private record Walk(Vec3 end, Vec3 serverEnd, boolean touching, boolean overlapping, float leftDoor, float rightDoor) {
    }

    private Walk walk(ClientGameTestContext context, TestServerContext server, int id, Vec3 from, Vec3 to, int ticks, Runnable before) {
        if (before != null) {
            before.run();
        }
        this.teleport(context, server, from, this.yawTowards(from, to));
        if (before != null) {
            context.waitTicks(4);
        }
        context.getInput().holdKey(options -> options.keyUp);
        // Swept check: every other tick the player's box against the posed parts (doors included); "!" marks an overlap,
        // which is what passing through a panel looks like (sliding along it never overlaps).
        StringBuilder trace = new StringBuilder();
        boolean[] overlapped = new boolean[1];
        for (int tick = 0; tick < ticks; tick += 2) {
            if (before != null) {
                String step = context.computeOnClient(mc -> {
                    VehicleEntity vehicle = (VehicleEntity) mc.level.getEntity(id);
                    Vector4d at = vehicle.localToWorld(1.0F).invert(new Matrix4d())
                            .transform(new Vector4d(mc.player.getX(), mc.player.getY(), mc.player.getZ(), 1.0D));
                    AABB inner = mc.player.getBoundingBox().deflate(1.0E-3D);
                    AABB near = mc.player.getBoundingBox().inflate(TOUCH, -1.0E-3D, TOUCH);
                    boolean overlap = false, touch = false;
                    for (AABB part : VehicleBodyCollision.columns(vehicle, inner.inflate(1.0D))) {
                        overlap |= part.intersects(inner);
                        touch |= part.intersects(near);
                    }
                    overlapped[0] |= overlap;
                    Vec3 v = mc.player.getDeltaMovement();
                    return String.format(java.util.Locale.ROOT, " [%d x%.2f z%.2f d%.2f/%.2f v%.3f,%.3f%s%s]", mc.level.getGameTime() % 1000,
                            at.x, at.z, vehicle.doorOpen(1, 1.0F), vehicle.doorOpen(-1, 1.0F), v.x, v.z, touch ? " t" : "", overlap ? " !" : "");
                });
                trace.append(step);
            }
            context.waitTicks(2);
        }
        if (before != null) {
            LOG.info("[vehicle-doors] trace:{}", trace);
            this.expect(!overlapped[0], "the player overlapped a part during a walk:" + trace);
        }
        context.getInput().releaseKey(options -> options.keyUp);
        context.waitTicks(6);
        return this.settle(context, server, id);
    }

    private float yawTowards(Vec3 from, Vec3 to) {
        return (float) Math.toDegrees(Math.atan2(-(to.x - from.x), to.z - from.z));
    }

    private Walk settle(ClientGameTestContext context, TestServerContext server, int id) {
        Vec3 end = context.computeOnClient(mc -> mc.player.position());
        Vec3 serverEnd = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().position());
        float[] doorsAtStop = new float[2];
        boolean[] contact = context.computeOnClient(mc -> {
            VehicleEntity vehicle = (VehicleEntity) mc.level.getEntity(id);
            doorsAtStop[0] = vehicle.doorOpen(1, 1.0F);
            doorsAtStop[1] = vehicle.doorOpen(-1, 1.0F);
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
        return new Walk(end, serverEnd, contact[0], contact[1], doorsAtStop[0], doorsAtStop[1]);
    }

    /** The door sets' open fractions on the client and the server, which must agree. */
    private String doors(ClientGameTestContext context, TestServerContext server, int id) {
        float[] client = context.computeOnClient(mc -> {
            VehicleEntity vehicle = (VehicleEntity) mc.level.getEntity(id);
            return new float[]{vehicle.doorOpen(1, 1.0F), vehicle.doorOpen(-1, 1.0F)};
        });
        float[] serverOpen = server.computeOnServer(s -> {
            for (var level : s.getAllLevels()) {
                if (level.getEntity(id) instanceof VehicleEntity vehicle) {
                    return new float[]{vehicle.doorOpen(1, 1.0F), vehicle.doorOpen(-1, 1.0F)};
                }
            }
            return new float[]{Float.NaN, Float.NaN};
        });
        if (Math.abs(client[0] - serverOpen[0]) > 0.2F || Math.abs(client[1] - serverOpen[1]) > 0.2F) {
            this.failures.append("door poses disagree: client ").append(client[0]).append('/').append(client[1])
                    .append(" server ").append(serverOpen[0]).append('/').append(serverOpen[1]).append('\n');
        }
        return String.format(java.util.Locale.ROOT, "; doors client %.2f/%.2f server %.2f/%.2f", client[0], client[1], serverOpen[0], serverOpen[1]);
    }

    private Pose[] poses(ClientGameTestContext context, TestServerContext server) {
        Pose client = context.computeOnClient(mc -> mc.player.getPose());
        Pose onServer = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().getPose());
        return new Pose[]{client, onServer};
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

    private Vec3 world(ClientGameTestContext context, int id, double x, double y, double z) {
        return context.computeOnClient(mc -> {
            Matrix4d pose = ((VehicleEntity) mc.level.getEntity(id)).localToWorld(1.0F);
            Vector4d at = pose.transform(new Vector4d(x, y, z, 1.0D));
            return new Vec3(at.x, at.y, at.z);
        });
    }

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
        LOG.info("[vehicle-doors] {}: client {} server {} touching {} overlapping {} (doors at that tick {}/{}); {}", what,
                walk.end, walk.serverEnd, walk.touching, walk.overlapping, fmt(walk.leftDoor), fmt(walk.rightDoor), detail);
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
