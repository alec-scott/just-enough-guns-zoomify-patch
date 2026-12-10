package ttv.migami.jeg.vehicle.imported;

import java.util.List;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.data.subdata.VehicleWeaponInfo;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.entity.Plz05Entity;
import ttv.migami.jeg.vehicle.entity.ShellGunEntity;
import ttv.migami.jeg.vehicle.entity.Yx100Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.ShellBallistics;

/**
 * An imported tank or gun (design/vehicle-import): fires jeg's 5-inch shells, the YX-100's flat and fast from a tank,
 * the PLZ-05's on its top charge from artillery. The muzzle is the first shell weapon's in the vehicle's data, and the
 * elevation limits are the source's (ImportedVehicles.Spec).
 */
public final class ImportedShellGunEntity extends ShellGunEntity {
    private static final List<Shell> TANK_SHELLS = List.of(
            new Shell(Yx100Entity.HE_WEAPON, Mk42Entity.HE, "hud.jeg.shell.he_proximity"),
            new Shell(Yx100Entity.AP_WEAPON, Mk42Entity.AP, "hud.jeg.shell.ap"),
            new Shell(Yx100Entity.CM_WEAPON, Mk42Entity.CM, "hud.jeg.shell.cluster"),
            new Shell(Yx100Entity.GS_WEAPON, Mk42Entity.INCENDIARY, "hud.jeg.shell.incendiary"));
    private static final List<Shell> ARTILLERY_SHELLS = List.of(
            new Shell(Plz05Entity.HE_WEAPON, Mk42Entity.HE, "hud.jeg.shell.he_proximity"),
            new Shell(Plz05Entity.AP_WEAPON, Mk42Entity.AP, "hud.jeg.shell.ap"),
            new Shell(Plz05Entity.CM_WEAPON, Mk42Entity.CM, "hud.jeg.shell.cluster"),
            new Shell(Plz05Entity.GS_WEAPON, Mk42Entity.INCENDIARY, "hud.jeg.shell.incendiary"));

    private final ImportedVehicles.Spec spec;

    public ImportedShellGunEntity(EntityType<? extends VehicleEntity> type, Level level, String id) {
        super(type, level, id, 1);
        this.spec = ImportedVehicles.get(id);
    }

    private boolean artillery() {
        return this.spec != null && "artillery".equals(this.spec.gun());
    }

    @Override
    public ShellBallistics ballistics() {
        return this.artillery() ? Plz05Entity.CHARGES.get(Plz05Entity.CHARGES.size() - 1) : Yx100Entity.BALLISTICS;
    }

    @Override
    public List<Shell> shells() {
        return this.artillery() ? ARTILLERY_SHELLS : TANK_SHELLS;
    }

    /** The first shell weapon's muzzle in the data, with the turret straight ahead. */
    @Override
    public List<Vec3> muzzlesRest() {
        for (VehicleWeaponInfo weapon : this.vehicleData().defaults().weapons()) {
            if (weapon.hasMuzzle() && this.shellFor(weapon.weaponId()) != null) {
                return List.of(new Vec3(weapon.muzzleX(), weapon.muzzleY(), weapon.muzzleZ()));
            }
        }
        var turret = this.vehicleData().defaults().turret();
        return List.of(new Vec3(turret.originX() + turret.barrelX(), turret.originY() + turret.barrelY(), turret.originZ() + turret.barrelZ() + 3.0D));
    }

    @Override
    public List<String> recoilBones() {
        return List.of();
    }

    @Override
    public double spread() {
        return this.artillery() ? 0.05D : 0.02D;
    }

    @Override
    public String reportSound() {
        // Its own copies of the gun's recordings (vehicle.<id>.fire, fire_distant, ...; design/vehicle-import).
        return "vehicle." + this.vehicleDataId().getPath();
    }

    @Override
    public float reportLoudness() {
        return 3.0F;
    }

    @Override
    public float recoilPixels() {
        return 0.0F;
    }

    @Override
    public int recoilTicks() {
        return 8;
    }

    @Override
    public float minElevation() {
        return this.spec == null ? -8.0F : this.spec.minElevation();
    }

    @Override
    public float maxElevation() {
        return this.spec == null ? 20.0F : this.spec.maxElevation();
    }

    @Override
    public String hudTitle() {
        return "hud.jeg." + this.vehicleDataId().getPath() + ".title";
    }
}
