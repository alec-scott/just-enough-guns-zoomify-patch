package ttv.migami.jeg.vehicle.flight;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

public final class Ac130ScenicFlight {
    public static final int ENTRY_METRES_PER_SECOND = 36;
    // Allow a brief speed dip as cruise takes over, still above the clean stall speed of 1.55.
    private static final double MIN_HOLD_SPEED = 1.7;
    private static final double RADIUS = 260.0;
    private static final float CRUISE = 2.6F;

    private Ac130ScenicFlight() {}

    public static boolean atEntrySpeed(Ac130Entity plane) {
        return plane.getDeltaMovement().length() >= ENTRY_METRES_PER_SECOND / 20.0;
    }

    public static boolean cancel(Ac130Entity plane, VehicleInput input) {
        return plane.onGround() || plane.isInWater() || !plane.canPowerJet()
                || plane.getDeltaMovement().length() < MIN_HOLD_SPEED
                || Math.abs(plane.roll()) > 65 || Math.abs(plane.getXRot()) > 25
                || input.forward() || input.backward() || input.left() || input.right() || input.brake()
                || input.cruiseSpeed() > 0 || Math.abs(input.mouseX()) > 0.1 || Math.abs(input.mouseY()) > 0.1;
    }

    public static VehicleInput fly(Ac130Entity plane, BlockPos center, VehicleInput input) {
        Vec3 motion = plane.getDeltaMovement();
        double speed = motion.horizontalDistance();
        double dx = plane.getX() - center.getX() - 0.5;
        double dz = plane.getZ() - center.getZ() - 0.5;
        double distance = Math.hypot(dx, dz);
        // Start radially outbound, blend into the tangent and turn inward outside the ring. A left-hand orbit (yaw
        // falling), so the centre stays off the port guns.
        double outward = distance < 5 ? plane.getYRot() : Math.toDegrees(Math.atan2(-dx, dz));
        double join = Mth.clamp(distance / RADIUS, 0.0, 1.0);
        double heading = outward - 90 * join - Math.toDegrees(Math.atan(Math.max(0, distance - RADIUS) / 160));
        double error = Mth.wrapDegrees(heading - plane.getYRot());
        double rate = -Math.toDegrees(speed / RADIUS) * join + 0.017 * error;
        double climb = Mth.clamp((center.getY() + 0.5 - plane.getY()) * 0.012, -0.35, 0.35);
        double pitch = Mth.clamp((motion.y - climb) * 1.1 + (-plane.getXRot() - 3.5) * 0.028, -0.55, 0.55);
        var engine = plane.vehicleData().defaults().engine();
        float mouseX = (float) (Mth.clamp(rate * 1.45, -1.8, 1.8) / (0.4 * engine.yawSpeed()));
        float mouseY = (float) (pitch / (0.45 * engine.pitchSpeed()));
        return new VehicleInput(false, false, false, false, false, input.ascend(), input.descend(), input.fire(),
                input.reload(), false, input.switchWeapon(), input.previousWeapon(), input.weaponSlot(),
                input.seekTarget(), input.deployDecoy(), mouseX, mouseY, CRUISE, input.barrelRoll());
    }
}
