package ttv.migami.jeg.vehicle.util;

import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * Ground vehicles heard the way the aircraft are (fleet plan Phase 0.1 and 0.2, guide section 7): their engines play on
 * the client through GroundVehicleAudio (idle, working, cab and distant loops from design/ground-vehicles/prepare_audio.py,
 * the track clank for tracked hulls) on the shared distance curve, and the server sends far tracks so they are heard
 * beyond entity range. A vehicle listed here no longer plays the old once-a-second engine sound.
 *
 * @param idleLoudness loudness before distance with the engine idling (AircraftSoundRange; the A-10 flat out is 2.5)
 * @param workLoudness loudness flat out
 * @param tracked      a tracked hull: the track clank plays with the tracks' speed
 * @param cab          the driver sits in an enclosed hull: in first person they hear the muffled cab loop
 * @param startCatchTicks with a real start recording (engine_start, engine_stop and their _cab versions, from
 *                     design/ground-vehicles/prepare_starts.py): ticks into the start at which the engine catches and
 *                     the loops wind up; -1 for none (the loops wind up at once, silently)
 * @param gears        forward gears heard (GroundVehicleAudio's gearbox: the engine climbs through each and drops at the
 *                     change, the load lifting for the shift); 0 for an engine whose note just follows the road speed
 * @param shiftTicks   how long a gear change takes, ticks (a manual box's clutch, an automatic's shorter slur)
 */
public record GroundVehicleSounds(float idleLoudness, float workLoudness, boolean tracked, boolean cab, int startCatchTicks,
                                  int gears, int shiftTicks, int driveStartTicks) {
    public GroundVehicleSounds(float idleLoudness, float workLoudness, boolean tracked, boolean cab, int startCatchTicks) {
        this(idleLoudness, workLoudness, tracked, cab, startCatchTicks, 0, 0, 0);
    }

    public GroundVehicleSounds(float idleLoudness, float workLoudness, boolean tracked, boolean cab, int startCatchTicks,
                               int gears, int shiftTicks) {
        this(idleLoudness, workLoudness, tracked, cab, startCatchTicks, gears, shiftTicks, 0);
    }

    /**
     * The pickup's diesel, shared by the pickup and its technicals (design/pickup/prepare_audio.py): a five-speed manual,
     * a clutch's pause at each change (the user's review, 2026-12-03: "sound needs be dramatically improved and be
     * realistic for the vehicle"). The exterior and cab startup recordings both run for 3.3 seconds.
     */
    private static final GroundVehicleSounds PICKUP = new GroundVehicleSounds(0.7F, 1.4F, false, true, 28, 5, 7, 66);
    /**
     * The LAV-25's and the LAV-AD's engine, one 6V53T (design/lav25/prepare_audio.py): the catch is 2.0 s into the start;
     * its Allison automatic changes through five gears without a clutch's pause.
     */
    private static final GroundVehicleSounds LAV_8X8 = new GroundVehicleSounds(0.9F, 1.6F, false, true, 40, 5, 4);
    private static final Map<String, GroundVehicleSounds> PROFILES = Map.ofEntries(
            Map.entry("bmp2", new GroundVehicleSounds(1.0F, 1.7F, true, true, 60)),
            Map.entry("lav150", new GroundVehicleSounds(0.8F, 1.4F, false, true, 22)),
            Map.entry("lav25", LAV_8X8),
            Map.entry("lavad", LAV_8X8),
            Map.entry("plz05", new GroundVehicleSounds(1.1F, 1.8F, true, true, 20)),
            Map.entry("yx100", new GroundVehicleSounds(1.2F, 2.0F, true, true, 80)),
            // An open helm behind a windscreen: no cab loop.
            Map.entry("speedboat", new GroundVehicleSounds(0.9F, 1.7F, false, false, 12)),
            Map.entry("pickup", PICKUP), Map.entry("pickup_hmg", PICKUP), Map.entry("pickup_rocket", PICKUP), Map.entry("pickup_tow", PICKUP));

    /** Whether the vehicle has real start and stop recordings. */
    public boolean hasStart() {
        return this.startCatchTicks >= 0;
    }

    /** The profile for a vehicle id (the data id's path), or null for a vehicle heard another way. */
    @Nullable
    public static GroundVehicleSounds forVehicle(String vehicleId) {
        return PROFILES.get(vehicleId);
    }

    /** Whether the engine is heard through a gearbox (GroundVehicleAudio). */
    public boolean geared() {
        return this.gears > 0;
    }

    /** Loudness at a throttle from 0 (idle) to 1 (flat out). */
    public float loudness(float throttle) {
        return this.idleLoudness + (this.workLoudness - this.idleLoudness) * Math.max(0.0F, Math.min(1.0F, throttle));
    }
}
