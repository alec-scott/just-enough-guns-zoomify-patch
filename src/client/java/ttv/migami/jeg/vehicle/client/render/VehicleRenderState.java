package ttv.migami.jeg.vehicle.client.render;

import java.util.Map;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.renderer.base.GeoRenderState;
import ttv.migami.jeg.client.render.GeckoLibRenderData;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class VehicleRenderState extends EntityRenderState implements GeoRenderState {
    VehicleEntity vehicle;
    boolean hideWhileZooming;
    float rootY;
    float yaw;
    float pitch;
    float roll;
    /** A jet's orientation this frame (slerped between ticks); null for everything else. */
    org.joml.Quaternionf jetPose;

    @Override
    public Map<DataTicket<?>, Object> getDataMap() {
        return GeckoLibRenderData.of(this);
    }
}
