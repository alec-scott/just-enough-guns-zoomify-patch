package ttv.migami.jeg.vehicle.client.render;

import net.minecraft.client.renderer.entity.EntityRendererProvider;

public final class WaveforceTowerRenderer extends AbstractVehicleGeoRenderer<ttv.migami.jeg.vehicle.entity.RetiredVehicleEntity> {
    public WaveforceTowerRenderer(EntityRendererProvider.Context context) {
        super(context, new VehicleGeoModel());
    }
}
