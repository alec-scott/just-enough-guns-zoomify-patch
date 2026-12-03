package ttv.migami.jeg.gametest;

import java.lang.reflect.Field;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import org.lwjgl.openal.ALC10;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * With Directional Audio on, the sound device runs in stereo HRTF ({@code StereoHrtfLibraryMixin}): a player's client
 * in the yftm pack came up in 7.1 with HRTF refused, and every sound behind them was about 12 dB quieter on headphones
 * (2026-12-03). Also checks Directional Audio off still opens the device without HRTF, and both survive an engine
 * restart.
 */
public class StereoHrtfClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int ALC_HRTF_SOFT = 0x1992;
    private static final int ALC_HRTF_STATUS_SOFT = 0x1993;
    private static final int ALC_OUTPUT_MODE_SOFT = 0x19AC;
    private static final int ALC_STEREO_HRTF_SOFT = 0x19B2;

    @Override
    public void runTest(ClientGameTestContext context) {
        boolean before = context.computeOnClient(mc -> mc.options.directionalAudio().get());
        try {
            setDirectional(context, true);
            int[] on = context.computeOnClient(StereoHrtfClientGameTest::state);
            LOG.info("[stereo-hrtf] directional on: hrtf={} status={} mode=0x{}", on[0], on[1], Integer.toHexString(on[2]));
            if (on[0] != 1 || on[2] != ALC_STEREO_HRTF_SOFT) {
                throw new AssertionError("Directional Audio on: expected stereo HRTF, got hrtf=" + on[0] + " status=" + on[1]
                        + " mode=0x" + Integer.toHexString(on[2]));
            }

            setDirectional(context, false);
            int[] off = context.computeOnClient(StereoHrtfClientGameTest::state);
            LOG.info("[stereo-hrtf] directional off: hrtf={} status={} mode=0x{}", off[0], off[1], Integer.toHexString(off[2]));
            if (off[0] != 0 || off[2] == ALC_STEREO_HRTF_SOFT) {
                throw new AssertionError("Directional Audio off: expected no HRTF, got hrtf=" + off[0]
                        + " mode=0x" + Integer.toHexString(off[2]));
            }
        } finally {
            setDirectional(context, before);
        }
    }

    /** Sets the option and restarts the sound engine, as the options screen does. */
    private static void setDirectional(ClientGameTestContext context, boolean value) {
        context.runOnClient(mc -> {
            mc.options.directionalAudio().set(value);
            mc.getSoundManager().reload();
        });
        context.waitTicks(20);
    }

    private static int[] state(Minecraft mc) {
        try {
            Object engine = field(mc.getSoundManager(), "soundEngine");
            long device = (long) field(field(engine, "library"), "currentDevice");
            return new int[]{ALC10.alcGetInteger(device, ALC_HRTF_SOFT), ALC10.alcGetInteger(device, ALC_HRTF_STATUS_SOFT),
                    ALC10.alcGetInteger(device, ALC_OUTPUT_MODE_SOFT)};
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }
}
