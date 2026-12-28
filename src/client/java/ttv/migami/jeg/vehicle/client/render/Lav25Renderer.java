package ttv.migami.jeg.vehicle.client.render;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import ttv.migami.jeg.vehicle.entity.ConfiguredVehicleEntity;

public final class Lav25Renderer extends AbstractVehicleGeoRenderer<ConfiguredVehicleEntity> {
    public Lav25Renderer(EntityRendererProvider.Context context) {
        super(context, new VehicleGeoModel());
    }
}
