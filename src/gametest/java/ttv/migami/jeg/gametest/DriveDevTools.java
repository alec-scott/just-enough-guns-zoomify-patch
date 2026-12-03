package ttv.migami.jeg.gametest;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.client.VehicleFeel;
import ttv.migami.jeg.vehicle.client.audio.GroundVehicleAudio;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Dev-only driving log for play-tests (pack client with -PwithMcp): {@code /jegdrive <ticks>} logs, every tick, the
 * ridden vehicle's speed (km/h), heading, the angle between heading and travel (slip), the yaw rate, VehicleFeel's tyre
 * skid, and the gear, rpm and load GroundVehicleAudio hears ({@code [jegdrive]} lines in the log).
 */
final class DriveDevTools {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-drive-dev");
    private static int ticks;
    private static Vec3 last;
    private static float lastYaw;

    private DriveDevTools() {}

    static void init() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegdrive")
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("ticks", IntegerArgumentType.integer(1, 2400))
                                .executes(context -> {
                                    ticks = IntegerArgumentType.getInteger(context, "ticks");
                                    last = null;
                                    context.getSource().sendFeedback(Component.literal("[jegdrive] logging " + ticks + " ticks"));
                                    return 1;
                                }))));
        ClientTickEvents.END_CLIENT_TICK.register(DriveDevTools::tick);
    }

    private static void tick(Minecraft mc) {
        if (ticks <= 0 || mc.player == null) return;
        ticks--;
        if (!(mc.player.getRootVehicle() instanceof VehicleEntity v)) return;
        Vec3 pos = v.position();
        if (last != null) {
            Vec3 d = pos.subtract(last);
            double speed = Math.hypot(d.x, d.z);
            Vec3 heading = Vec3.directionFromRotation(0.0F, v.getYRot());
            double cross = heading.x * d.z - heading.z * d.x;
            double slip = speed < 1.0E-3D ? 0.0D : Math.toDegrees(Math.atan2(cross, heading.x * d.x + heading.z * d.z));
            float[] engine = GroundVehicleAudio.engine(v.getId());
            LOG.info(String.format(java.util.Locale.ROOT,
                    "[jegdrive] t%d kmh %.1f yaw %.1f yawRate %.2f slip %.1f skid %.2f gear %d rpm %.2f load %.2f brake %s at %.1f %.1f %.1f",
                    v.tickCount, speed * 72.0D, Mth.wrapDegrees(v.getYRot()), Mth.wrapDegrees(v.getYRot() - lastYaw), slip,
                    VehicleFeel.skid(v), GroundVehicleAudio.gear(v.getId()), engine[0], engine[1], v.driverBraking(),
                    pos.x, pos.y, pos.z));
        }
        last = pos;
        lastYaw = v.getYRot();
    }
}
