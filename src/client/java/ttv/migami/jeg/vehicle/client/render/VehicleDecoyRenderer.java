package ttv.migami.jeg.vehicle.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.projectile.VehicleDecoyEntity;

/**
 * A burning countermeasure flare: a white-hot magnesium tip with a short directional burning taper behind it,
 * flickering as it burns and dying away at burnout. Smoke and sparks are emitted by the entity itself.
 */
public final class VehicleDecoyRenderer extends EntityRenderer<VehicleDecoyEntity, VehicleDecoyRenderer.State> {
    private static final Identifier FLAME = Identifier.fromNamespaceAndPath("jeg", "textures/effect/flare_flame.png");
    private static final int FULL_BRIGHT = 0x00F000F0;

    public VehicleDecoyRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.smokeDecoy || state.burn <= 0.01F) {
            return;
        }
        float age = state.ageInTicks;
        float flicker = 0.86F + 0.08F * Mth.sin(age * 3.1F + state.seed) + 0.06F * Mth.sin(age * 8.7F + state.seed * 1.9F);
        float ignition = age < 4.0F ? 1.0F + (4.0F - age) * 0.22F : 1.0F;
        float glow = Mth.clamp(state.burn * flicker, 0.0F, 1.0F);
        float size = (0.78F + 0.22F * flicker) * ignition * (0.5F + 0.5F * state.burn);

        Vector3f right = camera.orientation.transform(new Vector3f(1.0F, 0.0F, 0.0F));
        Vector3f up = camera.orientation.transform(new Vector3f(0.0F, 1.0F, 0.0F));
        Vector3f toward = camera.orientation.transform(new Vector3f(0.0F, 0.0F, 1.0F));

        // Project trailing direction (-motion) onto the camera plane so a single directional flame sprite aligns with flight.
        Vec3 back = state.motion.lengthSqr() > 1.0E-5D ? state.motion.normalize().scale(-1.0D) : new Vec3(0.0D, 1.0D, 0.0D);
        float px = (float) (back.x * right.x + back.y * right.y + back.z * right.z);
        float py = (float) (back.x * up.x + back.y * up.y + back.z * up.z);
        float projLen = Mth.sqrt(px * px + py * py);
        float ax;
        float ay;
        if (projLen > 0.12F) {
            ax = px / projLen;
            ay = py / projLen;
        } else {
            ax = 0.0F;
            ay = 1.0F;
        }
        Vector3f along = new Vector3f(
                right.x * ax + up.x * ay,
                right.y * ax + up.y * ay,
                right.z * ax + up.z * ay);
        Vector3f perp = new Vector3f(
                -right.x * ay + up.x * ax,
                -right.y * ay + up.y * ax,
                -right.z * ay + up.z * ax);

        float lengthJitter = 0.90F + 0.16F * Mth.sin(age * 11.3F + state.seed * 2.7F);
        float widthJitter = 0.92F + 0.12F * Mth.cos(age * 9.7F + state.seed * 1.4F);
        float foreshorten = Mth.clamp(projLen, 0.45F, 1.0F);
        float flameLen = 2.05F * size * lengthJitter * foreshorten;
        float halfWidth = 0.56F * size * widthJitter;
        float tipLead = 0.24F * size;
        boolean flipV = ((int) (state.seed * 10.0F) & 1) == 1;
        boolean shaders = ttv.migami.jeg.client.compat.ShaderPacks.inUse();

        poseStack.pushPose();
        poseStack.translate(0.0D, state.boundingBoxHeight * 0.5D, 0.0D);

        // Single directional, asymmetric burning flame silhouette (white-hot tip grading to fiery orange tail).
        collector.submitCustomGeometry(poseStack, RenderTypes.entityTranslucent(FLAME), (pose, buffer) ->
                flameQuad(pose, buffer, toward, 0.04F, along, perp, tipLead, flameLen, halfWidth, flipV,
                        255, 255, 248, glow, 255, 162, 46, glow * 0.88F));

        if (!shaders) {
            collector.submitCustomGeometry(poseStack, RenderTypes.eyes(FLAME), (pose, buffer) ->
                    flameQuad(pose, buffer, toward, 0.06F, along, perp, tipLead * 1.15F, flameLen * 1.18F, halfWidth * 1.28F, flipV,
                            255, 242, 200, glow * 0.36F, 255, 145, 38, glow * 0.24F));
        }

        poseStack.popPose();
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(VehicleDecoyEntity entity, State state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        state.smokeDecoy = entity.isSmokeDecoy();
        state.burn = entity.flareBurn(partialTick);
        state.seed = (entity.getId() * 0.618F) % 6.283F;
        state.motion = entity.getDeltaMovement();
    }

    public static final class State extends EntityRenderState {
        boolean smokeDecoy;
        float burn;
        float seed;
        Vec3 motion = Vec3.ZERO;
    }

    private static void flameQuad(PoseStack.Pose pose, VertexConsumer buffer,
                                  Vector3f toward, float lift,
                                  Vector3f along, Vector3f perp,
                                  float tipLead, float tailLen, float halfWidth, boolean flipV,
                                  int headR, int headG, int headB, float headAlpha,
                                  int tailR, int tailG, int tailB, float tailAlpha) {
        int aHead = Math.round(255 * Mth.clamp(headAlpha, 0.0F, 1.0F));
        int aTail = Math.round(255 * Mth.clamp(tailAlpha, 0.0F, 1.0F));
        if (aHead <= 1 && aTail <= 1) {
            return;
        }
        float ox = toward.x * lift;
        float oy = toward.y * lift;
        float oz = toward.z * lift;
        float hx = ox - along.x * tipLead;
        float hy = oy - along.y * tipLead;
        float hz = oz - along.z * tipLead;
        float tx = ox + along.x * tailLen;
        float ty = oy + along.y * tailLen;
        float tz = oz + along.z * tailLen;
        float wx = perp.x * halfWidth;
        float wy = perp.y * halfWidth;
        float wz = perp.z * halfWidth;
        float v0 = flipV ? 1.0F : 0.0F;
        float v1 = flipV ? 0.0F : 1.0F;
        vertex(pose, buffer, hx - wx, hy - wy, hz - wz, 0.0F, v1, headR, headG, headB, aHead);
        vertex(pose, buffer, tx - wx, ty - wy, tz - wz, 1.0F, v1, tailR, tailG, tailB, aTail);
        vertex(pose, buffer, tx + wx, ty + wy, tz + wz, 1.0F, v0, tailR, tailG, tailB, aTail);
        vertex(pose, buffer, hx + wx, hy + wy, hz + wz, 0.0F, v0, headR, headG, headB, aHead);
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer buffer,
                               float x, float y, float z,
                               float u, float v, int r, int g, int b, int a) {
        buffer.addVertex(pose, x, y, z)
                .setColor(r, g, b, a)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(FULL_BRIGHT)
                .setNormal(pose, 0.0F, 1.0F, 0.0F);
    }
}
