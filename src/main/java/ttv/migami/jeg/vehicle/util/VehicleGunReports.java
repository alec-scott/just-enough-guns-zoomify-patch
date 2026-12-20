package ttv.migami.jeg.vehicle.util;

import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

/**
 * The ground vehicles' guns heard as the aircraft guns are (fleet plan Phase 0.3, guide section 7): each shot sends a
 * {@link ttv.migami.jeg.network.GunReportPayload} with the gun's report set ({@code <sound>.fire}, {@code .fire_distant},
 * {@code .fire_interior}; design/vehicle-guns/prepare_audio.py) and a loudness on the shared distance curve, instead of
 * a hand-gun sound with Minecraft's linear fall-off. Their rounds also fly the long-range path. Helicopter and jet guns
 * keep their own looping sound.
 */
public final class VehicleGunReports {
    /** A gun's report set and how loud it is before distance (the aircraft guns are 2.5). */
    public record Report(String sound, float loudness) {}

    private static final Report CANNON_20MM = new Report("vehicle.gun.20mm", 2.3F);
    private static final Report CANNON_30MM = new Report("vehicle.gun.30mm", 2.5F);
    /** The flak cannon's 35 mm: the 30 mm's report, heard further. */
    private static final Report FLAK_35MM = new Report("vehicle.gun.30mm", 2.9F);
    /** The LAV-25's M242 dual feeds (design/lav25/prepare_audio.py): AP sharper crack, HE-I deeper blast. */
    private static final Report CANNON_25MM = new Report("vehicle.gun.25mm", 2.45F);
    private static final Report CANNON_25MM_HE = new Report("vehicle.gun.25mm_he", 2.50F);
    private static final Report HEAVY_MG = new Report("vehicle.gun.hmg", 2.0F);
    private static final Report COAX = new Report("vehicle.gun.coax", 1.6F);
    /** The LAV-25's coaxial M240: routed to the sentry / CH-47 side-gun report in sounds.json. */
    private static final Report M240 = new Report("vehicle.gun.m240", 2.0F);
    /** The sentry's 7.62 mm: a real Negev's report (design/sentry/prepare_audio.py). */
    private static final Report SENTRY = new Report("vehicle.gun.sentry", 2.0F);
    /**
     * The CH-47's door guns, voiced as an MG34 (the user, 2026-11-25): a real belt-fed machine gun's report (SBW's M60)
     * made heavier for the 7.92x57 round (design/chinook/prepare_door_gun.py; no MG34 recording under a checkable
     * licence exists).
     */
    public static final Report DOOR_GUN = new Report("vehicle.gun.door_gun", 2.1F);

    private VehicleGunReports() {}

    /** The report for a vehicle gun, or null for weapons heard another way (missiles, shells, hand guns). */
    @Nullable
    public static Report forWeapon(@Nullable Identifier weapon) {
        if (weapon == null) {
            return null;
        }
        String path = weapon.getPath();
        return switch (path) {
            case "vehicle_20mm_cannon" -> CANNON_20MM;
            case "vehicle_25mm_cannon" -> CANNON_25MM;
            case "vehicle_25mm_cannon_he" -> CANNON_25MM_HE;
            case "vehicle_30mm_cannon", "vehicle_30mm_cannon_he" -> CANNON_30MM;
            case "vehicle_flak_35mm" -> FLAK_35MM;
            case "vehicle_coax_machine_gun" -> COAX;
            case "vehicle_m240_machine_gun" -> M240;
            case "vehicle_sentry_machine_gun" -> SENTRY;
            default -> path.startsWith("vehicle_") && (path.endsWith("_hmg") || path.endsWith("_rws")) ? HEAVY_MG : null;
        };
    }
}
