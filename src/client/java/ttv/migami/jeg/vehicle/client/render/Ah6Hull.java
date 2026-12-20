package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.renderer.base.BoneSnapshots;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

import java.util.WeakHashMap;

final class Ah6Hull {
    private static final WeakHashMap<VehicleEntity, Ah6Hull> OPEN = new WeakHashMap<>();
    private final Vector3f angles = new Vector3f();
    private float age;
    private float lift;

    static void pose(VehicleEntity vehicle, float age, BoneSnapshots snapshots) {
        float max = vehicle.maxVehicleHealth();
        float health = max > 0 ? vehicle.vehicleHealth() / max : 1;
        boolean left = (vehicle.getUUID().getLeastSignificantBits() & 1L) != 0;
        boolean open = health < 0.6F;
        if (!open || !left) {
            snapshots.ifPresent("hull_frame_left", bone -> bone.skipRender(true));
            snapshots.ifPresent("hull_lip_left", bone -> bone.skipRender(true));
        }
        if (!open || left) {
            snapshots.ifPresent("hull_frame_right", bone -> bone.skipRender(true));
            snapshots.ifPresent("hull_lip_right", bone -> bone.skipRender(true));
        }
        if (!open) {
            OPEN.remove(vehicle);
            return;
        }

        Ah6Hull hull = OPEN.get(vehicle);
        if (hull == null) {
            hull = new Ah6Hull();
            hull.age = age;
            OPEN.put(vehicle, hull);
        }
        float target = Math.min(1, (0.6F - health) / 0.35F);
        float next = Mth.approach(hull.lift, target, Mth.clamp(age - hull.age, 0, 5) / 5);
        hull.age = age;
        if (next != hull.lift) {
            hull.lift = next;
            // The outer top edge runs along the skin cube's local Z, mirrored in GeckoLib's X frame.
            float sign = left ? 1 : -1;
            new Quaternionf().rotationAxis(-sign * next * 74 * Mth.DEG_TO_RAD,
                    sign * 0.497123F, -0.084545F, 0.863551F).getEulerAnglesZYX(hull.angles);
        }
        Vector3f angles = hull.angles;
        snapshots.ifPresent(left ? "hull_left" : "hull_right",
                bone -> bone.setRotation(angles.x, angles.y, angles.z));
    }
}
