package ttv.migami.jeg.vehicle.client;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;

public record Ac130GunnerCamera(Vec3 position, float yaw, float pitch) {
    public static Ac130GunnerCamera view(Ac130Entity plane, Player player, float partialTick, boolean front) {
        Vec3 eye = plane.gunnerEye(partialTick);
        float yaw = player.getViewYRot(partialTick);
        float pitch = player.getViewXRot(partialTick);
        if (!front) {
            // Look out from beyond the longest barrel, below the inner propeller, even during a station change.
            Vec3 shoulder = new Vec3(4.9D, 1.2D, eye.z + 1.25D);
            return new Ac130GunnerCamera(clip(player, plane.worldPoint(eye, partialTick),
                    plane.worldPoint(shoulder, partialTick)), yaw, pitch);
        }

        // Sweep the inspection view from broadside toward the nose over the gunner's seat limits.
        double turn = (Mth.wrapDegrees(yaw - plane.renderYaw(partialTick)) + 160.0D) / 320.0D;
        double x = 8.4D - 2.4D * turn;
        double z = eye.z + 0.6D + 5.8D * turn;
        double clearance = Mth.clamp(Math.max(eye.z - 3.85D, 3.85D - z) - 0.8D, 0.0D, 1.0D);
        double y = 0.45D + (pitch + 90.0D) / 180.0D * (0.9D + 0.65D * clearance);
        Vec3 position = plane.worldPoint(new Vec3(x, y, z), partialTick);
        Vec3 focus = plane.worldPoint(eye.add(0.6D, -0.3D, 0.0D), partialTick);
        Vec3 look = focus.subtract(position);
        return new Ac130GunnerCamera(clip(player, focus, position),
                (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                (float) -Math.toDegrees(Math.atan2(look.y, look.horizontalDistance())));
    }

    private static Vec3 clip(Player player, Vec3 focus, Vec3 position) {
        var hit = player.level().clip(new ClipContext(focus, position, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK) return position;
        Vec3 offset = hit.getLocation().subtract(focus);
        return focus.add(offset.normalize().scale(Math.max(0.0D, offset.length() - 0.25D)));
    }
}
