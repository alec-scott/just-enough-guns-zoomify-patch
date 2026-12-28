package ttv.migami.jeg.client.render.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.Map;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.PhantomRenderState;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.renderer.GeoEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.base.RenderPassInfo;
import ttv.migami.jeg.client.render.GeckoLibRenderData;
import ttv.migami.jeg.entity.monster.phantom.AbstractTerrorPhantom;
import ttv.migami.jeg.entity.monster.phantom.TerrorPhantom;

public final class TerrorPhantomGeoRenderer extends GeoEntityRenderer<AbstractTerrorPhantom, TerrorPhantomGeoRenderer.RenderState> {
    public static final class RenderState extends PhantomRenderState implements GeoRenderState {
        private float rollDegrees;

        @Override
        public Map<DataTicket<?>, Object> getDataMap() {
            return GeckoLibRenderData.of(this);
        }
    }

    public TerrorPhantomGeoRenderer(EntityRendererProvider.Context context) {
        super(context, new TerrorPhantomGeoModel());
        this.shadowRadius = 0.75F;
    }

    @Override
    public RenderState createRenderState(AbstractTerrorPhantom entity, Void context) {
        return new RenderState();
    }

    @Override
    public void extractRenderState(AbstractTerrorPhantom entity, RenderState renderState, float partialTick) {
        super.extractRenderState(entity, renderState, partialTick);

        // Mirror vanilla PhantomRenderer state to keep expected values available.
        renderState.flapTime = entity.getUniqueFlapTickOffset() + renderState.ageInTicks;
        renderState.size = entity.getPhantomSize();
        renderState.rollDegrees = entity instanceof TerrorPhantom phantom ? phantom.rollDegrees(partialTick) : 0.0F;
    }

    @Override
    protected void applyRotations(RenderPassInfo<RenderState> passInfo, PoseStack poseStack, float ageInTicks) {
        super.applyRotations(passInfo, poseStack, ageInTicks);
        float roll = passInfo.renderState().rollDegrees;
        if (roll != 0.0F) {
            // Roll about the model root, six pixels above the origin.
            poseStack.translate(0, 6.0F / 16, 0);
            poseStack.mulPose(Axis.ZP.rotationDegrees(roll));
            poseStack.translate(0, -6.0F / 16, 0);
        }
    }

    @Override
    public void scaleModelForRender(RenderPassInfo<RenderState> passInfo, float width, float height) {
        AbstractTerrorPhantom animatable = passInfo.getOrDefaultGeckolibData(TerrorPhantomGeoModel.ANIMATABLE, null);
        if (animatable != null) {
            float baseScale = 1.0F + 0.15F * passInfo.renderState().size;
            float scale = baseScale * animatable.getGeoScale();
            PoseStack poseStack = passInfo.poseStack();
            poseStack.scale(scale, scale, scale);
            return;
        }

        super.scaleModelForRender(passInfo, width, height);
    }
}
