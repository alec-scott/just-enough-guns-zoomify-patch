package jegdebug;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.lang.reflect.Field;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.client.audio.VehicleRadioAudio;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/** Temporary diagnostics: logs the nearest playing vehicle radio's OpenAL state once a second. */
public final class JegDebugClient implements ClientModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("jeg-debug");
    static boolean on = true;
    static int tick;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (on && ++tick % 20 == 0) {
                try {
                    String line = describe(mc);
                    if (line != null) LOG.info("[jegdebug] {}", line);
                } catch (Throwable t) {
                    LOG.warn("[jegdebug] failed: {}", t.toString());
                }
            }
        });
        ClientCommandRegistrationCallback.EVENT.register((d, r) -> d.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegdebug").executes(c -> {
                    on = !on;
                    c.getSource().sendFeedback(Component.literal("jegdebug logging " + on));
                    return 1;
                }).then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("attrs").executes(c -> run(c.getSource(), "attrs")))
                  .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("probe").executes(c -> run(c.getSource(), "probe")))
                  .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("reset").executes(c -> run(c.getSource(), "reset")))
                  .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("resetplain").executes(c -> run(c.getSource(), "resetplain")))));
    }

    static int run(FabricClientCommandSource src, String what) {
        try {
            Minecraft mc = Minecraft.getInstance();
            long dev = (long) get(get(get(mc.getSoundManager(), "soundEngine"), "library"), "currentDevice");
            String out;
            switch (what) {
                case "attrs" -> out = "attrs " + attrs(dev) + " name=" + ALC10.alcGetString(dev, 0x1005);
                case "probe" -> {
                    String name = ALC10.alcGetString(dev, 0x1005);
                    long d2 = ALC10.alcOpenDevice(name);
                    long ctx;
                    try (org.lwjgl.system.MemoryStack s = org.lwjgl.system.MemoryStack.stackPush()) {
                        java.nio.IntBuffer at = s.callocInt(9);
                        at.put(6546).put(1).put(6550).put(0).put(6554).put(1).put(131075).put(4).put(0).flip();
                        ctx = ALC10.alcCreateContext(d2, at);
                    }
                    out = "probe dev2=" + d2 + " ctx=" + ctx + " " + attrs(d2) + " | mc " + attrs(dev);
                    if (ctx != 0) ALC10.alcDestroyContext(ctx);
                    ALC10.alcCloseDevice(d2);
                }
                default -> {
                    boolean mode = what.equals("reset");
                    boolean ok;
                    try (org.lwjgl.system.MemoryStack s = org.lwjgl.system.MemoryStack.stackPush()) {
                        java.nio.IntBuffer at = s.callocInt(11);
                        at.put(6546).put(1).put(6550).put(0).put(6554).put(1).put(131075).put(4);
                        if (mode) at.put(0x19AC).put(0x19B2);
                        at.put(0).flip();
                        ok = org.lwjgl.openal.SOFTHRTF.alcResetDeviceSOFT(dev, at);
                    }
                    out = what + " ok=" + ok + " " + attrs(dev);
                }
            }
            LOG.info("[jegdebug] {}", out);
            src.sendFeedback(Component.literal(out.length() > 250 ? out.substring(0, 250) : out));
        } catch (Throwable t) {
            LOG.warn("[jegdebug] " + what + " failed", t);
            src.sendError(Component.literal(what + " failed: " + t));
        }
        return 1;
    }

    static String attrs(long dev) {
        int n = ALC10.alcGetInteger(dev, 0x1002);
        int[] a = new int[Math.max(1, n)];
        ALC10.alcGetIntegerv(dev, 0x1003, a);
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "hrtf=%d status=%d mode=0x%x [", ALC10.alcGetInteger(dev, 6546),
                ALC10.alcGetInteger(dev, 6547), ALC10.alcGetInteger(dev, 0x19AC)));
        for (int i = 0; i + 1 < n; i += 2) {
            if (a[i] == 0) break;
            sb.append(String.format(Locale.ROOT, "0x%x=%d ", a[i], a[i + 1]));
        }
        return sb.append("]").toString();
    }

    static Object get(Object o, String name) throws Exception {
        Class<?> c = o.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    static String describe(Minecraft mc) throws Exception {
        if (mc.level == null || mc.player == null) return null;
        VehicleEntity vehicle = mc.level.getEntitiesOfClass(VehicleEntity.class, mc.player.getBoundingBox().inflate(64.0D)).stream()
                .filter(v -> VehicleRadioAudio.activeSound(v.getId()) != null)
                .min(Comparator.comparingDouble(v -> v.distanceToSqr(mc.player))).orElse(null);
        if (vehicle == null) return null;
        SoundInstance sound = VehicleRadioAudio.activeSound(vehicle.getId());
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 eye = camera.position();
        Vec3 to = new Vec3(sound.getX(), sound.getY(), sound.getZ()).subtract(eye);
        Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        double bearing = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, to.normalize().dot(look)))));
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT,
                "id=%d vol=%.3f bearing=%.0f dist=%.1f rel=%s rms=%.3f occ=%.2f enc=%.2f cut=%.0f cam=%.1f,%.1f,%.1f yaw=%.0f pitch=%.0f 3p=%s vehRot=%.0f pa=%s",
                vehicle.getId(), sound.getVolume(), bearing, to.length(), sound.isRelative(),
                VehicleRadioAudio.lastRms(vehicle.getId()), VehicleRadioAudio.wallOcclusion(vehicle.getId()),
                VehicleRadioAudio.roomEnclosure(vehicle.getId()), VehicleRadioAudio.cutoffHz(vehicle.getId()),
                eye.x, eye.y, eye.z, camera.yRot(), camera.xRot(), !mc.options.getCameraType().isFirstPerson(),
                vehicle.getYRot(), vehicle.radioPaMode()));

        Object engine = get(mc.getSoundManager(), "soundEngine");
        Object library = get(engine, "library");
        long dev = (long) get(library, "currentDevice");
        sb.append(String.format(Locale.ROOT, " | hrtf=%d status=%d mode=0x%x dirAudio=%s",
                ALC10.alcGetInteger(dev, 6546), ALC10.alcGetInteger(dev, 6547), ALC10.alcGetInteger(dev, 0x19AC),
                mc.options.directionalAudio().get()));
        float[] lp = new float[3];
        float[] lo = new float[6];
        AL10.alGetListenerfv(AL10.AL_POSITION, lp);
        AL10.alGetListenerfv(AL10.AL_ORIENTATION, lo);
        sb.append(String.format(Locale.ROOT, " | L pos=%.1f,%.1f,%.1f at=%.2f,%.2f,%.2f up=%.2f,%.2f,%.2f gain=%.2f",
                lp[0], lp[1], lp[2], lo[0], lo[1], lo[2], lo[3], lo[4], lo[5], AL10.alGetListenerf(AL10.AL_GAIN)));

        Map<?, ?> channels = (Map<?, ?>) get(engine, "instanceToChannel");
        Object handle = channels.get(sound);
        if (handle == null) {
            sb.append(" | no channel");
        } else {
            Object channel = get(handle, "channel");
            if (channel == null) {
                sb.append(" | channel null");
            } else {
                int src = (int) get(channel, "source");
                float[] sp = new float[3];
                AL10.alGetSourcefv(src, AL10.AL_POSITION, sp);
                int buf = AL10.alGetSourcei(src, AL10.AL_BUFFER);
                int ch = buf != 0 ? AL10.alGetBufferi(buf, AL10.AL_CHANNELS) : -1;
                sb.append(String.format(Locale.ROOT,
                        " | S src=%d pos=%.1f,%.1f,%.1f rel=%d gain=%.3f min=%.2f max=%.2f roll=%.2f ref=%.1f maxd=%.1f state=0x%x ch=%d spat=%d direct=%d radius=%.2f filt=%d dm=0x%x",
                        src, sp[0], sp[1], sp[2], AL10.alGetSourcei(src, AL10.AL_SOURCE_RELATIVE),
                        AL10.alGetSourcef(src, AL10.AL_GAIN), AL10.alGetSourcef(src, AL10.AL_MIN_GAIN), AL10.alGetSourcef(src, AL10.AL_MAX_GAIN),
                        AL10.alGetSourcef(src, AL10.AL_ROLLOFF_FACTOR), AL10.alGetSourcef(src, AL10.AL_REFERENCE_DISTANCE),
                        AL10.alGetSourcef(src, AL10.AL_MAX_DISTANCE), AL10.alGetSourcei(src, AL10.AL_SOURCE_STATE), ch,
                        AL10.alGetSourcei(src, 0x1214), AL10.alGetSourcei(src, 0x1033), AL10.alGetSourcef(src, 0x1031),
                        AL10.alGetSourcei(src, 0x20005), AL10.alGetSourcei(src, 0xD000)));
                AL10.alGetError();
            }
        }
        return sb.toString();
    }
}
