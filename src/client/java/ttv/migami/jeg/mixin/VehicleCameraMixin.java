package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.vehicle.client.Ac130GunnerCamera;
import ttv.migami.jeg.vehicle.client.VehicleCameraHandler;
import ttv.migami.jeg.vehicle.client.overlay.Ac130Sensor;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

@Mixin(Camera.class)
public abstract class VehicleCameraMixin implements VehicleCameraHandler.VehicleCameraAccess {
    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0D);

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Shadow
    protected abstract void move(float x, float y, float z);

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    public abstract float getCameraEntityPartialTicks(DeltaTracker deltaTracker);

    @Shadow
    @Final
    private Quaternionf rotation;

    @Shadow
    @Final
    private Vector3f forwards;

    @Shadow
    @Final
    private Vector3f up;

    @Shadow
    @Final
    private Vector3f left;

    @Shadow
    private Entity entity;

    // Only the camera becomes first person. F5 and cabin audio still use the selected perspective.
    @ModifyExpressionValue(method = {"alignWithEntity", "tickFov"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/CameraType;isFirstPerson()Z"))
    private boolean jeg$sensorPerspective(boolean firstPerson) {
        return firstPerson || Ac130Sensor.zoomView(Minecraft.getInstance());
    }

    @Inject(
            method = "update",
            at = @At("TAIL")
    )
    private void jeg$setupVehicleCamera(DeltaTracker deltaTracker, CallbackInfo callback) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || this.entity != player || !(player.getVehicle() instanceof VehicleEntity vehicle)) {
            return;
        }
        float partialTick = this.getCameraEntityPartialTicks(deltaTracker);
        CameraType cameraType = minecraft.options.getCameraType();
        boolean detached = !cameraType.isFirstPerson() && !Ac130Sensor.zoomView(minecraft);
        boolean thirdPersonReverse = cameraType.isMirrored();
        if (detached && vehicle.isJetPodView(player)) {
            // A jet's targeting pod is the same view in every camera mode.
            Vec3 podPosition = vehicle.cameraPositionFor(player, partialTick);
            this.jeg$setCameraRotation(vehicle.cameraRotationFor(player, partialTick));
            this.setPosition(podPosition.x, podPosition.y, podPosition.z);
            return;
        }
        if (detached && vehicle instanceof Ac130Entity plane && plane.isPortCrewStation(plane.getSeatIndex(player))) {
            var view = Ac130GunnerCamera.view(plane, player, partialTick, thirdPersonReverse);
            this.setRotation(view.yaw(), view.pitch());
            this.setPosition(view.position().x, view.position().y, view.position().z);
            return;
        }
        if (detached) {
            if (VehicleCameraHandler.isTailCameraActive(vehicle)) {
                Vec3 position = vehicle.tailCameraPosition(partialTick);
                this.jeg$setCameraRotation(vehicle.tailCameraRotation(partialTick));
                this.setPosition(position.x, position.y, position.z);
                return;
            }
            if (!vehicle.usesVehiclePoseTransform()) {
                VehicleCameraHandler.applyThirdPersonCameraOffset((Camera) (Object) this);
                return;
            }
            Vec3 cameraPosition = vehicle.detachedPoseCameraPositionFor(player, partialTick);
            if (VehicleCameraHandler.isFreeLookActive(vehicle) || VehicleCameraHandler.isGunnerChaseCamera(player, vehicle)) {
                // Orbit the vehicle at the normal chase-camera height and distance, following the player's view (free
                // look, or a gunner, who aims with it).
                Vec3 vehiclePosition = vehicle.getPosition(partialTick);
                Vec3 offset = cameraPosition.subtract(vehiclePosition);
                Vec3 pivot = vehiclePosition.add(0.0D, offset.y, 0.0D);
                float yaw = player.getViewYRot(partialTick);
                float pitch = player.getViewXRot(partialTick);
                if (thirdPersonReverse) {
                    yaw += 180.0F;
                    pitch = -pitch;
                }
                Vec3 look = Vec3.directionFromRotation(pitch, yaw);
                cameraPosition = pivot.subtract(look.scale(offset.horizontalDistance()));
                this.jeg$setCameraRotation(new Vec3(yaw, pitch, 0.0D));
                this.setPosition(cameraPosition.x, cameraPosition.y, cameraPosition.z);
                return;
            }
            if (thirdPersonReverse && vehicle instanceof ChinookEntity) {
                Vec3 origin = vehicle.getPosition(partialTick);
                Vec3 offset = cameraPosition.subtract(origin);
                cameraPosition = origin.add(-offset.x, offset.y, -offset.z);
                Vec3 look = origin.add(0.0D, vehicle.getBbHeight() * 0.5D, 0.0D).subtract(cameraPosition);
                float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
                float pitch = (float) Math.toDegrees(Math.atan2(-look.y, look.horizontalDistance()));
                this.setRotation(yaw, pitch);
                this.setPosition(cameraPosition.x, cameraPosition.y, cameraPosition.z);
                return;
            }
            Vec3 cameraRotation = vehicle.aircraftCameraRotationFor(partialTick);
            float yaw = (float) cameraRotation.x;
            float pitch = (float) cameraRotation.y;
            if (thirdPersonReverse) {
                yaw += 180.0F;
                pitch = -pitch;
                cameraRotation = new Vec3(yaw, pitch, -cameraRotation.z);
            } else {
                cameraRotation = new Vec3(yaw, pitch, cameraRotation.z);
            }
            this.jeg$setCameraRotation(cameraRotation);
            this.setPosition(cameraPosition.x, cameraPosition.y, cameraPosition.z);
            return;
        }
        vehicle.refreshClientTurretAim(player, partialTick);
        Vec3 cameraPosition = vehicle.cameraPositionFor(player, partialTick);
        Vec3 cameraRotation = vehicle.cameraRotationFor(player, partialTick);
        if (ttv.migami.jeg.vehicle.client.PilotHeadLook.applies(player, vehicle)) {
            float yaw = vehicle instanceof Ac130Entity ? vehicle.renderYaw(partialTick)
                    : net.minecraft.util.Mth.rotLerp(partialTick, vehicle.yRotO, vehicle.getYRot());
            Vec3 pinned = new Vec3(yaw,
                    vehicle.cameraPitch(partialTick) + vehicle.cockpitViewDown(), 0.0D);
            Vec3 head = ttv.migami.jeg.vehicle.client.PilotHeadLook.view(player, vehicle, pinned);
            if (head != null) {
                cameraRotation = head;
            }
        }
        if ((vehicle.vehicleData().defaults().vehicleType() == ttv.migami.jeg.vehicle.data.subdata.VehicleType.LAND
                || vehicle.vehicleData().defaults().vehicleType() == ttv.migami.jeg.vehicle.data.subdata.VehicleType.BOAT)
                && !ttv.migami.jeg.vehicle.client.VehicleClientState.zoomDown()) {
            // The crew feels the hull (VehicleFeel): its rock, the running rumble and the jolt of a landing. Not through
            // a gun sight (zoomed), which is stabilised.
            cameraPosition = cameraPosition.add(0.0D, ttv.migami.jeg.vehicle.client.VehicleFeel.cameraLift(vehicle, partialTick), 0.0D);
            cameraRotation = cameraRotation.add(0.0D, ttv.migami.jeg.vehicle.client.VehicleFeel.cameraPitch(vehicle, partialTick),
                    ttv.migami.jeg.vehicle.client.VehicleFeel.cameraRoll(vehicle, partialTick));
        }
        this.jeg$setCameraRotation(cameraRotation);
        this.setPosition(cameraPosition.x, cameraPosition.y, cameraPosition.z);
    }

    @Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
    private void jeg$adjustVehicleFov(float partialTick, CallbackInfoReturnable<Float> cir) {
        float fov = cir.getReturnValueF();
        float adjusted = VehicleCameraHandler.adjustFov(fov);
        // Only override when JEG's vehicle zoom actually changes the FOV. Calling setReturnValue
        // cancels the method and skips other mods' return-value modifiers (e.g. Zoomify).
        if (adjusted != fov) {
            cir.setReturnValue(adjusted);
        }
    }

    @ModifyVariable(method = "getMaxZoom", at = @At("HEAD"), argsOnly = true)
    private float jeg$adjustVehicleCameraDistance(float startingDistance) {
        return VehicleCameraHandler.thirdPersonCameraDistance(startingDistance);
    }

    @Override
    public void jeg$moveVehicleCamera(float x, float y, float z) {
        this.move(x, y, z);
    }

    private void jeg$setCameraRotation(Vec3 cameraRotation) {
        float yaw = (float) cameraRotation.x;
        float pitch = (float) cameraRotation.y;
        float roll = (float) cameraRotation.z;
        // Always go through setRotation: besides the angles it marks the camera's cached view matrices dirty.
        // Writing the fields directly left the world rendering with a stale rotation whenever the vehicle banked.
        this.setRotation(yaw, pitch);
        if (roll == 0.0F) {
            return;
        }
        this.rotation.rotationYXZ((float) Math.PI - yaw * DEG_TO_RAD, -pitch * DEG_TO_RAD, roll * DEG_TO_RAD);
        // Same basis as vanilla's setRotation (forward -Z, left -X). With +Z and +X here, a banking vehicle's camera
        // reported its forward and left reversed, so anything reading them (the sound listener among others) was backwards.
        this.forwards.set(0.0F, 0.0F, -1.0F).rotate(this.rotation);
        this.up.set(0.0F, 1.0F, 0.0F).rotate(this.rotation);
        this.left.set(-1.0F, 0.0F, 0.0F).rotate(this.rotation);
    }
}
