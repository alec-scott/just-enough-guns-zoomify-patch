package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.client.render.VanillaArmModels;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.client.VehicleClientState;
import ttv.migami.jeg.vehicle.client.VehiclePassengerRenderHandler;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public class TechnicalGunnerPoseClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule advance_time false");
            server.runCommand("time set noon");
            server.runCommand("tp @p 0.5 -60 -4.5 0 0");
            int id = server.computeOnServer(s -> {
                VehicleEntity pickup = ModEntities.PICKUP_HMG.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                pickup.snapTo(0.5D, -60.0D, 0.5D, 0.0F, 0.0F);
                pickup.addEnergy(pickup.maxVehicleEnergy());
                pickup.vehicleInventory().setItem(0, new ItemStack(BuiltInRegistries.ITEM.getValue(Reference.id("rifle_ammo")), 64));
                s.overworld().addFreshEntity(pickup);
                if (!s.getPlayerList().getPlayers().getFirst().startRiding(pickup, true, true)) {
                    throw new AssertionError("Failed to board the armed Technical");
                }
                return pickup.getId();
            });
            context.waitFor(mc -> mc.player.getVehicle() instanceof VehicleEntity v && v.getId() == id);
            context.runOnClient(mc -> {
                var state = new AvatarRenderState();
                state.id = mc.player.getId();
                state.isPassenger = true;
                VehiclePassengerRenderHandler.standAtStation(state);
                if (!state.isPassenger) {
                    throw new AssertionError("Technical driver must remain seated");
                }
            });
            for (int seat = 0; seat < 2; seat++) {
                context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
                context.waitTicks(8);
            }
            context.waitFor(mc -> ((VehicleEntity) mc.player.getVehicle()).getSeatIndex(mc.player) == 2);
            context.waitFor(mc -> ((VehicleEntity) mc.player.getVehicle()).selectedVehicleWeaponAmmo(mc.player) > 0);
            context.runOnClient(mc -> {
                var vehicle = (VehicleEntity) mc.player.getVehicle();
                var state = new AvatarRenderState();
                state.id = mc.player.getId();
                state.isPassenger = true;
                VehiclePassengerRenderHandler.standAtStation(state);
                var model = VanillaArmModels.forPlayer(mc.player);
                model.setupAnim(state);
                if (state.isPassenger || Math.abs(model.rightLeg.xRot) > 0.01F || Math.abs(model.leftLeg.xRot) > 0.01F
                        || model.rightArm.xRot > -1.1F || model.leftArm.xRot > -1.1F
                        || model.rightArm.yRot >= 0.0F || model.leftArm.yRot <= 0.0F) {
                    throw new AssertionError("Technical gunner must stand with both arms reaching for the grips");
                }
                double floorOffset = mc.player.getY() - vehicle.getY();
                double distance = mc.player.position().subtract(vehicle.position()).horizontalDistance();
                if (Math.abs(floorOffset - 0.61) > 0.05 || distance < 1.9) {
                    throw new AssertionError("Gunner feet must be on the bed behind the grips");
                }
            });
            context.runOnClient(mc -> {
                mc.options.hideGui = true;
                mc.gui.getChat().clearMessages(true);
            });
            context.waitTicks(2);
            context.takeScreenshot("technical_gunner_sight");

            int initialAmmo = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(id))
                    .selectedVehicleWeaponAmmo(s.getPlayerList().getPlayers().getFirst()));
            int previousFov = context.computeOnClient(mc -> mc.options.fov().get());
            context.runOnClient(mc -> {
                mc.options.fov().set(60);
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            });
            context.waitTicks(4);
            context.getInput().holdKey(options -> KeyBindings.VEHICLE_FREE_LOOK);
            context.getInput().holdKey(options -> options.keyAttack);
            try {
                context.waitFor(mc -> VehicleClientState.freeLookDown());
                context.runOnClient(mc -> {
                    mc.player.setYRot(-68.0F);
                    mc.player.setXRot(8.0F);
                });
                context.waitTicks(3);
                context.waitFor(mc -> ((VehicleEntity) mc.player.getVehicle()).selectedVehicleWeaponAmmo(mc.player) < initialAmmo);
                context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
                context.takeScreenshot("technical_gunner_firing_side");
            } finally {
                context.getInput().releaseKey(options -> options.keyAttack);
                context.getInput().releaseKey(options -> KeyBindings.VEHICLE_FREE_LOOK);
                context.runOnClient(mc -> {
                    mc.options.setCameraType(CameraType.FIRST_PERSON);
                    mc.options.fov().set(previousFov);
                    mc.options.hideGui = false;
                });
            }
            int remainingAmmo = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(id))
                    .selectedVehicleWeaponAmmo(s.getPlayerList().getPlayers().getFirst()));
            if (remainingAmmo >= initialAmmo) {
                throw new AssertionError("Technical gun did not fire");
            }
        }
    }
}
