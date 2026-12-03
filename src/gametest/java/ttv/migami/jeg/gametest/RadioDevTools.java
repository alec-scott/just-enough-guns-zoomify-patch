package ttv.migami.jeg.gametest;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import java.util.Comparator;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.client.audio.VehicleRadioAudio;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.radio.RadioActionPayload;

/**
 * Dev-only radio tools for play-tests (pack client with -PwithMcp).
 * <ul>
 *     <li>{@code /jegradio load <url>}: loads a URL (or {@code jeg:test_tone/<Hz>}) into the nearest vehicle within 10
 *     blocks, as its radio screen would.</li>
 *     <li>{@code /jegradio pa}: switches the nearest vehicle's radio between its cab stereo and the external PA.</li>
 *     <li>{@code /jegradio state}: logs the nearest playing radio's sound volume, its bearing from the camera's view
 *     (0 = ahead, 180 = behind) and the stream's RMS, occlusion and enclosure.</li>
 * </ul>
 */
final class RadioDevTools {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-radio-dev");

    private RadioDevTools() {}

    static void init() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegradio")
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("load")
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("url", StringArgumentType.greedyString())
                                        .executes(context -> {
                                            VehicleEntity vehicle = nearest();
                                            if (vehicle == null) {
                                                context.getSource().sendError(Component.literal("no vehicle within 10 blocks"));
                                                return 0;
                                            }
                                            String url = StringArgumentType.getString(context, "url");
                                            ClientPlayNetworking.send(RadioActionPayload.loadUrl(vehicle.getId(), url));
                                            context.getSource().sendFeedback(Component.literal("radio " + vehicle.getId() + " <- " + url));
                                            return 1;
                                        })))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("pa").executes(context -> {
                            VehicleEntity vehicle = nearest();
                            if (vehicle == null) {
                                context.getSource().sendError(Component.literal("no vehicle within 10 blocks"));
                                return 0;
                            }
                            ClientPlayNetworking.send(RadioActionPayload.simple(vehicle.getId(), RadioActionPayload.Action.TOGGLE_PA));
                            context.getSource().sendFeedback(Component.literal("radio " + vehicle.getId() + " PA toggled"));
                            return 1;
                        }))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("spotify").executes(context -> {
                            VehicleEntity vehicle = nearest();
                            if (vehicle == null) {
                                context.getSource().sendError(Component.literal("no vehicle within 10 blocks"));
                                return 0;
                            }
                            boolean on = ttv.migami.jeg.vehicle.client.audio.SpotifyClientStreamer.toggle(vehicle.getId());
                            context.getSource().sendFeedback(Component.literal("radio " + vehicle.getId() + " Spotify broadcast " + on));
                            return 1;
                        }))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("spotifyplay").executes(context -> {
                            ttv.migami.jeg.vehicle.client.audio.SpotifyClientStreamer.togglePlayPause();
                            context.getSource().sendFeedback(Component.literal("Spotify play/pause"));
                            return 1;
                        }))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("state").executes(context -> {
                            String line = describe();
                            LOG.info("[radio-dev] {}", line);
                            context.getSource().sendFeedback(Component.literal(line));
                            return 1;
                        }))));
    }

    private static VehicleEntity nearest() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return null;
        return mc.level.getEntitiesOfClass(VehicleEntity.class, mc.player.getBoundingBox().inflate(10.0D)).stream()
                .min(Comparator.comparingDouble(v -> v.distanceToSqr(mc.player))).orElse(null);
    }

    static String describe() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return "no level";
        VehicleEntity vehicle = mc.level.getEntitiesOfClass(VehicleEntity.class, mc.player.getBoundingBox().inflate(64.0D)).stream()
                .filter(v -> VehicleRadioAudio.activeSound(v.getId()) != null)
                .min(Comparator.comparingDouble(v -> v.distanceToSqr(mc.player))).orElse(null);
        if (vehicle == null) return "no playing radio";
        SoundInstance sound = VehicleRadioAudio.activeSound(vehicle.getId());
        var camera = mc.gameRenderer.getMainCamera();
        Vec3 eye = camera.position();
        Vec3 to = new Vec3(sound.getX(), sound.getY(), sound.getZ()).subtract(eye);
        Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        double bearing = sound.isRelative() ? 0.0D
                : Math.toDegrees(Math.acos(Mth.clamp(to.normalize().dot(look), -1.0D, 1.0D)));
        return String.format(java.util.Locale.ROOT,
                "id=%d vol=%.3f bearing=%.0f dist=%.1f relative=%s rms=%.4f occ=%.2f enc=%.2f cutoff=%.0f yaw=%.0f",
                vehicle.getId(), sound.getVolume(), bearing, to.length(), sound.isRelative(),
                VehicleRadioAudio.lastRms(vehicle.getId()), VehicleRadioAudio.wallOcclusion(vehicle.getId()),
                VehicleRadioAudio.roomEnclosure(vehicle.getId()), VehicleRadioAudio.cutoffHz(vehicle.getId()), camera.yRot());
    }
}
