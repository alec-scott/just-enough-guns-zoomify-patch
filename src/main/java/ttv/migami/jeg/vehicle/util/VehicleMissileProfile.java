package ttv.migami.jeg.vehicle.util;

import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.monster.phantom.AbstractTerrorPhantom;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public record VehicleMissileProfile(
        GuidanceMode guidanceMode,
        TargetMode targetMode,
        int lifeTicks,
        double maxSpeed,
        double turnRate,
        float explosionPower,
        double blastRadius,
        float vehicleDamage,
        float livingDamage,
        int holdLockTicks
) {
    /** A launcher that is not locked by holding fire (every one but the A-10's Mavericks). */
    public VehicleMissileProfile(GuidanceMode guidanceMode, TargetMode targetMode, int lifeTicks, double maxSpeed, double turnRate,
                                 float explosionPower, double blastRadius, float vehicleDamage, float livingDamage) {
        this(guidanceMode, targetMode, lifeTicks, maxSpeed, turnRate, explosionPower, blastRadius, vehicleDamage, livingDamage, 0);
    }

    private static final VehicleMissileProfile DEFAULT = new VehicleMissileProfile(
            GuidanceMode.LOCK_ON,
            TargetMode.ANY_LIVING,
            120,
            0.95D,
            0.16D,
            2.4F,
            3.0D,
            18.0F,
            12.0F
    );

    private static final Map<Identifier, VehicleMissileProfile> PROFILES = Map.of(
            // The TOW (design/tow/BRIEF.md): steered along the launcher's sight line by wire (VehicleMissileEntity
            // .steerLineOfSight); SBW's 600 on a vehicle it strikes, 60 to the living within 6 blocks, ~4 blocks a tick,
            // 400 ticks.
            Reference.id("vehicle_tow_missile"), new VehicleMissileProfile(
                    GuidanceMode.DIRECT,
                    TargetMode.SURFACE_VEHICLE,
                    400,
                    4.0D,
                    0.3D,
                    4.0F,
                    6.0D,
                    600.0F,
                    60.0F
            ),
            Reference.id("vehicle_bmp2_missile"), new VehicleMissileProfile(
                    GuidanceMode.WIRE_GUIDED,
                    TargetMode.SURFACE_VEHICLE,
                    120,
                    0.95D,
                    0.16D,
                    4.0F,
                    6.0D,
                    180.0F,
                    12.0F
            ),
            Reference.id("vehicle_9m120_driver_missile"), new VehicleMissileProfile(
                    GuidanceMode.WIRE_GUIDED,
                    TargetMode.GROUND_ENTITY,
                    140,
                    3.2D,
                    0.14D,
                    7.5F,
                    10.0D,
                    240.0F,
                    90.0F
            ),
            Reference.id("vehicle_9m120_passenger_missile"), new VehicleMissileProfile(
                    GuidanceMode.WIRE_GUIDED,
                    TargetMode.GROUND_ENTITY,
                    140,
                    3.2D,
                    0.14D,
                    7.5F,
                    10.0D,
                    240.0F,
                    90.0F
            ),
            Reference.id("vehicle_kh39_missile"), new VehicleMissileProfile(
                    GuidanceMode.LOCK_ON,
                    TargetMode.GROUND_ENTITY,
                    180,
                    3.0D,
                    0.12D,
                    14.0F,
                    24.0D,
                    600.0F,
                    110.0F
            ),
            // The A-10's Mavericks: fire-and-forget, locked by holding fire (1.0 s; the G 1.5 s) or with the seek key or the
            // pod, launched from a fast jet. About twice as fast as before (7.5 and 6.5 blocks a tick, a real Maverick is
            // ~300 m/s), the turn rate up to match, the life set so the reach is still at least the old 760 and 750 blocks.
            Reference.id("vehicle_agm65_missile"), new VehicleMissileProfile(
                    GuidanceMode.LOCK_ON,
                    TargetMode.GROUND_ENTITY,
                    120,
                    7.5D,
                    0.35D,
                    7.5F,
                    10.0D,
                    260.0F,
                    90.0F,
                    20
            ),
            Reference.id("vehicle_agm65g_missile"), new VehicleMissileProfile(
                    GuidanceMode.LOCK_ON,
                    TargetMode.GROUND_ENTITY,
                    130,
                    6.5D,
                    0.3D,
                    14.0F,
                    24.0D,
                    600.0F,
                    110.0F,
                    30
            ),
            Reference.id("vehicle_9m336_missile"), new VehicleMissileProfile(
                    GuidanceMode.LOCK_ON,
                    TargetMode.AIR_ENTITY,
                    160,
                    3.8D,
                    0.18D,
                    4.0F,
                    6.0D,
                    70.0F,
                    20.0F
            ),
            // The LAV-AD's Stingers (design/lavad/BRIEF.md): the Igla's seeker, flight and warhead (the order: "lock and track
            // an aircraft as the Igla does"), from eight tubes in two pods.
            Reference.id("vehicle_fim92_missile"), new VehicleMissileProfile(
                    GuidanceMode.LOCK_ON,
                    TargetMode.AIR_ENTITY,
                    160,
                    3.8D,
                    0.18D,
                    4.0F,
                    6.0D,
                    70.0F,
                    20.0F
            )
    );

    public static VehicleMissileProfile get(Identifier weaponId) {
        return PROFILES.getOrDefault(weaponId, DEFAULT);
    }

    public boolean usesLockOn() {
        return this.guidanceMode == GuidanceMode.LOCK_ON;
    }

    /** Whether holding fire builds this missile's lock (the A-10's Mavericks), and how many ticks it takes. */
    public boolean locksByHoldingFire() {
        return this.holdLockTicks > 0;
    }

    public boolean usesWireGuidance() {
        return this.guidanceMode == GuidanceMode.WIRE_GUIDED;
    }

    public boolean canLock(Entity candidate, LivingEntity shooter, VehicleEntity shooterVehicle) {
        if (!candidate.isAlive() || candidate == shooter || candidate == shooterVehicle || candidate.getVehicle() == shooterVehicle) {
            return false;
        }
        return this.targetMode.canLock(candidate);
    }

    /** Whether this missile locks a far enemy contact (EnemyContacts): a vehicle, in the air or on the ground. */
    public boolean canLockContact(boolean air) {
        return switch (this.targetMode) {
            case AIR_ENTITY -> air;
            case SURFACE_VEHICLE, GROUND_ENTITY -> !air;
            case ANY_LIVING -> false;
        };
    }

    public boolean canContinueTracking(Entity target, Entity owner, Entity ownerVehicle) {
        if (!target.isAlive() || target == owner || target == ownerVehicle || target.getVehicle() == ownerVehicle) {
            return false;
        }
        return this.targetMode.canLock(target);
    }

    public enum GuidanceMode {
        DIRECT,
        WIRE_GUIDED,
        LOCK_ON
    }

    public enum TargetMode {
        ANY_LIVING {
            @Override
            boolean canLock(Entity target) {
                return target instanceof LivingEntity;
            }
        },
        SURFACE_VEHICLE {
            @Override
            boolean canLock(Entity target) {
                return target instanceof VehicleEntity vehicle && isSurfaceVehicle(vehicle);
            }
        },
        GROUND_ENTITY {
            @Override
            boolean canLock(Entity target) {
                if (target instanceof VehicleEntity vehicle) {
                    return isGroundVehicle(vehicle);
                }
                return target instanceof LivingEntity && isGroundedEntity(target);
            }
        },
        AIR_ENTITY {
            @Override
            boolean canLock(Entity target) {
                if (target instanceof VehicleEntity vehicle) {
                    return isAirVehicle(vehicle);
                }
                if (isExplicitAntiAirTarget(target)) {
                    return true;
                }
                return target instanceof LivingEntity && !isGroundedEntity(target);
            }
        };

        abstract boolean canLock(Entity target);
    }

    private static boolean isGroundedEntity(Entity target) {
        return target.onGround() || target.isInWater();
    }

    private static boolean isExplicitAntiAirTarget(Entity target) {
        return target instanceof AbstractTerrorPhantom
                || target instanceof EnderDragon
                || target instanceof WitherBoss;
    }

    private static boolean isSurfaceVehicle(VehicleEntity vehicle) {
        VehicleType type = vehicle.vehicleData().defaults().vehicleType();
        return type == VehicleType.LAND || type == VehicleType.BOAT || type == VehicleType.ARTILLERY;
    }

    private static boolean isGroundVehicle(VehicleEntity vehicle) {
        VehicleType type = vehicle.vehicleData().defaults().vehicleType();
        return type == VehicleType.LAND || type == VehicleType.BOAT || type == VehicleType.ARTILLERY;
    }

    private static boolean isAirVehicle(VehicleEntity vehicle) {
        VehicleType type = vehicle.vehicleData().defaults().vehicleType();
        return type == VehicleType.HELICOPTER || type == VehicleType.AIRCRAFT;
    }
}
