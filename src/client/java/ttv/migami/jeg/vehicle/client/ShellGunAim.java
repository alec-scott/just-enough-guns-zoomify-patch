package ttv.migami.jeg.vehicle.client;

import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.ShellGunEntity;

/**
 * A shell gun's fire control (the Mk42's, the BL-132's): the shared shell predictor ({@link ShellAim}) from the next
 * barrel's muzzle along the bore as the gun is laid this frame. {@link ImpactMarkerRenderer} marks the predicted
 * impact for the gunner. The AC-130's 105 mm uses the same predictor from its station.
 */
public final class ShellGunAim {
    private ShellGunAim() {}

    /** The AC-130's 105 mm: from the station's muzzle along its clamped bore, where the HUD marks the impact. */
    public static ShellAim.Prediction predict(Ac130Entity gunship, Ac130Entity.StationAim aim, float partialTick) {
        return ShellAim.predict(gunship.level(), gunship, gunship.muzzle(Ac130Entity.GUN_105, aim, partialTick),
                gunship.worldBore(aim, partialTick).scale(Ac130Entity.BALLISTICS_105.muzzleVelocity()), Ac130Entity.BALLISTICS_105);
    }

    public static ShellAim.Prediction predict(ShellGunEntity gun, float partialTick) {
        return ShellAim.predict(gun.level(), gun, gun.muzzle(partialTick),
                gun.barrelDirection(partialTick).scale(gun.ballistics().muzzleVelocity()), gun.ballistics());
    }
}
