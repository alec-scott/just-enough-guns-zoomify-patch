package ttv.migami.jeg.gametest;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.world.entity.Entity;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.client.render.Ac130Renderer;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

public final class Ac130AnimationDev implements ClientModInitializer {
    private static VehicleEntity driven;
    private static volatile int traceId = -1;
    private static volatile String label;
    private static final StringBuilder samples = new StringBuilder();
    private static long start;
    public static boolean cutaway;
    private static net.minecraft.client.player.RemotePlayer crew;
    private static boolean approachAirborne, rollout;
    private static String drive = "off";
    private static int driveTicks;

    @Override
    public void onInitializeClient() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
                Commands.literal("jegacmotion").then(Commands.argument("mode", StringArgumentType.word()).executes(ctx -> {
                    var mode = StringArgumentType.getString(ctx, "mode");
                    VehicleEntity plane = null;
                    for (Entity entity : ctx.getSource().getLevel().getAllEntities()) {
                        if (entity instanceof VehicleEntity v && v.entityTags().contains("anim_review")) plane = v;
                    }
                    if (plane == null) return 0;
                    if (mode.startsWith("crew")) {
                        final int id = plane.getId();
                        int seat = "crewEnd".equals(mode) ? -1 : Integer.parseInt(mode.substring(4));
                        var mc = Minecraft.getInstance();
                        mc.execute(() -> {
                            if (mc.level == null || !(mc.level.getEntity(id) instanceof VehicleEntity aircraft)) return;
                            if (crew != null) {
                                crew.stopRiding();
                                mc.level.removeEntity(crew.getId(), Entity.RemovalReason.DISCARDED);
                                crew = null;
                            }
                            cutaway = seat >= 0;
                            mc.options.hideGui = cutaway;
                            if (!cutaway) return;
                            crew = new net.minecraft.client.player.RemotePlayer(mc.level,
                                    new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "ReviewCrew"));
                            crew.snapTo(aircraft.getX(), aircraft.getY(), aircraft.getZ(), 0, 0);
                            mc.level.addEntity(crew);
                            crew.startRiding(aircraft, true, true);
                            aircraft.rememberSeatAssignment(crew, seat);
                            float yaw = aircraft.getYRot() - (aircraft.isPortCrewStation(seat) ? 90F : 0F);
                            crew.setYRot(yaw);
                            crew.setYHeadRot(yaw);
                            crew.setYBodyRot(yaw);
                        });
                    } else if ("remotePilot".equals(mode)) {
                        int id = plane.getId();
                        var mc = Minecraft.getInstance();
                        mc.execute(() -> {
                            if (mc.level == null || !(mc.level.getEntity(id) instanceof VehicleEntity v)) return;
                            for (Entity passenger : v.getPassengers()) passenger.stopRiding();
                            var pilot = new net.minecraft.client.player.RemotePlayer(mc.level,
                                    new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "TracePilot"));
                            pilot.startRiding(v, true, true);
                        });
                    } else if (mode.startsWith("trace")) {
                        traceId = plane.getId();
                        label = mode;
                    } else {
                        driven = plane;
                        drive = mode;
                        driveTicks = 0;
                        approachAirborne = false;
                        rollout = false;
                    }
                    return 1;
                }))));
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            if (driven == null || driven.isRemoved() || driven.level().getServer() != server) return;
            if ("off".equals(drive)) {
                driven.setAiVehicleInput(VehicleInput.EMPTY);
                driven = null;
                return;
            }
            if ("approach".equals(drive)) {
                if (!driven.onGround()) approachAirborne = true;
                else if (approachAirborne) rollout = true;
            }
            if ("approach".equals(drive) && !rollout && !driven.onGround()) {
                driven.setXRot(-3F);
                driven.setDeltaMovement(0D, -.13D, 1.45D);
            }
            boolean maneuver = "maneuver".equals(drive);
            boolean full = "full".equals(drive);
            boolean driverTurn = "driverTurn".equals(drive);
            boolean followTurn = "followTurn".equals(drive) || driverTurn;
            boolean accelerate = "fly".equals(drive) || maneuver || followTurn || full;
            float pitch = 0;
            if (accelerate && driven.getDeltaMovement().length() > 1.55) {
                pitch = (float) Math.clamp((-6 - driven.getXRot()) * .9, -15, 15);
            }
            int phase = driveTicks++;
            float yaw = maneuver ? (float) (1.5 * Math.sin(driven.tickCount * .055))
                    : followTurn ? (float) (1.5 * Math.sin(phase * .055)) : 0F;
            if (full || driverTurn) {
                // A villager pilot does not trigger the player pilot's two-tick roll updates.
                if (driven.tickCount % 2 == 0)
                    ttv.migami.jeg.network.NetworkHandler.broadcastVehicleState(driven);
            }
            if (full) {
                yaw = phase / 40 % 2 == 0 ? 20F : -20F;
                pitch = phase / 30 % 2 == 0 ? -30F : 30F;
            }
            driven.setAiVehicleInput(new VehicleInput(accelerate, false, full && yaw < 0, full && yaw > 0, rollout, false, false,
                    false, false, false, false, false, -1, false, false,
                    yaw, pitch));
        });
        HudElementRegistry.addLast(Reference.id("ac130_review_trace"), (gui, delta) -> {
            var mc = Minecraft.getInstance();
            String output = label;
            if (output == null || mc.level == null || !(mc.level.getEntity(traceId) instanceof VehicleEntity v)) return;
            long now = System.nanoTime();
            if (samples.isEmpty()) {
                start = now;
                samples.append("seconds,tick,partial,x,y,z,prop0,prop1,prop2,prop3,aileron,elevator,rudder,gear,wheel,spool,ground,pitch,mainY,noseY,flap,roll,yaw,renderX,renderY,renderZ\n");
                if (output.startsWith("traceDriver")) {
                    samples.setLength(samples.length() - 1);
                    samples.append(",receivedError\n");
                }
            }
            float t = delta.getGameTimeDeltaPartialTick(false);
            var p = v.getPosition(t);
            var a = Ac130Renderer.surfaceAngles(v, t);
            var world = v.localToWorld(t);
            var rendered = world.transformPosition(new org.joml.Vector3d());
            samples.append(String.format(Locale.ROOT, "%.6f,%d,%.6f,%.6f,%.6f,%.6f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%b,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%.6f,%.6f,%.6f%n",
                    (now-start)*1e-9, v.tickCount, t, p.x,p.y,p.z, Ac130Renderer.propAngle(v,0,t),
                    Ac130Renderer.propAngle(v,1,t), Ac130Renderer.propAngle(v,2,t), Ac130Renderer.propAngle(v,3,t),
                    a.aileron(),a.elevator(),a.rudder(),v.jetGear(t),Ac130Renderer.wheelAngle(v, t),v.jetSpool(),v.onGround(),v.getXRot(),
                    world.transformPosition(new org.joml.Vector3d(2.17, 0, -.70)).y,
                    world.transformPosition(new org.joml.Vector3d(0, Ac130Renderer.noseStrutOffset(v, t)
                            + Ac130Renderer.tireCompression(v, t) / 16F, 9.29)).y,
                    36F * Ac130Renderer.flapTravel(v), v.roll(t), v.getYRot(), rendered.x, rendered.y, rendered.z));
            if (output.startsWith("traceDriver")) {
                try {
                    if (!(v.getControllingPassenger() instanceof net.minecraft.client.player.RemotePlayer)) {
                        throw new IllegalStateException("Trace lost remote driver");
                    }
                    var target = (net.minecraft.world.phys.Vec3) ReceivedPosition.FIELD.get(v);
                    samples.setLength(samples.length() - System.lineSeparator().length());
                    samples.append(',').append(target == null ? Double.NaN : p.distanceTo(target)).append('\n');
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
            if (now-start >= ("traceLanding".equals(output) ? 28_000_000_000L : 10_000_000_000L)) {
                try {
                    Path path = Path.of("ac130-" + output + ".csv");
                    Path pending = Path.of(path + ".tmp");
                    Files.writeString(pending, samples);
                    Files.move(pending, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException ex) {
                    throw new IllegalStateException(ex);
                }
                samples.setLength(0);
                label = null;
            }
        });
    }

    private static final class ReceivedPosition {
        static final java.lang.reflect.Field FIELD;
        static {
            try {
                FIELD = VehicleEntity.class.getDeclaredField("observerPosition");
                FIELD.setAccessible(true);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }
}
