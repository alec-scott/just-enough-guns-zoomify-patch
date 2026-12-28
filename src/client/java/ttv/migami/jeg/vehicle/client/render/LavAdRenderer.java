package ttv.migami.jeg.vehicle.client.render;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import ttv.migami.jeg.vehicle.entity.ConfiguredVehicleEntity;

/** The LAV-AD (design/lavad): the LAV-25's hull under the Blazer turret; posed in AbstractVehicleGeoRenderer ("lavad"). */
public final class LavAdRenderer extends AbstractVehicleGeoRenderer<ConfiguredVehicleEntity> {
    public LavAdRenderer(EntityRendererProvider.Context context) {
        super(context, new VehicleGeoModel());
    }
}
