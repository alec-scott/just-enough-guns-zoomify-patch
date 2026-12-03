package ttv.migami.jeg.vehicle.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.util.Brightness;
import com.geckolib.renderer.base.GeoRenderer;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.renderer.layer.GeoRenderLayer;
import ttv.migami.jeg.vehicle.client.resource.DefaultVehicleResource;
import ttv.migami.jeg.vehicle.client.resource.TextureCoverage;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class VehicleGlowLayer<T extends VehicleEntity> extends GeoRenderLayer<T, Void, VehicleRenderState> {
    VehicleGlowLayer(GeoRenderer<T, Void, VehicleRenderState> renderer) {
        super(renderer);
    }

    @Override
    public void preRender(RenderPassInfo<VehicleRenderState> passInfo, SubmitNodeCollector collector) {
        VehicleEntity animatable = passInfo.renderState().vehicle;
        if (animatable == null) return;
        // On a vehicle with lamps, the glow texture is the lamps' and screens' light: lit only while someone is aboard or
        // the vehicle runs (a parked, empty FSV-6's headlamps and tail lamps glowed at noon, the user's report,
        // 2026-12-03). Turrets and towers, which have no lamps, keep their glow (sensors, emitters).
        if (AircraftLights.forVehicle(animatable) != null && !AircraftLights.lampsOn(animatable)) return;
        if (!DefaultVehicleResource.hasGlowTexture(animatable)) {
            return;
        }
        // The BD-40's lamps glow only at night with its engine running; its beacon dome still flashes by day (it has no
        // halo of its own: see VehicleLightsLayer), so then only the lamp boxes are drawn.
        boolean onlyLamps = animatable instanceof ttv.migami.jeg.vehicle.entity.BulldozerEntity dozer
                && (!dozer.powered() || AircraftLights.nightSwitch(1) <= 0);

        PoseStack poseStack = passInfo.poseStack();
        net.minecraft.resources.Identifier glow = DefaultVehicleResource.glowTexture(animatable);
        // Only the quads with a glow on them (lamps, screens): the rest of the model drew empty fragments.
        TextureCoverage coverage = TextureCoverage.of(glow);
        float[] lamps = lamps(animatable, passInfo);
        if (onlyLamps && lamps.length == 0) {
            return;
        }
        collector.submitCustomGeometry(
                poseStack,
                RenderTypes.entityTranslucentEmissive(glow),
                (pose, buffer) -> {
                    PoseStack glowPose = new PoseStack();
                    glowPose.last().set(pose);
                    com.mojang.blaze3d.vertex.VertexConsumer out = QuadMaskConsumer.wrap(
                            lamps.length == 0 ? buffer : new LampLevels(buffer, lamps, pose.pose(), onlyLamps ? 0.0F : 1.0F),
                            coverage);
                    passInfo.renderPosed(() -> VehicleBones.drawAll(passInfo, glowPose, out, Brightness.FULL_BRIGHT.pack(),
                            VehicleBones.plan(passInfo.model(), coverage)));
                }
        );
    }

    /** Each lamp box in {@link #lamps}: centre x, y, z and half sizes x, y, z (render space, blocks), and level. */
    private static final int LAMP = 7;

    /**
     * The lenses the glow texture lights that should follow their lamp, as boxes (render space, blocks) and a level:
     * a land vehicle's beacon domes flash (drawn steady, the FSV-6's were lit amber cubes that never flashed, under a
     * halo that read as a bulb inside), and the FSV-6's reversing lenses light only while it backs up (they glowed white
     * all the time; the user's reports, 2026-12-03). The FSV-6's red tail lenses keep the texture's dim red, and
     * VehicleLightsLayer lights them over it while it brakes.
     */
    private static float[] lamps(VehicleEntity vehicle, RenderPassInfo<VehicleRenderState> passInfo) {
        AircraftLights.LightSet set = AircraftLights.forVehicle(vehicle);
        if (set == null || vehicle.isJet()
                || vehicle.vehicleData().defaults().vehicleType() == ttv.migami.jeg.vehicle.data.subdata.VehicleType.HELICOPTER) {
            return new float[0];
        }
        float partialTick = net.minecraft.util.Mth.clamp(passInfo.renderState().ageInTicks - vehicle.tickCount, 0.0F, 1.0F);
        float seconds = (vehicle.level().getGameTime() + partialTick) / 20.0F;
        float seed = AircraftLights.seed(vehicle);
        boolean truck = vehicle instanceof ttv.migami.jeg.vehicle.entity.SupportVehicleEntity;
        java.util.List<float[]> boxes = new java.util.ArrayList<>();
        for (AircraftLights.PointLight light : set.lights()) {
            float level = AircraftLights.flash(vehicle, light, seconds, seed);
            if (light.kind() == AircraftLights.Kind.BEACON) {
                // The dome: 3.2 x 3.0 x 3.2 px about the lamp.
                boxes.add(new float[]{light.x(), light.y(), light.z(), 1.7F, 1.6F, 1.7F, level});
            } else if (truck && light.kind() == AircraftLights.Kind.REVERSE) {
                // The lens: 3.4 x 4.2 px, its face just inside the lamp's point.
                boxes.add(new float[]{light.x(), light.y(), light.z() - 0.3F, 1.75F, 2.15F, 0.35F, level});
            }
        }
        float[] lamps = new float[boxes.size() * LAMP];
        for (int i = 0; i < boxes.size(); i++) {
            float[] box = boxes.get(i);
            for (int k = 0; k < 6; k++) {
                lamps[i * LAMP + k] = box[k] / 16.0F;
            }
            lamps[i * LAMP + 6] = box[6];
        }
        return lamps;
    }

    /**
     * Scales the glow of each vertex inside a lamp's box by that lamp's level; everything else goes through as it is.
     * Vertices come in the draw's frame, so each is taken back to the model's (render space) to be tested.
     */
    private static final class LampLevels implements com.mojang.blaze3d.vertex.VertexConsumer {
        private final com.mojang.blaze3d.vertex.VertexConsumer delegate;
        private final float[] lamps;
        private final org.joml.Matrix4f toModel;
        private final org.joml.Vector3f at = new org.joml.Vector3f();
        /** The level of every vertex outside the lamp boxes: 1, or 0 to draw only the lamps. */
        private final float others;

        LampLevels(com.mojang.blaze3d.vertex.VertexConsumer delegate, float[] lamps, org.joml.Matrix4fc pose, float others) {
            this.delegate = delegate;
            this.lamps = lamps;
            this.toModel = new org.joml.Matrix4f(pose).invert();
            this.others = others;
        }

        @Override
        public void addVertex(float x, float y, float z, int colour, float u, float v, int overlay, int light,
                              float normalX, float normalY, float normalZ) {
            this.toModel.transformPosition(x, y, z, this.at);
            float level = this.others;
            for (int i = 0; i < this.lamps.length; i += LAMP) {
                if (Math.abs(this.at.x - this.lamps[i]) <= this.lamps[i + 3]
                        && Math.abs(this.at.y - this.lamps[i + 1]) <= this.lamps[i + 4]
                        && Math.abs(this.at.z - this.lamps[i + 2]) <= this.lamps[i + 5]) {
                    level = this.lamps[i + 6];
                    break;
                }
            }
            if (level < 1.0F) {
                int alpha = Math.round((colour >>> 24) * net.minecraft.util.Mth.clamp(level, 0.0F, 1.0F));
                colour = (alpha << 24) | (colour & 0xFFFFFF);
            }
            this.delegate.addVertex(x, y, z, colour, u, v, overlay, light, normalX, normalY, normalZ);
        }

        @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { this.delegate.addVertex(x, y, z); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) { this.delegate.setColor(r, g, b, a); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int colour) { this.delegate.setColor(colour); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) { this.delegate.setUv(u, v); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { this.delegate.setUv1(u, v); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { this.delegate.setUv2(u, v); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { this.delegate.setNormal(x, y, z); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setLineWidth(float width) { this.delegate.setLineWidth(width); return this; }
    }
}
