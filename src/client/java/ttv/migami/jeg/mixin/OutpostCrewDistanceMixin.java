package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.illager.Pillager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import ttv.migami.jeg.outpost.OutpostUniform;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/** Small crew members normally disappear much sooner than their guns. Keep the
 * usual frustum, invisibility, fog and depth tests, and only draw tracked mobs. */
@Mixin(Entity.class)
abstract class OutpostCrewDistanceMixin {
    @ModifyReturnValue(method = "shouldRenderAtSqrDistance(D)Z", at = @At("RETURN"))
    private boolean jeg$approachDistance(boolean visible, double distanceSquared) {
        if (visible || distanceSquared > 192.0 * 192.0 || !((Object) this instanceof Pillager guard)
                || OutpostUniform.get(guard) == null) return visible;
        var player = Minecraft.getInstance().player;
        if (player == null || !(player.getRootVehicle() instanceof VehicleEntity ride)
                || ride.onGround() || ride.isInWater() || !ride.isAlive() || ride.isWrecked()) return false;
        var type = ride.vehicleData().defaults().vehicleType();
        return type == VehicleType.AIRCRAFT || type == VehicleType.HELICOPTER;
    }
}
