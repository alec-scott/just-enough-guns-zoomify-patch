package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import ttv.migami.jeg.vehicle.collision.VehicleBodyCollision;

/**
 * Movement near a vehicle collides with its fitted, posed parts (VehicleBodyCollision) instead of its whole box. Wraps
 * the whole of collide so it holds with Lithium's own collide in the pack; away from vehicles the original runs.
 */
@Mixin(Entity.class)
public abstract class EntityVehicleBodyCollisionMixin {
    @WrapMethod(method = "collide")
    private Vec3 jeg$collideWithVehicleParts(Vec3 movement, Operation<Vec3> original) {
        Vec3 fitted = VehicleBodyCollision.collide((Entity) (Object) this, movement);
        return fitted != null ? fitted : original.call(movement);
    }
}
