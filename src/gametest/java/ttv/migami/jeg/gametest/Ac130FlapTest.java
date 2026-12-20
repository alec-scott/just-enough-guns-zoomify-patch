package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.client.render.Ac130Renderer;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

final class Ac130FlapTest {
    private static final EntityDataAccessor<Float> THROTTLE = throttle();

    @SuppressWarnings("unchecked")
    private static EntityDataAccessor<Float> throttle() {
        try {
            var field = VehicleEntity.class.getDeclaredField("DATA_JET_THROTTLE");
            field.setAccessible(true);
            return (EntityDataAccessor<Float>) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static void check(ClientGameTestContext context, TestServerContext server) {
        server.runCommand("time set noon");
        server.runCommand("weather clear");
        server.runCommand("tp @a 72 -60 91 32 -16");
        int id = server.computeOnServer(s -> {
            var plane = ModEntities.AC130.get().create(s.overworld(), EntitySpawnReason.COMMAND);
            plane.snapTo(64, -60, 100, 0, 0);
            s.overworld().addFreshEntity(plane);
            return plane.getId();
        });
        context.waitTicks(20);
        boolean hud = context.computeOnClient(mc -> mc.options.hideGui);
        server.runCommand("tick freeze");
        context.waitTicks(4);
        try {
            // Replay observer inputs in place to keep the camera, wing and lighting registered.
            sample(context, id, "park", 3, true, 0, 0, 0, 0);
            sample(context, id, "power", 10, true, .8F, .3, 0, 9);
            sample(context, id, "rotate", 12, true, 1, 1.4, 0, 18);
            sample(context, id, "liftoff", 12, false, 1, 1.6, .1, 18);
            sample(context, id, "climb", 10, false, 1, 1.9, .2, 9);
            sample(context, id, "cruise", 14, false, .6F, 4.5, 0, 0);
            sample(context, id, "approach", 32, false, .3F, 2, -.1, 27);
            sample(context, id, "goaround", 32, false, 1, 1.85, .08, 0);
            sample(context, id, "final", 42, false, .2F, 1.55, -.1, 36);
            sample(context, id, "rollout", 15, true, 0, .45, 0, 36);
            sample(context, id, "stopped", 42, true, 0, 0, 0, 0);
        } finally {
            context.runOnClient(mc -> mc.options.hideGui = hud);
            server.runOnServer(s -> s.overworld().getEntity(id).discard());
            server.runCommand("tick unfreeze");
        }
        server.runOnServer(s -> takeoff(s.overworld()));
    }

    private static void sample(ClientGameTestContext context, int id, String phase, int ticks,
                               boolean ground, float throttle, double speed, double rise, int expected) {
        context.runOnClient(mc -> {
            var plane = (Ac130Entity) mc.level.getEntity(id);
            plane.getEntityData().set(THROTTLE, throttle);
            plane.setOnGround(ground);
            plane.setDeltaMovement(0, rise, speed);
            float travel = Ac130Renderer.flapTravel(plane);
            for (int i = 0; i < ticks; i++) {
                plane.tickCount++;
                float before = travel;
                travel = Ac130Renderer.flapTravel(plane);
                if (Math.abs(before - travel) > .0251F
                        || Math.abs(Ac130Renderer.flapTravel(plane, .5F) - (before + travel) / 2) > .0001F)
                    throw new AssertionError("Flap interpolation " + phase);
            }
            System.out.println("AC130 flap " + phase + " ticks=" + ticks + " degrees=" + travel * 36);
            if (Math.abs(travel * 36 - expected) > .01F) throw new AssertionError(phase);
            mc.options.hideGui = true;
            mc.gui.getChat().clearMessages(true);
        });
        context.waitTicks(2);
        context.takeScreenshot("ac130_flap_" + phase);
    }

    private static void takeoff(ServerLevel level) {
        var plane = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
        var pilot = EntityType.VILLAGER.create(level, EntitySpawnReason.COMMAND);
        plane.snapTo(48, -60, 0, 0, 0);
        pilot.snapTo(48, -60, 0, 0, 0);
        pilot.setNoAi(true);
        pilot.addTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
        level.addFreshEntity(plane);
        level.addFreshEntity(pilot);
        try {
            plane.tick();
            if (!pilot.startRiding(plane, true, true)) throw new AssertionError("Pilot");
            var input = new VehicleInput(true, false, false, false, false, false, false,
                    false, false, false, false, false, -1, false, false, 0, -1);
            int deployed = -1, lift = -1;
            for (int tick = 1; tick <= 850; tick++) {
                plane.tickCount++;
                plane.setAiVehicleInput(input);
                plane.tick();
                float travel = Ac130Renderer.flapTravel(plane);
                if (travel == .5F && deployed < 0 && plane.onGround()) deployed = tick;
                if (lift < 0 && !plane.onGround() && plane.getDeltaMovement().y > 0) {
                    lift = tick;
                    if (deployed < 0 || travel != .5F) throw new AssertionError("Liftoff " + travel);
                }
                if (lift > 0 && travel == 0 && !plane.onGround()) {
                    System.out.println("AC130 runway ticks deployed=" + deployed + " lift=" + lift + " clean=" + tick);
                    return;
                }
            }
            throw new AssertionError("Incomplete takeoff");
        } finally {
            pilot.discard();
            plane.discard();
        }
    }
}
