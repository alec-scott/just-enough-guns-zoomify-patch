package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.cache.model.BakedGeoModel;
import com.geckolib.cache.model.GeoBone;
import com.geckolib.cache.model.GeoQuad;
import com.geckolib.cache.model.GeoVertex;
import com.geckolib.cache.model.cuboid.CuboidGeoBone;
import com.geckolib.cache.model.cuboid.GeoCube;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.client.resource.DefaultVehicleResource;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Computes four sling lift points seated directly on a carried vehicle's baked GeckoLib hull geometry (data
 * coordinates), cached per {@link BakedGeoModel}. Prevents sling legs from floating in empty air over lower hoods,
 * truck beds, hulls, or tailbooms when a vehicle's {@code BODY} OBB union is taller or wider than its actual deck.
 */
public final class VehicleSlingPoints {
    private static final String[] EXCLUDED_BONES = {
            "propeller", "rotor", "blade", "turret", "barrel", "cannon", "gun", "muzzle",
            "missile", "rocket", "tow", "ammo", "minigun", "hmg", "radar", "antenna", "glass",
            "window", "windshield", "mirror", "wheel", "tire", "tyre", "track", "tread",
            "light", "glow", "flare", "flame", "exhaust", "fire", "smoke", "flash", "seat",
            "ramp", "wing", "aileron", "flap", "rudder", "elevator", "stabilizer", "fin"
    };
    private static final double SURFACE_EMBED = 0.02D;
    private static final Map<BakedGeoModel, List<Vec3>> CACHE = new WeakHashMap<>();

    private record CubeBox(double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
        boolean coversZ(double z, double pad) {
            return z >= this.minZ - pad && z <= this.maxZ + pad;
        }

        boolean coversX(double x, double pad) {
            return x >= this.minX - pad && x <= this.maxX + pad;
        }
    }

    private VehicleSlingPoints() {}

    public static List<Vec3> forVehicle(VehicleEntity load) {
        BakedGeoModel model = bakedModelOf(load);
        if (model == null) {
            return load.slingLiftPoints();
        }
        synchronized (CACHE) {
            List<Vec3> cached = CACHE.get(model);
            if (cached != null) {
                return cached;
            }
            List<Vec3> computed = compute(model, load.slingBodyBounds());
            if (computed == null || computed.isEmpty()) {
                computed = load.slingLiftPoints();
            }
            CACHE.put(model, computed);
            return computed;
        }
    }

    /**
     * Measures the maximum vertical distance (in blocks) between each resolved sling lift point and the highest
     * solid hull cube at that point's (x, z), for client game-test verification. Returns {@code Double.NaN} if no
     * baked model is available.
     */
    public static double maxHullSurfaceGap(VehicleEntity load) {
        BakedGeoModel model = bakedModelOf(load);
        if (model == null) {
            return Double.NaN;
        }
        AABB body = load.slingBodyBounds();
        List<CubeBox> hull = collectHullCubes(model, body);
        if (hull.isEmpty()) {
            return Double.NaN;
        }
        List<Vec3> points = forVehicle(load);
        double worst = 0.0D;
        for (Vec3 p : points) {
            double top = Double.NEGATIVE_INFINITY;
            for (CubeBox c : hull) {
                if (c.coversX(p.x, 0.12D) && c.coversZ(p.z, 0.12D)) {
                    top = Math.max(top, c.maxY);
                }
            }
            if (Double.isFinite(top)) {
                worst = Math.max(worst, Math.abs(p.y - top));
            } else {
                worst = Double.POSITIVE_INFINITY;
            }
        }
        return worst;
    }

    @Nullable
    private static BakedGeoModel bakedModelOf(VehicleEntity load) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getEntityRenderDispatcher() == null) {
            return null;
        }
        if (!(mc.getEntityRenderDispatcher().getRenderer(load) instanceof AbstractVehicleGeoRenderer<?> renderer)) {
            return null;
        }
        return renderer.getGeoModel().getBakedModel(DefaultVehicleResource.model(load));
    }

    @Nullable
    private static List<Vec3> compute(BakedGeoModel model, AABB body) {
        List<CubeBox> hull = collectHullCubes(model, body);
        if (hull.isEmpty()) {
            return null;
        }

        double zMin = Double.POSITIVE_INFINITY;
        double zMax = Double.NEGATIVE_INFINITY;
        for (CubeBox c : hull) {
            zMin = Math.min(zMin, c.minZ);
            zMax = Math.max(zMax, c.maxZ);
        }
        if (!(zMax > zMin + 0.05D)) {
            return null;
        }

        final int samples = 40;
        double[] sliceZ = new double[samples + 1];
        double[] sliceW = new double[samples + 1];
        double maxW = 0.0D;
        for (int i = 0; i <= samples; i++) {
            double z = zMin + (zMax - zMin) * (i / (double) samples);
            sliceZ[i] = z;
            double lx = Double.POSITIVE_INFINITY;
            double rx = Double.NEGATIVE_INFINITY;
            for (CubeBox c : hull) {
                if (c.coversZ(z, 0.08D)) {
                    lx = Math.min(lx, Math.max(c.minX, body.minX));
                    rx = Math.max(rx, Math.min(c.maxX, body.maxX));
                }
            }
            double w = rx > lx ? (rx - lx) : 0.0D;
            sliceW[i] = w;
            maxW = Math.max(maxW, w);
        }

        double coreZMin = zMin;
        double coreZMax = zMax;
        if (maxW > 0.0D) {
            double threshold = maxW * 0.45D;
            boolean[] wide = new boolean[samples + 1];
            for (int i = 0; i <= samples; i++) {
                wide[i] = sliceW[i] >= threshold;
            }
            // Bridge short interior gaps (e.g., hollow cab windows on a pickup) without bridging a long tailboom.
            int maxBridge = Math.max(1, samples / 5);
            int i = 0;
            while (i <= samples) {
                if (!wide[i]) {
                    int gapStart = i;
                    while (i <= samples && !wide[i]) i++;
                    int gapLen = i - gapStart;
                    if (gapStart > 0 && i <= samples && gapLen <= maxBridge) {
                        for (int g = gapStart; g < i; g++) wide[g] = true;
                    }
                } else {
                    i++;
                }
            }
            double bestArea = -1.0D;
            int runStart = -1;
            double runArea = 0.0D;
            for (int s = 0; s <= samples; s++) {
                if (wide[s]) {
                    if (runStart < 0) {
                        runStart = s;
                        runArea = 0.0D;
                    }
                    runArea += sliceW[s];
                } else if (runStart >= 0) {
                    if (runArea > bestArea) {
                        bestArea = runArea;
                        coreZMin = sliceZ[runStart];
                        coreZMax = sliceZ[s - 1];
                    }
                    runStart = -1;
                }
            }
            if (runStart >= 0 && runArea > bestArea) {
                coreZMin = sliceZ[runStart];
                coreZMax = sliceZ[samples];
            }
        }
        if (coreZMax - coreZMin < 0.2D) {
            coreZMin = zMin;
            coreZMax = zMax;
        }

        double zFront = coreZMin + 0.78D * (coreZMax - coreZMin);
        double zRear = coreZMin + 0.22D * (coreZMax - coreZMin);

        Vec3[] front = seatPair(hull, body, zFront);
        Vec3[] rear = seatPair(hull, body, zRear);
        return List.of(front[0], front[1], rear[1], rear[0]);
    }

    private static Vec3[] seatPair(List<CubeBox> hull, AABB body, double zTarget) {
        List<CubeBox> hits = new ArrayList<>();
        for (CubeBox c : hull) {
            if (c.coversZ(zTarget, 0.12D)) {
                hits.add(c);
            }
        }
        double zUse = zTarget;
        if (hits.isEmpty()) {
            CubeBox nearest = hull.getFirst();
            double bestDist = Double.POSITIVE_INFINITY;
            for (CubeBox c : hull) {
                double d = zTarget < c.minZ ? c.minZ - zTarget : zTarget > c.maxZ ? zTarget - c.maxZ : 0.0D;
                if (d < bestDist) {
                    bestDist = d;
                    nearest = c;
                }
            }
            zUse = Math.max(nearest.minZ, Math.min(nearest.maxZ, zTarget));
            for (CubeBox c : hull) {
                if (c.coversZ(zUse, 0.12D)) {
                    hits.add(c);
                }
            }
            if (hits.isEmpty()) {
                hits.add(nearest);
            }
        }

        double lx = Double.POSITIVE_INFINITY;
        double rx = Double.NEGATIVE_INFINITY;
        for (CubeBox c : hits) {
            lx = Math.min(lx, Math.max(c.minX, body.minX));
            rx = Math.max(rx, Math.min(c.maxX, body.maxX));
        }
        if (!(rx > lx)) {
            lx = body.minX;
            rx = body.maxX;
        }
        double cx = 0.5D * (lx + rx);
        double halfW = 0.5D * (rx - lx);

        Vec3 left = seatSide(hits, cx, halfW, +1.0D, zUse);
        Vec3 right = seatSide(hits, cx, halfW, -1.0D, zUse);
        return new Vec3[]{left, right};
    }

    private static Vec3 seatSide(List<CubeBox> hits, double cx, double halfW, double sign, double zUse) {
        double[] fracs = {0.78D, 0.65D, 0.50D, 0.35D, 0.20D, 0.0D};
        for (double frac : fracs) {
            double px = cx + sign * halfW * frac;
            double top = Double.NEGATIVE_INFINITY;
            for (CubeBox c : hits) {
                if (c.coversX(px, 0.12D)) {
                    top = Math.max(top, c.maxY);
                }
            }
            if (Double.isFinite(top)) {
                return new Vec3(px, Math.max(0.05D, top - SURFACE_EMBED), zUse);
            }
        }
        double fallbackY = 0.0D;
        for (CubeBox c : hits) {
            fallbackY = Math.max(fallbackY, c.maxY);
        }
        return new Vec3(cx + sign * halfW * 0.5D, Math.max(0.05D, fallbackY - SURFACE_EMBED), zUse);
    }

    private static List<CubeBox> collectHullCubes(BakedGeoModel model, AABB body) {
        List<CubeBox> filtered = new ArrayList<>();
        List<CubeBox> all = new ArrayList<>();
        PoseStack pose = new PoseStack();
        for (GeoBone bone : model.topLevelBones()) {
            walkBone(bone, false, pose, body, filtered, all);
        }
        return filtered.size() >= 2 ? filtered : all;
    }

    private static void walkBone(
            GeoBone bone,
            boolean parentExcluded,
            PoseStack pose,
            AABB body,
            List<CubeBox> filtered,
            List<CubeBox> all
    ) {
        boolean excluded = parentExcluded || isExcludedBone(bone.name());
        pose.pushPose();
        bone.translateToPivotPoint(pose);
        if (bone.baseRotZ() != 0.0F) pose.mulPose(Axis.ZP.rotation(bone.baseRotZ()));
        if (bone.baseRotY() != 0.0F) pose.mulPose(Axis.YP.rotation(bone.baseRotY()));
        if (bone.baseRotX() != 0.0F) pose.mulPose(Axis.XP.rotation(bone.baseRotX()));
        bone.translateAwayFromPivotPoint(pose);

        if (bone instanceof CuboidGeoBone cuboid) {
            Vector3f tmp = new Vector3f();
            for (GeoCube cube : cuboid.cubes) {
                pose.pushPose();
                cube.translateToPivotPoint(pose);
                cube.rotate(pose);
                cube.translateAwayFromPivotPoint(pose);
                Matrix4f mat = pose.last().pose();
                double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
                double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
                double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
                boolean any = false;
                for (GeoQuad quad : cube.quads()) {
                    if (quad == null) continue;
                    for (GeoVertex v : quad.vertices()) {
                        mat.transformPosition(v.posX(), v.posY(), v.posZ(), tmp);
                        // Vehicle model faces -Z, rendered with rotateY(180 - yaw), so data space is (-mx, my, -mz).
                        double dx = -tmp.x();
                        double dy = tmp.y();
                        double dz = -tmp.z();
                        minX = Math.min(minX, dx);
                        maxX = Math.max(maxX, dx);
                        minY = Math.min(minY, dy);
                        maxY = Math.max(maxY, dy);
                        minZ = Math.min(minZ, dz);
                        maxZ = Math.max(maxZ, dz);
                        any = true;
                    }
                }
                pose.popPose();
                if (!any) continue;
                CubeBox box = new CubeBox(minX, maxX, minY, maxY, minZ, maxZ);
                all.add(box);
                double cx = 0.5D * (minX + maxX);
                double cz = 0.5D * (minZ + maxZ);
                boolean inBody = cx >= body.minX - 0.15D && cx <= body.maxX + 0.15D
                        && cz >= body.minZ - 0.15D && cz <= body.maxZ + 0.15D
                        && maxY <= body.maxY + 0.15D && maxY >= body.minY + 0.15D;
                if (!excluded && inBody
                        && (maxX - minX) >= 0.06D
                        && (maxZ - minZ) >= 0.06D
                        && (maxY - minY) >= 0.04D) {
                    filtered.add(box);
                }
            }
        }

        for (GeoBone child : bone.children()) {
            walkBone(child, excluded, pose, body, filtered, all);
        }
        pose.popPose();
    }

    private static boolean isExcludedBone(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String key : EXCLUDED_BONES) {
            if (lower.contains(key)) {
                return true;
            }
        }
        return false;
    }
}
