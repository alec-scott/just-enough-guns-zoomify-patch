package ttv.migami.jeg.mixin;

import net.minecraft.client.renderer.debug.EntityHitboxDebugRenderer;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

import java.util.ArrayList;
import java.util.List;

@Mixin(EntityHitboxDebugRenderer.class)
public abstract class VehicleHitboxDebugMixin {
    @Unique
    private static final int JEG_HIT_ONLY_COLOR = 0xFF50E6FF;

    @Unique
    private static final int JEG_ON_FOOT_COLOR = 0xFFFFB347;

    @Inject(method = "showHitboxes", at = @At("HEAD"), cancellable = true)
    private void jeg$showFittedHitboxes(Entity entity, float partialTick, boolean serverBox, CallbackInfo ci) {
        if (serverBox || !(entity instanceof VehicleEntity vehicle) || !vehicle.hasFittedBoxes()) {
            return;
        }
        List<Vec3[]> fitted = new ArrayList<>();
        List<Vec3[]> onFoot = new ArrayList<>();
        vehicle.drawFittedHitboxes(partialTick, fitted::add);
        vehicle.forEachOnFootCollisionBox(partialTick, onFoot::add);
        for (Vec3[] box : fitted) {
            if (onFoot.stream().noneMatch(solid -> jeg$sameBox(box, solid))) {
                jeg$drawBox(box, JEG_HIT_ONLY_COLOR);
            }
        }
        onFoot.forEach(box -> jeg$drawBox(box, JEG_ON_FOOT_COLOR));
        ci.cancel();
    }

    @Unique
    private static boolean jeg$sameBox(Vec3[] first, Vec3[] second) {
        for (int corner = 0; corner < first.length; corner++) {
            if (first[corner].distanceToSqr(second[corner]) > 1.0E-12D) {
                return false;
            }
        }
        return true;
    }

    @Unique
    private static void jeg$drawBox(Vec3[] corners, int color) {
        for (int corner = 0; corner < corners.length; corner++) {
            // Adjacent corners differ by one axis bit. Draw each edge once.
            for (int axisBit = 1; axisBit <= 4; axisBit <<= 1) {
                if ((corner & axisBit) == 0) {
                    Gizmos.line(corners[corner], corners[corner | axisBit], color).setAlwaysOnTop();
                }
            }
        }
    }
}
