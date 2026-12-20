package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.cache.model.GeoBone;
import com.geckolib.cache.model.cuboid.CuboidGeoBone;
import com.geckolib.cache.model.cuboid.GeoCube;
import com.geckolib.renderer.base.BoneSnapshots;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.util.RenderUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import ttv.migami.jeg.vehicle.client.EnemyContactsClient;
import ttv.migami.jeg.vehicle.client.resource.DefaultVehicleResource;
import ttv.migami.jeg.vehicle.client.resource.VehicleGlassTextures;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class Ah6Breakaway {
    private static final Map<VehicleEntity, Ah6Breakaway> TRACKS = new WeakHashMap<>();
    static final int MAIN = 1, TAIL = 2, GLASS = 4;
    private final ArrayList<Ah6BreakawayPiece> pieces = new ArrayList<>();
    private int missing;
    private int lastTick = -1;
    private float spin;

    private static int missing(VehicleEntity vehicle) {
        if (vehicle.isWrecked()) return MAIN | TAIL | GLASS;
        float max = vehicle.maxVehicleHealth();
        int result = max > 0 && vehicle.vehicleHealth() / max < 0.35F ? GLASS : 0;
        var parts = vehicle.vehicleData().defaults().obb().breakableParts();
        for (int mask = vehicle.brokenPartMask(); mask != 0; mask &= mask - 1) {
            int slot = Integer.numberOfTrailingZeros(mask);
            if (slot >= parts.size()) break;
            var bones = parts.get(slot).bones();
            if (bones.contains("wing2")) result |= MAIN;
            if (bones.contains("tailPropeller")) result |= TAIL;
        }
        return result;
    }

    static void hideMergedRotor(VehicleEntity vehicle, BoneSnapshots snapshots) {
        if ((missing(vehicle) & MAIN) != 0 && snapshots.get("wing2").isEmpty()) {
            snapshots.ifPresent("wing", snapshot -> snapshot.skipRender(true));
        }
    }

    static void submit(RenderPassInfo<VehicleRenderState> pass, OrderedSubmitNodeCollector collector, RenderType paint) {
        var state = pass.renderState();
        var vehicle = state.vehicle;
        int mask = missing(vehicle);
        if (pass.model().getBone("wing2").isEmpty()) {
            if ((mask & MAIN) != 0) drawMergedRotor(pass, collector, paint);
            TRACKS.remove(vehicle);
            return;
        }
        if (EnemyContactsClient.isFarDrawn(vehicle) || vehicle.level().getEntity(vehicle.getId()) != vehicle) return;
        var track = TRACKS.computeIfAbsent(vehicle, key -> new Ah6Breakaway());
        int lost = track.observe(mask, vehicle.tickCount);
        float speed = vehicle.propellerRot(1) - vehicle.propellerRot(0);
        // Remote interpolation can have identical endpoints between packets. AH-6 rotorTurnPerTick uses 30 * speed.
        if (speed == 0) speed = 30 * vehicle.propellerSpeed();
        if (lost != 0) {
            float turn = speed == 0 ? track.spin : speed;
            pass.renderPosed(() -> {
                if ((lost & MAIN) != 0) {
                    track.release(pass, paint, MAIN, "wing2", turn);
                    track.release(pass, paint, MAIN, "wing4", turn);
                }
                if ((lost & TAIL) != 0) track.release(pass, paint, TAIL, "tailPropeller", -6 * turn);
                if ((lost & GLASS) != 0) track.release(pass, paint, GLASS, "glass", 0);
            });
        }
        track.spin = speed;
        for (int i = track.pieces.size() - 1; i >= 0; i--) {
            var piece = track.pieces.get(i);
            if ((mask & piece.part) == 0 || !piece.draw(pass, collector)) track.pieces.remove(i);
        }
    }

    int observe(int mask, int tick) {
        boolean continuous = lastTick >= 0 && tick >= lastTick && tick - lastTick <= 2;
        if (!continuous) pieces.clear();
        int lost = continuous ? mask & ~missing : 0;
        missing = mask;
        lastTick = tick;
        return lost;
    }

    private static void poseBone(PoseStack pose, GeoBone bone) {
        if (bone.parent() != null) poseBone(pose, bone.parent());
        RenderUtil.prepMatrixForBone(pose, bone);
    }

    static Matrix4f attachment(RenderPassInfo<VehicleRenderState> pass, GeoBone bone) {
        // Remove the camera and entity translation, keeping GeckoLib's scale, bank, pivot and animated bone chain.
        var pose = new PoseStack();
        pose.mulPose(new Matrix4f(pass.getPreRenderMatrixState()).invert().mul(pass.getModelRenderMatrixState()));
        poseBone(pose, bone);
        return pose.last().pose();
    }

    private void release(RenderPassInfo<VehicleRenderState> pass, RenderType paint, int part, String name, float turn) {
        if (!(pass.model().getBone(name).orElse(null) instanceof CuboidGeoBone bone)) return;
        var frame = attachment(pass, bone);
        var state = pass.renderState();
        var vehicle = state.vehicle;
        Vec3 origin = new Vec3(state.x, state.y, state.z);
        Vec3 velocity = vehicle.position().subtract(vehicle.getPosition(0));
        if (velocity.lengthSqr() > 16) velocity = vehicle.getDeltaMovement();
        if (part == GLASS) {
            var glass = VehicleGlassTextures.split(DefaultVehicleResource.texture(vehicle)).glass();
            var tint = glass == null ? null : RenderTypes.entityTranslucent(
                    VehicleGlassTextures.styled(glass, VehicleGlassTextures.style("ah6")));
            for (int i = 0; i < bone.cubes.length; i++) {
                pieces.add(new Ah6BreakawayPiece(part, new GeoCube[]{bone.cubes[i]}, frame, origin, velocity,
                        state.ageInTicks, 0, i, paint, tint, pass.renderColor()));
            }
        } else {
            pieces.add(new Ah6BreakawayPiece(part, bone.cubes, frame, origin, velocity, state.ageInTicks,
                    turn, name.equals("wing2") ? 1 : -1, paint, null, pass.renderColor()));
        }
    }

    // LOD 2/3 bake opposite blades into three strips. Reuse half the unrotated strip for each surviving blade.
    private static void drawMergedRotor(RenderPassInfo<VehicleRenderState> pass, OrderedSubmitNodeCollector collector, RenderType paint) {
        if (!(pass.model().getBone("wing").orElse(null) instanceof CuboidGeoBone wing) || wing.cubes.length != 3) return;
        var pose = pass.poseStack();
        pose.pushPose();
        pass.renderPosed(() -> poseBone(pose, wing));
        var strip = wing.cubes[0];
        int light = pass.packedLight(), overlay = pass.packedOverlay(), colour = pass.renderColor();
        collector.submitCustomGeometry(pose, paint, (base, out) -> {
            var stack = new PoseStack();
            for (int blade = 0; blade < 6; blade++) {
                if (blade == 1 || blade == 3) continue;
                stack.last().set(base);
                stack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(60 * blade));
                stack.translate(0, 0, 3);
                stack.scale(1, 1, 0.5F);
                strip.render(stack, out, light, overlay, colour);
            }
        });
        pose.popPose();
    }
}
