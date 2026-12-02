package ttv.migami.jeg.gametest;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.client.render.MissileBlastRenderer;
import ttv.migami.jeg.network.MissileBlastPayload;

/**
 * Play-test blasts, drawn on this client only (no damage, no server): repeatable shots of the blast effects and their draw
 * cost without flying a missile in.
 * <ul>
 *   <li>{@code /jegblast <x> <y> <z> <power> <radius>}: one blast (AGM-65 7.5/8, Kh-39 14/12, medium 4.5/10).</li>
 *   <li>{@code /jegblast many <n> <x> <y> <z> <power> <radius> <spacing>}: n blasts in a row along x, for the cost of many at once.</li>
 *   <li>{@code /jegblast hold <tick>}: blasts stop ageing at that tick (and draw at it exactly), for contact sheets; -1 lets them run.</li>
 *   <li>{@code /jegblast distort <x>}: scales the shock front's view bend (1 in play, 0 off); {@code shells on|off}: the old drawn rim.</li>
 *   <li>{@code /jegblast aim <yaw> <pitch> <speed> <kind>}: later blasts come from a warhead travelling that way at that speed
 *   (blocks a tick; yaw and pitch as the player's), kind 0 HE, 1 shaped charge, 2 shell; {@code aim off}: still again.</li>
 *   <li>{@code /jegblast missile <weapon> <x y z> <vx vy vz>}: a real missile (e.g. vehicle_kh39_missile) on the integrated
 *   server, for the server's blast path; {@code last}: what the newest blast arrived with.</li>
 *   <li>{@code /jegblast clear}: removes every blast, plume and smoke screen.</li>
 * </ul>
 */
final class BlastDevTools {
    /** The warhead's travel for the next blasts (/jegblast aim), zero for a still charge. */
    private static Vec3 aimVelocity = Vec3.ZERO;
    private static byte aimKind = MissileBlastPayload.KIND_HE;

    private BlastDevTools() {}

    static void init() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegblast")
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("clear").executes(context -> {
                            MissileBlastRenderer.clear();
                            context.getSource().sendFeedback(Component.literal("[jegblast] cleared"));
                            return 1;
                        }))
                        // /jegblast last: what the newest blast arrived with (kind, speed, surface, shock size).
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("last").executes(context -> {
                            context.getSource().sendFeedback(Component.literal("[jegblast] " + MissileBlastRenderer.describeNewest()));
                            return 1;
                        }))
                        // /jegblast missile <weapon> <x y z> <vx vy vz>: a real missile on the integrated server (the server's
                        // blast path), launched by a marker so no guidance steers it.
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("missile")
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("weapon", com.mojang.brigadier.arguments.StringArgumentType.word())
                                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("x", DoubleArgumentType.doubleArg())
                                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("y", DoubleArgumentType.doubleArg())
                                                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("z", DoubleArgumentType.doubleArg())
                                                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("vx", DoubleArgumentType.doubleArg())
                                                                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("vy", DoubleArgumentType.doubleArg())
                                                                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("vz", DoubleArgumentType.doubleArg())
                                                                                        .executes(BlastDevTools::missile)))))))))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("aim")
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off").executes(context -> {
                                    aimVelocity = Vec3.ZERO;
                                    aimKind = MissileBlastPayload.KIND_HE;
                                    context.getSource().sendFeedback(Component.literal("[jegblast] aim off"));
                                    return 1;
                                }))
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Float>argument("yaw", FloatArgumentType.floatArg(-360.0F, 360.0F))
                                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Float>argument("pitch", FloatArgumentType.floatArg(-90.0F, 90.0F))
                                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Float>argument("speed", FloatArgumentType.floatArg(0.0F, 20.0F))
                                                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("kind", IntegerArgumentType.integer(0, 2))
                                                                .executes(context -> {
                                                                    double yaw = Math.toRadians(FloatArgumentType.getFloat(context, "yaw"));
                                                                    double pitch = Math.toRadians(FloatArgumentType.getFloat(context, "pitch"));
                                                                    float speed = FloatArgumentType.getFloat(context, "speed");
                                                                    aimVelocity = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch),
                                                                            Math.cos(yaw) * Math.cos(pitch)).scale(speed);
                                                                    aimKind = (byte) IntegerArgumentType.getInteger(context, "kind");
                                                                    context.getSource().sendFeedback(Component.literal("[jegblast] aim " + aimVelocity + " kind " + aimKind));
                                                                    return 1;
                                                                }))))))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("shells")
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on").executes(context -> {
                                    MissileBlastRenderer.drawShockShells = true;
                                    return 1;
                                }))
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off").executes(context -> {
                                    MissileBlastRenderer.drawShockShells = false;
                                    return 1;
                                })))
                        // /jegblast gui on|off: the HUD and chat (F1), for clean shots.
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("gui")
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on").executes(context -> {
                                    net.minecraft.client.Minecraft.getInstance().options.hideGui = false;
                                    return 1;
                                }))
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off").executes(context -> {
                                    net.minecraft.client.Minecraft.getInstance().options.hideGui = true;
                                    return 1;
                                })))
                        // /jegblast distort <x>: scales the shock front's view bend (BlastDistortion), 1 in play, 0 off.
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("distort")
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Float>argument("strength", FloatArgumentType.floatArg(0.0F, 20.0F))
                                        .executes(context -> {
                                            MissileBlastRenderer.distortionStrength = FloatArgumentType.getFloat(context, "strength");
                                            context.getSource().sendFeedback(Component.literal("[jegblast] distort " + MissileBlastRenderer.distortionStrength));
                                            return 1;
                                        })))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("hold")
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("tick", IntegerArgumentType.integer(-1, 600))
                                        .executes(context -> {
                                            MissileBlastRenderer.holdAge = IntegerArgumentType.getInteger(context, "tick");
                                            context.getSource().sendFeedback(Component.literal("[jegblast] hold " + MissileBlastRenderer.holdAge));
                                            return 1;
                                        })))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("many")
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("n", IntegerArgumentType.integer(1, 50))
                                        .then(position(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("spacing", DoubleArgumentType.doubleArg(0.0D, 200.0D))
                                                .executes(context -> blast(context, IntegerArgumentType.getInteger(context, "n"),
                                                        DoubleArgumentType.getDouble(context, "spacing")))))))
                        .then(position(null))));
    }

    /** x y z power radius, then {@code tail} (or run one blast when there is none). */
    private static RequiredArgumentBuilder<FabricClientCommandSource, Double> position(
            RequiredArgumentBuilder<FabricClientCommandSource, Double> tail) {
        RequiredArgumentBuilder<FabricClientCommandSource, Float> radius =
                RequiredArgumentBuilder.argument("radius", FloatArgumentType.floatArg(0.5F, 64.0F));
        if (tail == null) {
            radius.executes(context -> blast(context, 1, 0.0D));
        } else {
            radius.then(tail);
        }
        return RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("x", DoubleArgumentType.doubleArg())
                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("y", DoubleArgumentType.doubleArg())
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Double>argument("z", DoubleArgumentType.doubleArg())
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Float>argument("power", FloatArgumentType.floatArg(0.5F, 40.0F))
                                        .then(radius))));
    }

    private static int missile(CommandContext<FabricClientCommandSource> context) {
        String weapon = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "weapon");
        Vec3 at = new Vec3(DoubleArgumentType.getDouble(context, "x"), DoubleArgumentType.getDouble(context, "y"), DoubleArgumentType.getDouble(context, "z"));
        Vec3 velocity = new Vec3(DoubleArgumentType.getDouble(context, "vx"), DoubleArgumentType.getDouble(context, "vy"), DoubleArgumentType.getDouble(context, "vz"));
        net.minecraft.client.server.IntegratedServer server = net.minecraft.client.Minecraft.getInstance().getSingleplayerServer();
        if (server == null) {
            context.getSource().sendError(Component.literal("[jegblast] singleplayer only"));
            return 0;
        }
        server.execute(() -> {
            net.minecraft.server.level.ServerLevel level = server.overworld();
            net.minecraft.world.entity.Entity owner = net.minecraft.world.entity.EntityType.MARKER.create(level,
                    net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            owner.setPos(at.add(0.0D, 10.0D, 0.0D));
            level.addFreshEntity(owner);
            level.addFreshEntity(new ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity(level, owner, null, at, velocity,
                    ttv.migami.jeg.Reference.id(weapon)));
        });
        context.getSource().sendFeedback(Component.literal("[jegblast] missile " + weapon + " from " + at + " at " + velocity));
        return 1;
    }

    private static int blast(CommandContext<FabricClientCommandSource> context, int count, double spacing) {
        double x = DoubleArgumentType.getDouble(context, "x");
        double y = DoubleArgumentType.getDouble(context, "y");
        double z = DoubleArgumentType.getDouble(context, "z");
        float power = FloatArgumentType.getFloat(context, "power");
        float radius = FloatArgumentType.getFloat(context, "radius");
        for (int i = 0; i < count; i++) {
            MissileBlastRenderer.add(new MissileBlastPayload(new Vec3(x + i * spacing, y, z), power, radius, false, true)
                    .moving(aimVelocity, aimKind));
        }
        context.getSource().sendFeedback(Component.literal("[jegblast] " + count + " x power " + power + " at " + x + " " + y + " " + z));
        return 1;
    }
}
