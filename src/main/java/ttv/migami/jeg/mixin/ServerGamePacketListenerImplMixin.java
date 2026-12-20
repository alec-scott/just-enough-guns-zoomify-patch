package ttv.migami.jeg.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
    @WrapOperation(method = "handleInteract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;isWithinEntityInteractionRange(Lnet/minecraft/world/phys/AABB;D)Z"))
    private boolean jeg$allowCockpitUse(ServerPlayer player, AABB box, double margin,
                                         Operation<Boolean> original, @Local Entity target) {
        return original.call(player, box, margin)
                || target instanceof Ac130Entity plane && plane.canBoardByUse(player);
    }

    @Unique private static final double JEG_RESIDUAL_LIMIT_SQR = 0.10 * 0.10;
    @Shadow public ServerPlayer player;
    @Shadow private double vehicleLastGoodX;
    @Shadow private double vehicleLastGoodY;
    @Shadow private double vehicleLastGoodZ;

    @Unique private ChinookEntity jeg$previousChinook;
    @Unique private int jeg$lastAlignmentTick = -1;

    @Inject(method = "tick", at = @At("HEAD"))
    private void jeg$clearAlignmentBudget(CallbackInfo ci) {
        if (this.jeg$previousChinook != null && (this.player.getRootVehicle() != this.jeg$previousChinook
                || this.jeg$previousChinook.getControllingPassenger() != this.player || this.jeg$previousChinook.onGround())) {
            this.jeg$previousChinook = null;
            this.jeg$lastAlignmentTick = -1;
        }
    }

    @Inject(method = "handleMoveVehicle", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;getX()D", ordinal = 0), cancellable = true)
    private void jeg$boundChinookPose(ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        if (!(this.player.getRootVehicle() instanceof ChinookEntity chinook) || chinook.onGround()) {
            return;
        }
        if (this.jeg$previousChinook != chinook) {
            // Leave the first pose on the normal path when this connection takes the controls.
            this.jeg$previousChinook = chinook;
            this.jeg$lastAlignmentTick = chinook.tickCount;
            return;
        }

        // JEG already advances flight once per tick. Allow a small vanilla alignment,
        // while bounding both the final pose and the sweep from vanilla's last good pose.
        Vec3 fromCurrent = packet.position().subtract(chinook.position());
        Vec3 fromLastGood = packet.position().subtract(this.vehicleLastGoodX, this.vehicleLastGoodY, this.vehicleLastGoodZ);
        boolean usedAlignment = this.jeg$lastAlignmentTick == chinook.tickCount;
        boolean withinBounds = fromCurrent.lengthSqr() <= JEG_RESIDUAL_LIMIT_SQR
                && fromLastGood.lengthSqr() <= JEG_RESIDUAL_LIMIT_SQR;
        if (usedAlignment || !withinBounds) {
            ci.cancel();
            return;
        }
        this.jeg$lastAlignmentTick = chinook.tickCount;
    }
}
