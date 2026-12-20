package ttv.migami.jeg.client.render.outpost;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.model.monster.illager.IllagerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.PillagerRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.IllagerRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import ttv.migami.jeg.outpost.OutpostUniform;

public final class OutpostUniformLayer extends RenderLayer<IllagerRenderState, IllagerModel<IllagerRenderState>> {
    public static final RenderStateDataKey<OutpostUniform> UNIFORM = RenderStateDataKey.create();

    private OutpostUniformLayer(PillagerRenderer parent) {
        super(parent);
    }

    public static void register() {
        LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (renderer instanceof PillagerRenderer parent) helper.register(new OutpostUniformLayer(parent));
        });
    }

    @Override
    public void submit(PoseStack pose, SubmitNodeCollector collector, int light, IllagerRenderState state,
                       float yaw, float pitch) {
        var uniform = ((FabricRenderState) state).getData(UNIFORM);
        if (uniform == null || state.isInvisible) return;
        int overlay = LivingEntityRenderer.getOverlayCoords(state, 0);
        // Keep coplanar cutouts in order even when the renderer batches by texture.
        collector.order(1).submitModel(getParentModel(), state, pose, RenderTypes.entityCutout(uniform.clothing()),
                light, overlay, state.outlineColor, null);
        collector.order(2).submitModel(getParentModel(), state, pose, RenderTypes.entityCutout(uniform.insignia()),
                light, overlay, state.outlineColor, null);
    }
}
