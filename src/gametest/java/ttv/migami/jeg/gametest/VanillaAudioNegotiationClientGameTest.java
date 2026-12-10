package ttv.migami.jeg.gametest;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.IntBuffer;
import java.util.Arrays;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import org.lwjgl.openal.ALC10;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.client.audio.AudioOutputLayout;

/**
 * JEG leaves the sound device's negotiation to vanilla, as up to yftm.31: yftm.32's stereo HRTF request changed every
 * vanilla sound on a player's 7.1 headphone route (2026-12-08). With Directional Audio on and off, the attributes
 * Minecraft opens the device with must be vanilla's own, and the negotiated HRTF, status and output mode must match a
 * control device opened on the same output with those attributes and no mod code in between.
 */
public class VanillaAudioNegotiationClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int ALC_NUM_HRTF_SPECIFIERS_SOFT = 0x1994;
    private static final int ALC_HRTF_ID_SOFT = 0x1996;
    private static final int ALC_OUTPUT_LIMITER_SOFT = 0x199A;
    private static final int ALC_ALL_DEVICES_SPECIFIER = 0x1013;

    @Override
    public void runTest(ClientGameTestContext context) {
        boolean before = context.computeOnClient(mc -> mc.options.directionalAudio().get());
        try {
            for (boolean directional : new boolean[]{true, false}) {
                context.runOnClient(mc -> {
                    mc.options.directionalAudio().set(directional);
                    mc.getSoundManager().reload();
                });
                context.waitTicks(20);
                String report = context.computeOnClient(mc -> compare(mc, directional));
                LOG.info("[vanilla-audio] directional {}: {}", directional ? "on" : "off", report);
            }
        } finally {
            context.runOnClient(mc -> {
                mc.options.directionalAudio().set(before);
                mc.getSoundManager().reload();
            });
            context.waitTicks(20);
        }
        LOG.info("[vanilla-audio] COMPLETE");
    }

    private static String compare(Minecraft mc, boolean directional) {
        try {
            Object library = field(field(mc.getSoundManager(), "soundEngine"), "library");
            long device = (long) field(library, "currentDevice");
            int[] game = state(device);
            check(AudioOutputLayout.outputMode() == game[2], "JEG's recorded output mode 0x" + Integer.toHexString(AudioOutputLayout.outputMode())
                    + " differs from the device's 0x" + Integer.toHexString(game[2]));
            String name = ALC10.alcGetString(device, ALC_ALL_DEVICES_SPECIFIER);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                int[] live = toArray(invokeCreateAttributes(library, stack, directional));
                int[] vanilla = toArray(vanillaAttributes(stack, device, directional));
                check(Arrays.equals(live, vanilla), "Minecraft's device attributes are not vanilla's: " + Arrays.toString(live)
                        + " vs " + Arrays.toString(vanilla));
                for (int i = 0; i + 1 < live.length; i += 2) {
                    check(live[i] != AudioOutputLayout.ALC_OUTPUT_MODE_SOFT, "an output mode is requested: " + Arrays.toString(live));
                }
                String head = "device='" + name + "' hrtf=" + game[0] + " status=" + game[1] + " mode=0x" + Integer.toHexString(game[2]);
                if (name != null && name.contains("Wave File Writer")) {
                    return head + " (control skipped: a second wave device would overwrite the capture)";
                }
                long control = ALC10.alcOpenDevice(name);
                check(control != 0L, "control device did not open on '" + name + "'");
                try {
                    long ctx = ALC10.alcCreateContext(control, vanillaAttributes(stack, control, directional));
                    check(ctx != 0L, "control context did not open");
                    int[] ref = state(control);
                    ALC10.alcDestroyContext(ctx);
                    check(Arrays.equals(game, ref), "the game negotiated hrtf=" + game[0] + " status=" + game[1] + " mode=0x"
                            + Integer.toHexString(game[2]) + " but vanilla attributes on the same output give hrtf=" + ref[0]
                            + " status=" + ref[1] + " mode=0x" + Integer.toHexString(ref[2]));
                    return head + " = control";
                } finally {
                    ALC10.alcCloseDevice(control);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** Vanilla 26.1.2 {@code Library.createAttributes}, rebuilt from its bytecode. */
    private static IntBuffer vanillaAttributes(MemoryStack stack, long device, boolean hrtf) {
        IntBuffer out = stack.callocInt(11);
        if (ALC10.alcGetInteger(device, ALC_NUM_HRTF_SPECIFIERS_SOFT) > 0) {
            out.put(AudioOutputLayout.ALC_HRTF_SOFT).put(hrtf ? 1 : 0).put(ALC_HRTF_ID_SOFT).put(0);
        }
        out.put(ALC_OUTPUT_LIMITER_SOFT).put(1).put(0).flip();
        return out;
    }

    private static IntBuffer invokeCreateAttributes(Object library, MemoryStack stack, boolean hrtf) throws ReflectiveOperationException {
        Method m = library.getClass().getDeclaredMethod("createAttributes", MemoryStack.class, boolean.class);
        m.setAccessible(true);
        return (IntBuffer) m.invoke(library, stack, hrtf);
    }

    private static int[] toArray(IntBuffer attrs) {
        int[] out = new int[attrs.remaining()];
        attrs.duplicate().get(out);
        return out;
    }

    private static int[] state(long device) {
        return new int[]{ALC10.alcGetInteger(device, AudioOutputLayout.ALC_HRTF_SOFT),
                ALC10.alcGetInteger(device, AudioOutputLayout.ALC_HRTF_STATUS_SOFT),
                ALC10.alcGetInteger(device, AudioOutputLayout.ALC_OUTPUT_MODE_SOFT)};
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            LOG.error("[vanilla-audio] FAILED: {}", message);
            throw new AssertionError(message);
        }
    }
}
