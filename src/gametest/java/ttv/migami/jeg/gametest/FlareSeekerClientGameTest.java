package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.projectile.VehicleDecoyEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;

public class FlareSeekerClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        var settings = FlareServerSettings.load();
        int view = context.computeOnClient(mc -> mc.options.renderDistance().get());
        int simulation = context.computeOnClient(mc -> mc.options.simulationDistance().get());
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(settings.view());
            mc.options.simulationDistance().set(settings.simulation());
        });
        try (var world = context.worldBuilder().create()) {
            settings.verify(world.getServer());
            for (String weapon : new String[]{"vehicle_fim92_missile", "vehicle_9m336_missile"}) {
                for (boolean hostile : new boolean[]{false, true}) {
                    checkLaunch(context, world.getServer(), weapon, hostile);
                }
            }
        } finally {
            context.runOnClient(mc -> {
                mc.options.renderDistance().set(view);
                mc.options.simulationDistance().set(simulation);
            });
        }
    }

    private void checkLaunch(ClientGameTestContext context, TestServerContext server, String weapon, boolean hostile) {
        int lane = (hostile ? 64 : 0) + (weapon.equals("vehicle_fim92_missile") ? 128 : 0);
        server.runCommand("tp @a 0 100 " + lane);
        context.waitTicks(5);
        var missile = server.computeOnServer(s -> {
            var level = s.overworld();
            var player = s.getPlayerList().getPlayers().getFirst();
            Vec3 start = new Vec3(0, 180, lane);
            var owner = hostile ? EntityType.HUSK.create(level, EntitySpawnReason.COMMAND) : player;
            if (hostile) {
                owner.setPos(start.subtract(5, 0, 0));
                level.addFreshEntity(owner);
            }
            var launched = new VehicleMissileEntity(level, owner, null, start, new Vec3(1, 0, 0), Reference.id(weapon));
            launched.setTargetPoint(start.add(320, 0, 0));
            if (!level.addFreshEntity(launched) || launched.enemyLaunched() != hostile) {
                throw new AssertionError("Invalid launcher fixture for " + weapon);
            }
            return launched;
        });
        context.waitTicks(3);
        server.runCommand("tp @a 224 100 " + lane);
        int flareId = -1;
        for (int i = 0; i < 100; i++) {
            context.waitTicks(1);
            if (flareId < 0) {
                flareId = server.computeOnServer(s -> {
                    var player = s.getPlayerList().getPlayers().getFirst();
                    if (missile.getX() < player.getX() - 45 || missile.isRemoved()) {
                        return -1;
                    }
                    var flare = VehicleDecoyEntity.flare(s.overworld(), player, missile.position().add(20, 8, 8),
                            new Vec3(0, 1, 0), 0.1F, 0);
                    return s.overworld().addFreshEntity(flare) ? flare.getId() : -1;
                });
            } else {
                int expected = flareId;
                if (server.computeOnServer(s -> {
                    var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, s.registryAccess());
                    missile.saveWithoutId(out);
                    return out.buildResult().getIntOr("TargetId", -1) == expected;
                })) {
                    return;
                }
            }
        }
        String flight = server.computeOnServer(s -> " ticks=" + missile.tickCount + " x=" + missile.getX()
                + " removal=" + missile.getRemovalReason());
        throw new AssertionError(weapon + " hostile=" + hostile + " failed long-range flare acquisition, flare=" + flareId + flight);
    }
}
