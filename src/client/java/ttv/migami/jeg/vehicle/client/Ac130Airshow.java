package ttv.migami.jeg.vehicle.client;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class Ac130Airshow {
    private static final int STEPS = 48;
    private static long ready = System.nanoTime();
    private static Ac130Airshow display;
    private final VehicleEntity plane;
    private final long start;
    private int step;

    private Ac130Airshow(VehicleEntity plane, long now) {
        this.plane = plane;
        start = now;
    }

    public static void init() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegairshow")
                        .executes(ctx -> begin(ctx.getSource()))));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (display != null && !display.draw(mc)) display = null;
        });
    }

    private static int begin(FabricClientCommandSource source) {
        var player = source.getPlayer();
        if (!(player.getVehicle() instanceof VehicleEntity jet) || !"ac130".equals(jet.vehicleDataId().getPath())
                || jet.getControllingPassenger() != player) {
            source.sendError(Component.literal("Take the AC-130 pilot seat to start the airshow."));
            return 0;
        }
        long now = System.nanoTime();
        if (display != null || ready - now > 0) {
            source.sendError(Component.literal("Wait a moment before starting another airshow."));
            return 0;
        }
        display = new Ac130Airshow(jet, now);
        ready = now + 6_000_000_000L;
        source.sendFeedback(Component.literal("Airshow started. Switch to third person to see the trails."));
        return 1;
    }

    private boolean draw(Minecraft mc) {
        if (mc.player == null || plane.level() != mc.level || plane.isRemoved()
                || plane.getControllingPassenger() != mc.player) return false;
        if (mc.isPaused()) return true;
        int target = (int) ((System.nanoTime() - start) / 40_000_000L);
        if (target >= STEPS) return false;
        // Skip stale samples after a frame hitch instead of spawning a backlog.
        step = Math.max(step, target - 1);
        // Emit from the current pose. Let particle drag peel older samples away from the moving fan.
        Vec3 back = Vec3.directionFromRotation(0, plane.getYRot()).reverse();
        Vec3 across = new Vec3(back.z, 0, -back.x);
        Vec3 origin = plane.position().add(back.scale(9)).add(0, 3, 0);
        Vec3 motion = plane.position().subtract(plane.xo, plane.yo, plane.zo);
        if (motion.lengthSqr() > 36) motion = Vec3.ZERO; // Ignore position corrections.
        while (step <= target) {
            double t = ++step / (double) STEPS;
            for (int side = -1; side <= 1; side += 2) {
                for (int arc = 0; arc < 4; arc++) {
                    double width = 3 + (21 - arc * 3) * t + 2 * Math.sin(Math.PI * t);
                    double rise = (5 + arc * 6) * t - 10 * t * t;
                    Vec3 p = origin.add(across.scale(side * width)).add(back.scale(9 * t)).add(0, rise, 0);
                    puff(mc, ParticleTypes.CLOUD, p, (float) (1.35 - .65 * t), 40, motion, .014, .025);
                    puff(mc, ParticleTypes.FLAME, p, 3.4F, 5, motion, 0, 0);
                    if (step % 3 == 0) puff(mc, ParticleTypes.END_ROD, p, 1.6F, 10, motion, side * .06, -.06);
                }
            }
        }
        return step < STEPS;
    }

    private static void puff(Minecraft mc, SimpleParticleType type, Vec3 p, float size, int life,
                             Vec3 motion, double dx, double dy) {
        var particle = mc.particleEngine.createParticle(type, p.x, p.y, p.z, 0, 0, 0);
        if (particle == null) return;
        particle.setParticleSpeed(motion.x + dx, motion.y + dy, motion.z);
        particle.setLifetime(life);
        particle.scale(size);
    }
}
