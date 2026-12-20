package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.cache.model.cuboid.GeoCube;
import com.geckolib.renderer.base.RenderPassInfo;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class Ah6BreakawayPiece {
    final int part;
    private final GeoCube[] cubes;
    private final Matrix4f centered;
    private final Vec3 start, velocity;
    private final Vector3f axis, tumble, span;
    private final float birth, spin, lifetime, thickness;
    private final RenderType paint, glass;
    private final int colour;
    private float landed = -1;
    private Vec3 contact;
    private Quaternionf flat;
    private int checked = -1;
    private double floor = Double.NEGATIVE_INFINITY;

    Ah6BreakawayPiece(int part, GeoCube[] cubes, Matrix4f frame, Vec3 origin, Vec3 motion,
                      float birth, float turn, int index, RenderType paint, RenderType glass, int colour) {
        this.part = part;
        this.cubes = cubes;
        this.birth = birth;
        this.paint = paint;
        this.glass = glass;
        this.colour = colour;
        boolean shard = part == Ah6Breakaway.GLASS;
        boolean tail = part == Ah6Breakaway.TAIL;
        var min = new Vector3f(Float.POSITIVE_INFINITY);
        var max = new Vector3f(Float.NEGATIVE_INFINITY);
        for (var cube : cubes) {
            var pose = new PoseStack();
            cube.translateToPivotPoint(pose);
            cube.rotate(pose);
            cube.translateAwayFromPivotPoint(pose);
            var point = new Vector3f();
            for (var quad : cube.quads()) {
                if (quad == null) continue;
                for (var vertex : quad.vertices()) {
                    pose.last().pose().transformPosition(vertex.posX(), vertex.posY(), vertex.posZ(), point);
                    min.min(point);
                    max.max(point);
                }
            }
        }
        var center = min.add(max, new Vector3f()).mul(0.5F);
        var offset = frame.transformPosition(center, new Vector3f());
        start = origin.add(offset.x, offset.y, offset.z);
        centered = new Matrix4f().translation(-offset.x, -offset.y, -offset.z).mul(frame);
        axis = frame.transformDirection(tail ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0)).normalize();
        var half = max.sub(min).mul(0.5F);
        span = frame.transformDirection(tail ? new Vector3f(0, half.y, 0) : new Vector3f(0, 0, half.z));
        thickness = shard ? 0.025F : tail ? 0.085F : 0.04F;
        if (shard) {
            float angle = index * 2.399963F;
            var scatter = frame.transformDirection(new Vector3f(0.15F * Mth.cos(angle), 0.09F + 0.12F * Mth.sin(angle),
                    -0.08F - 0.03F * (index % 4)));
            velocity = motion.add(scatter.x, scatter.y, scatter.z);
            tumble = new Vector3f(Mth.sin(angle), 0, Mth.cos(angle));
            spin = (index % 2 == 0 ? 1 : -1) * 0.35F;
            lifetime = 10 + index % 6;
        } else {
            // Preserve the signed rotor tangent, limiting the game's exaggerated visual RPM at flight speed.
            spin = Mth.clamp(turn, -0.85F, 0.85F);
            var radial = frame.transformDirection(new Vector3f(0, 0, center.z));
            var impulse = tail ? new Vector3f(axis).mul(0.24F)
                    : axis.cross(radial, new Vector3f()).mul(Mth.clamp(turn, -0.24F, 0.24F)).add(radial.mul(0.055F));
            velocity = motion.add(impulse.x, impulse.y + 0.055F, impulse.z);
            tumble = frame.transformDirection(new Vector3f(index, 0.15F, 0.55F)).normalize();
            lifetime = 64;
        }
    }

    private Quaternionf rotation(float age) {
        float decay = (1 - (float) Math.exp(-age * 0.09)) / 0.09F;
        float tip = part == Ah6Breakaway.GLASS ? age * 0.29F : (age - decay) * 0.17F;
        return new Quaternionf().rotationAxis(tip, tumble).rotateAxis(spin * decay, axis);
    }

    private double clearance(Quaternionf rotation) {
        return thickness + Math.abs(rotation.transform(span, new Vector3f()).y);
    }

    private void ground(VehicleEntity vehicle, Vec3 pos, float age) {
        if (checked == (int) age) return;
        checked = (int) age;
        var level = vehicle.level();
        if (!level.hasChunkAt(BlockPos.containing(pos))) {
            floor = Double.NEGATIVE_INFINITY;
            return;
        }
        var hit = level.clip(new ClipContext(pos.add(0, 2, 0), pos.add(0, -4, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, vehicle));
        floor = hit.getType() == HitResult.Type.MISS ? Double.NEGATIVE_INFINITY : hit.getLocation().y;
    }

    boolean draw(RenderPassInfo<VehicleRenderState> pass, OrderedSubmitNodeCollector collector) {
        var state = pass.renderState();
        float age = state.ageInTicks - birth;
        float remaining = lifetime - age;
        if (remaining <= 0) return false;
        if (age < 0) return true;
        var rotation = rotation(age);
        Vec3 pos = start.add(velocity.scale((1 - Math.exp(-0.07 * age)) / 0.07)).add(0, -0.028 * age * age, 0);
        if (landed < 0 && age > 0) {
            ground(state.vehicle, pos, age);
            if (pos.y - clearance(rotation) <= floor) {
                landed = age;
                contact = new Vec3(pos.x, floor, pos.z);
                var along = rotation.transform(span, new Vector3f());
                var horizontal = new Vector3f(along.x, 0, along.z);
                flat = horizontal.lengthSquared() < 1e-6F ? new Quaternionf(rotation)
                        : new Quaternionf().rotationTo(along, horizontal).mul(rotation);
            }
        }
        if (landed >= 0) {
            rotation = rotation(landed).slerp(flat, Mth.clamp((age - landed) / 5, 0, 1));
            pos = contact.add(0, clearance(rotation), 0);
        }
        var pose = new PoseStack();
        pose.last().set(pass.getPreRenderMatrixPose());
        pose.translate(pos.x - state.x, pos.y - state.y, pos.z - state.z);
        pose.mulPose(rotation);
        float scale = Math.min(1, remaining / (part == Ah6Breakaway.GLASS ? 5 : 10));
        pose.scale(scale, scale, scale);
        pose.mulPose(centered);
        submit(collector, pose, paint, pass.packedLight(), pass.packedOverlay(), colour);
        if (glass != null) submit(collector, pose, glass, pass.packedLight(), pass.packedOverlay(), 0xFFFFFFFF);
        return true;
    }

    private void submit(OrderedSubmitNodeCollector collector, PoseStack pose, RenderType type, int light, int overlay, int tint) {
        collector.submitCustomGeometry(pose, type, (base, out) -> {
            var stack = new PoseStack();
            for (var cube : cubes) {
                stack.last().set(base);
                cube.render(stack, out, light, overlay, tint);
            }
        });
    }
}
