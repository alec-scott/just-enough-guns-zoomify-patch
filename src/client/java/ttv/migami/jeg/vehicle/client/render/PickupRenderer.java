package ttv.migami.jeg.vehicle.client.render;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/** The 4x4 pickup and its technicals (design/pickup): one renderer for the four. */
public final class PickupRenderer<T extends VehicleEntity> extends AbstractVehicleGeoRenderer<T> {
    public PickupRenderer(EntityRendererProvider.Context context) {
        super(context, new VehicleGeoModel());
    }

    public static float doorOpenAmount(VehicleEntity vehicle, int side) {
        return AbstractVehicleGeoRenderer.pickupDoorOpenAmount(vehicle, side);
    }
}
