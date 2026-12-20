package ttv.migami.jeg.vehicle.entity;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.gun.GunStats;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.network.NetworkHandler;
import ttv.migami.jeg.vehicle.data.subdata.VehicleWeaponInfo;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;
import ttv.migami.jeg.vehicle.flight.Ac130ScenicFlight;
import ttv.migami.jeg.vehicle.network.VehicleSeatAssignmentsPayload;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;
import ttv.migami.jeg.vehicle.util.ShellBallistics;
import ttv.migami.jeg.vehicle.util.VehicleGunReports;

/**
 * The AC-130H Spectre (design/ac130/BRIEF.md): it flies from its data as the configured jets do. One gunner (seat 1) works
 * all three port guns, switched with the vehicle weapon keys: the twin 20 mm M61s, the 40 mm Bofors and the 105 mm M102,
 * each with its own cooldown, magazine and reload.
 * <p>
 * Unzoomed, the gunner's eye steps to the selected gun (a short smooth move); zoomed, they look through the one shared
 * sensor, which does not move when the gun changes. Like the A-10's targeting pod, the seek key locks the spot (or the
 * entity) under the zoomed sight: the view and the guns then stay on it while the aircraft circles, the movement keys
 * nudge it and the seek key again lets it go. A gun aims inside its mount's arc relative to the fuselage; the server
 * fires along the clamped bore and clients draw the barrels and the HUD's bore marker from the same clamp. Gun geometry
 * comes from design/ac130/guns/gun_rig.json (data coordinates: +X port, +Y up, +Z forward).
 */
public final class Ac130Entity extends VehicleEntity {
    private static final AABB COCKPIT = new AABB(-1.75, 1.2, 7.4, 1.75, 4.84, 10.5);

    @Nullable
    public Vec3 cockpitHit(Vec3 eye, Vec3 end, float partialTick) {
        var inverse = localToWorld(partialTick).invert();
        Vector3d from = inverse.transformPosition(new Vector3d(eye.x, eye.y, eye.z));
        Vector3d to = inverse.transformPosition(new Vector3d(end.x, end.y, end.z));
        Vec3 start = new Vec3(from.x, from.y, from.z);
        if (COCKPIT.contains(start)) return eye;
        return COCKPIT.clip(start, new Vec3(to.x, to.y, to.z))
                .map(point -> worldPoint(point, partialTick)).orElse(null);
    }

    @Override
    public boolean canBoardByUse(Player player) {
        Vec3 eye = player.getEyePosition();
        Vec3 hit = cockpitHit(eye, eye.add(player.getLookAngle().scale(player.entityInteractionRange())), 1.0F);
        if (hit == null || level().clip(new ClipContext(eye, hit, ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, player)).getType() != HitResult.Type.MISS) return false;
        for (Entity entity : level().getEntities(player, new AABB(eye, hit).inflate(1),
                e -> e != this && e.isPickable() && !e.isSpectator())) {
            AABB box = entity.getBoundingBox().inflate(entity.getPickRadius());
            if (box.contains(eye) || box.clip(eye, hit).isPresent()) return false;
        }
        return true;
    }

    public static final String ID = "ac130";
    /** The seat that works the guns. */
    public static final int GUNNER_SEAT = 1;
    /** The three guns (their ids in the shot counters, the renderer and the HUD; not seats). */
    public static final int STATION_20 = 1;
    public static final int STATION_40 = 2;
    public static final int STATION_105 = 3;
    /** The mount's arc relative to the fuselage (degrees): in the default left orbit the point sits near its centre. */
    public static final float MIN_ELEVATION = -45.0F;
    public static final float MAX_ELEVATION = 10.0F;
    public static final float MAX_TRAVERSE = 25.0F;
    /** Effective range of each gun (blocks): the HUD's bore marker sits on the bore this far out. */
    public static final double RANGE_20 = 400.0D;
    public static final double RANGE_40 = 600.0D;
    public static final double RANGE_105 = 800.0D;
    public static final ShellEntity.Warhead HE_105 = new ShellEntity.Warhead(20.0F, 520.0F, 300.0F, 12.0F, 0.0D, 0);
    /** The 105's shell: HE at the M102's 494 m/s, under real gravity (9.8 m/s^2), so 800 blocks out it
     *  has fallen about 13 blocks off the bore; the HUD marks the predicted impact. */
    public static final ShellBallistics BALLISTICS_105 = new ShellBallistics(24.7D, 0.0245D, 600);

    /** A gun's trunnion (data coordinates), its bore's elevation at rest and the trunnion-to-muzzle length (blocks). */
    public record Mount(Vec3 trunnion, float restElevation, double muzzleArm) {}

    public static final Mount GUN_20_FORWARD = new Mount(new Vec3(1.6908D, 1.8147D, 5.9763D), -31.5F, 1.1389D);
    public static final Mount GUN_20_AFT = new Mount(new Vec3(1.6908D, 1.8147D, 5.2658D), -31.5F, 1.1389D);
    public static final Mount GUN_40 = new Mount(new Vec3(1.8258D, 1.7697D, -2.2359D), -25.083F, 1.6018D);
    public static final Mount GUN_105 = new Mount(new Vec3(1.5137D, 2.1722D, -4.4814D), -20.0F, 2.7365D);

    /**
     * The gunner's eye at each gun, unzoomed (data coordinates): in the port, just outside the skin and 0.4 above the
     * barrel where it passes through, looking out along it. Inside the cabin the lining hides the port.
     */
    public static final Vec3 EYE_20 = new Vec3(2.40D, 1.81D, 5.62D);
    public static final Vec3 EYE_40 = new Vec3(2.40D, 1.92D, -2.24D);
    public static final Vec3 EYE_105 = new Vec3(2.40D, 2.25D, -4.48D);
    /** The shared sensor's eye, zoomed (data coordinates): the same for every gun. */
    public static final Vec3 SENSOR_EYE = new Vec3(2.35D, 2.18D, 5.61684D);
    /** How long the eye takes to step from one gun to the next (ticks). */
    public static final float EYE_MOVE_TICKS = 6.0F;
    /** Further than this from the aircraft a lock lets go (blocks). */
    public static final double LOCK_MAX_RANGE = 1500.0D;
    /** The client's zoomed sight is sent out to 640 blocks; a point this far out found nothing. */
    private static final double LOCK_NO_HIT_RANGE = 630.0D;

    private static final VehicleGunReports.Report REPORT_20 = new VehicleGunReports.Report("vehicle.ac130.gun_20", 2.3F);
    private static final VehicleGunReports.Report REPORT_40 = new VehicleGunReports.Report("vehicle.ac130.gun_40", 2.6F);
    private static final VehicleGunReports.Report REPORT_105 = new VehicleGunReports.Report("vehicle.ac130.gun_105", 3.0F);

    /** Rounds each gun has fired (synced): clients recoil the barrels, spin the M61s and play the reports from them. */
    private static final EntityDataAccessor<Integer> SHOTS_20 = SynchedEntityData.defineId(Ac130Entity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> SHOTS_40 = SynchedEntityData.defineId(Ac130Entity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> SHOTS_105 = SynchedEntityData.defineId(Ac130Entity.class, EntityDataSerializers.INT);
    /** The gunner's lock: whether there is one, the point, and the entity it follows (-1 for a point on the ground). */
    private static final EntityDataAccessor<Boolean> LOCKED = SynchedEntityData.defineId(Ac130Entity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Vector3fc> LOCK_POINT = SynchedEntityData.defineId(Ac130Entity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Integer> LOCK_ENTITY = SynchedEntityData.defineId(Ac130Entity.class, EntityDataSerializers.INT);

    /** The clamped aim of the shot being fired (seatGunMuzzle is last asked with it before fireShell). */
    private StationAim shotAim = new StationAim(GUN_105.restElevation(), 0.0F, false);
    private boolean seekDown;

    /** The local gunner holds the sensor zoom (set by the client each tick). */
    private static volatile boolean clientSensorZoom;
    /** The local gunner's eye between guns (client). */
    private int eyeStation = -1;
    private Vec3 eyeFrom = EYE_20;
    private double eyeStart = -100.0D;

    private static final EntityDataAccessor<Optional<BlockPos>> SCENIC_CENTER =
            SynchedEntityData.defineId(Ac130Entity.class, EntityDataSerializers.OPTIONAL_BLOCK_POS);
    private Player scenicPilot;
    private UUID returningPilot;
    private BlockPos returningCenter;
    private boolean jumpDown;
    private boolean hinted;
    private int lastGroundTick = -100;
    private final Set<String> retiredSeatRiders = new HashSet<>();
    private final Set<Entity> rejectedRiders = new HashSet<>();

    @Override
    public void tick() {
        if (!rejectedRiders.isEmpty()) {
            for (Entity rider : rejectedRiders) {
                if (rider.getVehicle() == this) rider.stopRiding();
            }
            rejectedRiders.clear();
        }
        if (this.onGround()) this.lastGroundTick = this.tickCount;
        // The circle holds while its pilot is aboard, at the guns too; it ends when they leave or someone else flies.
        if (this.scenicPilot != null && (this.scenicPilot.getVehicle() != this
                || this.getControllingPassenger() != null && this.scenicPilot != this.getControllingPassenger())) {
            this.resetScenicFlight();
        }
        if (!this.level().isClientSide() && (returningPilot != null || scenicCenter() != null)
                && (Ac130ScenicFlight.cancel(this, VehicleInput.EMPTY) || returningPilot != null && tickCount > 100)) {
            resetScenicFlight();
        }
        super.tick();
        if (!this.level().isClientSide()) {
            this.tickGunLock();
            // Empty seats end driver sync, but observers still interpolate toward the last piloted bank.
            if (!this.isVehicle() && this.onGround() && this.jetGear() == 1F && !this.isWrecked()
                    && Math.abs(this.roll(0F)) > .001F && Math.abs(this.roll()) < Math.abs(this.roll(0F))) {
                NetworkHandler.broadcastForcedVehicleState(this);
            }
        }
    }

    private void resetScenicFlight() {
        this.entityData.set(SCENIC_CENTER, Optional.empty());
        this.scenicPilot = null;
        this.returningPilot = null;
        this.returningCenter = null;
        this.jumpDown = false;
        this.hinted = false;
    }

    /** With the pilot at the guns, the scenic circle keeps flying itself. */
    @Override
    protected VehicleInput handoverJetInput() {
        BlockPos center = this.entityData.get(SCENIC_CENTER).orElse(null);
        return center == null || Ac130ScenicFlight.cancel(this, VehicleInput.EMPTY) ? VehicleInput.EMPTY
                : Ac130ScenicFlight.fly(this, center, VehicleInput.EMPTY);
    }

    /** Starts the circle around a point, as the pilot's Jump does at speed (game tests). */
    public void startScenicCircle(BlockPos center) {
        if (getControllingPassenger() instanceof Player player) this.scenicPilot = player;
        this.entityData.set(SCENIC_CENTER, Optional.of(center));
    }

    @Nullable
    public BlockPos scenicCenter() {
        return this.entityData.get(SCENIC_CENTER).orElse(null);
    }

    @Override
    public boolean isPortCrewStation(int seatIndex) {
        return seatIndex == GUNNER_SEAT;
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        var flight = output.child("Ac130Flight");
        saveJetState(flight);
        BlockPos center = scenicCenter();
        if (center != null && scenicPilot != null && scenicPilot.getVehicle() == this
                && (getControllingPassenger() == null || getControllingPassenger() == scenicPilot)
                && !Ac130ScenicFlight.cancel(this, VehicleInput.EMPTY)) {
            flight.putString("Pilot", scenicPilot.getStringUUID());
            flight.putLong("Center", center.asLong());
        }
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        resetScenicFlight();
        var flight = input.childOrEmpty("Ac130Flight");
        loadJetState(flight);
        String owner = flight.getStringOr("Pilot", "");
        if (!owner.isEmpty() && flight.getLong("Center").isPresent()) {
            for (UUID rider : seatAssignmentsSnapshot().keySet()) {
                if (rider.toString().equals(owner)) {
                    returningPilot = rider;
                    returningCenter = BlockPos.of(flight.getLongOr("Center", 0));
                }
            }
        }
        retiredSeatRiders.clear();
        for (var assignment : input.childrenListOrEmpty("SeatAssignments")) {
            if (assignment.getIntOr("Seat", -1) > GUNNER_SEAT) {
                retiredSeatRiders.add(assignment.getStringOr("Passenger", ""));
            }
        }
    }

    @Override
    public void rememberSeatAssignment(Entity passenger, int seatIndex) {
        if (seatIndex > GUNNER_SEAT) {
            retiredSeatRiders.add(passenger.getStringUUID());
        } else {
            retiredSeatRiders.remove(passenger.getStringUUID());
            super.rememberSeatAssignment(passenger, seatIndex);
        }
    }

    public boolean canReturnToSeat(Player player, int seat) {
        return canRestoreSeat(player, seat) && couldAcceptPassenger();
    }

    @Override
    protected boolean couldAcceptPassenger() {
        return super.couldAcceptPassenger() && getPassengers().size() < vehicleData().defaults().seats().size();
    }

    @Override
    protected void addPassenger(Entity passenger) {
        // Forced restores bypass canAddPassenger. Vanilla still dereferences the mount after this callback.
        Integer saved = !level().isClientSide() ? seatAssignmentsSnapshot().get(passenger.getUUID()) : null;
        if (retiredSeatRiders.remove(passenger.getStringUUID())
                || saved != null && !canRestoreSeat(passenger, saved)) {
            rejectedRiders.add(passenger);
            return;
        }
        super.addPassenger(passenger);
        if (!level().isClientSide()) {
            if (passenger instanceof Player player && player.getUUID().equals(returningPilot)
                    && (getControllingPassenger() == null || getControllingPassenger() == player)
                    && !Ac130ScenicFlight.cancel(this, VehicleInput.EMPTY)) {
                scenicPilot = player;
                entityData.set(SCENIC_CENTER, Optional.of(returningCenter));
                returningPilot = null;
                returningCenter = null;
            } else if (passenger == getControllingPassenger() || passenger.getUUID().equals(returningPilot)) {
                resetScenicFlight();
            }
        }
    }

    @Override
    public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        // RootVehicle can restore passengers before the client knows this entity ID.
        // Replay the authoritative seats after the spawn bundle for this observer only.
        var seats = seatAssignmentsSnapshot();
        if (!seats.isEmpty()) {
            ServerPlayNetworking.send(player, VehicleSeatAssignmentsPayload.fromMap(getId(), seats));
        }
    }

    @Override
    public void applySeatAssignments(Map<UUID, Integer> assignments) {
        boolean predicting = this.level().isClientSide() && this.isLocalInstanceAuthoritative();
        float bank = this.roll();
        super.applySeatAssignments(assignments);
        if (predicting && !this.isLocalInstanceAuthoritative()) {
            // Replace the observer's stale pre-takeoff interpolation target until the next server update.
            Vec3 velocity = this.getDeltaMovement();
            this.syncAuthoritativeState(this.getX(), this.getY(), this.getZ(), velocity.x, velocity.y, velocity.z,
                    this.getYRot(), this.getXRot(), bank, true);
        }
    }

    @Override
    public void changeSeat(ServerPlayer player) {
        boolean wasGunner = this.getSeatIndex(player) == GUNNER_SEAT;
        super.changeSeat(player);
        if (wasGunner && this.getSeatIndex(player) != GUNNER_SEAT) this.clearGunLock();
    }

    @Override
    protected void removePassenger(Entity passenger) {
        if (passenger == this.scenicPilot) this.resetScenicFlight();
        if (passenger instanceof Player && this.getSeatIndex(passenger) == GUNNER_SEAT) this.clearGunLock();
        super.removePassenger(passenger);
    }

    @Override
    public void processInput(ServerPlayer player, VehicleInput input) {
        if (player == this.getControllingPassenger()) {
            if (this.scenicPilot != player) this.resetScenicFlight();
            this.scenicPilot = player;
            boolean pressed = input.ascend() && !this.jumpDown;
            this.jumpDown = input.ascend();
            boolean active = this.entityData.get(SCENIC_CENTER).isPresent();
            if (active && (pressed || Ac130ScenicFlight.cancel(this, input))) {
                this.entityData.set(SCENIC_CENTER, Optional.empty());
                player.sendOverlayMessage(Component.literal("Scenic circle off"));
            } else if (!active && pressed) {
                if (Ac130ScenicFlight.cancel(this, input) || !Ac130ScenicFlight.atEntrySpeed(this)) {
                    player.sendOverlayMessage(Component.literal("Fly at least " + Ac130ScenicFlight.ENTRY_METRES_PER_SECOND
                            + " m/s in clear air and release flight controls"));
                } else {
                    BlockPos center = this.blockPosition();
                    this.entityData.set(SCENIC_CENTER, Optional.of(center));
                    player.sendOverlayMessage(Component.literal("Circling X " + center.getX() + " Z " + center.getZ()
                            + " | Jump or steer to cancel"));
                }
            } else if (!this.hinted && !this.onGround() && Ac130ScenicFlight.atEntrySpeed(this)) {
                this.hinted = true;
                player.sendOverlayMessage(Component.literal("Clear sky only | Release controls and tap Jump to circle the spot below"));
            }
            input = this.flightInput(input);
        } else if (this.getSeatIndex(player) == GUNNER_SEAT) {
            boolean seek = input.seekTarget();
            if (seek && !this.seekDown) this.toggleGunLock(player);
            this.seekDown = seek;
            if (this.hasGunLock()) this.nudgeGunLock(player, input);
        }
        super.processInput(player, input);
    }

    @Override
    public void processClientInput(Player player, VehicleInput input) {
        super.processClientInput(player, player == this.getControllingPassenger() ? this.flightInput(input) : input);
    }

    private VehicleInput flightInput(VehicleInput input) {
        // At full stick the residual pitch rate can drive the tail through the runway just after liftoff.
        if (input.mouseY() < 0 && (this.onGround() || this.tickCount - this.lastGroundTick <= 16)) {
            float limit = Mth.clamp((8.0F + this.getXRot()) * 0.5F, 0.01F, 1.35F);
            if (input.mouseY() < -limit) {
                return new VehicleInput(input.forward(), input.backward(), input.left(), input.right(), input.brake(),
                        input.ascend(), input.descend(), input.fire(), input.reload(), input.freeLook(), input.switchWeapon(),
                        input.previousWeapon(), input.weaponSlot(), input.seekTarget(), input.deployDecoy(),
                        input.mouseX(), -limit, input.cruiseSpeed(), input.barrelRoll());
            }
        }
        BlockPos center = this.entityData.get(SCENIC_CENTER).orElse(null);
        return center == null || Ac130ScenicFlight.cancel(this, input) ? input : Ac130ScenicFlight.fly(this, center, input);
    }

    private static final byte FLARE_FIRST = 101;
    private static final byte FLARE_NEXT = 102;
    private final ArrayDeque<SoundEvent> crewFlareSounds = new ArrayDeque<>();

    public void broadcastFlareSound(boolean first) {
        this.level().broadcastEntityEvent(this, first ? FLARE_FIRST : FLARE_NEXT);
    }

    @Override
    public void handleEntityEvent(byte event) {
        if (event != FLARE_FIRST && event != FLARE_NEXT) {
            super.handleEntityEvent(event);
            return;
        }
        SoundEvent sound = event == FLARE_FIRST ? SoundEvents.FIREWORK_ROCKET_LAUNCH : SoundEvents.FIRECHARGE_USE;
        for (Entity passenger : this.getPassengers()) {
            if (passenger instanceof Player player && player.isLocalPlayer()) {
                crewFlareSounds.addLast(sound);
                return;
            }
        }
        this.level().playLocalSound(getX(), getY(), getZ(), sound, getSoundSource(), 2F, 1F, false);
    }

    @Nullable
    public SoundEvent consumeCrewFlareSound() {
        return crewFlareSounds.pollFirst();
    }

    public Ac130Entity(EntityType<? extends VehicleEntity> type, Level level) {
        super(type, level);
        this.setVehicleData(Reference.id(ID));
    }

    @Override
    protected boolean keepsJetFlyingBetweenSeats() {
        return true;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(SCENIC_CENTER, Optional.empty());
        builder.define(SHOTS_20, 0);
        builder.define(SHOTS_40, 0);
        builder.define(SHOTS_105, 0);
        builder.define(LOCKED, false);
        builder.define(LOCK_POINT, new Vector3f());
        builder.define(LOCK_ENTITY, -1);
    }

    @Override
    protected boolean independentSeatTriggers() {
        return true;
    }

    /** Players only crew the guns: a mob in a gun seat never fires one. */
    @Override
    public void setAiWeaponControl(LivingEntity controller, boolean fire, boolean seek) {
        super.setAiWeaponControl(null, false, false);
    }

    @Override
    public void setAiWeaponControlForSeat(int seatIndex, LivingEntity controller, boolean fire, boolean seek) {
        super.setAiWeaponControlForSeat(seatIndex, null, false, false);
    }

    public static boolean isStation(int station) {
        return station >= STATION_20 && station <= STATION_105;
    }

    /** The gun a weapon entry is (STATION_20/40/105), or 0 for none. */
    public static int station(@Nullable VehicleWeaponInfo weapon) {
        if (weapon == null) return 0;
        return switch (weapon.weaponId().getPath()) {
            case "vehicle_ac130_20mm" -> STATION_20;
            case "vehicle_ac130_40mm" -> STATION_40;
            case "vehicle_ac130_105mm" -> STATION_105;
            default -> 0;
        };
    }

    public static double range(int station) {
        return station == STATION_20 ? RANGE_20 : station == STATION_40 ? RANGE_40 : RANGE_105;
    }

    public static Vec3 eye(int station) {
        return station == STATION_40 ? EYE_40 : station == STATION_105 ? EYE_105 : EYE_20;
    }

    /** The mount the gun's next round leaves from: the M61s fire in turn, forward first. */
    public Mount mount(int station) {
        return switch (station) {
            case STATION_20 -> (this.shots(STATION_20) & 1) == 0 ? GUN_20_FORWARD : GUN_20_AFT;
            case STATION_40 -> GUN_40;
            default -> GUN_105;
        };
    }

    public static Mount restMount(int station) {
        return station == STATION_20 ? GUN_20_FORWARD : station == STATION_40 ? GUN_40 : GUN_105;
    }

    public int shots(int station) {
        return this.entityData.get(station == STATION_20 ? SHOTS_20 : station == STATION_40 ? SHOTS_40 : SHOTS_105);
    }

    /** The gun the gunner has selected (STATION_20 with nobody at the guns). */
    public int selectedStation() {
        Player gunner = this.gunner();
        if (gunner == null) return STATION_20;
        int index = this.selectedVehicleWeaponIndex(gunner);
        var weapons = this.vehicleData().defaults().weapons();
        int station = index >= 0 && index < weapons.size() ? station(weapons.get(index)) : 0;
        return station == 0 ? STATION_20 : station;
    }

    /** A gun's aim relative to the fuselage (degrees, traverse positive forward), and whether the mount had to clamp it. */
    public record StationAim(float elevation, float traverse, boolean outOfArc) {
        public static final float OUT_OF_ARC_DEGREES = 0.5F;
    }

    /** Clamps a world direction to the mount's arc at this point between ticks. */
    public StationAim stationAim(Vec3 worldDirection, float partialTick) {
        Vector3d local = this.poseRotation(partialTick).conjugate().transform(
                new Vector3d(worldDirection.x, worldDirection.y, worldDirection.z).normalize());
        float elevation = (float) Math.toDegrees(Math.asin(Mth.clamp(local.y, -1.0D, 1.0D)));
        float traverse = (float) Math.toDegrees(Math.atan2(local.z, local.x));
        float clampedElevation = Mth.clamp(elevation, MIN_ELEVATION, MAX_ELEVATION);
        float clampedTraverse = Mth.clamp(traverse, -MAX_TRAVERSE, MAX_TRAVERSE);
        boolean outOfArc = Math.abs(clampedElevation - elevation) > StationAim.OUT_OF_ARC_DEGREES
                || Math.abs(clampedTraverse - traverse) > StationAim.OUT_OF_ARC_DEGREES;
        return new StationAim(clampedElevation, clampedTraverse, outOfArc);
    }

    /** The bore along a gun's aim, in data coordinates (unit). */
    public static Vec3 localBore(StationAim aim) {
        double elevation = Math.toRadians(aim.elevation());
        double traverse = Math.toRadians(aim.traverse());
        return new Vec3(Math.cos(elevation) * Math.cos(traverse), Math.sin(elevation), Math.cos(elevation) * Math.sin(traverse));
    }

    public Vec3 worldBore(StationAim aim, float partialTick) {
        Vec3 bore = localBore(aim);
        Vector3d world = this.poseRotation(partialTick).transform(new Vector3d(bore.x, bore.y, bore.z));
        return new Vec3(world.x, world.y, world.z);
    }

    /** A point in data coordinates, in the world. */
    public Vec3 worldPoint(Vec3 local, float partialTick) {
        Vector3d world = this.localToWorld(partialTick).transformPosition(new Vector3d(local.x, local.y, local.z));
        return new Vec3(world.x, world.y, world.z);
    }

    /** Where a round leaves the mount's muzzle along the aim, in the world. */
    public Vec3 muzzle(Mount mount, StationAim aim, float partialTick) {
        return this.worldPoint(mount.trunnion().add(localBore(aim).scale(mount.muzzleArm())), partialTick);
    }

    /** The player at the guns now, or null. */
    @Nullable
    public Player gunner() {
        for (Entity passenger : this.getPassengers()) {
            if (passenger instanceof Player player && this.getSeatIndex(player) == GUNNER_SEAT) {
                return player;
            }
        }
        return null;
    }

    /** Where every gun points: the lock, or out along the gunner's view from their eye (each gun at its own range). */
    private Vec3 aimTarget(Player gunner, int station, float partialTick) {
        Vec3 lock = this.gunLockPoint(partialTick);
        if (lock != null) return lock;
        Vec3 view = Vec3.directionFromRotation(gunner.getViewXRot(partialTick), gunner.getViewYRot(partialTick));
        Vec3 eye = this.level().isClientSide() ? this.cameraPositionFor(gunner, partialTick) : this.worldPoint(SENSOR_EYE, partialTick);
        return eye.add(view.scale(range(station)));
    }

    /** A gun's aim, as clients draw it and the HUD marks it; at rest with nobody at the guns. */
    public StationAim gunnerAim(int station, float partialTick) {
        Player gunner = this.gunner();
        if (gunner == null) {
            return new StationAim(restMount(station).restElevation(), 0.0F, false);
        }
        Vec3 from = this.worldPoint(restMount(station).trunnion(), partialTick);
        return this.stationAim(this.aimTarget(gunner, station, partialTick).subtract(from), partialTick);
    }

    /** The selected gun's aim (its out-of-arc flag is the HUD's). */
    public StationAim selectedAim(float partialTick) {
        return this.gunnerAim(this.selectedStation(), partialTick);
    }

    @Override
    public Vec3 clampWeaponAim(LivingEntity shooter, VehicleWeaponInfo weapon, Vec3 direction) {
        int station = station(weapon);
        if (!isStation(station)) {
            return direction;
        }
        Vec3 lock = this.gunLockPoint(1.0F);
        if (lock != null) {
            direction = lock.subtract(this.worldPoint(this.mount(station).trunnion(), 1.0F));
        }
        if (direction.lengthSqr() < 1.0E-8D) {
            return direction;
        }
        return this.worldBore(this.stationAim(direction, 1.0F), 1.0F);
    }

    @Override
    @Nullable
    protected Vec3 seatGunMuzzle(VehicleWeaponInfo weapon, Vec3 direction) {
        int station = station(weapon);
        if (!isStation(station) || direction.lengthSqr() < 1.0E-8D) {
            return null;
        }
        this.shotAim = this.stationAim(direction, 1.0F);
        return this.muzzle(this.mount(station), this.shotAim, 1.0F);
    }

    @Override
    protected void onSeatWeaponFired(int seat, VehicleWeaponInfo weapon) {
        int station = station(weapon);
        if (isStation(station)) {
            var shots = station == STATION_20 ? SHOTS_20 : station == STATION_40 ? SHOTS_40 : SHOTS_105;
            this.entityData.set(shots, this.entityData.get(shots) + 1);
        }
    }

    @Override
    @Nullable
    protected VehicleGunReports.Report ownGunReport(VehicleWeaponInfo weapon) {
        return switch (station(weapon)) {
            case STATION_20 -> REPORT_20;
            case STATION_40 -> REPORT_40;
            case STATION_105 -> REPORT_105;
            default -> null;
        };
    }

    @Override
    protected boolean firesShell(VehicleWeaponInfo weapon) {
        return station(weapon) == STATION_105;
    }

    @Override
    protected void fireShell(ServerLevel level, LivingEntity shooter, VehicleWeaponInfo weapon, GunStats stats, Vec3 muzzle) {
        Vec3 bore = this.worldBore(this.shotAim, 1.0F);
        double spread = Math.toRadians(stats.spread());
        Vec3 direction = bore.add(this.random.triangle(0.0D, spread), this.random.triangle(0.0D, spread),
                this.random.triangle(0.0D, spread)).normalize();
        // Along the bore alone, as the 20 and 40 mm rounds: the fire control's lead for the aircraft's own motion.
        Vec3 velocity = direction.scale(BALLISTICS_105.muzzleVelocity());
        level.addFreshEntity(new ShellEntity(ModEntities.CANNON_SHELL.get(), level, shooter, this, muzzle, velocity,
                BALLISTICS_105, HE_105));
    }

    // The gunner's lock: the A-10 pod's designate, on the seek key, on what the zoomed sight is on.

    public boolean hasGunLock() {
        return this.entityData.get(LOCKED);
    }

    /** The entity the lock follows, -1 for a point on the ground or none. */
    public int gunLockEntityId() {
        return this.hasGunLock() ? this.entityData.get(LOCK_ENTITY) : -1;
    }

    /** The locked point (the followed entity's centre), or null without a lock. */
    @Nullable
    public Vec3 gunLockPoint(float partialTick) {
        if (!this.hasGunLock()) return null;
        int id = this.entityData.get(LOCK_ENTITY);
        if (id >= 0 && this.level().getEntity(id) instanceof Entity target && !target.isRemoved()) {
            return target.getPosition(partialTick).add(0.0D, target.getBbHeight() * 0.5D, 0.0D);
        }
        Vector3fc point = this.entityData.get(LOCK_POINT);
        return new Vec3(point.x(), point.y(), point.z());
    }

    public void setGunLock(Vec3 point, int entityId) {
        this.entityData.set(LOCK_POINT, new Vector3f((float) point.x, (float) point.y, (float) point.z));
        this.entityData.set(LOCK_ENTITY, entityId);
        this.entityData.set(LOCKED, true);
    }

    public void clearGunLock() {
        if (this.hasGunLock()) {
            this.entityData.set(LOCKED, false);
            this.entityData.set(LOCK_ENTITY, -1);
        }
    }

    private void toggleGunLock(ServerPlayer gunner) {
        if (this.hasGunLock()) {
            this.clearGunLock();
            gunner.sendOverlayMessage(Component.literal("Lock released"));
            return;
        }
        Vec3 aim = this.freshAimPoint(gunner);
        if (aim == null || aim.equals(Vec3.ZERO)) {
            gunner.sendOverlayMessage(Component.literal("Zoom the sensor in to lock"));
            return;
        }
        boolean estimated = false;
        if (aim.distanceTo(this.worldPoint(SENSOR_EYE, 1.0F)) > LOCK_NO_HIT_RANGE) {
            // The client's sight only reaches its loaded chunks, and from the ring of the circle its centre is often
            // beyond them: put the point where the sight meets the ground at the aircraft's own terrain height, then
            // settle it on the real surface when that chunk loads (tickGunLock).
            aim = this.sightOnGround(gunner);
            if (aim == null) {
                gunner.sendOverlayMessage(Component.literal("Nothing under the sight to lock"));
                return;
            }
            estimated = true;
        }
        Entity target = null;
        double best = 2.25D;
        for (Entity entity : this.level().getEntities(this, new AABB(aim, aim).inflate(1.5D),
                e -> e.isPickable() && !e.isSpectator() && e.getRootVehicle() != this)) {
            double distance = entity.getBoundingBox().getCenter().distanceToSqr(aim);
            if (distance < best) {
                best = distance;
                target = entity;
            }
        }
        this.setGunLock(aim, target == null ? -1 : target.getId());
        this.lockEstimated = estimated && target == null;
        gunner.sendOverlayMessage(Component.literal(target == null ? "Locked on the ground" : "Locked on " + target.getName().getString()));
    }

    /** Where the gunner's sensor line of sight meets level ground at the terrain height under the aircraft, or null. */
    @Nullable
    private Vec3 sightOnGround(ServerPlayer gunner) {
        Vec3 eye = this.worldPoint(SENSOR_EYE, 1.0F);
        Vec3 look = Vec3.directionFromRotation(gunner.getXRot(), gunner.getYRot());
        double ground = this.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, this.getBlockX(), this.getBlockZ());
        if (look.y > -0.02D || eye.y <= ground) return null;
        Vec3 point = eye.add(look.scale((ground - eye.y) / look.y));
        return point.distanceTo(eye) > LOCK_MAX_RANGE ? null : point;
    }

    /** The movement keys slide the lock over the ground, screen-relative and faster further out. */
    private void nudgeGunLock(ServerPlayer gunner, VehicleInput input) {
        int forward = (input.forward() ? 1 : 0) - (input.backward() ? 1 : 0);
        int right = (input.right() ? 1 : 0) - (input.left() ? 1 : 0);
        if (forward == 0 && right == 0) return;
        Vec3 point = this.gunLockPoint(1.0F);
        if (point == null) return;
        double step = Math.max(0.25D, point.distanceTo(this.position()) * 0.0015D);
        double yaw = Math.toRadians(gunner.getYRot());
        double dx = (-Math.sin(yaw) * forward - Math.cos(yaw) * right) * step;
        double dz = (Math.cos(yaw) * forward - Math.sin(yaw) * right) * step;
        double x = point.x + dx;
        double z = point.z + dz;
        double y = point.y;
        BlockPos column = BlockPos.containing(x, y, z);
        if (this.level().hasChunkAt(column)) {
            y = this.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column.getX(), column.getZ());
        }
        this.setGunLock(new Vec3(x, y, z), -1);
        this.lockEstimated = false;
    }

    private boolean lockEstimated;

    private void tickGunLock() {
        if (!this.hasGunLock()) return;
        Player gunner = this.gunner();
        int id = this.entityData.get(LOCK_ENTITY);
        if (id >= 0) {
            Entity target = this.level().getEntity(id);
            if (target == null || target.isRemoved()) {
                Vector3fc last = this.entityData.get(LOCK_POINT);
                this.setGunLock(new Vec3(last.x(), last.y(), last.z()), -1);
            } else {
                Vec3 centre = target.getBoundingBox().getCenter();
                this.entityData.set(LOCK_POINT, new Vector3f((float) centre.x, (float) centre.y, (float) centre.z));
            }
        }
        Vec3 point = this.gunLockPoint(1.0F);
        if (this.lockEstimated && point != null && this.level().hasChunkAt(BlockPos.containing(point))) {
            this.lockEstimated = false;
            point = new Vec3(point.x, this.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    Mth.floor(point.x), Mth.floor(point.z)), point.z);
            this.setGunLock(point, -1);
        }
        if (gunner == null || point == null || point.distanceTo(this.position()) > LOCK_MAX_RANGE) {
            this.clearGunLock();
            if (gunner instanceof ServerPlayer player) player.sendOverlayMessage(Component.literal("Lock lost"));
        }
    }

    // The gunner's view (client).

    /** Set by the client each tick: the local gunner holds the sensor zoom. */
    public static void setClientSensorZoom(boolean zoomed) {
        clientSensorZoom = zoomed;
    }

    private boolean isLocalGunnerView(Entity passenger) {
        return this.level().isClientSide() && passenger instanceof Player && this.getSeatIndex(passenger) == GUNNER_SEAT;
    }

    /** The gunner's unzoomed eye (data coordinates), stepping smoothly to the selected gun. */
    public Vec3 gunnerEye(float partialTick) {
        int station = this.selectedStation();
        double now = this.tickCount + partialTick;
        if (this.eyeStation != station) {
            boolean first = this.eyeStation < 0;
            this.eyeFrom = first ? eye(station) : this.eyeBetween(now);
            this.eyeStation = station;
            this.eyeStart = first ? now - EYE_MOVE_TICKS : now;
        }
        return this.eyeBetween(now);
    }

    private Vec3 eyeBetween(double now) {
        double t = Mth.clamp((now - this.eyeStart) / EYE_MOVE_TICKS, 0.0D, 1.0D);
        double eased = t * t * (3.0D - 2.0D * t);
        return this.eyeFrom.lerp(eye(this.eyeStation), eased);
    }

    @Override
    public Vec3 cameraPositionFor(Entity passenger, float partialTick) {
        if (!this.isLocalGunnerView(passenger)) {
            return super.cameraPositionFor(passenger, partialTick);
        }
        Vec3 eye = this.gunnerEye(partialTick);
        return this.worldPoint(clientSensorZoom ? SENSOR_EYE : eye, partialTick);
    }

    @Override
    public Vec3 cameraRotationFor(Entity passenger, float partialTick) {
        Vec3 lock = this.isLocalGunnerView(passenger) ? this.gunLockPoint(partialTick) : null;
        if (lock == null) {
            return super.cameraRotationFor(passenger, partialTick);
        }
        // Locked, the view stays on the point whatever the mouse does: the gunner's own view is held on it too, so
        // their aim and what the server sees of it follow the lock.
        Vec3 direction = lock.subtract(this.cameraPositionFor(passenger, partialTick));
        float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(direction.y, direction.horizontalDistance()));
        if (passenger instanceof LivingEntity living) {
            living.setYRot(yaw);
            living.yRotO = yaw;
            living.setXRot(pitch);
            living.xRotO = pitch;
            living.setYHeadRot(yaw);
            living.yHeadRotO = yaw;
        }
        return new Vec3(yaw, pitch, 0.0D);
    }
}
