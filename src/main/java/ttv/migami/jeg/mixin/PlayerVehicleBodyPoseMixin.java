package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import ttv.migami.jeg.vehicle.collision.VehicleBodyCollision;

/**
 * A player's pose and sneak-edge checks see vehicles' fitted parts as movement does (VehicleBodyCollision): someone
 * crouched under a wing or a hull's overhang stays crouched until they walk clear, and sneaking holds them on a roof's
 * edge. Players don't collide with a fitted vehicle's entity box, so vanilla's own check alone would let them stand up
 * into the metal.
 */
@Mixin(Player.class)
public abstract class PlayerVehicleBodyPoseMixin {
    @WrapOperation(method = {"canPlayerFitWithinBlocksAndEntitiesWhen", "canFallAtLeast"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z"))
    private boolean jeg$clearOfVehicleParts(Level level, Entity entity, AABB box, Operation<Boolean> original) {
        return original.call(level, entity, box) && VehicleBodyCollision.noCollision(entity, box);
    }
}
