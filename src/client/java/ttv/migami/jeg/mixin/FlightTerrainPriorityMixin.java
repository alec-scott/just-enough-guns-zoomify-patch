package ttv.migami.jeg.mixin;

import java.util.function.IntSupplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.vehicle.FlightTerrainPriority;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

@Pseudo
@Mixin(targets = "dev.vox.lss.networking.client.SpiralScanner", remap = false)
abstract class FlightTerrainPriorityMixin {
    @Unique private FlightTerrainPriority jeg$flightPriority;

    // Both scanners return their virtual scan result here. The other return skips scanning.
    @Inject(method = "maybeScan(IIIIIJJIILjava/util/function/IntSupplier;Ldev/vox/lss/networking/client/ColumnStateMap;[J[J)I",
            at = @At("TAIL"), remap = false, require = 0)
    private void jeg$prioritizeFlight(int x, int z, int exclusion, int queued, int limit, long bytes, long byteLimit,
                                     int pending, int pendingLimit, IntSupplier missing, @Coerce Object states,
                                     long[] columns, long[] times, CallbackInfoReturnable<Integer> result) {
        int count = result.getReturnValueI();
        if (count < 2) return;
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || client.level == null) return;
        var player = client.player;
        if (player == null || !player.isAlive() || player.isSpectator()
                || !(player.getRootVehicle() instanceof VehicleEntity ride)
                || !ride.isAlive() || ride.isWrecked() || ride.vehicleHealth() <= 0
                || ride.onGround() || ride.isInWater()) return;
        var type = ride.vehicleData().defaults().vehicleType();
        if (type != VehicleType.AIRCRAFT && type != VehicleType.HELICOPTER) return;

        if (jeg$flightPriority == null) {
            var lss = FabricLoader.getInstance().getModContainer("lss").orElse(null);
            if (lss == null || !"0.19.0".equals(lss.getMetadata().getVersion().getFriendlyString())) return;
            jeg$flightPriority = new FlightTerrainPriority();
        }
        // Observed hull motion also works for passengers on interpolated aircraft.
        jeg$flightPriority.reorder(x, z, ride.getX() - ride.xo, ride.getZ() - ride.zo, columns, times, count);
    }
}
