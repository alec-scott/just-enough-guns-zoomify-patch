package ttv.migami.jeg.vehicle.client.render;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.imported.ImportedVehicles;

/**
 * The vehicles brought across in bulk (design/vehicle-import): one renderer for them all, each its own model. Rotors,
 * propellers and turrets are posed by {@link ImportedVehicleRig} from AbstractVehicleGeoRenderer.
 */
public final class ImportedVehicleRenderer<T extends VehicleEntity> extends AbstractVehicleGeoRenderer<T> {
    public ImportedVehicleRenderer(EntityRendererProvider.Context context, String id) {
        super(context, new NamedVehicleGeoModel(id));
        ImportedVehicles.Spec spec = ImportedVehicles.get(id);
        this.shadowRadius = spec == null ? 1.5F : Math.max(0.5F, spec.width() * 0.6F);
    }
}
