package ttv.migami.jeg.vehicle.client.render.block;

import java.util.Map;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.renderer.base.GeoRenderState;
import ttv.migami.jeg.client.render.GeckoLibRenderData;

public final class VehicleBlockRenderState extends BlockEntityRenderState implements GeoRenderState {
    public boolean night;

    @Override
    public Map<DataTicket<?>, Object> getDataMap() {
        return GeckoLibRenderData.of(this);
    }
}
