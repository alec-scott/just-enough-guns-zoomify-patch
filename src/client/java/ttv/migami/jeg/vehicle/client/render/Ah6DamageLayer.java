package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.cache.model.GeoBone;
import com.geckolib.cache.model.cuboid.CuboidGeoBone;
import com.geckolib.cache.model.cuboid.GeoCube;
import com.geckolib.renderer.base.GeoRenderer;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.renderer.layer.GeoRenderLayer;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.client.resource.DefaultVehicleResource;
import ttv.migami.jeg.vehicle.client.resource.TextureCoverage;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class Ah6DamageLayer<T extends VehicleEntity> extends GeoRenderLayer<T, Void, VehicleRenderState> {
    // Identity keys: GeoBone.hashCode is structural and recurses through children (StackOverflowError).
    // Bounded so models dropped by resource reloads are released.
    private final Map<GeoBone, Set<GeoCube>> panels = new IdentityHashMap<>();
    private static final Identifier[] DAMAGE = {
            Reference.id("textures/entity/vehicle/ah6_damage1.png"),
            Reference.id("textures/entity/vehicle/ah6_damage2.png"),
            Reference.id("textures/entity/vehicle/ah6_damage3.png")
    };

    private static final Identifier[] SECONDARY = {
            Reference.id("textures/entity/vehicle/ah6_damage1_secondary.png"),
            Reference.id("textures/entity/vehicle/ah6_damage2_secondary.png"),
            Reference.id("textures/entity/vehicle/ah6_damage3_secondary.png")
    };

    Ah6DamageLayer(GeoRenderer<T, Void, VehicleRenderState> renderer) {
        super(renderer);
    }

    @Override
    public void preRender(RenderPassInfo<VehicleRenderState> passInfo, SubmitNodeCollector collector) {
        VehicleEntity vehicle = passInfo.renderState().vehicle;
        if (vehicle == null || passInfo.renderState().hideWhileZooming
                || DefaultVehicleResource.lodLevel(vehicle) >= 3) return;
        float max = vehicle.maxVehicleHealth();
        float health = max <= 0.0F ? 1.0F : vehicle.vehicleHealth() / max;
        int stage = health > 0.8F ? 0 : health > 0.5F ? 1 : health > 0.25F ? 2 : 3;
        if (stage == 0) return;
        // These bones share UVs. Keep the lighter mask on the same flank through repairs and LOD swaps.
        String side = (vehicle.getUUID().getLeastSignificantBits() & 1L) == 0 ? "left" : "right";
        GeoBone flank = passInfo.model().getBone(side).orElse(null);
        if (flank == null) return;
        if (!panels.containsKey(flank) && panels.size() >= 8) panels.clear();
        Set<GeoCube> lighter = panels.computeIfAbsent(flank, root -> {
            Set<GeoCube> cubes = Collections.newSetFromMap(new IdentityHashMap<>());
            collectPanels(root, cubes);
            return cubes;
        });
        var camera = passInfo.cameraState().pos;
        int light = passInfo.packedLight();
        float partial = net.minecraft.util.Mth.clamp(passInfo.renderState().ageInTicks - vehicle.tickCount, 0.0F, 1.0F);
        var lamp = AircraftLights.interiorLamp(vehicle, partial);
        for (int i = 0; i < 2; i++) {
            boolean secondary = i == 1;
            Identifier texture = (secondary ? SECONDARY : DAMAGE)[stage - 1];
            TextureCoverage coverage = TextureCoverage.of(texture);
            collector.order(1).submitCustomGeometry(passInfo.poseStack(), RenderTypes.entityCutoutZOffset(texture, false),
                    (pose, buffer) -> {
                        PoseStack damagePose = new PoseStack();
                        damagePose.last().set(pose);
                        var draw = VehicleVertexLight.begin(buffer, camera, light, vehicle, lamp, pose.pose(), false);
                        var out = QuadMaskConsumer.wrap(draw.consumer(), coverage);
                        passInfo.renderPosed(() -> VehicleBones.drawAll(passInfo, damagePose, out, draw.light(),
                                VehicleBones.plan(passInfo.model(), coverage),
                                (cube, sphere, bone) -> lighter.contains(cube) == secondary));
                        draw.end();
                    });
        }
    }

    private static void collectPanels(GeoBone bone, Set<GeoCube> cubes) {
        if (bone.name().startsWith("hull_frame_")) return;
        if (bone instanceof CuboidGeoBone cuboid) {
            Collections.addAll(cubes, cuboid.cubes);
        }
        for (GeoBone child : bone.children()) collectPanels(child, cubes);
    }
}
