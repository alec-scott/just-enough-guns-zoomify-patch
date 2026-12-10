package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.renderer.base.BoneSnapshots;
import net.minecraft.util.Mth;
import ttv.migami.jeg.vehicle.entity.ShellGunEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.imported.ImportedVehicles;

/**
 * Poses an imported vehicle's moving parts from its spec (design/vehicle-import/vehicles.json): rotors turn with the
 * helicopter's rotor (tail rotors six times as fast, as the AH-6's), propellers and fans with the jet's fan, and the
 * turret and gun bones with the turret. Turns are added to the bones' own, so a tilted rotor keeps its tilt.
 */
final class ImportedVehicleRig {
    private static final float TAIL_ROTOR_RATIO = 6.0F;

    private ImportedVehicleRig() {}

    static void pose(VehicleEntity vehicle, float partialTick, BoneSnapshots snapshots) {
        ImportedVehicles.Spec spec = ImportedVehicles.get(vehicle.vehicleDataId().getPath());
        if (spec == null) {
            return;
        }
        float rotor = vehicle.propellerRot(partialTick);
        float fan = vehicle.jetFanRotation(partialTick) * Mth.DEG_TO_RAD;
        for (ImportedVehicles.Spin spin : spec.spins()) {
            float angle = spin.fan() ? fan : spin.axis() == 'y' ? rotor : rotor * TAIL_ROTOR_RATIO;
            float turn = angle * spin.sign();
            snapshots.ifPresent(spin.bone(), snapshot -> {
                switch (spin.axis()) {
                    case 'x' -> snapshot.setRotX(snapshot.getRotX() + turn);
                    case 'y' -> snapshot.setRotY(snapshot.getRotY() + turn);
                    default -> snapshot.setRotZ(snapshot.getRotZ() + turn);
                }
            });
        }
        // A shell gun's "turret" and "barrel" bones are already laid by the renderer's shell-gun pose.
        boolean shellGun = vehicle instanceof ShellGunEntity;
        if (!spec.turretBone().isEmpty() && !(shellGun && "turret".equals(spec.turretBone()))) {
            float yaw = vehicle.turretYaw(partialTick) * Mth.DEG_TO_RAD;
            snapshots.ifPresent(spec.turretBone(), snapshot -> snapshot.setRotY(snapshot.getRotY() + yaw));
        }
        if (!spec.barrelBone().isEmpty() && !(shellGun && "barrel".equals(spec.barrelBone()))) {
            float elevation = Mth.clamp(-vehicle.turretPitch(partialTick), spec.minElevation(), spec.maxElevation())
                    * Mth.DEG_TO_RAD * spec.barrelSign();
            snapshots.ifPresent(spec.barrelBone(), snapshot -> snapshot.setRotX(snapshot.getRotX() + elevation));
        }
    }
}
