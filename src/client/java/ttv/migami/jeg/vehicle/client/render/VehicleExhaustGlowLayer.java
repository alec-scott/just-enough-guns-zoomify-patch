package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.cache.model.GeoBone;
import com.geckolib.renderer.base.GeoRenderer;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.renderer.layer.GeoRenderLayer;
import com.geckolib.util.RenderUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import ttv.migami.jeg.client.compat.ShaderPacks;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleSoundHelper;

/**
 * The heat inside a jet's exhausts. Soft discs of light fill each nozzle. They are added to what is behind them, so the
 * dark interior and the turbine cone glow rather than being painted over: a hot core just behind the cone, an orange
 * glow out to the nozzle's rim. From a dull red ember at idle to a yellow-orange glare flat out. Drawn in the engine's
 * own frame, they sit in the nozzles whatever the jet does; side on they narrow to nothing, and from the front the
 * engine hides them.
 */
final class VehicleExhaustGlowLayer<T extends VehicleEntity> extends GeoRenderLayer<T, Void, VehicleRenderState> {
    private static final Identifier GLOW = Identifier.fromNamespaceAndPath("jeg", "textures/effect/exhaust_glow.png");
    /**
     * Under a shader pack: the premultiplied soft glow every vehicle light uses there (VehicleLightsLayer). Drawn as
     * additive "eyes" quads the pack at times dropped the glow altogether, as terrain loaded in, and drew the quads'
     * edges instead: a black nozzle with the outline of a tilted square round it (the user's review, 2026-11-19, "make
     * the orange on the engine more permanent").
     */
    private static final Identifier GLOW_SOFT = Identifier.fromNamespaceAndPath("jeg", "textures/effect/light_glow_soft.png");
    private static final Identifier BEFORE_SMOKE = Identifier.fromNamespaceAndPath("jeg", "exhaust_before_smoke");
    private static final List<GlowDraw> PENDING_GLOW = new ArrayList<>();

    static {
        // Once solid geometry has filled depth, draw the glow before smoke puffs write translucent depth.
        LevelRenderEvents.AFTER_SOLID_FEATURES.addPhaseOrdering(BEFORE_SMOKE, Event.DEFAULT_PHASE);
        LevelRenderEvents.AFTER_SOLID_FEATURES.register(BEFORE_SMOKE, context -> {
            if (PENDING_GLOW.isEmpty()) {
                return;
            }
            try {
                var buffers = context.bufferSource();
                var type = RenderTypes.entityTranslucentEmissive(GLOW_SOFT);
                var buffer = buffers.getBuffer(type);
                for (var draw : PENDING_GLOW) {
                    draw.geometry().render(draw.pose(), buffer);
                }
                buffers.endBatch(type);
            } finally {
                PENDING_GLOW.clear();
            }
        });
        LevelRenderEvents.END_MAIN.register(context -> PENDING_GLOW.clear());
    }

    private record GlowDraw(PoseStack.Pose pose, SubmitNodeCollector.CustomGeometryRenderer geometry) {}
    /** The A-10's nozzles: the bone at each one's mouth (its pivot is on the engine's axis). */
    private static final String[] NOZZLES = {"houwaiyuan", "houwaiyuan2"};
    /**
     * Model units (1/16 block) along the engine, back from the model's origin: the cone's tip and the nozzle's mouth.
     * These are the yftm.20 values, restored on 2026-11-17: yftm.21 modelled a solid nozzle plug (design/a10/nozzle.py,
     * since removed from the model) and tucked the glow into it, smaller, where it barely showed; the user found the
     * glow gone and the rear worse than before.
     */
    private static final float NOZZLE_PIVOT_Z = 67.5F;
    private static final float CORE_Z = 78.0F;
    private static final float MOUTH_Z = 79.4F;
    private static final float CORE_RADIUS = 0.40F;
    private static final float AIRBORNE_MIN_HEAT = 0.6F;
    private static final float MOUTH_RADIUS = 0.68F;
    /** The CH-47's two T55 exhaust outlets in the airframe bone's space (design/chinook/mesh.py, grown). */
    private static final float[] CH47_NOZZLE_X = {32.6F / 16.0F, -32.6F / 16.0F};
    private static final float CH47_NOZZLE_Y = 72.0F / 16.0F;
    private static final float CH47_CORE_Z = 112.4F / 16.0F;
    private static final float CH47_MOUTH_Z = 114.15F / 16.0F;
    private static final float CH47_CORE_RADIUS = 0.26F;
    private static final float CH47_MOUTH_RADIUS = 0.44F;
    /**
     * The exhaust shimmers: the glow's brightness wavers by up to this share, more the hotter it runs, a little out of
     * step between the two engines.
     */
    private static final float SHIMMER = 0.18F;
    /**
     * The cosine between the view into the nozzle and the engine's axis at which the glow is gone, and at which it is
     * full: from about 80 degrees off the axis (side on) it fades in, full by 55 degrees.
     */
    private static final float FACING_HIDDEN = 0.17F;
    private static final float FACING_SHOWN = 0.57F;

    VehicleExhaustGlowLayer(GeoRenderer<T, Void, VehicleRenderState> renderer) {
        super(renderer);
    }

    @Override
    public void submitRenderTask(RenderPassInfo<VehicleRenderState> passInfo, SubmitNodeCollector collector) {
        VehicleEntity vehicle = passInfo.renderState().vehicle;
        if (vehicle == null || vehicle.isWrecked() || ShaderPacks.renderingShadowPass()) {
            return;
        }
        boolean chinook = vehicle instanceof ChinookEntity;
        if (!vehicle.isJet() && !chinook) {
            return;
        }
        float power = chinook
                ? Mth.clamp(vehicle.propellerSpeed() / VehicleSoundHelper.HELICOPTER_OPERATING_ROTOR_SPEED, 0.0F, 1.0F)
                : Mth.clamp(vehicle.jetSpool(), 0.0F, 1.0F);
        if (power <= 0.01F) {
            return;
        }
        float topSpeed = chinook ? 1.5F : (float) vehicle.jetTopSpeed();
        float airspeed = (float) Mth.clamp(vehicle.getDeltaMovement().length() / topSpeed, 0.0D, 1.0D);
        float heat = Mth.clamp(0.75F * power + 0.25F * airspeed, 0.0F, 1.0F);
        // In the air the engines run hot whatever the throttle: throttled back the glow eases off but stays a clear
        // orange (only on the ground at idle is it a dull ember).
        if (!vehicle.onGround()) {
            heat = Math.max(heat, AIRBORNE_MIN_HEAT);
        }
        // Lights up as the engines start, rather than snapping on.
        float lit = vehicle.onGround() ? Mth.clamp(power / 0.15F, 0.0F, 1.0F) : 1.0F;
        float partialTick = Mth.clamp(passInfo.renderState().ageInTicks - vehicle.tickCount, 0.0F, 1.0F);
        float time = vehicle.tickCount + partialTick;
        PoseStack modelPose = new PoseStack();
        modelPose.last().set(passInfo.getModelRenderMatrixPose());
        float engineHeat = heat;
        boolean shaders = ShaderPacks.inUse();
        SubmitNodeCollector.CustomGeometryRenderer geometry = chinook
                ? (pose, buffer) -> renderChinookGlow(passInfo, pose, buffer, engineHeat, lit, time, shaders)
                : (pose, buffer) -> renderJetGlow(passInfo, pose, buffer, engineHeat, lit, time, shaders);
        if (shaders) {
            PENDING_GLOW.add(new GlowDraw(modelPose.last(), geometry));
        } else {
            collector.order(2).submitCustomGeometry(modelPose, RenderTypes.eyes(GLOW), geometry);
        }
    }

    private static void renderJetGlow(RenderPassInfo<VehicleRenderState> passInfo, PoseStack.Pose pose, VertexConsumer buffer,
                                      float engineHeat, float lit, float time, boolean shaders) {
        for (int side = 0; side < NOZZLES.length; side++) {
            String name = NOZZLES[side];
            float shimmer = shimmer(engineHeat, time, side);
            GeoBone nozzle = passInfo.model().getBone(name).orElse(null);
            if (nozzle == null || nozzle.parent() == null) {
                continue;
            }
            PoseStack glowPose = new PoseStack();
            glowPose.last().set(pose);
            passInfo.renderPosed(() -> {
                // Into the engine's frame (the nozzle's parent): the fans spin inside it, the glow does not.
                prepBoneChain(glowPose, nozzle.parent());
                float x = nozzle.pivotX() / 16.0F;
                float y = nozzle.pivotY() / 16.0F;
                // Back from the nozzle's pivot, whichever way the baked model runs.
                float pivotZ = nozzle.pivotZ();
                float back = Math.signum(pivotZ) / 16.0F;
                drawOutlet(buffer, glowPose.last().pose(), x, y,
                        pivotZ / 16.0F + (CORE_Z - NOZZLE_PIVOT_Z) * back,
                        pivotZ / 16.0F + (MOUTH_Z - NOZZLE_PIVOT_Z) * back,
                        Math.signum(pivotZ), CORE_RADIUS, MOUTH_RADIUS, engineHeat, lit * shimmer, shaders);
            });
        }
    }

    private static void renderChinookGlow(RenderPassInfo<VehicleRenderState> passInfo, PoseStack.Pose pose, VertexConsumer buffer,
                                          float engineHeat, float lit, float time, boolean shaders) {
        GeoBone airframe = passInfo.model().getBone("airframe").orElse(null);
        if (airframe == null) {
            return;
        }
        PoseStack glowPose = new PoseStack();
        glowPose.last().set(pose);
        passInfo.renderPosed(() -> {
            prepBoneChain(glowPose, airframe);
            Matrix4f matrix = glowPose.last().pose();
            for (int side = 0; side < CH47_NOZZLE_X.length; side++) {
                float shimmer = shimmer(engineHeat, time, side);
                drawOutlet(buffer, matrix, CH47_NOZZLE_X[side], CH47_NOZZLE_Y, CH47_CORE_Z, CH47_MOUTH_Z,
                        1.0F, CH47_CORE_RADIUS, CH47_MOUTH_RADIUS, engineHeat, lit * shimmer, shaders);
            }
        });
    }

    private static float shimmer(float engineHeat, float time, int side) {
        return 1.0F + SHIMMER * (0.35F + 0.65F * engineHeat)
                * (0.6F * Mth.sin(time * 0.9F + side * 2.1F) + 0.4F * Mth.sin(time * 2.7F + side * 0.7F));
    }

    private static void prepBoneChain(PoseStack glowPose, GeoBone target) {
        Deque<GeoBone> chain = new ArrayDeque<>();
        for (GeoBone bone = target; bone != null; bone = bone.parent()) {
            chain.push(bone);
        }
        for (GeoBone bone : chain) {
            RenderUtil.prepMatrixForBone(glowPose, bone);
        }
    }

    private static void drawOutlet(VertexConsumer buffer, Matrix4f matrix, float x, float y, float coreZ, float mouthZ,
                                   float rearSign, float coreRadius, float mouthRadius, float engineHeat, float scale,
                                   boolean shaders) {
        // Only seen looking into the nozzle. Side on or from ahead the nacelle hides the discs, but a
        // shader pack blooms what is drawn behind it, so the glow shone through the engine as a halo
        // (the user's review, R10): it fades out as the view turns away from the nozzle's axis.
        Vector3f mouthAt = matrix.transformPosition(x, y, mouthZ, new Vector3f());
        Vector3f rearward = matrix.transformDirection(0.0F, 0.0F, rearSign, new Vector3f());
        float facing = mouthAt.lengthSquared() < 1.0E-6F || rearward.lengthSquared() < 1.0E-6F ? 1.0F
                : -mouthAt.normalize().dot(rearward.normalize());
        float view = Mth.clamp((facing - FACING_HIDDEN) / (FACING_SHOWN - FACING_HIDDEN), 0.0F, 1.0F);
        view = view * view * (3.0F - 2.0F * view);
        if (view <= 0.01F) {
            return;
        }
        int[] core = colour(engineHeat, view * scale * (0.2F + 0.65F * engineHeat), 210, 60, 15, 255, 215, 140, !shaders);
        int[] mouth = colour(engineHeat, view * scale * (0.35F + 0.65F * engineHeat), 160, 35, 8, 255, 130, 40, !shaders);
        disc(buffer, matrix, x, y, coreZ, coreRadius, core);
        disc(buffer, matrix, x, y, mouthZ, mouthRadius, mouth);
    }

    /**
     * From an ember's red to the hot colour. Added (no shader pack) the colour is scaled by brightness, so dimmer is
     * darker; blended (under a pack) brightness is its opacity instead.
     */
    private static int[] colour(float heat, float brightness, int r0, int g0, int b0, int r1, int g1, int b1, boolean additive) {
        float b = Mth.clamp(brightness, 0.0F, 1.0F);
        float scale = additive ? b : 1.0F;
        return new int[]{
                Math.round(Mth.lerp(heat, r0, r1) * scale),
                Math.round(Mth.lerp(heat, g0, g1) * scale),
                Math.round(Mth.lerp(heat, b0, b1) * scale),
                Math.round(255.0F * b)
        };
    }

    /** A disc across the nozzle, facing along the engine, drawn from both sides. */
    private static void disc(VertexConsumer buffer, Matrix4f matrix, float x, float y, float z, float radius, int[] colour) {
        float x0 = x - radius;
        float x1 = x + radius;
        float y0 = y - radius;
        float y1 = y + radius;
        vertex(buffer, matrix, x0, y0, z, 0.0F, 1.0F, colour);
        vertex(buffer, matrix, x1, y0, z, 1.0F, 1.0F, colour);
        vertex(buffer, matrix, x1, y1, z, 1.0F, 0.0F, colour);
        vertex(buffer, matrix, x0, y1, z, 0.0F, 0.0F, colour);
        vertex(buffer, matrix, x0, y1, z, 0.0F, 0.0F, colour);
        vertex(buffer, matrix, x1, y1, z, 1.0F, 0.0F, colour);
        vertex(buffer, matrix, x1, y0, z, 1.0F, 1.0F, colour);
        vertex(buffer, matrix, x0, y0, z, 0.0F, 1.0F, colour);
    }

    private static void vertex(VertexConsumer buffer, Matrix4f matrix, float x, float y, float z, float u, float v, int[] colour) {
        buffer.addVertex(matrix, x, y, z)
                .setColor(colour[0], colour[1], colour[2], colour[3])
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(0x00F000F0)
                .setNormal(0.0F, 0.0F, 1.0F);
    }
}
