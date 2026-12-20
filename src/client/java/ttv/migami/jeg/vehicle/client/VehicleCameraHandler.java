package ttv.migami.jeg.vehicle.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import ttv.migami.jeg.vehicle.data.subdata.CameraPos;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class VehicleCameraHandler {
    private static final float VEHICLE_ZOOM_DIVISOR = 3.0F;
    /** An action camera's wide lens. */
    private static final float TAIL_CAMERA_FOV_SCALE = 1.4F;
    private static final float TAIL_CAMERA_MAX_FOV = 125.0F;

    private VehicleCameraHandler() {}

    public static float adjustFov(float fov) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !(player.getVehicle() instanceof VehicleEntity vehicle)) {
            return fov;
        }
        if (vehicle.isPortCrewStation(vehicle.getSeatIndex(player))) {
            return ttv.migami.jeg.vehicle.client.overlay.Ac130Sensor.fov(Minecraft.getInstance(), fov);
        }
        if (isTailCameraActive(vehicle)) {
            return Math.min(TAIL_CAMERA_MAX_FOV, fov * TAIL_CAMERA_FOV_SCALE);
        }
        if (!VehicleClientState.isRidingVehicle()
                || VehicleClientState.vehicleId() != vehicle.getId()
                || !VehicleClientState.zoomDown()) {
            return fov;
        }
        return fov / VEHICLE_ZOOM_DIVISOR;
    }

    public static float thirdPersonCameraDistance(float fallbackDistance) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !(player.getVehicle() instanceof VehicleEntity vehicle)) {
            return fallbackDistance;
        }
        if (!VehicleClientState.isRidingVehicle() || VehicleClientState.vehicleId() != vehicle.getId()) {
            return fallbackDistance;
        }
        double configuredDistance = Math.abs(thirdPersonCameraFor(player, vehicle).z());
        return configuredDistance > 0.0D ? (float) configuredDistance : fallbackDistance;
    }

    public static void applyThirdPersonCameraOffset(net.minecraft.client.Camera camera) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || camera.entity() != player || !(player.getVehicle() instanceof VehicleEntity vehicle)) {
            return;
        }
        if (!VehicleClientState.isRidingVehicle()
                || VehicleClientState.vehicleId() != vehicle.getId()
                || Minecraft.getInstance().options.getCameraType().isFirstPerson()
                || vehicle.usesVehiclePoseTransform()) {
            return;
        }
        CameraPos cameraPos = thirdPersonCameraFor(player, vehicle);
        if (cameraPos.x() != 0.0D || cameraPos.y() != 0.0D) {
            ((VehicleCameraAccess) camera).jeg$moveVehicleCamera(0.0F, (float) cameraPos.y(), (float) -cameraPos.x());
        }
    }

    public static boolean isTailCameraActive(VehicleEntity vehicle) {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null
                && player.getVehicle() == vehicle
                && Minecraft.getInstance().options.getCameraType().isMirrored()
                && !vehicle.isPortCrewStation(vehicle.getSeatIndex(player))
                && !(vehicle instanceof ChinookEntity)
                && (vehicle.vehicleData().defaults().vehicleType() == ttv.migami.jeg.vehicle.data.subdata.VehicleType.HELICOPTER
                        || vehicle.isJet() || vehicle.hasHullCamera())
                && !isFreeLookActive(vehicle);
    }

    /**
     * An aircraft's gunner (a seat other than the pilot's that has weapons, such as the Mi-28's copilot) aims with the
     * mouse, so the chase camera orbits with their view as free look does. Locked behind the airframe it looked down
     * the nose, and the aim point sent from it put every shot where the aircraft pointed (the user, 2026-12-02).
     */
    public static boolean isGunnerChaseCamera(net.minecraft.world.entity.player.Player player, VehicleEntity vehicle) {
        int seatIndex = vehicle.getSeatIndex(player);
        var seats = vehicle.vehicleData().defaults().seats();
        if (seatIndex < 0 || seatIndex >= seats.size() || seats.get(seatIndex).driver()) {
            return false;
        }
        if (vehicle.isPortCrewStation(seatIndex)) return true;
        for (int i = 0; i < vehicle.vehicleData().defaults().weapons().size(); i++) {
            if (vehicle.canPassengerUseVehicleWeapon(player, i)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isFreeLookActive(VehicleEntity vehicle) {
        return VehicleClientState.isRidingVehicle()
                && VehicleClientState.vehicleId() == vehicle.getId()
                && VehicleClientState.freeLookDown()
                && vehicle.vehicleData().defaults().allowFreeCam();
    }

    public static boolean shouldHideHand() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !(player.getVehicle() instanceof VehicleEntity vehicle)) {
            return false;
        }
        return VehicleClientState.isRidingVehicle()
                && VehicleClientState.vehicleId() == vehicle.getId()
                && ((VehicleClientState.freeLookDown() && vehicle.vehicleData().defaults().allowFreeCam())
                || vehicle.shouldBanPassengerHand(player));
    }

    private static CameraPos thirdPersonCameraFor(LocalPlayer player, VehicleEntity vehicle) {
        int seatIndex = vehicle.getSeatIndex(player);
        if (seatIndex >= 0 && seatIndex < vehicle.vehicleData().defaults().seats().size()) {
            CameraPos seatCamera = vehicle.vehicleData().defaults().seats().get(seatIndex).zoomCamera();
            if (seatCamera.useAircraftCamera()) {
                return new CameraPos(seatCamera.aircraftX(), seatCamera.aircraftY(), seatCamera.aircraftZ());
            }
        }
        return vehicle.vehicleData().defaults().thirdPersonCamera();
    }

    public interface VehicleCameraAccess {
        void jeg$moveVehicleCamera(float x, float y, float z);
    }
}
