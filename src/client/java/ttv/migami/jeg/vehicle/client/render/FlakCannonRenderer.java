package ttv.migami.jeg.vehicle.client.render;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;

/** The flak cannon: the HPJ-11's model ({@code DefaultVehicleResource}), posed in {@link AbstractVehicleGeoRenderer}. */
public final class FlakCannonRenderer extends AbstractVehicleGeoRenderer<FlakCannonEntity> {
    public FlakCannonRenderer(EntityRendererProvider.Context context) {
        super(context, new VehicleGeoModel());
    }
}
