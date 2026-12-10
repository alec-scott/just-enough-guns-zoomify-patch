package ttv.migami.jeg.vehicle.client.audio;

import org.lwjgl.openal.ALC10;

/**
 * The output layout OpenAL negotiated for Minecraft's sound device, read (never requested) each time the engine opens
 * it. JEG leaves the negotiation to vanilla; the radio only adapts its own panning to the result.
 */
public final class AudioOutputLayout {
    public static final int ALC_HRTF_SOFT = 0x1992;
    public static final int ALC_HRTF_STATUS_SOFT = 0x1993;
    public static final int ALC_OUTPUT_MODE_SOFT = 0x19AC;
    public static final int ALC_QUAD_SOFT = 0x1503;
    public static final int ALC_SURROUND_7_1_SOFT = 0x1506;

    private static volatile int outputMode;
    private static volatile int hrtf;

    private AudioOutputLayout() {}

    public static void read(long device) {
        if (device == 0L || !ALC10.alcIsExtensionPresent(device, "ALC_SOFT_output_mode")) {
            outputMode = 0;
            hrtf = 0;
            return;
        }
        outputMode = ALC10.alcGetInteger(device, ALC_OUTPUT_MODE_SOFT);
        hrtf = ALC10.alcGetInteger(device, ALC_HRTF_SOFT);
    }

    public static int outputMode() {
        return outputMode;
    }

    /** Quad, 5.1, 6.1 or 7.1 without HRTF: sounds behind the listener go to the rear and side channels. */
    public static boolean surround() {
        int mode = outputMode;
        return hrtf == 0 && mode >= ALC_QUAD_SOFT && mode <= ALC_SURROUND_7_1_SOFT;
    }
}
