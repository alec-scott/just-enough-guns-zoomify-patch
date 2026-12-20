package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.world.entity.EntitySpawnReason;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.network.ClientNetworkHandler;
import ttv.migami.jeg.network.NetworkHandler;
import ttv.migami.jeg.vehicle.client.VehicleClientState;
import ttv.migami.jeg.vehicle.client.render.Ac130Renderer;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;

public final class Ac130LandingClientGameTest implements FabricClientGameTest {
    private record Pose(double y, float bank, float pitch, float gear, boolean grounded,
                        double left, double right, double nose) {
        static Pose read(Ac130Entity plane) {
            var m = plane.localToWorld(1);
            // Deployed tire contact points in model coordinates, relative to the flat runway.
            double main = m.m31() + 60 + .47 * m.m21();
            return new Pose(plane.getY(), plane.roll(), plane.getXRot(), plane.jetGear(), plane.onGround(),
                    main - 2.17125 * m.m01(), main + 2.17125 * m.m01(), m.m31() + 60 + 9.29 * m.m21());
        }

        void check(boolean settled) {
            if (gear != 1 || !(Math.abs(y + 60) < .002)
                    || settled && !(Math.abs(bank) < .01 && Math.abs(left) < .005
                    && Math.abs(right) < .005 && Math.abs(nose) < .005)) {
                throw new AssertionError("AC-130 runway contact " + this);
            }
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        TestWorldSave save;
        java.util.UUID last;
        try (var world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            var server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("tp @a 57 -60 100");
            world.getClientLevel().waitForChunksRender();
            Ac130FlapTest.check(context, server);
            land(context, server, 0, false, 64);
            land(context, server, 18, true, 120);
            last = land(context, server, 18, false, 176);
        }
        try (var world = save.open()) {
            var server = world.getServer();
            world.getClientLevel().waitForChunksRender();
            context.waitTicks(15);
            int id = server.computeOnServer(mc -> mc.overworld().getEntity(last).getId());
            compare(context, server, id, "reload", true);
        }
    }

    private static java.util.UUID land(ClientGameTestContext context, TestServerContext server,
                                       float bank, boolean parked, int x) {
        server.runCommand("tp @a " + (x - 7) + " -60 100");
        context.waitTicks(8);
        int id = server.computeOnServer(mc -> {
            var level = mc.overworld();
            var plane = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
            plane.snapTo(x, -60, 100, 0, 0);
            level.addFreshEntity(plane);
            var player = mc.getPlayerList().getPlayers().getFirst();
            if (!player.startRiding(plane, true, true)) throw new AssertionError("mount");
            return plane.getId();
        });
        context.waitTicks(10);
        if (parked) {
            server.runOnServer(mc -> {
                var plane = (Ac130Entity) mc.overworld().getEntity(id);
                plane.setPos(x, -50, 90);
                plane.setOnGround(false);
                plane.verticalCollisionBelow = false;
                plane.setRoll(-28);
                plane.setDeltaMovement(0, 0, 1.4);
                plane.changeSeat(mc.getPlayerList().getPlayers().getFirst());
                NetworkHandler.broadcastForcedVehicleState(plane);
            });
            context.waitTicks(5);
            context.runOnClient(mc -> {
                var plane = (Ac130Entity) mc.level.getEntity(id);
                System.out.println("AC130 gunner " + Pose.read(plane));
                if (plane.getSeatIndex(mc.player) != Ac130Entity.GUNNER_SEAT || plane.roll() > -10)
                    throw new AssertionError("Missing banked gunner view");
                ClientNetworkHandler.sendVehicleChangeSeat(id);
            });
            context.waitTicks(6);
        }
        server.runOnServer(mc -> {
            var plane = (Ac130Entity) mc.overworld().getEntity(id);
            plane.setPos(x, -59.72, 100);
            plane.setOnGround(false);
            plane.verticalCollisionBelow = false;
            plane.setXRot(-2);
            plane.setRoll(bank);
            plane.setDeltaMovement(0, -.125, parked ? .3 : 1.4);
            if (parked) NetworkHandler.broadcastForcedVehicleState(plane);
        });
        for (int tick = 0; tick < 30; tick++) {
            context.waitTicks(1);
            if (server.computeOnServer(mc -> mc.overworld().getEntity(id).onGround())) break;
        }
        if (parked) context.waitTicks(60);
        server.runOnServer(mc -> {
            var plane = (Ac130Entity) mc.overworld().getEntity(id);
            var player = mc.getPlayerList().getPlayers().getFirst();
            System.out.println("AC130 exit " + Pose.read(plane));
            if (!plane.onGround() || player.getVehicle() != plane || !plane.canDismountPlayer(player)
                    || parked && plane.getDeltaMovement().horizontalDistance() > .01
                    || !parked && bank != 0 && plane.roll() < 1) throw new AssertionError("touchdown setup");
            if (!parked) player.stopRiding();
        });
        if (parked) {
            context.runOnClient(mc -> {
                var plane = (Ac130Entity) mc.level.getEntity(id);
                System.out.println("AC130 pilot " + Pose.read(plane));
                if (plane.getControllingPassenger() != mc.player) throw new AssertionError("Missing pilot");
                Pose.read(plane).check(true);
                plane.clearClientControlState();
                VehicleClientState.clear();
                ClientNetworkHandler.sendVehicleDismount(id);
            });
            context.waitTicks(4);
        }
        context.waitTicks(1);
        compare(context, server, id, parked ? "parked exit" : "exit+1", parked);
        context.waitTicks(24);
        if (bank != 0) {
            double z = server.computeOnServer(mc -> mc.overworld().getEntity(id).getZ());
            server.runCommand("tp @a " + x + " -60 " + (z + 34) + " 180 -5");
            context.waitTicks(10);
            boolean hud = context.computeOnClient(mc -> mc.options.hideGui);
            try {
                context.runOnClient(mc -> {
                    mc.options.hideGui = true;
                    mc.gui.getChat().clearMessages(true);
                });
                context.waitTicks(3);
                context.takeScreenshot(parked ? "ac130_parked" : "ac130_immediate");
            } finally {
                context.runOnClient(mc -> mc.options.hideGui = hud);
            }
        }
        compare(context, server, id, "settled", true);
        server.runOnServer(mc -> {
            var player = mc.getPlayerList().getPlayers().getFirst();
            if (!player.startRiding(mc.overworld().getEntity(id), true, true)) throw new AssertionError("remount");
        });
        context.waitTicks(10);
        context.runOnClient(mc -> {
            if (mc.player.getVehicle() != mc.level.getEntity(id)) throw new AssertionError("missing remount");
            Pose.read((Ac130Entity) mc.player.getVehicle()).check(true);
        });
        server.runOnServer(mc -> mc.getPlayerList().getPlayers().getFirst().stopRiding());
        context.waitTicks(8);
        return server.computeOnServer(mc -> mc.overworld().getEntity(id).getUUID());
    }

    private static void compare(ClientGameTestContext context, TestServerContext server, int id,
                                String stage, boolean settled) {
        Pose actual = server.computeOnServer(mc -> {
            var player = mc.getPlayerList().getPlayers().getFirst();
            if (player.isPassenger() || player.isInWall() || !player.isAlive() || player.getHealth() < 20
                    || !mc.overworld().noCollision(player, player.getBoundingBox())) throw new AssertionError("unsafe exit");
            return Pose.read((Ac130Entity) mc.overworld().getEntity(id));
        });
        Pose observer = context.computeOnClient(mc -> {
            var plane = (Ac130Entity) mc.level.getEntity(id);
            var below = plane.blockPosition().below();
            if (!mc.level.getBlockState(below).isCollisionShapeFullBlock(mc.level, below)) {
                throw new AssertionError("Missing runway beneath observed aircraft");
            }
            if (stage.equals("reload") && Ac130Renderer.flapTravel(plane) != 0F)
                throw new AssertionError("Parked flaps deployed on reload");
            return Pose.read(plane);
        });
        System.out.println("AC130 " + stage + " server " + actual + " observer " + observer);
        // A stationary observer spawn has no movement packet carrying onGround. Check its wheel heights instead.
        if (!actual.grounded()) throw new AssertionError("Server lost runway support");
        if (!stage.equals("reload") && !observer.grounded()) throw new AssertionError("Observer lost contact");
        actual.check(settled);
        observer.check(settled);
    }
}
