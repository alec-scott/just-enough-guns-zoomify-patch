package ttv.migami.jeg.gametest.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.gametest.CostCounters;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Dev game tests only: counts the work the per-tick ammo recompute and the missile lock search do, and times the two
 * per-tick collision queries, for VehicleServerCostClientGameTest. The mod never ships this.
 */
@Mixin(VehicleEntity.class)
abstract class VehicleEntityCostMixin {
    @Inject(method = "countRifleAmmo", at = @At("HEAD"))
    private void jeg$countRifleAmmo(CallbackInfoReturnable<Integer> cir) {
        CostCounters.rifleAmmoCounts++;
    }

    @Inject(method = "findLookTarget", at = @At("HEAD"))
    private void jeg$countLookTarget(CallbackInfoReturnable<?> cir) {
        CostCounters.lookTargetSearches++;
    }

    @Inject(method = "heldLockTarget", at = @At("HEAD"), require = 0)
    private void jeg$countHeldLock(CallbackInfoReturnable<?> cir) {
        CostCounters.heldLockChecks++;
    }

    @Inject(method = {"tickVehicleEntityCollisionResolution", "tickObbEntityCollisionSupport"}, at = @At("HEAD"))
    private void jeg$collisionStart(CallbackInfo ci) {
        if (CostCounters.timing) {
            CostCounters.collisionStart = System.nanoTime();
        }
    }

    @Inject(method = {"tickVehicleEntityCollisionResolution", "tickObbEntityCollisionSupport"}, at = @At("RETURN"))
    private void jeg$collisionEnd(CallbackInfo ci) {
        if (CostCounters.timing) {
            CostCounters.collisionNanos += System.nanoTime() - CostCounters.collisionStart;
        }
    }
}
