package ttv.migami.jeg.vehicle.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class TechnicalGunnerPose {
    private TechnicalGunnerPose() {}

    @Nullable
    public static VehicleEntity station(HumanoidRenderState state) {
        var level = Minecraft.getInstance().level;
        return level != null && state instanceof AvatarRenderState avatar ? station(level.getEntity(avatar.id)) : null;
    }

    @Nullable
    public static VehicleEntity station(@Nullable Entity rider) {
        if (rider instanceof Player && rider.getVehicle() instanceof VehicleEntity vehicle
                && (vehicle.getType() == ModEntities.PICKUP_HMG.get() || vehicle.getType() == ModEntities.PICKUP_TOW.get())
                && vehicle.getSeatIndex(rider) == vehicle.turretSeat()) {
            return vehicle;
        }
        return null;
    }

    public static float partialTick() {
        return Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }

    public static void apply(VehicleEntity vehicle, ModelPart body, ModelPart rightLeg, ModelPart leftLeg,
                             ModelPart rightArm, ModelPart leftArm) {
        body.resetPose();
        rightLeg.resetPose();
        leftLeg.resetPose();
        if (vehicle.getType() == ModEntities.PICKUP_TOW.get()) {
            var seat = vehicle.vehicleData().defaults().seats().get(vehicle.turretSeat());
            // The TOW sight controls traverse with the turret and stay level as the tube elevates.
            aimArm(rightArm, -0.11 - seat.x(), 2.05 - seat.y(), -1.19 - seat.z());
            aimArm(leftArm, 0.21 - seat.x(), 2.13 - seat.y(), -1.20 - seat.z());
            return;
        }
        poseArm(vehicle, rightArm, 1);
        poseArm(vehicle, leftArm, -1);
    }

    private static void aimArm(ModelPart arm, double x, double up, double forward) {
        arm.resetPose();
        double lateral = x - arm.x / 16.0;
        arm.xRot = (float) -Math.atan2(Math.hypot(forward, lateral), (24.0 - arm.y) / 16.0 - up);
        arm.yRot = (float) -Math.atan2(lateral, forward);
    }

    private static void poseArm(VehicleEntity vehicle, ModelPart arm, int side) {
        arm.resetPose();
        var turret = vehicle.vehicleData().defaults().turret();
        var seat = vehicle.vehicleData().defaults().seats().get(vehicle.turretSeat());
        float pitch = vehicle.turretPitch(partialTick()) * Mth.DEG_TO_RAD;
        // Grip centers in pickup_hmg.geo.json, in blocks relative to the barrel pivot.
        double gripUp = 0.156;
        double gripForward = -0.718;
        double forward = turret.originZ() - seat.z() + gripForward * Mth.cos(pitch) + gripUp * Mth.sin(pitch);
        double up = turret.originY() - seat.y() + gripUp * Mth.cos(pitch) - gripForward * Mth.sin(pitch);
        double inward = side * (Math.abs(arm.x) / 16.0 - 0.117);
        arm.xRot = (float) -Math.atan2(Math.hypot(forward, inward), (24.0 - arm.y) / 16.0 - up);
        arm.yRot = (float) -Math.atan2(inward, forward);
    }
}
