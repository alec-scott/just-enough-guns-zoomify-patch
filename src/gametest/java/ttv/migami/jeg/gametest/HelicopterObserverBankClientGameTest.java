package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public class HelicopterObserverBankClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("execute as @p at @s run summon jeg:ah6 ~6 ~3 ~");
            context.waitTicks(40);
            context.runOnClient(mc -> {
                VehicleEntity helicopter = mc.level.getEntitiesOfClass(VehicleEntity.class, mc.player.getBoundingBox().inflate(100)).getFirst();
                helicopter.setRoll(10.0F);
                helicopter.syncAuthoritativeState(helicopter.getX(), helicopter.getY(), helicopter.getZ(), 0, 0, 0,
                        helicopter.getYRot(), helicopter.getXRot(), 30.0F, false);
                helicopter.setRoll(-20.0F);
                if (Math.abs(helicopter.roll() - 10.0F) > 0.01F) throw new AssertionError("observer bank was not cached");
                helicopter.tickCount += 6;
                if (Math.abs(helicopter.roll() + 20.0F) > 0.01F) throw new AssertionError("stale bank did not return to tracked value");
                helicopter.syncAuthoritativeState(helicopter.getX(), helicopter.getY(), helicopter.getZ(), 0, 0, 0,
                        helicopter.getYRot(), helicopter.getXRot(), 15.0F, false);
                if (Math.abs(helicopter.roll() + 20.0F) > 0.01F) throw new AssertionError("new interpolation reused stale bank");
                helicopter.tickCount += 6;
                helicopter.roll();
                helicopter.setRoll(10.0F);
                helicopter.syncAuthoritativeState(helicopter.getX(), helicopter.getY(), helicopter.getZ(), 0, 0, 0,
                        helicopter.getYRot(), helicopter.getXRot(), 25.0F, false);
                helicopter.setRoll(-20.0F);
                if (Math.abs(helicopter.roll() - 10.0F) > 0.01F) throw new AssertionError("flight bank not cached before wreck");
                try {
                    var field = VehicleEntity.class.getDeclaredField("DATA_WRECK");
                    field.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    var accessor = (net.minecraft.network.syncher.EntityDataAccessor<Integer>) field.get(null);
                    helicopter.getEntityData().set(accessor, 1);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
                if (!helicopter.isWrecked()) throw new AssertionError("wreck state not set");
                if (Math.abs(helicopter.roll() + 20.0F) > 0.01F) throw new AssertionError("wrecked observer kept the flight bank");
            });
        }
    }
}
