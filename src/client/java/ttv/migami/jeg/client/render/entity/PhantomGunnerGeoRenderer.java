package ttv.migami.jeg.client.render.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.PhantomRenderState;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.renderer.GeoEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.base.RenderPassInfo;
import ttv.migami.jeg.client.render.GeckoLibRenderData;
import ttv.migami.jeg.entity.monster.phantom.PhantomGunner;

public final class PhantomGunnerGeoRenderer extends GeoEntityRenderer<PhantomGunner, PhantomGunnerGeoRenderer.RenderState> {
    public static final class RenderState extends PhantomRenderState implements GeoRenderState {
        @Override
        public Map<DataTicket<?>, Object> getDataMap() {
            return GeckoLibRenderData.of(this);
        }
    }

    public PhantomGunnerGeoRenderer(EntityRendererProvider.Context context) {
        super(context, new PhantomGunnerGeoModel());
        this.shadowRadius = 0.35F;
    }

    @Override
    public RenderState createRenderState(PhantomGunner entity, Void context) {
        return new RenderState();
    }

    @Override
    public void extractRenderState(PhantomGunner entity, RenderState renderState, float partialTick) {
        super.extractRenderState(entity, renderState, partialTick);

        renderState.flapTime = entity.getUniqueFlapTickOffset() + renderState.ageInTicks;
        renderState.size = entity.getPhantomSize();
    }

    @Override
    public void scaleModelForRender(RenderPassInfo<RenderState> passInfo, float width, float height) {
        PhantomGunner animatable = passInfo.getOrDefaultGeckolibData(PhantomGunnerGeoModel.ANIMATABLE, null);
        if (animatable != null) {
            float baseScale = 1.0F + 0.2F * passInfo.renderState().size;
            float scale = baseScale * animatable.getGeoScale();
            PoseStack poseStack = passInfo.poseStack();
            poseStack.scale(scale, scale, scale);
            return;
        }

        super.scaleModelForRender(passInfo, width, height);
    }
}

