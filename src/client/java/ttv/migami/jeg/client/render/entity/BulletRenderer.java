package ttv.migami.jeg.client.render.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.entity.BulletEntity;

public final class BulletRenderer extends EntityRenderer<BulletEntity, BulletRenderer.State> {
    public BulletRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.rocket) {
            MissileModel.submit(poseStack, collector, state.motion, 1.1F, 0.2F, state.lightCoords, state.flicker);
        }
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(BulletEntity entity, State state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        state.motion = entity.getDeltaMovement();
        state.flicker = (entity.tickCount * 0.137F) % 1.0F;
        Identifier gunId = Identifier.parse(entity.getGunId());
        state.rocket = gunId.getPath().contains("rocket") && gunId.getPath().startsWith("vehicle_");
    }

    public static final class State extends EntityRenderState {
        Vec3 motion = Vec3.ZERO;
        boolean rocket;
        float flicker;
    }
}
