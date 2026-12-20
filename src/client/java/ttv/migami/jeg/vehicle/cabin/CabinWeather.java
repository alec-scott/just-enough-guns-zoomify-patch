package ttv.migami.jeg.vehicle.cabin;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.WeatherEffectRenderer.ColumnInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import org.joml.Matrix4d;
import org.joml.Vector3d;

public final class CabinWeather {
    private static volatile float rainTransmission = 1.0F;
    private CabinWeather() {
    }

    public static float rainTransmission() {
        return rainTransmission;
    }

    public static void updateRainTransmission(boolean sheltered, boolean open) {
        rainTransmission = sheltered ? (open ? 0.55F : 0.14F) : 1.0F;
    }

    public static List<Cover> near(Level level, Vec3 camera, int radius, float tick) {
        AABB sweep = new AABB(camera, camera).inflate(radius + 1);
        List<VehicleEntity> vehicles = level.getEntitiesOfClass(VehicleEntity.class, sweep);
        if (vehicles.isEmpty()) {
            return List.of();
        }
        List<Cover> covers = new ArrayList<>();
        for (VehicleEntity vehicle : vehicles) {
            CabinVehicle cabin = vehicle instanceof CabinVehicle walkIn ? walkIn : null;
            List<AABB> rooms = volumes(vehicle);
            if (rooms.isEmpty()) continue;
            Matrix4d pose = vehicle.localToWorld(tick);
            Matrix4d inverse = new Matrix4d(pose).invert();
            for (AABB room : rooms) {
                // A column is a one-block-wide billboard. Expand the local box by the horizontal reach of its edges.
                AABB columnBox = room.inflate(0.5D * Math.hypot(inverse.m00(), inverse.m20()),
                        0.5D * Math.hypot(inverse.m01(), inverse.m21()),
                        0.5D * Math.hypot(inverse.m02(), inverse.m22()));
                Vector3d min = new Vector3d(), max = new Vector3d();
                pose.transformAab(columnBox.minX, columnBox.minY, columnBox.minZ,
                        columnBox.maxX, columnBox.maxY, columnBox.maxZ, min, max);
                covers.add(new Cover(cabin, pose, inverse, room, columnBox,
                        new AABB(min.x, min.y, min.z, max.x, max.y, max.z)));
            }
        }
        return covers;
    }

    public static List<AABB> volumes(VehicleEntity vehicle) {
        var declared = vehicle.vehicleData().weatherCover();
        if (!(vehicle instanceof CabinVehicle cabin)) return declared;
        if (declared.isEmpty()) return cabin.cabinWeatherVolumes();
        var rooms = new ArrayList<>(cabin.cabinWeatherVolumes());
        rooms.addAll(declared);
        return rooms;
    }

    public static void trimColumns(List<ColumnInstance> columns, List<Cover> covers) {
        for (var iterator = columns.listIterator(); iterator.hasNext(); ) {
            ColumnInstance column = iterator.next();
            int bottom = column.bottomY();
            for (Cover cover : covers) {
                bottom = Math.max(bottom, Mth.ceil(cover.roofY(column.x() + 0.5D, column.z() + 0.5D, cover.columnBox())));
            }
            if (bottom >= column.topY()) {
                iterator.remove();
            } else if (bottom > column.bottomY()) {
                iterator.set(new ColumnInstance(column.x(), column.z(), bottom, column.topY(),
                        column.uOffset(), column.vOffset(), column.lightCoords()));
            }
        }
    }

    public static boolean blocksSplash(List<Cover> covers, double x, double y, double z) {
        for (Cover cover : covers) {
            if (y < cover.roofY(x, z, cover.room())) {
                return true;
            }
        }
        return false;
    }

    public record Cover(CabinVehicle cabin, Matrix4d pose, Matrix4d inverse, AABB room, AABB columnBox, AABB bounds) {
        private double roofY(double x, double z, AABB box) {
            if (x < this.bounds.minX || x > this.bounds.maxX || z < this.bounds.minZ || z > this.bounds.maxZ) {
                return Integer.MIN_VALUE;
            }
            Vec3 sky = this.toLocal(x, this.bounds.maxY + 1.0D, z);
            Vec3 ground = this.toLocal(x, this.bounds.minY - 1.0D, z);
            return box.clip(sky, ground).map(hit -> CabinMath.toWorld(this.pose, hit).y).orElse((double) Integer.MIN_VALUE);
        }

        private Vec3 toLocal(double x, double y, double z) {
            Vector3d local = this.inverse.transformPosition(x, y, z, new Vector3d());
            return new Vec3(local.x, local.y, local.z);
        }

        public boolean contains(Vec3 point) {
            return this.room.contains(this.toLocal(point.x, point.y, point.z));
        }

        public BlockPos roofAbove(Vec3 camera) {
            double roof = this.roofY(camera.x, camera.z, this.room);
            return BlockPos.containing(camera.x, roof + 0.1D, camera.z);
        }

        public boolean openToRain() {
            if (this.cabin == null) return false;
            AABB mainRoom = this.cabin.cabinLayout().inside();
            Vec3 mid = mainRoom.getCenter();
            List<AABB> shell = this.cabin.cabinShell();
            double reach = Math.max(mainRoom.getXsize(), mainRoom.getZsize()) + 2.0D;
            return clear(shell, mid, mid.add(0.0D, 0.0D, -reach))
                    || clear(shell, mid, mid.add(0.0D, 0.0D, reach))
                    || clear(shell, mid, mid.add(-reach, 0.0D, 0.0D))
                    || clear(shell, mid, mid.add(reach, 0.0D, 0.0D));
        }

        private static boolean clear(List<AABB> shell, Vec3 from, Vec3 to) {
            for (AABB panel : shell) {
                if (panel.clip(from, to).isPresent()) {
                    return false;
                }
            }
            return true;
        }
    }
}
