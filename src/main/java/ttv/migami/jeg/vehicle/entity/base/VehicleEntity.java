package ttv.migami.jeg.vehicle.entity.base;

import ttv.migami.jeg.Config;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level.ExplosionInteraction;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4d;
import org.joml.Vector4d;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import com.geckolib.animatable.GeoEntity;
import com.geckolib.animatable.instance.AnimatableInstanceCache;
import com.geckolib.animatable.manager.AnimatableManager;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.object.PlayState;
import com.geckolib.animation.RawAnimation;
import com.geckolib.util.GeckoLibUtil;
import ttv.migami.jeg.network.NetworkHandler;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.outpost.OutpostReplacements;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.faction.GunnerFriendlyFireEvents;
import ttv.migami.jeg.gun.BallisticProtection;
import ttv.migami.jeg.gun.GunStats;
import ttv.migami.jeg.init.ModDamageTypes;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.init.ModParticleTypes;
import ttv.migami.jeg.network.MissileBlastPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.particles.ParticleTypes;
import ttv.migami.jeg.init.ModSounds;
import ttv.migami.jeg.item.RepairToolItem;
import ttv.migami.jeg.particle.CannonMuzzleFlareOption;
import ttv.migami.jeg.vehicle.block.entity.VehicleContainerBlockEntity;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.data.DefaultVehicleData;
import ttv.migami.jeg.vehicle.data.VehiclePartArmorProfile;
import ttv.migami.jeg.vehicle.data.VehicleData;
import ttv.migami.jeg.vehicle.data.VehicleDataManager;
import ttv.migami.jeg.vehicle.effect.SmokeFx;
import ttv.migami.jeg.vehicle.data.subdata.CameraPos;
import ttv.migami.jeg.vehicle.data.subdata.CollisionLevel;
import ttv.migami.jeg.vehicle.data.subdata.DismountInfo;
import ttv.migami.jeg.vehicle.data.subdata.EngineInfo;
import ttv.migami.jeg.vehicle.data.subdata.EngineType;
import ttv.migami.jeg.vehicle.data.subdata.OBBInfo;
import ttv.migami.jeg.vehicle.data.subdata.SeatInfo;
import ttv.migami.jeg.vehicle.data.subdata.SeekInfo;
import ttv.migami.jeg.vehicle.data.subdata.VehicleContainerType;
import ttv.migami.jeg.vehicle.data.subdata.VehicleWeaponInfo;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.menu.VehicleMenu;
import ttv.migami.jeg.vehicle.projectile.VehicleDecoyEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;
import ttv.migami.jeg.vehicle.util.VehicleSoundHelper;
import ttv.migami.jeg.vehicle.util.VehicleMissileProfile;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

public class VehicleEntity extends Entity implements MenuProvider, ExtendedMenuProvider<VehicleMenu.OpeningData>, GeoEntity {
    private static final double CLIENT_RESYNC_DISTANCE_SQR = 4.0D;
    private static final double CLIENT_RESYNC_HORIZONTAL_MOTION_DELTA_SQR = 0.16D;
    private static final float CLIENT_RESYNC_YAW_DELTA = 12.0F;
    private static final float CLIENT_RESYNC_PITCH_DELTA = 12.0F;
    /** Ticks of travel the predicting client may sit ahead of or behind the server along its flight path. */
    private static final double CLIENT_RESYNC_ALONG_TRACK_TICKS = 5.0D;
    private static final int MOVING_DRIVER_STATE_SYNC_INTERVAL = 2;
    private static final int UNMANNED_AIRBORNE_STATE_SYNC_INTERVAL = 1;
    private static final double VEHICLE_IDLE_FALL_SPEED_THRESHOLD = 1.0E-4D;
    private static final double VEHICLE_IDLE_SYNC_MOTION_THRESHOLD_SQR = 1.0E-4D;
    private static final double VEHICLE_IDLE_SYNC_Y_DELTA = 1.0E-3D;
    private static final float OTHER_VEHICLE_COLLISION_LENGTH_SCALE = 1.2F;
    /** Vehicle weapons reload in 0.64x the time of the same gun carried by hand. */
    private static final float VEHICLE_RELOAD_TIME_SCALE = 0.64F;
    /** Helicopter weapons reload another 30% faster on top of that (0.448x the hand-held time). */
    private static final float HELICOPTER_RELOAD_TIME_SCALE = 0.70F;
    private static final double BOAT_WATER_PROBE_BELOW = 0.2D;
    private static final double BOAT_WATER_PROBE_ABOVE = 0.35D;
    /**
     * How deep under the hull water still counts as afloat for the engine and drag. Deeper than the buoyancy probe: a hull
     * on the plane rides up and leaves that one, and the speedboat used to fall back to its crawl ashore every time.
     */
    private static final double BOAT_AFLOAT_PROBE_BELOW = 1.0D;
    private static final int BOAT_WATERBORNE_MEMORY_TICKS = 8;
    /** Ashore a boat only crawls (to reach the water from where it was built, or back off a beach): this share of top speed. */
    private static final double BOAT_LAND_SPEED_SHARE = 0.2D;
    /** Ticks a beaching run may climb the shore. */
    private static final int BOAT_BEACHING_TICKS = 12;
    private static final int DISMOUNT_LERP_SUPPRESSION_TICKS = 20;
    private static final int DISMOUNT_FOLLOWUP_SYNC_TICKS = 40;
    private static final double OBB_ENTITY_COLLISION_EPSILON = 1.0E-4D;
    private static final Set<String> RADAR_WARNING_VEHICLES = Set.of("lav150", "lav25", "lavad", "bmp2", "ah6", "mi28", "speedboat");

    private static final EntityDataAccessor<String> DATA_VEHICLE_ID = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Float> DATA_HEALTH = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> DATA_ENERGY = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_RIFLE_AMMO = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_SELECTED_WEAPON = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_SELECTED_WEAPONS_BY_SEAT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.STRING);
    /** The game tick the left (or only) door set last started opening, for every side to pose and collide alike. */
    private static final EntityDataAccessor<Integer> DATA_DOORS_LEFT_AT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    /** As {@link #DATA_DOORS_LEFT_AT}, for the right cab door of the pickups. */
    private static final EntityDataAccessor<Integer> DATA_DOORS_RIGHT_AT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_WEAPON_AMMO_BY_SLOT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_WEAPON_RESERVE_AMMO_BY_SLOT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.STRING);
    // Five reserved yftm.38 wire slots. Keep the order, serializers and defaults for later vehicle and subclass IDs.
    private static final EntityDataAccessor<Integer> DATA_SELECTED_WEAPON_AMMO = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_SELECTED_WEAPON_RESERVE_AMMO = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_SELECTED_WEAPON_RELOADING = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_SELECTED_WEAPON_RELOAD_TICKS = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_RELOADING_WEAPON = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    /** Reload ticks left on every weapon slot, comma separated: each weapon reloads on its own. */
    private static final EntityDataAccessor<String> DATA_WEAPON_RELOAD_TICKS_BY_SLOT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_FLARE_AMMO = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    /** WRECK_NONE, or how far a destroyed aircraft has got: going down, then a burning hulk. */
    private static final EntityDataAccessor<Integer> DATA_WRECK = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    public static final int WRECK_NONE = 0;
    /** Destroyed: falling out of the sky spinning and burning, or cooking off on the ground, until it blows up. */
    public static final int WRECK_GOING_DOWN = 1;
    /** Blown up: a charred hulk burning where it came down, until it breaks apart. */
    public static final int WRECK_BURNING = 2;
    private static final String TAG_WRECK = "Wreck";
    private static final String TAG_WRECK_TICKS = "WreckTicks";
    /** A helicopter killed on the ground smokes and sparks this long before it goes up. */
    private static final int WRECK_COOK_OFF_TICKS = 30;
    /** One still falling after this long (over the void, say) blows up in the air. */
    private static final int WRECK_MAX_FALL_TICKS = 240;
    /** How long the burning hulk stays before it breaks apart. */
    private static final int WRECK_BURN_TICKS = 200;
    private static final double WRECK_GRAVITY = 0.06D;
    private static final double WRECK_MAX_FALL_SPEED = 1.6D;
    /** The tail spins faster and faster as it goes down, to this many degrees a tick. */
    private static final float WRECK_MAX_SPIN = 20.0F;
    private static final double WRECK_BLAST_VISIBLE_RANGE = 1024.0D;
    private static final EntityDataAccessor<Integer> DATA_DECOY_COOLDOWN = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_MISSILE_LOCKED = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_MISSILE_LOCK_TARGET = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<org.joml.Vector3fc> DATA_SCOPE_SEEK_POINT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.VECTOR3);
    /** The seek lock's long-range contact (EnemyContacts), -1 for none: a lock on a vehicle the server has not loaded. */
    private static final EntityDataAccessor<Integer> DATA_MISSILE_LOCK_CONTACT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    /** The Mavericks' hold-fire lock: ticks built so far, the entity it is on (-1: a point), and that point (y below -1e8: none). */
    private static final EntityDataAccessor<Integer> DATA_HOLD_LOCK_PROGRESS = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_HOLD_LOCK_TARGET = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<org.joml.Vector3fc> DATA_HOLD_LOCK_POINT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<String> DATA_WARNING_MESSAGE = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_WARNING_UNTIL_TICK = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_LEFT_WHEEL_DAMAGED = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DATA_RIGHT_WHEEL_DAMAGED = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DATA_ENGINE_DAMAGED = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DATA_SUB_ENGINE_DAMAGED = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_PART_STAGES = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_TURRET_DAMAGED = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    /** The driver is braking: the brake held, or the throttle against the way the hull is moving (heard by every client). */
    private static final EntityDataAccessor<Boolean> DATA_DRIVER_BRAKING = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    /** A ground vehicle's engine is running (synced: a client may not be sent the crew of a vehicle it can still hear). */
    private static final EntityDataAccessor<Boolean> DATA_GROUND_ENGINE = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_GROUND_STARTUP = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_TURRET_YAW = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_TURRET_PITCH = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_PROPELLER_ROT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_PROPELLER_SPEED = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> DATA_HELICOPTER_STARTUP = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Float> DATA_ROLL = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> DATA_WEAPON_FIRING = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Float> DATA_ROTARY_GUN_SPIN = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> DATA_ROTARY_GUN_REQUESTED = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_ACTIVE_FIRE_WEAPON = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    /** The dye the vehicle is painted with (DyeColor id), or -1 for its factory finish. */
    private static final EntityDataAccessor<Integer> DATA_PAINT = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    /** A jet's throttle lever (0..1) and landing gear (0 up, 1 down); its engine spool rides on DATA_PROPELLER_SPEED. */
    private static final EntityDataAccessor<Float> DATA_JET_THROTTLE = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_JET_GEAR = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_JET_SPEED_BRAKE = SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);
    private static final Identifier RIFLE_AMMO = Reference.id("rifle_ammo");
    private static final Identifier FLARE_AMMO = Reference.id("flare");
    private static final int FLARE_DECOY_COOLDOWN_TICKS = 400;
    private static final int LAND_DECOY_COOLDOWN_TICKS = 500;
    private static final int FLARE_BURST_LAST_DELAY_TICKS = 48;
    private static final int FLARE_BURST_INTERVAL_TICKS = 6;
    private static final int REDSTONE_ENERGY_VALUE = 20;
    private static final int ENERGY_RECHARGE_INTERVAL = 20;
    private static final int LOW_HEALTH_DECAY_INTERVAL = 40;
    private static final int VEHICLE_WARNING_DISPLAY_TICKS = 60;
    private static final int VEHICLE_WARNING_SOUND_INTERVAL_TICKS = 10;
    private static final int RAM_DAMAGE_COOLDOWN_TICKS = 10;
    private static final int AIRCRAFT_DISMOUNT_RAM_GRACE_TICKS = 15;
    private static final String TAG_VEHICLE_ID = "VehicleDataId";
    private static final String TAG_HEALTH = "Health";
    private static final String TAG_ENERGY = "Energy";
    private static final String TAG_ITEMS = "Items";
    private static final String TAG_REPAIR_COOLDOWN = "RepairCooldown";
    private static final String TAG_SELECTED_WEAPON = "SelectedWeapon";
    private static final String TAG_SELECTED_WEAPONS = "SelectedWeapons";
    private static final String TAG_LOADED_WEAPON_AMMO = "LoadedWeaponAmmo";
    private static final String TAG_LOADED_WEAPON_SLOT = "WeaponSlot";
    private static final String TAG_LOADED_WEAPON_COUNT = "LoadedAmmo";
    private static final String TAG_DECOY_COOLDOWN = "DecoyCooldown";
    private static final String TAG_SEAT_ASSIGNMENTS = "SeatAssignments";
    private static final String TAG_SEAT_PASSENGER = "Passenger";
    private static final String TAG_SEAT_INDEX = "Seat";
    private static final String TAG_LEFT_WHEEL_HEALTH = "LeftWheelHealth";
    private static final String TAG_RIGHT_WHEEL_HEALTH = "RightWheelHealth";
    private static final String TAG_ENGINE_HEALTH = "EngineHealth";
    /** A helicopter's engines were running when it was saved (so one saved in flight doesn't load with them off). */
    private static final String TAG_HELICOPTER_RUNNING = "HelicopterRunning";
    private static final String TAG_SUB_ENGINE_HEALTH = "SubEngineHealth";
    private static final String TAG_TURRET_HEALTH = "TurretHealth";
    private static final String TAG_PAINT = "Paint";
    private static final double TAIL_CAMERA_SIDE_OFFSET = 0.35D;
    private static final double TAIL_CAMERA_HEIGHT = 0.45D;
    private static final double TAIL_CAMERA_INSET = 0.5D;
    private static final float TAIL_CAMERA_DOWN_TILT = 7.0F;
    /**
     * A jet's third view: an action camera stuck on top of the left wing near its tip, looking forward and in across the
     * wing at the engines and cockpit, rigid on the airframe (it banks with it).
     */
    private static final double WING_CAMERA_INBOARD = 20.0D;
    private static final double WING_CAMERA_DOWN = 6.0D;
    /** How close to a vehicle or creature the targeting pod's crosshair has to be for a missile to lock it. */
    private static final double DESIGNATION_RADIUS = 7.0D;
    private static final String TAG_PERSISTENT_DATA = "PersistentData";
    private static final String GECKO_CONTROLLER = "Vehicle";
    private static final Map<String, String> VEHICLE_IDLE_ANIMATIONS = Map.ofEntries(
            Map.entry("lav150", "animation.lav_150.idle"),
            Map.entry("lav25", "animation.lav25.idle"),
            Map.entry("lavad", "animation.lavad.idle"),
            Map.entry("speedboat", "animation.speedboat.idle"),
            Map.entry("tom6", "animation.tom6.idle"),
            Map.entry("ac130", "animation.ac130.idle"),
            Map.entry("laser_tower", "animation.lt.idle"),
            Map.entry("waveforce_tower", "animation.waveforce_tower.idle"),
            // The base defences have only a rest pose; asking for "idle" logged an error every frame (10,000+ lines a
            // minute with a sentry in view).
            Map.entry("hpj11", "animation.hpj11.rest"),
            Map.entry("flak", "animation.hpj11.rest"),
            Map.entry("sentry", "animation.sentry.rest"),
            Map.entry("ch47", "animation.ch47.idle"),
            Map.entry("pickup", "animation.pickup.idle"),
            Map.entry("pickup_hmg", "animation.pickup_hmg.idle"),
            Map.entry("pickup_tow", "animation.pickup_tow.idle")
    );
    private static final float PART_MAX_HEALTH = 10.0F;
    private static final float REPAIR_KIT_HULL_REPAIR = 12.0F;
    private static final float REPAIR_KIT_PART_REPAIR = 5.0F;
    private static final float LOW_HEALTH_DECAY_THRESHOLD = 20.0F;
    private static final float LOW_HEALTH_DECAY_DAMAGE = 0.25F;
    private static final double RAM_DAMAGE_MIN_SPEED = 0.18D;
    private static final double VEHICLE_COLLISION_MIN_RELATIVE_SPEED = 0.25D;
    private static final int VEHICLE_IMPACT_DAMAGE_COOLDOWN_TICKS = 10;
    private static final double VEHICLE_HORIZONTAL_IMPACT_DAMAGE_THRESHOLD = 0.25D;
    private static final double VEHICLE_VERTICAL_IMPACT_DAMAGE_THRESHOLD = 0.45D;
    private static final double VEHICLE_HORIZONTAL_IMPACT_DAMAGE_LIGHT_END = 0.45D;
    private static final double VEHICLE_HORIZONTAL_IMPACT_LIGHT_DAMAGE_SCALE = 8.0D;
    private static final double VEHICLE_HORIZONTAL_IMPACT_HEAVY_DAMAGE_SCALE = 120.0D;
    private static final double VEHICLE_IMPACT_DAMAGE_MIN_MULTIPLIER = 0.25D;
    private static final double VEHICLE_IMPACT_MULTIPLIER_DROP_REFERENCE = 7.5D;
    private static final double VEHICLE_IMPACT_MULTIPLIER_HORIZONTAL_REFERENCE = 0.38D;
    private static final double VEHICLE_IMPACT_MULTIPLIER_VERTICAL_REFERENCE = 0.55D;
    private static final int LAND_VEHICLE_FALL_DAMAGE_AIRBORNE_TICKS = 14;
    private static final double LAND_VEHICLE_FALL_DAMAGE_MIN_VERTICAL_SPEED = 0.18D;
    private static final double VEHICLE_FALL_IMPACT_SAFE_DROP = 6.0D;
    private static final double VEHICLE_FALL_IMPACT_LIGHT_DROP_END = 10.0D;
    private static final double VEHICLE_FALL_IMPACT_LIGHT_DAMAGE_SCALE = 0.8D;
    private static final double VEHICLE_FALL_IMPACT_HEAVY_LINEAR_SCALE = 1.25D;
    private static final double VEHICLE_FALL_IMPACT_HEAVY_CURVE_SCALE = 0.5D;
    private static final double VEHICLE_FALL_IMPACT_SPEED_DAMAGE_SCALE = 7.5D;
    private static final double AIR_VEHICLE_CONTROLLED_FULL_DROP_SPEED = 1.2D;
    private static final double HELICOPTER_FATAL_IMPACT_SPEED = 1.2D;
    private static final double AIR_VEHICLE_UNCONTROLLED_IMPACT_DAMAGE_THRESHOLD = LAND_VEHICLE_FALL_DAMAGE_MIN_VERTICAL_SPEED;
    private static final double AIR_VEHICLE_UNCONTROLLED_FULL_DROP_SPEED = 0.35D;
    private static final double HELICOPTER_SAFE_DESCENT_SPEED = 0.35D;
    private static final double HELICOPTER_MAX_DESCENT_SPEED = 1.05D;
    private static final double HELICOPTER_FORCED_DESCENT_ACCELERATION = 0.035D * 0.70D;
    private static final double HELICOPTER_VERTICAL_IMPACT_MAX_DAMAGE_RATIO = 0.70D;
    private static final float HELICOPTER_DESCENT_ROTOR_SPEED = 0.035F;
    /** Rotor speed (hover is 0.085) above which a landed helicopter is still hot and restarts without a cold start. */
    private static final float HELICOPTER_HOT_RESTART_ROTOR_SPEED = 0.02F;
    /** Height above ground (blocks) past which a helicopter counts as airborne for a hot restart, not merely bouncing on its skids. */
    private static final double HELICOPTER_HOT_RESTART_ALTITUDE = 1.0D;
    private static final double HELICOPTER_DANGEROUS_DESCENT_WARNING_MIN_ALTITUDE = 8.0D;
    // Below this horizontal speed a fast descent is dangerous; with forward airspeed it is a normal descent.
    private static final double HELICOPTER_LOW_AIRSPEED_THRESHOLD = 0.2D;
    private static final double HELICOPTER_FORCED_DESCENT_WARNING_MIN_ALTITUDE = 3.0D;
    private static final double HELICOPTER_FORCED_DESCENT_WARNING_SINK_SPEED = 0.08D;
    // Tracked vehicles: minimum turn rate (degrees per tick per unit of steering), about 40 degrees a second on the spot.
    private static final double TRACK_PIVOT_TURN_RATE = 6.0D;
    private static final float PART_EFFECT_FLOOR = 0.3F;
    private static final float PART_PULL_LIMIT = 0.45F;
    /** A pull of 1 steers this share of a full steering input each tick. */
    private static final double PART_PULL_STEER = 0.4D;
    private static final double TRACK_PIVOT_POWER_THRESHOLD = 0.05D;
    // Player pilots fly on demand: holding ascend/descend sets a vertical speed, releasing holds altitude.
    private static final double HELICOPTER_CLIMB_SPEED = 0.5D;
    private static final double HELICOPTER_COMMANDED_DESCENT_SPEED = 0.55D;
    /** Fastest the hull may rise: a full climb plus the balloon of a flare at speed (WEIGHTY_FLARE_BALLOON). */
    private static final double HELICOPTER_MAX_RISE_SPEED = HELICOPTER_CLIMB_SPEED + 0.15D;
    /**
     * Sink rate (with little airspeed) past which the pilot is warned. Above any commanded descent, so holding descend is
     * never flagged; this is for the helicopter dropping faster than the pilot asked (rolled over, rotor unloaded).
     */
    private static final double HELICOPTER_DANGEROUS_DESCENT_WARNING_SPEED = HELICOPTER_COMMANDED_DESCENT_SPEED + 0.1D;
    private static final double HELICOPTER_VERTICAL_RESPONSE = 0.2D;
    // Landing assist: below this height a commanded descent slows down so the skids touch down gently. Tall enough for
    // the heaviest airframe to bleed a full-speed descent off below HELICOPTER_SAFE_DESCENT_SPEED before it touches.
    private static final double HELICOPTER_LANDING_ASSIST_ALTITUDE = 15.0D;
    private static final double HELICOPTER_TOUCHDOWN_SPEED = 0.05D;
    private static final double HELICOPTER_HOVER_POWER = 0.085D;
    private static final double HELICOPTER_CLIMB_POWER = 0.105D;
    private static final double HELICOPTER_DESCENT_POWER = 0.06D;
    private static final double HELICOPTER_POWER_RESPONSE = 0.004D;
    /** A helicopter idling on the ground (idlesOnGround) shuts down once descend is held this long, after it has stood
     * {@link #GROUND_SHUTDOWN_SETTLE_TICKS} on the ground. */
    public static final int GROUND_SHUTDOWN_HOLD_TICKS = 40;
    private static final int GROUND_SHUTDOWN_SETTLE_TICKS = 20;
    private static final double HELICOPTER_PLAYER_TURN_RESPONSE = 1.75D;
    // Player flight: WASD set a target velocity relative to the heading; no input settles back to a hover.
    private static final double HELICOPTER_STRAFE_SPEED_RATIO = 0.6D;
    private static final double HELICOPTER_PLAYER_SPEED_MULTIPLIER = 2.0D;
    private static final double HELICOPTER_ACCELERATION_RESPONSE = 0.06D;
    private static final double HELICOPTER_BRAKING_RESPONSE = 0.1D;
    /** How far the pilot can pitch the nose up to aim. */
    private static final float HELICOPTER_MAX_AIM_UP = 25.0F;
    /** How far the pilot can pitch the nose down to aim: deep enough to fire on targets close beneath the helicopter. */
    private static final float HELICOPTER_MAX_AIM_DOWN = 45.0F;
    /** The hull and cockpit camera never pitch further nose down than this (full aim plus forward tilt fits under it). */
    private static final float HELICOPTER_MAX_NOSE_DOWN = 60.0F;
    private static final float HELICOPTER_MAX_FORWARD_TILT = 15.0F;
    private static final float HELICOPTER_MAX_BANK = 30.0F;
    private static final float HELICOPTER_TURN_BANK = 1.5F;
    private static final float HELICOPTER_ATTITUDE_RESPONSE = 0.2F;
    // Weighted sway: a soft, lightly damped spring (~1.8 s period) that sideways acceleration kicks the opposite way.
    private static final float HELICOPTER_ROLL_SPRING = 0.03F;
    private static final float HELICOPTER_ROLL_DAMPING = 0.1F;
    private static final float HELICOPTER_SWAY_INERTIA = 0.7F;
    private static final float HELICOPTER_STRAFE_BANK = 0.6F;
    private static final float HELICOPTER_MAX_SWAY = 35.0F;
    private static final float HELICOPTER_DANGEROUS_DESCENT_WARNING_VOLUME = 14.0F;
    // Weighty flight (Config: vehicle.helicopter.weightyFlight). The stick tilts the hull, the tilted rotor is what pushes
    // the helicopter along, and drag sets the top speed, so speed builds and bleeds off with momentum. Each helicopter's
    // engine.player_weight slows the tilt, speed and climb response (1 = light scout).
    private static final float WEIGHTY_MAX_PITCH = 20.0F;
    // Letting go flares the nose up against the remaining speed; S while still moving forward is a hard flare.
    private static final float WEIGHTY_FLARE_PITCH = 16.0F;
    private static final float WEIGHTY_HARD_FLARE_PITCH = 28.0F;
    private static final float WEIGHTY_LEVEL_ROLL = 7.0F;
    // Lightly damped, so the hull rocks past level after a flare or a hard start before it settles.
    private static final double WEIGHTY_TILT_SPRING = 0.07D;
    private static final double WEIGHTY_TILT_DAMPING = 0.26D;
    // Ticks for a light helicopter to reach ~63% of a new speed once fully tilted.
    private static final double WEIGHTY_SPEED_TIME_TICKS = 40.0D;
    // How much of the tilt's push actually works against the current motion. The hull leans back as far as it looks right,
    // but a few tonnes at speed do not stop for a lean: hands off it mostly coasts, and even hard on the brake takes seconds.
    private static final double WEIGHTY_COAST_BRAKE_SHARE = 0.12D;
    private static final double WEIGHTY_HARD_BRAKE_SHARE = 0.45D;
    private static final double WEIGHTY_STRAFE_BRAKE_SHARE = 0.55D;
    // Near a standstill with nothing commanded the rotor wash is what settles it, so it comes to a real hover at the end.
    private static final double WEIGHTY_HOVER_SETTLE_SPEED = 0.15D;
    private static final double WEIGHTY_HOVER_SETTLE = 0.96D;
    // The nose takes a moment to start swinging and keeps going for a moment after the mouse stops.
    private static final float WEIGHTY_YAW_RESPONSE = 0.3F;
    // Max share of the gap between the travel direction and the nose closed per tick at speed (scaled by turnGrip).
    private static final double WEIGHTY_MAX_TURN_GRIP = 0.06D;
    // Climb/descent: a speed target chased through a lagging rotor, so climbs carry on, stops dip and the hull bobs.
    private static final double WEIGHTY_VERTICAL_GAIN = 0.10D;
    private static final double WEIGHTY_LIFT_RESPONSE = 0.12D;
    // Sink in blocks per tick at full tilt and tiltSink = 1.
    private static final double WEIGHTY_MAX_TILT_SINK = 0.08D;
    // Climb in blocks per tick a full-speed flare trades the forward momentum for (per unit of nose-up tilt).
    private static final double WEIGHTY_FLARE_BALLOON = 0.15D;
    // Gravity the rotor holds up, in blocks per tick squared. The rotor can give up to 60% more than hover, is only
    // trimmed for tilts up to 35 degrees, and is unloaded to a quarter while the helicopter is upside down.
    private static final double WEIGHTY_GRAVITY = 0.035D;
    private static final double WEIGHTY_MAX_EXTRA_LIFT = 0.5D;
    private static final double WEIGHTY_TRIM_LIMIT_COS = Math.cos(Math.toRadians(35.0D));
    private static final double WEIGHTY_INVERTED_THRUST = 0.25D;
    // Pilot-driven rolls (double-tap and hold A/D): roll acceleration and top roll rate in degrees per tick, divided by
    // weight. Past an ordinary bank the hull is the pilot's: let go and the spin bleeds off while the rotor slowly rights
    // it the short way round.
    private static final float WEIGHTY_ROLL_ACCELERATION = 2.5F;
    private static final float WEIGHTY_MAX_ROLL_RATE = 18.0F;
    private static final float WEIGHTY_FREE_ROLL_ANGLE = 45.0F;
    private static final float WEIGHTY_ROLL_SPIN_DAMPING = 0.22F;
    private static final float WEIGHTY_ROLL_RIGHTING = 0.006F;
    private static final float WEIGHTY_AIM_RESPONSE = 0.35F;
    // What the flare shows. The thrust tilt can pull far back to brake, but the hull only leans back gently towards this
    // many degrees and takes its time getting there, so stopping does not throw it (and everything riding it) backwards.
    private static final float WEIGHTY_HULL_MAX_NOSE_UP = 10.0F;
    private static final float WEIGHTY_HULL_TILT_RESPONSE = 0.14F;
    // The camera and the pilot's aim take this share of the hull's tilt, eased in slowly on top of the mouse aim.
    private static final float WEIGHTY_CAMERA_TILT_SHARE = 0.2F;
    private static final float WEIGHTY_CAMERA_TILT_RESPONSE = 0.08F;
    private static final float HELICOPTER_CAMERA_FOLLOW_RESPONSE = 0.2F;
    private static final float WEIGHTY_VISUAL_ROLL_SPRING = 0.06F;
    private static final float WEIGHTY_VISUAL_ROLL_DAMPING = 0.34F;
    private static final float WEIGHTY_SWAY_INERTIA = 0.22F;
    // A strafe shows more lean than the thrust that drives it, so the hull visibly hauls itself over; speed is unaffected.
    private static final float WEIGHTY_STRAFE_BANK_GAIN = 2.2F;
    // Stays under the sway limit, where the camera would start turning with the hull.
    private static final float WEIGHTY_MAX_BANK = 34.0F;
    private static final double LAND_VEHICLE_BODY_IMPACT_MIN_SPEED = 0.22D;
    private static final double LAND_VEHICLE_BODY_IMPACT_MAX_MOVED_RATIO = 0.75D;
    private static final double LAND_VEHICLE_BODY_IMPACT_PROBE_DISTANCE = 0.65D;
    private static final double AI_HELICOPTER_SPAWN_ENGINE_POWER = 0.095D;
    private static final double AI_HELICOPTER_SPAWN_UPWARD_SPEED = 0.16D;
    private static final float AI_HELICOPTER_SPAWN_ROTOR_SPEED = 0.09F;
    private static final double VEHICLE_ENTITY_COLLISION_SEARCH_EXPANSION = 0.45D;
    private static final double VEHICLE_EXPLOSION_KNOCKBACK_REFERENCE_MASS = 16.0D;
    private static final double VEHICLE_EXPLOSION_KNOCKBACK_MIN_SCALE = 0.04D;
    private static final double VEHICLE_EXPLOSION_KNOCKBACK_MAX_SCALE = 0.22D;
    private static final float VEHICLE_COLLISION_SELF_DAMAGE_MULTIPLIER = 0.65F;
    /** The vehicle's own bumps and hard landings only reach open-seat passengers once they cost this share of its health. */
    private static final float SELF_STRIKE_PASSENGER_LEAK_MIN_RATIO = 0.25F;
    // The ceiling sits this far above the top of the world, so nothing that can be built or generated is out of reach.
    private static final double HELICOPTER_CEILING_ABOVE_WORLD = 64.0D;
    private static final double HELICOPTER_ALTITUDE_SOFT_ZONE = 12.0D;
    private static final int AIM_POINT_MAX_AGE_TICKS = 5;
    private static final double AIM_POINT_MIN_DISTANCE_SQR = 16.0D;
    private static final double AIM_POINT_MAX_OFF_VIEW_COS = Math.cos(Math.toRadians(20.0D));
    private static final float HELICOPTER_GUN_DAMAGE_MULTIPLIER = 1.8F;
    private static final double HELICOPTER_GUN_DISPERSION_DEGREES = 0.4D;
    // Enough to see the ground coming for the landing assist and descent warnings; further away it no longer matters.
    private static final double HELICOPTER_GROUND_PROBE_DISTANCE = 64.0D;
    private static final double AIRCRAFT_IDLE_DESCENT_ACCELERATION = 0.03D;
    private static final double AIRCRAFT_FORCED_DESCENT_ACCELERATION = HELICOPTER_FORCED_DESCENT_ACCELERATION;
    private static final double AIRCRAFT_MAX_DESCENT_SPEED = HELICOPTER_MAX_DESCENT_SPEED;
    private static final float HELICOPTER_ROTOR_GROUND_DAMAGE = 1.0F;
    private static final float HELICOPTER_ROTOR_DAMAGE_MIN_SPEED = 0.02F;
    private static final double HELICOPTER_ROTOR_CONTACT_SAMPLE_RADIUS = 0.55D;
    /**
     * The blades are thin: a sample only reaches this far above and below the rotor plane. The full sample radius used to
     * count a wall top half a block under the blades as a strike, chipping helicopters lifting off beside buildings.
     */
    private static final double HELICOPTER_ROTOR_CONTACT_SAMPLE_HALF_HEIGHT = 0.2D;
    private static final double DEFAULT_SEEK_RANGE = 64.0D;
    private static final double DEFAULT_SEEK_MIN_DOT = 0.985D;
    private static final double GRAVITY = 0.08D;
    /** Share of the gap to the jet's attitude the chase camera closes each tick. */
    private static final double JET_CHASE_CAMERA_FOLLOW = 0.35D;
    /** The A-10 model's wheel radius, in blocks. */
    private static final double JET_WHEEL_RADIUS = 0.11D;

    private final SimpleContainer inventory = new SimpleContainer(VehicleMenu.MAX_VEHICLE_SLOT_COUNT) {
        @Override
        public void setChanged() {
            super.setChanged();
            VehicleEntity.this.ammoStateDirty = true;
        }
    };
    /**
     * The per-tick ammo sync's safety net (tick()) runs every tick only while someone is aboard or a reload runs; a
     * parked, crewless vehicle recomputes when its hold changed and otherwise every {@link #AMMO_SAFETY_SYNC_TICKS}
     * (the events that fire, reload, load and unload sync at once on their own).
     */
    private boolean ammoStateDirty = true;
    private int ammoStateSyncTick = -100;
    private static final int AMMO_SAFETY_SYNC_TICKS = 20;
    private final AnimatableInstanceCache geckoCache = GeckoLibUtil.createInstanceCache(this);
    private final CompoundTag persistentData = new CompoundTag();
    private final Map<UUID, Integer> seatAssignments = new HashMap<>();
    /** Ground idle (idlesOnGround): ticks on the ground running, and ticks descend has been held there. */
    private int groundTicks, groundShutdownTicks;
    /** How far above a player's feet they sit when riding; seat heights are set for this. */
    private static final double PLAYER_VEHICLE_ATTACHMENT_Y = net.minecraft.world.entity.EntityType.PLAYER.getDimensions().attachments()
            .get(net.minecraft.world.entity.EntityAttachment.VEHICLE, 0, 0.0F).y;
    /** A standing player's height: no rider's head in a cab seat comes higher than a player's would. */
    private static final double PLAYER_HEIGHT = net.minecraft.world.entity.EntityType.PLAYER.getDimensions().height();
    /** The player whose right-click Carry On just used to put a carried mob aboard, and the game tick it happened. */
    @Nullable
    private UUID carryOnPlacer;
    private long carryOnPlacementTime = Long.MIN_VALUE;
    private final Map<UUID, Integer> recentDismountSeatAssignments = new HashMap<>();
    private final Map<UUID, Integer> aircraftDismountRamGrace = new HashMap<>();
    private final Set<UUID> preservedSeatAssignments = new HashSet<>();
    private final Map<Integer, Integer> loadedAmmoByWeaponSlot = new HashMap<>();
    private final Map<Integer, Integer> selectedWeaponSlotBySeat = new HashMap<>();
    private final Map<Integer, AiWeaponControl> aiWeaponControlBySeat = new HashMap<>();
    private final Map<Integer, Integer> aiFireCooldownByWeaponSlot = new HashMap<>();
    private VehicleInput input = VehicleInput.EMPTY;
    private int repairCooldown;
    /** Fire delay left on each weapon slot for the crew: switching weapons never waits out the last one's delay. */
    private final Map<Integer, Integer> fireCooldownByWeaponSlot = new HashMap<>();
    /** With {@link #independentSeatTriggers}: each armed seat whose player holds fire now, to that player's entity id. */
    private final Map<Integer, Integer> seatTriggerHolders = new HashMap<>();
    /** Reload ticks left on each weapon slot. A weapon keeps reloading while another one is selected and fired. */
    private final Map<Integer, Integer> reloadTicksByWeaponSlot = new HashMap<>();
    private int decoyCooldown;
    private int energyRechargeTick;
    private int ramDamageCooldown;
    private int unsupportedVehicleTicks;
    private int lastVehicleImpactSoundTick = Integer.MIN_VALUE;
    private double airborneStartY = Double.NaN;
    private double airborneMaxY = Double.NaN;
    private int weaponControllerId = -1;
    private boolean weaponFireInput;
    private float rotaryGunAngle;
    private float rotaryGunAngleO;

    public static final int ROTARY_GUN_SPOOL_TICKS = 30;
    public static final int ROTARY_GUN_STOP_TICKS = 45;
    private int seekControllerId = -1;
    private boolean seekInput;
    private boolean groundSeekPressed;
    private Vec3 groundSeekPoint;
    private VehicleWeaponInfo groundSeekWeapon;
    private int pendingFlareBurstTicks = -1;
    /** Shots fired by twin (mirrored) guns, to alternate barrels; and whether the shot being fired uses the mirror one. */
    private int twinGunShots;
    private boolean mirroredShot;
    private double wheelSteering;
    private double enginePower;
    private double lastTickSpeed;
    private double lastTickHorizontalSpeed;
    private double lastTickVerticalSpeed;
    private String lastVehicleWarningSoundKey = "";
    private int lastVehicleWarningSoundTick = Integer.MIN_VALUE;
    private int boatWaterborneTicks;
    /** Ticks left of a beaching run (the hull may climb onto the shore it ran at). */
    private int boatBeachingTicks;
    /** The top of the shore a beaching run is climbing onto (world y). */
    private double boatBeachTop;
    /** Whether the hull is on the plane (server and the driver's client). */
    private boolean boatPlaning;
    /** Client: the bow's rise in degrees as every client sees it from the hull's speed, and the propeller and rudder. */
    private float boatBowRise;
    private float boatBowRiseO;
    private float boatPropellerAngle;
    private float boatPropellerAngleO;
    private float boatRudder;
    private float boatRudderO;
    private float turretYawO;
    private float turretPitchO;
    private float propellerRotO;
    private float rollO;
    // Roll predicted locally for the pilot; the synced DATA_ROLL lags behind it and would jitter the chase camera.
    private float predictedRoll;
    private boolean hasPredictedRoll;
    private int holdTick;
    private int holdPowerTick;
    private boolean engineStart;
    private boolean engineStartOver;
    private Vec3 preExplosionKnockbackVelocity;
    private int preExplosionKnockbackTick = -1;
    private float destroyRot;
    /** Ticks into the current wreck stage (going down, then burning). */
    private int wreckTicks;
    /** Destroyed while already on the ground: cooks off in place instead of falling. */
    private boolean wreckStartedGrounded;
    private float pilotAimPitch;
    private int dismountLerpSuppressionTicks;
    @Nullable
    private SyncedStateInterpolation syncedStateInterpolation;
    private int lastSyncedStateTick = -1000;
    private UUID recentDismountSyncPlayerId;
    private int recentDismountSyncTicks;
    private Map<String, Float> partWear;
    private int handlingMask;
    private float[] handlingFactors;
    private float handlingPull;
    private int smokeCursor;
    private int lastBroken;
    private float leftWheelHealth = PART_MAX_HEALTH;
    private float rightWheelHealth = PART_MAX_HEALTH;
    private float engineHealth = PART_MAX_HEALTH;
    private float subEngineHealth = PART_MAX_HEALTH;
    private float rollVelocity;
    private double swayStrafeSpeed;
    /** On a client: whether it was predicting this vehicle's movement last tick (seedHelicopterPrediction on taking over). */
    private boolean clientPredicting;
    /** On the server: the player who held a helicopter's controls last tick (a change starts a takeover, seedHelicopterAttitude). */
    @Nullable
    private UUID helicopterPilotId;
    /** On a client: the attitude the server seeded the new pilot's flight from (beginHelicopterTakeover), until it is used. */
    private float takeoverPitch;
    private float takeoverRoll;
    private int takeoverUntil = -1;
    /** Test hook: server states applied to this predicting client as corrections (HelicopterReboardClientGameTest). */
    private int predictionCorrections;
    private float heliTiltPitch;
    private float heliTiltPitchVelocity;
    private float heliTiltRoll;
    private float heliTiltRollVelocity;
    private double heliLift;
    // Hull tilt as shown (the thrust tilt with the flare softened), the mouse aim as shown, and the camera's share of the tilt.
    private final Map<UUID, AimPoint> passengerAimPoints = new HashMap<>();
    private float heliYawRate;
    private float heliShownTilt;
    private float heliShownAim;
    private float heliCameraTilt;
    private boolean heliCameraFromTilt;
    private float heliCameraPitch;
    private float heliCameraPitchO;
    // True while the pilot is rolling the hull by hand or it is still past an ordinary bank.
    private boolean manualRolling;
    private float turretHealth = PART_MAX_HEALTH;
    private final JetFlight jetFlight = new JetFlight(this);
    /** Client side: the jet's engine fans and gear as drawn, eased between ticks. */
    private float jetFanRot;
    private float jetFanRotO;
    private float jetFanRate;
    private float jetGearShown = 1.0F;
    private float jetGearShownO = 1.0F;
    private float jetSpeedBrakeShown;
    private float jetSpeedBrakeShownO;
    /** Client side: the GAU-8's barrels (0 still, 1 firing speed) and their angle, and last tick's movement. */
    private float jetGunSpin;
    /** Client side: the wheels' roll angle in degrees. */
    private float jetWheelRot;
    private float jetWheelRotO;
    private float jetGunAngle;
    private float jetGunAngleO;
    private Vec3 jetLastMove = Vec3.ZERO;
    /** Client side: the third-person chase camera's orientation, lagging the jet's a little so it has some weight. */
    @Nullable
    private org.joml.Quaterniond jetChaseRotation;
    @Nullable
    private org.joml.Quaterniond jetChaseRotationO;
    /** Client side, for other players' jets: where the last state packet put it, and how many ticks are left to get there. */
    private Vec3 jetObservedTarget;
    private org.joml.Quaterniond jetObservedRotation;
    private int jetObservedSteps;
    private float jetObservedRoll;
    private boolean jetObserved;

    private record AimPoint(Vec3 point, int tick) {}

    private record BlockCollisionBounds(double centerX, double minY, double maxY, double centerZ, double halfWidth, double halfLength) {}

    private record LocalBounds(double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {}

    private record ObbCollisionCorrection(Vec3 movement, double depth) {}

    private record AiWeaponControl(int entityId, boolean fire, boolean seek) {}

    public VehicleEntity(EntityType<? extends VehicleEntity> type, Level level) {
        super(type, level);
        this.blocksBuilding = true;
    }

    public CompoundTag getPersistentData() {
        return this.persistentData;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(
                GECKO_CONTROLLER,
                0,
                state -> {
                    state.setAndContinue(RawAnimation.begin().thenLoop(this.idleAnimationName()));
                    return PlayState.CONTINUE;
                }
        ));
    }

    @Override
    protected AABB makeBoundingBox(Vec3 position) {
        if (this.usesHullBlockCollisionBox()) {
            // Helicopter part boxes include the tail boom and stub wings, so their rotated envelope is several times
            // the airframe; keep the block/pick box at the hull-sized entity dimensions instead.
            return super.makeBoundingBox(position);
        }
        AABB envelope = this.obbEnvelopeBox(position);
        if (envelope != null) {
            return envelope;
        }
        double scale = this.collisionLengthScale();
        double offsetZ = this.collisionCenterOffsetZ();
        if (Math.abs(scale - 1.0D) < 1.0E-6D && Math.abs(offsetZ) < 1.0E-6D) {
            return super.makeBoundingBox(position);
        }
        var dimensions = super.getDimensions(this.getPose());
        double halfWidth = dimensions.width() * 0.5D;
        double halfLength = halfWidth * scale;
        double yaw = Math.toRadians(this.getYRot());
        double absSin = Math.abs(Math.sin(yaw));
        double absCos = Math.abs(Math.cos(yaw));
        double extentX = halfWidth * absCos + halfLength * absSin;
        double extentZ = halfWidth * absSin + halfLength * absCos;
        Vec3 offset = this.rotateLocalOffset(0.0D, 0.0D, offsetZ, 1.0F);
        double centerX = position.x + offset.x;
        double centerZ = position.z + offset.z;
        return new AABB(centerX - extentX, position.y, centerZ - extentZ, centerX + extentX, position.y + dimensions.height(), centerZ + extentZ);
    }

    @Nullable
    private AABB obbEnvelopeBox(Vec3 position) {
        BlockCollisionBounds bounds = this.blockCollisionBounds();
        if (bounds == null) {
            return null;
        }
        double yaw = Math.toRadians(this.getYRot());
        double absSin = Math.abs(Math.sin(yaw));
        double absCos = Math.abs(Math.cos(yaw));
        double extentX = bounds.halfWidth() * absCos + bounds.halfLength() * absSin;
        double extentZ = bounds.halfWidth() * absSin + bounds.halfLength() * absCos;
        Vec3 offset = this.rotateLocalOffset(bounds.centerX(), 0.0D, bounds.centerZ(), 1.0F);
        double centerX = position.x + offset.x;
        double centerZ = position.z + offset.z;
        return new AABB(centerX - extentX, position.y + bounds.minY(), centerZ - extentZ, centerX + extentX, position.y + bounds.maxY(), centerZ + extentZ);
    }

    /** Box covering every part, for entity-collision searches and render culling. */
    public AABB partBounds() {
        double x = this.getX();
        double y = this.getY();
        double z = this.getZ();
        float yaw = this.getYRot();
        float tYaw = this.turretYaw();
        float tPitch = this.turretPitch();
        AABB bb = this.getBoundingBox();
        VehicleData data = this.vehicleData();
        int stateKey = this.boundsStateKey();
        if (this.cachedPartBounds != null
                && this.cachedPartBoundsBb == bb
                && this.cachedPartBoundsData == data
                && this.cachedPartBoundsStateKey == stateKey
                && this.cachedPartBoundsX == x
                && this.cachedPartBoundsY == y
                && this.cachedPartBoundsZ == z
                && this.cachedPartBoundsYaw == yaw
                && this.cachedPartBoundsTurretYaw == tYaw
                && this.cachedPartBoundsTurretPitch == tPitch) {
            return this.cachedPartBounds;
        }
        AABB envelope = this.obbEnvelopeBox(this.position());
        AABB result = envelope == null ? bb : bb.minmax(envelope);
        this.cachedPartBounds = result;
        this.cachedPartBoundsBb = bb;
        this.cachedPartBoundsData = data;
        this.cachedPartBoundsStateKey = stateKey;
        this.cachedPartBoundsX = x;
        this.cachedPartBoundsY = y;
        this.cachedPartBoundsZ = z;
        this.cachedPartBoundsYaw = yaw;
        this.cachedPartBoundsTurretYaw = tYaw;
        this.cachedPartBoundsTurretPitch = tPitch;
        return result;
    }

    /** Extra state key for caching {@link #partBounds()}; override when {@link #envelopeBoxes()} varies with state. */
    protected int boundsStateKey() {
        return 0;
    }

    @Nullable
    private AABB cachedPartBounds;
    @Nullable
    private AABB cachedPartBoundsBb;
    @Nullable
    private VehicleData cachedPartBoundsData;
    private int cachedPartBoundsStateKey;
    private double cachedPartBoundsX;
    private double cachedPartBoundsY;
    private double cachedPartBoundsZ;
    private float cachedPartBoundsYaw;
    private float cachedPartBoundsTurretYaw;
    private float cachedPartBoundsTurretPitch;

    private boolean usesHullBlockCollisionBox() {
        // A jet's wings span eighteen blocks: its block box is the fuselage, and JetFlight checks the wingtips itself.
        return this.isAh6Vehicle() || this.isMi28Vehicle() || this.isJet();
    }

    @Override
    public void refreshDimensions() {
        super.refreshDimensions();
        this.updateVehicleBoundingBox();
    }

    void updateVehicleBoundingBox() {
        this.setBoundingBox(this.makeBoundingBox(this.position()));
    }

    /** The block-collision box the hull would have turned to {@code yaw}, where it stands now. */
    public AABB boundingBoxAtYaw(float yaw) {
        float previousYaw = this.getYRot();
        this.setYRot(yaw);
        AABB turned = this.makeBoundingBox(this.position());
        this.setYRot(previousYaw);
        return turned;
    }

    /** True when turning to {@code yaw} would be refused by {@link #setVehicleYawIfUnblocked} because of blocks. */
    public boolean turnBlockedByBlocks(float yaw) {
        return this.usesObbBlockCollisionBounds() && !this.intersectsBlockCollision(this.getBoundingBox())
                && this.intersectsBlockCollision(this.boundingBoxAtYaw(yaw));
    }

    protected boolean setVehicleYawIfUnblocked(float yaw) {
        if (!this.usesObbBlockCollisionBounds()) {
            this.setYRot(yaw);
            this.updateVehicleBoundingBox();
            return true;
        }
        float previousYaw = this.getYRot();
        AABB previousBox = this.getBoundingBox();
        boolean wasBlocked = this.intersectsBlockCollision(previousBox);
        this.setYRot(yaw);
        this.updateVehicleBoundingBox();
        if (!wasBlocked && this.intersectsBlockCollision(this.getBoundingBox())) {
            this.setYRot(previousYaw);
            this.setBoundingBox(previousBox);
            return false;
        }
        return true;
    }

    public float turnAiVehicleYawToward(float desiredYaw, float maxStep) {
        float yawDiff = Mth.wrapDegrees(desiredYaw - this.getYRot());
        if (Math.abs(yawDiff) < 0.001F) {
            return 0.0F;
        }
        float step = Mth.clamp(yawDiff, -Math.abs(maxStep), Math.abs(maxStep));
        if (this.setVehicleYawIfUnblocked(this.getYRot() + step)) {
            return Mth.wrapDegrees(desiredYaw - this.getYRot());
        }
        return yawDiff;
    }

    private float collisionLengthScale() {
        if (this.vehicleData().defaults().vehicleType() == VehicleType.BOAT && this.vehicleData().boat().collisionLengthScale() != 1.0F) {
            return this.vehicleData().boat().collisionLengthScale();
        }
        return OTHER_VEHICLE_COLLISION_LENGTH_SCALE;
    }

    @Nullable
    private BlockCollisionBounds blockCollisionBounds() {
        if (!this.usesObbBlockCollisionBounds()) {
            return null;
        }
        // Turret parts as they stand now, gun included: bullets find a vehicle by its entity box.
        var boxes = this.posedHullBoxes(this.envelopeBoxes(), true);
        if (boxes.isEmpty()) {
            return null;
        }
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (OBBInfo.Box box : boxes) {
            minX = Math.min(minX, box.x() - box.halfWidth());
            maxX = Math.max(maxX, box.x() + box.halfWidth());
            minY = Math.min(minY, box.y() - box.halfHeight());
            maxY = Math.max(maxY, box.y() + box.halfHeight());
            minZ = Math.min(minZ, box.z() - box.halfDepth());
            maxZ = Math.max(maxZ, box.z() + box.halfDepth());
        }
        if (this.usesVehiclePoseTransform()) {
            // Aircraft hitboxes cover the fuselage but not the skids or landing gear, which reach down to the
            // entity origin; without this the vehicle settles until the fuselage box touches the ground.
            minY = Math.min(minY, 0.0D);
        }
        return new BlockCollisionBounds(
                (minX + maxX) * 0.5D,
                minY,
                maxY,
                (minZ + maxZ) * 0.5D,
                Math.max((maxX - minX) * 0.5D, this.getBbWidth() * 0.5D),
                Math.max((maxZ - minZ) * 0.5D, this.getBbWidth() * 0.5D)
        );
    }

    /**
     * The fitted hit and collision boxes in the vehicle's current pose. A vehicle that changes shape (the support
     * vehicle's slide-outs) returns another set while deployed; the rest use the data's "obb" list.
     */
    protected java.util.List<OBBInfo.Box> obbBoxes() {
        return this.vehicleData().defaults().obb().boxes();
    }

    /** The fitted boxes in the model's interpolated pose, with corners ordered by X, Y and Z bits. */
    public boolean drawFittedHitboxes(float partialTick, java.util.function.Consumer<Vec3[]> drawBox) {
        var boxes = this.obbBoxes();
        if (boxes.isEmpty() || boxes.equals(OBBInfo.DEFAULT.boxes())) {
            return false;
        }
        Matrix4d pose = this.localToWorld(partialTick);
        float yaw = this.turretYaw(partialTick);
        float pitch = this.turretPitch(partialTick);
        for (OBBInfo.Box box : boxes) {
            Vec3[] corners = new Vec3[8];
            for (int corner = 0; corner < corners.length; corner++) {
                Vec3 local = this.fromBoxRestFrame(box, new Vec3(
                        box.x() + ((corner & 1) == 0 ? -box.halfWidth() : box.halfWidth()),
                        box.y() + ((corner & 2) == 0 ? -box.halfHeight() : box.halfHeight()),
                        box.z() + ((corner & 4) == 0 ? -box.halfDepth() : box.halfDepth())), yaw, pitch);
                Vector4d world = pose.transform(new Vector4d(local.x, local.y, local.z, 1.0D));
                corners[corner] = new Vec3(world.x, world.y, world.z);
            }
            drawBox.accept(corners);
        }
        return true;
    }

    /** Boxes whose rotated envelope is the entity's block-collision, picking and culling box. */
    protected java.util.List<OBBInfo.Box> envelopeBoxes() {
        return this.obbBoxes();
    }

    /** Boxes that push other entities out (players can walk inside a deployed support vehicle's room). */
    protected java.util.List<OBBInfo.Box> entityPushBoxes() {
        return this.obbBoxes();
    }

    private boolean usesObbBlockCollisionBounds() {
        return !OBBInfo.DEFAULT.equals(this.vehicleData().defaults().obb());
    }

    private boolean usesCustomObbEntityCollision() {
        return switch (this.vehicleDataId().getPath()) {
            case "lav150", "lav25", "lavad", "bmp2", "speedboat", "ah6", "mi28", "ch47", "a10", "truck", "bulldozer",
                 "pickup", "pickup_hmg", "pickup_rocket", "pickup_tow" -> true;
            default -> false;
        };
    }

    private String idleAnimationName() {
        String path = this.vehicleDataId().getPath();
        return VEHICLE_IDLE_ANIMATIONS.getOrDefault(path, "idle");
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return this.geckoCache;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_VEHICLE_ID, DefaultVehicleData.TEST_WHEEL.id().toString());
        builder.define(DATA_HEALTH, DefaultVehicleData.TEST_WHEEL.maxHealth());
        builder.define(DATA_ENERGY, DefaultVehicleData.TEST_WHEEL.maxEnergy());
        builder.define(DATA_RIFLE_AMMO, 0);
        builder.define(DATA_SELECTED_WEAPON, 0);
        builder.define(DATA_SELECTED_WEAPONS_BY_SEAT, "");
        builder.define(DATA_DOORS_LEFT_AT, DOORS_NEVER);
        builder.define(DATA_DOORS_RIGHT_AT, DOORS_NEVER);
        builder.define(DATA_WEAPON_AMMO_BY_SLOT, "");
        builder.define(DATA_WEAPON_RESERVE_AMMO_BY_SLOT, "");
        builder.define(DATA_SELECTED_WEAPON_AMMO, 0);
        builder.define(DATA_SELECTED_WEAPON_RESERVE_AMMO, 0);
        builder.define(DATA_SELECTED_WEAPON_RELOADING, false);
        builder.define(DATA_SELECTED_WEAPON_RELOAD_TICKS, 0);
        builder.define(DATA_RELOADING_WEAPON, -1);
        builder.define(DATA_WEAPON_RELOAD_TICKS_BY_SLOT, "");
        builder.define(DATA_FLARE_AMMO, 0);
        builder.define(DATA_WRECK, WRECK_NONE);
        builder.define(DATA_DECOY_COOLDOWN, 0);
        builder.define(DATA_MISSILE_LOCKED, false);
        builder.define(DATA_MISSILE_LOCK_TARGET, -1);
        builder.define(DATA_SCOPE_SEEK_POINT, new org.joml.Vector3f(0.0F, NO_HOLD_POINT_Y, 0.0F));
        builder.define(DATA_MISSILE_LOCK_CONTACT, -1);
        builder.define(DATA_HOLD_LOCK_PROGRESS, 0);
        builder.define(DATA_HOLD_LOCK_TARGET, -1);
        builder.define(DATA_HOLD_LOCK_POINT, new org.joml.Vector3f(0.0F, NO_HOLD_POINT_Y, 0.0F));
        builder.define(DATA_WARNING_MESSAGE, "");
        builder.define(DATA_WARNING_UNTIL_TICK, 0);
        builder.define(DATA_LEFT_WHEEL_DAMAGED, false);
        builder.define(DATA_RIGHT_WHEEL_DAMAGED, false);
        builder.define(DATA_ENGINE_DAMAGED, false);
        builder.define(DATA_SUB_ENGINE_DAMAGED, false);
        builder.define(DATA_PART_STAGES, 0);
        builder.define(DATA_TURRET_DAMAGED, false);
        builder.define(DATA_DRIVER_BRAKING, false);
        builder.define(DATA_GROUND_ENGINE, false);
        builder.define(DATA_GROUND_STARTUP, 0);
        builder.define(DATA_TURRET_YAW, 0.0F);
        builder.define(DATA_TURRET_PITCH, 0.0F);
        builder.define(DATA_PROPELLER_ROT, 0.0F);
        builder.define(DATA_PROPELLER_SPEED, 0.0F);
        builder.define(DATA_HELICOPTER_STARTUP, 0);
        builder.define(DATA_ROLL, 0.0F);
        builder.define(DATA_WEAPON_FIRING, false);
        builder.define(DATA_ROTARY_GUN_SPIN, 0.0F);
        builder.define(DATA_ROTARY_GUN_REQUESTED, false);
        builder.define(DATA_ACTIVE_FIRE_WEAPON, -1);
        builder.define(DATA_PAINT, -1);
        builder.define(DATA_JET_THROTTLE, 0.0F);
        builder.define(DATA_JET_GEAR, 1.0F);
        builder.define(DATA_JET_SPEED_BRAKE, 0.0F);
    }

    /** The dye this vehicle has been painted with, or null for its original colours. */
    @Nullable
    public net.minecraft.world.item.DyeColor paint() {
        int id = this.entityData.get(DATA_PAINT);
        return id < 0 ? null : net.minecraft.world.item.DyeColor.byId(id);
    }

    public void setPaint(@Nullable net.minecraft.world.item.DyeColor color) {
        this.entityData.set(DATA_PAINT, color == null ? -1 : color.getId());
    }

    @Nullable
    private String cachedVehicleId;
    private int cachedVehicleDataVersion = -1;
    @Nullable
    private VehicleData cachedVehicleData;

    public VehicleData vehicleData() {
        String id = this.entityData.get(DATA_VEHICLE_ID);
        int version = VehicleDataManager.version();
        if (this.cachedVehicleData != null && version == this.cachedVehicleDataVersion && id.equals(this.cachedVehicleId)) {
            return this.cachedVehicleData;
        }
        VehicleData resolved = VehicleDataManager.getByString(id);
        this.cachedVehicleId = id;
        this.cachedVehicleDataVersion = version;
        this.cachedVehicleData = resolved;
        this.handlingMask = 0;
        return resolved;
    }

    public Identifier vehicleDataId() {
        return this.vehicleData().id();
    }

    protected void setVehicleData(Identifier id) {
        VehicleData data = VehicleDataManager.get(id);
        this.entityData.set(DATA_VEHICLE_ID, data.id().toString());
        this.entityData.set(DATA_HEALTH, data.defaults().maxHealth());
        this.entityData.set(DATA_ENERGY, data.defaults().maxEnergy());
        this.refreshDimensions();
    }

    public float vehicleHealth() {
        return this.entityData.get(DATA_HEALTH);
    }

    public float maxVehicleHealth() {
        return this.vehicleData().defaults().maxHealth();
    }

    public boolean repairWithTool(float hullAmount, float partAmount) {
        if (this.level().isClientSide() || this.isRemoved() || hullAmount <= 0.0F) {
            return false;
        }
        boolean repaired = false;
        if (this.vehicleHealth() < this.maxVehicleHealth()) {
            this.entityData.set(DATA_HEALTH, Math.min(this.maxVehicleHealth(), this.vehicleHealth() + hullAmount));
            repaired = true;
        }
        if (partAmount > 0.0F) {
            repaired |= this.repairParts(partAmount, true);
        }
        if (repaired) {
            this.repairCooldown = 0;
            this.resetRecoveredLowHealthState();
            this.hurtMarked = true;
        }
        return repaired;
    }

    public boolean hurtWithRepairTool(DamageSource source, float amount) {
        return this.hurtVehicleIgnoringArmor(source, amount);
    }

    public int vehicleEnergy() {
        return this.entityData.get(DATA_ENERGY);
    }

    public int maxVehicleEnergy() {
        return this.vehicleData().defaults().maxEnergy();
    }

    public boolean consumeEnergy(int amount) {
        if (amount <= 0) {
            return true;
        }
        int current = this.vehicleEnergy();
        if (current < amount) {
            return false;
        }
        this.entityData.set(DATA_ENERGY, current - amount);
        return true;
    }

    public boolean addEnergy(int amount) {
        if (amount <= 0 || this.maxVehicleEnergy() <= 0) {
            return false;
        }
        int current = this.vehicleEnergy();
        if (current >= this.maxVehicleEnergy()) {
            return false;
        }
        this.entityData.set(DATA_ENERGY, Math.min(this.maxVehicleEnergy(), current + amount));
        return true;
    }

    public void setAiVehicleInput(VehicleInput input) {
        if (!this.level().isClientSide()) {
            this.input = input == null ? VehicleInput.EMPTY : input;
        }
    }

    public void setAiWeaponControl(LivingEntity controller, boolean fire, boolean seek) {
        if (this.level().isClientSide()) {
            return;
        }
        if (controller != null && controller.getVehicle() == this) {
            this.weaponControllerId = controller.getId();
            this.seekControllerId = controller.getId();
            this.weaponFireInput = fire;
            this.seekInput = seek;
        } else {
            this.weaponControllerId = -1;
            this.seekControllerId = -1;
            this.weaponFireInput = false;
            this.seekInput = false;
            this.aiWeaponControlBySeat.clear();
            this.entityData.set(DATA_WEAPON_FIRING, false);
        }
    }

    public void setAiWeaponControlForSeat(int seatIndex, LivingEntity controller, boolean fire, boolean seek) {
        if (this.level().isClientSide()) {
            return;
        }
        if (controller != null && controller.getVehicle() == this && this.getSeatIndex(controller) == seatIndex) {
            this.aiWeaponControlBySeat.put(seatIndex, new AiWeaponControl(controller.getId(), fire, seek));
        } else {
            this.aiWeaponControlBySeat.remove(seatIndex);
        }
    }

    public void centerIdleOutpostTurret() {
        if (this.level().isClientSide() || this.yardDriver == null || this.outpostFireTarget != null
                || this.getControllingPassenger() != this.yardDriver || this.yardDriver.getVehicle() != this
                || this.isWrecked() || this.isTurretDamaged()) return;
        var turret = this.vehicleData().defaults().turret();
        if (!turret.enabled() || turret.traverseRate() <= 0.0F) return;
        float yaw = this.turretYaw();
        float rate = turret.traverseRate() * this.partAuthority(OBBInfo.Effect.TRAVERSE);
        this.setAiTurretAim(Mth.approachDegrees(yaw, 0.0F, rate), this.turretPitch());
    }

    public void setAiTurretAim(float yaw, float pitch) {
        if (this.level().isClientSide()) {
            return;
        }
        this.entityData.set(DATA_TURRET_YAW, Mth.wrapDegrees(yaw));
        this.entityData.set(DATA_TURRET_PITCH, pitch);
    }

    public boolean selectAiWeaponForSeat(int seatIndex, int slot) {
        if (this.level().isClientSide() || !this.hasVehicleWeapons()) {
            return false;
        }
        var weapons = this.vehicleData().defaults().weapons();
        if (seatIndex < 0 || slot < 0 || slot >= weapons.size() || !this.weaponUsableBySeat(weapons.get(slot), seatIndex)) {
            return false;
        }
        if (slot == this.selectedVehicleWeaponIndexForSeat(seatIndex)) {
            this.entityData.set(DATA_SELECTED_WEAPON, slot);
            this.syncSelectedWeaponAmmoState();
            return true;
        }
        this.entityData.set(DATA_SELECTED_WEAPON, slot);
        this.setSelectedWeaponSlotForSeat(seatIndex, slot);
        this.syncSelectedWeaponAmmoState();
        return true;
    }

    public void addAmmoForAi(Identifier ammoId, int count) {
        if (this.level().isClientSide() || count <= 0) {
            return;
        }
        Item ammo = this.resolveAmmoItem(ammoId);
        if (ammo == null) {
            return;
        }
        int remaining = count;
        while (remaining > 0) {
            int toInsert = Math.min(remaining, ammo.getDefaultMaxStackSize());
            ItemStack stack = new ItemStack(ammo, toInsert);
            ItemStack leftover = this.inventory.addItem(stack);
            remaining -= toInsert - leftover.getCount();
            if (!leftover.isEmpty()) {
                break;
            }
        }
        this.inventory.setChanged();
        this.syncSelectedWeaponAmmoState();
    }

    public void reloadAiVehicleWeapons() {
        if (this.level().isClientSide() || !this.hasVehicleWeapons()) {
            return;
        }
        var weapons = this.vehicleData().defaults().weapons();
        for (int slot = 0; slot < weapons.size(); slot++) {
            if (!this.usesSharedVehicleReloadSystem(slot)) {
                continue;
            }
            VehicleWeaponInfo weapon = weapons.get(slot);
            GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
            int magazineSize = stats == null ? 0 : Math.max(0, stats.magazineSize());
            int loaded = this.weaponLoadedAmmo(slot);
            int reserve = this.countAmmo(weapon);
            int transfer = Math.min(Math.max(0, magazineSize - loaded), reserve);
            if (transfer > 0 && this.consumeAmmo(weapon, transfer)) {
                this.setWeaponLoadedAmmo(slot, loaded + transfer);
            }
        }
        this.syncSelectedWeaponAmmoState();
    }

    public Vec3 aiWeaponMuzzlePosition(int weaponSlot) {
        var weapons = this.vehicleData().defaults().weapons();
        if (weaponSlot < 0 || weaponSlot >= weapons.size()) {
            return this.position().add(0.0D, 1.0D, 0.0D);
        }
        VehicleWeaponInfo weapon = weapons.get(weaponSlot);
        Vec3 articulatedMuzzle = this.articulatedWeaponMuzzlePosition(weapon);
        if (articulatedMuzzle != null) {
            return articulatedMuzzle;
        }
        return this.weaponMuzzlePosition(weapon, this.horizontalDirection(this.getYRot()), 1.25D, 0.95D);
    }
    public int vehicleRifleAmmo() {
        return this.entityData.get(DATA_RIFLE_AMMO);
    }

    public int selectedVehicleWeaponAmmo(Entity passenger) {
        int slot = this.selectedVehicleWeaponIndex(passenger);
        return slot < 0 ? 0 : this.weaponAmmoFromSyncedData(slot);
    }

    public boolean selectedVehicleWeaponReloading(Entity passenger) {
        return this.selectedVehicleWeaponReloadTicks(passenger) > 0;
    }

    public int selectedVehicleWeaponReloadTicks(Entity passenger) {
        return this.vehicleWeaponSlotReloadTicks(this.selectedVehicleWeaponIndex(passenger));
    }

    /** Rounds loaded in this weapon slot, as last synced. */
    public int vehicleWeaponSlotAmmo(int slot) {
        return slot < 0 ? 0 : this.weaponAmmoFromSyncedData(slot);
    }

    /** Spare rounds aboard for this weapon slot's magazine, as last synced (0 for belt-fed weapons, counted as loaded). */
    public int vehicleWeaponSlotReserveAmmo(int slot) {
        return slot < 0 ? 0 : this.weaponReserveAmmoFromSyncedData(slot);
    }

    /** Reload ticks left on this weapon slot, as last synced: 0 when it is not reloading. */
    public int vehicleWeaponSlotReloadTicks(int slot) {
        return slot < 0 ? 0 : this.valueFromSyncedIntList(this.entityData.get(DATA_WEAPON_RELOAD_TICKS_BY_SLOT), slot, 0);
    }

    public int vehicleFlareAmmo() {
        if (this.hasBuiltInDecoy()) {
            return this.decoyCooldown == 0 ? 1 : 0;
        }
        return this.entityData.get(DATA_FLARE_AMMO);
    }

    public int vehicleDecoyCooldown() {
        return this.entityData.get(DATA_DECOY_COOLDOWN);
    }

    @Nullable
    public Identifier selectedVehicleWeaponId() {
        VehicleWeaponInfo weapon = this.selectedWeapon();
        return weapon == null ? null : weapon.weaponId();
    }

    @Nullable
    public Identifier selectedVehicleWeaponId(Entity passenger) {
        VehicleWeaponInfo weapon = this.selectedWeapon(passenger);
        return weapon == null ? null : weapon.weaponId();
    }

    public int selectedVehicleWeaponIndex() {
        var weapons = this.vehicleData().defaults().weapons();
        if (!this.hasVehicleWeapons() || weapons.isEmpty()) {
            return -1;
        }
        return Mth.clamp(this.entityData.get(DATA_SELECTED_WEAPON), 0, weapons.size() - 1);
    }

    public int selectedVehicleWeaponIndex(Entity passenger) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex < 0) {
            return this.selectedVehicleWeaponIndex();
        }
        return this.selectedVehicleWeaponIndexForSeat(this.seatIndexForPassenger(passenger, fallbackIndex));
    }

    public boolean isSelectedVehicleWeaponGuided(Entity passenger) {
        VehicleWeaponInfo weapon = this.selectedWeapon(passenger);
        return weapon != null && weapon.guided();
    }

    public boolean isSelectedVehicleWeaponLockOn(Entity passenger) {
        VehicleWeaponInfo weapon = this.selectedWeapon(passenger);
        return weapon != null && weapon.guided() && VehicleMissileProfile.get(weapon.weaponId()).usesLockOn();
    }

    public boolean canPassengerUseVehicleWeapon(Entity passenger, int weaponIndex) {
        var weapons = this.vehicleData().defaults().weapons();
        if (weaponIndex < 0 || weaponIndex >= weapons.size()) {
            return false;
        }
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        return fallbackIndex >= 0 && this.weaponUsableBySeat(weapons.get(weaponIndex), this.seatIndexForPassenger(passenger, fallbackIndex));
    }

    public boolean canPassengerUseSelectedVehicleWeapon(Entity passenger) {
        return this.canPassengerUseVehicleWeapon(passenger, this.selectedVehicleWeaponIndex(passenger));
    }

    public int vehicleWeaponIndexForDisplaySlot(Entity passenger, int displaySlot) {
        if (displaySlot < 0) {
            return -1;
        }
        int usableSlot = 0;
        var weapons = this.vehicleData().defaults().weapons();
        for (int index = 0; index < weapons.size(); index++) {
            if (this.canPassengerUseVehicleWeapon(passenger, index)) {
                if (usableSlot == displaySlot) {
                    return index;
                }
                usableSlot++;
            }
        }
        return -1;
    }

    public boolean hasMissileLock() {
        return this.entityData.get(DATA_MISSILE_LOCKED);
    }

    /** The entity id the missile lock is on, -1 for none. */
    public int missileLockTargetId() {
        return this.entityData.get(DATA_MISSILE_LOCK_TARGET);
    }

    @Nullable
    public Vec3 scopeSeekPoint() {
        org.joml.Vector3fc point = this.entityData.get(DATA_SCOPE_SEEK_POINT);
        return point.y() < NO_HOLD_POINT_Y * 0.5F ? null : new Vec3(point.x(), point.y(), point.z());
    }

    /** The long-range contact the seek lock is on (EnemyContacts' id), -1 for none. */
    public int missileLockContactId() {
        return this.entityData.get(DATA_MISSILE_LOCK_CONTACT);
    }

    /** How far this vehicle's crew are told of enemy contacts: its seek range. */
    public double contactRange() {
        return this.seekRange();
    }

    /** Ticks the selected weapon's hold-fire lock takes (0: this weapon is not locked by holding fire). */
    public int selectedWeaponHoldLockTicks(Entity passenger) {
        VehicleWeaponInfo weapon = this.selectedWeapon(passenger);
        return weapon != null && weapon.guided() && this.isJet() ? VehicleMissileProfile.get(weapon.weaponId()).holdLockTicks() : 0;
    }

    /** Ticks of the hold-fire lock built so far (0: none; the weapon's lock time: locked). */
    public int holdLockProgress() {
        return this.entityData.get(DATA_HOLD_LOCK_PROGRESS);
    }

    /** The entity id the hold-fire lock is on, -1 when it is on a point of the ground (holdLockPoint) or none. */
    public int holdLockTargetId() {
        return this.entityData.get(DATA_HOLD_LOCK_TARGET);
    }

    /**
     * Where the hold-fire lock is: the point of the ground, or the centre of the entity it is on (kept up by the server each
     * tick, for a target beyond the client's tracking range); null when there is none.
     */
    @Nullable
    public Vec3 holdLockPoint() {
        org.joml.Vector3fc point = this.entityData.get(DATA_HOLD_LOCK_POINT);
        return point.y() < NO_HOLD_POINT_Y * 0.5F ? null : new Vec3(point.x(), point.y(), point.z());
    }

    public String activeWarningMessageKey() {
        String key = this.entityData.get(DATA_WARNING_MESSAGE);
        if (key.isEmpty() || this.tickCount > this.entityData.get(DATA_WARNING_UNTIL_TICK)) {
            return "";
        }
        return key;
    }

    public boolean isLeftWheelDamaged() {
        return this.entityData.get(DATA_LEFT_WHEEL_DAMAGED);
    }

    public boolean isRightWheelDamaged() {
        return this.entityData.get(DATA_RIGHT_WHEEL_DAMAGED);
    }

    public boolean isEngineDamaged() {
        return this.entityData.get(DATA_ENGINE_DAMAGED);
    }

    public boolean isSubEngineDamaged() {
        return this.entityData.get(DATA_SUB_ENGINE_DAMAGED);
    }

    public boolean isTurretDamaged() {
        return this.entityData.get(DATA_TURRET_DAMAGED);
    }

    public float turretYaw() {
        return this.entityData.get(DATA_TURRET_YAW);
    }

    public float turretPitch() {
        return this.entityData.get(DATA_TURRET_PITCH);
    }

    public float turretYaw(float partialTick) {
        if (this.drawsTurretFromSnapshots()) {
            return Mth.rotLerp(partialTick, this.turretYawO, this.turretYawSnap);
        }
        return Mth.rotLerp(partialTick, this.turretYawO, this.turretYaw());
    }

    public float turretPitch(float partialTick) {
        if (this.drawsTurretFromSnapshots()) {
            return Mth.lerp(partialTick, this.turretPitchO, this.turretPitchSnap);
        }
        return Mth.lerp(partialTick, this.turretPitchO, this.turretPitch());
    }

    /**
     * A server-laid turret (one with a traverse or elevation rate) seen on a client is drawn between the synced angles
     * as they stood at the last two client ticks. Its synced angle arrives whenever the packet does, often mid-tick, and
     * blending from the tick's start to that live value moved the gun, and a camera riding it, in uneven steps: the
     * LAV-150's driver view jittered on the move (the user's report, 2026-11-19).
     */
    private boolean drawsTurretFromSnapshots() {
        return this.level().isClientSide() && this.vehicleData().defaults().turret().slewLimited();
    }

    /** Client, server-laid turret: the synced turret angles as they were at the last client tick. */
    private float turretYawSnap;
    private float turretPitchSnap;

    public float propellerRot() {
        return this.entityData.get(DATA_PROPELLER_ROT);
    }

    public float propellerRot(float partialTick) {
        return Mth.lerp(partialTick, this.propellerRotO, this.propellerRot());
    }

    public float propellerSpeed() {
        return this.entityData.get(DATA_PROPELLER_SPEED);
    }

    /** An aircraft with a jet engine: flown by {@link JetFlight} rather than as a helicopter. */
    public boolean isJet() {
        var defaults = this.vehicleData().defaults();
        return defaults.vehicleType() == VehicleType.AIRCRAFT && defaults.engine().type() == EngineType.JET;
    }

    protected boolean keepsJetFlyingBetweenSeats() {
        return false;
    }

    /** What the jet flies on while nobody is at the controls between seats (keepsJetFlyingBetweenSeats): straight on. */
    protected VehicleInput handoverJetInput() {
        return VehicleInput.EMPTY;
    }

    VehicleInput jetInput() {
        return this.input;
    }

    float syncedJetThrottle() {
        return this.entityData.get(DATA_JET_THROTTLE);
    }

    float syncedJetSpool() {
        return this.entityData.get(DATA_PROPELLER_SPEED);
    }

    float syncedJetGear() {
        return this.entityData.get(DATA_JET_GEAR);
    }

    float syncedJetSpeedBrake() {
        return this.entityData.get(DATA_JET_SPEED_BRAKE);
    }

    void setSyncedJetState(float throttle, float spool, float gear, float speedBrake) {
        if (Math.abs(this.entityData.get(DATA_JET_SPEED_BRAKE) - speedBrake) > 0.01F || speedBrake == 0.0F || speedBrake == 1.0F) {
            this.entityData.set(DATA_JET_SPEED_BRAKE, speedBrake);
        }
        if (Math.abs(this.entityData.get(DATA_JET_THROTTLE) - throttle) > 0.004F || throttle == 0.0F || throttle == 1.0F) {
            this.entityData.set(DATA_JET_THROTTLE, throttle);
        }
        if (Math.abs(this.entityData.get(DATA_PROPELLER_SPEED) - spool) > 0.004F || spool == 0.0F) {
            this.entityData.set(DATA_PROPELLER_SPEED, spool);
        }
        if (Math.abs(this.entityData.get(DATA_JET_GEAR) - gear) > 0.01F || gear == 0.0F || gear == 1.0F) {
            this.entityData.set(DATA_JET_GEAR, gear);
        }
    }

    /** True where this side runs the jet's flight model itself: the server, and the pilot's own client. */
    private boolean simulatesJet() {
        return !this.level().isClientSide() || this.jetFlight.predicting();
    }

    /** Throttle lever, 0..1. */
    public float jetThrottle() {
        return this.simulatesJet() ? (float) this.jetFlight.throttle() : this.syncedJetThrottle();
    }

    /** Engine spool, 0 (stopped) to 1 (full power); idle is about 0.08. */
    public float jetSpool() {
        return this.simulatesJet() ? (float) this.jetFlight.spool() : this.syncedJetSpool();
    }

    /** Landing gear, 0 up to 1 down. */
    public float jetGear() {
        return this.simulatesJet() ? this.jetFlight.gear() : this.syncedJetGear();
    }

    public float jetGear(float partialTick) {
        return Mth.lerp(partialTick, this.jetGearShownO, this.jetGearShown);
    }

    /** Speed brakes (the A-10's split wingtip ailerons), 0 closed to 1 fully open. */
    public float jetSpeedBrake() {
        return this.simulatesJet() ? this.jetFlight.speedBrake() : this.syncedJetSpeedBrake();
    }

    public float jetSpeedBrake(float partialTick) {
        return Mth.lerp(partialTick, this.jetSpeedBrakeShownO, this.jetSpeedBrakeShown);
    }

    /** The wheels' roll angle in degrees. */
    public float jetWheelRotation(float partialTick) {
        return Mth.lerp(partialTick, this.jetWheelRotO, this.jetWheelRot);
    }

    /** Sinking fast near the ground: the pilot is told to pull up (HUD and alarm). Client side. */
    public boolean jetPullUpWarning() {
        if (this.onGround()) {
            return false;
        }
        double sink = -this.getDeltaMovement().y;
        double altitude = this.altitudeAboveGround();
        return sink > 0.4D && altitude < 60.0D && altitude / sink < 50.0D;
    }

    /** The GAU-8's barrel cluster rotation in degrees. */
    public float jetGunAngle(float partialTick) {
        return Mth.lerp(partialTick, this.jetGunAngleO, this.jetGunAngle);
    }

    /** Whether the jet's gun (not a missile) is firing this tick. */
    public boolean isJetGunFiring() {
        VehicleWeaponInfo weapon = this.activeFireWeapon();
        return this.isWeaponFiring() && weapon != null && VehicleSoundHelper.isJetGun(this, weapon);
    }

    /** A jet's level top speed, blocks a tick. */
    public double jetTopSpeed() {
        return Math.max(0.1D, this.vehicleData().defaults().engine().maxForwardSpeed());
    }

    /** How fast the fans turn, degrees a tick. */
    public float jetFanRate() {
        return this.jetFanRate;
    }

    /** Fan rotation in degrees, for the engine fans. */
    public float jetFanRotation(float partialTick) {
        return Mth.lerp(partialTick, this.jetFanRotO, this.jetFanRot);
    }

    /** Near or past the stall (pilot's client and server only). */
    public boolean jetStallWarning() {
        return this.jetFlight.stallWarning();
    }

    /** Angle of attack in degrees (pilot's client and server only). */
    public float jetAngleOfAttack() {
        return (float) this.jetFlight.alphaDegrees();
    }

    /** Height above the ground below, up to the probe's reach. */
    public double altitudeAboveGround() {
        return this.helicopterAltitudeFromGround();
    }

    /**
     * Height above whatever is below (ground, water or treetops), however high: from the terrain's height where the jet
     * is, where that is loaded, else the 64-block probe. For the HUD's altimeter.
     */
    public double exactAltitudeAboveGround() {
        BlockPos below = BlockPos.containing(this.getX(), this.getY(), this.getZ());
        if (!this.level().hasChunkAt(below)) {
            return this.helicopterAltitudeFromGround();
        }
        int surface = this.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, below.getX(), below.getZ());
        if (surface <= this.level().getMinY()) {
            return this.helicopterAltitudeFromGround();
        }
        return Math.max(0.0D, this.getY() - surface);
    }

    /** Cold start lasts eight seconds on the AH-6 and twelve on the heavier MI-28. */
    public int helicopterStartupTicks() {
        return "mi28".equals(this.vehicleDataId().getPath()) ? 240 : 160;
    }

    public float helicopterStartupProgress() {
        return Mth.clamp(this.entityData.get(DATA_HELICOPTER_STARTUP) / (float) this.helicopterStartupTicks(), 0.0F, 1.0F);
    }

    /**
     * Whether this helicopter keeps running on the ground once started or landed, rotors at flight rpm and flat pitch,
     * until the pilot holds descend there or leaves the seat. Off for the light helicopters, which cut their engines on
     * touchdown; the Chinook's crew walk on and off with the rotors turning.
     */
    protected boolean idlesOnGround() {
        return false;
    }

    /** Idling on the ground (idlesOnGround), as this side's flight model last ran. */
    public boolean helicopterGroundIdle() {
        return this.idlesOnGround() && this.onGround() && this.engineStartOver;
    }

    /** Test hook: how many server states were applied to this predicting client as corrections. */
    public int predictionCorrections() {
        return this.predictionCorrections;
    }

    /** Test hook: whether this client is flying the helicopter itself (predicting) right now. */
    public boolean isClientPredicting() {
        return this.clientPredicting && this.shouldRunClientPrediction();
    }

    /**
     * Test hook (HelicopterReboardClientGameTest): knocks this predicting client's flight state off the server's, as a
     * missed tick or a lag spike would: the hull pitched and rolled, its thrust tilt and bank with it, moved sideways.
     */
    public void perturbPredictionForTest(float pitch, float roll, double sideways) {
        this.setXRot(this.getXRot() + pitch);
        this.heliShownTilt += pitch;
        this.heliTiltPitch += pitch;
        this.setRoll(this.roll() + roll);
        this.heliTiltRoll += roll;
        this.setPos(this.getX() + sideways, this.getY(), this.getZ());
    }

    /** Test hook: the pilot's mouse aim (degrees, positive nose down) and the aim as shown on the hull. */
    public float helicopterBankDebug() {
        return this.heliTiltRoll;
    }

    /** Test hook: leaves the roll out of a correction's carry into the flight state (the test shows its check then fails). */
    public static volatile boolean rollCarryDisabledForTest;

    public float[] helicopterAimDebug() {
        return new float[]{this.pilotAimPitch, this.heliShownAim, this.heliTiltPitch, this.heliShownTilt};
    }

    /** The rotor flight model's state, for dev probes (ChinookDevTools). */
    public String helicopterDebugState() {
        return String.format(java.util.Locale.ROOT, "ground %s groundTicks %d shutdown %d start %s over %s power %.4f rotor %.4f vert %d startup %.2f",
                this.onGround(), this.groundTicks, this.groundShutdownTicks, this.engineStart, this.engineStartOver, this.enginePower,
                this.propellerSpeed(), this.input.verticalAxis(), this.helicopterStartupProgress());
    }

    /** How far through the shut-down hold (descend held on the ground) the pilot is, 0 to 1. */
    public float groundShutdownProgress() {
        return Mth.clamp(this.groundShutdownTicks / (float) GROUND_SHUTDOWN_HOLD_TICKS, 0.0F, 1.0F);
    }

    /**
     * How far the rotor turns this tick (radians) at this rotor power. The light helicopters spin with their power, so a
     * climb spins them up; a rotor that is governed (the CH-47's) turns at one speed whatever the collective.
     */
    protected float rotorTurnPerTick(float rotorSpeed) {
        return 30.0F * rotorSpeed;
    }

    /** Scales the commanded climb and descent rates (1 for the light helicopters: 10 m/s up, 11 down). */
    protected double helicopterVerticalRateScale() {
        return 1.0D;
    }

    /**
     * Whether this entity stands in the vehicle's walk-in cabin (CabinVehicle): it is carried, so the hull's ramming and
     * pushing pass it by, as they do its seated crew.
     */
    public boolean carriesAboard(Entity entity) {
        return false;
    }

    public void primeAiHelicopterSpawnHover() {
        if (this.vehicleData().defaults().vehicleType() != VehicleType.HELICOPTER) {
            return;
        }
        this.engineStart = true;
        this.engineStartOver = true;
        this.entityData.set(DATA_HELICOPTER_STARTUP, this.helicopterStartupTicks());
        this.enginePower = Math.max(this.enginePower, AI_HELICOPTER_SPAWN_ENGINE_POWER);
        this.entityData.set(DATA_PROPELLER_SPEED, Math.max(this.propellerSpeed(), AI_HELICOPTER_SPAWN_ROTOR_SPEED));
        Vec3 motion = this.getDeltaMovement();
        this.setDeltaMovement(motion.x, Math.max(motion.y, AI_HELICOPTER_SPAWN_UPWARD_SPEED), motion.z);
        this.hurtMarked = true;
        this.needsSync = true;
    }

    public float roll() {
        if (this.hasPredictedRoll && this.level().isClientSide() && this.shouldRunClientPrediction()) {
            return this.predictedRoll;
        }
        if (this.jetObserved && this.level().isClientSide() && !this.shouldRunClientPrediction()) {
            return this.jetObservedRoll;
        }
        if (this.syncedStateInterpolation != null && !this.isLocalInstanceAuthoritative()
                && !Float.isNaN(this.syncedStateInterpolation.helicopterRoll)) {
            if (!this.isWrecked() && this.tickCount - this.lastSyncedStateTick <= SyncedStateInterpolation.VANILLA_PACKET_SUPPRESSION_TICKS) {
                return this.syncedStateInterpolation.helicopterRoll;
            }
            this.syncedStateInterpolation.helicopterRoll = Float.NaN;
            this.syncedStateInterpolation.helicopterRollSteps = 0;
        }
        return this.entityData.get(DATA_ROLL);
    }

    public float roll(float partialTick) {
        return Mth.rotLerp(partialTick, this.rollO, this.roll());
    }

    /** Helicopter sway belongs to the hull: cameras keep the horizon level and do not swing sideways with the bank. */
    public boolean keepsCameraLevel() {
        return this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER;
    }

    public float cameraRoll(float partialTick) {
        if (this.isJet()) {
            return jetLevelRoll((float) this.poseAngles(partialTick).z);
        }
        float roll = this.roll(partialTick);
        if (!this.keepsCameraLevel()) {
            return roll;
        }
        // Ordinary sway leaves the horizon level; past it (a barrel roll) the view blends in and turns with the hull.
        float blend = Mth.clamp((Math.abs(Mth.wrapDegrees(roll)) - HELICOPTER_MAX_SWAY) / 55.0F, 0.0F, 1.0F);
        return Mth.wrapDegrees(roll) * blend * blend * (3.0F - 2.0F * blend);
    }

    public boolean isWeaponFiring() {
        return this.entityData.get(DATA_WEAPON_FIRING);
    }

    public float rotaryGunSpin() {
        return this.entityData.get(DATA_ROTARY_GUN_SPIN);
    }

    public boolean rotaryGunRequested() {
        return this.entityData.get(DATA_ROTARY_GUN_REQUESTED);
    }

    public float rotaryGunAngle(float partialTick) {
        return Mth.lerp(partialTick, this.rotaryGunAngleO, this.rotaryGunAngle);
    }

    /** Whether the rotary gun (the Mi-28's chin gun) is up to speed and firing this tick. */
    public boolean rotaryGunFiring() {
        return this.rotaryGunRequested() && this.rotaryGunSpin() >= 1.0F;
    }

    /** Where the rotary gun's muzzle is, for drawing its heat and smoke; null on a vehicle without one. */
    @Nullable
    public Vec3 rotaryGunMuzzle(float partialTick) {
        for (VehicleWeaponInfo weapon : this.vehicleData().defaults().weapons()) {
            if (this.isRotaryGun(weapon) && this.usesArticulatedTurretMuzzle(weapon)) {
                var turret = this.vehicleData().defaults().turret();
                return this.articulatedBarrelPosition(
                        weapon.muzzleX() - turret.barrelX(),
                        weapon.muzzleY() - turret.originY() - turret.barrelY(),
                        weapon.muzzleZ() - turret.originZ() - turret.barrelZ(),
                        partialTick);
            }
        }
        return null;
    }

    /** Which way the turret's barrel points. */
    public Vec3 turretBarrelDirection(float partialTick) {
        return this.articulatedBarrelDirection(partialTick);
    }

    public int helicopterShutdownTicks() {
        return "mi28".equals(this.vehicleDataId().getPath()) ? 360 : 240;
    }

    /**
     * The looping fire sound the client plays while this vehicle's gun is held, or null. A gun with its own report
     * (VehicleGunReports) or a shell gun (its report comes with each shell) has none: the BL-132's 4-tick fire rate
     * qualified it for the loop, which fell back to the crossbow (a click on every shot, 2026-12-09).
     */
    @Nullable
    public SoundEvent activeVehicleFireSound() {
        VehicleWeaponInfo weapon = this.activeFireWeapon();
        if (weapon == null || this.reportFor(weapon) != null || this.firesShell(weapon)) {
            return null;
        }
        GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
        return stats == null ? null : VehicleSoundHelper.fireSound(this, weapon, stats);
    }

    @Nullable
    public SoundEvent activeVehicleFireSound(Entity passenger) {
        VehicleWeaponInfo weapon = this.selectedWeapon(passenger);
        Identifier weaponId = weapon == null ? null : weapon.weaponId();
        if (weapon == null || weaponId == null || this.reportFor(weapon) != null || this.firesShell(weapon)) {
            return null;
        }
        GunStats stats = VehicleWeaponStats.get(weaponId);
        return stats == null ? null : VehicleSoundHelper.fireSound(this, weapon, stats);
    }

    /**
     * The report a ground vehicle's gun is heard by (VehicleGunReports), or null: helicopter and jet guns keep their
     * looping sound, and guided weapons and shells are heard their own way.
     */
    @Nullable
    private ttv.migami.jeg.vehicle.util.VehicleGunReports.Report reportFor(VehicleWeaponInfo weapon) {
        var own = this.ownGunReport(weapon);
        if (own != null) {
            return own;
        }
        if (weapon.guided() || this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER || this.isJet()) {
            return null;
        }
        return ttv.migami.jeg.vehicle.util.VehicleGunReports.forWeapon(weapon.weaponId());
    }

    /**
     * A report this vehicle gives one of its guns itself, ahead of the rules above (the CH-47's door guns: machine guns
     * on an aircraft, heard shot by shot, not through a helicopter's firing loop), or null.
     */
    @Nullable
    protected ttv.migami.jeg.vehicle.util.VehicleGunReports.Report ownGunReport(VehicleWeaponInfo weapon) {
        return null;
    }

    /** The data's index of the weapon firing now (synced), or -1. */
    public int activeFireWeaponSlot() {
        return this.isWeaponFiring() ? this.entityData.get(DATA_ACTIVE_FIRE_WEAPON) : -1;
    }

    @Nullable
    private VehicleWeaponInfo activeFireWeapon() {
        var weapons = this.vehicleData().defaults().weapons();
        int activeSlot = this.entityData.get(DATA_ACTIVE_FIRE_WEAPON);
        if (activeSlot >= 0 && activeSlot < weapons.size()) {
            return weapons.get(activeSlot);
        }
        return null;
    }

    public void setRoll(float roll) {
        float wrapped = Mth.wrapDegrees(roll);
        this.entityData.set(DATA_ROLL, wrapped);
        if (this.level().isClientSide()) {
            this.predictedRoll = wrapped;
            this.hasPredictedRoll = true;
        }
    }

    public boolean hasBuiltInDecoy() {
        return this.vehicleData().defaults().hasDecoy();
    }

    @Override
    public float maxUpStep() {
        if (this.boatBeachingTicks > 0) {
            // Running a boat up a beach: it may climb a shore as high as the hull allows.
            return Math.max(this.vehicleData().defaults().upStep(), (float) this.vehicleData().boat().beachStep() + 0.1F);
        }
        return this.vehicleData().defaults().upStep();
    }

    public boolean isFreeLookInputDown() {
        return this.vehicleData().defaults().allowFreeCam() && this.input.freeLook();
    }

    public SimpleContainer vehicleInventory() {
        return this.inventory;
    }

    public boolean hasVehicleWeapons() {
        return !this.isTruckVehicle() && !this.vehicleData().defaults().weapons().isEmpty();
    }

    public boolean isTruckVehicle() {
        return "truck".equals(this.vehicleDataId().getPath());
    }

    public boolean isAh6Vehicle() {
        return "ah6".equals(this.vehicleDataId().getPath());
    }

    public boolean isMi28Vehicle() {
        return "mi28".equals(this.vehicleDataId().getPath());
    }

    public boolean isA10Vehicle() {
        return "a10".equals(this.vehicleDataId().getPath());
    }

    public double collisionCenterOffsetZ() {
        if (this.vehicleData().defaults().vehicleType() == VehicleType.BOAT) {
            return this.vehicleData().boat().collisionForwardShift();
        }
        return 0.0D;
    }

    public boolean hasFocusedDriverSightHud() {
        if (!this.hasVehicleWeapons()) {
            return false;
        }
        var seats = this.vehicleData().defaults().seats();
        if (seats.isEmpty()) {
            return false;
        }
        SeatInfo seat = seats.getFirst();
        return seat.driver() && this.usesArticulatedSeatTransform(seat);
    }

    public boolean hasFocusedSightHud(Entity passenger) {
        if (!(passenger instanceof LivingEntity) || passenger.getVehicle() != this || !this.hasVehicleWeapons()) {
            return false;
        }
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex < 0) {
            return false;
        }
        int seatIndex = this.seatIndexForPassenger(passenger, fallbackIndex);
        SeatInfo seat = this.seatForPassenger(seatIndex);
        if (!this.hasWeaponUsableBySeat(seatIndex)) {
            return false;
        }
        return this.usesArticulatedSeatTransform(seat)
                || this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER
                || this.isJet();
    }

    public boolean guidedWeaponsUseArticulatedTurret() {
        return this.vehicleData().defaults().turret().guidedUsesTurret();
    }

    public void processInput(ServerPlayer player, VehicleInput input) {
        if (player.getVehicle() != this) {
            return;
        }
        if (this.hasVehicleWeapons()) {
            if (input.switchWeapon() && this.selectWeaponFor(player, 1)) {
                this.weaponControllerId = player.getId();
            }
            if (input.previousWeapon() && this.selectWeaponFor(player, -1)) {
                this.weaponControllerId = player.getId();
            }
            if (input.weaponSlot() >= 0 && input.weaponSlot() < this.vehicleData().defaults().weapons().size() && this.selectWeaponSlot(player, input.weaponSlot())) {
                this.weaponControllerId = player.getId();
            }
        }
        this.selectFallbackWeaponFor(player, input);
        VehicleWeaponInfo selectedWeapon = this.selectedWeapon(player);
        boolean canUseSelectedWeapon = selectedWeapon != null && this.canUseSelectedWeapon(player, selectedWeapon);
        if (selectedWeapon != null && !this.isFreeLookInput(input) && canUseSelectedWeapon && this.controlsTurret(player)) {
            this.setTurretAimFromView(player, this.getYRot(), player.getYRot(), player.getXRot(), 1.0F);
        }
        if (input.reload() && canUseSelectedWeapon) {
            this.startWeaponReload(player);
        }
        if (input.deployDecoy()) {
            this.tryDeployDecoy(player);
        }
        // Only armed seats drive the vehicle trigger; a free-hand passenger firing their own gun must not take it over.
        boolean armedSeat = this.hasWeaponUsableBySeat(this.seatIndexForPassenger(player, this.getPassengers().indexOf(player)));
        if (armedSeat && input.seekTarget()) {
            if (this.isA10Vehicle() && (!this.seekInput || this.seekControllerId != player.getId())) {
                if (this.seekControllerId != player.getId()) {
                    this.groundSeekPoint = null;
                }
                this.groundSeekPressed = true;
            }
            this.seekControllerId = player.getId();
            this.seekInput = true;
        } else if (this.seekControllerId == player.getId()) {
            this.seekInput = false;
        }
        if (this.independentSeatTriggers()) {
            int seat = this.seatIndexForPassenger(player, this.getPassengers().indexOf(player));
            if (armedSeat && input.fire()) {
                this.seatTriggerHolders.put(seat, player.getId());
            } else {
                this.seatTriggerHolders.remove(seat, player.getId());
            }
        } else if (armedSeat && input.fire()) {
            this.weaponControllerId = player.getId();
            this.weaponFireInput = true;
        } else if (this.weaponControllerId == player.getId()) {
            this.weaponFireInput = false;
        }
        if (player == this.getControllingPassenger()) {
            // Count the weapon-switch key's presses as the packets arrive: a press whose down and up packets land in the
            // same server tick never shows in this.input when the vehicle ticks (the Chinook's ramp missed X presses).
            if (input.switchWeapon() && !this.input.switchWeapon()) {
                this.driverSwitchPresses++;
            }
            this.input = input;
        }
    }

    /** Presses of the driver's weapon-switch key since the last call (server), for vehicles that use it for something else. */
    protected int takeDriverSwitchPresses() {
        int presses = this.driverSwitchPresses;
        this.driverSwitchPresses = 0;
        return presses;
    }

    private int driverSwitchPresses;

    public void processClientInput(Player player, VehicleInput input) {
        if (!this.level().isClientSide() || player.getVehicle() != this) {
            return;
        }
        if (this.hasVehicleWeapons()) {
            if (input.switchWeapon()) {
                this.selectWeaponFor(player, 1);
            }
            if (input.previousWeapon()) {
                this.selectWeaponFor(player, -1);
            }
            if (input.weaponSlot() >= 0 && input.weaponSlot() < this.vehicleData().defaults().weapons().size()) {
                this.selectWeaponSlot(player, input.weaponSlot());
            }
        }
        this.selectFallbackWeaponFor(player, input);
        VehicleWeaponInfo selectedWeapon = this.selectedWeapon(player);
        if (selectedWeapon != null && !this.isFreeLookInput(input) && this.canUseSelectedWeapon(player, selectedWeapon) && this.controlsTurret(player)) {
            this.setTurretAimFromView(player, this.getYRot(), player.getYRot(), player.getXRot(), 1.0F);
        }
        if (player == this.getControllingPassenger()) {
            this.input = input;
        }
    }

    public void refreshClientTurretAim(Entity passenger) {
        this.refreshClientTurretAim(passenger, 1.0F);
    }

    public void refreshClientTurretAim(Entity passenger, float partialTick) {
        if (!this.level().isClientSide()
                || !(passenger instanceof LivingEntity living)
                || passenger.getVehicle() != this
                || !this.hasVehicleWeapons()
                || clientFreeLookDown()) {
            return;
        }
        VehicleWeaponInfo selectedWeapon = this.selectedWeapon(living);
        if (this.vehicleData().defaults().turret().slewLimited()) {
            return;
        }
        if (selectedWeapon != null && this.canUseSelectedWeapon(living, selectedWeapon) && this.controlsTurret(living)) {
            // Aim from the frame-interpolated aircraft heading and view so the turret camera does not step once per tick.
            this.setTurretAimFromView(living, Mth.rotLerp(partialTick, this.yRotO, this.getYRot()),
                    living.getViewYRot(partialTick), living.getViewXRot(partialTick), partialTick);
            if (living == localClientPlayer()) {
                // The local gunner re-aims every frame; interpolating from the tick-start (server-synced) value made the
                // turret camera swing between the server and predicted aim every tick while the aircraft turned.
                this.turretYawO = this.turretYaw();
                this.turretPitchO = this.turretPitch();
            }
        }
    }

    private boolean isFreeLookInput(VehicleInput input) {
        return this.vehicleData().defaults().allowFreeCam() && input.freeLook();
    }

    /**
     * Points the turret along the gunner's view. On aircraft the turret rides the hull's pitch and roll, so the view is
     * first turned into hull space; otherwise a nose-down or banking helicopter swung the gun off the crosshair.
     */
    private void setTurretAimFromView(LivingEntity player, float vehicleYaw, float viewYaw, float viewPitch, float partialTick) {
        float turretYaw;
        float turretPitch;
        if (this.usesVehiclePoseTransform()) {
            Vec3 look = Vec3.directionFromRotation(viewPitch, viewYaw);
            Vector4d local = this.vehiclePoseRotation(partialTick).invert(new Matrix4d())
                    .transform(new Vector4d(look.x, look.y, look.z, 0.0D));
            turretYaw = (float) Math.toDegrees(Math.atan2(local.x, local.z));
            turretPitch = (float) -Math.toDegrees(Math.asin(Mth.clamp(local.y, -1.0D, 1.0D)));
        } else {
            turretYaw = -Mth.wrapDegrees(viewYaw - vehicleYaw);
            turretPitch = viewPitch;
        }
        int fallbackIndex = this.getPassengers().indexOf(player);
        if (fallbackIndex >= 0) {
            SeatInfo seat = this.seatForPassenger(player, fallbackIndex);
            // Seat limits are relative to the hull, like the client's view clamp.
            turretYaw = -Mth.clamp(-turretYaw, seat.minYaw(), seat.maxYaw());
            turretPitch = Mth.clamp(turretPitch, seat.minPitch(), seat.maxPitch());
        }
        if (this.vehicleData().defaults().turret().slewLimited()) {
            // A powered mount: the gunner sets where it should point, and tickTurretSlew turns it there at its rates.
            this.turretAimTargetYaw = Mth.wrapDegrees(turretYaw);
            this.turretAimTargetPitch = turretPitch;
            return;
        }
        this.entityData.set(DATA_TURRET_YAW, Mth.wrapDegrees(turretYaw));
        this.entityData.set(DATA_TURRET_PITCH, turretPitch);
    }

    /** Where a slew-limited turret is being turned to (the gunner's view), or NaN when nobody has aimed it. */
    private float turretAimTargetYaw = Float.NaN;
    private float turretAimTargetPitch = Float.NaN;

    /** Server: turns a slew-limited turret toward its gunner's aim at the data's traverse and elevation rates. */
    private void tickTurretSlew() {
        var turret = this.vehicleData().defaults().turret();
        if (!this.level().isClientSide() && turret.slewLimited() && this.turretTravelLock()) {
            // Stowed for travel: the gun goes back to its lock, whatever the gunner looks at.
            this.turretAimTargetYaw = 0.0F;
            this.turretAimTargetPitch = 0.0F;
        } else if (!this.level().isClientSide() && turret.slewLimited()) {
            float[] lay = this.turretAutoLay();
            if (lay != null) {
                // The fire control lays the gun, whatever its gunner looks at.
                this.turretAimTargetYaw = Mth.wrapDegrees(lay[0]);
                this.turretAimTargetPitch = lay[1];
            } else if (this.getPassengers().isEmpty() && !Float.isNaN(this.turretAimTargetYaw)) {
                // Nobody is left to aim it: drop the last aim so it stops turning (and stops dirtying its synced angles).
                this.turretAimTargetYaw = Float.NaN;
                this.turretAimTargetPitch = Float.NaN;
                this.turretYawSpeed = 0.0F;
                this.turretPitchSpeed = 0.0F;
            }
        }
        if (this.level().isClientSide() || !turret.slewLimited() || Float.isNaN(this.turretAimTargetYaw)) {
            return;
        }
        float yaw = this.turretYaw();
        float pitch = this.turretPitch();
        this.turretAimTargetPitch = this.clampTurretPitch(yaw, this.turretAimTargetPitch);
        float yawStep = Mth.wrapDegrees(this.turretAimTargetYaw - yaw);
        float pitchStep = this.turretAimTargetPitch - pitch;
        float spinUp = this.turretSpinUpTicks();
        float drive = this.partAuthority(OBBInfo.Effect.TRAVERSE);
        if (turret.traverseRate() > 0.0F) {
            this.turretYawSpeed = slewSpeed(this.turretYawSpeed, yawStep, turret.traverseRate() * drive, spinUp);
            yawStep = Math.abs(yawStep) <= Math.abs(this.turretYawSpeed) ? yawStep : this.turretYawSpeed;
        }
        if (turret.elevationRate() > 0.0F) {
            this.turretPitchSpeed = slewSpeed(this.turretPitchSpeed, pitchStep, turret.elevationRate() * drive, spinUp);
            pitchStep = Math.abs(pitchStep) <= Math.abs(this.turretPitchSpeed) ? pitchStep : this.turretPitchSpeed;
        }
        if (yawStep != 0.0F) {
            this.entityData.set(DATA_TURRET_YAW, Mth.wrapDegrees(yaw + yawStep));
        }
        if (pitchStep != 0.0F) {
            this.entityData.set(DATA_TURRET_PITCH, pitch + pitchStep);
        }
    }

    /** Server: a slew-limited turret's present traverse and elevation speeds, degrees a tick (its drives' momentum). */
    private float turretYawSpeed;
    private float turretPitchSpeed;
    /** A turret's drive reaches its full rate in this many ticks, and brakes as hard. */
    public static final float TURRET_SPIN_UP_TICKS = 10.0F;
    /** Hand-traversed pedestal mount on the TOW Technical spins up and settles more crisply than a heavy tank turret. */
    public static final float PICKUP_TOW_SPIN_UP_TICKS = 4.0F;

    public float turretSpinUpTicks() {
        return "pickup_tow".equals(this.vehicleDataId().getPath()) ? PICKUP_TOW_SPIN_UP_TICKS : TURRET_SPIN_UP_TICKS;
    }

    /**
     * A heavy drive's speed toward an aim {@code error} degrees away: it reaches its {@code rate} in {@code spinUpTicks},
     * no faster than lets it brake to a stop on the aim at the same rate (v = sqrt(2 a d)), so the turret starts, runs and
     * settles like a mass being driven, not at the mouse's speed (the user's review, 2026-11-18).
     */
    static float slewSpeed(float speed, float error, float rate, float spinUpTicks) {
        float accel = rate / spinUpTicks;
        float wanted = Math.signum(error) * Math.min(rate, (float) Math.sqrt(2.0F * accel * Math.abs(error)));
        return speed + Mth.clamp(wanted - speed, -accel, accel);
    }

    /**
     * Server: where a fire control lays a slew-limited turret this tick instead of the gunner's view, as {turret yaw,
     * turret pitch} in the turret's own terms (pitch negative is up), or null to follow the gunner (the PLZ-05).
     */
    @Nullable
    protected float[] turretAutoLay() {
        return null;
    }

    /**
     * Server: the pitch a slew-limited turret may be laid to at this turret yaw (both in the turret's own terms, pitch
     * negative is up): a tank's gun can't depress into its hull (the YX-100's). Called with the turret's present
     * yaw each tick, so the gun rises as the turret swings into the arc.
     */
    protected float clampTurretPitch(float turretYaw, float pitch) {
        return pitch;
    }

    /** Whether the vehicle's weapons can fire now (a towed gun only once it is deployed). */
    protected boolean canFireWeapons() {
        return true;
    }

    /**
     * Whether this one weapon can fire now (the PLZ-05's gun only at a halt, its roof gun on the move; a swimming BMP-2's
     * ATGM not at all).
     */
    protected boolean canFireWeapon(VehicleWeaponInfo weapon) {
        if (this.amphibiousAfloat()) {
            int slot = this.vehicleData().defaults().weapons().indexOf(weapon);
            if (this.vehicleData().amphibious().noFireSlots().contains(slot)) {
                return false;
            }
        }
        return this.canFireWeapons();
    }

    /**
     * How readily the hull answers its controls, from its mass (the user's rule of 2026-11-17: a tank feels heavy):
     * sqrt(12 t / mass), 1 for a 12-tonne hull, about 1.1 for the 10-tonne LAV-150, 0.6 for the 35-tonne PLZ-05, under
     * 0.5 for the YX-100. Heavier hulls gain and lose speed more slowly, coast further, brake longer and steer more
     * lazily; their top speed is kept. 1 when the data gives no mass.
     */
    public double inertia() {
        double tuned = this.vehicleData().handling().inertia();
        return Double.isNaN(tuned) ? inertiaOf(this.vehicleData().mass()) : tuned;
    }

    /**
     * The mass the drive has to move, in tonnes: the hull's own, plus whatever it pulls (the FSV-6's tow,
     * {@code SupportVehicleEntity}). NaN when the data gives no mass.
     */
    public double drivenMass() {
        return this.vehicleData().mass();
    }

    /**
     * {@link #inertia()} for the drive: from {@link #drivenMass()}, so a load on the hitch makes the tractor slower to
     * pull away, stop and turn. The hull's suspension and the crew's feel ({@code VehicleFeel}) keep {@link #inertia()}.
     */
    public double driveInertia() {
        // A tuned inertia ("handling"), scaled down by a load on the hitch as the mass-derived one is.
        return this.inertia() * inertiaOf(this.drivenMass()) / inertiaOf(this.vehicleData().mass());
    }

    private static double inertiaOf(double mass) {
        return Double.isNaN(mass) || mass <= 0.0D ? 1.0D : Mth.clamp(Math.sqrt(12.0D / mass), 0.4D, 1.15D);
    }

    /** A land vehicle that swims, swimming now: its hull floats with its waterline at the surface. */
    public boolean amphibiousAfloat() {
        var amphibious = this.vehicleData().amphibious();
        return amphibious.swims() && !this.onGroundBelowKeel() && this.waterAbove(this.getBoundingBox().minY + amphibious.waterline() * 0.4D);
    }

    /** Solid ground right under the hull (wading in the shallows, not swimming). */
    private boolean onGroundBelowKeel() {
        return this.onGround() && !this.waterAbove(this.getBoundingBox().minY + this.vehicleData().amphibious().waterline() * 0.9D);
    }

    /** Client: the bow wave and the wake of a swimming land vehicle making way. */
    private void tickAmphibiousWave() {
        double moved = Math.sqrt((this.getX() - this.xo) * (this.getX() - this.xo) + (this.getZ() - this.zo) * (this.getZ() - this.zo));
        if (moved < 0.02D || !this.amphibiousAfloat()) {
            return;
        }
        double front = 0.0D, back = 0.0D, beam = this.getBbWidth() * 0.5D;
        for (OBBInfo.Box box : this.vehicleData().defaults().obb().boxes()) {
            if (box.part() == OBBInfo.Part.BODY) {
                front = Math.max(front, box.z() + box.halfDepth());
                back = Math.min(back, box.z() - box.halfDepth());
                beam = Math.max(beam, Math.abs(box.x()) + box.halfWidth());
            }
        }
        Vec3 forward = Vec3.directionFromRotation(0.0F, this.getYRot());
        Vec3 side = new Vec3(-forward.z, 0.0D, forward.x);
        double water = this.getBoundingBox().minY + this.vehicleData().amphibious().waterline();
        var random = this.random;
        int count = moved > 0.06D ? 3 : 1;
        // A blunt hull pushes a wave ahead of it that peels off both bow corners.
        Vec3 bow = this.position().add(forward.scale(front + 0.15D));
        for (int i = 0; i < count; i++) {
            double across = (random.nextDouble() - 0.5D) * beam * 2.0D;
            this.level().addParticle(net.minecraft.core.particles.ParticleTypes.SPLASH, bow.x + side.x * across, water + 0.15D, bow.z + side.z * across,
                    forward.x * 0.1D, 0.15D + random.nextDouble() * 0.15D, forward.z * 0.1D);
        }
        for (int sign = -1; sign <= 1; sign += 2) {
            Vec3 corner = this.position().add(forward.scale(front * 0.8D)).add(side.scale(sign * (beam + 0.1D)));
            this.level().addParticle(net.minecraft.core.particles.ParticleTypes.SPLASH, corner.x, water + 0.1D, corner.z,
                    side.x * sign * 0.15D, 0.12D, side.z * sign * 0.15D);
        }
        if (random.nextInt(3) == 0) {
            Vec3 stern = this.position().add(forward.scale(back - 0.3D));
            this.level().addParticle(net.minecraft.core.particles.ParticleTypes.BUBBLE_POP, stern.x + side.x * (random.nextDouble() - 0.5D) * beam,
                    water + 0.05D, stern.z + side.z * (random.nextDouble() - 0.5D) * beam, 0.0D, 0.02D, 0.0D);
        }
    }

    /** A slew-limited turret held at its travel lock (yaw 0, level) whatever its gunner aims at (a packed towed gun). */
    protected boolean turretTravelLock() {
        return false;
    }

    /**
     * Where a towing vehicle hitches this one, in vehicle data coordinates (blocks, +Z forward), or null to be towed by
     * the nose. A towed gun's tow eye is on its trail, so it is towed trail first (SupportVehicleEntity#tickTow).
     */
    @Nullable
    public Vec3 towEye() {
        return null;
    }

    /** Whether a towing vehicle may hitch this one now (it must also be empty). */
    public boolean canBeTowed() {
        return true;
    }

    /** Whether the driver's tow key (N) does something in this vehicle: hitching on the FSV-6, packing up a towed gun. */
    public boolean hasTowKeyAction() {
        return false;
    }

    /** The driver pressed the tow key (N). */
    public void towKey(ServerPlayer player) {
    }

    /** Whose tow key (N) this vehicle answers: the driver's, or a gun's crew where the key works the gun (the PLZ-05). */
    public boolean takesTowKeyFrom(net.minecraft.world.entity.player.Player player) {
        return this.getControllingPassenger() == player;
    }

    /**
     * The seat that works the turret now: its own seat, or its fallback (the driver) while nobody sits in it, so the
     * driver keeps the gun when alone and a gunner takes it over on boarding (fleet plan decision 2). Only a player (or
     * an enemy crewman) mans it: a mob carried in the gunner's seat leaves the gun with the driver.
     */
    public int turretSeat() {
        var turret = this.vehicleData().defaults().turret();
        if (!turret.hasFallbackSeat() || this.seatManned(turret.seatIndex()) || !this.turretFallsBack()) {
            return turret.seatIndex();
        }
        return turret.fallbackSeat();
    }

    /** Whether the turret's fallback seat takes it over while its own seat is empty (not while a gun is on automatic). */
    protected boolean turretFallsBack() {
        return true;
    }

    private boolean seatManned(int seat) {
        var passengers = this.getPassengers();
        for (int i = 0; i < passengers.size(); i++) {
            if (canCrewVehicle(passengers.get(i)) && this.seatIndexForPassenger(passengers.get(i), i) == seat) {
                return true;
            }
        }
        return false;
    }

    /** Whether a seat may use a weapon: the turret's weapons follow the turret to its fallback seat. */
    public boolean weaponUsableBySeat(VehicleWeaponInfo weapon, int seat) {
        int weaponSeat = weapon.seatIndex();
        var turret = this.vehicleData().defaults().turret();
        if (weaponSeat >= 0 && turret.hasFallbackSeat() && weaponSeat == turret.seatIndex()) {
            weaponSeat = this.turretSeat();
        }
        return weaponSeat < 0 || weaponSeat == seat || this.outpostDriverStandsIn(seat, weaponSeat);
    }

    /**
     * A pillager outpost's driver works every gun on the vehicle while its own seat is empty: the yard sends one guard per
     * vehicle, and the pickups' guns are in the bed (seat 2), out of the driver's reach otherwise.
     */
    private boolean outpostDriverStandsIn(int seat, int weaponSeat) {
        LivingEntity driver = this.yardDriver;
        return driver != null && driver.getVehicle() == this && this.getSeatIndex(driver) == seat
                && !this.seatManned(weaponSeat);
    }

    /** With a turret, only its seat aims it; other armed seats (the Mi-28 pilot's rockets) overwrote the gunner's aim. */
    private boolean controlsTurret(LivingEntity player) {
        var turret = this.vehicleData().defaults().turret();
        return !turret.enabled() || this.seatIndexForPassenger(player, this.getPassengers().indexOf(player)) == this.turretSeat();
    }

    public boolean isPortCrewStation(int seatIndex) {
        return seatIndex >= 1 && seatIndex <= 3 && "ac130".equals(this.vehicleDataId().getPath());
    }

    private boolean shouldAlignDriverView(int seatIndex) {
        VehicleType type = this.vehicleData().defaults().vehicleType();
        if ((type != VehicleType.HELICOPTER && type != VehicleType.AIRCRAFT)
                || seatIndex < 0
                || seatIndex >= this.vehicleData().defaults().seats().size()) {
            return false;
        }
        return this.vehicleData().defaults().seats().get(seatIndex).driver();
    }

    private void alignPassengerViewToVehicle(Entity passenger, int seatIndex) {
        if (!(passenger instanceof LivingEntity living) || !(this.shouldAlignDriverView(seatIndex) || this.isPortCrewStation(seatIndex))) {
            return;
        }
        float yaw = this.getYRot() - (this.isPortCrewStation(seatIndex) ? 90.0F : 0.0F);
        float pitch = this.cameraPitch(1.0F);
        living.setYRot(yaw);
        living.yRotO = yaw;
        living.setYHeadRot(yaw);
        living.yHeadRotO = yaw;
        living.yBodyRot = yaw;
        living.yBodyRotO = yaw;
        living.setXRot(pitch);
        living.xRotO = pitch;
        if (this.level().isClientSide() && living == localClientPlayer()) {
            syncClientMousePosition();
        }
    }

    public void changeSeat(ServerPlayer player) {
        if (player.getVehicle() != this) {
            return;
        }
        int seatCount = this.vehicleData().defaults().seats().size();
        if (seatCount < 2) {
            return;
        }
        int fallbackIndex = this.getPassengers().indexOf(player);
        int currentSeat = this.seatIndexForPassenger(player, fallbackIndex);
        for (int offset = 1; offset < seatCount; offset++) {
            int nextSeat = (currentSeat + offset) % seatCount;
            if (!this.isSeatOccupied(nextSeat, player)) {
                this.claimMountedSeat(player, nextSeat);
                this.input = VehicleInput.EMPTY;
                this.alignPassengerViewToVehicle(player, nextSeat);
                this.syncSeatAssignments();
                return;
            }
        }
    }

    @Override
    public void tick() {
        ttv.migami.jeg.vehicle.util.LargeVehicles.track(this);
        ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.track(this);
        this.tickDoors();
        this.rotaryGunAngleO = this.rotaryGunAngle;
        this.rotaryGunAngle += this.rotaryGunSpin() * this.rotaryGunSpin() * 54.0F;
        if (this.rotaryGunAngle >= 360.0F) {
            this.rotaryGunAngle -= 360.0F;
            this.rotaryGunAngleO -= 360.0F;
        }
        if (this.drawsTurretFromSnapshots()) {
            this.turretYawO = this.turretYawSnap;
            this.turretPitchO = this.turretPitchSnap;
            this.turretYawSnap = this.turretYaw();
            this.turretPitchSnap = this.turretPitch();
            if (this.tickCount <= 1) {
                this.turretYawO = this.turretYawSnap;
                this.turretPitchO = this.turretPitchSnap;
            }
        } else {
            this.turretYawO = this.turretYaw();
            this.turretPitchO = this.turretPitch();
        }
        this.propellerRotO = this.propellerRot();
        if (this.level().isClientSide() && !this.shouldRunClientPrediction()) {
            this.hasPredictedRoll = false;
        }
        this.rollO = this.roll();
        SyncedStateInterpolation interpolation = this.syncedStateInterpolation();
        if (interpolation != null) {
            interpolation.interpolate();
        }
        this.updateLastTickMovementSpeed();
        super.tick();
        this.tickTurretSlew();
        this.followTurretWithEntityBox();
        if (this.level().isClientSide()) {
            this.updateClientCabDoorEvents();
            this.tickPartEffects();
            this.tickDamageEffects();
            this.tickTrackTravel();
            if (this.vehicleData().amphibious().swims()) {
                this.tickAmphibiousWave();
            }
        } else if (this.groundSounds() != null) {
            boolean running = this.groundEngineRunning();
            if (this.entityData.get(DATA_GROUND_ENGINE) != running) {
                this.entityData.set(DATA_GROUND_ENGINE, running);
            }
            int hold = this.groundSounds().driveStartTicks();
            if (hold > 0) {
                int elapsed = running ? Math.min(hold, this.entityData.get(DATA_GROUND_STARTUP) + 1) : 0;
                if (this.entityData.get(DATA_GROUND_STARTUP) != elapsed) {
                    this.entityData.set(DATA_GROUND_STARTUP, elapsed);
                }
            }
        }
        if (this.isWrecked()) {
            // A wreck only falls, burns and breaks apart: no controls, weapons, repairs or recharging.
            if (this.level() instanceof ServerLevel serverLevel) {
                this.tickWreck(serverLevel);
            }
            return;
        }
        if (this.level().isClientSide() && this.dismountLerpSuppressionTicks > 0) {
            this.dismountLerpSuppressionTicks--;
        }
        if (this.level() instanceof ServerLevel && this.isVehicle() && this.entityTags().contains("jeg_outpost_vehicle"))
            OutpostReplacements.driver(this, false);
        this.applyPassengerYaw();
        if (!this.level().isClientSide()) {
            if (this.tickCount % 10 == 0) {
                this.evictMobsFromDriverSeats();
            }
            this.clearStaleDriverInput();
            if (!this.isSlung()) {
                // On a helicopter's sling the rope moves it (ChinookSling), not its own drive or gravity.
                this.tickServerMovement();
            }
            this.sendFarAircraftSound();
            this.tickHelicopterRotorGroundDamage();
            this.tickRammingDamage();
            this.tickVehicleEntityCollisionResolution();
            this.tickMissileLock();
            this.tickWeaponReload();
            this.tickServerWeapon();
            this.tickDecoyCooldown();
            this.tickPendingFlareDecoys();
            this.tickInventoryEnergyRecharge();
            this.tickAutoRepair();
            this.tickRecentDismountStateSync();
            this.tickDriverStateSync();
            if (this.ammoStateDue()) {
                this.entityData.set(DATA_RIFLE_AMMO, this.countRifleAmmo());
                this.syncSelectedWeaponAmmoState();
                this.entityData.set(DATA_FLARE_AMMO, this.countAmmo(FLARE_AMMO));
            }
            this.entityData.set(DATA_DECOY_COOLDOWN, this.decoyCooldown);
        } else if (this.shouldRunClientPrediction()) {
            VehicleType type = this.vehicleData().defaults().vehicleType();
            if (!this.clientPredicting && type == VehicleType.HELICOPTER) {
                this.seedHelicopterPrediction();
            }
            this.clientPredicting = true;
            if (this.isJet()) {
                // A former gunner's pose would otherwise resume on dismount, when vanilla packets omit roll.
                this.jetObserved = false;
                this.jetObservedSteps = 0;
                this.jetFlight.tick(false);
            } else if (type == VehicleType.BOAT) {
                this.tickClientPredictedBoatMovement();
            } else if (type == VehicleType.HELICOPTER) {
                this.tickClientPredictedHelicopterMovement();
            } else {
                this.tickClientPredictedLandMovement();
            }
        } else {
            if (this.clientPredicting && this.level().isClientSide()
                    && this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER
                    && (this.getInterpolation() == null || !this.getInterpolation().hasActiveInterpolation())) {
                // The pilot just got up: until the server's states arrive, it flies on as it was flying. Left standing,
                // it stalled a frame and surged to catch up (the CH-47 at 21 m/s, 2026-11-25).
                Vec3 velocity = this.getDeltaMovement();
                this.setPos(this.getX() + velocity.x, this.getY() + velocity.y, this.getZ() + velocity.z);
            }
            this.clientPredicting = false;
        }
        if (this.keepsCameraLevel()) {
            this.tickHelicopterCameraPitch();
        }
        if (this.level().isClientSide() && this.isJet()) {
            this.tickJetClientVisuals();
        }
        this.tickObbEntityCollisionSupport();
    }

    /** Engine exhausts, the right wing's root and the GAU-8's muzzle, in the jet's own space. */
    private static final double[] JET_LEFT_EXHAUST = {1.65D, 3.4D, -4.6D};
    private static final double[] JET_RIGHT_EXHAUST = {-1.65D, 3.4D, -4.6D};
    private static final double[] JET_WING_ROOT = {-3.2D, 2.5D, -0.6D};
    private static final double[] JET_GUN_MUZZLE = {-0.14D, 1.7D, 8.4D};
    /** The A-10's gun sits low in the nose and points this many degrees below it, as the real GAU-8 does. */
    private static final double JET_GUN_DEPRESSION_DEGREES = 2.0D;
    private static final double[][] JET_WINGTIPS = {{8.7D, 2.5D, 0.4D}, {-8.7D, 2.5D, 0.4D}};
    /** Points along the top of both wings where a hard bank shows vapour. */
    private static final double[][] JET_WING_VAPOUR = {
            {3.5D, 2.9D, 0.0D}, {5.5D, 2.9D, 0.2D}, {7.5D, 2.8D, 0.3D},
            {-3.5D, 2.9D, 0.0D}, {-5.5D, 2.9D, 0.2D}, {-7.5D, 2.8D, 0.3D}
    };

    /** Where a point of the jet is now, in the world. */
    private Vec3 jetPoint(double[] local) {
        return this.position().add(this.rotateLocalOffsetWithPose(local[0], local[1], local[2], 1.0F));
    }

    /**
     * Client side: the GAU-8's barrels spin up while it fires and run down after, its gas streams off the nose, the
     * wingtips pull vapour in hard turns, and battle damage smokes, leaks and burns.
     */
    private void tickJetEffects() {
        boolean gunFiring = this.isJetGunFiring();
        this.jetGunAngleO = this.jetGunAngle;
        this.jetGunSpin = gunFiring ? Math.min(1.0F, this.jetGunSpin + 0.25F) : Math.max(0.0F, this.jetGunSpin - 0.03F);
        // Seven barrels (alike every 51 degrees): kept under half that a tick so they read as spinning, not strobing.
        this.jetGunAngle += this.jetGunSpin * 24.0F;
        if (this.jetGunAngle >= 360.0F) {
            this.jetGunAngle -= 360.0F;
            this.jetGunAngleO -= 360.0F;
        }
        Vec3 moved = this.position().subtract(this.xo, this.yo, this.zo);
        double acceleration = moved.subtract(this.jetLastMove).length();
        this.jetLastMove = moved;
        if (this.isWrecked()) {
            return;
        }
        if (gunFiring) {
            // The gun's gas: a thick grey cloud off the nose. Some keeps pace with the jet for a moment and rolls back
            // over the canopy, the rest hangs in the air behind as a trail.
            // Real smoke (SmokeFx), 2026-11-19.
            this.jetSmoke(JET_GUN_MUZZLE, 3, ttv.migami.jeg.vehicle.effect.SmokeFx.GREY, 1.7F, 0.85D);
            this.jetSmoke(JET_GUN_MUZZLE, 2, ttv.migami.jeg.vehicle.effect.SmokeFx.GREY, 1.4F, 0.2D);
        } else if (this.jetGunSpin > 0.3F && this.tickCount % 3 == 0) {
            this.jetSmoke(JET_GUN_MUZZLE, 1, ttv.migami.jeg.vehicle.effect.SmokeFx.GREY, 0.6F, 0.5D);
        }
        // A hard bank at speed streams vapour over the top of the wings, heavier the steeper the bank.
        float bank = Math.abs(Mth.wrapDegrees(this.roll()));
        double speedScale = this.jetTopSpeed() / JetFlight.REFERENCE_TOP_SPEED;
        if (!this.onGround() && moved.length() > 1.8D * speedScale && bank > 40.0F && bank < 140.0F) {
            int puffs = bank > 60.0F ? 2 : 1;
            for (double[] point : JET_WING_VAPOUR) {
                this.jetSmoke(point, puffs, ttv.migami.jeg.vehicle.effect.SmokeFx.WHITE, 0.9F, 0.02D);
            }
        }
        // Hard turns pull condensation off the wingtips (above about three and a half g).
        if (!this.onGround() && moved.length() > 1.9D * speedScale && acceleration > 0.11D * speedScale) {
            for (double[] tip : JET_WINGTIPS) {
                this.jetSmoke(tip, 2, ttv.migami.jeg.vehicle.effect.SmokeFx.WHITE, 0.45F, 0.05D);
            }
        }
    }

    /**
     * A jet's battle damage, drawn from its own engines and wing rather than the box around it: a grey plume from the
     * right engine below 60%, thick smoke, sparks and a fuel leak from the wing below 35%, and the engines on fire under
     * a black trail below 15% and while it goes down.
     */
    private void tickJetDamageEffects(float ratio, int wreck) {
        // Real smoke and flame trailing behind (SmokeFx), not vanilla's sprites (the user's review, 2026-11-19).
        if (wreck == WRECK_BURNING) {
            for (int i = 0; i < 3; i++) {
                double[] point = {(this.random.nextDouble() - 0.5D) * 12.0D, 2.0D + this.random.nextDouble() * 1.5D, (this.random.nextDouble() - 0.5D) * 12.0D};
                ttv.migami.jeg.vehicle.effect.SmokeFx.emit(this.level(), this.jetPoint(point), new Vec3(0.0D, 0.05D, 0.0D),
                        ttv.migami.jeg.vehicle.effect.SmokeFx.FIRE, 1.6F);
            }
            ttv.migami.jeg.vehicle.effect.SmokeFx.emit(this.level(), this.jetPoint(JET_RIGHT_EXHAUST), new Vec3(0.0D, 0.12D, 0.0D),
                    ttv.migami.jeg.vehicle.effect.SmokeFx.BLACK, 2.0F);
            return;
        }
        if (wreck == WRECK_GOING_DOWN || ratio < 0.15F) {
            this.jetSmoke(JET_RIGHT_EXHAUST, 3, ttv.migami.jeg.vehicle.effect.SmokeFx.FIRE, 1.2F);
            this.jetSmoke(JET_WING_ROOT, 2, ttv.migami.jeg.vehicle.effect.SmokeFx.FIRE, 1.0F);
            this.jetSmoke(JET_RIGHT_EXHAUST, 2, ttv.migami.jeg.vehicle.effect.SmokeFx.BLACK, 1.4F);
            if (wreck == WRECK_GOING_DOWN) {
                this.jetSmoke(JET_LEFT_EXHAUST, 2, ttv.migami.jeg.vehicle.effect.SmokeFx.FIRE, 1.2F);
            }
            return;
        }
        if (ratio < 0.35F) {
            this.jetSmoke(JET_RIGHT_EXHAUST, 2, ttv.migami.jeg.vehicle.effect.SmokeFx.DARK, 1.2F);
            this.jetSmoke(JET_WING_ROOT, 1, ttv.migami.jeg.vehicle.effect.SmokeFx.GREY, 0.8F);
            if (this.random.nextInt(6) == 0) {
                Vec3 at = this.jetPoint(JET_RIGHT_EXHAUST);
                for (int i = 0; i < 5; i++) {
                    this.level().addParticle(ParticleTypes.ELECTRIC_SPARK, at.x, at.y, at.z, (this.random.nextDouble() - 0.5D) * 0.5D,
                            this.random.nextDouble() * 0.35D, (this.random.nextDouble() - 0.5D) * 0.5D);
                }
            }
            return;
        }
        this.jetSmoke(JET_RIGHT_EXHAUST, 1, ttv.migami.jeg.vehicle.effect.SmokeFx.GREY, 1.0F);
    }

    /** Puffs laid back along this tick's path from a point on the jet, so the trail stays unbroken at speed. */
    private void jetSmoke(double[] local, int count, int kind, float scale) {
        this.jetSmoke(local, count, kind, scale, 0.0D);
    }

    /** As above, each puff keeping {@code drift} of the jet's own motion for a moment (gun gas rolling back over it). */
    private void jetSmoke(double[] local, int count, int kind, float scale, double drift) {
        Vec3 now = this.jetPoint(local);
        Vec3 moved = this.position().subtract(this.xo, this.yo, this.zo);
        for (int i = 0; i < count; i++) {
            double t = (i + this.random.nextDouble()) / count;
            ttv.migami.jeg.vehicle.effect.SmokeFx.emit(this.level(), now.subtract(moved.scale(t)),
                    moved.scale(drift).add(this.random.nextGaussian() * 0.02D, 0.02D, this.random.nextGaussian() * 0.02D), kind, scale);
        }
    }

    /** Fans, gear and the chase camera, on every client; prediction stops when the pilot's client no longer flies it. */
    private void tickJetClientVisuals() {
        if (!this.shouldRunClientPrediction()) {
            this.jetFlight.stopPredicting();
        }
        this.jetFanRotO = this.jetFanRot;
        // The fans spin up with the engines and windmill faster with airspeed: flat out about 95 degrees a tick. That fast
        // they would strobe, so VehicleFanBlurLayer smears them into a blurred disc.
        float spool = this.jetSpool();
        float airspeed = (float) Mth.clamp(this.getDeltaMovement().length() / this.jetTopSpeed(), 0.0D, 1.0D);
        this.jetFanRate = spool > 0.001F ? 3.0F + 70.0F * spool * spool + 22.0F * airspeed : 6.0F * airspeed;
        this.jetFanRot += this.jetFanRate;
        if (this.jetFanRot >= 360.0F) {
            this.jetFanRot -= 360.0F;
            this.jetFanRotO -= 360.0F;
        }
        // The wheels roll with the ground going by, and run down once off it. Capped below where they would strobe.
        this.jetWheelRotO = this.jetWheelRot;
        double groundSpeed = this.onGround() ? this.getDeltaMovement().horizontalDistance() : 0.0D;
        this.jetWheelRot += (float) Math.min(Math.toDegrees(groundSpeed / JET_WHEEL_RADIUS), 40.0D);
        if (this.jetWheelRot >= 360.0F) {
            this.jetWheelRot -= 360.0F;
            this.jetWheelRotO -= 360.0F;
        }
        this.jetGearShownO = this.jetGearShown;
        this.jetGearShown = Mth.approach(this.jetGearShown, this.jetGear(), 0.05F);
        this.jetSpeedBrakeShownO = this.jetSpeedBrakeShown;
        this.jetSpeedBrakeShown = Mth.approach(this.jetSpeedBrakeShown, this.jetSpeedBrake(), 0.1F);
        this.tickJetEffects();
        org.joml.Quaterniond pose = JetFlight.pose(this.getYRot(), this.getXRot(), this.roll());
        if (this.jetChaseRotation == null) {
            this.jetChaseRotation = new org.joml.Quaterniond(pose);
        }
        this.jetChaseRotationO = new org.joml.Quaterniond(this.jetChaseRotation);
        this.jetChaseRotation.slerp(pose, JET_CHASE_CAMERA_FOLLOW);
    }

    @Override
    public void move(MoverType type, Vec3 pos) {
        boolean wasVerticallySupported = this.onGround() || this.verticalCollisionBelow;
        int unsupportedTicksBeforeMove = this.unsupportedVehicleTicks;
        Vec3 before = this.position();
        Vec3 velocityBeforeMove = this.getDeltaMovement();
        super.move(type, pos);
        Vec3 actualMovement = this.position().subtract(before);
        actualMovement = this.stopAtVehicleEntityImpact(before, pos, actualMovement, velocityBeforeMove);
        this.applyVehicleImpactDamage(pos, actualMovement, wasVerticallySupported, unsupportedTicksBeforeMove);
        if (this.isSlung()) {
            this.resetAirborneImpactTracking();
        } else {
            if (!this.onGround() && !this.verticalCollisionBelow && unsupportedTicksBeforeMove == 0 && Double.isNaN(this.airborneStartY)) {
                this.airborneStartY = before.y();
                this.airborneMaxY = Math.max(before.y(), this.getY());
            }
            this.updateVehicleSupportTicks();
        }
    }

    private void resetAirborneImpactTracking() {
        this.unsupportedVehicleTicks = 0;
        this.airborneStartY = Double.NaN;
        this.airborneMaxY = Double.NaN;
    }

    private void updateLastTickMovementSpeed() {
        Vec3 movement = this.getDeltaMovement();
        this.lastTickHorizontalSpeed = new Vec3(movement.x, 0.0D, movement.z).length();
        this.lastTickVerticalSpeed = movement.y + 0.06D;
        this.lastTickSpeed = new Vec3(movement.x, this.lastTickVerticalSpeed, movement.z).length();
    }

    private void applyVehicleImpactDamage(Vec3 requestedMovement, Vec3 actualMovement, boolean wasVerticallySupported, int unsupportedTicksBeforeMove) {
        if (this.level().isClientSide()
                || this.vehicleData().defaults().collisionLevel() == CollisionLevel.NONE
                || this.ramDamageCooldown > 0
                || this.boatBeachingTicks > 0) {
            // Running a boat up a beach on purpose isn't a crash.
            return;
        }
        VehicleType vehicleType = this.vehicleData().defaults().vehicleType();
        if (this.isJet()) {
            this.jetFlight.onHullImpact(requestedMovement, wasVerticallySupported);
            return;
        }
        if (vehicleType == VehicleType.HELICOPTER || vehicleType == VehicleType.AIRCRAFT) {
            this.applyAirVehicleImpactDamage(vehicleType, requestedMovement, wasVerticallySupported);
            return;
        }
        boolean landVehicle = vehicleType == VehicleType.LAND;
        boolean supportedAfterMove = this.onGround() || this.verticalCollisionBelow;
        int fallAirborneTicks = landVehicle ? LAND_VEHICLE_FALL_DAMAGE_AIRBORNE_TICKS : 8;
        double trackedFallDistance = this.currentAirborneDropDistance();
        boolean hadTrackedFall = unsupportedTicksBeforeMove >= fallAirborneTicks || trackedFallDistance > VEHICLE_FALL_IMPACT_SAFE_DROP;
        boolean downwardImpact = requestedMovement.y < -LAND_VEHICLE_FALL_DAMAGE_MIN_VERTICAL_SPEED
                || this.verticalCollision && requestedMovement.y < actualMovement.y - LAND_VEHICLE_FALL_DAMAGE_MIN_VERTICAL_SPEED;
        boolean landedAfterFall = hadTrackedFall
                && supportedAfterMove
                && downwardImpact;
        double fallDistance = landedAfterFall ? trackedFallDistance : 0.0D;
        Vec3 requestedHorizontal = new Vec3(requestedMovement.x(), 0.0D, requestedMovement.z());
        boolean landBodyImpact = landVehicle && this.isLandVehicleBodyImpact(requestedMovement, actualMovement);
        double horizontalImpactSpeed = this.horizontalCollision
                ? requestedHorizontal.subtract(actualMovement.x(), 0.0D, actualMovement.z()).horizontalDistance()
                : 0.0D;
        if (landBodyImpact) {
            horizontalImpactSpeed = Math.max(horizontalImpactSpeed, requestedHorizontal.length());
        }
        if (landVehicle && unsupportedTicksBeforeMove > 0 && !landBodyImpact) {
            horizontalImpactSpeed = 0.0D;
        }
        double verticalImpactSpeed = this.verticalCollision && !wasVerticallySupported ? Math.abs(requestedMovement.y() - actualMovement.y()) : 0.0D;
        if (landedAfterFall) {
            double fallDurationBonus = Math.max(0, unsupportedTicksBeforeMove - fallAirborneTicks) * 0.015D;
            verticalImpactSpeed = Math.max(verticalImpactSpeed, Math.abs(requestedMovement.y) + fallDurationBonus);
        }
        if (landVehicle && (unsupportedTicksBeforeMove < LAND_VEHICLE_FALL_DAMAGE_AIRBORNE_TICKS || fallDistance <= VEHICLE_FALL_IMPACT_SAFE_DROP) && !landedAfterFall) {
            verticalImpactSpeed = 0.0D;
        }
        float damage = this.vehicleImpactDamage(horizontalImpactSpeed, verticalImpactSpeed, fallDistance);
        if (damage <= 0.0F) {
            return;
        }
        DamageSource source = this.vehicleStrikeDamageSource();
        if (!this.hurtVehicleStrikeWithArmor(source, damage)) {
            return;
        }
        this.ramDamageCooldown = VEHICLE_IMPACT_DAMAGE_COOLDOWN_TICKS;
        Direction bounceDirection = this.impactBounceDirection(requestedMovement);
        if (this.verticalCollision) {
            this.bounceVertical(bounceDirection);
        }
        if (this.horizontalCollision) {
            this.bounceHorizontal(bounceDirection);
        }
        this.enginePower *= 0.8D;
        this.needsSync = true;
    }

    private void applyAirVehicleImpactDamage(VehicleType vehicleType, Vec3 requestedMovement, boolean wasVerticallySupported) {
        // Sitting on the ground, gravity keeps pressing the hull into it; that is resting, not landing. Counting it as an
        // impact bounced parked helicopters, chipped their health and clanked every few ticks.
        boolean landing = this.verticalCollision && !wasVerticallySupported;
        if (!landing && !this.horizontalCollision) {
            return;
        }
        float damageAmount = this.airVehicleImpactDamage(vehicleType, landing);
        if (damageAmount <= 0.0F) {
            return;
        }
        this.resetAirborneImpactTracking();
        this.ramDamageCooldown = VEHICLE_IMPACT_DAMAGE_COOLDOWN_TICKS;
        Direction bounceDirection = this.impactBounceDirection(requestedMovement);
        if (landing) {
            this.bounceVertical(bounceDirection);
        }
        if (this.horizontalCollision) {
            this.bounceHorizontal(bounceDirection);
            this.enginePower *= 0.8D;
        }
        this.needsSync = true;

        // Both hurt paths play the strike sound once health actually drops, so armor-absorbed bumps stay silent.
        DamageSource source = this.vehicleStrikeDamageSource();
        if (vehicleType == VehicleType.HELICOPTER && this.lastTickSpeed >= HELICOPTER_FATAL_IMPACT_SPEED) {
            this.hurtVehicleIgnoringArmor(source, Math.max(damageAmount, this.maxVehicleHealth() + 1.0F));
            return;
        }
        this.hurtVehicleStrikeWithArmor(source, damageAmount);
    }

    private float airVehicleImpactDamage(VehicleType vehicleType, boolean landing) {
        double horizontalImpactSpeed = this.horizontalCollision ? this.lastTickHorizontalSpeed : 0.0D;
        double verticalImpactSpeed = landing ? Math.abs(this.lastTickVerticalSpeed) : 0.0D;
        if (vehicleType == VehicleType.HELICOPTER) {
            if (landing) {
                // A hull that only rose a few centimetres (a skid nudged up by a block beside it, a lift-off wobble) cannot
                // come back down fast, whatever velocity it carried.
                verticalImpactSpeed = this.verticalCollisionBelow
                        ? Math.min(Math.max(0.0D, -this.lastTickVerticalSpeed), this.currentAirborneDropDistance())
                        : Math.max(0.0D, this.lastTickVerticalSpeed);
            }
            return (float) (this.vehicleImpactDamage(horizontalImpactSpeed, 0.0D, 0.0D)
                    + this.helicopterVerticalImpactDamage(verticalImpactSpeed));
        }
        double fallDistance = this.verticalCollision ? this.airVehicleEffectiveFallDistance(verticalImpactSpeed) : 0.0D;
        return this.vehicleImpactDamage(horizontalImpactSpeed, verticalImpactSpeed, fallDistance);
    }

    private double helicopterVerticalImpactDamage(double verticalImpactSpeed) {
        if (verticalImpactSpeed <= HELICOPTER_SAFE_DESCENT_SPEED) {
            return 0.0D;
        }
        double speedRange = HELICOPTER_MAX_DESCENT_SPEED - HELICOPTER_SAFE_DESCENT_SPEED;
        double t = speedRange <= 0.0D ? 1.0D : Mth.clamp((verticalImpactSpeed - HELICOPTER_SAFE_DESCENT_SPEED) / speedRange, 0.0D, 1.0D);
        return this.maxVehicleHealth() * HELICOPTER_VERTICAL_IMPACT_MAX_DAMAGE_RATIO * t * t;
    }

    private double airVehicleEffectiveFallDistance(double verticalImpactSpeed) {
        boolean uncontrolled = this.getControllingPassenger() == null;
        double damageThreshold = uncontrolled ? AIR_VEHICLE_UNCONTROLLED_IMPACT_DAMAGE_THRESHOLD : VEHICLE_VERTICAL_IMPACT_DAMAGE_THRESHOLD;
        if (verticalImpactSpeed <= damageThreshold) {
            return 0.0D;
        }
        double trackedFallDistance = this.currentAirborneDropDistance();
        if (trackedFallDistance <= VEHICLE_FALL_IMPACT_SAFE_DROP) {
            return trackedFallDistance;
        }
        double fullDropSpeed = uncontrolled ? AIR_VEHICLE_UNCONTROLLED_FULL_DROP_SPEED : AIR_VEHICLE_CONTROLLED_FULL_DROP_SPEED;
        double speedRange = fullDropSpeed - damageThreshold;
        double speedFactor = speedRange <= 0.0D ? 1.0D : Mth.clamp((verticalImpactSpeed - damageThreshold) / speedRange, 0.0D, 1.0D);
        return VEHICLE_FALL_IMPACT_SAFE_DROP + (trackedFallDistance - VEHICLE_FALL_IMPACT_SAFE_DROP) * speedFactor;
    }

    private Vec3 stopAtVehicleEntityImpact(Vec3 before, Vec3 requestedMovement, Vec3 actualMovement, Vec3 velocityBeforeMove) {
        boolean serverSide = !this.level().isClientSide();
        VehicleType type = this.vehicleData().defaults().vehicleType();
        if ((type == VehicleType.HELICOPTER || type == VehicleType.AIRCRAFT)
                || (!serverSide && !this.shouldRunClientPrediction())
                || this.noPhysics
                || this.isRemoved()
                || this.vehicleData().defaults().collisionLevel() == CollisionLevel.NONE
                || requestedMovement.lengthSqr() <= 1.0E-8D) {
            return actualMovement;
        }
        AABB currentBox = this.getBoundingBox();
        AABB previousBox = currentBox.move(before.subtract(this.position()));
        AABB sweptBox = this.sweptVehicleEntityCollisionBox(previousBox, currentBox);
        for (VehicleEntity target : this.level().getEntitiesOfClass(VehicleEntity.class, sweptBox.inflate(VEHICLE_ENTITY_COLLISION_SEARCH_EXPANSION))) {
            if (target == this || target.isRemoved() || target.noPhysics
                    || target.vehicleData().defaults().collisionLevel() == CollisionLevel.NONE) {
                continue;
            }
            AABB targetBox = target.getBoundingBox();
            boolean alreadyBroadlyOverlapping = previousBox.intersects(targetBox);
            if ((alreadyBroadlyOverlapping && !this.isMovingTowardVehicleImpact(target, requestedMovement))
                    || (!sweptBox.intersects(targetBox) && !this.vehicleEntityCollisionIntersects(target))) {
                continue;
            }
            this.setPos(before.x(), before.y(), before.z());
            this.setDeltaMovement(Vec3.ZERO);
            if (serverSide) {
                double relativeSpeed = this.vehicleRelativeCollisionSpeed(target, velocityBeforeMove, target.getDeltaMovement());
                target.setDeltaMovement(Vec3.ZERO);
                this.needsSync = true;
                target.needsSync = true;
                this.hurtMarked = true;
                target.hurtMarked = true;
                this.damageVehicleEntityCollision(target, relativeSpeed);
            }
            return Vec3.ZERO;
        }
        return actualMovement;
    }

    private AABB sweptVehicleEntityCollisionBox(AABB previousBox, AABB currentBox) {
        return new AABB(
                Math.min(previousBox.minX, currentBox.minX),
                Math.min(previousBox.minY, currentBox.minY),
                Math.min(previousBox.minZ, currentBox.minZ),
                Math.max(previousBox.maxX, currentBox.maxX),
                Math.max(previousBox.maxY, currentBox.maxY),
                Math.max(previousBox.maxZ, currentBox.maxZ));
    }

    private boolean isMovingTowardVehicleImpact(VehicleEntity target, Vec3 requestedMovement) {
        Vec3 toTarget = target.position().subtract(this.position());
        VehicleType type = this.vehicleData().defaults().vehicleType();
        VehicleType targetType = target.vehicleData().defaults().vehicleType();
        if (type == VehicleType.HELICOPTER || type == VehicleType.AIRCRAFT || targetType == VehicleType.HELICOPTER || targetType == VehicleType.AIRCRAFT) {
            return requestedMovement.dot(toTarget) > 0.0D;
        }
        return new Vec3(requestedMovement.x, 0.0D, requestedMovement.z).dot(new Vec3(toTarget.x, 0.0D, toTarget.z)) > 0.0D;
    }

    private void updateVehicleSupportTicks() {
        if (this.onGround() || this.verticalCollisionBelow) {
            this.resetAirborneImpactTracking();
        } else {
            if (Double.isNaN(this.airborneStartY)) {
                this.airborneStartY = this.getY();
                this.airborneMaxY = this.getY();
            } else {
                this.airborneMaxY = Math.max(this.airborneMaxY, this.getY());
            }
            this.unsupportedVehicleTicks = Math.min(this.unsupportedVehicleTicks + 1, 100);
        }
    }

    private double currentAirborneDropDistance() {
        double startY = Double.isNaN(this.airborneStartY) ? this.yo : this.airborneStartY;
        double maxY = Double.isNaN(this.airborneMaxY) ? startY : Math.max(this.airborneMaxY, startY);
        return Math.max(0.0D, maxY - this.getY());
    }

    private boolean isLandVehicleBodyImpact(Vec3 requestedMovement, Vec3 actualMovement) {
        Vec3 requestedHorizontal = new Vec3(requestedMovement.x(), 0.0D, requestedMovement.z());
        double requestedSpeed = requestedHorizontal.length();
        if (requestedSpeed < LAND_VEHICLE_BODY_IMPACT_MIN_SPEED) {
            return false;
        }
        double actualSpeed = new Vec3(actualMovement.x(), 0.0D, actualMovement.z()).length();
        if (actualSpeed / requestedSpeed > LAND_VEHICLE_BODY_IMPACT_MAX_MOVED_RATIO) {
            return false;
        }
        AABB box = this.getBoundingBox();
        double height = box.getYsize();
        double lowerOffset = Mth.clamp(height * 0.45D, 0.75D, 1.35D);
        double upperInset = Mth.clamp(height * 0.10D, 0.05D, 0.25D);
        double minY = Math.min(box.minY + lowerOffset, box.maxY - 0.15D);
        double maxY = Math.max(minY + 0.15D, box.maxY - upperInset);
        AABB bodyProbe = new AABB(box.minX, minY, box.minZ, box.maxX, Math.min(maxY, box.maxY), box.maxZ)
                .move(requestedHorizontal.normalize().scale(LAND_VEHICLE_BODY_IMPACT_PROBE_DISTANCE));
        return this.intersectsBlockCollision(bodyProbe);
    }

    private float vehicleImpactDamage(double horizontalImpactSpeed, double verticalImpactSpeed) {
        return this.vehicleImpactDamage(horizontalImpactSpeed, verticalImpactSpeed, 0.0D);
    }

    private float vehicleImpactDamage(double horizontalImpactSpeed, double verticalImpactSpeed, double fallDistance) {
        double horizontalDamage = this.horizontalImpactDamage(horizontalImpactSpeed);
        double verticalDamage = this.fallImpactDamage(fallDistance, verticalImpactSpeed);
        if (horizontalDamage <= 0.0D && verticalDamage <= 0.0D) {
            return 0.0F;
        }
        double damage = horizontalDamage + verticalDamage;
        return (float) (damage * this.vehicleCollisionWeight() * this.vehicleImpactDamageMultiplier(horizontalImpactSpeed, verticalImpactSpeed, fallDistance));
    }

    private double vehicleImpactDamageMultiplier(double horizontalImpactSpeed, double verticalImpactSpeed, double fallDistance) {
        double severity = Math.max(0.0D, fallDistance) / VEHICLE_IMPACT_MULTIPLIER_DROP_REFERENCE
                + Math.max(0.0D, horizontalImpactSpeed) / VEHICLE_IMPACT_MULTIPLIER_HORIZONTAL_REFERENCE
                + Math.max(0.0D, verticalImpactSpeed) / VEHICLE_IMPACT_MULTIPLIER_VERTICAL_REFERENCE;
        double curve = 1.0D - Math.exp(-severity);
        return VEHICLE_IMPACT_DAMAGE_MIN_MULTIPLIER + (1.0D - VEHICLE_IMPACT_DAMAGE_MIN_MULTIPLIER) * curve;
    }

    private double horizontalImpactDamage(double horizontalImpactSpeed) {
        if (horizontalImpactSpeed <= VEHICLE_HORIZONTAL_IMPACT_DAMAGE_THRESHOLD) {
            return 0.0D;
        }
        double lightImpact = Math.min(horizontalImpactSpeed, VEHICLE_HORIZONTAL_IMPACT_DAMAGE_LIGHT_END) - VEHICLE_HORIZONTAL_IMPACT_DAMAGE_THRESHOLD;
        double damage = lightImpact * VEHICLE_HORIZONTAL_IMPACT_LIGHT_DAMAGE_SCALE;
        if (horizontalImpactSpeed > VEHICLE_HORIZONTAL_IMPACT_DAMAGE_LIGHT_END) {
            double heavyImpact = horizontalImpactSpeed - VEHICLE_HORIZONTAL_IMPACT_DAMAGE_LIGHT_END;
            damage += heavyImpact * heavyImpact * VEHICLE_HORIZONTAL_IMPACT_HEAVY_DAMAGE_SCALE;
        }
        return damage;
    }

    private double fallImpactDamage(double fallDistance, double verticalImpactSpeed) {
        if (fallDistance <= VEHICLE_FALL_IMPACT_SAFE_DROP) {
            return 0.0D;
        }
        double lightDrop = Math.min(fallDistance, VEHICLE_FALL_IMPACT_LIGHT_DROP_END) - VEHICLE_FALL_IMPACT_SAFE_DROP;
        double damage = lightDrop * VEHICLE_FALL_IMPACT_LIGHT_DAMAGE_SCALE;
        if (fallDistance > VEHICLE_FALL_IMPACT_LIGHT_DROP_END) {
            double heavyDrop = fallDistance - VEHICLE_FALL_IMPACT_LIGHT_DROP_END;
            damage += heavyDrop * VEHICLE_FALL_IMPACT_HEAVY_LINEAR_SCALE
                    + Math.pow(heavyDrop, 1.25D) * VEHICLE_FALL_IMPACT_HEAVY_CURVE_SCALE;
        }
        double verticalImpact = Math.max(0.0D, verticalImpactSpeed - VEHICLE_VERTICAL_IMPACT_DAMAGE_THRESHOLD);
        damage += verticalImpact * verticalImpact * VEHICLE_FALL_IMPACT_SPEED_DAMAGE_SCALE;
        return damage;
    }

    private double vehicleCollisionWeight() {
        return switch (this.vehicleData().defaults().collisionLevel()) {
            case LIGHT -> 0.75D;
            case MEDIUM -> 1.0D;
            case HEAVY -> 1.25D;
            case NONE -> 0.0D;
        };
    }

    private Direction impactBounceDirection(Vec3 movement) {
        double x = Math.abs(movement.x());
        double y = Math.abs(movement.y());
        double z = Math.abs(movement.z());
        if (y >= x && y >= z) {
            return movement.y() < 0.0D ? Direction.UP : Direction.DOWN;
        }
        if (x >= z) {
            return movement.x() < 0.0D ? Direction.EAST : Direction.WEST;
        }
        return movement.z() < 0.0D ? Direction.SOUTH : Direction.NORTH;
    }

    DamageSource vehicleStrikeDamageSource() {
        Entity attacker = this.getControllingPassenger();
        return ModDamageTypes.causeVehicleStrikeDamage(this.level().registryAccess(), this, attacker == null ? this : attacker);
    }

    private void playVehicleStrikeSound() {
        this.playVehicleMetalHitSound(this.getSoundSource(), 1.0F);
    }

    private void playVehicleDamageSound(boolean penetrated) {
        this.playVehicleMetalHitSound(SoundSource.PLAYERS, penetrated ? 0.85F : 1.2F);
    }

    private void playVehicleMetalHitSound(SoundSource source, float pitch) {
        if (this.tickCount == this.lastVehicleImpactSoundTick) {
            return;
        }
        this.lastVehicleImpactSoundTick = this.tickCount;
        var holder = ModSounds.ALL.get(Reference.id("block.hit.metal"));
        SoundEvent sound = holder == null ? SoundEvents.ANVIL_LAND : holder.get();
        this.level().playSound(null, this, sound, source, 1.0F, pitch);
    }

    private void bounceHorizontal(Direction direction) {
        if (direction.getAxis() == Direction.Axis.X) {
            this.setDeltaMovement(this.getDeltaMovement().multiply(0.8D, 0.99D, 0.99D));
        } else if (direction.getAxis() == Direction.Axis.Z) {
            this.setDeltaMovement(this.getDeltaMovement().multiply(0.99D, 0.99D, 0.8D));
        }
    }

    private void bounceVertical(Direction direction) {
        if (direction.getAxis() == Direction.Axis.Y) {
            this.setDeltaMovement(this.getDeltaMovement().multiply(0.9D, -0.8D, 0.9D));
        }
    }

    private void tickRecentDismountStateSync() {
        if (this.level().isClientSide() || this.recentDismountSyncTicks <= 0 || this.recentDismountSyncPlayerId == null) {
            return;
        }
        if (this.getControllingPassenger() != null) {
            this.recentDismountSyncPlayerId = null;
            this.recentDismountSyncTicks = 0;
            return;
        }
        this.recentDismountSyncTicks--;
        if (!(this.level() instanceof ServerLevel serverLevel)) {
            this.recentDismountSyncPlayerId = null;
            return;
        }
        ServerPlayer player = serverLevel.getServer().getPlayerList().getPlayer(this.recentDismountSyncPlayerId);
        if (player == null || player.level() != this.level()) {
            this.recentDismountSyncPlayerId = null;
            this.recentDismountSyncTicks = 0;
            return;
        }
        NetworkHandler.broadcastForcedVehicleState(this);
        if (this.recentDismountSyncTicks <= 0) {
            this.recentDismountSyncPlayerId = null;
        }
    }

    private void tickDriverStateSync() {
        int syncInterval = this.authoritativeVehicleStateSyncInterval(true);
        if (syncInterval > 0 && this.tickCount % syncInterval == 0) {
            NetworkHandler.broadcastVehicleState(this);
        }
    }

    /**
     * Whether a base's guards (the sentry) leave this vehicle unharmed: it is parked, or anyone aboard is not a monster.
     * A vehicle crewed by monsters alone, or an enemy AI vehicle, is fair game.
     */
    public boolean friendlyToBaseGuards() {
        if (this.isEnemyAiVehicle()) {
            return false;
        }
        boolean monsters = false;
        for (Entity rider : this.getIndirectPassengers()) {
            if (rider instanceof net.minecraft.world.entity.monster.Enemy) {
                monsters = true;
            } else if (rider instanceof LivingEntity) {
                return true;
            }
        }
        return !monsters;
    }

    private boolean isEnemyAiVehicle() {
        return this.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_TAG);
    }

    private int authoritativeVehicleStateSyncInterval(boolean serverSide) {
        VehicleType type = this.vehicleData().defaults().vehicleType();
        if (type != VehicleType.LAND && type != VehicleType.BOAT && type != VehicleType.HELICOPTER && !this.isJet()) {
            return 0;
        }
        Entity controllingPassenger = this.getControllingPassenger();
        if ((serverSide ? controllingPassenger instanceof ServerPlayer || this.yardDriver != null
                : controllingPassenger != null) || this.isEnemyAiVehicle()) {
            return MOVING_DRIVER_STATE_SYNC_INTERVAL;
        }
        if (controllingPassenger == null && this.shouldSyncUnmannedPredictedState()) {
            return UNMANNED_AIRBORNE_STATE_SYNC_INTERVAL;
        }
        return 0;
    }
    private boolean shouldSyncUnmannedPredictedState() {
        if (this.getControllingPassenger() != null) {
            return false;
        }
        Vec3 motion = this.getDeltaMovement();
        return !this.onGround()
                || Math.abs(motion.y) > VEHICLE_IDLE_FALL_SPEED_THRESHOLD
                || motion.horizontalDistanceSqr() > VEHICLE_IDLE_SYNC_MOTION_THRESHOLD_SQR
                || Math.abs(this.getY() - this.yo) > VEHICLE_IDLE_SYNC_Y_DELTA;
    }

    boolean shouldRunClientPrediction() {
        return this.dismountLerpSuppressionTicks <= 0
                && this.isLocalInstanceAuthoritative()
                && clientVehicleStateMatches(this.getId());
    }

    private void clearStaleDriverInput() {
        if (this.getControllingPassenger() == null) {
            if (this.keepsCameraLevel() && this.hasPlayerPassenger() && !this.onGround()) {
                // The crew is still aboard with the pilot's seat empty: the engine stays on for the autopilot to hover.
                this.input = VehicleInput.EMPTY;
            } else if (this.autolandsUnattended() && !this.onGround() && this.engineStartOver && !this.isLowHealthDecayActive()) {
                // Nobody aboard, running in the air: the engines stay on for the autopilot to set it down
                // (autolandsUnattended). Clearing them here every tick dropped an empty CH-47 out of its hover.
                this.input = VehicleInput.EMPTY;
            } else if (!this.level().isClientSide() && this.getPassengers().isEmpty()) {
                this.clearControlState(false);
                this.recentDismountSyncPlayerId = null;
                this.recentDismountSyncTicks = 0;
            } else {
                this.clearDriverControlState(false);
            }
        }
    }

    private void clearControlState(boolean stopHorizontalMotion) {
        this.entityData.set(DATA_HELICOPTER_STARTUP, 0);
        this.input = VehicleInput.EMPTY;
        this.weaponFireInput = false;
        this.seekInput = false;
        this.weaponControllerId = -1;
        this.seekControllerId = -1;
        this.groundSeekPressed = false;
        this.groundSeekPoint = null;
        this.groundSeekWeapon = null;
        this.entityData.set(DATA_WEAPON_FIRING, false);
        this.entityData.set(DATA_ACTIVE_FIRE_WEAPON, -1);
        this.enginePower = 0.0D;
        this.wheelSteering = 0.0D;
        this.holdTick = 0;
        this.holdPowerTick = 0;
        this.engineStart = false;
        this.engineStartOver = false;
        this.destroyRot = 0.0F;
        this.cancelWeaponReload();
        if (stopHorizontalMotion) {
            Vec3 motion = this.getDeltaMovement();
            this.setDeltaMovement(0.0D, motion.y, 0.0D);
            this.needsSync = true;
        }
    }

    private void clearDriverControlState(boolean stopHorizontalMotion) {
        this.entityData.set(DATA_HELICOPTER_STARTUP, 0);
        this.input = VehicleInput.EMPTY;
        this.enginePower = 0.0D;
        this.wheelSteering = 0.0D;
        this.holdTick = 0;
        this.holdPowerTick = 0;
        this.engineStart = false;
        this.engineStartOver = false;
        this.destroyRot = 0.0F;
        if (stopHorizontalMotion) {
            Vec3 motion = this.getDeltaMovement();
            this.setDeltaMovement(0.0D, motion.y, 0.0D);
            this.needsSync = true;
        }
    }

    /**
     * The pilot's client, as they press dismount. A helicopter that holds its hover for its crew
     * ({@link #holdsHoverWhenPilotLeaves}) keeps its engines on here too: clearing them reset this client's copy of the
     * startup to cold, and the turbines' spool-down played while the server kept the hover (the user, 2026-11-21: "there
     * is a noise indicating the helicopter is slowing down but it shouldn't as it should just be hovering").
     */
    public void clearClientControlState() {
        if (this.holdsHoverWhenPilotLeaves()) {
            this.releasePilotControls();
            return;
        }
        this.clearControlState(true);
    }

    /**
     * Only the pilot's hands come off the controls; the engines run on for the autopilot. The mouse aim goes back to
     * level too: left at 30 degrees nose down, the autopilot hovered on with the nose down (the user's CH-47, 2026-11-28).
     */
    private void releasePilotControls() {
        this.input = VehicleInput.EMPTY;
        this.pilotAimPitch = 0.0F;
        this.weaponFireInput = false;
        this.seekInput = false;
        this.entityData.set(DATA_WEAPON_FIRING, false);
    }

    public void applySeatAssignments(Map<UUID, Integer> assignments) {
        this.seatAssignments.clear();
        int seatCount = this.vehicleData().defaults().seats().size();
        for (Map.Entry<UUID, Integer> assignment : assignments.entrySet()) {
            int seatIndex = assignment.getValue();
            if (seatIndex >= 0 && seatIndex < seatCount) {
                this.seatAssignments.put(assignment.getKey(), seatIndex);
            }
        }
        Entity localPlayer = localClientPlayer();
        if (this.level().isClientSide() && localPlayer != null && localPlayer.getVehicle() == this) {
            int fallbackIndex = this.getPassengers().indexOf(localPlayer);
            int seatIndex = this.seatIndexForPassenger(localPlayer, fallbackIndex);
            this.alignPassengerViewToVehicle(localPlayer, seatIndex);
            if (this.isLocalInstanceAuthoritative()) {
                this.dismountLerpSuppressionTicks = 0;
            }
        }
    }

    public Map<UUID, Integer> seatAssignmentsSnapshot() {
        return new HashMap<>(this.seatAssignments);
    }

    public void forgetSeatAssignment(Entity passenger) {
        this.preservedSeatAssignments.remove(passenger.getUUID());
        // A rider still aboard keeps the seat until removePassenger has noted it for the dismount spot and dropped it:
        // dropped here (before stopRiding), every seat left from seat 0's spot.
        if (passenger.getVehicle() != this) {
            this.seatAssignments.remove(passenger.getUUID());
            this.syncSeatAssignments();
        }
    }

    public Integer preservedSeat(UUID rider) {
        return this.preservedSeatAssignments.contains(rider) ? this.seatAssignments.get(rider) : null;
    }

    public void preserveSeatAssignment(Entity passenger) {
        if (this.seatAssignments.containsKey(passenger.getUUID())) {
            this.preservedSeatAssignments.add(passenger.getUUID());
        }
    }

    public boolean canPowerJet() {
        return hasEngineEnergy(vehicleData().defaults().engine(), true) && !isWrecked()
                && !isLowHealthDecayActive() && vehicleHealth() > 0.1F * maxVehicleHealth();
    }

    protected void saveJetState(ValueOutput output) {
        this.jetFlight.save(output);
    }

    protected void loadJetState(ValueInput input) {
        this.jetFlight.load(input);
    }

    protected boolean canRestoreSeat(Entity passenger, int seat) {
        return seat >= 0 && seat < this.vehicleData().defaults().seats().size()
                && !this.isSeatOccupied(seat, passenger) && this.canTakeSeat(passenger, seat);
    }

    public void rememberSeatAssignment(Entity passenger, int seatIndex) {
        int seatCount = this.vehicleData().defaults().seats().size();
        if (seatIndex < 0 || seatIndex >= seatCount || this.isSeatOccupied(seatIndex, passenger)) {
            return;
        }
        this.seatAssignments.put(passenger.getUUID(), seatIndex);
    }

    private void claimMountedSeat(Entity rider, int seat) {
        // A free AC-130 seat may still carry a disconnected rider's saved assignment.
        // Only a successful boarding or switch supersedes it, never a pending restore.
        if (!this.level().isClientSide() && this instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity) {
            this.seatAssignments.entrySet().removeIf(entry -> entry.getValue() == seat
                    && !entry.getKey().equals(rider.getUUID())
                    && this.getPassengers().stream().noneMatch(p -> p.getUUID().equals(entry.getKey())));
            this.preservedSeatAssignments.retainAll(this.seatAssignments.keySet());
            this.preservedSeatAssignments.remove(rider.getUUID());
        }
        this.seatAssignments.put(rider.getUUID(), seat);
    }

    private void syncSeatAssignments() {
        if (!this.level().isClientSide()) {
            NetworkHandler.broadcastVehicleSeatAssignments(this);
        }
    }

    public void syncAuthoritativeState(double x, double y, double z, double motionX, double motionY, double motionZ, float yaw, float pitch, boolean forceApply) {
        this.syncAuthoritativeState(x, y, z, motionX, motionY, motionZ, yaw, pitch, this.roll(), forceApply);
    }

    public void syncAuthoritativeState(double x, double y, double z, double motionX, double motionY, double motionZ, float yaw, float pitch, float roll, boolean forceApply) {
        if (!this.shouldApplyAuthoritativeState(x, y, z, motionX, motionY, motionZ, yaw, pitch, roll, forceApply)) {
            return;
        }
        if (this.level().isClientSide()) {
            boolean wasCarrying = this.observerPositionTicks > 0;
            this.observerPositionTicks = 0;
            if (!this.isLocalInstanceAuthoritative() && this.getControllingPassenger() != null
                    && (this.isJet() || this.vehicleData().defaults().vehicleType() == VehicleType.LAND
                    || this.vehicleData().defaults().vehicleType() == VehicleType.BOAT)) {
                boolean distant = this.position().distanceToSqr(x, y, z) >= 36.0D;
                Vec3 velocity = new Vec3(motionX, motionY, motionZ);
                this.observerPosition = new Vec3(x, y, z);
                if (distant || (wasCarrying && velocity.lengthSqr() <= 1.0E-6D)) {
                    this.getInterpolation().cancel();
                    this.setPos(x, y, z);
                    if (distant) this.setOldPosAndRot();
                } else if (!forceApply && velocity.lengthSqr() > 1.0E-6D) {
                    this.observerVelocity = velocity;
                    this.observerPositionTicks = SyncedStateInterpolation.VANILLA_PACKET_SUPPRESSION_TICKS;
                }
            }
        }
        if (this.level().isClientSide() && this.isJet() && !this.shouldRunClientPrediction()) {
            // Someone else's jet: ease the position and the whole orientation (not angle by angle) to the server's.
            this.lastSyncedStateTick = this.tickCount;
            int steps = forceApply ? 1 : Math.max(1, this.authoritativeVehicleStateSyncInterval(false));
            this.setJetObservationTarget(new Vec3(x, y, z), yaw, pitch, roll, steps);
            super.lerpMotion(new Vec3(motionX, motionY, motionZ));
            return;
        }
        if (this.level().isClientSide() && !forceApply && !this.shouldRunClientPrediction()) {
            SyncedStateInterpolation interpolation = this.syncedStateInterpolation();
            if (interpolation != null) {
                this.lastSyncedStateTick = this.tickCount;
                Vec3 target = new Vec3(x, y, z);
                if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER) {
                    // Eased toward where it will be when the easing ends, not where it was: a helicopter drawn on
                    // the synced states trailed them by the easing's three ticks, and taking over from the pilot's
                    // prediction showed as the aircraft slowing from 21 to 6 m/s and gathering speed again (2026-11-25).
                    target = target.add(new Vec3(motionX, motionY, motionZ).scale(InterpolationHandler.DEFAULT_INTERPOLATION_STEPS));
                }
                interpolation.interpolateToSyncedState(target, yaw, pitch, roll);
            } else {
                int lerpSteps = this.authoritativeVehicleStateSyncInterval(false);
                super.lerpPositionAndRotationStep(lerpSteps > 0 ? lerpSteps : MOVING_DRIVER_STATE_SYNC_INTERVAL, x, y, z, yaw, pitch);
            }
            super.lerpMotion(new Vec3(motionX, motionY, motionZ));
            return;
        }
        // A forced state that lands close to where the vehicle is drawn eases into it over the tick, as a handover after
        // a pilot gets up mid-flight; only a real jump (a teleport) snaps.
        boolean ease = this.level().isClientSide() && this.position().distanceToSqr(x, y, z) < 36.0D && !this.isJet();
        SyncedStateInterpolation handover = ease && this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER
                && forceApply ? this.syncedStateInterpolation() : null;
        if (handover != null) {
            // A helicopter flying on: the server's state is a tick or so behind what this client predicted, so set back to
            // it the aircraft stalled a frame and then surged to catch up. It eases on toward where the state says it will
            // be, as the regular syncs do.
            this.lastSyncedStateTick = this.tickCount;
            handover.interpolateToSyncedState(new Vec3(x, y, z).add(new Vec3(motionX, motionY, motionZ)
                    .scale(InterpolationHandler.DEFAULT_INTERPOLATION_STEPS)), yaw, pitch, roll);
            this.setDeltaMovement(motionX, motionY, motionZ);
            if (this.level().isClientSide() && !this.isLocalInstanceAuthoritative()) {
                this.dismountLerpSuppressionTicks = DISMOUNT_LERP_SUPPRESSION_TICKS;
                if (clientVehicleId() == this.getId()) {
                    clearClientVehicleState();
                    if (this.holdsHoverWhenPilotLeaves()) {
                        this.releasePilotControls();
                    } else {
                        this.clearControlState(false);
                    }
                }
            }
            return;
        }
        double fromX = this.getX(), fromY = this.getY(), fromZ = this.getZ();
        float fromYaw = this.getYRot(), fromPitch = this.getXRot();
        this.setPos(x, y, z);
        this.setDeltaMovement(motionX, motionY, motionZ);
        this.setYRot(yaw);
        this.setXRot(pitch);
        if (this.level().isClientSide() && !forceApply && this.shouldRunClientPrediction()) {
            this.predictionCorrections++;
            if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER && Config.helicopterFlight().weightyFlight()) {
                this.carryCorrectionIntoPrediction(pitch, roll);
            }
        }
        if (this.isJet()) {
            this.setRoll(roll);
            this.rollO = roll;
        }
        this.updateVehicleBoundingBox();
        this.yRotO = ease ? fromYaw : yaw;
        this.xRotO = ease ? fromPitch : pitch;
        this.xo = ease ? fromX : x;
        this.yo = ease ? fromY : y;
        this.zo = ease ? fromZ : z;
        this.needsSync = true;
        if (forceApply && this.level().isClientSide() && !this.isLocalInstanceAuthoritative()) {
            this.dismountLerpSuppressionTicks = DISMOUNT_LERP_SUPPRESSION_TICKS;
            if (clientVehicleId() == this.getId()) {
                clearClientVehicleState();
                if (this.holdsHoverWhenPilotLeaves()) {
                    // The former pilot's client: the engines stay on for the hover (clearClientControlState).
                    this.releasePilotControls();
                } else {
                    this.clearControlState(false);
                }
            }
        }
    }

    @Override
    @Nullable
    public InterpolationHandler getInterpolation() {
        return this.syncedStateInterpolation();
    }

    /**
     * Remote-controlled land, boat and helicopter vehicles are smoothed from the mod's state packets. Vanilla move packets
     * snapped them each tick with rotation rounded to 1.4 degrees, fighting the precise state and making the seats bob.
     */
    @Nullable
    private SyncedStateInterpolation syncedStateInterpolation() {
        if (!this.level().isClientSide() || this.isLocalInstanceAuthoritative()) {
            return null;
        }
        VehicleType type = this.vehicleData().defaults().vehicleType();
        if (type != VehicleType.LAND && type != VehicleType.BOAT && type != VehicleType.HELICOPTER && !this.isJet()) {
            return null;
        }
        if (this.syncedStateInterpolation == null) {
            this.syncedStateInterpolation = new SyncedStateInterpolation(this);
        }
        return this.syncedStateInterpolation;
    }

    private static final class SyncedStateInterpolation extends InterpolationHandler {
        private static final int VANILLA_PACKET_SUPPRESSION_TICKS = 5;
        private final VehicleEntity vehicle;
        private float helicopterRoll = Float.NaN;
        private float helicopterRollTarget;
        private int helicopterRollSteps;

        private SyncedStateInterpolation(VehicleEntity vehicle) {
            super(vehicle);
            this.vehicle = vehicle;
        }

        @Override
        public void interpolateTo(Vec3 position, float yRot, float xRot) {
            // Vanilla packets still move parked or pushed vehicles, but not while the mod's state sync is running.
            if (this.vehicle.tickCount - this.vehicle.lastSyncedStateTick <= VANILLA_PACKET_SUPPRESSION_TICKS) {
                return;
            }
            if (this.vehicle.isJet()) {
                this.vehicle.setJetObservationTarget(position, yRot, xRot, this.vehicle.roll(), DEFAULT_INTERPOLATION_STEPS);
                return;
            }
            super.interpolateTo(position, yRot, xRot);
        }

        @Override
        public void interpolate() {
            Vec3 next = this.vehicle.nextObserverPosition();
            if (this.vehicle.isJet()) {
                this.vehicle.stepJetObservation();
            } else {
                super.interpolate();
            }
            if (next != null) this.vehicle.setPos(next);
            if (this.helicopterRollSteps > 0) {
                this.helicopterRoll = Mth.rotLerp(1.0F / this.helicopterRollSteps, this.helicopterRoll, this.helicopterRollTarget);
                this.helicopterRollSteps--;
            }
        }

        @Override
        public boolean hasActiveInterpolation() {
            return this.vehicle.isJet() ? this.vehicle.jetObservedSteps > 0 : super.hasActiveInterpolation();
        }

        private void interpolateToSyncedState(Vec3 position, float yRot, float xRot, float roll) {
            super.interpolateTo(position, yRot, xRot);
            if (this.vehicle.keepsCameraLevel()) {
                // The tracked roll can update before the tick snapshots the old pose, so it jumps a frame ahead of pitch.
                if (Float.isNaN(this.helicopterRoll)) {
                    this.helicopterRoll = this.vehicle.roll();
                }
                this.helicopterRollTarget = roll;
                this.helicopterRollSteps = DEFAULT_INTERPOLATION_STEPS;
            }
        }
    }

    private int observerPositionTicks;
    private Vec3 observerVelocity;
    private Vec3 observerPosition;

    private Vec3 nextObserverPosition() {
        if (this.observerPositionTicks <= 0) return null;
        Vec3 position = this.position();
        // Packet arrival can shift by a tick. Carry velocity through the gap and ease out the position error.
        int age = SyncedStateInterpolation.VANILLA_PACKET_SUPPRESSION_TICKS - this.observerPositionTicks--;
        Vec3 corrected = position.lerp(this.observerPosition.add(this.observerVelocity.scale(age)), 0.0625);
        return corrected.add(this.observerVelocity);
    }

    private void setJetObservationTarget(Vec3 position, float yaw, float pitch, float roll, int steps) {
        this.jetObservedTarget = position;
        this.jetObservedRotation = JetFlight.pose(yaw, pitch, roll);
        this.jetObservedSteps = Math.max(1, steps);
        if (!this.jetObserved) {
            this.jetObservedRoll = roll;
            this.jetObserved = true;
        }
    }

    private void stepJetObservation() {
        if (this.jetObservedSteps <= 0 || this.jetObservedTarget == null || this.jetObservedRotation == null) {
            return;
        }
        double share = 1.0D / this.jetObservedSteps;
        Vec3 position = this.position().lerp(this.jetObservedTarget, share);
        org.joml.Quaterniond rotation = JetFlight.pose(this.getYRot(), this.getXRot(), this.roll()).slerp(this.jetObservedRotation, share);
        double[] angles = JetFlight.euler(rotation);
        this.setPos(position.x, position.y, position.z);
        this.setYRot((float) angles[0]);
        this.setXRot((float) angles[1]);
        this.jetObservedRoll = (float) angles[2];
        this.jetObservedSteps--;
    }

    @Override
    protected void lerpPositionAndRotationStep(int steps, double x, double y, double z, double yRot, double xRot) {
        if (this.level().isClientSide()) {
            VehicleType type = this.vehicleData().defaults().vehicleType();
            if (type == VehicleType.LAND || type == VehicleType.BOAT || type == VehicleType.HELICOPTER || this.isJet()) {
                return;
            }
        }
        super.lerpPositionAndRotationStep(steps, x, y, z, yRot, xRot);
    }

    @Override
    public void lerpMotion(Vec3 motion) {
        if (this.level().isClientSide()) {
            VehicleType type = this.vehicleData().defaults().vehicleType();
            if (type == VehicleType.LAND || type == VehicleType.BOAT || type == VehicleType.HELICOPTER || this.isJet()) {
                return;
            }
        }
        super.lerpMotion(motion);
    }

    private boolean shouldApplyAuthoritativeState(double x, double y, double z, double motionX, double motionY, double motionZ, float yaw, float pitch, float roll, boolean forceApply) {
        if (forceApply || !this.level().isClientSide() || !this.shouldRunClientPrediction()) {
            return true;
        }
        Vec3 syncedPosition = new Vec3(x, y, z);
        Vec3 syncedMotion = new Vec3(motionX, motionY, motionZ);
        Vec3 horizontalMotionDelta = new Vec3(this.getDeltaMovement().x - motionX, 0.0D, this.getDeltaMovement().z - motionZ);
        if (this.isPositionDivergedFromServer(syncedPosition, syncedMotion)) {
            return true;
        }
        if (horizontalMotionDelta.lengthSqr() >= CLIENT_RESYNC_HORIZONTAL_MOTION_DELTA_SQR) {
            return true;
        }
        if (this.isJet()) {
            // Near the vertical yaw and roll swap round freely; compare the orientations themselves.
            org.joml.Quaterniond predicted = JetFlight.pose(this.getYRot(), this.getXRot(), this.roll());
            org.joml.Quaterniond synced = JetFlight.pose(yaw, pitch, roll);
            double dot = Math.abs(predicted.dot(synced));
            return Math.toDegrees(2.0D * Math.acos(Math.min(1.0D, dot))) >= CLIENT_RESYNC_YAW_DELTA;
        }
        return Math.abs(Mth.wrapDegrees(this.getYRot() - yaw)) >= CLIENT_RESYNC_YAW_DELTA
                || Math.abs(Mth.wrapDegrees(this.getXRot() - pitch)) >= CLIENT_RESYNC_PITCH_DELTA;
    }

    /**
     * The server's state is a tick or a few old when it lands, so at speed the client is that many ticks of travel along
     * its path from it without anything being wrong. The AH-6 covers 2.3 blocks a tick flat out, past the plain 2-block
     * limit, and every tick of network jitter snapped the pilot back a full tick. Only being off to the side of the path,
     * or further along it than a few ticks of travel, counts as diverged.
     */
    private boolean isPositionDivergedFromServer(Vec3 syncedPosition, Vec3 syncedMotion) {
        Vec3 offset = this.position().subtract(syncedPosition);
        double speed = syncedMotion.length();
        if (speed < 1.0E-3D) {
            return offset.lengthSqr() >= CLIENT_RESYNC_DISTANCE_SQR;
        }
        Vec3 direction = syncedMotion.scale(1.0D / speed);
        double along = offset.dot(direction);
        Vec3 across = offset.subtract(direction.scale(along));
        double alongTolerance = Math.sqrt(CLIENT_RESYNC_DISTANCE_SQR) + speed * CLIENT_RESYNC_ALONG_TRACK_TICKS;
        return across.lengthSqr() >= CLIENT_RESYNC_DISTANCE_SQR || Math.abs(along) >= alongTolerance;
    }

    private void tickServerWeapon() {
        if (!this.hasVehicleWeapons()) {
            this.entityData.set(DATA_WEAPON_FIRING, false);
            this.entityData.set(DATA_ROTARY_GUN_REQUESTED, false);
            this.entityData.set(DATA_ROTARY_GUN_SPIN, 0.0F);
            this.entityData.set(DATA_ACTIVE_FIRE_WEAPON, -1);
            return;
        }
        this.fireCooldownByWeaponSlot.replaceAll((slot, cooldown) -> Math.max(0, cooldown - 1));
        this.fireCooldownByWeaponSlot.values().removeIf(cooldown -> cooldown <= 0);
        this.aiFireCooldownByWeaponSlot.replaceAll((slot, cooldown) -> Math.max(0, cooldown - 1));
        this.aiFireCooldownByWeaponSlot.entrySet().removeIf(entry -> entry.getValue() <= 0);

        if (this.outpostFireTarget != null) {
            this.tickOutpostFire();
        }
        boolean[] anyFiring = {false};
        int[] activeFireWeaponSlot = {-1};
        LivingEntity shooter = this.weaponController();
        VehicleWeaponInfo selectedWeapon = shooter == null ? null : this.selectedWeapon(shooter);
        this.tickRotaryGun(shooter, selectedWeapon);
        if (this.vehicleGunReady(selectedWeapon) && this.shouldLoopVehicleFireSound(shooter, selectedWeapon, this.weaponFireInput)) {
            anyFiring[0] = true;
            activeFireWeaponSlot[0] = this.selectedVehicleWeaponIndex(shooter);
        }
        this.holdLockTouched = false;
        if (this.tryFireVehicleWeapon(shooter, selectedWeapon, this.weaponFireInput, this.seekInput, -1)) {
            anyFiring[0] = true;
            if (shooter == this.yardDriver) {
                this.outpostCrewShots++;
            }
        }
        if (!this.holdLockTouched) {
            // Fire let go of (or another weapon, or nobody at the trigger): the count starts again, and the next pull may launch.
            this.clearHoldLock();
            this.holdLockSpent = false;
        }
        if (this.independentSeatTriggers()) {
            this.tickSeatTriggers();
        }

        this.aiWeaponControlBySeat.entrySet().removeIf(entry -> {
            LivingEntity aiShooter = this.aiWeaponController(entry.getValue(), entry.getKey());
            if (aiShooter == null) {
                return true;
            }
            VehicleWeaponInfo aiWeapon = this.selectedWeapon(aiShooter);
            if (this.vehicleGunReady(aiWeapon) && this.shouldLoopVehicleFireSound(aiShooter, aiWeapon, entry.getValue().fire())) {
                anyFiring[0] = true;
                activeFireWeaponSlot[0] = this.selectedVehicleWeaponIndex(aiShooter);
            }
            if (this.tryFireVehicleWeapon(aiShooter, aiWeapon, entry.getValue().fire(), entry.getValue().seek(), entry.getKey())) {
                anyFiring[0] = true;
                if (aiShooter == this.yardDriver) {
                    this.outpostCrewShots++;
                }
            }
            return false;
        });
        this.entityData.set(DATA_WEAPON_FIRING, anyFiring[0]);
        this.entityData.set(DATA_ACTIVE_FIRE_WEAPON, activeFireWeaponSlot[0]);
    }

    /**
     * Whether each armed seat has its own trigger (the AC-130's three gun stations): crewed by several players, they fire
     * together, each through its own weapon slot's cooldown, magazine and reload, and their guns are crew-served mounts
     * aimed from their seats, not a jet's fixed gun. Off by default: the vehicle's one trigger goes to whoever pressed last.
     */
    protected boolean independentSeatTriggers() {
        return false;
    }

    /**
     * The direction a weapon really fires along, given where its gunner aims: a mount's limits clamp it here. The server
     * applies it to every shot; a client may call it to draw the same bore.
     */
    public Vec3 clampWeaponAim(LivingEntity shooter, VehicleWeaponInfo weapon, Vec3 direction) {
        return direction;
    }

    /** Server, {@link #independentSeatTriggers}: a seat's own trigger has just fired its weapon. */
    protected void onSeatWeaponFired(int seat, VehicleWeaponInfo weapon) {
    }

    private void tickSeatTriggers() {
        this.seatTriggerHolders.entrySet().removeIf(entry -> {
            // Players only: a mob in a gun seat never holds a station's trigger.
            Player player = null;
            for (Entity passenger : this.getPassengers()) {
                if (passenger.getId() == entry.getValue() && passenger instanceof Player rider) {
                    player = rider;
                }
            }
            if (player == null || this.seatIndexForPassenger(player, this.getPassengers().indexOf(player)) != entry.getKey()) {
                return true;
            }
            VehicleWeaponInfo weapon = this.selectedWeapon(player);
            if (weapon != null && this.weaponUsableBySeat(weapon, entry.getKey())
                    && this.tryFireVehicleWeapon(player, weapon, true, false, -1)) {
                this.onSeatWeaponFired(entry.getKey(), weapon);
            }
            return false;
        });
    }

    private boolean tryFireVehicleWeapon(@Nullable LivingEntity shooter, @Nullable VehicleWeaponInfo selectedWeapon, boolean fireInput, boolean seekInput, int aiSeatIndex) {
        int selectedSlot = shooter == null ? -1 : this.selectedVehicleWeaponIndex(shooter);
        // Only this weapon's own reload holds it back: another one reloading in the background does not.
        if (!fireInput || shooter == null || selectedWeapon == null || this.isWeaponSlotReloading(selectedSlot) || !this.canFireWeapon(selectedWeapon)) {
            return false;
        }
        // The Mavericks lock by holding fire: the lock builds here, alongside the weapon's own fire interval (so a held lock
        // goes at once when it is ready), and nothing leaves until it is complete.
        if (!this.holdLockAllowsLaunch(shooter, selectedWeapon, seekInput, aiSeatIndex)) {
            return false;
        }
        if (this.weaponFireCooldown(selectedSlot, aiSeatIndex) > 0 || this.isTurretDamaged()) {
            return false;
        }
        VehicleWeaponInfo weapon = selectedWeapon;
        int shooterSeat = this.seatIndexForPassenger(shooter, this.getPassengers().indexOf(shooter));
        if (!this.weaponUsableBySeat(weapon, shooterSeat)) {
            return false;
        }
        GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
        if (stats == null || !this.hasEnergy(weapon.energyCost())) {
            return false;
        }
        if (this.usesSharedVehicleReloadSystem(shooter)) {
            if (this.selectedWeaponLoadedAmmo(shooter) <= 0) {
                this.startWeaponReload(shooter);
                return false;
            }
        } else if (!this.hasAmmo(weapon)) {
            return false;
        }
        if (!this.vehicleGunReady(weapon)) {
            return false;
        }
        // A pair of guns fires left, right, left: this shot comes from the mirrored barrel every other time, and aims
        // from it, so both streams still meet on the crosshair. Magazine weapons go by the rounds left (an even count
        // fires from the muzzle, an odd one from its mirror), so a client can tell which pylon still carries a missile.
        this.mirroredShot = weapon.mirrored() && (this.usesSharedVehicleReloadSystem(shooter)
                ? (this.selectedWeaponLoadedAmmo(shooter) & 1) == 1
                : (this.twinGunShots++ & 1) == 1);
        Vec3 direction = this.weaponAimDirection(shooter);
        if (direction.lengthSqr() < 1.0E-4D || !this.consumeEnergy(weapon.energyCost())) {
            return false;
        }
        if (this.usesSharedVehicleReloadSystem(shooter)) {
            int slot = this.selectedVehicleWeaponIndex(shooter);
            this.setWeaponLoadedAmmo(slot, this.weaponLoadedAmmo(slot) - 1);
            this.syncSelectedWeaponAmmoState();
        } else if (!this.consumeAmmo(weapon, 1)) {
            return false;
        }
        boolean helicopterGun = VehicleSoundHelper.isHelicopterGun(this, weapon);
        boolean jetGun = !this.independentSeatTriggers() && VehicleSoundHelper.isJetGun(this, weapon);
        // A helicopter's or jet's gun is heard through the firing loop alone (see VehicleFireSoundInstance).
        var report = this.reportFor(weapon);
        if (report == null && !helicopterGun && !jetGun && !this.firesShell(weapon)
                && (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER || !this.shouldLoopVehicleFireSound(shooter, weapon, fireInput))) {
            this.playWeaponFireSound(weapon, stats);
        }
        if (weapon.guided()) {
            this.launchMissile(shooter, direction, stats, seekInput);
            this.setWeaponFireCooldown(selectedSlot, aiSeatIndex, stats.fireDelay());
            return true;
        }
        Vec3 muzzle = this.weaponMuzzlePosition(weapon, direction, 1.15D, 0.9D);
        this.mirroredShot = false;
        if (report != null && this.level() instanceof ServerLevel reportLevel) {
            ttv.migami.jeg.network.GunReportPayload.send(reportLevel, this, muzzle, report.sound(), report.loudness());
        }
        this.spawnVehicleMuzzleFlare(weapon, muzzle, direction);
        if (this.firesShell(weapon)) {
            if (this.level() instanceof ServerLevel serverLevel) {
                this.fireShell(serverLevel, shooter, weapon, stats, muzzle);
                if (this instanceof ttv.migami.jeg.vehicle.entity.Mk42Entity mk42 && mk42.outpostOwned()
                        && shooter == this.yardDriver && shooter instanceof net.minecraft.world.entity.monster.illager.Pillager
                        && this.outpostFireTarget != null && selectedSlot == this.outpostFireSlot) {
                    this.sampleOutpostAimError();
                }
            }
            this.setWeaponFireCooldown(selectedSlot, aiSeatIndex, stats.fireDelay());
            return true;
        }
        float damage = helicopterGun ? stats.damage() * HELICOPTER_GUN_DAMAGE_MULTIPLIER : stats.damage();
        Vec3 shot = helicopterGun ? this.withGunDispersion(direction, HELICOPTER_GUN_DISPERSION_DEGREES)
                : jetGun ? this.withGunDispersion(this.jetGunBore(1.0F), stats.spread()) : direction;
        Vec3 shotVelocity = shot.scale(stats.projectileSpeed());
        if (jetGun) {
            // The rounds leave a fast jet with its speed on top of their own.
            shotVelocity = shotVelocity.add(this.getDeltaMovement());
        }
        BulletEntity bullet = new BulletEntity(this.level(), shooter, stats, shotVelocity, damage, false);
        bullet.setVehicleRound();
        this.configureVehicleRound(bullet, weapon);
        float crewScale = ttv.migami.jeg.vehicle.util.PillagerVehicleDamage.scale(shooter);
        bullet.scaleDamage(crewScale);
        bullet.scaleBlast(crewScale);
        if (shooter == this.yardDriver) {
            bullet.setNoBlockDamage();
        }
        if (helicopterGun || jetGun || this.firesLongRangeRounds(weapon)) {
            bullet.setLongRangeRound();
        }
        bullet.initialisePosition(muzzle);
        this.level().addFreshEntity(bullet);
        if (this.level() instanceof ServerLevel serverLevel) {
            bullet.sendTrailToClients(serverLevel);
        }
        this.setWeaponFireCooldown(selectedSlot, aiSeatIndex, stats.fireDelay());
        return true;
    }

    /**
     * Whether this weapon fires a shell (a gun's ShellEntity on a ballistic arc, with its own report) rather than the
     * bullet path below. The gun path still handles its ammo, drum, energy, cooldown and muzzle flash.
     */
    protected boolean firesShell(VehicleWeaponInfo weapon) {
        return false;
    }

    /** Fires a shell for {@link #firesShell}: spawn it from {@code muzzle} along the bore and send the report. */
    protected void fireShell(ServerLevel level, LivingEntity shooter, VehicleWeaponInfo weapon, GunStats stats, Vec3 muzzle) {
    }

    /** Where the barrel points now (turret yaw and elevation), as a unit vector: a shell leaves along it. */
    protected Vec3 barrelDirection() {
        return this.barrelDirection(1.0F);
    }

    /** Where the barrel points this frame (client: interpolated), as a unit vector. */
    public Vec3 barrelDirection(float partialTick) {
        return this.articulatedBarrelDirection(partialTick).normalize();
    }

    /**
     * A point fixed to the barrel (a muzzle), given in hull coordinates with the turret at rest, carried to where the
     * turret and barrel hold it this frame, in the world. The same placement fires the vehicle's guns.
     */
    public Vec3 barrelPoint(Vec3 rest, float partialTick) {
        var turret = this.vehicleData().defaults().turret();
        return this.articulatedBarrelPosition(rest.x - turret.barrelX(), rest.y - turret.originY() - turret.barrelY(),
                rest.z - turret.originZ() - turret.barrelZ(), partialTick);
    }

    /** A mounted gun on a vibrating airframe throws a tight cone around the crosshair rather than a single line. */
    private Vec3 withGunDispersion(Vec3 direction, double degrees) {
        double spread = Math.toRadians(degrees);
        return direction.add(
                (this.random.nextDouble() - 0.5D) * 2.0D * spread,
                (this.random.nextDouble() - 0.5D) * 2.0D * spread,
                (this.random.nextDouble() - 0.5D) * 2.0D * spread).normalize();
    }

    private int weaponFireCooldown(int selectedSlot, int aiSeatIndex) {
        if (aiSeatIndex < 0) {
            return this.fireCooldownByWeaponSlot.getOrDefault(selectedSlot, 0);
        }
        return this.aiFireCooldownByWeaponSlot.getOrDefault(selectedSlot, 0);
    }

    private void setWeaponFireCooldown(int selectedSlot, int aiSeatIndex, int cooldown) {
        float rate = this.partFireRate(selectedSlot);
        int value = Math.max(1, rate < 1F ? Math.round(cooldown / rate) : cooldown);
        if (aiSeatIndex < 0) {
            this.fireCooldownByWeaponSlot.put(selectedSlot, value);
        } else {
            this.aiFireCooldownByWeaponSlot.put(selectedSlot, value);
        }
    }
    private void spawnVehicleMuzzleFlare(VehicleWeaponInfo weapon, Vec3 muzzle, Vec3 direction) {
        if (!(this.level() instanceof ServerLevel serverLevel) || direction.lengthSqr() < 1.0E-4D) {
            return;
        }
        String weaponPath = weapon.weaponId().getPath();
        if (weapon.guided() || weaponPath.contains("rocket") || weaponPath.contains("missile")) {
            this.spawnVehicleMuzzleFlareParticle(serverLevel, new CannonMuzzleFlareOption(1.0F, 0.86F, 0.55F, 6, 0.70F, 1, 0.10F), muzzle, direction, 3, 0.08D, 0.18D);
            this.spawnVehicleMuzzleFlareParticle(serverLevel, new CannonMuzzleFlareOption(0.55F, 0.45F, 0.4F, 18, 0.82F, 2, 0.025F), muzzle, direction, 1, 0.0D, 0.10D);
            return;
        }
        if (!weaponPath.endsWith("_hmg") && !weaponPath.endsWith("_rws") && this.seatGunMuzzle(weapon, direction) != null) {
            // A rifle-calibre gun on a pintle with its gunner's eye just behind it (the Chinook's door guns): the small
            // flash. The light machine gun's full flash, and even the pintle guns' medium one, filled the door gunner's
            // view (play-tests 2026-11-20 and -21).
            Vec3 forward = direction.normalize();
            serverLevel.sendParticles(ModParticleTypes.SMALL_GUN_MUZZLE_FLASH.get(), muzzle.x, muzzle.y, muzzle.z, 0,
                    forward.x, forward.y, forward.z, 0.12D);
            return;
        }
        if (weaponPath.endsWith("_hmg") || weaponPath.endsWith("_rws") || weaponPath.endsWith("_ciws") || weaponPath.startsWith("vehicle_sentry_")
                || weaponPath.equals("vehicle_gau12_cannon") || weaponPath.equals("vehicle_ac130_20mm")) {
            // A pintle gun fired from an open hatch sits in its gunner's face: a modest flash, as the helicopters' guns.
            // So does a remote gun firing past its operator's camera (the HPJ-11's cannon flare and the sentry's full
            // machine-gun flash filled their operators' views).
            Vec3 forward = direction.normalize();
            serverLevel.sendParticles(ModParticleTypes.MEDIUM_GUN_MUZZLE_FLASH.get(), muzzle.x, muzzle.y, muzzle.z, 0,
                    forward.x, forward.y, forward.z, 0.12D);
            return;
        }
        if (this.usesGunMuzzleFlash(weaponPath)) {
            this.spawnVehicleGunMuzzleFlash(serverLevel, muzzle, direction);
            return;
        }
        if (weaponPath.equals("vehicle_20mm_cannon") || weaponPath.startsWith("vehicle_25mm_cannon") || weaponPath.startsWith("vehicle_30mm_cannon")
                || weaponPath.equals("vehicle_ac130_40mm")) {
            // An autocannon fires every half second: the big gun's 38-tick smoke, still growing as the next round left,
            // stacked into a cloud that filled the gunner's sight (BMP-2, 2026-11-17). A short flash and a small puff
            // that clears between rounds.
            // Still too much for the user (review 2026-11-18): one short flash that shrinks as it fades, the size of a
            // real 20-30 mm muzzle flash, and a thin puff.
            this.spawnVehicleMuzzleFlareParticle(serverLevel, new CannonMuzzleFlareOption(1.0F, 0.88F, 0.6F, 3, 0.60F, 1, -0.12F), muzzle, direction, 1, 0.0D, 0.18D);
            this.spawnVehicleMuzzleFlareParticle(serverLevel, new CannonMuzzleFlareOption(0.5F, 0.46F, 0.42F, 10, 0.80F, 2, 0.0F), muzzle, direction, 1, 0.0D, 0.10D);
            return;
        }
        this.spawnVehicleMuzzleFlareParticle(serverLevel, new CannonMuzzleFlareOption(1.0F, 0.95F, 0.78F, 8, 0.70F, 1, 0.20F), muzzle, direction, 4, 0.10D, 0.30D);
        this.spawnVehicleMuzzleFlareParticle(serverLevel, new CannonMuzzleFlareOption(0.45F, 0.42F, 0.4F, 38, 0.88F, 2, 0.04F), muzzle, direction, 1, 0.0D, 0.14D);
    }

    private boolean usesGunMuzzleFlash(String weaponPath) {
        return weaponPath.contains("machine_gun")
                || weaponPath.contains("gau8")
                || weaponPath.contains("minigun")
                || weaponPath.equals("vehicle_coax_machine_gun")
                || weaponPath.equals("light_machine_gun");
    }

    private void spawnVehicleGunMuzzleFlash(ServerLevel level, Vec3 muzzle, Vec3 direction) {
        Vec3 forward = direction.normalize();
        // Helicopter guns fire fast and sit close to the pilot's view: a full-size flash (let alone cannon flares and
        // smoke, which are blocks wide) on every round washes out the screen. The MI-28's chin gun sits right on its
        // zoomed sight, so it gets the smallest flash; the AH-6's pylon miniguns a modest one.
        var flash = ModParticleTypes.GUN_MUZZLE_FLASH.get();
        if ("mi28".equals(this.vehicleDataId().getPath()) || this.vehicleData().defaults().vehicleType() == VehicleType.LAND) {
            // An armoured vehicle's coax fires beside its gunner's sight: the smallest flash (review, 2026-11-18).
            flash = ModParticleTypes.SMALL_GUN_MUZZLE_FLASH.get();
        } else if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER || this.isJet()) {
            flash = ModParticleTypes.MEDIUM_GUN_MUZZLE_FLASH.get();
        }
        level.sendParticles(flash, muzzle.x, muzzle.y, muzzle.z, 0, forward.x, forward.y, forward.z, 0.12D);
    }

    private void spawnVehicleMuzzleFlareParticle(ServerLevel level, CannonMuzzleFlareOption option, Vec3 center, Vec3 direction, int count, double radius, double speed) {
        Vec3 forward = direction.normalize();
        Vec3 side = this.randomPerpendicular(forward).normalize();
        Vec3 up = forward.cross(side).normalize();
        int particleCount = Math.max(1, count);
        for (int i = 0; i < particleCount; i++) {
            double angle = 2.0D * Math.PI * i / particleCount;
            Vec3 offset = side.scale(Math.cos(angle) * radius).add(up.scale(Math.sin(angle) * radius));
            Vec3 pos = center.add(offset);
            Vec3 velocity = offset.lengthSqr() > 1.0E-6D ? offset.normalize().add(forward.scale(6.0D)) : forward.scale(6.0D);
            level.sendParticles(option, pos.x, pos.y, pos.z, 0, velocity.x, velocity.y, velocity.z, speed);
        }
    }

    private Vec3 randomPerpendicular(Vec3 direction) {
        Vec3 candidate = new Vec3(direction.y, -direction.x, 0.0D);
        if (candidate.lengthSqr() > 1.0E-4D) {
            return candidate;
        }
        return new Vec3(0.0D, direction.z, -direction.y);
    }

    private void playWeaponFireSound(VehicleWeaponInfo weapon, GunStats stats) {
        SoundEvent sound = VehicleSoundHelper.fireSound(this, weapon, stats);
        this.level().playSound(null, this.getX(), this.getY(), this.getZ(), sound, SoundSource.PLAYERS, 7.5F, 1.0F);
    }

    private long lastReloadSoundTick = Long.MIN_VALUE;
    @Nullable
    private net.minecraft.resources.Identifier lastReloadSoundId;

    private void playWeaponReloadSound(VehicleWeaponInfo weapon, @Nullable GunStats stats, boolean start) {
        if (stats == null) {
            return;
        }
        var sound = start ? stats.reloadStartSoundEvent() : stats.reloadEndSoundEvent().or(() -> stats.reloadLoadSoundEvent());
        sound.ifPresent(value -> {
            long tick = this.level().getGameTime();
            net.minecraft.resources.Identifier id = value.location();
            if (tick == this.lastReloadSoundTick && id.equals(this.lastReloadSoundId)) {
                return;
            }
            this.lastReloadSoundTick = tick;
            this.lastReloadSoundId = id;
            ServerPlayer gunner = null;
            if (this instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity && this.level() instanceof ServerLevel) {
                for (Entity passenger : this.getPassengers()) {
                    if (passenger instanceof ServerPlayer player
                            && this.getSeatIndex(player) == ttv.migami.jeg.vehicle.entity.Ac130Entity.GUNNER_SEAT
                            && ServerPlayNetworking.canSend(player, ttv.migami.jeg.network.GunReportPayload.TYPE)) {
                        gunner = player;
                        break;
                    }
                }
            }
            if (gunner != null) {
                ServerPlayNetworking.send(gunner, new ttv.migami.jeg.network.GunReportPayload(this.position(),
                        ttv.migami.jeg.network.GunReportPayload.AC130_CREW_RELOAD + id, 2.0F, this.getId()));
            }
            this.level().playSound(gunner, this.getX(), this.getY(), this.getZ(), value, SoundSource.PLAYERS, 2.0F, 1.0F);
        });
    }

    private boolean isRotaryGun(@Nullable VehicleWeaponInfo weapon) {
        return weapon != null && this.isRotaryWeapon(weapon);
    }

    /** The LAV-AD's five-barrel GAU-12/U. */
    public static final Identifier GAU12_CANNON = ttv.migami.jeg.Reference.id("vehicle_gau12_cannon");

    /**
     * A rotary gun spools up before it fires and runs down after (the Mi-28's chin gun, the HPJ-11's 30 mm, the LAV-AD's
     * GAU-12/U).
     */
    protected boolean isRotaryWeapon(VehicleWeaponInfo weapon) {
        return "mi28".equals(this.vehicleDataId().getPath()) && VehicleSoundHelper.isHelicopterGun(this, weapon)
                || GAU12_CANNON.equals(weapon.weaponId());
    }

    /** The rotary gun is wanted with nobody at its trigger (an air defence engaging on automatic). */
    protected boolean rotaryGunDemanded() {
        return false;
    }

    /** Lets a vehicle fit its gun's rounds (an air defence's proximity fuze) as they are fired. */
    protected void configureVehicleRound(BulletEntity bullet, VehicleWeaponInfo weapon) {
    }

    /** Whether fire with nobody at the gun costs nothing (a base defence on automatic: unlimited ammunition). */
    protected boolean unmannedFireIsFree() {
        return false;
    }

    /**
     * Server: fires a gun with nobody at it (an air defence on automatic), along {@code direction}, through the shared
     * gun path's ammunition, energy, fire rate, muzzle flash and firing loop. The rounds are the vehicle's own.
     * Returns whether a round left the muzzle.
     */
    protected boolean fireUnmanned(int slot, Vec3 direction) {
        var weapons = this.vehicleData().defaults().weapons();
        if (slot < 0 || slot >= weapons.size() || this.isTurretDamaged() || this.isWeaponSlotReloading(slot)
                || this.weaponFireCooldown(slot, -1) > 0 || direction.lengthSqr() < 1.0E-4D) {
            return false;
        }
        VehicleWeaponInfo weapon = weapons.get(slot);
        GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
        boolean free = this.unmannedFireIsFree();
        if (stats == null || !this.canFireWeapon(weapon) || !this.vehicleGunReady(weapon)
                || !free && (!this.hasEnergy(weapon.energyCost()) || !this.hasAmmo(weapon))) {
            return false;
        }
        if (!free && (!this.consumeEnergy(weapon.energyCost()) || !this.consumeAmmo(weapon, 1))) {
            return false;
        }
        Vec3 aim = direction.normalize();
        Vec3 muzzle = this.weaponMuzzlePosition(weapon, aim, 1.15D, 0.9D);
        this.spawnVehicleMuzzleFlare(weapon, muzzle, aim);
        // Heard as when manned: the gun's report (the sentry on automatic fired silently before, 2026-11-18). A gun
        // with no report set (the HPJ-11's rotary gun) is heard through its firing loop instead.
        var report = this.reportFor(weapon);
        if (report != null && this.level() instanceof ServerLevel reportLevel) {
            ttv.migami.jeg.network.GunReportPayload.send(reportLevel, this, muzzle, report.sound(), report.loudness());
        }
        Vec3 shot = stats.spread() > 0.0F ? this.withGunDispersion(aim, stats.spread()) : aim;
        BulletEntity bullet = new BulletEntity(this.level(), this, stats, shot.scale(stats.projectileSpeed()), stats.damage());
        bullet.setVehicleRound();
        if (this.firesLongRangeRounds(weapon)) {
            bullet.setLongRangeRound();
        }
        this.configureVehicleRound(bullet, weapon);
        bullet.initialisePosition(muzzle);
        this.level().addFreshEntity(bullet);
        if (this.level() instanceof ServerLevel serverLevel) {
            bullet.sendTrailToClients(serverLevel);
        }
        this.setWeaponFireCooldown(slot, -1, stats.fireDelay());
        this.entityData.set(DATA_WEAPON_FIRING, true);
        this.entityData.set(DATA_ACTIVE_FIRE_WEAPON, slot);
        return true;
    }

    private boolean vehicleGunReady(@Nullable VehicleWeaponInfo weapon) {
        return !this.isRotaryGun(weapon) || this.rotaryGunSpin() >= 1.0F;
    }

    private void tickRotaryGun(@Nullable LivingEntity shooter, @Nullable VehicleWeaponInfo weapon) {
        boolean requested = this.isRotaryGun(weapon) && this.shouldLoopVehicleFireSound(shooter, weapon, this.weaponFireInput)
                || this.rotaryGunDemanded();
        for (var entry : this.aiWeaponControlBySeat.entrySet()) {
            LivingEntity controller = this.aiWeaponController(entry.getValue(), entry.getKey());
            VehicleWeaponInfo aiWeapon = controller == null ? null : this.selectedWeapon(controller);
            requested |= this.isRotaryGun(aiWeapon) && this.shouldLoopVehicleFireSound(controller, aiWeapon, entry.getValue().fire());
        }
        float spin = this.rotaryGunSpin();
        this.entityData.set(DATA_ROTARY_GUN_REQUESTED, requested);
        this.entityData.set(DATA_ROTARY_GUN_SPIN, requested
                ? Math.min(1.0F, spin + 1.0F / ROTARY_GUN_SPOOL_TICKS)
                : Math.max(0.0F, spin - 1.0F / ROTARY_GUN_STOP_TICKS));
    }

    private boolean shouldLoopVehicleFireSound(@Nullable LivingEntity shooter, @Nullable VehicleWeaponInfo weapon, boolean fireInput) {
        boolean helicopterGun = weapon != null && (VehicleSoundHelper.isHelicopterGun(this, weapon) || VehicleSoundHelper.isJetGun(this, weapon));
        if (shooter == null
                || weapon == null
                || (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER && !helicopterGun)
                || (!helicopterGun && this.usesGunMuzzleFlash(weapon.weaponId().getPath()))
                || !fireInput
                || this.isWeaponSlotReloading(this.selectedVehicleWeaponIndex(shooter))
                || this.isTurretDamaged()
                || !this.canUseSelectedWeapon(shooter, weapon)
                || weapon.guided()) {
            return false;
        }
        GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
        if (stats == null || (!helicopterGun && stats.fireDelay() > 4) || !this.hasEnergy(weapon.energyCost())) {
            return false;
        }
        if (this.usesSharedVehicleReloadSystem(shooter)) {
            return this.selectedWeaponLoadedAmmo(shooter) > 0;
        }
        return this.hasAmmo(weapon);
    }

    /**
     * A gun on a pintle aimed by its own seat's view (the PLZ-05's roof machine gun): its muzzle in the world for a shot
     * along {@code direction}, or null to place the muzzle from the data.
     */
    @Nullable
    protected Vec3 seatGunMuzzle(VehicleWeaponInfo weapon, Vec3 direction) {
        return null;
    }

    /**
     * Whether this weapon's bullets fly flat to their full range past the loaded world, as aircraft guns' do: every
     * ground vehicle gun with a report (fleet plan Phase 0.3).
     */
    protected boolean firesLongRangeRounds(VehicleWeaponInfo weapon) {
        // The LAV-AD's GAU-12 has no report (CiwsAudio loops instead) but flies the long-range path as the HPJ-11's gun.
        return this.reportFor(weapon) != null || GAU12_CANNON.equals(weapon.weaponId());
    }

    private Vec3 weaponMuzzlePosition(VehicleWeaponInfo weapon, Vec3 direction, double fallbackForwardOffset, double fallbackHeight) {
        Vec3 seatGun = this.seatGunMuzzle(weapon, direction);
        if (seatGun != null) {
            return seatGun;
        }
        Vec3 articulatedMuzzle = this.articulatedWeaponMuzzlePosition(weapon);
        if (articulatedMuzzle != null) {
            return articulatedMuzzle;
        }
        if (weapon.hasMuzzle() && this.usesVehiclePoseTransform()) {
            // Aircraft pylons are bolted to the hull: place the muzzle with the hull's attitude, not the aim direction,
            // so a gunner looking sideways does not swing the rocket pods round the nose.
            return this.position().add(this.rotateLocalOffsetWithPose(this.muzzleX(weapon), weapon.muzzleY(), weapon.muzzleZ(), 1.0F));
        }
        if (weapon.hasMuzzle()) {
            Vec3 aim = direction.normalize();
            Vec3 side = new Vec3(aim.z, 0.0D, -aim.x);
            if (side.lengthSqr() < 1.0E-4D) {
                side = this.rotateLocalOffset(1.0D, 0.0D, 0.0D);
            } else {
                side = side.normalize();
            }
            return this.position()
                    .add(0.0D, weapon.muzzleY(), 0.0D)
                    .add(side.scale(this.muzzleX(weapon)))
                    .add(aim.scale(weapon.muzzleZ()));
        }
        return this.position().add(0.0D, fallbackHeight, 0.0D).add(direction.scale(fallbackForwardOffset));
    }

    /** The muzzle's sideways offset, on the far side for the mirrored barrel of a pair of guns. */
    private double muzzleX(VehicleWeaponInfo weapon) {
        return weapon.mirrored() && this.mirroredShot ? -weapon.muzzleX() : weapon.muzzleX();
    }

    @Nullable
    private Vec3 articulatedWeaponMuzzlePosition(VehicleWeaponInfo weapon) {
        if (!this.usesArticulatedTurretMuzzle(weapon)) {
            return null;
        }
        var turret = this.vehicleData().defaults().turret();
        Vec3 at = this.restMuzzle(weapon);
        return this.articulatedBarrelPosition(
                at.x - turret.barrelX(),
                at.y - turret.originY() - turret.barrelY(),
                at.z - turret.originZ() - turret.barrelZ(),
                1.0F
        );
    }

    /** Set while a missile leaves: its round is already off the magazine count, so the tube is the one before the count's. */
    private boolean launchingFromTube;

    /**
     * The weapon's muzzle at rest, in vehicle data space: for a launcher with tubes (the LAV-AD's Stinger pods), the tube
     * whose round goes next, in the tubes' firing order, by the rounds still loaded; otherwise its one muzzle.
     */
    private Vec3 restMuzzle(VehicleWeaponInfo weapon) {
        var tubes = weapon.tubes();
        if (!tubes.isEmpty()) {
            int slot = this.vehicleData().defaults().weapons().indexOf(weapon);
            if (slot >= 0) {
                int rounds = this.weaponLoadedAmmo(slot) + (this.launchingFromTube ? 1 : 0);
                return tubes.get(Math.floorMod(tubes.size() - rounds, tubes.size()));
            }
        }
        return new Vec3(weapon.muzzleX(), weapon.muzzleY(), weapon.muzzleZ());
    }

    // ---- The Mavericks' hold-fire lock (VehicleMissileProfile#holdLockTicks; the A-10's AGM-65 1.0 s, the AGM-65G 1.5 s).

    private static final float NO_HOLD_POINT_Y = -1.0E9F;
    /** The ground point a lock holds is this far in front of the surface the mark meets, so the missile arrives in the block. */
    private static final double HOLD_POINT_DEPTH = 0.3D;
    /** Nearer than this a mark on the ground is not a target (the cockpit's own nose and strip). */
    private static final double HOLD_POINT_MIN_RANGE = 24.0D;
    private int holdLockProgress;
    private int holdLockEntityId = -1;
    @Nullable
    private Vec3 holdLockPoint;
    private boolean holdLockTouched;
    /** The hold-fire lock's point is this long-range contact's (EnemyContacts), not the ground's. */
    @Nullable
    private java.util.UUID holdLockContact;
    /** A hold-fire lock has launched its missile: nothing builds again until fire has been let go (one missile per trigger pull). */
    private boolean holdLockSpent;
    @Nullable
    private Vec3 scopeHoldAnchor;
    @Nullable
    private HitResult scopeSeekHit;

    /** The hold-fire lock's server state as text, for tests. */
    public String holdLockDebug() {
        return "progress " + this.holdLockProgress + " entity " + this.holdLockEntityId + " point " + this.holdLockPoint + " spent " + this.holdLockSpent
                + " fireInput " + this.weaponFireInput + " seekInput " + this.seekInput + " controller " + this.weaponControllerId
                + " selected " + (this.weaponController() == null ? "none" : String.valueOf(this.selectedVehicleWeaponId(this.weaponController())));
    }
    private int nextHoldLockQueryTick;
    private int nextLockingWarningTick;

    /**
     * Server, each tick fire is held with a Maverick selected: builds the lock on what the aiming mark is on (the same cone,
     * range, smoke and cover rules and 4-tick search as the seek key; with no vehicle or creature under the mark, the
     * ground point it meets), restarting it when the lock is lost or moves to something else. True once the lock is
     * complete: the missile may leave. A launcher without a hold-fire lock, an AI's gun, and a seek key or pod already on
     * the target all return true at once.
     */
    private boolean holdLockAllowsLaunch(@Nullable LivingEntity shooter, @Nullable VehicleWeaponInfo weapon, boolean seekInput, int aiSeatIndex) {
        if (aiSeatIndex >= 0 || shooter == null || weapon == null || !weapon.guided() || !this.isJet()) {
            return true;
        }
        VehicleMissileProfile profile = VehicleMissileProfile.get(weapon.weaponId());
        int needed = profile.holdLockTicks();
        if (needed <= 0) {
            return true;
        }
        if (this.groundSeekPoint != null && this.seekControllerId == shooter.getId()) {
            this.clearHoldLock();
            return true;
        }
        if (seekInput) {
            this.clearHoldLock();
            return !this.isA10Vehicle() || this.freshAimPoint(shooter) == null || this.scopeSeekHit != null;
        }
        this.holdLockTouched = true;
        if (this.holdLockSpent) {
            // The tick after the launch: the lock shown complete for one tick goes now (clearHoldLock only sends on change).
            this.clearHoldLock();
            return false;
        }
        // Zoomed in, the lock builds on what the targeting pod's crosshair is on, as from the cockpit on the mark (the user,
        // 2026-12-02: "I should be able to lock inside the right click view"; before, the pod fired at once).
        Vec3 podPoint = this.freshAimPoint(shooter);
        if (this.isA10Vehicle() && podPoint != null) {
            this.tickScopeHoldLock(shooter, profile, podPoint);
        } else {
            this.scopeHoldAnchor = null;
            Vec3 view = podPoint != null ? podPoint.subtract(shooter.getEyePosition()) : shooter.getViewVector(1.0F);
            this.tickHoldLockTarget(shooter, profile, view);
        }
        if (this.holdLockEntityId < 0 && this.holdLockPoint == null) {
            return false;
        }
        if (this.holdLockProgress < needed) {
            this.setHoldLock(this.holdLockEntityId, this.holdLockPoint, this.holdLockProgress + 1);
            if (this.holdLockProgress == 1 && needed > 1 && this.holdLockEntityId >= 0) {
                this.warnLockingTarget(this.holdLockEntityId);
            }
        }
        return this.holdLockProgress >= needed;
    }

    private void tickScopeHoldLock(LivingEntity shooter, VehicleMissileProfile profile, Vec3 aim) {
        HitResult hit = this.scopeLockHit(shooter, profile, aim, true);
        if (hit instanceof EntityHitResult entityHit) {
            int id = entityHit.getEntity().getId();
            this.setHoldLock(id, null, id == this.holdLockEntityId ? this.holdLockProgress : 0);
            this.scopeHoldAnchor = null;
        } else if (hit != null) {
            Vec3 point = hit.getLocation();
            boolean held = this.scopeHoldAnchor != null && point.distanceToSqr(this.scopeHoldAnchor) <= 4.0D;
            if (!held) {
                this.scopeHoldAnchor = point;
            }
            this.setHoldLock(-1, point, held ? this.holdLockProgress : 0);
        } else {
            this.clearHoldLock();
        }
    }

    @Nullable
    private HitResult scopeLockHit(LivingEntity shooter, VehicleMissileProfile profile, Vec3 aim, boolean assistVehicles) {
        SeatInfo seat = this.seatForPassenger(shooter, this.getPassengers().indexOf(shooter));
        Vec3 eye = this.fixedSeatCameraPosition(seat.zoomCamera(), 1.0F);
        Vec3 delta = aim.subtract(eye);
        double lengthSqr = delta.lengthSqr();
        if (!Double.isFinite(lengthSqr) || lengthSqr < 1.0E-8D) {
            return null;
        }
        Vec3 end = eye.add(delta.scale(this.seekRange() / Math.sqrt(lengthSqr)));
        HitResult block = this.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        Vec3 stop = block.getType() == HitResult.Type.BLOCK ? block.getLocation() : end;
        double distanceSqr = eye.distanceToSqr(stop);
        EntityHitResult closest = null;
        EntityHitResult assisted = null;
        double assistedAngle = Double.POSITIVE_INFINITY;
        for (Entity candidate : this.level().getEntities(this, new AABB(eye, stop).inflate(1.0D),
                entity -> entity.isAlive() && (entity instanceof VehicleDecoyEntity || profile.canLock(entity, shooter, this)))) {
            if (!(candidate instanceof VehicleDecoyEntity) && VehicleDecoyEntity.isSmokeBlockingTarget(candidate)) {
                continue;
            }
            AABB box = candidate.getBoundingBox();
            Vec3 hit = box.clip(eye, stop).orElse(null);
            if (hit != null && eye.distanceToSqr(hit) < distanceSqr) {
                distanceSqr = eye.distanceToSqr(hit);
                closest = new EntityHitResult(candidate, hit);
            }
            if (closest == null && assistVehicles && candidate instanceof VehicleEntity) {
                Vec3 near = box.inflate(1.0D).clip(eye, stop).orElse(null);
                if (near == null) {
                    continue;
                }
                Vec3 hull = new Vec3(Mth.clamp(near.x, box.minX, box.maxX), Mth.clamp(near.y, box.minY, box.maxY),
                        Mth.clamp(near.z, box.minZ, box.maxZ));
                double offset = near.distanceToSqr(hull) / Math.max(1.0D, eye.distanceToSqr(near));
                if (offset < assistedAngle && this.level().clip(new ClipContext(eye, hull, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, this)).getType() == HitResult.Type.MISS) {
                    assistedAngle = offset;
                    assisted = new EntityHitResult(candidate, hull);
                }
            }
        }
        if (closest != null) {
            return closest;
        }
        if (assisted != null) {
            return assisted;
        }
        return block.getType() == HitResult.Type.BLOCK && distanceSqr >= HOLD_POINT_MIN_RANGE * HOLD_POINT_MIN_RANGE ? block : null;
    }

    /** {@code look}: the way the mark points from the pilot's eye (the view, or toward the pod's crosshair point). */
    private void tickHoldLockTarget(LivingEntity shooter, VehicleMissileProfile profile, Vec3 look) {
        if (look.lengthSqr() < 1.0E-8D) {
            this.clearHoldLock();
            return;
        }
        Vec3 view = look.normalize();
        if (view.lengthSqr() < 1.0E-4D) {
            this.clearHoldLock();
            return;
        }
        Entity held = this.holdLockEntityId < 0 ? null : this.heldTarget(this.holdLockEntityId, shooter, view, profile);
        if (held == null && this.holdLockContact != null && this.level() instanceof ServerLevel serverLevel) {
            // A lock on a far contact: once its vehicle is in the loaded world the lock is on the vehicle; until then it
            // holds while the contact stays in the cone and in sight.
            Entity arrived = serverLevel.getEntity(this.holdLockContact);
            if (arrived != null && profile.canLock(arrived, shooter, this)) {
                this.setHoldLock(arrived.getId(), null, this.holdLockProgress);
                held = this.heldTarget(this.holdLockEntityId, shooter, view, profile);
            } else if (ttv.migami.jeg.vehicle.ai.EnemyContacts.held(serverLevel, this.holdLockContact, shooter.getEyePosition(), view,
                    this.seekRange(), this.seekMinDot()) != null) {
                return;
            } else {
                this.setHoldLock(-1, null, 0);
            }
        }
        boolean pointHeld = held == null && this.holdLockEntityId < 0 && this.holdLockPoint != null && this.holdPointStillUnderMark(shooter, view);
        if (held != null) {
            // A lock on an entity holds without a search, as the seek key's does. The synced point follows the target's
            // centre: beyond its tracking range (224 blocks for a ground vehicle) the client has no entity to draw the ring at.
            this.syncHoldLockPoint(holdLockCentre(held));
            return;
        }
        if (!pointHeld) {
            this.setHoldLock(-1, null, 0);
        }
        if (this.tickCount < this.nextHoldLockQueryTick) {
            return;
        }
        this.nextHoldLockQueryTick = this.tickCount + LOCK_QUERY_INTERVAL_TICKS;
        // A vehicle or creature under the mark wins over the ground (also over a point held a moment ago).
        Entity found = this.findLookTarget(shooter, view, this.seekRange(), this.seekMinDot(), profile);
        ttv.migami.jeg.vehicle.ai.EnemyContacts.Contact contact = found == null && this.level() instanceof ServerLevel serverLevel
                ? ttv.migami.jeg.vehicle.ai.EnemyContacts.find(serverLevel, this, shooter.getEyePosition(), view, this.seekRange(), this.seekMinDot(),
                        c -> profile.canLockContact(c.air()))
                : null;
        if (found != null) {
            this.setHoldLock(found.getId(), null, 0);
        } else if (contact != null) {
            // An enemy beyond the loaded world, from the raid's records: locked as the point it is at.
            this.setHoldLock(-1, contact.centre(), 0);
            this.holdLockContact = contact.uuid;
        } else if (!pointHeld) {
            Vec3 point = this.groundPointUnderMark(shooter, view);
            if (point != null) {
                this.setHoldLock(-1, point, 0);
            }
        }
    }

    /** The point of the ground the mark meets within the lock range (a block in line of sight), a little inside the surface. */
    @Nullable
    private Vec3 groundPointUnderMark(LivingEntity shooter, Vec3 view) {
        return this.groundPointUnderMark(shooter.getEyePosition(), view);
    }

    @Nullable
    private Vec3 groundPointUnderMark(Vec3 eye, Vec3 view) {
        HitResult hit = this.level().clip(new ClipContext(eye, eye.add(view.scale(this.seekRange())), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        if (hit.getType() != HitResult.Type.BLOCK || hit.getLocation().distanceTo(eye) < HOLD_POINT_MIN_RANGE) {
            return null;
        }
        return hit.getLocation().add(view.scale(HOLD_POINT_DEPTH));
    }

    /** A point lock holds while the mark stays inside the lock cone and range and the point is still in line of sight. */
    private boolean holdPointStillUnderMark(LivingEntity shooter, Vec3 view) {
        Vec3 eye = shooter.getEyePosition();
        Vec3 toPoint = this.holdLockPoint.subtract(eye);
        double distance = toPoint.length();
        if (distance < 1.0D || distance > this.seekRange() || toPoint.normalize().dot(view) <= this.seekMinDot()) {
            return false;
        }
        Vec3 stop = eye.add(toPoint.scale((distance - 1.0D) / distance));
        return this.level().clip(new ClipContext(eye, stop, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this)).getType() == HitResult.Type.MISS;
    }

    private void setHoldLock(int entityId, @Nullable Vec3 point, int progress) {
        if (point == null || point != this.holdLockPoint) {
            this.holdLockContact = null;
        }
        this.holdLockEntityId = entityId;
        this.holdLockPoint = point;
        this.holdLockProgress = progress;
        this.entityData.set(DATA_HOLD_LOCK_PROGRESS, progress);
        this.entityData.set(DATA_HOLD_LOCK_TARGET, entityId);
        Vec3 shown = point;
        if (shown == null && entityId >= 0) {
            Entity target = this.level().getEntity(entityId);
            shown = target == null ? null : holdLockCentre(target);
        }
        this.syncHoldLockPoint(shown);
    }

    /** Where the HUD draws a hold-fire lock on an entity: the middle of its box (VehicleHudOverlay.holdLockDrawPoint). */
    public static Vec3 holdLockCentre(Entity target) {
        return target.position().add(0.0D, target.getBbHeight() * 0.5D, 0.0D);
    }

    /** The synced lock point; the data only goes out when it moved (a parked target's sends nothing). */
    private void syncHoldLockPoint(@Nullable Vec3 point) {
        this.entityData.set(DATA_HOLD_LOCK_POINT, point == null ? new org.joml.Vector3f(0.0F, NO_HOLD_POINT_Y, 0.0F)
                : new org.joml.Vector3f((float) point.x, (float) point.y, (float) point.z));
    }

    private void clearHoldLock() {
        this.scopeHoldAnchor = null;
        if (this.holdLockProgress != 0 || this.holdLockEntityId >= 0 || this.holdLockPoint != null) {
            this.setHoldLock(-1, null, 0);
        }
        this.nextHoldLockQueryTick = 0;
    }

    private void tickMissileLock() {
        if (!this.hasVehicleWeapons()) {
            this.entityData.set(DATA_MISSILE_LOCKED, false);
            this.entityData.set(DATA_MISSILE_LOCK_TARGET, -1);
            return;
        }
        Entity target = null;
        this.scopeSeekHit = null;
        ttv.migami.jeg.vehicle.ai.EnemyContacts.Contact contact = null;
        boolean designate = this.groundSeekPressed;
        this.groundSeekPressed = false;
        LivingEntity shooter = this.seekInput || designate || this.groundSeekPoint != null ? this.seekController() : null;
        VehicleWeaponInfo weapon = shooter == null ? null : this.selectedWeapon(shooter);
        boolean cancel = designate && this.groundSeekPoint != null;
        if (cancel || weapon != this.groundSeekWeapon
                || this.groundSeekPoint != null && this.position().distanceTo(this.groundSeekPoint) > this.seekRange()) {
            this.groundSeekPoint = null;
            this.groundSeekWeapon = null;
        }
        if (!cancel && this.groundSeekPoint == null && (this.seekInput || designate)
                && shooter != null && weapon != null && weapon.guided() && VehicleMissileProfile.get(weapon.weaponId()).usesLockOn()) {
            VehicleMissileProfile profile = VehicleMissileProfile.get(weapon.weaponId());
            Vec3 scopeAim = this.isA10Vehicle() ? this.freshAimPoint(shooter) : null;
            Vec3 direction = shooter.getViewVector(1.0F).normalize();
            if (scopeAim != null) {
                HitResult hit = this.scopeLockHit(shooter, profile, scopeAim, false);
                if (this.seekInput && hit instanceof EntityHitResult entityHit) {
                    this.scopeSeekHit = entityHit;
                    target = entityHit.getEntity();
                } else if (designate && hit != null && hit.getType() == HitResult.Type.BLOCK) {
                    this.groundSeekPoint = hit.getLocation();
                }
            } else if (direction.lengthSqr() >= 1.0E-4D) {
                boolean searched = designate || this.tickCount >= this.nextLockQueryTick;
                if (searched) {
                    // The search is a box over the whole lock range: made every few ticks, the result held between.
                    this.nextLockQueryTick = this.tickCount + LOCK_QUERY_INTERVAL_TICKS;
                    target = this.findLookTarget(shooter, direction, this.seekRange(), this.seekMinDot(), profile);
                } else {
                    target = this.heldLockTarget(shooter, direction, profile);
                }
                if (target == null && this.level() instanceof ServerLevel serverLevel) {
                    // Nothing loaded there: an enemy beyond the loaded world, from the raid's records.
                    Vec3 eye = shooter.getEyePosition();
                    contact = searched
                            ? ttv.migami.jeg.vehicle.ai.EnemyContacts.find(serverLevel, this, eye, direction, this.seekRange(), this.seekMinDot(),
                                    c -> profile.canLockContact(c.air()))
                            : ttv.migami.jeg.vehicle.ai.EnemyContacts.held(serverLevel, this.seekContact, eye, direction, this.seekRange(), this.seekMinDot());
                }
                if (designate && target == null && contact == null) {
                    Vec3 angles = this.poseAngles(1.0F);
                    Vec3 bore = Vec3.directionFromRotation((float) angles.y, (float) angles.x);
                    this.groundSeekPoint = this.groundPointUnderMark(this.cameraPositionFor(shooter, 1.0F), bore);
                }
            }
            if (this.groundSeekPoint != null) {
                this.groundSeekWeapon = weapon;
            }
            if (!this.seekInput && this.groundSeekPoint == null) {
                target = null;
                contact = null;
            }
        }
        this.seekContact = contact == null ? null : contact.uuid;
        this.entityData.set(DATA_MISSILE_LOCKED, target != null || contact != null || this.groundSeekPoint != null);
        if (this.isA10Vehicle()) {
            Vec3 point = this.scopeSeekHit == null ? this.groundSeekPoint : this.scopeSeekHit.getLocation();
            this.entityData.set(DATA_SCOPE_SEEK_POINT, point == null ? new org.joml.Vector3f(0.0F, NO_HOLD_POINT_Y, 0.0F)
                    : new org.joml.Vector3f((float) point.x, (float) point.y, (float) point.z));
        }
        this.entityData.set(DATA_MISSILE_LOCK_TARGET, target == null ? -1 : target.getId());
        this.entityData.set(DATA_MISSILE_LOCK_CONTACT, contact == null ? -1 : contact.id);
        if (this.shouldWarnSeekTarget() && target != null && this.tickCount % VEHICLE_WARNING_SOUND_INTERVAL_TICKS == 0) {
            this.warnSeekTarget(target);
        }
    }

    /** The lock search runs at most this often while the seek key is held. */
    private static final int LOCK_QUERY_INTERVAL_TICKS = 4;
    /** The seek lock's contact (server), when it is on one. */
    @Nullable
    private java.util.UUID seekContact;
    private int nextLockQueryTick;

    /**
     * The lock found by the last search, kept between searches while it still holds: alive, still lockable, within
     * range, inside the lock cone of where the shooter looks now and not hidden by smoke or a block. Otherwise the lock
     * drops at once.
     */
    @Nullable
    private Entity heldLockTarget(LivingEntity shooter, Vec3 direction, VehicleMissileProfile profile) {
        return this.heldTarget(this.entityData.get(DATA_MISSILE_LOCK_TARGET), shooter, direction, profile);
    }

    /** {@link #heldLockTarget} for the lock on entity {@code id} (the seek key's, or the hold-fire lock's). */
    @Nullable
    private Entity heldTarget(int id, LivingEntity shooter, Vec3 direction, VehicleMissileProfile profile) {
        if (id < 0) {
            return null;
        }
        Entity held = this.level().getEntity(id);
        if (held == null || !held.isAlive() || !(held instanceof VehicleDecoyEntity || profile.canLock(held, shooter, this))) {
            return null;
        }
        Vec3 eye = shooter.getEyePosition();
        Vec3 center = held instanceof LivingEntity living ? living.getEyePosition() : held.position().add(0.0D, held.getBbHeight() * 0.5D, 0.0D);
        Vec3 toTarget = center.subtract(eye);
        double distance = toTarget.length();
        if (distance <= 0.0D || distance > this.seekRange() || toTarget.normalize().dot(direction) <= this.seekMinDot()) {
            return null;
        }
        // Smoke and cover are checked every tick like the full search does (one small query and one ray on this target).
        return this.canSeeMissileTarget(eye, center, held) ? held : null;
    }

    private void warnLockingTarget(int targetId) {
        if (this.tickCount < this.nextLockingWarningTick || !this.shouldWarnSeekTarget()) {
            return;
        }
        Entity target = this.level().getEntity(targetId);
        if (target instanceof ServerPlayer || target instanceof VehicleEntity vehicle
                && hasRadarWarningSystem(vehicle) && vehicle.activeWarningMessageKey().isEmpty()) {
            this.nextLockingWarningTick = this.tickCount + VEHICLE_WARNING_SOUND_INTERVAL_TICKS;
            warnTarget(target, "subtitle.jeg.vehicle.locking_warning", VehicleSoundHelper.lockingWarning(), 14.0F, 1.7F);
        }
    }

    private void warnSeekTarget(Entity target) {
        this.warnTarget(target, "message.jeg.vehicle.lock_warning", VehicleSoundHelper.lockedWarning(), 14.0F, 1.7F);
    }

    public static boolean hasRadarWarningSystem(Entity target) {
        return target instanceof VehicleEntity vehicle && RADAR_WARNING_VEHICLES.contains(vehicle.vehicleDataId().getPath());
    }

    public static void warnIncomingMissileTarget(Entity target) {
        warnTarget(target, "message.jeg.vehicle.missile_warning", VehicleSoundHelper.missileWarning(), 14.0F, 1.0F);
    }

    private static Component warningMessage(String key, int tickCount) {
        ChatFormatting color = (tickCount / 10) % 2 == 0 ? ChatFormatting.RED : ChatFormatting.DARK_RED;
        return Component.translatable(key).withStyle(style -> style.withColor(color).withBold(true));
    }

    private static void warnTarget(Entity target, String messageKey, SoundEvent sound, float volume, float pitch) {
        if (target instanceof ServerPlayer player) {
            warnPlayer(player, warningMessage(messageKey, target.tickCount), sound, volume, pitch);
            return;
        }
        if (!hasRadarWarningSystem(target)) {
            return;
        }
        if (target instanceof VehicleEntity vehicle) {
            vehicle.showVehicleWarning(messageKey);
            vehicle.playVehicleWarningSound(messageKey, sound, volume, pitch);
            return;
        }
        target.level().playSound(
                null,
                target.getX(),
                target.getY(),
                target.getZ(),
                sound,
                SoundSource.PLAYERS,
                volume,
                pitch
        );
    }

    void showVehicleWarning(String messageKey) {
        this.entityData.set(DATA_WARNING_MESSAGE, messageKey);
        this.entityData.set(DATA_WARNING_UNTIL_TICK, this.tickCount + VEHICLE_WARNING_DISPLAY_TICKS);
    }

    void playVehicleWarningSound(String messageKey, SoundEvent sound, float volume, float pitch) {
        if (messageKey.equals(this.lastVehicleWarningSoundKey)
                && this.tickCount - this.lastVehicleWarningSoundTick < VEHICLE_WARNING_SOUND_INTERVAL_TICKS) {
            return;
        }
        this.lastVehicleWarningSoundKey = messageKey;
        this.lastVehicleWarningSoundTick = this.tickCount;
        this.level().playSound(
                null,
                this.getX(),
                this.getY(),
                this.getZ(),
                sound,
                SoundSource.PLAYERS,
                volume,
                pitch
        );
    }

    private static void warnPlayer(ServerPlayer player, Component message, SoundEvent sound, float volume, float pitch) {
        player.sendSystemMessage(message, true);
        playWarningSound(player, sound, volume, pitch);
    }

    private static void playWarningSound(ServerPlayer player, SoundEvent sound, float volume, float pitch) {
        player.level().playSound(
                null,
                player.getX(),
                player.getY(),
                player.getZ(),
                sound,
                SoundSource.PLAYERS,
                volume,
                pitch
        );
    }

    private void launchMissile(LivingEntity shooter, Vec3 direction, GunStats stats, boolean seekInput) {
        VehicleWeaponInfo weapon = this.selectedWeapon(shooter);
        if (weapon == null) {
            return;
        }
        this.launchingFromTube = true;
        Vec3 muzzle = this.weaponMuzzlePosition(weapon, direction, 1.25D, 0.95D);
        this.launchingFromTube = false;
        VehicleMissileProfile profile = VehicleMissileProfile.get(weapon.weaponId());
        Vec3 velocity = direction.scale(profile.maxSpeed() * VehicleMissileEntity.LAUNCH_SPEED_SHARE).add(this.getDeltaMovement());
        // A jet's missiles go where the targeting pod looks while the pilot is zoomed in (the pod's point is sent only
        // then): onto the vehicle or creature there, else to the spot itself. Otherwise they lock on with the seek key
        // to what the pilot looks at, or fly straight down the nose. A Maverick (hold-fire lock) goes to its lock instead,
        // whether it was built from the cockpit or through the pod.
        Vec3 designated = this.isJet() ? this.freshAimPoint(shooter) : null;
        Vec3 groundLock = this.seekControllerId == shooter.getId() ? this.groundSeekPoint : null;
        boolean fromScopeSeek = groundLock != null || seekInput && this.isA10Vehicle() && designated != null;
        Vec3 seekDirection = this.isJet() ? shooter.getViewVector(1.0F).normalize() : direction;
        Entity target = null;
        // A Maverick whose hold-fire lock is complete (neither the seek key nor the pod on it) goes to that lock.
        // From the cockpit or the pod alike: the pod's crosshair only aims the lock now, and the missile goes to the lock.
        boolean fromHoldLock = !fromScopeSeek && !seekInput && profile.locksByHoldingFire() && this.holdLockProgress >= profile.holdLockTicks();
        if (fromHoldLock || fromScopeSeek) {
            designated = null;
        }
        Vec3 holdPoint = null;
        java.util.UUID contact = null;
        Vec3 contactPoint = null;
        if (fromHoldLock) {
            target = this.holdLockEntityId >= 0 ? this.level().getEntity(this.holdLockEntityId) : null;
            holdPoint = target == null ? this.holdLockPoint : null;
            contact = target == null ? this.holdLockContact : null;
        } else if (fromScopeSeek) {
            target = this.scopeSeekHit instanceof EntityHitResult entityHit ? entityHit.getEntity() : null;
            holdPoint = groundLock;
        } else if (profile.usesLockOn()) {
            target = designated != null
                    ? this.findDesignatedTarget(shooter, designated, profile)
                    : seekInput ? this.launchLockTarget(shooter, seekDirection, profile) : null;
            if (target == null && designated == null && seekInput && this.seekContact != null && this.level() instanceof ServerLevel serverLevel) {
                ttv.migami.jeg.vehicle.ai.EnemyContacts.Contact held = ttv.migami.jeg.vehicle.ai.EnemyContacts.get(serverLevel, this.seekContact);
                if (held != null) {
                    contact = held.uuid;
                    contactPoint = held.centre();
                }
            }
        }
        VehicleMissileEntity missile = new VehicleMissileEntity(this.level(), shooter, target, muzzle, velocity, weapon.weaponId());
        missile.scaleDamage(ttv.migami.jeg.vehicle.util.PillagerVehicleDamage.scale(shooter));
        if (contactPoint != null) {
            // A seek lock on a far contact: fire and forget to where it is, homing on the vehicle once that is loaded.
            missile.setFireAndForget();
            missile.setTargetPoint(contactPoint);
        }
        if (contact != null) {
            missile.setTargetContact(contact);
        }
        if (designated != null) {
            missile.setPodGuided();
            if (target == null) {
                missile.setTargetPoint(designated);
            }
        }
        if (fromHoldLock || fromScopeSeek) {
            // Fire and forget: it flies to this lock whatever the pilot does from now on.
            missile.setFireAndForget();
            this.holdLockSpent = fromHoldLock;
            if (holdPoint != null) {
                missile.setTargetPoint(holdPoint);
            }
            // The completed lock stays synced for this tick and is cleared on the next (holdLockAllowsLaunch, spent): the lock
            // completes and the missile leaves in the same tick, so the clients would otherwise never see it locked (no locked
            // ring, no lock tone).
        }
        this.onMissileLaunched(missile, shooter, weapon);
        this.level().addFreshEntity(missile);
        this.spawnVehicleMuzzleFlare(weapon, muzzle, direction);
    }

    /**
     * What a lock-on missile leaving now goes to: the lock the crew holds (formed on where the gunner looks, the one the
     * HUD shows and the target is warned of), else a search along the launch direction. A turret-laid launcher (the
     * LAV-AD's pods) can fire while its turret is still slewing onto the target: a search along the pods then found
     * nothing and the missile flew off unguided although the HUD showed a lock (2026-12-04).
     */
    @Nullable
    private Entity launchLockTarget(LivingEntity shooter, Vec3 launchDirection, VehicleMissileProfile profile) {
        if (this.entityData.get(DATA_MISSILE_LOCK_TARGET) >= 0) {
            Entity held = this.heldLockTarget(shooter, shooter.getViewVector(1.0F).normalize(), profile);
            if (held != null) {
                return held;
            }
        }
        if (this.tickCount < this.nextLockQueryTick) {
            // A search ran inside this window already (seek held): firing must not add another full search to the budget.
            return null;
        }
        this.nextLockQueryTick = this.tickCount + LOCK_QUERY_INTERVAL_TICKS;
        return this.findLookTarget(shooter, launchDirection, this.seekRange(), this.seekMinDot(), profile);
    }

    /** Called as a guided weapon's missile leaves, before it is added: a launcher can set how it is guided (the TOW's wire). */
    protected void onMissileLaunched(VehicleMissileEntity missile, LivingEntity shooter, VehicleWeaponInfo weapon) {
    }

    /** Remembers what this crew member's crosshair is on. */
    public void setPassengerAimPoint(Entity passenger, Vec3 point) {
        if (this.isA10Vehicle() && point.equals(Vec3.ZERO)) {
            this.passengerAimPoints.remove(passenger.getUUID());
            return;
        }
        this.passengerAimPoints.put(passenger.getUUID(), new AimPoint(point, this.tickCount));
    }

    @Nullable
    public Vec3 freshAimPoint(Entity passenger) {
        AimPoint aim = this.passengerAimPoints.get(passenger.getUUID());
        return aim != null && this.tickCount - aim.tick() <= AIM_POINT_MAX_AGE_TICKS ? aim.point() : null;
    }

    /**
     * Where a shot goes. The camera sits metres away from the guns (twelve back and six up in the chase view), so firing along
     * the view lands that far off the crosshair; rounds go from the muzzle to what the crosshair is on instead.
     */
    private Vec3 weaponAimDirection(LivingEntity shooter) {
        VehicleWeaponInfo weapon = this.selectedWeapon(shooter);
        Vec3 direction = this.unclampedWeaponAimDirection(shooter, weapon);
        return weapon == null ? direction : this.clampWeaponAim(shooter, weapon, direction);
    }

    private Vec3 unclampedWeaponAimDirection(LivingEntity shooter, @Nullable VehicleWeaponInfo weapon) {
        Vec3 nominal = this.nominalWeaponAimDirection(shooter);
        if (this.isJet() && !this.independentSeatTriggers()) {
            // A jet's gun and pylons are fixed: everything leaves along the nose (the gun a little below it, see
            // jetGunBore, where the HUD's gun marker sits).
            return nominal;
        }
        Vec3 aim = this.freshAimPoint(shooter);
        if (aim == null || weapon == null) {
            return nominal;
        }
        Vec3 toAim = aim.subtract(this.weaponMuzzlePosition(weapon, nominal, 1.15D, 0.9D));
        if (toAim.lengthSqr() < AIM_POINT_MIN_DISTANCE_SQR) {
            return nominal;
        }
        Vec3 direction = toAim.normalize();
        return direction.dot(nominal) < AIM_POINT_MAX_OFF_VIEW_COS ? nominal : direction;
    }

    private Vec3 nominalWeaponAimDirection(LivingEntity shooter) {
        if (this.isJet() && !this.independentSeatTriggers()) {
            // A jet's gun and pylons point where the nose does.
            org.joml.Vector3d nose = this.poseRotation(1.0F).transform(new org.joml.Vector3d(0.0D, 0.0D, 1.0D));
            return new Vec3(nose.x, nose.y, nose.z);
        }
        Vec3 articulatedAim = this.articulatedWeaponAimDirection(shooter);
        if (articulatedAim != null) {
            return articulatedAim;
        }
        Vec3 zoomAim = this.weaponZoomAimDirection(shooter);
        if (zoomAim != null) {
            return zoomAim;
        }
        return Vec3.directionFromRotation(this.weaponPitch(shooter), shooter.getYRot()).normalize();
    }

    @Nullable
    private Vec3 articulatedWeaponAimDirection(LivingEntity shooter) {
        if (!this.usesArticulatedTurretAim(shooter)) {
            return null;
        }
        return this.articulatedBarrelDirection(1.0F).normalize();
    }

    @Nullable
    private Vec3 weaponZoomAimDirection(LivingEntity shooter) {
        if (!this.level().isClientSide()
                || !clientVehicleStateMatches(this.getId())
                || !clientZoomDown()) {
            return null;
        }
        VehicleWeaponInfo weapon = this.selectedWeapon(shooter);
        if (weapon == null || !this.canUseSelectedWeapon(shooter, weapon)) {
            return null;
        }
        Vec3 muzzle = this.weaponMuzzlePosition(weapon, Vec3.directionFromRotation(this.weaponPitch(shooter), shooter.getYRot()), 1.25D, 0.95D);
        Vec3 camera = this.cameraPositionFor(shooter, 1.0F);
        Vec3 direction = muzzle.subtract(camera);
        return direction.lengthSqr() < 1.0E-4D ? null : direction.normalize();
    }

    private float weaponPitch(LivingEntity shooter) {
        SeatInfo seat = this.seatForPassenger(shooter, this.getPassengers().indexOf(shooter));
        return Mth.clamp(shooter.getXRot(), seat.minPitch(), seat.maxPitch());
    }

    @Nullable
    private LivingEntity weaponController() {
        Entity controller = this.weaponControllerId < 0 ? this.getControllingPassenger() : this.level().getEntity(this.weaponControllerId);
        if (controller instanceof LivingEntity living && living.getVehicle() == this) {
            return living;
        }
        this.weaponControllerId = -1;
        this.weaponFireInput = false;
        this.entityData.set(DATA_WEAPON_FIRING, false);
        this.entityData.set(DATA_ACTIVE_FIRE_WEAPON, -1);
        return null;
    }

    @Nullable
    private LivingEntity aiWeaponController(AiWeaponControl control, int seatIndex) {
        Entity controller = this.level().getEntity(control.entityId());
        if (controller instanceof LivingEntity living && living.getVehicle() == this && this.getSeatIndex(living) == seatIndex) {
            return living;
        }
        return null;
    }

    @Nullable
    private LivingEntity seekController() {
        Entity controller = this.seekControllerId < 0 ? null : this.level().getEntity(this.seekControllerId);
        VehicleWeaponInfo weapon = controller instanceof LivingEntity living ? this.selectedWeapon(living) : null;
        if (weapon != null && controller instanceof LivingEntity living && living.getVehicle() == this && this.canUseSelectedWeapon(living, weapon)) {
            return living;
        }
        this.seekControllerId = -1;
        this.seekInput = false;
        return null;
    }

    /** What the targeting pod has on its crosshair: the nearest thing the missile can lock within a few blocks of the spot. */
    @Nullable
    private Entity findDesignatedTarget(LivingEntity shooter, Vec3 point, VehicleMissileProfile profile) {
        Entity best = null;
        double bestDistance = DESIGNATION_RADIUS * DESIGNATION_RADIUS;
        for (Entity candidate : this.level().getEntities(this, new AABB(point, point).inflate(DESIGNATION_RADIUS),
                candidate -> candidate.isAlive() && profile.canLock(candidate, shooter, this))) {
            double distance = candidate.position().add(0.0D, candidate.getBbHeight() * 0.5D, 0.0D).distanceToSqr(point);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }

    @Nullable
    private Entity findLookTarget(LivingEntity shooter, Vec3 direction, double range, double minDot, VehicleMissileProfile profile) {
        Vec3 eye = shooter.getEyePosition();
        Entity bestTarget = null;
        double bestScore = minDot;
        for (Entity candidate : this.level().getEntities(this, this.getBoundingBox().inflate(range), candidate -> candidate instanceof VehicleDecoyEntity || profile.canLock(candidate, shooter, this))) {
            if (!candidate.isAlive()) {
                continue;
            }
            Vec3 targetCenter = candidate instanceof LivingEntity living
                    ? living.getEyePosition()
                    : candidate.position().add(0.0D, candidate.getBbHeight() * 0.5D, 0.0D);
            Vec3 toTarget = targetCenter.subtract(eye);
            double distance = toTarget.length();
            if (distance <= 0.0D || distance > range) {
                continue;
            }
            double dot = toTarget.normalize().dot(direction);
            if (dot > bestScore && this.canSeeMissileTarget(eye, targetCenter, candidate)) {
                bestScore = dot;
                bestTarget = candidate;
            }
        }
        return bestTarget;
    }

    private boolean canSeeMissileTarget(Vec3 eye, Vec3 targetCenter, Entity candidate) {
        if (!(candidate instanceof VehicleDecoyEntity) && VehicleDecoyEntity.isSmokeBlockingTarget(candidate)) {
            return false;
        }
        HitResult hit = this.level().clip(new ClipContext(eye, targetCenter, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        return hit.getType() == HitResult.Type.MISS;
    }

    private double seekRange() {
        SeekInfo seek = this.vehicleData().defaults().seek();
        return seek.range() > 0.0D ? seek.range() : DEFAULT_SEEK_RANGE;
    }

    private double seekMinDot() {
        SeekInfo seek = this.vehicleData().defaults().seek();
        return seek.angle() > 0.0D ? Math.cos(Math.toRadians(seek.angle())) : DEFAULT_SEEK_MIN_DOT;
    }

    private boolean shouldWarnSeekTarget() {
        SeekInfo seek = this.vehicleData().defaults().seek();
        return seek.warnsTarget() || seek == SeekInfo.NONE;
    }

    private void tickDecoyCooldown() {
        if (this.decoyCooldown > 0) {
            this.decoyCooldown--;
        }
    }

    private void tickPendingFlareDecoys() {
        if (this.pendingFlareBurstTicks < 0) {
            return;
        }
        this.pendingFlareBurstTicks--;
        if (this.pendingFlareBurstTicks >= 0 && this.pendingFlareBurstTicks % FLARE_BURST_INTERVAL_TICKS == 0) {
            this.shootFlareDecoyPair(false);
        }
        if (this.pendingFlareBurstTicks <= 0) {
            this.pendingFlareBurstTicks = -1;
        }
    }

    private void tickRammingDamage() {
        if (!this.aircraftDismountRamGrace.isEmpty()) {
            this.aircraftDismountRamGrace.values().removeIf(expiry -> this.tickCount >= expiry);
        }
        if (this.ramDamageCooldown > 0) {
            this.ramDamageCooldown--;
            return;
        }
        CollisionLevel collisionLevel = this.vehicleData().defaults().collisionLevel();
        if (collisionLevel == CollisionLevel.NONE) {
            return;
        }
        VehicleType type = this.vehicleData().defaults().vehicleType();
        Vec3 movement = this.getDeltaMovement();
        double speed = type == VehicleType.HELICOPTER
                ? Math.max(movement.length(), Math.sqrt((this.getX() - this.xo) * (this.getX() - this.xo) + (this.getY() - this.yo) * (this.getY() - this.yo) + (this.getZ() - this.zo) * (this.getZ() - this.zo)))
                : movement.horizontalDistance();
        if (speed < RAM_DAMAGE_MIN_SPEED) {
            return;
        }
        float damage = this.ramDamageAmount(collisionLevel, speed);
        if (damage <= 0.0F) {
            return;
        }
        boolean damaged = false;
        for (LivingEntity target : this.level().getEntitiesOfClass(LivingEntity.class, this.partBounds().inflate(0.25D, 0.15D, 0.25D))) {
            // People standing in a walk-in cabin are inside the hull's boxes: a Chinook taking off killed one
            // ("crushed by a vehicle", the two-player play-test 2026-11-25; the trials' creative players were immune).
            if (!target.isAlive() || target.getVehicle() == this || this.carriesAboard(target)
                    || this.aircraftDismountRamGrace.containsKey(target.getUUID())) {
                continue;
            }
            if (this.usesCustomObbEntityCollision() && this.obbCollisionCorrection(target.getBoundingBox()) == null) {
                continue;
            }
            DamageSource source = this.vehicleStrikeDamageSource();
            target.hurt(source, damage);
            GunnerFriendlyFireEvents.clearFriendlyVehicleStrikeTargetAfterDamage(target, source);
            damaged = true;
        }
        for (VehicleEntity target : this.level().getEntitiesOfClass(VehicleEntity.class, this.partBounds().inflate(0.35D, 0.2D, 0.35D))) {
            if (target == this || target.isRemoved()
                    || target.vehicleData().defaults().collisionLevel() == CollisionLevel.NONE || this.keepsClear(target)) {
                continue;
            }
            if ((this.usesCustomObbEntityCollision() && this.obbCollisionCorrection(target.getBoundingBox()) == null)
                    || (target.usesCustomObbEntityCollision() && target.obbCollisionCorrection(this.getBoundingBox()) == null)) {
                continue;
            }
            double relativeSpeed = this.vehicleRelativeCollisionSpeed(target);
            if (relativeSpeed < VEHICLE_COLLISION_MIN_RELATIVE_SPEED) {
                continue;
            }
            if (this.damageVehicleEntityCollision(target, relativeSpeed)) {
                damaged = true;
            }
        }
        if (damaged) {
            this.ramDamageCooldown = RAM_DAMAGE_COOLDOWN_TICKS;
        }
    }

    private double vehicleRelativeCollisionSpeed(VehicleEntity other) {
        return this.vehicleRelativeCollisionSpeed(other, this.getDeltaMovement(), other.getDeltaMovement());
    }

    private double vehicleRelativeCollisionSpeed(VehicleEntity other, Vec3 selfMovement, Vec3 otherMovement) {
        Vec3 relative = selfMovement.subtract(otherMovement);
        VehicleType type = this.vehicleData().defaults().vehicleType();
        VehicleType otherType = other.vehicleData().defaults().vehicleType();
        if (type == VehicleType.HELICOPTER || type == VehicleType.AIRCRAFT || otherType == VehicleType.HELICOPTER || otherType == VehicleType.AIRCRAFT) {
            return relative.length();
        }
        return relative.horizontalDistance();
    }

    private boolean damageVehicleEntityCollision(VehicleEntity target, double relativeSpeed) {
        if (relativeSpeed < VEHICLE_COLLISION_MIN_RELATIVE_SPEED) {
            return false;
        }
        if (this.applyFatalHelicopterVehicleEntityImpact(target)) {
            return true;
        }
        float targetDamage = this.vehicleImpactDamage(relativeSpeed, 0.0D);
        float selfDamage = this.vehicleImpactDamage(relativeSpeed, 0.0D) * VEHICLE_COLLISION_SELF_DAMAGE_MULTIPLIER;
        boolean targetDamaged = targetDamage > 0.0F && target.hurtVehicleStrikeWithArmor(this.vehicleStrikeDamageSource(), targetDamage);
        boolean selfDamaged = selfDamage > 0.0F && this.hurtVehicleStrikeWithArmor(target.vehicleStrikeDamageSource(), selfDamage);
        if (targetDamaged || selfDamaged) {
            target.ramDamageCooldown = RAM_DAMAGE_COOLDOWN_TICKS;
            this.ramDamageCooldown = RAM_DAMAGE_COOLDOWN_TICKS;
            return true;
        }
        return targetDamage > 0.0F || selfDamage > 0.0F;
    }

    private boolean applyFatalHelicopterVehicleEntityImpact(VehicleEntity target) {
        boolean damaged = false;
        if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER
                && this.lastTickSpeed >= HELICOPTER_FATAL_IMPACT_SPEED) {
            damaged |= this.hurtVehicleIgnoringArmor(target.vehicleStrikeDamageSource(), this.maxVehicleHealth() + 1.0F);
        }
        if (target.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER
                && target.lastTickSpeed >= HELICOPTER_FATAL_IMPACT_SPEED) {
            damaged |= target.hurtVehicleIgnoringArmor(this.vehicleStrikeDamageSource(), target.maxVehicleHealth() + 1.0F);
        }
        if (damaged) {
            target.ramDamageCooldown = RAM_DAMAGE_COOLDOWN_TICKS;
            this.ramDamageCooldown = RAM_DAMAGE_COOLDOWN_TICKS;
        }
        return damaged;
    }

    private void tickVehicleEntityCollisionResolution() {
        if (this.noPhysics
                || this.isRemoved()
                || this.vehicleData().defaults().collisionLevel() == CollisionLevel.NONE) {
            return;
        }
        for (VehicleEntity target : this.level().getEntitiesOfClass(VehicleEntity.class, this.partBounds().inflate(VEHICLE_ENTITY_COLLISION_SEARCH_EXPANSION))) {
            if (target == this || target.isRemoved() || target.noPhysics || this.getId() >= target.getId()
                    || target.vehicleData().defaults().collisionLevel() == CollisionLevel.NONE || this.keepsClear(target)) {
                continue;
            }
            Vec3 correction = this.vehicleEntityCollisionCorrection(target);
            if (correction == null || correction.lengthSqr() <= 1.0E-8D) {
                continue;
            }
            this.applyVehicleEntityCollisionCorrection(target, correction);
        }
    }

    @Nullable
    private Vec3 vehicleEntityCollisionCorrection(VehicleEntity target) {
        Vec3 best = null;
        double bestLength = Double.POSITIVE_INFINITY;
        if (this.usesCustomObbEntityCollision()) {
            ObbCollisionCorrection correction = this.obbCollisionCorrection(target.getBoundingBox());
            if (correction != null) {
                best = correction.movement();
                bestLength = correction.depth();
            }
        }
        if (target.usesCustomObbEntityCollision()) {
            ObbCollisionCorrection correction = target.obbCollisionCorrection(this.getBoundingBox());
            if (correction != null && correction.depth() < bestLength) {
                best = correction.movement().scale(-1.0D);
                bestLength = correction.depth();
            }
        }
        if (best != null) {
            return best;
        }
        return this.aabbVehicleCollisionCorrection(target);
    }

    private boolean vehicleEntityCollisionIntersects(VehicleEntity target) {
        if (this.usesCustomObbEntityCollision() && this.obbCollisionCorrection(target.getBoundingBox()) != null) {
            return true;
        }
        if (target.usesCustomObbEntityCollision() && target.obbCollisionCorrection(this.getBoundingBox()) != null) {
            return true;
        }
        return this.getBoundingBox().intersects(target.getBoundingBox());
    }

    @Nullable
    private Vec3 aabbVehicleCollisionCorrection(VehicleEntity target) {
        AABB self = this.getBoundingBox();
        AABB other = target.getBoundingBox();
        double overlapX = Math.min(self.maxX, other.maxX) - Math.max(self.minX, other.minX);
        double overlapY = Math.min(self.maxY, other.maxY) - Math.max(self.minY, other.minY);
        double overlapZ = Math.min(self.maxZ, other.maxZ) - Math.max(self.minZ, other.minZ);
        if (overlapX <= 0.0D || overlapY <= 0.0D || overlapZ <= 0.0D) {
            return null;
        }
        double centerX = (other.minX + other.maxX) * 0.5D - (self.minX + self.maxX) * 0.5D;
        double centerZ = (other.minZ + other.maxZ) * 0.5D - (self.minZ + self.maxZ) * 0.5D;
        if (overlapX < overlapZ) {
            return new Vec3((centerX >= 0.0D ? 1.0D : -1.0D) * (overlapX + OBB_ENTITY_COLLISION_EPSILON), 0.0D, 0.0D);
        }
        return new Vec3(0.0D, 0.0D, (centerZ >= 0.0D ? 1.0D : -1.0D) * (overlapZ + OBB_ENTITY_COLLISION_EPSILON));
    }

    private void applyVehicleEntityCollisionCorrection(VehicleEntity target, Vec3 correction) {
        this.stopVehicleEntitySqueezeVelocity(target, correction);
    }

    private void stopVehicleEntitySqueezeVelocity(VehicleEntity target, Vec3 correction) {
        Vec3 horizontal = new Vec3(correction.x(), 0.0D, correction.z());
        if (horizontal.lengthSqr() <= 1.0E-8D) {
            return;
        }
        Vec3 normal = horizontal.normalize();
        double selfAlong = this.getDeltaMovement().dot(normal);
        double targetAlong = target.getDeltaMovement().dot(normal);
        double closingSpeed = selfAlong - targetAlong;
        if (closingSpeed <= 0.0D) {
            return;
        }
        if (selfAlong > 0.0D) {
            this.setDeltaMovement(this.getDeltaMovement().subtract(normal.scale(selfAlong)));
            this.hurtMarked = true;
        }
        if (targetAlong < 0.0D) {
            target.setDeltaMovement(target.getDeltaMovement().subtract(normal.scale(targetAlong)));
            target.hurtMarked = true;
        }
    }

    private double vehicleCollisionMass() {
        double levelWeight = switch (this.vehicleData().defaults().collisionLevel()) {
            case LIGHT -> 0.8D;
            case MEDIUM -> 1.0D;
            case HEAVY -> 1.35D;
            case NONE -> 0.6D;
        };
        return Math.max(1.0D, this.vehicleData().defaults().maxHealth() * levelWeight);
    }

    @Override
    public boolean ignoreExplosion(Explosion explosion) {
        this.preExplosionKnockbackVelocity = this.getDeltaMovement();
        this.preExplosionKnockbackTick = this.tickCount;
        return false;
    }

    @Override
    public void onExplosionHit(Entity source) {
        Vec3 before = this.preExplosionKnockbackTick == this.tickCount ? this.preExplosionKnockbackVelocity : null;
        this.preExplosionKnockbackVelocity = null;
        this.preExplosionKnockbackTick = -1;
        if (before == null) {
            return;
        }
        Vec3 impulse = this.getDeltaMovement().subtract(before);
        double scale = Mth.clamp(VEHICLE_EXPLOSION_KNOCKBACK_REFERENCE_MASS / this.vehicleCollisionMass(),
                VEHICLE_EXPLOSION_KNOCKBACK_MIN_SCALE,
                VEHICLE_EXPLOSION_KNOCKBACK_MAX_SCALE);
        this.setDeltaMovement(before.add(impulse.scale(scale)));
        this.hurtMarked = true;
    }

    private void tickObbEntityCollisionSupport() {
        if (this.noPhysics || this.isRemoved()) {
            return;
        }
        this.tickOnFootPushOut();
        if (!this.usesCustomObbEntityCollision()) {
            return;
        }
        Entity localPlayer = this.level().isClientSide() ? localClientPlayer() : null;
        for (Entity entity : this.level().getEntities(this, this.partBounds().inflate(0.35D), this::canSupportWithObbCollision)) {
            if (this.level().isClientSide() && entity != localPlayer
                    || ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.handles(entity)) {
                continue;
            }
            ObbCollisionCorrection correction = this.obbCollisionCorrection(entity.getBoundingBox());
            if (correction == null) {
                continue;
            }
            entity.setPos(entity.position().add(correction.movement()));
            if (correction.movement().y > 0.0D) {
                entity.setDeltaMovement(entity.getDeltaMovement().x * 0.2D, Math.max(entity.getDeltaMovement().y, 0.0D), entity.getDeltaMovement().z * 0.2D);
                entity.setOnGround(true);
                entity.fallDistance = 0.0F;
            } else {
                entity.setDeltaMovement(entity.getDeltaMovement().multiply(0.2D, 0.2D, 0.2D));
            }
            entity.needsSync = true;
        }
    }

    /**
     * A part that has moved into someone on foot (the turret turning, the ramp closing, the hull settling or climbing)
     * pushes them out: up onto it when that is a step or less, else the shortest way clear.
     */
    private void tickOnFootPushOut() {
        if (!this.level().isClientSide() || !this.hasFittedBoxes() || this.vehicleData().defaults().collisionLevel() == CollisionLevel.NONE) {
            return;
        }
        Entity localPlayer = localClientPlayer();
        for (Entity entity : this.level().getEntities(this, this.partBounds().inflate(0.35D),
                candidate -> ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.handles(candidate) && this.collidesOnFoot(candidate))) {
            if (entity != localPlayer) {
                // Each player's own client moves them; the server would only fight it.
                continue;
            }
            Vec3 push = ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.pushOut(this, entity.getBoundingBox(), entity.maxUpStep());
            if (push == null) {
                continue;
            }
            entity.setPos(entity.position().add(push));
            if (push.y > 0.0D) {
                entity.setDeltaMovement(entity.getDeltaMovement().x, Math.max(entity.getDeltaMovement().y, 0.0D), entity.getDeltaMovement().z);
                entity.setOnGround(true);
                entity.fallDistance = 0.0F;
            } else {
                entity.setDeltaMovement(entity.getDeltaMovement().multiply(0.2D, 1.0D, 0.2D));
            }
            entity.needsSync = true;
        }
    }

    private static final int DOORS_NEVER = Integer.MIN_VALUE / 2;
    private static final int DOORS_OPEN = 10, DOORS_HOLD = 40, DOORS_CLOSE = 15;
    private final java.util.Map<java.util.UUID, Integer> doorRiderSides = new java.util.HashMap<>();
    private boolean doorRidersKnown;

    /**
     * Doors that open while someone boards or leaves (the pickup's cab doors, each for its own side's riders; the LAV and
     * BMP-2 rear doors for anyone): open over half a second, held two seconds, closed over three quarters of one. The
     * server starts each cycle and syncs when, so every client draws, and every side collides with, the same pose.
     */
    private void tickDoors() {
        if (this.level().isClientSide()) {
            return;
        }
        String kind = this.vehicleDataId().getPath();
        if (ttv.migami.jeg.vehicle.collision.VehicleDoorLeaves.leaves(kind).isEmpty()) {
            return;
        }
        boolean perSide = ttv.migami.jeg.vehicle.collision.VehicleDoorLeaves.perSide(kind);
        java.util.Map<java.util.UUID, Integer> current = new java.util.HashMap<>();
        for (int index = 0; index < this.getPassengers().size(); index++) {
            Entity passenger = this.getPassengers().get(index);
            int side = ttv.migami.jeg.vehicle.collision.VehicleDoorLeaves.BOTH;
            if (perSide) {
                SeatInfo seat = this.seatForPassenger(passenger, index);
                side = seat.enclosed() ? (seat.x() >= 0.0D ? 1 : -1) : 2;
            }
            current.put(passenger.getUUID(), side);
        }
        if (!this.doorRidersKnown) {
            // Riders already aboard when the vehicle loads came in before: no doors.
            this.doorRidersKnown = true;
            this.doorRiderSides.putAll(current);
            return;
        }
        boolean left = false, right = false;
        for (var entry : current.entrySet()) {
            if (!this.doorRiderSides.containsKey(entry.getKey())) {
                left |= entry.getValue() == 1 || entry.getValue() == 0;
                right |= entry.getValue() == -1;
            }
        }
        for (var entry : this.doorRiderSides.entrySet()) {
            if (!current.containsKey(entry.getKey())) {
                left |= entry.getValue() == 1 || entry.getValue() == 0;
                right |= entry.getValue() == -1;
            }
        }
        this.doorRiderSides.clear();
        this.doorRiderSides.putAll(current);
        if (left) {
            this.startDoors(DATA_DOORS_LEFT_AT);
        }
        if (right) {
            this.startDoors(DATA_DOORS_RIGHT_AT);
        }
    }

    private void startDoors(EntityDataAccessor<Integer> at) {
        int now = (int) this.level().getGameTime();
        // Already open: keep them open rather than swinging them shut and open again.
        float open = doorShape(now - this.entityData.get(at));
        this.entityData.set(at, now - (open > 0.0F ? Math.round(open * DOORS_OPEN) : 0));
    }

    private static float doorShape(float t) {
        if (t < 0.0F || t > DOORS_OPEN + DOORS_HOLD + DOORS_CLOSE) {
            return 0.0F;
        }
        float x = t < DOORS_OPEN ? t / DOORS_OPEN : t < DOORS_OPEN + DOORS_HOLD ? 1.0F : 1.0F - (t - DOORS_OPEN - DOORS_HOLD) / DOORS_CLOSE;
        return x * x * (3.0F - 2.0F * x);
    }

    /**
     * How far a door set stands open, 0 shut .. 1 open, at {@code partialTick} after this tick: {@code set} 1 the pickup's
     * left (driver's) cab door or a hull's only set, -1 the pickup's right door. The renderer swings the doors by it and
     * on-foot collision places their leaves by it ({@link ttv.migami.jeg.vehicle.collision.VehicleDoorLeaves}).
     */
    public float doorOpen(int set, float partialTick) {
        int at = this.entityData.get(set < 0 ? DATA_DOORS_RIGHT_AT : DATA_DOORS_LEFT_AT);
        if (at == DOORS_NEVER) {
            return 0.0F;
        }
        return doorShape((int) this.level().getGameTime() - at + Math.min(partialTick, 1.0F) - 1.0F);
    }

    /** Whether this vehicle's parts are fitted boxes (not the placeholder), so people collide with them on foot. */
    public boolean hasFittedBoxes() {
        var boxes = this.vehicleData().defaults().obb().boxes();
        return !boxes.isEmpty() && !boxes.equals(OBBInfo.DEFAULT.boxes());
    }

    /**
     * Whether {@code mover} collides with this vehicle's fitted parts on foot: not its riders, nor people standing in
     * its walk-in cabin (the cabin's own collision walks them), nor anything it keeps clear of (a slung load).
     */
    public boolean collidesOnFoot(Entity mover) {
        return this.hasFittedBoxes()
                && !this.isRemoved()
                && this.vehicleData().defaults().collisionLevel() != CollisionLevel.NONE
                && mover.getVehicle() == null
                && !this.hasPassenger(mover)
                && !this.carriesAboard(mover)
                && !this.keepsClear(mover);
    }

    /**
     * The boxes people on foot collide with, in hull coordinates at rest (turret and barrel boxes are written at rest
     * and posed by {@link #onFootCollisionBoxes}). By default what pushes entities; a vehicle with a moving part it
     * models itself (the CH-47's ramp) gives it here at its present pose.
     */
    protected java.util.List<OBBInfo.Box> onFootHullBoxes() {
        java.util.List<OBBInfo.Box> boxes = this.entityPushBoxes();
        double roof = onFootTurretRoof(this.vehicleDataId().getPath());
        if (Double.isNaN(roof)) {
            return boxes;
        }
        // The shot box reaches the antenna tips; people stand on the turret roof, and walk through the whips.
        java.util.List<OBBInfo.Box> out = new java.util.ArrayList<>(boxes.size());
        for (OBBInfo.Box box : boxes) {
            double bottom = box.y() - box.halfHeight();
            if (box.follows() == OBBInfo.Follows.TURRET && box.y() + box.halfHeight() > roof && bottom < roof) {
                box = new OBBInfo.Box(box.part(), box.x(), (bottom + roof) / 2.0D, box.z(), box.halfWidth(),
                        (roof - bottom) / 2.0D, box.halfDepth(), box.follows());
            }
            out.add(box);
        }
        return out;
    }

    /** The top of the turret's roof (hull frame, blocks) for kinds whose fitted turret box also wraps thin antennas. */
    private static double onFootTurretRoof(String kind) {
        return switch (kind) {
            // lav25.geo.json turret_upper: roof plates and periscopes to 2.69; the two antennas 2.77..3.79.
            case "lav25" -> 2.69D;
            default -> Double.NaN;
        };
    }

    private java.util.List<ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.Obb> cachedOnFootBoxes;
    private long cachedOnFootTime = Long.MIN_VALUE;
    private double cachedOnFootX = Double.NaN;
    private double cachedOnFootY = Double.NaN;
    private double cachedOnFootZ = Double.NaN;
    private float cachedOnFootYaw = Float.NaN;
    private float cachedOnFootPitch = Float.NaN;
    private float cachedOnFootTurretYaw = Float.NaN;
    private float cachedOnFootTurretPitch = Float.NaN;
    private float cachedOnFootDoors = Float.NaN;

    /**
     * The authoritative on-foot collision shape: the vehicle's solid parts as oriented boxes in the world, in its pose at
     * {@code partialTick} (1 = now, what movement collides with; the debug overlay should draw the same boxes). Turret and
     * barrel boxes follow the aim; moving parts follow their pose ({@link #onFootHullBoxes}).
     */
    public java.util.List<ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.Obb> onFootCollisionBoxes(float partialTick) {
        boolean now = partialTick >= 1.0F;
        long time = this.level().getGameTime();
        if (now && this.cachedOnFootBoxes != null && this.cachedOnFootTime == time && this.cachedOnFootX == this.getX()
                && this.cachedOnFootY == this.getY() && this.cachedOnFootZ == this.getZ()
                && this.cachedOnFootYaw == this.getYRot() && this.cachedOnFootPitch == this.getXRot()
                && this.cachedOnFootTurretYaw == this.turretYaw() && this.cachedOnFootTurretPitch == this.turretPitch()
                && this.cachedOnFootDoors == this.doorPoseKey()) {
            return this.cachedOnFootBoxes;
        }
        java.util.List<ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.Obb> out = new java.util.ArrayList<>();
        if (this.hasFittedBoxes()) {
            Matrix4d pose = this.localToWorld(partialTick);
            float yaw = this.turretYaw(partialTick);
            float pitch = this.turretPitch(partialTick);
            for (OBBInfo.Box box : this.onFootHullBoxes()) {
                Vec3[] corners = new Vec3[8];
                for (int corner = 0; corner < 8; corner++) {
                    Vec3 local = this.fromBoxRestFrame(box, new Vec3(
                            box.x() + ((corner & 1) == 0 ? -box.halfWidth() : box.halfWidth()),
                            box.y() + ((corner & 2) == 0 ? -box.halfHeight() : box.halfHeight()),
                            box.z() + ((corner & 4) == 0 ? -box.halfDepth() : box.halfDepth())), yaw, pitch);
                    Vector4d world = pose.transform(new Vector4d(local.x, local.y, local.z, 1.0D));
                    corners[corner] = new Vec3(world.x, world.y, world.z);
                }
                out.add(ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.Obb.fromCorners(corners));
            }
            // Door leaves standing open (shut, they lie within the hull's boxes).
            for (var leaf : ttv.migami.jeg.vehicle.collision.VehicleDoorLeaves.leaves(this.vehicleDataId().getPath())) {
                float open = this.doorOpen(leaf.set() < 0 ? -1 : 1, partialTick);
                if (open < 0.02F) {
                    continue;
                }
                Vec3[] corners = leaf.corners(open);
                for (int corner = 0; corner < 8; corner++) {
                    Vector4d world = pose.transform(new Vector4d(corners[corner].x, corners[corner].y, corners[corner].z, 1.0D));
                    corners[corner] = new Vec3(world.x, world.y, world.z);
                }
                out.add(ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.Obb.fromCorners(corners));
            }
        }
        out = java.util.List.copyOf(out);
        if (now) {
            this.cachedOnFootBoxes = out;
            this.cachedOnFootTime = time;
            this.cachedOnFootX = this.getX();
            this.cachedOnFootY = this.getY();
            this.cachedOnFootZ = this.getZ();
            this.cachedOnFootYaw = this.getYRot();
            this.cachedOnFootPitch = this.getXRot();
            this.cachedOnFootTurretYaw = this.turretYaw();
            this.cachedOnFootTurretPitch = this.turretPitch();
            this.cachedOnFootDoors = this.doorPoseKey();
        }
        return out;
    }

    private float doorPoseKey() {
        return ttv.migami.jeg.vehicle.collision.VehicleDoorLeaves.leaves(this.vehicleDataId().getPath()).isEmpty() ? 0.0F
                : this.doorOpen(1, 1.0F) + 2.0F * this.doorOpen(-1, 1.0F);
    }

    /** {@link #onFootCollisionBoxes} as corner arrays ordered by X, Y and Z bits, for drawing. */
    public void forEachOnFootCollisionBox(float partialTick, java.util.function.Consumer<Vec3[]> drawBox) {
        for (var box : this.onFootCollisionBoxes(partialTick)) {
            drawBox.accept(box.corners());
        }
    }

    private boolean canSupportWithObbCollision(Entity entity) {
        return entity.isAlive()
                && entity.isPushable()
                && !entity.noPhysics
                && entity.getVehicle() == null
                && !this.hasPassenger(entity)
                && !this.carriesAboard(entity)
                && !(entity instanceof Player player && player.isSpectator());
    }

    @Nullable
    private ObbCollisionCorrection obbCollisionCorrection(AABB entityBox) {
        LocalBounds entityBounds = this.toLocalBounds(entityBox);
        ObbCollisionCorrection best = null;
        for (OBBInfo.Box box : this.posedHullBoxes(this.entityPushBoxes(), false)) {
            double boxMinX = box.x() - box.halfWidth();
            double boxMaxX = box.x() + box.halfWidth();
            double boxMinY = box.y() - box.halfHeight();
            double boxMaxY = box.y() + box.halfHeight();
            double boxMinZ = box.z() - box.halfDepth();
            double boxMaxZ = box.z() + box.halfDepth();
            double overlapX = Math.min(entityBounds.maxX(), boxMaxX) - Math.max(entityBounds.minX(), boxMinX);
            double overlapY = Math.min(entityBounds.maxY(), boxMaxY) - Math.max(entityBounds.minY(), boxMinY);
            double overlapZ = Math.min(entityBounds.maxZ(), boxMaxZ) - Math.max(entityBounds.minZ(), boxMinZ);
            if (overlapX <= 0.0D || overlapY <= 0.0D || overlapZ <= 0.0D) {
                continue;
            }
            double entityCenterX = (entityBounds.minX() + entityBounds.maxX()) * 0.5D;
            double entityCenterZ = (entityBounds.minZ() + entityBounds.maxZ()) * 0.5D;
            Vec3 localCorrection;
            double depth;
            if (entityBounds.minY() >= boxMaxY - 0.35D && overlapY <= Math.min(overlapX, overlapZ) + 0.2D) {
                depth = overlapY + OBB_ENTITY_COLLISION_EPSILON;
                localCorrection = new Vec3(0.0D, depth, 0.0D);
            } else if (overlapX < overlapZ) {
                double direction = entityCenterX >= box.x() ? 1.0D : -1.0D;
                depth = overlapX + OBB_ENTITY_COLLISION_EPSILON;
                localCorrection = new Vec3(direction * depth, 0.0D, 0.0D);
            } else {
                double direction = entityCenterZ >= box.z() ? 1.0D : -1.0D;
                depth = overlapZ + OBB_ENTITY_COLLISION_EPSILON;
                localCorrection = new Vec3(0.0D, 0.0D, direction * depth);
            }
            Vec3 worldCorrection = this.rotateLocalOffset(localCorrection.x, localCorrection.y, localCorrection.z);
            if (best == null || depth < best.depth()) {
                best = new ObbCollisionCorrection(worldCorrection, depth);
            }
        }
        return best;
    }

    private LocalBounds toLocalBounds(AABB box) {
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        double[] xs = {box.minX, box.maxX};
        double[] ys = {box.minY, box.maxY};
        double[] zs = {box.minZ, box.maxZ};
        for (double x : xs) {
            for (double y : ys) {
                for (double z : zs) {
                    Vec3 local = this.toLocalVehicleSpace(new Vec3(x, y, z));
                    minX = Math.min(minX, local.x);
                    maxX = Math.max(maxX, local.x);
                    minY = Math.min(minY, local.y);
                    maxY = Math.max(maxY, local.y);
                    minZ = Math.min(minZ, local.z);
                    maxZ = Math.max(maxZ, local.z);
                }
            }
        }
        return new LocalBounds(minX, maxX, minY, maxY, minZ, maxZ);
    }

    private void tickHelicopterRotorGroundDamage() {
        if (this.vehicleData().defaults().vehicleType() != VehicleType.HELICOPTER
                || this.onGround()
                || this.propellerSpeed() < HELICOPTER_ROTOR_DAMAGE_MIN_SPEED) {
            return;
        }
        if (this.isUpperMainRotorTouchingGround()) {
            this.hurtVehicleIgnoringArmor(this.vehicleStrikeDamageSource(), HELICOPTER_ROTOR_GROUND_DAMAGE);
        }
    }

    /** The rotor discs checked against the ground; a tandem helicopter (the Chinook) returns both. */
    protected java.util.List<RotorContactInfo> rotorContacts() {
        return java.util.List.of(this.upperMainRotorContactInfo());
    }

    private boolean isUpperMainRotorTouchingGround() {
        for (RotorContactInfo rotor : this.rotorContacts()) {
            if (this.rotorDiscTouchesGround(rotor)) {
                return true;
            }
        }
        return false;
    }

    private boolean rotorDiscTouchesGround(RotorContactInfo rotor) {
        if (rotor.radius() <= 0.0D) {
            return false;
        }
        if (this.rotorSampleIntersectsBlock(rotor.centerX(), rotor.centerY(), rotor.centerZ())) {
            return true;
        }
        for (int ring = 1; ring <= 4; ring++) {
            double radius = rotor.radius() * ring / 4.0D;
            int samples = ring * 12;
            for (int sample = 0; sample < samples; sample++) {
                double angle = Math.PI * 2.0D * sample / samples;
                double localX = rotor.centerX() + Math.cos(angle) * radius;
                double localZ = rotor.centerZ() + Math.sin(angle) * radius;
                if (this.rotorSampleIntersectsBlock(localX, rotor.centerY(), localZ)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean rotorSampleIntersectsBlock(double localX, double localY, double localZ) {
        Vec3 world = this.position().add(this.rotateLocalOffsetWithPose(localX, localY, localZ, 1.0F));
        AABB sampleBox = new AABB(
                world.x - HELICOPTER_ROTOR_CONTACT_SAMPLE_RADIUS,
                world.y - HELICOPTER_ROTOR_CONTACT_SAMPLE_HALF_HEIGHT,
                world.z - HELICOPTER_ROTOR_CONTACT_SAMPLE_RADIUS,
                world.x + HELICOPTER_ROTOR_CONTACT_SAMPLE_RADIUS,
                world.y + HELICOPTER_ROTOR_CONTACT_SAMPLE_HALF_HEIGHT,
                world.z + HELICOPTER_ROTOR_CONTACT_SAMPLE_RADIUS
        );
        return this.intersectsBlockCollision(sampleBox);
    }

    boolean intersectsBlockCollision(AABB box) {
        VoxelShape boxShape = this instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity ? null : Shapes.create(box);
        int minX = Mth.floor(box.minX);
        int minY = Mth.floor(box.minY);
        int minZ = Mth.floor(box.minZ);
        int maxX = Mth.floor(box.maxX - 1.0E-7D);
        int maxY = Mth.floor(box.maxY - 1.0E-7D);
        int maxZ = Mth.floor(box.maxZ - 1.0E-7D);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    pos.set(x, y, z);
                    BlockState state = this.level().getBlockState(pos);
                    if (state.isAir()) {
                        continue;
                    }
                    if (boxShape == null) boxShape = Shapes.create(box);
                    VoxelShape collision = state.getCollisionShape(this.level(), pos);
                    if (collision.isEmpty()
                            || !collision.bounds().move(pos.getX(), pos.getY(), pos.getZ()).intersects(box)
                            || !Shapes.joinIsNotEmpty(collision.move(pos.getX(), pos.getY(), pos.getZ()), boxShape, BooleanOp.AND)) {
                        continue;
                    }
                    return true;
                }
            }
        }
        return false;
    }

    private RotorContactInfo upperMainRotorContactInfo() {
        return switch (this.vehicleDataId().getPath()) {
            case "ah6" -> new RotorContactInfo(0.0D, 56.64911D / 16.0D, 0.0D, 5.5D);
            case "mi28" -> new RotorContactInfo(0.0D, 61.215D / 16.0D, -3.8046D / 16.0D, 8.85D);
            default -> new RotorContactInfo(0.0D, 18.0D / 16.0D, -2.0D / 16.0D, 2.0D);
        };
    }

    private float ramDamageAmount(CollisionLevel collisionLevel, double speed) {
        float baseDamage = switch (collisionLevel) {
            case LIGHT -> 3.0F;
            case MEDIUM -> 5.0F;
            case HEAVY -> 8.0F;
            case NONE -> 0.0F;
        };
        if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER) {
            return baseDamage * (float) Mth.clamp((speed - 0.12D) / 0.18D, 0.6D, 3.0D);
        }
        return baseDamage * (float) Mth.clamp(speed / 0.35D, 0.35D, 1.5D);
    }

    private void tryDeployDecoy(ServerPlayer player) {
        if (this.decoyCooldown > 0) {
            return;
        }
        if (!this.hasBuiltInDecoy() && !this.consumeAmmo(FLARE_AMMO)) {
            return;
        }
        if (this.shouldDeploySmokeDecoy()) {
            this.deploySmokeDecoys(player);
            this.decoyCooldown = LAND_DECOY_COOLDOWN_TICKS;
            return;
        }
        this.shootFlareDecoyPair(true);
        this.pendingFlareBurstTicks = FLARE_BURST_LAST_DELAY_TICKS;
        this.decoyCooldown = FLARE_DECOY_COOLDOWN_TICKS;
    }

    private boolean shouldDeploySmokeDecoy() {
        VehicleType type = this.vehicleData().defaults().vehicleType();
        return this.hasBuiltInDecoy() && type != VehicleType.HELICOPTER && type != VehicleType.AIRCRAFT;
    }

    private void deploySmokeDecoys(ServerPlayer player) {
        Vec3 look = player.getViewVector(1.0F).normalize();
        Vec3 position = this.position().add(0.0D, this.getBbHeight(), 0.0D);
        for (int index = 0; index < 8; index++) {
            double yaw = Math.toRadians(-78.75D + 22.5D * index);
            Vec3 direction = look.yRot((float) yaw).normalize();
            this.level().addFreshEntity(VehicleDecoyEntity.smoke(this.level(), this, position, direction, 4.0F, 8.0F));
        }
        this.level().playSound(null, this, SoundEvents.FIRE_EXTINGUISH, this.getSoundSource(), 1.0F, 1.0F);
    }

    private void shootFlareDecoyPair(boolean first) {
        Vec3 position = this.position().add(this.getDeltaMovement()).add(0.0D, 0.5D, 0.0D);
        this.shootFlareDecoy(position, this.rotateLocalOffsetWithPose(1.0D, -0.2D, 0.6D, 1.0F), first);
        this.shootFlareDecoy(position, this.rotateLocalOffsetWithPose(-1.0D, -0.2D, 0.6D, 1.0F), first);
        if (this instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity aircraft) aircraft.broadcastFlareSound(first);
    }

    private void shootFlareDecoy(Vec3 position, Vec3 direction, boolean first) {
        if (direction.lengthSqr() < 1.0E-4D) {
            return;
        }
        float velocity = (float) (this.getDeltaMovement().length() * 0.3D + 0.7D);
        this.level().addFreshEntity(VehicleDecoyEntity.flare(this.level(), this, position, direction.normalize(), velocity, 8.0F));
        if (this instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity) return;
        this.level().playSound(null, this, first ? SoundEvents.FIREWORK_ROCKET_LAUNCH : SoundEvents.FIRECHARGE_USE, this.getSoundSource(), 2.0F, 1.0F);
    }

    private void tickInventoryEnergyRecharge() {
        if (this.maxVehicleEnergy() <= 0 || this.vehicleEnergy() >= this.maxVehicleEnergy()) {
            return;
        }
        this.energyRechargeTick++;
        if (this.energyRechargeTick < ENERGY_RECHARGE_INTERVAL) {
            return;
        }
        this.energyRechargeTick = 0;
        if (this.consumeInventoryItem(net.minecraft.world.item.Items.REDSTONE, 1)) {
            this.entityData.set(DATA_ENERGY, Math.min(this.maxVehicleEnergy(), this.vehicleEnergy() + REDSTONE_ENERGY_VALUE));
        }
    }

    private boolean consumeInventoryItem(Item item, int count) {
        int remaining = count;
        for (int slot = 0; slot < this.inventory.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = this.inventory.getItem(slot);
            if (!stack.is(item)) {
                continue;
            }
            int removed = Math.min(remaining, stack.getCount());
            stack.shrink(removed);
            if (stack.isEmpty()) {
                this.inventory.setItem(slot, ItemStack.EMPTY);
            }
            remaining -= removed;
        }
        if (remaining == 0) {
            this.inventory.setChanged();
            return true;
        }
        return false;
    }

    private boolean selectWeaponSlot(Player player, int slot) {
        var weapons = this.vehicleData().defaults().weapons();
        if (slot < 0 || slot >= weapons.size()) {
            return false;
        }
        int seatIndex = this.seatIndexForPassenger(player, this.getPassengers().indexOf(player));
        if (!this.weaponUsableBySeat(weapons.get(slot), seatIndex)) {
            return false;
        }
        if (slot == this.selectedVehicleWeaponIndexForSeat(seatIndex)) {
            this.setSelectedWeaponSlotForSeat(seatIndex, slot);
            if (slot != this.selectedVehicleWeaponIndex()) {
                this.entityData.set(DATA_SELECTED_WEAPON, slot);
                if (this.level().isClientSide()) {
                    this.syncPerSeatSelectedWeaponState();
                } else {
                    this.syncSelectedWeaponAmmoState();
                }
            }
            return false;
        }
        this.entityData.set(DATA_SELECTED_WEAPON, slot);
        this.setSelectedWeaponSlotForSeat(seatIndex, slot);
        if (this.level().isClientSide()) {
            this.syncPerSeatSelectedWeaponState();
        } else {
            this.syncSelectedWeaponAmmoState();
        }
        return true;
    }

    private void selectFallbackWeaponFor(Player player, VehicleInput input) {
        if (!this.hasVehicleWeapons() || !this.shouldFallbackSelectWeapon(player, input)) {
            return;
        }
        int fallbackIndex = this.getPassengers().indexOf(player);
        if (fallbackIndex < 0) {
            return;
        }
        int selectedWeapon = this.selectedVehicleWeaponIndexForSeat(this.seatIndexForPassenger(player, fallbackIndex));
        if (selectedWeapon >= 0 && selectedWeapon != this.selectedVehicleWeaponIndex()) {
            this.selectWeaponSlot(player, selectedWeapon);
        }
    }

    private boolean shouldFallbackSelectWeapon(Player player, VehicleInput input) {
        int fallbackIndex = this.getPassengers().indexOf(player);
        if (fallbackIndex < 0 || !this.hasWeaponUsableBySeat(this.seatIndexForPassenger(player, fallbackIndex))) {
            return false;
        }
        return input.fire()
                || input.reload()
                || input.seekTarget();
    }

    /**
     * Whether this tick's ammo counts need recomputing: always with a passenger aboard (a HUD reads them) or a reload
     * running, and when the vehicle's hold changed; a parked, crewless vehicle otherwise every few ticks.
     */
    private boolean ammoStateDue() {
        if (this.ammoStateDirty || !this.getPassengers().isEmpty() || !this.reloadTicksByWeaponSlot.isEmpty()
                || this.tickCount - this.ammoStateSyncTick >= AMMO_SAFETY_SYNC_TICKS) {
            this.ammoStateDirty = false;
            this.ammoStateSyncTick = this.tickCount;
            return true;
        }
        return false;
    }

    private int countRifleAmmo() {
        return this.countAmmo(RIFLE_AMMO);
    }

    private int countAmmo(Identifier ammoId) {
        return this.countAmmoIn(this.inventory, ammoId);
    }

    /** Rounds a weapon can draw on now: in its own store ({@link #ammoContainer}). */
    private int countAmmo(VehicleWeaponInfo weapon) {
        return this.countAmmoIn(this.ammoContainer(weapon), weapon.ammoId());
    }

    private boolean hasAmmo(VehicleWeaponInfo weapon) {
        return this.countAmmo(weapon) > 0;
    }

    /**
     * Where a weapon draws its rounds from: the vehicle's hold, unless it has a store of its own (each of the Chinook's
     * door guns has its own ammunition can, so one gun's reload can't empty the other's supply).
     */
    protected net.minecraft.world.Container ammoContainer(VehicleWeaponInfo weapon) {
        return this.inventory;
    }

    private int countAmmoIn(net.minecraft.world.Container container, Identifier ammoId) {
        Item ammo = this.resolveAmmoItem(ammoId);
        if (ammo == null) {
            return 0;
        }
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.is(ammo)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private boolean usesSharedVehicleReloadSystem(Entity passenger) {
        Identifier weaponId = this.selectedVehicleWeaponId(passenger);
        if (weaponId == null) {
            return false;
        }
        GunStats stats = VehicleWeaponStats.get(weaponId);
        return stats != null && stats.usesMagazine() && !stats.isInventoryFed();
    }

    private boolean usesSharedVehicleReloadSystem(int slot) {
        var weapons = this.vehicleData().defaults().weapons();
        if (slot < 0 || slot >= weapons.size()) {
            return false;
        }
        GunStats stats = VehicleWeaponStats.get(weapons.get(slot).weaponId());
        return stats != null && stats.usesMagazine() && !stats.isInventoryFed();
    }

    private int weaponLoadedAmmo(int slot) {
        return Math.max(0, this.loadedAmmoByWeaponSlot.getOrDefault(slot, 0));
    }

    private void setWeaponLoadedAmmo(int slot, int ammo) {
        if (ammo <= 0) {
            this.loadedAmmoByWeaponSlot.remove(slot);
        } else {
            this.loadedAmmoByWeaponSlot.put(slot, ammo);
        }
    }

    private int selectedWeaponLoadedAmmo(Entity passenger) {
        return this.weaponLoadedAmmo(this.selectedVehicleWeaponIndex(passenger));
    }

    private int selectedWeaponMagazineSize(Entity passenger) {
        Identifier weaponId = this.selectedVehicleWeaponId(passenger);
        GunStats stats = weaponId == null ? null : VehicleWeaponStats.get(weaponId);
        return stats == null ? 0 : Math.max(0, stats.magazineSize());
    }

    /** How long this weapon takes to reload on this vehicle: quicker than by hand, and quicker again on a helicopter. */
    private int vehicleReloadDuration(@Nullable GunStats stats) {
        if (stats == null) {
            return 0;
        }
        float scale = VEHICLE_RELOAD_TIME_SCALE;
        if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER || this.isJet()) {
            // Jets rearm as fast as the helicopters do.
            scale *= HELICOPTER_RELOAD_TIME_SCALE;
        }
        return Math.max(0, Math.round(stats.totalReloadTime() * scale));
    }

    private boolean isWeaponSlotReloading(int slot) {
        return this.weaponReloadTicks(slot) > 0;
    }

    private int weaponReloadTicks(int slot) {
        return slot < 0 ? 0 : this.reloadTicksByWeaponSlot.getOrDefault(slot, 0);
    }

    /** Whether this weapon slot could start a reload now: it takes magazines, is not full or already reloading, and there is ammo aboard. */
    private boolean canReloadWeaponSlot(int slot) {
        var weapons = this.vehicleData().defaults().weapons();
        if (slot < 0 || slot >= weapons.size() || !this.usesSharedVehicleReloadSystem(slot) || this.isWeaponSlotReloading(slot)) {
            return false;
        }
        GunStats stats = VehicleWeaponStats.get(weapons.get(slot).weaponId());
        int magazineSize = stats == null ? 0 : Math.max(0, stats.magazineSize());
        return magazineSize > 0
                && this.weaponLoadedAmmo(slot) < magazineSize
                && this.countAmmo(weapons.get(slot)) > 0;
    }

    private void startWeaponReload(Entity passenger) {
        this.startWeaponSlotReload(this.selectedVehicleWeaponIndex(passenger));
    }

    private void startWeaponSlotReload(int slot) {
        if (!this.canReloadWeaponSlot(slot)) {
            return;
        }
        VehicleWeaponInfo weapon = this.vehicleData().defaults().weapons().get(slot);
        GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
        int reloadDuration = this.vehicleReloadDuration(stats);
        if (reloadDuration <= 0) {
            this.finishWeaponReload(slot);
            return;
        }
        this.reloadTicksByWeaponSlot.put(slot, reloadDuration);
        this.syncSelectedWeaponAmmoState();
        this.playWeaponReloadSound(weapon, stats, true);
    }

    private void cancelWeaponReload() {
        if (this.reloadTicksByWeaponSlot.isEmpty()) {
            return;
        }
        this.reloadTicksByWeaponSlot.clear();
        this.syncSelectedWeaponAmmoState();
    }

    /**
     * Counts every weapon's reload down on its own, so a launcher emptied and switched away from is loaded by the time
     * it is selected again, and starts the reload of any empty weapon that someone aboard can fire.
     */
    private void tickWeaponReload() {
        if (!this.reloadTicksByWeaponSlot.isEmpty()) {
            java.util.List<Integer> finished = new java.util.ArrayList<>();
            for (var entry : this.reloadTicksByWeaponSlot.entrySet()) {
                int ticks = entry.getValue() - 1;
                entry.setValue(ticks);
                if (ticks <= 0) {
                    finished.add(entry.getKey());
                }
            }
            for (int slot : finished) {
                this.reloadTicksByWeaponSlot.remove(slot);
                this.finishWeaponReload(slot);
            }
            this.syncSelectedWeaponAmmoState();
        }
        if (this.getPassengers().isEmpty()) {
            // Nobody aboard can start a reload, and looking up each gun's stats and counting its ammo every tick on a
            // parked vehicle costs more for every weapon it has (the LAV-25's three against the LAV-150's two).
            return;
        }
        var weapons = this.vehicleData().defaults().weapons();
        for (int slot = 0; slot < weapons.size(); slot++) {
            if (this.weaponLoadedAmmo(slot) <= 0 && this.hasCrewForWeapon(weapons.get(slot)) && this.canReloadWeaponSlot(slot)) {
                this.startWeaponSlotReload(slot);
            }
        }
    }

    /** Whether anyone aboard sits in a seat that can fire this weapon. */
    private boolean hasCrewForWeapon(VehicleWeaponInfo weapon) {
        var passengers = this.getPassengers();
        for (int index = 0; index < passengers.size(); index++) {
            Entity passenger = passengers.get(index);
            if (passenger instanceof LivingEntity && this.canDrive(passenger) && this.weaponUsableBySeat(weapon, this.seatIndexForPassenger(passenger, index))) {
                return true;
            }
        }
        return false;
    }

    public int selectedVehicleWeaponMagazineSize(Entity passenger) {
        return this.selectedWeaponMagazineSize(passenger);
    }

    private void finishWeaponReload(int slot) {
        var weapons = this.vehicleData().defaults().weapons();
        if (slot < 0 || slot >= weapons.size()) {
            this.syncSelectedWeaponAmmoState();
            return;
        }
        VehicleWeaponInfo weapon = weapons.get(slot);
        GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
        int magazineSize = stats == null ? 0 : Math.max(0, stats.magazineSize());
        int loaded = this.weaponLoadedAmmo(slot);
        int reserve = this.countAmmo(weapon);
        int transfer = Math.min(Math.max(0, magazineSize - loaded), reserve);
        if (transfer > 0 && this.consumeAmmo(weapon, transfer)) {
            this.setWeaponLoadedAmmo(slot, loaded + transfer);
        }
        this.playWeaponReloadSound(weapon, stats, false);
        this.syncSelectedWeaponAmmoState();
    }

    private void syncSelectedWeaponAmmoState() {
        if (!this.hasVehicleWeapons()) {
            this.entityData.set(DATA_WEAPON_RELOAD_TICKS_BY_SLOT, "");
            this.entityData.set(DATA_SELECTED_WEAPONS_BY_SEAT, "");
            this.entityData.set(DATA_WEAPON_AMMO_BY_SLOT, "");
            this.entityData.set(DATA_WEAPON_RESERVE_AMMO_BY_SLOT, "");
            return;
        }
        this.syncPerSeatSelectedWeaponState();
        this.syncWeaponAmmoMaps();
    }

    private void syncPerSeatSelectedWeaponState() {
        int seatCount = this.vehicleData().defaults().seats().size();
        StringBuilder builder = new StringBuilder();
        for (int seatIndex = 0; seatIndex < seatCount; seatIndex++) {
            if (seatIndex > 0) {
                builder.append(',');
            }
            builder.append(this.selectedVehicleWeaponIndexForSeat(seatIndex));
        }
        this.entityData.set(DATA_SELECTED_WEAPONS_BY_SEAT, builder.toString());
    }

    private void syncWeaponAmmoMaps() {
        var weapons = this.vehicleData().defaults().weapons();
        StringBuilder loaded = new StringBuilder();
        StringBuilder reserve = new StringBuilder();
        StringBuilder reloading = new StringBuilder();
        for (int slot = 0; slot < weapons.size(); slot++) {
            if (slot > 0) {
                loaded.append(',');
                reserve.append(',');
                reloading.append(',');
            }
            VehicleWeaponInfo weapon = weapons.get(slot);
            loaded.append(this.usesSharedVehicleReloadSystem(slot) ? this.weaponLoadedAmmo(slot) : this.countAmmo(weapon));
            reserve.append(this.usesSharedVehicleReloadSystem(slot) ? this.countAmmo(weapon) : 0);
            reloading.append(this.weaponReloadTicks(slot));
        }
        this.entityData.set(DATA_WEAPON_AMMO_BY_SLOT, loaded.toString());
        this.entityData.set(DATA_WEAPON_RESERVE_AMMO_BY_SLOT, reserve.toString());
        this.entityData.set(DATA_WEAPON_RELOAD_TICKS_BY_SLOT, reloading.toString());
    }

    private int weaponAmmoFromSyncedData(int slot) {
        return this.valueFromSyncedIntList(this.entityData.get(DATA_WEAPON_AMMO_BY_SLOT), slot, 0);
    }

    private int weaponReserveAmmoFromSyncedData(int slot) {
        return this.valueFromSyncedIntList(this.entityData.get(DATA_WEAPON_RESERVE_AMMO_BY_SLOT), slot, 0);
    }

    private int selectedWeaponFromSyncedSeatData(int seatIndex) {
        return this.valueFromSyncedIntList(this.entityData.get(DATA_SELECTED_WEAPONS_BY_SEAT), seatIndex, -1);
    }

    private int valueFromSyncedIntList(String value, int index, int fallback) {
        if (index < 0 || value == null || value.isEmpty()) {
            return fallback;
        }
        int currentIndex = 0;
        int start = 0;
        for (int cursor = 0; cursor <= value.length(); cursor++) {
            if (cursor == value.length() || value.charAt(cursor) == ',') {
                if (currentIndex == index) {
                    try {
                        return Integer.parseInt(value.substring(start, cursor));
                    } catch (NumberFormatException ignored) {
                        return fallback;
                    }
                }
                currentIndex++;
                start = cursor + 1;
            }
        }
        return fallback;
    }

    private boolean hasEnergy(int amount) {
        return amount <= 0 || this.vehicleEnergy() >= amount;
    }

    private boolean consumeAmmo(Identifier ammoId) {
        return this.consumeAmmo(ammoId, 1);
    }

    private boolean consumeAmmo(Identifier ammoId, int amount) {
        return this.consumeAmmoIn(this.inventory, ammoId, amount);
    }

    private boolean consumeAmmo(VehicleWeaponInfo weapon, int amount) {
        return this.consumeAmmoIn(this.ammoContainer(weapon), weapon.ammoId(), amount);
    }

    private boolean consumeAmmoIn(net.minecraft.world.Container container, Identifier ammoId, int amount) {
        if (amount <= 0) {
            return true;
        }
        if (this.countAmmoIn(container, ammoId) < amount) {
            return false;
        }
        Item ammo = this.resolveAmmoItem(ammoId);
        if (ammo == null) {
            return false;
        }
        int remaining = amount;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.is(ammo)) {
                continue;
            }
            int removed = Math.min(remaining, stack.getCount());
            stack.shrink(removed);
            if (stack.isEmpty()) {
                container.setItem(slot, ItemStack.EMPTY);
            }
            remaining -= removed;
            if (remaining == 0) {
                container.setChanged();
                return true;
            }
        }
        return false;
    }

    @Nullable
    private Item resolveAmmoItem(Identifier ammoId) {
        var modAmmo = ModItems.AMMO.get(ammoId);
        if (modAmmo != null) {
            return modAmmo.get();
        }
        return BuiltInRegistries.ITEM.getOptional(ammoId).orElse(null);
    }

    @Nullable
    private VehicleWeaponInfo selectedWeapon() {
        var weapons = this.vehicleData().defaults().weapons();
        if (!this.hasVehicleWeapons() || weapons.isEmpty()) {
            return null;
        }
        int index = Mth.clamp(this.entityData.get(DATA_SELECTED_WEAPON), 0, weapons.size() - 1);
        return weapons.get(index);
    }

    @Nullable
    private VehicleWeaponInfo selectedWeapon(Entity passenger) {
        var weapons = this.vehicleData().defaults().weapons();
        int index = this.selectedVehicleWeaponIndex(passenger);
        if (!this.hasVehicleWeapons() || index < 0 || index >= weapons.size()) {
            return null;
        }
        return weapons.get(index);
    }

    private boolean selectWeaponFor(Player player, int direction) {
        var weapons = this.vehicleData().defaults().weapons();
        if (weapons.isEmpty()) {
            return false;
        }
        int seatIndex = this.seatIndexForPassenger(player, this.getPassengers().indexOf(player));
        int current = this.selectedVehicleWeaponIndexForSeat(seatIndex);
        if (current < 0) {
            current = 0;
        }
        int step = direction < 0 ? -1 : 1;
        for (int offset = 1; offset <= weapons.size(); offset++) {
            int next = Mth.positiveModulo(current + offset * step, weapons.size());
            if (this.weaponUsableBySeat(weapons.get(next), seatIndex)) {
                if (next == current) {
                    this.setSelectedWeaponSlotForSeat(seatIndex, next);
                    if (next != this.selectedVehicleWeaponIndex()) {
                        this.entityData.set(DATA_SELECTED_WEAPON, next);
                        if (this.level().isClientSide()) {
                            this.syncPerSeatSelectedWeaponState();
                        } else {
                            this.syncSelectedWeaponAmmoState();
                        }
                    }
                    return false;
                }
                this.entityData.set(DATA_SELECTED_WEAPON, next);
                this.setSelectedWeaponSlotForSeat(seatIndex, next);
                if (this.level().isClientSide()) {
                    this.syncPerSeatSelectedWeaponState();
                } else {
                    this.syncSelectedWeaponAmmoState();
                }
                return true;
            }
        }
        return false;
    }

    private void setSelectedWeaponSlotForSeat(int seatIndex, int slot) {
        var weapons = this.vehicleData().defaults().weapons();
        if (seatIndex < 0 || slot < 0 || slot >= weapons.size()) {
            return;
        }
        if (this.weaponUsableBySeat(weapons.get(slot), seatIndex)) {
            this.selectedWeaponSlotBySeat.put(seatIndex, slot);
        }
    }

    private int selectedVehicleWeaponIndexForSeat(int seatIndex) {
        if (seatIndex < 0) {
            return -1;
        }
        Integer selectedSlot = this.selectedWeaponSlotBySeat.get(seatIndex);
        var weapons = this.vehicleData().defaults().weapons();
        if (selectedSlot != null
                && selectedSlot >= 0
                && selectedSlot < weapons.size()
                && this.weaponUsableBySeat(weapons.get(selectedSlot), seatIndex)) {
            return selectedSlot;
        }
        int syncedSlot = this.selectedWeaponFromSyncedSeatData(seatIndex);
        if (syncedSlot >= 0 && syncedSlot < weapons.size() && this.weaponUsableBySeat(weapons.get(syncedSlot), seatIndex)) {
            return syncedSlot;
        }
        return this.firstUsableWeaponSlotForSeat(seatIndex);
    }

    private int firstUsableWeaponSlotForSeat(int seatIndex) {
        var weapons = this.vehicleData().defaults().weapons();
        for (int index = 0; index < weapons.size(); index++) {
            if (this.weaponUsableBySeat(weapons.get(index), seatIndex)) {
                return index;
            }
        }
        return -1;
    }

    private boolean canUseSelectedWeapon(LivingEntity passenger, VehicleWeaponInfo weapon) {
        return this.weaponUsableBySeat(weapon, this.seatIndexForPassenger(passenger, this.getPassengers().indexOf(passenger)));
    }

    private boolean hasWeaponUsableBySeat(int seatIndex) {
        for (VehicleWeaponInfo weapon : this.vehicleData().defaults().weapons()) {
            if (this.weaponUsableBySeat(weapon, seatIndex)) {
                return true;
            }
        }
        return false;
    }

    public boolean shouldHidePassenger(Entity passenger) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        return fallbackIndex >= 0 && this.seatForPassenger(passenger, fallbackIndex).hidePassenger();
    }

    public boolean shouldProtectPassenger(Entity passenger) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        return fallbackIndex >= 0 && (this.seatForPassenger(passenger, fallbackIndex).hidePassenger()
                || this.seatForPassenger(passenger, fallbackIndex).enclosed());
    }

    public boolean shouldBanPassengerHand(Entity passenger) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex < 0) {
            return false;
        }
        int seatIndex = this.seatIndexForPassenger(passenger, fallbackIndex);
        return this.seatForPassenger(seatIndex).banHand() || this.hasWeaponUsableBySeat(seatIndex);
    }

    public Vec3 cameraPositionFor(Entity passenger, float partialTick) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex < 0) {
            return passenger.getEyePosition(partialTick);
        }
        SeatInfo seat = this.seatForPassenger(passenger, fallbackIndex);
        Vec3 articulatedZoomPosition = this.articulatedZoomCameraPosition(seat, partialTick);
        if (articulatedZoomPosition != null) {
            return articulatedZoomPosition;
        }
        var zoomCamera = seat.zoomCamera();
        if (this.usesFixedPassengerCamera(passenger, zoomCamera)) {
            return this.fixedSeatCameraPosition(zoomCamera, partialTick);
        }
        if (this.usesFirstPersonSeatCamera(passenger)) {
            if (zoomCamera.useSimulatedThirdPerson()) {
                return this.simulatedThirdPersonCameraPosition(passenger, zoomCamera, partialTick);
            }
            if (clientZoomDown() && (zoomCamera.x() != 0.0D || zoomCamera.y() != 0.0D || zoomCamera.z() != 0.0D)) {
                Vec3 firstPersonOffset = this.firstPersonSeatCameraOffset(zoomCamera.x(), zoomCamera.y(), zoomCamera.z(), partialTick);
                return this.interpolatedVehiclePosition(partialTick).add(firstPersonOffset);
            }
        }
        Vec3 offset = this.usesVehiclePoseTransform()
                ? this.seatEyeOffsetWithPose(seat.x(), seat.y() + passenger.getEyeHeight(), seat.z(), partialTick)
                : this.seatOffset(seat, passenger.getEyeHeight(), partialTick);
        return this.interpolatedVehiclePosition(partialTick).add(offset);
    }

    @Nullable
    private Vec3 articulatedZoomCameraPosition(SeatInfo seat, float partialTick) {
        if (!this.usesArticulatedSeatTransform(seat)
                || !this.level().isClientSide()
                || !clientVehicleStateMatches(this.getId())) {
            return null;
        }
        var zoomCamera = seat.zoomCamera();
        boolean hasDedicatedZoomOffset = zoomCamera.zoomX() != 0.0D || zoomCamera.zoomY() != 0.0D || zoomCamera.zoomZ() != 0.0D;
        if (!clientZoomDown() || !hasDedicatedZoomOffset) {
            return null;
        }
        double x = zoomCamera.zoomX();
        double y = zoomCamera.zoomY();
        double z = zoomCamera.zoomZ();
        if (x == 0.0D && y == 0.0D && z == 0.0D) {
            return null;
        }
        return this.articulatedBarrelPosition(x, y, z, partialTick);
    }

    /**
     * Whether this passenger's first-person aiming view is rate-matched directly to the actual slew-limited turret
     * (currently the TOW Technical's rear turret seat).
     */
    public boolean locksFirstPersonViewToTurret(Entity passenger, SeatInfo seat) {
        return "pickup_tow".equals(this.vehicleDataId().getPath())
                && this.vehicleData().defaults().turret().slewLimited()
                && seat.index() == this.turretSeat()
                && this.hasPassenger(passenger);
    }

    public Vec3 cameraRotationFor(Entity passenger, float partialTick) {
        if (this.isJetPodView(passenger)) {
            Vec3 point = this.isA10Vehicle() && !this.onGround() && !this.verticalCollisionBelow
                    && this.missileLockTargetId() < 0 ? this.scopeSeekPoint() : null;
            if (point != null) {
                Vec3 direction = point.subtract(this.cameraPositionFor(passenger, partialTick));
                return new Vec3(this.yRotFromVector(direction), this.xRotFromVector(direction), 0.0D);
            }
            return new Vec3(passenger.getViewYRot(partialTick), passenger.getViewXRot(partialTick), 0.0D);
        }
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex >= 0) {
            SeatInfo seat = this.seatForPassenger(passenger, fallbackIndex);
            Vec3 helicopterZoomRotation = this.helicopterZoomCameraRotation(passenger, partialTick);
            if (helicopterZoomRotation != null) {
                return helicopterZoomRotation;
            }
            if (this.locksFirstPersonViewToTurret(passenger, seat) && !clientFreeLookDown()) {
                float hullYaw = Mth.rotLerp(partialTick, this.yRotO, this.getYRot());
                float yaw = hullYaw - this.turretYaw(partialTick);
                float pitch = Mth.clamp(this.turretPitch(partialTick), seat.minPitch(), seat.maxPitch());
                return new Vec3(yaw, pitch, 0.0D);
            }
            if (this.usesArticulatedSeatTransform(seat) && this.vehicleData().defaults().turret().slewLimited()) {
                return new Vec3(passenger.getViewYRot(partialTick), this.seatBoundViewPitch(passenger, seat, partialTick), 0.0D);
            }
            Vec3 articulatedRotation = this.articulatedCameraRotation(seat, partialTick);
            if (articulatedRotation != null) {
                return articulatedRotation;
            }
            Vec3 fixedSeatRotation = this.fixedSeatCameraRotation(passenger, seat, partialTick);
            if (fixedSeatRotation != null) {
                return fixedSeatRotation;
            }
            Vec3 zoomRotation = this.weaponCameraRotation(passenger, partialTick);
            if (zoomRotation != null) {
                return zoomRotation;
            }
            return new Vec3(passenger.getViewYRot(partialTick), this.seatBoundViewPitch(passenger, seat, partialTick), 0.0D);
        }
        return new Vec3(passenger.getViewYRot(partialTick), passenger.getViewXRot(partialTick), 0.0D);
    }

    private float seatBoundViewPitch(Entity passenger, SeatInfo seat, float partialTick) {
        return Mth.clamp(passenger.getViewXRot(partialTick), seat.minPitch(), seat.maxPitch());
    }

    @Nullable
    private Vec3 helicopterZoomCameraRotation(Entity passenger, float partialTick) {
        if ((this.vehicleData().defaults().vehicleType() != VehicleType.HELICOPTER && !this.isJet())
                || !this.usesFirstPersonSeatCamera(passenger)
                || !clientZoomDown()
                || !this.usesAircraftCamera(passenger)) {
            return null;
        }
        return new Vec3(
                Mth.rotLerp(partialTick, this.yRotO, this.getYRot()),
                this.cameraPitch(partialTick),
                this.cameraRoll(partialTick)
        );
    }

    /**
     * Zoomed in a jet: a stabilised targeting-pod view. The mouse turns the view (down at the ground included) without
     * steering the jet, the horizon stays level, and the jet's missiles lock on to what it looks at.
     */
    public boolean isJetPodView(Entity passenger) {
        return this.isJet() && this.level().isClientSide() && this.hasPassenger(passenger)
                && clientVehicleStateMatches(this.getId()) && clientZoomDown();
    }

    /** Out to here an aircraft is heard (AircraftSoundRange on the client). */
    private static final double AIRCRAFT_AUDIBLE_RANGE = 1024.0D;
    /** Players this close are sent the vehicle itself; one sent both ignores the track. */
    private static final double AIRCRAFT_TRACK_MIN_RANGE = 96.0D;
    private static final int AIRCRAFT_TRACK_INTERVAL_TICKS = 4;

    /** Whether players beyond entity range are sent this vehicle's position for its far sound (aircraft by default). */
    protected boolean sendsFarSoundTracks() {
        return VehicleSoundHelper.isAircraft(this) || this.groundSounds() != null;
    }

    /** Engine loudness in the far tracks, before distance (see AircraftSoundRange). */
    protected float farSoundLoudness() {
        var ground = this.groundSounds();
        if (ground != null) {
            return this.groundEngineRunning() ? ground.loudness(Math.abs(this.landInput().forwardAxis())) : 0.0F;
        }
        return VehicleSoundHelper.aircraftEngineLoudness(this);
    }

    /** Engine pitch in the far tracks, before Doppler. */
    protected float farSoundPitch() {
        if (this.groundSounds() != null) {
            return 0.9F + 0.12F * Math.abs(this.landInput().forwardAxis());
        }
        return VehicleSoundHelper.aircraftEnginePitch(this);
    }

    /** How this ground vehicle is heard (GroundVehicleAudio and the far tracks), or null for one heard another way. */
    @Nullable
    public ttv.migami.jeg.vehicle.util.GroundVehicleSounds groundSounds() {
        return ttv.migami.jeg.vehicle.util.GroundVehicleSounds.forVehicle(this.vehicleDataId().getPath());
    }

    /**
     * A ground vehicle's engine runs while someone is at the controls and it isn't wrecked. Decided on the server and
     * synced: past 128 blocks a client is no longer sent a mob crew, though it still has the vehicle and hears it.
     */
    public boolean groundEngineRunning() {
        if (this.level().isClientSide()) {
            return this.entityData.get(DATA_GROUND_ENGINE);
        }
        return !this.isWrecked() && this.getControllingPassenger() != null;
    }

    /** True while a ground vehicle with a startup rev gate (pickup/technicals) is still finishing its cold start. */
    public boolean groundStartupHolding() {
        var ground = this.groundSounds();
        if (ground == null || ground.driveStartTicks() <= 0) {
            return false;
        }
        return !this.groundEngineRunning() || this.entityData.get(DATA_GROUND_STARTUP) < ground.driveStartTicks();
    }

    /** The far tracks' second sound: a jet's gun firing, or another vehicle's loudest signal (a horn). */
    protected boolean farSoundSignal() {
        return this.isJetGunFiring();
    }

    /**
     * An aircraft is heard far beyond the range the server sends the vehicle itself to players (its view distance): every
     * few ticks, players further off but within earshot are told where it is, how hard its engine runs and whether its
     * gun fires, and their client plays its distant sound from that (FarAircraftAudio).
     */
    private void sendFarAircraftSound() {
        if (this.tickCount % AIRCRAFT_TRACK_INTERVAL_TICKS != 0 || this.isWrecked() || !this.sendsFarSoundTracks()
                || !(this.level() instanceof ServerLevel level)) {
            return;
        }
        float loudness = this.farSoundLoudness();
        boolean firing = this.farSoundSignal();
        if (loudness <= 0.01F && !firing) {
            return;
        }
        ttv.migami.jeg.network.AircraftTrackPayload track = null;
        for (ServerPlayer player : level.players()) {
            double distanceSqr = player.distanceToSqr(this);
            if (distanceSqr < AIRCRAFT_TRACK_MIN_RANGE * AIRCRAFT_TRACK_MIN_RANGE || distanceSqr > AIRCRAFT_AUDIBLE_RANGE * AIRCRAFT_AUDIBLE_RANGE
                    || !net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(player, ttv.migami.jeg.network.AircraftTrackPayload.TYPE)) {
                continue;
            }
            if (track == null) {
                track = new ttv.migami.jeg.network.AircraftTrackPayload(this.getId(), this.vehicleDataId().getPath(), this.position(),
                        this.getDeltaMovement(), loudness, this.farSoundPitch(), firing);
            }
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, track);
        }
    }

    /** The jet gun's barrel direction: a little below the nose (see {@link #JET_GUN_DEPRESSION_DEGREES}). */
    public Vec3 jetGunBore(float partialTick) {
        double depression = Math.toRadians(JET_GUN_DEPRESSION_DEGREES);
        org.joml.Vector3d bore = this.poseRotation(partialTick).transform(new org.joml.Vector3d(0.0D, -Math.sin(depression), Math.cos(depression)));
        return new Vec3(bore.x, bore.y, bore.z);
    }

    /** Where the jet's gun is pointing: along its bore from its muzzle, with the jet's own speed on its rounds. */
    public Vec3 jetGunAimPoint(float partialTick, double distance) {
        VehicleWeaponInfo gun = null;
        for (VehicleWeaponInfo weapon : this.vehicleData().defaults().weapons()) {
            if (VehicleSoundHelper.isJetGun(this, weapon)) {
                gun = weapon;
                break;
            }
        }
        Vec3 direction = this.jetGunBore(partialTick);
        Vec3 muzzle = this.interpolatedVehiclePosition(partialTick);
        if (gun != null) {
            if (gun.hasMuzzle()) {
                muzzle = muzzle.add(this.rotateLocalOffsetWithPose(gun.muzzleX(), gun.muzzleY(), gun.muzzleZ(), partialTick));
            }
            GunStats stats = VehicleWeaponStats.get(gun.weaponId());
            if (stats != null) {
                direction = direction.scale(stats.projectileSpeed()).add(this.getDeltaMovement()).normalize();
            }
        }
        return muzzle.add(direction.scale(distance));
    }

    public boolean usesAircraftCamera(Entity passenger) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex < 0) {
            return false;
        }
        SeatInfo seat = this.seatForPassenger(passenger, fallbackIndex);
        return seat.zoomCamera().useAircraftCamera();
    }

    public boolean usesFixedCameraPosition(Entity passenger) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex < 0) {
            return false;
        }
        SeatInfo seat = this.seatForPassenger(passenger, fallbackIndex);
        return seat.zoomCamera().useFixedCameraPos();
    }

    public Vec3 detachedPoseCameraPositionFor(Entity passenger, float partialTick) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex < 0) {
            return passenger.getEyePosition(partialTick);
        }
        CameraPos camera = this.vehicleData().defaults().thirdPersonCamera();
        SeatInfo seat = this.seatForPassenger(passenger, fallbackIndex);
        if (seat.zoomCamera().useAircraftCamera() && this.isJet()) {
            return this.jetChaseCameraPosition(seat.zoomCamera(), partialTick);
        }
        if (seat.zoomCamera().useAircraftCamera()) {
            camera = seat.zoomCamera();
            Vec3 offset = this.chaseCameraOffset(camera.aircraftX(), camera.aircraftY(), camera.aircraftZ(), partialTick);
            return this.interpolatedVehiclePosition(partialTick).add(offset);
        }
        Vec3 offset = this.cameraOffsetWithPose(camera.x(), camera.y(), camera.z(), partialTick);
        return this.interpolatedVehiclePosition(partialTick).add(offset);
    }

    /**
     * The helicopter's tail camera: an action camera bolted to the top of the tail boom near its end, looking back along
     * the boom at the cabin and rotor. It is rigid, so it pitches and banks with the airframe.
     */
    public Vec3 tailCameraPosition(float partialTick) {
        if (this.isJet()) {
            // Where on the wing is each aircraft's own ("aircraft" data, wing_camera; the A-10's by default).
            double[] wing = this.vehicleData().aircraft().wingCamera();
            return this.interpolatedVehiclePosition(partialTick).add(this.rotateLocalOffsetWithPose(wing[0], wing[1], wing[2], partialTick));
        }
        if (this.hasHullCamera()) {
            double[] at = this.hullCameraOffset();
            return this.interpolatedVehiclePosition(partialTick).add(this.rotateLocalOffsetWithPose(at[0], at[1], at[2], partialTick));
        }
        OBBInfo.Box tail = null;
        for (OBBInfo.Box box : this.obbBoxes()) {
            if (tail == null || box.z() - box.halfDepth() < tail.z() - tail.halfDepth()) {
                tail = box;
            }
        }
        double x = TAIL_CAMERA_SIDE_OFFSET;
        double y = tail == null ? 2.0D : tail.y() + tail.halfHeight() + TAIL_CAMERA_HEIGHT;
        double z = tail == null ? -4.0D : tail.z() - tail.halfDepth() + TAIL_CAMERA_INSET;
        return this.interpolatedVehiclePosition(partialTick).add(this.rotateLocalOffsetWithPose(x, y, z, partialTick));
    }

    /** Yaw, pitch and roll of the tail camera: the hull's own attitude, tipped down a little towards the cabin. */
    public Vec3 tailCameraRotation(float partialTick) {
        if (this.isJet()) {
            // The wing camera: turned in towards the fuselage and tipped down, in the airframe's own axes.
            org.joml.Quaterniond view = this.poseRotation(partialTick)
                    .rotateY(Math.toRadians(-WING_CAMERA_INBOARD))
                    .rotateX(Math.toRadians(WING_CAMERA_DOWN));
            double[] angles = JetFlight.euler(view);
            return new Vec3(angles[0], angles[1], angles[2]);
        }
        if (this.hasHullCamera()) {
            // Looking forward along the hull's side, turned in a little so the hull and turret fill the right of the frame.
            return new Vec3(
                    Mth.rotLerp(partialTick, this.yRotO, this.getYRot()) + HULL_CAMERA_INBOARD,
                    Mth.lerp(partialTick, this.xRotO, this.getXRot()) + HULL_CAMERA_DOWN_TILT,
                    this.roll(partialTick));
        }
        return new Vec3(
                Mth.rotLerp(partialTick, this.yRotO, this.getYRot()),
                Mth.lerp(partialTick, this.xRotO, this.getXRot()) + TAIL_CAMERA_DOWN_TILT,
                this.roll(partialTick)
        );
    }

    /** The hull camera turns in towards the hull by this much, and looks down this much, degrees. */
    public static final float HULL_CAMERA_INBOARD = 9.0F;
    public static final float HULL_CAMERA_DOWN_TILT = 4.0F;

    /**
     * Land vehicles and boats carry an action camera too (the last F5 view, as the helicopters' tail camera and the
     * A-10's wing camera; the user's review, 2026-11-18): clamped to the rear corner of the hull's left side, looking
     * forward along it, rocking with the suspension.
     */
    public boolean hasHullCamera() {
        VehicleType type = this.vehicleData().defaults().vehicleType();
        return (type == VehicleType.LAND || type == VehicleType.BOAT) && !this.obbBoxes().isEmpty();
    }

    /** Where the hull camera sits, vehicle coordinates: off the hull's widest side, two-thirds up it, near its tail. */
    private double[] hullCameraOffset() {
        double side = 0.0D, rear = 0.0D, top = 0.0D, bottom = Double.MAX_VALUE;
        boolean first = true;
        for (OBBInfo.Box box : this.obbBoxes()) {
            if (box.follows() != OBBInfo.Follows.HULL) continue;
            side = Math.max(side, box.x() + box.halfWidth());
            rear = first ? box.z() - box.halfDepth() : Math.min(rear, box.z() - box.halfDepth());
            top = Math.max(top, box.y() + box.halfHeight());
            bottom = Math.min(bottom, box.y() - box.halfHeight());
            first = false;
        }
        if (bottom == Double.MAX_VALUE) bottom = 0.0D;
        return new double[]{side + 0.3D, bottom + (top - bottom) * 0.75D + 0.2D, rear + 0.5D};
    }

    public Vec3 aircraftCameraRotationFor(float partialTick) {
        if (this.isJet()) {
            double[] angles = this.jetChaseAngles(partialTick);
            return new Vec3(angles[0], angles[1], angles[2]);
        }
        return new Vec3(
                Mth.rotLerp(partialTick, this.yRotO, this.getYRot()),
                this.cameraPitch(partialTick),
                this.cameraRoll(partialTick)
        );
    }

    @Nullable
    private Vec3 fixedSeatCameraRotation(Entity passenger, SeatInfo seat, float partialTick) {
        if (!this.usesFirstPersonSeatCamera(passenger)
                || clientFreeLookDown()
                || clientZoomDown()
                || !seat.zoomCamera().useFixedCameraPos()) {
            return null;
        }
        if (seat.sensitivityY() != 0.0F || seat.sensitivityZ() != 0.0F) {
            return null;
        }
        if (this.isJet()) {
            // The roll goes on the view in VehicleGameRendererMixin, from cameraRoll.
            Vec3 angles = this.poseAngles(partialTick);
            return new Vec3(angles.x, angles.y, 0.0D);
        }
        return new Vec3(
                Mth.rotLerp(partialTick, this.yRotO, this.getYRot()),
                this.cameraPitch(partialTick) + this.cockpitViewDown(),
                0.0D
        );
    }

    @Nullable
    private Vec3 weaponCameraRotation(Entity passenger, float partialTick) {
        if (!(passenger instanceof LivingEntity shooter)
                || !this.level().isClientSide()
                || !clientVehicleStateMatches(this.getId())
                || !clientZoomDown()) {
            return null;
        }
        Vec3 direction = this.weaponZoomAimDirection(shooter);
        if (direction == null) {
            return null;
        }
        return new Vec3(this.yRotFromVector(direction), this.xRotFromVector(direction), this.cameraRollForAiming(partialTick));
    }

    @Nullable
    private Vec3 articulatedCameraRotation(SeatInfo seat, float partialTick) {
        if (!this.usesArticulatedSeatTransform(seat)) {
            return null;
        }
        Vec3 barrel = this.articulatedBarrelDirection(partialTick).normalize();
        return new Vec3(this.yRotFromVector(barrel), this.xRotFromVector(barrel), this.cameraRollForAiming(partialTick));
    }

    private double cameraRollForAiming(float partialTick) {
        return this.usesVehiclePoseTransform() ? this.cameraRoll(partialTick) : 0.0D;
    }

    private boolean usesFirstPersonSeatCamera(Entity passenger) {
        return this.level().isClientSide()
                && clientFirstPersonCamera()
                && this.hasPassenger(passenger);
    }

    private boolean usesFixedPassengerCamera(Entity passenger, CameraPos camera) {
        return this.level().isClientSide()
                && this.hasPassenger(passenger)
                && camera.useFixedCameraPos()
                && !camera.useSimulatedThirdPerson()
                && (camera.x() != 0.0D || camera.y() != 0.0D || camera.z() != 0.0D);
    }

    @Nullable
    private static Entity localClientPlayer() {
        Object minecraft = minecraftInstance();
        Object player = readField(minecraft, "player");
        return player instanceof Entity entity ? entity : null;
    }

    private static void syncClientMousePosition() {
        Object minecraft = minecraftInstance();
        Object mouseHandler = readField(minecraft, "mouseHandler");
        if (mouseHandler == null) {
            return;
        }
        try {
            double x = ((Number) mouseHandler.getClass().getMethod("xpos").invoke(mouseHandler)).doubleValue();
            double y = ((Number) mouseHandler.getClass().getMethod("ypos").invoke(mouseHandler)).doubleValue();
            Class<?> state = Class.forName("ttv.migami.jeg.vehicle.client.VehicleClientState");
            state.getMethod("syncMousePosition", double.class, double.class).invoke(null, x, y);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
        }
    }

    private static boolean clientVehicleStateMatches(int entityId) {
        return clientStateBoolean("isRidingVehicle") && clientVehicleId() == entityId;
    }

    private static int clientVehicleId() {
        try {
            Class<?> state = Class.forName("ttv.migami.jeg.vehicle.client.VehicleClientState");
            return ((Number) state.getMethod("vehicleId").invoke(null)).intValue();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return -1;
        }
    }

    private static boolean clientZoomDown() {
        return clientStateBoolean("zoomDown");
    }

    private static boolean clientFreeLookDown() {
        return clientStateBoolean("freeLookDown");
    }

    private static void clearClientVehicleState() {
        try {
            Class.forName("ttv.migami.jeg.vehicle.client.VehicleClientState").getMethod("clear").invoke(null);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
        }
    }

    private static boolean clientFirstPersonCamera() {
        Object minecraft = minecraftInstance();
        Object options = readField(minecraft, "options");
        if (options == null) {
            return false;
        }
        try {
            Object cameraType = options.getClass().getMethod("getCameraType").invoke(options);
            return Boolean.TRUE.equals(cameraType.getClass().getMethod("isFirstPerson").invoke(cameraType));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    private static boolean clientStateBoolean(String methodName) {
        try {
            Class<?> state = Class.forName("ttv.migami.jeg.vehicle.client.VehicleClientState");
            return Boolean.TRUE.equals(state.getMethod(methodName).invoke(null));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    @Nullable
    private static Object minecraftInstance() {
        try {
            return Class.forName("net.minecraft.client.Minecraft").getMethod("getInstance").invoke(null);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return null;
        }
    }

    @Nullable
    private static Object readField(@Nullable Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            var field = target.getClass().getField(name);
            return field.get(target);
        } catch (ReflectiveOperationException | RuntimeException exception) {
            try {
                var field = target.getClass().getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                return null;
            }
        }
    }

    private void tickAutoRepair() {
        if (this.tickLowHealthDecay()) {
            return;
        }
        if (this.repairCooldown > 0) {
            this.repairCooldown--;
            return;
        }
        float repair = this.vehicleData().defaults().autoRepairPerTick();
        if (repair <= 0.0F) {
            return;
        }
        boolean repaired = false;
        if (this.vehicleHealth() < this.maxVehicleHealth()) {
            this.entityData.set(DATA_HEALTH, Math.min(this.maxVehicleHealth(), this.vehicleHealth() + repair));
            repaired = true;
        }
        repaired |= this.autoRepairParts(repair);
        if (repaired) {
            this.resetRecoveredLowHealthState();
            this.hurtMarked = true;
        }
    }

    private boolean autoRepairParts(float repair) {
        return this.repairParts(repair, false);
    }

    private boolean repairParts(float repair, boolean manual) {
        boolean repaired = false;
        if (manual && this.partWear != null) {
            this.partWear.replaceAll((id, wear) -> wear - repair / PART_MAX_HEALTH);
            this.partWear.values().removeIf(wear -> wear <= 0.00001F);
            if (this.partWear.isEmpty()) this.partWear = null;
            this.syncPartStages();
            repaired = true;
        }
        if (this.leftWheelHealth < PART_MAX_HEALTH) {
            this.leftWheelHealth = Math.min(PART_MAX_HEALTH, this.leftWheelHealth + repair);
            repaired = true;
        }
        if (this.rightWheelHealth < PART_MAX_HEALTH) {
            this.rightWheelHealth = Math.min(PART_MAX_HEALTH, this.rightWheelHealth + repair);
            repaired = true;
        }
        if (this.engineHealth < PART_MAX_HEALTH) {
            this.engineHealth = Math.min(PART_MAX_HEALTH, this.engineHealth + repair);
            repaired = true;
        }
        if (manual && this.subEngineHealth < PART_MAX_HEALTH) {
            this.subEngineHealth = Math.min(PART_MAX_HEALTH, this.subEngineHealth + repair);
            repaired = true;
        }
        if (this.turretHealth < PART_MAX_HEALTH) {
            this.turretHealth = Math.min(PART_MAX_HEALTH, this.turretHealth + repair);
            repaired = true;
        }
        if (repaired) {
            this.syncPartDamageFlags();
        }
        return repaired;
    }

    private boolean tickLowHealthDecay() {
        if (!this.isLowHealthDecayActive()) {
            this.resetRecoveredLowHealthState();
            return false;
        }
        if (this.tickCount % LOW_HEALTH_DECAY_INTERVAL == 0) {
            float newHealth = this.vehicleHealth() - LOW_HEALTH_DECAY_DAMAGE;
            this.entityData.set(DATA_HEALTH, Math.max(0.0F, newHealth));
            this.hurtMarked = true;
            if (newHealth <= 0.0F) {
                this.destroyVehicle();
            }
        }
        return true;
    }

    private float lowHealthDecayThreshold() {
        return Math.min(LOW_HEALTH_DECAY_THRESHOLD, this.maxVehicleHealth());
    }

    boolean isLowHealthDecayActive() {
        float health = this.vehicleHealth();
        return health > 0.0F && health < this.lowHealthDecayThreshold();
    }

    private void resetRecoveredLowHealthState() {
        if (this.isLowHealthDecayActive()) {
            return;
        }
        this.destroyRot = 0.0F;
    }

    /** Specialized construction controls reuse the normal movement/collision and state synchronization. */
    protected boolean tickSpecialLandMovement(boolean server) {
        return false;
    }

    protected VehicleInput landInput() {
        return this.input;
    }

    /**
     * Turns a gun that stands on the ground with A/D. A player gunner's client is authoritative for the vehicle's yaw
     * (vanilla sends it up in its vehicle-move packet), so the gun turns there and the server follows. Turned on the
     * server, it would be overwritten by the client's yaw every tick (found by MortarClientGameTest).
     */
    protected final void turnMountByKeys(float degreesPerTick) {
        Entity gunner = this.getControllingPassenger();
        VehicleInput input = this.landInput();
        if (!(gunner instanceof Player) || input == null || input.strafeAxis() == 0 || this.isWrecked()) {
            return;
        }
        boolean authoritative = this.level().isClientSide() ? this.isLocalInstanceAuthoritative() : !(gunner instanceof ServerPlayer);
        if (authoritative) {
            this.setYRot(Mth.wrapDegrees(this.getYRot() - input.strafeAxis() * degreesPerTick));
        }
    }

    private void tickServerMovement() {
        if (this.tickSpecialLandMovement(true)) {
            return;
        }
        EngineInfo engine = this.vehicleData().defaults().engine();
        if (this.vehicleData().defaults().vehicleType() == VehicleType.ARTILLERY) {
            this.tickArtilleryGravity();
            return;
        }
        if (this.isJet()) {
            this.jetFlight.tick(true);
            return;
        }
        if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER
                || this.vehicleData().defaults().vehicleType() == VehicleType.AIRCRAFT) {
            this.tickServerAirMovement(engine);
            this.tickEngineSound();
            return;
        }
        if (this.vehicleData().defaults().vehicleType() == VehicleType.BOAT) {
            this.tickBoatMovement(engine, true);
            this.tickEngineSound();
            return;
        }
        Vec3 velocity = this.getDeltaMovement();
        int forwardAxis = this.input.forwardAxis();
        int steeringAxis = this.steeringAxis();
        if (engine.steeringSpeed() > 0.0D) {
            this.tickServerSteeredLandMovement(engine, velocity, forwardAxis, steeringAxis);
            return;
        }
        boolean hasThrottle = this.hasEngineEnergy(engine, forwardAxis != 0 || steeringAxis != 0);
        this.tickBasicLandMovement(engine, velocity, forwardAxis, this.input.strafeAxis(), hasThrottle, true);
    }

    /**
     * Artillery has no drive, but it still has to stand on something: it falls straight down (never pushed sideways or
     * up) until it does. Without this a sentry deployed from its box hung in the air, as did a gun whose ground was dug
     * out from under it. A towing vehicle moves its gun itself (SupportVehicleEntity#tickTow).
     */
    private void tickArtilleryGravity() {
        if (this.isPassenger() || this.isNoGravity()) {
            this.setDeltaMovement(Vec3.ZERO);
            return;
        }
        if (this.releasedFromSling) {
            Vec3 velocity = this.getDeltaMovement().add(0.0D, -GRAVITY, 0.0D);
            this.moveGroundVehicle(new Vec3(velocity.x, Math.max(velocity.y, -3.92D), velocity.z));
            this.releasedFromSling = !this.onGround() && !this.verticalCollisionBelow;
            return;
        }
        double fall = Math.max(Math.min(0.0D, this.getDeltaMovement().y) - GRAVITY, -3.92D);
        this.moveGroundVehicle(new Vec3(0.0D, fall, 0.0D));
        this.setDeltaMovement(0.0D, this.getDeltaMovement().y, 0.0D);
    }

    private void tickBasicLandMovement(EngineInfo engine, Vec3 velocity, int forwardAxis, int strafeAxis, boolean hasThrottle, boolean engineSound) {
        boolean grounded = this.onGround();
        double mobility = this.mobilityMultiplier();

        if (hasThrottle && (forwardAxis != 0 || strafeAxis != 0)) {
            Vec3 forward = this.landDriveForward();
            Vec3 right = new Vec3(forward.z, 0.0D, -forward.x);
            Vec3 desired = forward.scale(forwardAxis).add(right.scale(strafeAxis * 0.55D));
            if (desired.lengthSqr() > 1.0E-4D) {
                desired = desired.normalize().scale(engine.acceleration() * mobility);
                velocity = velocity.add(desired.x, 0.0D, desired.z);
            }
        }

        double maxSpeed = (forwardAxis < 0 ? engine.maxReverseSpeed() : engine.maxForwardSpeed()) * mobility;
        Vec3 horizontal = new Vec3(velocity.x, 0.0D, velocity.z);
        if (horizontal.length() > maxSpeed) {
            horizontal = horizontal.normalize().scale(maxSpeed);
            velocity = new Vec3(horizontal.x, velocity.y, horizontal.z);
        }

        double friction = this.input.brake() ? 0.55D : engine.friction();
        if (grounded) {
            velocity = new Vec3(velocity.x * friction, velocity.y, velocity.z * friction);
        }
        if (!this.isNoGravity()) {
            velocity = velocity.add(0.0D, -GRAVITY, 0.0D);
        }

        this.moveGroundVehicle(velocity);
        if (engineSound) {
            this.tickEngineSound();
        }
    }

    private void tickClientPredictedLandMovement() {
        if (this.tickSpecialLandMovement(false)) {
            return;
        }
        if (this.vehicleData().defaults().vehicleType() != VehicleType.LAND) {
            return;
        }
        EngineInfo engine = this.vehicleData().defaults().engine();
        Vec3 velocity = this.getDeltaMovement();
        int forwardAxis = this.input.forwardAxis();
        int strafeAxis = this.input.strafeAxis();
        int steeringAxis = this.steeringAxis();
        if (engine.steeringSpeed() > 0.0D) {
            this.tickSteeredLandMovement(engine, velocity, forwardAxis, steeringAxis, false);
            return;
        }
        this.tickBasicLandMovement(engine, velocity, forwardAxis, strafeAxis, forwardAxis != 0 || strafeAxis != 0, false);
    }

    private void tickClientPredictedBoatMovement() {
        if (this.vehicleData().defaults().vehicleType() != VehicleType.BOAT) {
            return;
        }
        EngineInfo engine = this.vehicleData().defaults().engine();
        this.tickBoatMovement(engine, false);
    }

    private void tickClientPredictedHelicopterMovement() {
        if (this.vehicleData().defaults().vehicleType() != VehicleType.HELICOPTER) {
            return;
        }
        EngineInfo engine = this.vehicleData().defaults().engine();
        this.tickHelicopterMovement(engine, false);
    }

    private void tickBoatMovement(EngineInfo engine, boolean consumeEnergy) {
        var hull = this.vehicleData().boat();
        Vec3 velocity = this.getDeltaMovement();
        int forwardAxis = this.input.forwardAxis();
        int steeringAxis = this.steeringAxis();
        boolean waterContact = this.hasBoatWaterContact();
        boolean inWater = this.isBoatWaterborne(waterContact || this.hasBoatWaterBelow(BOAT_AFLOAT_PROBE_BELOW));
        double mobility = this.mobilityMultiplier();
        if (this.boatBeachingTicks > 0) {
            this.boatBeachingTicks--;
        }

        if (forwardAxis > 0) {
            this.enginePower = Math.min(this.enginePower + engine.acceleration(), 1.0D);
        } else if (forwardAxis < 0) {
            this.enginePower = Math.max(this.enginePower - engine.acceleration(), -1.0D);
        } else {
            this.enginePower *= inWater ? 0.985D : 0.94D;
        }
        if (this.input.brake()) {
            this.enginePower *= 0.72D;
        }
        if (steeringAxis != 0) {
            this.enginePower *= 0.992D;
        }

        if (consumeEnergy) {
            int cost = this.scaledEngineEnergyCost(engine, Math.abs(this.enginePower) > 1.0E-4D, Math.abs(this.enginePower));
            if (cost > 0 && !this.consumeEngineEnergyCost(cost)) {
                this.enginePower *= 0.9D;
            }
        }

        double steeringSpeed = (engine.steeringSpeed() > 0.0D ? engine.steeringSpeed() : 0.12D) * this.partAuthority(OBBInfo.Effect.STEER);
        if (steeringAxis != 0) {
            this.wheelSteering += steeringAxis * steeringSpeed;
        }
        this.wheelSteering *= inWater ? 0.84D : 0.72D;

        Vec3 horizontal = new Vec3(velocity.x, 0.0D, velocity.z);
        double horizontalSpeed = horizontal.length();
        if (Math.abs(this.wheelSteering) > 1.0E-4D) {
            // Ashore it pivots slowly on its keel.
            double yawDelta = Math.max(inWater ? 8.0D : 1.5D, horizontalSpeed * 16.0D) * this.wheelSteering * (this.enginePower >= 0.0D ? 1.0D : -0.7D);
            float previousYaw = this.getYRot();
            this.yRotO = previousYaw;
            this.setYRot(previousYaw + (float) yawDelta);
            this.updateVehicleBoundingBox();
        }

        float yaw = this.getYRot();
        double yawRadians = Math.toRadians(yaw);
        Vec3 forward = new Vec3(-Math.sin(yawRadians), 0.0D, Math.cos(yawRadians));
        double forwardSpeed = horizontal.dot(forward);
        // Once on the plane the hull stays there until it slows well below the speed that put it there.
        this.boatPlaning = inWater && hull.planes() && forwardSpeed > hull.planeSpeed() * (this.boatPlaning ? 0.85D : 1.0D);
        // Ashore the screw only crawls it along (as far ahead as astern: enough to back off a beach).
        double targetSpeed = (this.enginePower >= 0.0D || !inWater ? engine.maxForwardSpeed() : engine.maxReverseSpeed()) * mobility;
        double thrustScale = inWater ? hull.thrust() : 0.05D;
        velocity = velocity.add(forward.scale(thrustScale * targetSpeed * this.enginePower));

        horizontal = new Vec3(velocity.x, 0.0D, velocity.z);
        double maxSpeed = inWater ? (this.enginePower < 0.0D ? engine.maxReverseSpeed() : engine.maxForwardSpeed()) * mobility
                : engine.maxForwardSpeed() * mobility * BOAT_LAND_SPEED_SHARE;
        if (horizontal.length() > maxSpeed && this.boatBeachingTicks <= 0) {
            horizontal = horizontal.normalize().scale(maxSpeed);
            velocity = new Vec3(horizontal.x, velocity.y, horizontal.z);
        }
        if (inWater) {
            double vertical = waterContact ? Math.min(0.035D, velocity.y + 0.014D) : Math.max(-0.035D, velocity.y - 0.006D);
            double friction = this.boatPlaning ? hull.planedFriction() : hull.displacementFriction();
            if (friction <= 0.0D) {
                friction = engine.friction();
            }
            velocity = new Vec3(velocity.x * friction, vertical, velocity.z * friction);
            // The keel: most sideways slip is lost each tick, so the hull carves a turn instead of skidding.
            if (hull.keelGrip() > 0.0D) {
                Vec3 flat = new Vec3(velocity.x, 0.0D, velocity.z);
                Vec3 along = forward.scale(flat.dot(forward));
                Vec3 side = flat.subtract(along).scale(1.0D - hull.keelGrip());
                velocity = new Vec3(along.x + side.x, velocity.y, along.z + side.z);
            }
        } else {
            // A hull on the ground slides up the beach and scrapes to a stop over a few blocks (it stopped in two, a jolt).
            double scrape = this.onGround() ? 0.88D : 0.95D;
            velocity = velocity.add(0.0D, -GRAVITY, 0.0D).multiply(scrape, 0.98D, scrape);
        }
        velocity = this.limitBoatBowCollision(velocity, hull, inWater);
        if (this.boatBeachingTicks > 0 && this.getBoundingBox().minY < this.boatBeachTop) {
            // Vanilla only steps an entity that stands on ground, and a floating hull never does: the bow lifts itself
            // onto the shore while the run carries it forward.
            velocity = new Vec3(velocity.x, Math.min(0.16D, this.boatBeachTop - this.getBoundingBox().minY + 0.05D), velocity.z);
        }

        Vec3 before = this.position();
        this.setDeltaMovement(velocity);
        this.move(MoverType.SELF, this.getDeltaMovement());
        Vec3 moved = this.position().subtract(before);
        double nextY = inWater ? (waterContact ? Math.min(0.035D, moved.y + 0.004D) : Math.max(-0.035D, moved.y * 0.94D)) : moved.y * 0.98D;
        this.setDeltaMovement(moved.x * 0.985D, nextY, moved.z * 0.985D);
        if (moved.horizontalDistanceSqr() > 1.0E-7D || Math.abs(moved.y) > 1.0E-7D) {
            this.hurtMarked = true;
            this.needsSync = true;
        }
    }

    /** Whether the hull is on the plane (the server's and the driver's view of it). */
    public boolean isBoatPlaning() {
        return this.boatPlaning;
    }

    private boolean isBoatWaterborne(boolean waterContact) {
        if (waterContact) {
            this.boatWaterborneTicks = BOAT_WATERBORNE_MEMORY_TICKS;
            return true;
        }
        if (this.boatWaterborneTicks > 0) {
            this.boatWaterborneTicks--;
            return true;
        }
        return false;
    }

    private boolean hasBoatWaterContact() {
        double draft = this.vehicleData().boat().draft();
        if (Double.isNaN(draft)) {
            if (this.isInWater() || this.isUnderWater()) {
                return true;
            }
            return this.hasBoatWaterBelow(BOAT_WATER_PROBE_BELOW);
        }
        return this.waterAbove(this.getBoundingBox().minY + draft);
    }

    /**
     * Whether the water surface under the hull stands at or above this height (the hull's waterline): buoyancy lifts
     * the hull until its waterline sits at the surface, so a hull with a "draft" floats as deep as it is drawn.
     */
    private boolean waterAbove(double waterline) {
        AABB box = this.getBoundingBox();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        double[] xs = {box.minX + 0.3D, (box.minX + box.maxX) * 0.5D, box.maxX - 0.3D};
        double[] zs = {box.minZ + 0.3D, (box.minZ + box.maxZ) * 0.5D, box.maxZ - 0.3D};
        int y0 = Mth.floor(waterline) - 1;
        for (double x : xs) {
            for (double z : zs) {
                for (int y = y0; y <= y0 + 2; y++) {
                    cursor.set(x, y, z);
                    var fluid = this.level().getFluidState(cursor);
                    if (fluid.is(FluidTags.WATER) && y + fluid.getHeight(this.level(), cursor) >= waterline) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether water lies under the hull within this depth below its keel. */
    private boolean hasBoatWaterBelow(double depth) {
        AABB box = this.getBoundingBox();
        int minX = Mth.floor(box.minX + 1.0E-4D);
        int maxX = Mth.floor(box.maxX - 1.0E-4D);
        int minY = Mth.floor(box.minY - depth);
        int maxY = Mth.floor(Math.min(box.minY + BOAT_WATER_PROBE_ABOVE, box.maxY));
        int minZ = Mth.floor(box.minZ + 1.0E-4D);
        int maxZ = Mth.floor(box.maxZ - 1.0E-4D);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (this.level().getFluidState(cursor.set(x, y, z)).is(FluidTags.WATER)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * The bow meeting a block: run fast at a low shore (a beach no higher than the hull's "beach_step"), the hull climbs
     * onto it and grounds; anything else stops it dead instead of grinding into the bank.
     */
    private Vec3 limitBoatBowCollision(Vec3 velocity, ttv.migami.jeg.vehicle.data.subdata.BoatInfo hull, boolean inWater) {
        if (!hull.probesBow() || this.boatBeachingTicks > 0) {
            return velocity;
        }
        Vec3 horizontal = new Vec3(velocity.x, 0.0D, velocity.z);
        if (horizontal.lengthSqr() < 1.0E-7D) {
            return velocity;
        }
        double shore = this.boatBowObstacle(horizontal, hull);
        if (Double.isNaN(shore)) {
            return velocity;
        }
        // The shore's height above the waterline (the keel sits a draft below it).
        double aboveWater = shore - (Double.isNaN(hull.draft()) ? 0.0D : Math.max(0.0D, hull.draft()));
        if (inWater && hull.beaches() && horizontal.length() >= hull.beachSpeed() && aboveWater <= hull.beachStep()) {
            this.boatBeachingTicks = BOAT_BEACHING_TICKS;
            this.boatBeachTop = this.getBoundingBox().minY + shore;
            return velocity;
        }
        // Too high to climb: it runs up against the bank and loses its way over a couple of ticks rather than stopping
        // dead in one (the speedboat "glitched out" at the shore: the user's review, 2026-11-18).
        this.enginePower *= 0.6D;
        this.wheelSteering *= 0.7D;
        return new Vec3(velocity.x * 0.3D, velocity.y, velocity.z * 0.3D);
    }

    /**
     * How high the solid ground ahead of the bow rises above the keel (blocks), or NaN when the way is clear. Looked for
     * across the bow at the hull's two probe heights; the height is the tallest column met.
     */
    private double boatBowObstacle(Vec3 horizontal, ttv.migami.jeg.vehicle.data.subdata.BoatInfo hull) {
        Vec3 direction = horizontal.normalize();
        Vec3 side = new Vec3(direction.z, 0.0D, -direction.x);
        AABB box = this.getBoundingBox();
        // From the front of the box the hull collides with blocks by (a bow gun overhanging the stem included), so the
        // shore is seen before that box meets it.
        BlockCollisionBounds bounds = this.blockCollisionBounds();
        double front = bounds != null ? bounds.centerZ() + bounds.halfLength()
                : Math.max(this.getBbWidth() * 0.5D, this.getBbWidth() * this.collisionLengthScale() * 0.5D);
        double distance = front + horizontal.length() + hull.bowProbeDistance();
        Vec3 bowCenter = this.position().add(direction.scale(distance));
        double[] sideOffsets = {-hull.bowProbeHalfWidth(), 0.0D, hull.bowProbeHalfWidth()};
        double[] yOffsets = {hull.bowProbeLowY(), hull.bowProbeHighY()};
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        double highest = Double.NaN;
        for (double sideOffset : sideOffsets) {
            Vec3 sample = bowCenter.add(side.scale(sideOffset));
            boolean blocked = false;
            for (double yOffset : yOffsets) {
                cursor.set(sample.x, box.minY + yOffset, sample.z);
                if (!this.level().getBlockState(cursor).getCollisionShape(this.level(), cursor).isEmpty()) {
                    blocked = true;
                    break;
                }
            }
            if (!blocked) {
                continue;
            }
            // The top of this column of ground: the first open space above the keel's level.
            int x = Mth.floor(sample.x);
            int z = Mth.floor(sample.z);
            double top = box.minY;
            for (int y = Mth.floor(box.minY); y <= Mth.floor(box.minY) + 4; y++) {
                cursor.set(x, y, z);
                var shape = this.level().getBlockState(cursor).getCollisionShape(this.level(), cursor);
                if (shape.isEmpty()) {
                    break;
                }
                top = y + shape.max(net.minecraft.core.Direction.Axis.Y);
            }
            double rise = top - box.minY;
            highest = Double.isNaN(highest) ? rise : Math.max(highest, rise);
        }
        return highest;
    }

    boolean hasEngineEnergy(EngineInfo engine, boolean active) {
        int cost = this.scaledEngineEnergyCost(engine, active, 1.0D);
        return cost <= 0 || this.vehicleEnergy() >= cost;
    }

    private boolean consumeEngineEnergy(EngineInfo engine, boolean active) {
        return this.consumeEngineEnergyCost(this.scaledEngineEnergyCost(engine, active, 1.0D));
    }

    int scaledEngineEnergyCost(EngineInfo engine, boolean active, double scale) {
        if (!active || engine.energyCostRate() <= 0 || this.maxVehicleEnergy() <= 0) {
            return 0;
        }
        double scaledCost = engine.energyCostRate() * Math.max(0.0D, scale);
        return Math.max(1, (int) Math.ceil(scaledCost));
    }

    boolean consumeEngineEnergyCost(int cost) {
        if (cost <= 0) {
            return true;
        }
        int current = this.vehicleEnergy();
        if (current <= 0) {
            return false;
        }
        if (current < cost) {
            this.consumeEnergy(current);
            return false;
        }
        return this.consumeEnergy(cost);
    }

    private void tickServerSteeredLandMovement(EngineInfo engine, Vec3 velocity, int forwardAxis, int steeringAxis) {
        this.tickSteeredLandMovement(engine, velocity, forwardAxis, steeringAxis, true);
    }

    private void tickSteeredLandMovement(EngineInfo engine, Vec3 velocity, int forwardAxis, int steeringAxis, boolean engineSound) {
        double mobility = this.mobilityMultiplier();
        Vec3 forward = this.landDriveForward();
        // Weight (inertia(), from "mass"): a heavy hull takes longer to wind up, to stop and to start a turn.
        double inertia = this.driveInertia();
        double acceleration = engine.acceleration() * inertia;

        Vec3 horizontal = new Vec3(velocity.x, 0.0D, velocity.z);
        double horizontalSpeed = horizontal.length();
        // The speed along the hull as the tick starts, before the drive pushes: what "brake" and "coast" cap the loss from.
        double alongStart = velocity.x * forward.x + velocity.z * forward.z;
        boolean startupHold = this.groundStartupHolding();
        int driveAxis = startupHold ? 0 : forwardAxis;
        if (startupHold) {
            this.enginePower = 0.0D;
        } else if (driveAxis > 0) {
            this.enginePower = Math.min(this.enginePower + (this.enginePower < 0.0D ? acceleration * 2.0D : acceleration), 1.0D);
        } else if (driveAxis < 0) {
            this.enginePower = Math.max(this.enginePower - (this.enginePower > 0.0D ? acceleration * 2.0D : acceleration), -1.0D);
        } else {
            this.enginePower *= 0.97D;
        }
        if (this.input.brake()) {
            this.enginePower *= 0.6D;
        }
        if (steeringAxis != 0) {
            this.enginePower *= 0.98D;
        }
        if (engineSound) {
            double along = velocity.x * forward.x + velocity.z * forward.z;
            boolean braking = this.getControllingPassenger() != null
                    && (this.input.brake() || (horizontalSpeed > 0.08D && forwardAxis != 0 && Math.signum(forwardAxis) != Math.signum(along)));
            if (this.entityData.get(DATA_DRIVER_BRAKING) != braking) {
                this.entityData.set(DATA_DRIVER_BRAKING, braking);
            }
        }

        if (engineSound) {
            int cost = this.scaledEngineEnergyCost(engine, Math.abs(this.enginePower) > 1.0E-4D, Math.abs(this.enginePower));
            if (cost > 0 && !this.consumeEngineEnergyCost(cost)) {
                this.enginePower *= 0.95D;
            }
        }

        if (steeringAxis != 0) {
            this.wheelSteering += steeringAxis * engine.steeringSpeed() * Math.sqrt(inertia) * this.partAuthority(OBBInfo.Effect.STEER);
        }
        float pull = this.partPull();
        if (pull != 0F && horizontalSpeed > 0.02D) {
            // Fades in with speed so a parked or pivoting hull doesn't creep round on its own.
            double drift = pull * PART_PULL_STEER * Math.min(1.0D, horizontalSpeed / 0.15D);
            // Both outpost and roaming drivers plan in hull space. Counter-steer within the remaining
            // steering range, including while reversing, without changing the player's input.
            double correction = 0;
            if (this.getControllingPassenger() instanceof net.minecraft.world.entity.Mob) {
                double lock = this.partAuthority(OBBInfo.Effect.STEER);
                double command = steeringAxis * lock;
                correction = Mth.clamp(command - drift, -lock, lock) - command;
            }
            this.wheelSteering += (drift + correction) * engine.steeringSpeed() * Math.sqrt(inertia);
        }
        this.wheelSteering *= Math.max(0.78D - 0.25D * horizontalSpeed, 0.1D);

        if (Math.abs(this.wheelSteering) > 1.0E-4D) {
            float previousYaw = this.getYRot();
            double turnRate = Math.max(12.0D * horizontalSpeed, 0.0D);
            double turnDirection = this.enginePower > 0.0D ? 1.0D : -1.0D;
            if (engine.type() == EngineType.TRACK && turnRate < TRACK_PIVOT_TURN_RATE) {
                // Tracks counter-rotate, so tracked vehicles can pivot on the spot instead of needing speed to steer.
                turnRate = TRACK_PIVOT_TURN_RATE;
                if (Math.abs(this.enginePower) < TRACK_PIVOT_POWER_THRESHOLD) {
                    turnDirection = 1.0D;
                }
            }
            double yawDelta = turnRate * this.wheelSteering * turnDirection;
            yawDelta = this.tyreLimitedYaw(yawDelta, velocity);
            if (this.setVehicleYawIfUnblocked(previousYaw + (float) yawDelta)) {
                this.yRotO = previousYaw;
            } else {
                this.enginePower *= 0.75D;
                this.wheelSteering *= 0.35D;
            }
        }

        // Swimming (the BMP-2, LAV-150): slow, still steered by the tracks or wheels, floating at its waterline.
        var amphibious = this.vehicleData().amphibious();
        boolean afloat = this.amphibiousAfloat();
        double forwardTop = afloat ? amphibious.maxSpeed() : engine.maxForwardSpeed();
        double reverseTop = afloat ? amphibious.maxSpeed() * 0.5D : engine.maxReverseSpeed();
        double targetSpeed = (this.enginePower > 0.0D ? forwardTop : reverseTop) * mobility;
        // Ground friction keeps f of the speed each tick; a heavy hull keeps more (it coasts) and is pushed less, scaled so
        // it levels off at the same top speed: thrust 0.15 x inertia x f / f', friction f' = 1 - (1 - f) x inertia.
        double groundFriction = 1.0D - (1.0D - engine.friction()) * inertia;
        double thrust = afloat ? 0.15D : 0.15D * inertia * engine.friction() / groundFriction;
        boolean tyres = this.vehicleData().handling().tyres() && engine.type() == EngineType.WHEEL;
        if (tyres && !afloat && !Double.isNaN(this.vehicleData().handling().coast()) && driveAxis != 0
                && Math.signum(driveAxis) == Math.signum(alongStart)) {
            // Back on the throttle while still rolling ("coast" lets a truck run on with the power off): the engine takes
            // the truck up at the speed it carries instead of winding up from nothing under it. The speed the drive holds
            // is linear in the power: power x 0.15 x inertia x f x top / (1 - f').
            double top = (driveAxis > 0 ? forwardTop : reverseTop) * mobility;
            double perPower = 0.15D * inertia * engine.friction() * top / Math.max(1.0E-4D, 1.0D - groundFriction);
            double hold = Math.min(1.0D, Math.abs(alongStart) / Math.max(1.0E-4D, perPower));
            if (Math.abs(this.enginePower) < hold) {
                this.enginePower = Math.signum(driveAxis) * hold;
                targetSpeed = top;
            }
        }
        velocity = velocity.add(forward.scale(thrust * targetSpeed * this.enginePower));
        horizontal = new Vec3(velocity.x, 0.0D, velocity.z);
        horizontalSpeed = horizontal.length();

        double maxSpeed = (this.enginePower < 0.0D ? reverseTop : forwardTop) * mobility;
        if (horizontalSpeed > maxSpeed) {
            horizontal = horizontal.normalize().scale(maxSpeed);
            velocity = new Vec3(horizontal.x, velocity.y, horizontal.z);
        }

        double friction = this.input.brake() ? 1.0D - 0.45D * inertia : groundFriction;
        if (this.onGround() && !afloat && tyres) {
            // Weight along the road ("brake", "coast"): the speed lost a tick is capped, braking or against the throttle
            // by the brakes, otherwise by the drag (rolling free, or on a throttle that holds less than it carries).
            var handling = this.vehicleData().handling();
            boolean stopping = this.input.brake() || forwardAxis != 0 && Math.signum(forwardAxis) != Math.signum(alongStart);
            double cap = stopping ? handling.brake() : handling.coast();
            velocity = this.tyreGrip(velocity, friction, alongStart, Double.isNaN(cap) ? Double.POSITIVE_INFINITY : cap);
        } else if (this.onGround() && !afloat) {
            velocity = new Vec3(velocity.x * friction, velocity.y, velocity.z * friction);
        }
        if (afloat) {
            // Buoyancy holds the waterline at the surface; water drag slows it, more so across the hull than along it.
            boolean deep = this.waterAbove(this.getBoundingBox().minY + amphibious.waterline());
            double vy = Mth.clamp(velocity.y * 0.8D + (deep ? 0.03D : -0.02D), -0.12D, 0.12D);
            if (this.horizontalCollision && Math.abs(this.enginePower) > 0.1D) {
                // The bow against a bank or the shelving bottom: the tracks bite and haul the hull up it. (Afloat it isn't
                // on the ground, so the vanilla step-up never lifts it.)
                vy = Math.max(vy, 0.22D);
            }
            Vec3 along = forward.scale(velocity.x * forward.x + velocity.z * forward.z);
            Vec3 across = new Vec3(velocity.x - along.x, 0.0D, velocity.z - along.z);
            velocity = new Vec3(along.x * 0.96D + across.x * 0.7D, vy, along.z * 0.96D + across.z * 0.7D);
        } else if (!this.isNoGravity()) {
            velocity = velocity.add(0.0D, -GRAVITY, 0.0D);
        }

        this.moveGroundVehicle(velocity);
        if (engineSound) {
            this.tickEngineSound();
        }
    }

    /**
     * The tyres' limit on a turn ("handling"; HandlingInfo): the yaw the driver asks for, cut to what the tyres can
     * bend the path by at this speed plus the {@code oversteer} share of the rest (the tail stepping out), and none
     * that would swing the hull past {@code max_slip} from where it is going. Unchanged without the tyre model, on
     * tracks, afloat or in the air.
     */
    private double tyreLimitedYaw(double yawDelta, Vec3 velocity) {
        var handling = this.vehicleData().handling();
        if (!handling.tyres() || this.vehicleData().defaults().engine().type() != EngineType.WHEEL || !this.onGround()
                || this.amphibiousAfloat() || yawDelta == 0.0D) {
            return yawDelta;
        }
        double speed = Math.hypot(velocity.x, velocity.z);
        if (speed < 1.0E-3D) {
            return yawDelta;
        }
        double grip = this.tyreGripNow(handling);
        double asked = Math.toRadians(Math.abs(yawDelta));
        double held = grip / speed;
        double oversteer = handling.oversteer() * (this.input.brake() ? 1.6D : 1.0D);
        double turned = asked <= held ? asked : held + (asked - held) * Math.min(1.0D, oversteer);
        // Already sliding as far as it goes: no further yaw that would widen the slip.
        double result = Math.signum(yawDelta) * Math.toDegrees(turned);
        double slipNow = slipAngle(this.landDriveForward(), velocity);
        double slipThen = slipAngle(this.horizontalDirection(this.getYRot() + (float) result), velocity);
        if (slipThen > slipNow && slipThen >= handling.maxSlip()) {
            result = Math.signum(yawDelta) * Math.toDegrees(Math.min(turned, held));
        }
        return result;
    }

    /** Degrees between where the hull points and where it is going (0 to 180). */
    private static double slipAngle(Vec3 heading, Vec3 velocity) {
        double cross = heading.x * velocity.z - heading.z * velocity.x;
        return Math.toDegrees(Math.atan2(Math.abs(cross), heading.x * velocity.x + heading.z * velocity.z));
    }

    /** The tyres' grip now: cut while braking (locked or nearly locked wheels slide). */
    private double tyreGripNow(ttv.migami.jeg.vehicle.data.subdata.HandlingInfo handling) {
        return handling.grip() * this.mobilityMultiplier() * (this.input.brake() ? handling.brakeGrip() : 1.0D);
    }

    /**
     * Tyres on the ground: rolling drag ({@code friction}) along the hull, and up to the grip of sideways speed cancelled
     * each tick; the rest slides on, scrubbing speed. The slide is read client side from the motion (VehicleFeel).
     */
    private Vec3 tyreGrip(Vec3 velocity, double friction, double alongStart, double maxLoss) {
        var handling = this.vehicleData().handling();
        Vec3 heading = this.landDriveForward();
        double along = velocity.x * heading.x + velocity.z * heading.z;
        double sideX = velocity.x - heading.x * along;
        double sideZ = velocity.z - heading.z * along;
        double side = Math.hypot(sideX, sideZ);
        double grip = this.tyreGripNow(handling);
        double keep = side > grip ? (side - grip) / side : 0.0D;
        double sliding = Math.max(0.0D, side - grip);
        // Rolling resistance and the brakes, no more than maxLoss a tick; then a slide scrubs speed, about 5 % a tick in a
        // full broadside.
        // The floor is measured from the speed the tick started with, so the drive's push can't carry it upward; that
        // speed had already lost GROUND_KEEP's 2 % after the last move, which counts toward this tick's loss.
        double rolled = along * friction;
        double floor = Math.abs(alongStart) / GROUND_KEEP - maxLoss;
        if (floor > 0.0D && rolled * Math.signum(alongStart) < floor) {
            rolled = Math.signum(alongStart) * floor;
        }
        along = rolled * (1.0D - Math.min(0.06D, sliding * 0.25D));
        // The sliding part loses a little to the tyres' scrub too.
        keep *= 0.97D;
        return new Vec3(heading.x * along + sideX * keep, velocity.y, heading.z * along + sideZ * keep);
    }

    /** The share of its motion a ground vehicle keeps from one tick to the next after it moves (moveGroundVehicle). */
    private static final double GROUND_KEEP = 0.98D;

    protected void moveGroundVehicle(Vec3 velocity) {
        Vec3 before = this.position();
        this.setDeltaMovement(velocity);
        this.move(MoverType.SELF, this.getDeltaMovement());
        Vec3 moved = this.position().subtract(before);
        if (moved.horizontalDistanceSqr() < 1.0E-7D && new Vec3(velocity.x, 0.0D, velocity.z).lengthSqr() > 1.0E-7D) {
            velocity = new Vec3(0.0D, velocity.y, 0.0D);
            this.enginePower *= 0.35D;
            this.wheelSteering *= 0.5D;
        }
        boolean unmannedLandVehicle = this.vehicleData().defaults().vehicleType() == VehicleType.LAND && this.getControllingPassenger() == null;
        double nextY = velocity.y;
        if (unmannedLandVehicle && !this.onGround() && !this.verticalCollisionBelow) {
            nextY = Math.min(nextY, moved.y - GRAVITY);
        }
        if (this.onGround() || this.verticalCollisionBelow) {
            nextY = moved.y > 0.0D ? Math.min(moved.y * 0.2D, 0.08D) : 0.0D;
            if (unmannedLandVehicle) {
                nextY = Math.min(0.0D, nextY);
            }
        } else if (this.verticalCollision && nextY > 0.0D) {
            nextY = 0.0D;
        }
        this.setDeltaMovement(moved.x * GROUND_KEEP, nextY * GROUND_KEEP, moved.z * GROUND_KEEP);
        if (moved.horizontalDistanceSqr() > 1.0E-7D || Math.abs(moved.y) > 1.0E-7D) {
            this.hurtMarked = true;
            this.needsSync = true;
        }
    }

    private Vec3 landDriveForward() {
        return this.horizontalDirection(this.getYRot());
    }

    private Vec3 helicopterLiftVector(double strength) {
        return this.rotateLocalDirectionWithPose(0.0D, strength, 0.0D, 1.0F);
    }

    double helicopterAltitudeFromGround() {
        return altitudeProbe(HELICOPTER_GROUND_PROBE_DISTANCE);
    }

    double altitudeProbe(double distance) {
        Vec3 start = this.position();
        Vec3 end = start.add(0.0D, -distance, 0.0D);
        HitResult hit = this.level().clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        if (hit.getType() == HitResult.Type.MISS) {
            return distance;
        }
        return Math.max(0.0D, start.y - hit.getLocation().y);
    }

    public double rotateOffsetHeight() {
        return this.vehicleData().defaults().turret().renderPivotY();
    }

    private int steeringAxis() {
        return (this.input.right() ? 1 : 0) - (this.input.left() ? 1 : 0);
    }

    boolean hasPlayerPassenger() {
        for (Entity passenger : this.getPassengers()) {
            if (passenger instanceof Player) {
                return true;
            }
        }
        return this.hasCrewOffSeats();
    }

    /**
     * People aboard who sit in no seat (standing in a walk-in cabin). They count as crew aboard: with the pilot's seat
     * empty the helicopter's autopilot holds its hover for them rather than letting it fall. Known on both sides.
     */
    protected boolean hasCrewOffSeats() {
        return false;
    }

    /**
     * Whether a pilot leaving the seat in flight leaves the engines running (for the crew still aboard, whom
     * {@link #hasCrewOffSeats} then keeps in the autopilot's hover; with nobody aboard the usual shutdown follows).
     */
    protected boolean holdsHoverWhenPilotLeaves() {
        return false;
    }

    /**
     * Whether, running in the air with nobody aboard, it lands itself (its autopilot's descent, the landing assist near the
     * ground) and then winds down, rather than shutting down where it is and falling.
     */
    protected boolean autolandsUnattended() {
        return false;
    }

    /**
     * Server: sends the helicopter's startup state again though it hasn't changed. A client that was flying it wrote
     * its own copy while predicting, and with the pilot's seat empty nothing sends the server's again (only changes
     * are sent), so that client would hear the engines stopped while the autopilot holds the hover.
     */
    protected void resendHelicopterStartup() {
        this.entityData.set(DATA_HELICOPTER_STARTUP, this.entityData.get(DATA_HELICOPTER_STARTUP), true);
    }

    private Vec3 horizontalDirection(float yaw) {
        double yawRadians = Math.toRadians(yaw);
        return new Vec3(-Math.sin(yawRadians), 0.0D, Math.cos(yawRadians));
    }

    private void tickEngineSound() {
        // Helicopters and jets use one positional client sound per engine, including startup and Doppler pitch, and
        // the ground vehicles with a sound profile are heard through GroundVehicleAudio the same way.
        if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER || this.isJet() || this.groundSounds() != null) {
            return;
        }
        if (this.tickCount % 20 != 0) {
            return;
        }
        SoundEvent sound = VehicleSoundHelper.engineSound(this);
        if (sound == null) {
            return;
        }
        VehicleType type = this.vehicleData().defaults().vehicleType();
        EngineInfo engine = this.vehicleData().defaults().engine();
        Vec3 movement = this.getDeltaMovement();
        boolean inputActive = this.input.forwardAxis() != 0 || this.input.strafeAxis() != 0 || this.input.verticalAxis() != 0;
        boolean active = inputActive && this.hasEngineEnergy(engine, true);
        if (!active) {
            active = switch (type) {
                case LAND, BOAT -> movement.x * movement.x + movement.z * movement.z > 0.0025D;
                // A steady hover has no movement, so keep the engine audible while the rotor is powered in the air.
                case HELICOPTER -> movement.lengthSqr() > 0.0025D || (!this.onGround() && (movement.y < -1.0E-4D || this.propellerSpeed() > HELICOPTER_DESCENT_ROTOR_SPEED));
                case AIRCRAFT -> movement.lengthSqr() > 0.0025D;
                case ARTILLERY -> false;
            };
        }
        if (!active) {
            return;
        }
        this.level().playSound(null, this, sound, SoundSource.AMBIENT, Math.max(0.1F, this.vehicleData().defaults().engine().engineSoundVolume()), 1.0F);
    }

    private void tickServerAirMovement(EngineInfo engine) {
        if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER) {
            this.tickServerHelicopterMovement(engine);
            return;
        }
        Vec3 velocity = this.getDeltaMovement();
        int forwardAxis = this.input.forwardAxis();
        int strafeAxis = this.input.strafeAxis();
        int verticalAxis = this.input.verticalAxis();
        boolean inputActive = forwardAxis != 0 || strafeAxis != 0 || verticalAxis != 0;
        boolean energyEmpty = this.maxVehicleEnergy() > 0 && this.vehicleEnergy() <= 0;
        boolean forcedDescent = !this.onGround() && (this.getControllingPassenger() == null || energyEmpty || this.isLowHealthDecayActive());
        boolean hasThrottle = !forcedDescent && this.consumeEngineEnergy(engine, inputActive);
        if (forcedDescent) {
            forwardAxis = 0;
            strafeAxis = 0;
            verticalAxis = 0;
        }
        double mobility = this.mobilityMultiplier();
        double verticalSpeedBeforeForces = velocity.y;

        float yaw = this.getYRot();
        double yawRadians = Math.toRadians(yaw);
        Vec3 forward = new Vec3(-Math.sin(yawRadians), 0.0D, Math.cos(yawRadians));
        Vec3 right = new Vec3(forward.z, 0.0D, -forward.x);
        Vec3 desired = forward.scale(forwardAxis).add(right.scale(strafeAxis * 0.65D)).add(0.0D, verticalAxis * 0.8D, 0.0D);
        if (hasThrottle && desired.lengthSqr() > 1.0E-4D) {
            velocity = velocity.add(desired.normalize().scale(engine.acceleration() * mobility));
        }

        double maxSpeed = engine.maxForwardSpeed() * mobility;
        if (!forcedDescent && velocity.length() > maxSpeed) {
            velocity = velocity.normalize().scale(maxSpeed);
        }
        double drag = this.input.brake() ? 0.82D : 0.94D;
        velocity = velocity.multiply(drag, 0.90D, drag);
        if (verticalAxis == 0) {
            velocity = velocity.add(0.0D, -AIRCRAFT_IDLE_DESCENT_ACCELERATION, 0.0D);
        }
        if (forcedDescent) {
            double descentTarget = Math.max(verticalSpeedBeforeForces - AIRCRAFT_FORCED_DESCENT_ACCELERATION, -AIRCRAFT_MAX_DESCENT_SPEED);
            velocity = new Vec3(velocity.x, Math.min(velocity.y, descentTarget), velocity.z);
        }

        this.setDeltaMovement(velocity);
        this.move(MoverType.SELF, this.getDeltaMovement());
    }

    private void tickServerHelicopterMovement(EngineInfo engine) {
        Entity controller = this.getControllingPassenger();
        UUID pilotId = controller instanceof Player player ? player.getUUID() : null;
        ServerPlayer takeoverPilot = null;
        if (pilotId != null && !pilotId.equals(this.helicopterPilotId) && controller instanceof ServerPlayer pilot) {
            // A player takes the controls (from nobody, an AI or another player): the new pilot's client starts its flight
            // state afresh, so the server starts this one afresh, from the same values, and sends them as one takeover
            // state. Otherwise the two fly different aircraft from here on, and the client is pulled back every sync.
            this.seedHelicopterAttitude(this.getXRot(), this.roll());
            takeoverPilot = pilot;
        }
        this.helicopterPilotId = pilotId;
        this.tickHelicopterMovement(engine, true);
        if (takeoverPilot != null) {
            // After this tick's movement: the client applies it at the start of its next tick, then flies that tick itself,
            // so it lands where the server's flight is (sent before the move it was always a tick behind).
            // The two seeds differ by that one tick: the server seeded its attitude from the pitch and roll before this
            // move, the client seeds its own from the values after it, so the hidden spring and lift state is one tick
            // apart. Measured (HelicopterReboardClientGameTest): position within 0.005 block, no corrections; it does not matter.
            NetworkHandler.broadcastTakeoverVehicleState(this, takeoverPilot);
        }
    }

    private void tickHelicopterMovement(EngineInfo engine, boolean consumeEnergy) {
        // With someone aboard but the pilot's seat empty (the pilot moved to the guns) the autopilot holds height and heading,
        // and lets any speed bleed off into a hover. Abandoned, or with the power gone, it still comes down.
        boolean crewAboard = this.hasPlayerPassenger();
        // Left with nobody aboard at all (the last one jumped, logged off, or the world loaded without them), one that
        // lands itself (autolandsUnattended) comes down at its commanded descent and sets itself down, then winds down.
        boolean autoland = this.getControllingPassenger() == null && !crewAboard && this.autolandsUnattended() && !this.onGround()
                && this.engineStartOver && !this.isLowHealthDecayActive();
        boolean autopilot = this.getControllingPassenger() == null && (crewAboard || autoland) && !this.onGround()
                && this.engineStartOver && !this.isLowHealthDecayActive();
        if (autopilot) {
            this.input = VehicleInput.EMPTY;
            // No pilot's mouse to aim from: the aim eases back to level (heliShownAim follows it).
            this.pilotAimPitch = 0.0F;
        }
        // Anything outside pulling on the airframe (a load on a sling: ChinookSling#pull) acts before the controls answer.
        this.heliExternalPull = this.externalAcceleration();
        Vec3 velocity = this.getDeltaMovement().add(this.heliExternalPull);
        if (this.onGround() && velocity.y < 0.0D) {
            // Resting on the ground the hull is not falling. Gravity used to pile up here to full descent speed while the
            // rotor spun up, so the first moment of lift-off "landed" again at that speed: over a third of the AH-6's health
            // gone, and a share of it leaked to the passengers.
            velocity = new Vec3(velocity.x, 0.0D, velocity.z);
        }
        Vec3 velocityAtTickStart = velocity;
        double verticalSpeedBeforeDrag = velocity.y;
        int forwardAxis = this.input.forwardAxis();
        int verticalAxis = this.input.verticalAxis();
        boolean playerPilot = this.getControllingPassenger() instanceof Player;
        // Player pilots fly forward with W, so only the ascend key climbs; AI pilots keep forward-as-collective.
        boolean up = verticalAxis > 0 || (!playerPilot && forwardAxis > 0);
        boolean down = verticalAxis < 0 || autoland;
        boolean back = forwardAxis < 0 || this.input.brake();
        double mobility = this.mobilityMultiplier();
        LivingEntity pilot = this.getControllingPassenger();
        float currentRotorSpeed = this.propellerSpeed();
        double powerAdd = engine.increment();
        double powerReduce = engine.decrement();
        double pitchSpeed = engine.pitchSpeed();
        double yawSpeed = engine.yawSpeed() * this.partAuthority(OBBInfo.Effect.YAW);
        double rollSpeed = engine.rollSpeed();
        double liftSpeed = engine.liftSpeed() * this.partAuthority(OBBInfo.Effect.LIFT);
        boolean engineEnergyActive = up || down || back || this.engineStart || this.engineStartOver || Math.abs(this.enginePower) > 1.0E-4D;
        double helicopterEnergyScale = Math.max(8.3333D * Math.abs(this.enginePower), engineEnergyActive ? 1.0E-4D : 0.0D);
        // Prediction checks the same fuel state as the server; only the server spends it.
        boolean hasEnergy = this.hasEngineEnergy(engine, engineEnergyActive);
        boolean hasPlayerPassenger = this.hasPlayerPassenger();
        double altitude = this.helicopterAltitudeFromGround();
        double ceiling = this.level().getMaxY() + HELICOPTER_CEILING_ABOVE_WORLD;
        double altitudeLimitFactor = Mth.clamp((ceiling - this.getY()) / HELICOPTER_ALTITUDE_SOFT_ZONE, 0.0D, 1.0D);
        boolean altitudeLimited = altitudeLimitFactor <= 0.0D;
        boolean lowHealthDescent = this.isLowHealthDecayActive();
        boolean forcedDescent = !this.onGround() && ((pilot == null && !autopilot) || !hasEnergy || lowHealthDescent);
        boolean rotorIdleLocked = this.onGround() && pilot == null && currentRotorSpeed <= 0.0005F;
        if (rotorIdleLocked) {
            up = false;
            down = false;
            back = false;
            this.enginePower = 0.0D;
            this.engineStart = false;
            this.engineStartOver = false;
            this.holdTick = 0;
            this.holdPowerTick = 0;
        }
        if (!hasEnergy) {
            up = false;
            down = false;
            back = false;
            if (this.onGround()) {
                this.enginePower = 0.0D;
                this.engineStart = false;
                this.engineStartOver = false;
            }
        }
        if (altitudeLimited) {
            up = false;
        }
        // Hot restart: a pilot taking the controls of a helicopter that is airborne (jumped out and climbed back in, or a
        // world loaded mid-flight), or still has its rotor turning on the ground, picks the engine straight back up rather
        // than sitting through a cold start while it falls. A stopped rotor on the ground still needs the full start, and a
        // cold start under way (its rotor winding up) is not cut short.
        if (pilot != null && !this.engineStartOver && hasEnergy && !lowHealthDescent
                && this.vehicleHealth() > 0.1F * this.maxVehicleHealth()
                && ((!this.onGround() && altitude > HELICOPTER_HOT_RESTART_ALTITUDE)
                        || (up && !this.engineStart && currentRotorSpeed >= HELICOPTER_HOT_RESTART_ROTOR_SPEED))) {
            this.engineStart = true;
            this.engineStartOver = true;
            this.entityData.set(DATA_HELICOPTER_STARTUP, this.helicopterStartupTicks());
            this.enginePower = Math.max(this.enginePower, HELICOPTER_HOVER_POWER);
        }
        boolean playerVerticalControl = (playerPilot || autopilot)
                && hasEnergy
                && !lowHealthDescent
                && !forcedDescent
                && this.engineStartOver
                && this.vehicleHealth() > 0.1F * this.maxVehicleHealth()
                && (!this.onGround() || up);
        double verticalRate = this.helicopterVerticalRateScale();
        double targetVerticalSpeed = up ? HELICOPTER_CLIMB_SPEED * verticalRate : down ? -HELICOPTER_COMMANDED_DESCENT_SPEED * verticalRate : 0.0D;
        if (up && playerVerticalControl) {
            targetVerticalSpeed *= this.partAuthority(OBBInfo.Effect.LIFT) / Math.sqrt(this.flightWeightScale());
        }
        if (down && !up && altitude < HELICOPTER_LANDING_ASSIST_ALTITUDE) {
            double landingFactor = Mth.clamp(altitude / HELICOPTER_LANDING_ASSIST_ALTITUDE, 0.0D, 1.0D);
            targetVerticalSpeed = -Mth.lerp(landingFactor, HELICOPTER_TOUCHDOWN_SPEED, HELICOPTER_COMMANDED_DESCENT_SPEED * verticalRate);
        }
        // A helicopter that idles on the ground (idlesOnGround) keeps its rotors turning at flat pitch after its start
        // and after every landing, until the pilot holds descend on the ground (after a second there, so the hold that
        // landed it doesn't count) or leaves the seat.
        if (this.idlesOnGround() && this.onGround() && pilot != null && this.engineStartOver) {
            this.groundTicks++;
            this.groundShutdownTicks = down && !up && this.groundTicks > GROUND_SHUTDOWN_SETTLE_TICKS ? this.groundShutdownTicks + 1 : 0;
        } else {
            this.groundTicks = 0;
            this.groundShutdownTicks = 0;
        }
        boolean groundIdle = this.idlesOnGround() && this.onGround() && pilot != null && hasEnergy && !up
                && this.engineStartOver && this.groundShutdownTicks < GROUND_SHUTDOWN_HOLD_TICKS;
        double turnResponse = playerPilot ? HELICOPTER_PLAYER_TURN_RESPONSE : 1.0D;
        if (!playerVerticalControl) {
            this.pilotAimPitch = 0.0F;
            this.settleWeightyHelicopterState();
        }
        if (playerPilot && !playerVerticalControl && this.onGround()) {
            // Settle any flight attitude left over from touchdown.
            this.setXRot(this.getXRot() * 0.8F);
            this.setRoll(this.roll() * 0.8F);
        }

        if (this.onGround()) {
            velocity = velocity.multiply(0.8D, 1.0D, 0.8D);
        } else {
            this.setRoll(this.roll() * (back ? 0.9F : 0.99F));
            float drag = (float) Mth.clamp(0.95F - 0.015F * velocity.length(), 0.5F, 0.99F);
            velocity = velocity.add(this.horizontalDirection(this.getYRot()).scale((this.getXRot() < 0.0F ? -0.035D : this.getXRot() > 0.0F ? 0.035D : 0.0D) * velocity.length()));
            velocity = velocity.multiply(drag, 0.95D, drag);
        }

        if (this.isInWater()) {
            velocity = velocity.multiply(0.6D, 0.6D, 0.6D);
        }

        if (!lowHealthDescent && this.vehicleHealth() > 0.1F * this.maxVehicleHealth()) {
            if (pilot == null && !autopilot) {
                this.holdTick = 0;
                this.holdPowerTick = 0;
                if (this.engineStartOver) {
                    this.enginePower *= 0.99D;
                }
                if (!hasPlayerPassenger) {
                    this.engineStart = false;
                    this.engineStartOver = false;
                }
                this.setRoll(this.roll() * 0.98F);
                this.xRotO = this.getXRot();
                this.setXRot(this.getXRot() * 0.98F);
                velocity = velocity.multiply(0.96D, hasPlayerPassenger ? 0.98D : 0.94D, 0.96D);
            } else {
                if (playerVerticalControl) {
                    // A/D strafe and the attitude follows movement, so the mouse only turns and aims the nose.
                    this.holdTick = 0;
                    if (!this.isFreeLookInputDown()) {
                        this.pilotAimPitch = Mth.clamp(this.pilotAimPitch + (float) (1.5D * pitchSpeed * turnResponse * HELICOPTER_HOVER_POWER) * this.input.mouseY(), -HELICOPTER_MAX_AIM_UP, HELICOPTER_MAX_AIM_DOWN);
                    }
                } else if (this.input.right()) {
                    this.holdTick++;
                    this.wheelSteering -= 2.0D * Math.min(this.holdTick, 7) * this.enginePower;
                } else if (this.input.left()) {
                    this.holdTick++;
                    this.wheelSteering += 2.0D * Math.min(this.holdTick, 7) * this.enginePower;
                } else {
                    this.holdTick = 0;
                }

                if (!this.isFreeLookInputDown() && !playerVerticalControl) {
                    float mousePitch = this.input.mouseY();
                    float mouseYaw = this.input.mouseX();
                    if (!playerPilot) {
                        this.xRotO = this.getXRot();
                    }
                    this.setXRot(Mth.clamp(this.getXRot() + (this.onGround() ? 0.0F : 1.5F) * (float) (pitchSpeed * turnResponse) * mousePitch * currentRotorSpeed, -50.0F, 40.0F));
                    this.setRoll((float) (this.roll() - rollSpeed * (this.wheelSteering + (this.onGround() ? 0.0D : 0.25D) * mouseYaw * currentRotorSpeed)));
                }

                float mouseYaw = this.input.mouseX();
                this.yRotO = this.getYRot();
                float yawStep = (float) (yawSpeed * Mth.clamp((this.onGround() ? 0.1D : 2.0D * turnResponse) * mouseYaw * currentRotorSpeed + (this.isSubEngineDamaged() ? 25.0D : 0.0D) * currentRotorSpeed, -10.0D * turnResponse, 10.0D * turnResponse));
                if (playerVerticalControl && Config.helicopterFlight().weightyFlight()) {
                    double yawWeight = weightyHelicopterWeight(engine, Config.helicopterFlight());
                    this.heliYawRate += (yawStep - this.heliYawRate) * (float) (WEIGHTY_YAW_RESPONSE / Math.sqrt(yawWeight));
                    yawStep = this.heliYawRate;
                } else {
                    this.heliYawRate = 0.0F;
                }
                this.setYRot(this.getYRot() + yawStep);
                this.updateVehicleBoundingBox();
            }

            if (!hasEnergy) {
                this.enginePower *= 0.995D;
                this.engineStart = false;
                this.engineStartOver = false;
            } else {
                if (!this.engineStart && up) {
                    this.engineStart = true;
                    this.entityData.set(DATA_HELICOPTER_STARTUP, 0);
                }
                if (playerVerticalControl) {
                    // Rotor power follows the commanded climb/hover/descent; vertical speed itself is set below.
                    double targetPower = up ? HELICOPTER_CLIMB_POWER : down ? HELICOPTER_DESCENT_POWER : HELICOPTER_HOVER_POWER;
                    this.enginePower += Mth.clamp(targetPower - this.enginePower, -HELICOPTER_POWER_RESPONSE, HELICOPTER_POWER_RESPONSE);
                    this.holdPowerTick = 0;
                } else if (up && this.engineStartOver) {
                    this.holdPowerTick++;
                    this.enginePower = Math.min(this.enginePower + 0.00045D * powerAdd * Math.min(this.holdPowerTick, 8), 0.105D);
                }
                if (this.engineStartOver && !playerVerticalControl) {
                    if (down) {
                        this.holdPowerTick++;
                        this.enginePower = Math.max(this.enginePower - 0.001D * powerReduce * Math.min(this.holdPowerTick, 5), this.onGround() ? 0.0D : 0.025D / liftSpeed);
                    } else if (back) {
                        this.holdPowerTick++;
                        this.enginePower = Math.max(this.enginePower - 0.001D * powerReduce * Math.min(this.holdPowerTick, 5), this.onGround() ? 0.0D : 0.04D / liftSpeed);
                    }
                }
                if (altitudeLimited && this.engineStartOver && !playerVerticalControl) {
                    this.enginePower = Math.max(this.enginePower - 0.0015D * powerReduce, 0.0D);
                }
                if (this.engineStart && !this.engineStartOver) {
                    int elapsed = Math.min(this.helicopterStartupTicks(), this.entityData.get(DATA_HELICOPTER_STARTUP) + 1);
                    this.entityData.set(DATA_HELICOPTER_STARTUP, elapsed);
                    double progress = this.helicopterStartupProgress();
                    this.enginePower = HELICOPTER_HOVER_POWER * progress * progress * (3.0D - 2.0D * progress);
                }
                if (!playerVerticalControl && !(up || down || back) && this.engineStartOver) {
                    if (velocity.y < 0.0D) {
                        this.enginePower = Math.min(this.enginePower + 0.00015D, 0.105D);
                    } else {
                        this.enginePower = Math.max(this.enginePower - (this.onGround() ? 0.00005D : 0.00045D), 0.0D);
                    }
                    this.holdPowerTick = 0;
                }
            }
        } else if (!this.onGround() && this.engineStartOver) {
            this.enginePower = Math.max(this.enginePower - 0.0003D, 0.01D);
            this.destroyRot += 0.08F;
            float diffX = 45.0F - this.getXRot();
            float diffZ = -20.0F - this.roll();
            this.xRotO = this.getXRot();
            this.setXRot(this.getXRot() + diffX * 0.05F * currentRotorSpeed);
            this.yRotO = this.getYRot();
            this.setYRot(this.getYRot() + this.destroyRot);
            this.setRoll(this.roll() + diffZ * 0.1F * currentRotorSpeed);
            velocity = velocity.add(0.0D, -this.destroyRot * 0.004D, 0.0D);
        }

        if (this.isEngineDamaged()) {
            this.enginePower *= 0.98D;
        }
        this.wheelSteering *= 0.9D;
        if (rotorIdleLocked) {
            this.enginePower = 0.0D;
            this.engineStart = false;
            this.engineStartOver = false;
            this.holdTick = 0;
            this.holdPowerTick = 0;
        }

        if (groundIdle) {
            // Flight rpm, flat pitch: no lift until the collective comes up.
            this.enginePower = HELICOPTER_HOVER_POWER;
        }
        // Once landed, the unpowered rotor coasts independently of engine power. Braking must not snap it to a stop.
        boolean coasting = this.onGround() && !up && (this.engineStartOver || !this.engineStart) && !groundIdle;
        if (coasting) {
            this.enginePower = 0.0D;
            this.engineStart = false;
            this.engineStartOver = false;
        }
        float nextRotorSpeed = coasting
                ? Math.max(0.0F, currentRotorSpeed - (float) HELICOPTER_HOVER_POWER / this.helicopterShutdownTicks())
                : Mth.lerp(0.18F, currentRotorSpeed, (float) this.enginePower);
        // The rotor winds up on the ground; collective cannot lift the helicopter before operating RPM.
        float liftRotorSpeed = coasting || groundIdle || (this.engineStart && !this.engineStartOver) ? 0.0F : nextRotorSpeed;
        if (rotorIdleLocked) {
            nextRotorSpeed = 0.0F;
            liftRotorSpeed = 0.0F;
        }
        if (!rotorIdleLocked && !this.onGround() && (velocity.y < -1.0E-4D || forcedDescent)
                && (this.engineStartOver || currentRotorSpeed >= HELICOPTER_DESCENT_ROTOR_SPEED)) {
            nextRotorSpeed = Math.max(nextRotorSpeed, HELICOPTER_DESCENT_ROTOR_SPEED);
        }
        this.entityData.set(DATA_PROPELLER_SPEED, rotorIdleLocked ? 0.0F : nextRotorSpeed * 0.9995F);
        this.entityData.set(DATA_PROPELLER_ROT, rotorIdleLocked ? this.propellerRot() : this.propellerRot() + this.rotorTurnPerTick(nextRotorSpeed));

        if (consumeEnergy && this.engineStart) {
            int cost = this.scaledEngineEnergyCost(engine, true, helicopterEnergyScale);
            if (!this.consumeEngineEnergyCost(cost)) {
                this.engineStart = false;
                this.engineStartOver = false;
                this.enginePower *= 0.995D;
            }
        }

        Config.HelicopterFlightSettings flight = Config.helicopterFlight();
        if (playerVerticalControl && flight.weightyFlight()) {
            float yawDelta = Mth.wrapDegrees(this.getYRot() - this.yRotO);
            velocity = this.weightyHelicopterVelocity(velocityAtTickStart, targetVerticalSpeed, engine, mobility, flight);
            this.updateWeightyHelicopterAttitude(velocity, engine, mobility, yawDelta, flight);
        } else if (playerVerticalControl) {
            // Steer the velocity directly instead of summing gravity and rotor lift, which never balance exactly and made the hover drift.
            velocity = this.playerHelicopterVelocity(velocityAtTickStart, targetVerticalSpeed, engine, mobility);
            this.updatePlayerHelicopterAttitude(velocity, engine, mobility, Mth.wrapDegrees(this.getYRot() - this.yRotO));
        } else {
            Vec3 lift = this.helicopterLiftVector(liftRotorSpeed * liftSpeed * mobility * altitudeLimitFactor);
            velocity = velocity.add(0.0D, -0.06D, 0.0D).add(lift);
        }
        if (forcedDescent) {
            double descentTarget = Math.max(verticalSpeedBeforeDrag - HELICOPTER_FORCED_DESCENT_ACCELERATION, -HELICOPTER_MAX_DESCENT_SPEED);
            velocity = new Vec3(velocity.x, Math.min(velocity.y, descentTarget), velocity.z);
        }
        if (altitudeLimited && velocity.y > 0.0D) {
            velocity = new Vec3(velocity.x, velocity.y * 0.25D, velocity.z);
        }

        if (this.engineStart && this.helicopterStartupProgress() >= 1.0F && nextRotorSpeed >= HELICOPTER_HOVER_POWER * 0.95D) {
            this.engineStartOver = true;
        }
        if (this.enginePower < 0.0004D && (!this.engineStart || this.engineStartOver)) {
            this.engineStart = false;
            this.engineStartOver = false;
        }
        if (!this.engineStart) {
            this.entityData.set(DATA_HELICOPTER_STARTUP, 0);
        }

        double maxHorizontalSpeed = playerVerticalControl ? this.playerHelicopterMaxSpeed(engine, mobility) : engine.maxForwardSpeed() * mobility;
        Vec3 horizontalVelocity = new Vec3(velocity.x, 0.0D, velocity.z);
        if (horizontalVelocity.length() > maxHorizontalSpeed) {
            horizontalVelocity = horizontalVelocity.normalize().scale(maxHorizontalSpeed);
            velocity = new Vec3(horizontalVelocity.x, velocity.y, horizontalVelocity.z);
        }

        this.moveHelicopter(new Vec3(velocity.x, Mth.clamp(velocity.y, -HELICOPTER_MAX_DESCENT_SPEED, HELICOPTER_MAX_RISE_SPEED), velocity.z));
        this.warnHelicopterDangerousDescent(forcedDescent, altitude);
    }

    private double playerHelicopterMaxSpeed(EngineInfo engine, double mobility) {
        double maxSpeed = engine.playerMaxSpeed() > 0.0D ? engine.playerMaxSpeed() : engine.maxForwardSpeed() * HELICOPTER_PLAYER_SPEED_MULTIPLIER;
        return maxSpeed * mobility;
    }

    private Vec3 playerHelicopterVelocity(Vec3 current, double targetVerticalSpeed, EngineInfo engine, double mobility) {
        int forward = this.input.forwardAxis();
        int strafe = this.input.strafeAxis();
        double forwardSpeed = forward > 0 ? this.playerHelicopterMaxSpeed(engine, mobility) : engine.maxReverseSpeed() * mobility * HELICOPTER_PLAYER_SPEED_MULTIPLIER;
        if (forward > 0 && this.input.cruiseSpeed() > 0.0F) {
            // Cruise control holds the speed it was switched on at instead of flying flat out.
            forwardSpeed = Math.min(forwardSpeed, this.input.cruiseSpeed());
        }
        double strafeSpeed = this.playerHelicopterMaxSpeed(engine, mobility) * HELICOPTER_STRAFE_SPEED_RATIO;
        Vec3 forwardDirection = this.horizontalDirection(this.getYRot());
        Vec3 leftDirection = new Vec3(forwardDirection.z, 0.0D, -forwardDirection.x);
        Vec3 target = forwardDirection.scale(forward * forwardSpeed).add(leftDirection.scale(strafe * strafeSpeed));
        Vec3 horizontal = new Vec3(current.x, 0.0D, current.z);
        double response = (forward == 0 && strafe == 0 ? HELICOPTER_BRAKING_RESPONSE : HELICOPTER_ACCELERATION_RESPONSE) * Mth.clamp(engine.playerAcceleration(), 0.05D, 4.0D);
        double weightScale = this.flightWeightScale();
        horizontal = horizontal.add(target.subtract(horizontal).scale(response / weightScale));
        double pullDown = Math.max(0.0D, -this.heliExternalPull.y);
        this.heliDirectPullTrim = Mth.lerp(0.18D, this.heliDirectPullTrim, pullDown);
        double vertical = Mth.lerp(HELICOPTER_VERTICAL_RESPONSE / weightScale, current.y + this.heliDirectPullTrim, targetVerticalSpeed);
        return new Vec3(horizontal.x, vertical, horizontal.z);
    }

    private void updatePlayerHelicopterAttitude(Vec3 velocity, EngineInfo engine, double mobility, float yawDelta) {
        Vec3 forwardDirection = this.horizontalDirection(this.getYRot());
        double maxForward = Math.max(1.0E-4D, this.playerHelicopterMaxSpeed(engine, mobility));
        double maxStrafe = Math.max(1.0E-4D, maxForward * HELICOPTER_STRAFE_SPEED_RATIO);
        float forwardFraction = (float) Mth.clamp(velocity.dot(forwardDirection) / maxForward, -1.0D, 1.0D);
        // Sway follows the pilot's strafing, not the measured sideways velocity: while turning, the velocity lags the
        // heading and every mouse movement read as a sideways jolt that rocked the hull at random.
        double acceleration = Mth.clamp(engine.playerAcceleration(), 0.05D, 4.0D);
        boolean braking = this.input.forwardAxis() == 0 && this.input.strafeAxis() == 0;
        double previousStrafeSpeed = this.swayStrafeSpeed;
        this.swayStrafeSpeed += (this.input.strafeAxis() * maxStrafe - this.swayStrafeSpeed)
                * (braking ? HELICOPTER_BRAKING_RESPONSE : HELICOPTER_ACCELERATION_RESPONSE) * acceleration;
        float leftFraction = (float) Mth.clamp(this.swayStrafeSpeed / maxStrafe, -1.0D, 1.0D);
        double fullLateralAcceleration = maxStrafe * HELICOPTER_ACCELERATION_RESPONSE * acceleration;
        float leftAccelerationFraction = (float) Mth.clamp((this.swayStrafeSpeed - previousStrafeSpeed) / fullLateralAcceleration, -1.5D, 1.5D);
        // Nose down (positive pitch) into forward flight, bank (positive roll is right) into strafes and turns.
        float targetPitch = Mth.clamp(forwardFraction * HELICOPTER_MAX_FORWARD_TILT + this.pilotAimPitch, -50.0F, HELICOPTER_MAX_NOSE_DOWN);
        float targetRoll = Mth.clamp(-leftFraction * HELICOPTER_STRAFE_BANK * HELICOPTER_MAX_FORWARD_TILT
                + yawDelta * HELICOPTER_TURN_BANK, -HELICOPTER_MAX_BANK, HELICOPTER_MAX_BANK);
        this.setXRot(this.getXRot() + (targetPitch - this.getXRot()) * HELICOPTER_ATTITUDE_RESPONSE);
        // The hull hangs off the rotor like a weight: a sudden move right swings it left, it then swings through into a
        // gentle lean, and stopping throws it the other way before it rocks back upright.
        this.rollVelocity += (targetRoll - this.roll()) * HELICOPTER_ROLL_SPRING - this.rollVelocity * HELICOPTER_ROLL_DAMPING
                + leftAccelerationFraction * HELICOPTER_SWAY_INERTIA;
        this.setRoll(Mth.clamp(this.roll() + this.rollVelocity, -HELICOPTER_MAX_SWAY, HELICOPTER_MAX_SWAY));
    }

    private double weightyHelicopterWeight(EngineInfo engine, Config.HelicopterFlightSettings flight) {
        return Mth.clamp(engine.playerWeight() * flight.weightMultiplier() * this.flightWeightScale(), 0.5D, 3.0D);
    }

    /**
     * An acceleration from outside the helicopter's own flight, blocks a tick a tick, added each tick before its
     * controls answer: a slung load's pull ({@code ChinookSling}). Computed alike on the server and the pilot's client.
     */
    protected Vec3 externalAcceleration() {
        return Vec3.ZERO;
    }

    /** This tick's {@link #externalAcceleration()}, which the hover hold carries. */
    private Vec3 heliExternalPull = Vec3.ZERO;
    private double heliDirectPullTrim;

    /** How much heavier the helicopter flies than its data says just now (a load on its sling). */
    protected double flightWeightScale() {
        return 1.0D;
    }

    // ---- Slung under a helicopter (the Chinook's cargo hook, ChinookSling) ----

    private long slungUntil = Long.MIN_VALUE;
    private boolean releasedFromSling;
    @Nullable private AABB slingBody;

    /** Called each tick by the helicopter carrying this vehicle on its sling (server): its own movement is off. */
    public void markSlung() {
        this.slungUntil = this.level().getGameTime() + 2L;
        this.releasedFromSling = false;
        this.resetAirborneImpactTracking();
    }

    public void releaseFromSling(Vec3 velocity) {
        // Aircraft and cargo can tick in either order. Normal movement resumes on the next world tick.
        this.slungUntil = this.level().getGameTime();
        this.releasedFromSling = this.vehicleData().defaults().vehicleType() == VehicleType.ARTILLERY
                && !this.onGround() && !this.verticalCollisionBelow;
        this.resetAirborneImpactTracking();
        this.resetFallDistance();
        this.setDeltaMovement(velocity);
        this.hurtMarked = true;
    }

    /** Whether a helicopter's sling holds this vehicle now (server). */
    public boolean isSlung() {
        return this.level().getGameTime() <= this.slungUntil;
    }

    /** Whether a helicopter may take this vehicle on its sling (it must also be empty). */
    public boolean canBeSlung() {
        return true;
    }

    /** The extent of its body boxes in data coordinates (all its boxes if none is "body"), for a sling's legs. */
    private AABB slingBody() {
        if (this.slingBody == null) {
            AABB body = null, all = null;
            for (OBBInfo.Box box : this.obbBoxes()) {
                AABB b = new AABB(box.x() - box.halfWidth(), box.y() - box.halfHeight(), box.z() - box.halfDepth(),
                        box.x() + box.halfWidth(), box.y() + box.halfHeight(), box.z() + box.halfDepth());
                all = all == null ? b : all.minmax(b);
                if (box.part() == OBBInfo.Part.BODY) {
                    body = body == null ? b : body.minmax(b);
                }
            }
            AABB found = body != null ? body : all;
            double half = this.getBbWidth() * 0.5D;
            this.slingBody = found != null ? found : new AABB(-half, 0.0D, -half, half, this.getBbHeight(), half);
        }
        return this.slingBody;
    }

    /** The extent of its body boxes in data coordinates, for clamping model-seated sling lift points. */
    public AABB slingBodyBounds() {
        return this.slingBody();
    }

    /** How high above its origin a sling's legs take hold: the top of its body. */
    public double slingLiftHeight() {
        return this.slingBody().maxY;
    }

    /** Where a sling's four legs take hold, in data coordinates: its body's top corners, a little inboard. */
    public java.util.List<Vec3> slingLiftPoints() {
        AABB body = this.slingBody();
        double cx = (body.minX + body.maxX) * 0.5D, cz = (body.minZ + body.maxZ) * 0.5D;
        double hx = (body.maxX - body.minX) * 0.4D, hz = (body.maxZ - body.minZ) * 0.4D;
        return java.util.List.of(new Vec3(cx + hx, body.maxY, cz + hz), new Vec3(cx - hx, body.maxY, cz + hz),
                new Vec3(cx - hx, body.maxY, cz - hz), new Vec3(cx + hx, body.maxY, cz - hz));
    }

    /** Hull tilt in degrees whose sideways rotor push is {@code thrust} (the sine of the tilt). */
    private static float weightyTiltForThrust(double thrust) {
        return (float) Math.toDegrees(Math.asin(Mth.clamp(thrust, -1.0D, 1.0D)));
    }

    /** Nose-down tilt passes through; nose-up tilt follows it at first, then levels off towards the hull's limit. */
    private static float softenedNoseUp(float tilt) {
        // Nose down eases off towards a cruise attitude (a real attack helicopter flies about 10 degrees nose down flat
        // out; the full 20 of thrust tilt looked like a dive: the Mi-28 at full throttle, the user's review, 2026-11-18).
        // The thrust itself is unchanged; only the drawn hull and camera follow this.
        return tilt >= 0.0F ? HULL_CRUISE_NOSE_DOWN * (float) Math.tanh(tilt / HULL_CRUISE_NOSE_DOWN)
                : -WEIGHTY_HULL_MAX_NOSE_UP * (1.0F - (float) Math.exp(tilt / WEIGHTY_HULL_MAX_NOSE_UP));
    }

    /**
     * The thrust tilt whose shown hull attitude is {@code shown}: the inverse of {@link #softenedNoseUp}, with its ends
     * saturated, not exact over the whole range (a shown nose-down above 10.89 degrees gives 10.89 of tilt, a nose-up
     * below -9.9 gives -9.9). Used to carry a correction into the prediction, where the hull is within them.
     */
    private static float unsoftenedNoseUp(float shown) {
        if (shown >= 0.0F) {
            float ratio = Math.min(shown / HULL_CRUISE_NOSE_DOWN, 0.99F);
            return HULL_CRUISE_NOSE_DOWN * 0.5F * (float) Math.log((1.0F + ratio) / (1.0F - ratio));
        }
        return WEIGHTY_HULL_MAX_NOSE_UP * (float) Math.log(Math.max(1.0F + shown / WEIGHTY_HULL_MAX_NOSE_UP, 0.01F));
    }

    /**
     * A correction the predicting pilot's client accepted put the hull on the server's pitch and roll; the next tick sets
     * both again from the flight state, so the state takes them over too, or the correction is undone at once and comes
     * again with every sync (the rubber band). The thrust tilt and bank follow the hull they show; the sway on top of
     * the bank (spring and velocity) starts again from rest.
     */
    private void carryCorrectionIntoPrediction(float pitch, float roll) {
        this.heliShownTilt = pitch - this.heliShownAim;
        this.heliTiltPitch = unsoftenedNoseUp(this.heliShownTilt);
        this.heliTiltPitchVelocity = 0.0F;
        if (!Float.isNaN(roll) && !rollCarryDisabledForTest) {
            this.setRoll(roll);
            this.heliTiltRoll = Mth.wrapDegrees(roll);
            this.heliTiltRollVelocity = 0.0F;
            this.rollVelocity = 0.0F;
        }
    }

    /** The drawn hull's nose-down attitude approaches this at full forward thrust, degrees. */
    private static final float HULL_CRUISE_NOSE_DOWN = 11.0F;

    /**
     * Pitch the helicopter's cameras and pilot look along. In weighty flight that is the mouse aim plus a small, slowly
     * eased share of the hull's tilt; otherwise (no pilot, arcade controls, other seats' clients) it eases after the hull.
     */
    private void tickHelicopterCameraPitch() {
        this.heliCameraPitchO = this.heliCameraPitch;
        if (this.heliCameraFromTilt) {
            this.heliCameraPitch = Mth.clamp(this.heliShownAim + this.heliCameraTilt, -50.0F, HELICOPTER_MAX_NOSE_DOWN);
            this.heliCameraFromTilt = false;
        } else {
            this.heliCameraPitch += (this.getXRot() - this.heliCameraPitch) * HELICOPTER_CAMERA_FOLLOW_RESPONSE;
        }
    }

    /**
     * Degrees the pilot's view, pinned to the airframe in first person, looks below the airframe's own line: a seated
     * pilot's natural eye line, the horizon in the upper part of the view and the instrument panel below it. 0 by default.
     */
    public float cockpitViewDown() {
        return 0.0F;
    }

    /** Camera pitch: steadied on helicopters, the hull's own pitch on everything else. */
    public float cameraPitch(float partialTick) {
        if (this.isJet()) {
            return (float) this.poseAngles(partialTick).y;
        }
        return this.keepsCameraLevel()
                ? Mth.lerp(partialTick, this.heliCameraPitchO, this.heliCameraPitch)
                : Mth.lerp(partialTick, this.xRotO, this.getXRot());
    }

    /**
     * A client taking over a helicopter's flight (its player now the pilot) starts from the helicopter as it is: its
     * attitude, at rest, and its engines as the server has them. Its own flight model still held what it had when that
     * player last flew it: back in the pilot's seat from the co-pilot's, the nose snapped 10 degrees down and it lurched
     * off at its old speed (the user's report, 2026-11-25: "the screen and whole chopper starts jumping around").
     */
    private void seedHelicopterPrediction() {
        // Taking over: from the attitude the server seeded this pilot's flight from, when its takeover state has arrived.
        boolean takeover = this.tickCount <= this.takeoverUntil;
        this.takeoverUntil = -1;
        this.seedHelicopterAttitude(takeover ? this.takeoverPitch : this.getXRot(), takeover ? this.takeoverRoll : this.roll());
        if (takeover) {
            // The hull on show eases from where it is drawn (this client has watched it a few ticks late: with the nose
            // still moving, the server's pitch is several degrees from it) instead of jumping to the server's.
            this.heliShownTilt = this.getXRot();
        }
        float progress = this.helicopterStartupProgress();
        this.engineStart = progress > 0.0F;
        this.engineStartOver = progress >= 1.0F;
        if (this.engineStartOver) {
            this.enginePower = Math.max(this.enginePower, HELICOPTER_HOVER_POWER);
        }
        this.groundTicks = 0;
        this.groundShutdownTicks = 0;
    }

    /**
     * The new pilot's client, as the server's takeover state for it arrives (NetworkHandler.broadcastTakeoverVehicleState,
     * sent when a player becomes the controlling passenger): drops the suppression a dismount left (a re-board within a
     * second used to wait it out, then seed from a pose the server's flight had long left) and seeds the flight state from
     * the values the server seeded its own from, at once if this client already flies the helicopter and otherwise when
     * it starts to (the passengers can arrive after this state).
     */
    public void beginHelicopterTakeover(double x, double y, double z, double motionX, double motionY, double motionZ, float yaw, float pitch, float roll) {
        if (this.vehicleData().defaults().vehicleType() != VehicleType.HELICOPTER) {
            return;
        }
        // The whole state goes to the simulation (an observer's copy can be a tick or two behind, and a turning helicopter
        // has a heading and a velocity it has since left); the drawn pose eases from where it was drawn, a real jump snaps.
        double fromX = this.getX(), fromY = this.getY(), fromZ = this.getZ();
        float fromYaw = this.getYRot();
        boolean ease = this.position().distanceToSqr(x, y, z) < 36.0D;
        this.setPos(x, y, z);
        this.setDeltaMovement(motionX, motionY, motionZ);
        this.setYRot(yaw);
        // The pitch goes to the flight state as its attitude (below) and the hull on show eases from where it is drawn to
        // it (this client has watched the nose a few ticks late: setting the server's pitch outright showed as a step).
        this.setRoll(roll);
        this.updateVehicleBoundingBox();
        this.yRotO = ease ? fromYaw : yaw;
        this.xo = ease ? fromX : x;
        this.yo = ease ? fromY : y;
        this.zo = ease ? fromZ : z;
        this.needsSync = true;
        this.dismountLerpSuppressionTicks = 0;
        this.takeoverPitch = pitch;
        this.takeoverRoll = roll;
        this.takeoverUntil = this.tickCount + TAKEOVER_SEED_WINDOW_TICKS;
        if (this.shouldRunClientPrediction()) {
            this.seedHelicopterPrediction();
            this.clientPredicting = true;
        }
    }

    /** How long a takeover state waits for this client to start flying the helicopter, ticks. */
    private static final int TAKEOVER_SEED_WINDOW_TICKS = 60;

    /**
     * The attitude part of a pilot's flight state, at rest on the hull as it is: the thrust tilt, the aim, the sway,
     * the yaw rate, the lift trim. Both sides run it when a player takes the controls, from the same pitch and roll: the
     * server as the player becomes the controlling passenger, the pilot's client from that takeover state.
     */
    private void seedHelicopterAttitude(float pitch, float roll) {
        this.heliTiltPitch = pitch;
        this.heliShownTilt = pitch;
        this.heliTiltPitchVelocity = 0.0F;
        this.heliTiltRoll = roll;
        this.rollVelocity = 0.0F;
        this.heliTiltRollVelocity = 0.0F;
        this.heliShownAim = 0.0F;
        this.pilotAimPitch = 0.0F;
        this.heliCameraTilt = pitch * WEIGHTY_CAMERA_TILT_SHARE;
        this.heliYawRate = 0.0F;
        this.heliLift = 0.0D;
        this.manualRolling = false;
        this.holdTick = 0;
        this.holdPowerTick = 0;
    }

    /** Out of player control (landed, power loss, AI) the thrust tilt and rotor lag ease back to neutral. */
    private void settleWeightyHelicopterState() {
        this.heliTiltPitch *= 0.8F;
        this.heliTiltRoll = Mth.wrapDegrees(this.heliTiltRoll) * 0.8F;
        this.heliTiltPitchVelocity = 0.0F;
        this.heliTiltRollVelocity = 0.0F;
        this.heliLift = 0.0D;
        this.manualRolling = false;
        this.heliYawRate = 0.0F;
        this.heliShownTilt *= 0.8F;
        this.heliShownAim *= 0.8F;
        this.heliCameraTilt *= 0.8F;
    }

    public boolean isBarrelRolling() {
        return this.manualRolling;
    }

    /**
     * Pilot-driven roll. While the pilot holds a double-tapped strafe key the hull spins up that way and keeps turning
     * for as long as it is held; let go and the spin carries on briefly. Past an ordinary bank nothing snaps it back:
     * the spin bleeds off and the rotor slowly rights the hull. Returns true while the roll axis is the pilot's.
     */
    private boolean tickWeightyManualRoll(double weight, Config.HelicopterFlightSettings flight) {
        int command = flight.barrelRolls() ? Integer.signum(this.input.barrelRoll()) : 0;
        this.heliTiltRoll = Mth.wrapDegrees(this.heliTiltRoll);
        boolean pastBank = Math.abs(this.heliTiltRoll) > WEIGHTY_FREE_ROLL_ANGLE;
        if (command == 0 && !pastBank) {
            this.manualRolling = false;
            return false;
        }
        if (!this.manualRolling) {
            // Picks up from the lean on show, which a strafe makes greater than the thrust tilt, so the hull does not jump.
            this.heliTiltRoll = Mth.wrapDegrees(this.roll());
        }
        this.manualRolling = true;
        float maxRate = (float) (WEIGHTY_MAX_ROLL_RATE / weight);
        if (command != 0) {
            // A positive command rolls right (positive roll).
            this.heliTiltRollVelocity = Mth.clamp(this.heliTiltRollVelocity + (float) (command * WEIGHTY_ROLL_ACCELERATION / weight),
                    -maxRate, maxRate);
        } else {
            this.heliTiltRollVelocity += (float) (-this.heliTiltRoll * WEIGHTY_ROLL_RIGHTING / weight)
                    - this.heliTiltRollVelocity * WEIGHTY_ROLL_SPIN_DAMPING;
        }
        this.heliTiltRoll = Mth.wrapDegrees(this.heliTiltRoll + this.heliTiltRollVelocity);
        return true;
    }

    private Vec3 weightyHelicopterVelocity(Vec3 current, double targetVerticalSpeed, EngineInfo engine, double mobility,
                                           Config.HelicopterFlightSettings flight) {
        double weight = weightyHelicopterWeight(engine, flight);
        int forward = this.input.forwardAxis();
        int strafe = this.input.strafeAxis();
        double maxSpeed = Math.max(1.0E-4D, this.playerHelicopterMaxSpeed(engine, mobility));
        double maxStrafe = maxSpeed * HELICOPTER_STRAFE_SPEED_RATIO;
        double sinMaxPitch = Math.sin(Math.toRadians(WEIGHTY_MAX_PITCH));
        Vec3 forwardDirection = this.horizontalDirection(this.getYRot());
        Vec3 leftDirection = new Vec3(forwardDirection.z, 0.0D, -forwardDirection.x);
        Vec3 horizontal = new Vec3(current.x, 0.0D, current.z);
        double forwardSpeed = horizontal.dot(forwardDirection);
        double leftSpeed = horizontal.dot(leftDirection);

        // 1. The stick asks for a tilt. Hands off, the nose flares up against the remaining speed and the hull levels.
        // Positive pitch is nose down; positive roll banks right.
        float targetPitch;
        if (forward > 0) {
            double fraction = this.input.cruiseSpeed() > 0.0F ? Math.min(1.0D, this.input.cruiseSpeed() / maxSpeed) : 1.0D;
            targetPitch = weightyTiltForThrust(fraction * sinMaxPitch);
        } else if (forward < 0 && forwardSpeed > 0.15D * maxSpeed) {
            // S while still moving forward: haul the nose up hard and trade the speed away.
            targetPitch = (float) (-WEIGHTY_HARD_FLARE_PITCH * Mth.clamp(1.5D * forwardSpeed / maxSpeed, 0.35D, 1.0D));
        } else if (forward < 0) {
            double reverseSpeed = engine.maxReverseSpeed() * mobility * HELICOPTER_PLAYER_SPEED_MULTIPLIER;
            targetPitch = -weightyTiltForThrust(Math.min(1.0D, reverseSpeed / maxSpeed) * sinMaxPitch);
        } else {
            targetPitch = (float) (-Mth.clamp(forwardSpeed / maxSpeed, -1.0D, 1.0D) * WEIGHTY_FLARE_PITCH);
        }
        float targetRoll = strafe != 0
                ? -strafe * weightyTiltForThrust(HELICOPTER_STRAFE_SPEED_RATIO * sinMaxPitch)
                : (float) (Mth.clamp(leftSpeed / maxStrafe, -1.0D, 1.0D) * WEIGHTY_LEVEL_ROLL);

        // 2. The hull swings to that tilt on a spring; heavier airframes tilt more slowly and rock for longer.
        // While the pilot rolls by hand (or the hull is still past an ordinary bank) the roll axis is theirs.
        double tiltSpring = WEIGHTY_TILT_SPRING / weight;
        double tiltDamping = WEIGHTY_TILT_DAMPING / Math.sqrt(weight);
        this.heliTiltPitchVelocity += (float) ((targetPitch - this.heliTiltPitch) * tiltSpring - this.heliTiltPitchVelocity * tiltDamping);
        this.heliTiltPitch += this.heliTiltPitchVelocity;
        boolean rolling = this.tickWeightyManualRoll(weight, flight);
        if (!rolling) {
            this.heliTiltRollVelocity += (float) ((targetRoll - this.heliTiltRoll) * tiltSpring - this.heliTiltRollVelocity * tiltDamping);
            this.heliTiltRoll += this.heliTiltRollVelocity;
        }

        // 3. Rotor thrust. The pilot assist trims it to hold altitude through ordinary tilts; past 35 degrees of bank, and
        // above all upside down, gravity wins and the helicopter drops.
        double pitchRadians = Math.toRadians(this.heliTiltPitch);
        double rollRadians = Math.toRadians(this.heliTiltRoll);
        double uprightness = Math.cos(pitchRadians) * Math.cos(rollRadians);
        double tiltAmount = 0.0D;
        double pitchThrust = Math.sin(pitchRadians) * Math.cos(rollRadians) / sinMaxPitch;
        double rollThrust = Math.sin(rollRadians) / sinMaxPitch;
        double verticalTarget = targetVerticalSpeed;
        if (!rolling) {
            tiltAmount = Math.min(pitchThrust * pitchThrust + rollThrust * rollThrust, 1.5D);
            verticalTarget -= WEIGHTY_MAX_TILT_SINK * flight.tiltSink() * Math.min(weight, 1.0D) * tiltAmount;
            // A flare at speed balloons upward as the forward momentum turns into height.
            verticalTarget += WEIGHTY_FLARE_BALLOON * Math.max(0.0D, -pitchThrust) * Mth.clamp(forwardSpeed / maxSpeed, 0.0D, 1.0D);
        }
        // The pilot assist also carries what pulls the airframe down from outside (a slung load), so with the collective
        // left alone it hovers loaded as it does empty; the load's pull is capped under the spare lift (ChinookSling).
        // The error is taken on the speed before that pull, or the hold settled climbing at the pull's own rate (0.17 m/s
        // with an LAV-150, play-test 2026-11-21).
        double pullDown = Math.min(0.0D, this.heliExternalPull.y);
        double desiredLift = (verticalTarget - (current.y - pullDown)) * WEIGHTY_VERTICAL_GAIN - pullDown;
        this.heliLift += (desiredLift - this.heliLift) * WEIGHTY_LIFT_RESPONSE / weight;
        this.heliLift = Mth.clamp(this.heliLift, -WEIGHTY_GRAVITY, WEIGHTY_MAX_EXTRA_LIFT * WEIGHTY_GRAVITY);
        double thrust = WEIGHTY_GRAVITY + this.heliLift;
        if (uprightness < 0.0D) {
            thrust *= WEIGHTY_INVERTED_THRUST;
        }
        double trim = 1.0D / Math.max(uprightness, WEIGHTY_TRIM_LIMIT_COS);
        double verticalAcceleration = thrust * uprightness * trim - WEIGHTY_GRAVITY;

        // 4. The tilted rotor pushes along; drag makes the full tilt settle at exactly the helicopter's top speed.
        // Mid-roll the push follows the real thrust, so the roll arcs out to the side and back.
        double drag = 1.0D / (WEIGHTY_SPEED_TIME_TICKS * weight);
        double fullThrust = maxSpeed * drag / (1.0D - drag);
        if (rolling) {
            double thrustShare = thrust / WEIGHTY_GRAVITY;
            pitchThrust = Math.sin(pitchRadians) * Math.cos(rollRadians) * thrustShare;
            rollThrust = Math.sin(rollRadians) * thrustShare;
        } else {
            // Tilt that opposes the motion only takes a share off it, so speed in any direction has to be worked off.
            if (pitchThrust * forwardSpeed < 0.0D) {
                pitchThrust *= forward < 0 ? WEIGHTY_HARD_BRAKE_SHARE : WEIGHTY_COAST_BRAKE_SHARE;
            }
            // Positive roll thrust pushes right, away from leftSpeed.
            if (rollThrust * leftSpeed > 0.0D) {
                rollThrust *= strafe != 0 ? WEIGHTY_STRAFE_BRAKE_SHARE : WEIGHTY_COAST_BRAKE_SHARE;
            }
        }
        horizontal = horizontal.add(forwardDirection.scale(pitchThrust * fullThrust)).add(leftDirection.scale(-rollThrust * fullThrust));

        // 5. Turning swings the nose first; the momentum follows it round over a moment, so fast turns drift.
        double along = horizontal.dot(forwardDirection);
        double speed = horizontal.length();
        if (strafe == 0 && !rolling && along > 0.0D && speed > 1.0E-4D) {
            double grip = WEIGHTY_MAX_TURN_GRIP * flight.turnGrip() * Mth.clamp(2.0D * along / maxSpeed, 0.0D, 1.0D) / weight;
            Vec3 direction = horizontal.scale(1.0D / speed);
            Vec3 turned = direction.add(forwardDirection.subtract(direction).scale(grip));
            if (turned.lengthSqr() > 1.0E-8D) {
                horizontal = turned.normalize().scale(speed);
            }
        }
        horizontal = horizontal.scale(1.0D - drag);
        if (forward == 0 && strafe == 0 && !rolling && horizontal.length() < WEIGHTY_HOVER_SETTLE_SPEED * maxSpeed) {
            horizontal = horizontal.scale(WEIGHTY_HOVER_SETTLE);
        }
        return new Vec3(horizontal.x, current.y + verticalAcceleration, horizontal.z);
    }

    private void updateWeightyHelicopterAttitude(Vec3 velocity, EngineInfo engine, double mobility, float yawDelta,
                                                 Config.HelicopterFlightSettings flight) {
        double weight = weightyHelicopterWeight(engine, flight);
        double maxSpeed = Math.max(1.0E-4D, this.playerHelicopterMaxSpeed(engine, mobility));
        double maxStrafe = maxSpeed * HELICOPTER_STRAFE_SPEED_RATIO;
        // The hull shows the thrust tilt; the pilot's mouse aim rides on top without pushing the helicopter.
        this.heliShownTilt += (softenedNoseUp(this.heliTiltPitch) - this.heliShownTilt) * WEIGHTY_HULL_TILT_RESPONSE;
        this.heliShownAim += (this.pilotAimPitch - this.heliShownAim) * WEIGHTY_AIM_RESPONSE;
        this.setXRot(Mth.clamp(this.heliShownTilt + this.heliShownAim, -50.0F, HELICOPTER_MAX_NOSE_DOWN));
        this.heliCameraTilt += (this.heliShownTilt * WEIGHTY_CAMERA_TILT_SHARE - this.heliCameraTilt) * WEIGHTY_CAMERA_TILT_RESPONSE;
        this.heliCameraFromTilt = true;

        // Same weighted sway as before, layered on the thrust bank: a sudden strafe swings the hull the other way first.
        double previousStrafeSpeed = this.swayStrafeSpeed;
        boolean braking = this.input.forwardAxis() == 0 && this.input.strafeAxis() == 0;
        double swayResponse = (braking ? HELICOPTER_BRAKING_RESPONSE : HELICOPTER_ACCELERATION_RESPONSE) / weight;
        this.swayStrafeSpeed += (this.input.strafeAxis() * maxStrafe - this.swayStrafeSpeed) * swayResponse;
        if (this.isBarrelRolling()) {
            // The pilot is rolling the hull by hand; no spring or sway on top of it.
            this.rollVelocity = 0.0F;
            this.setRoll(this.heliTiltRoll);
            return;
        }
        double fullLateralAcceleration = maxStrafe * HELICOPTER_ACCELERATION_RESPONSE / weight;
        float leftAccelerationFraction = (float) Mth.clamp((this.swayStrafeSpeed - previousStrafeSpeed) / fullLateralAcceleration, -1.5D, 1.5D);
        double speedFraction = Mth.clamp(velocity.horizontalDistance() / maxSpeed, 0.0D, 1.0D);
        float turnBank = (float) (yawDelta * HELICOPTER_TURN_BANK * (0.5D + 0.5D * speedFraction));
        // The extra lean goes with the strafe and fades as it is let go, so stopping does not whip the hull across.
        float strafing = (float) Mth.clamp(Math.abs(this.swayStrafeSpeed) / maxStrafe, 0.0D, 1.0D);
        float shownBank = this.heliTiltRoll * Mth.lerp(strafing, 1.0F, WEIGHTY_STRAFE_BANK_GAIN);
        float targetRoll = Mth.clamp(shownBank + turnBank, -WEIGHTY_MAX_BANK, WEIGHTY_MAX_BANK);
        this.rollVelocity += (float) ((targetRoll - this.roll()) * WEIGHTY_VISUAL_ROLL_SPRING / weight
                - this.rollVelocity * WEIGHTY_VISUAL_ROLL_DAMPING / Math.sqrt(weight)
                + leftAccelerationFraction * WEIGHTY_SWAY_INERTIA * weight * this.strafeSwayScale());
        this.setRoll(Mth.clamp(this.roll() + this.rollVelocity, -HELICOPTER_MAX_SWAY, HELICOPTER_MAX_SWAY));
    }

    /**
     * How much of the weighted sway a strafe starts with (the hull swinging the other way first, WEIGHTY_SWAY_INERTIA):
     * 1 for most helicopters; less for a big airframe on which the kick reads as moving the wrong way.
     */
    protected double strafeSwayScale() {
        return 1.0D;
    }

    private void warnHelicopterDangerousDescent(boolean forcedDescent, double altitude) {
        // A parked helicopter with its engine off is not falling, even on a tick where it is briefly off the ground
        // (boarding it, settling on its skids): only warn of a forced descent when it is high up and actually dropping.
        if (forcedDescent && (altitude <= HELICOPTER_FORCED_DESCENT_WARNING_MIN_ALTITUDE
                || this.getDeltaMovement().y > -HELICOPTER_FORCED_DESCENT_WARNING_SINK_SPEED)) {
            return;
        }
        if (this.level().isClientSide()
                || (!forcedDescent && (altitude <= HELICOPTER_DANGEROUS_DESCENT_WARNING_MIN_ALTITUDE
                || this.getDeltaMovement().y >= -HELICOPTER_DANGEROUS_DESCENT_WARNING_SPEED
                || this.getDeltaMovement().horizontalDistance() >= HELICOPTER_LOW_AIRSPEED_THRESHOLD))) {
            return;
        }
        String warningKey = this.helicopterDangerWarningKey(forcedDescent);
        this.showVehicleWarning(warningKey);
        for (Entity passenger : this.getPassengers()) {
            if (passenger instanceof ServerPlayer) {
                this.playVehicleWarningSound(warningKey, VehicleSoundHelper.missileWarning(), HELICOPTER_DANGEROUS_DESCENT_WARNING_VOLUME, 1.0F);
            }
        }
    }

    private String helicopterDangerWarningKey(boolean forcedDescent) {
        if (forcedDescent) {
            return "message.jeg.vehicle.helicopter_low_speed_warning";
        }
        if (this.isLowHealthDecayActive()) {
            return "message.jeg.vehicle.helicopter_critical_damage_warning";
        }
        if (this.maxVehicleEnergy() > 0 && this.vehicleEnergy() <= 0) {
            return "message.jeg.vehicle.helicopter_power_loss_warning";
        }
        return "message.jeg.vehicle.helicopter_low_speed_warning";
    }

    void moveHelicopter(Vec3 velocity) {
        velocity = this.cushionHelicopterDescent(velocity);
        Vec3 before = this.position();
        this.setDeltaMovement(velocity);
        this.move(MoverType.SELF, velocity);
        this.restOnVehiclesBelow(before.y - this.getY());
        Vec3 moved = this.position().subtract(before);
        boolean resting = this instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity && !this.isVehicle()
                && this.onGround() && moved.lengthSqr() == 0 && this.getDeltaMovement().lengthSqr() == 0;
        if (moved.lengthSqr() > 1.0E-7D || this.horizontalCollision || this.verticalCollision && !resting) {
            this.hurtMarked = true;
            this.needsSync = true;
        }
    }

    /** A helicopter's descent this tick, eased off over something it must not come down on (its own slung load). */
    protected Vec3 cushionHelicopterDescent(Vec3 velocity) {
        return velocity;
    }

    /**
     * Whether this vehicle passes through {@code other} rather than colliding: a helicopter and the load on its sling
     * (ChinookSling#keepsClearOf). Asked of both, so either may say so.
     */
    public boolean keepsClearOf(Entity other) {
        return false;
    }

    private boolean keepsClear(Entity other) {
        return this.keepsClearOf(other) || other instanceof VehicleEntity vehicle && vehicle.keepsClearOf(this);
    }

    /**
     * A helicopter coming down onto another vehicle rests on its roof instead of sinking into it (the 2026-11-20
     * play-through: a Chinook came down through an LAV-150 and stuck there; vehicle against vehicle only stopped closing
     * speed sideways). Runs wherever the helicopter moves: the server, and the pilot's predicting client. {@code drop} is
     * how far it just came down.
     */
    private void restOnVehiclesBelow(double drop) {
        if (drop <= 0.0D || this.vehicleData().defaults().collisionLevel() == CollisionLevel.NONE) {
            return;
        }
        double lift = 0.0D;
        java.util.List<OBBInfo.Box> mine = this.posedHullBoxes(this.entityPushBoxes(), false);
        for (VehicleEntity other : this.level().getEntitiesOfClass(VehicleEntity.class, this.getBoundingBox().expandTowards(0.0D, -1.0D, 0.0D),
                v -> v != this && !v.isRemoved() && !v.noPhysics && !this.hasPassenger(v) && v.getVehicle() != this
                        && v.vehicleData().defaults().collisionLevel() != CollisionLevel.NONE && !this.keepsClear(v))) {
            for (OBBInfo.Box box : mine) {
                lift = Math.max(lift, other.landingLift(this.worldBoxOf(box), drop));
            }
        }
        if (lift > 0.0D) {
            this.setPos(this.getX(), this.getY() + lift, this.getZ());
            Vec3 velocity = this.getDeltaMovement();
            this.setDeltaMovement(velocity.x, Math.max(0.0D, velocity.y), velocity.z);
            this.setOnGround(true);
        }
    }

    /** One of this vehicle's hull-aligned boxes as a world box round it. */
    private AABB worldBoxOf(OBBInfo.Box box) {
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            Vec3 at = this.position().add(this.rotateLocalOffset(
                    box.x() + ((corner & 1) == 0 ? -box.halfWidth() : box.halfWidth()),
                    box.y() + ((corner & 2) == 0 ? -box.halfHeight() : box.halfHeight()),
                    box.z() + ((corner & 4) == 0 ? -box.halfDepth() : box.halfDepth())));
            minX = Math.min(minX, at.x);
            minY = Math.min(minY, at.y);
            minZ = Math.min(minZ, at.z);
            maxX = Math.max(maxX, at.x);
            maxY = Math.max(maxY, at.y);
            maxZ = Math.max(maxZ, at.z);
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * How far {@code box}, which has just come down by {@code drop}, must rise to sit on this vehicle's top; 0 when it
     * isn't over this vehicle or was already below its top before the move.
     */
    private double landingLift(AABB box, double drop) {
        LocalBounds bounds = this.toLocalBounds(box);
        double lift = 0.0D;
        for (OBBInfo.Box own : this.posedHullBoxes(this.entityPushBoxes(), false)) {
            double top = own.y() + own.halfHeight();
            boolean over = bounds.maxX() > own.x() - own.halfWidth() && bounds.minX() < own.x() + own.halfWidth()
                    && bounds.maxZ() > own.z() - own.halfDepth() && bounds.minZ() < own.z() + own.halfDepth();
            if (over && bounds.minY() < top && bounds.minY() + drop >= top - 0.05D) {
                lift = Math.max(lift, top - bounds.minY());
            }
        }
        return lift;
    }

    protected double mobilityMultiplier() {
        double multiplier = (this.isEngineDamaged() ? 0.35D : 1.0D) * this.partDriveAuthority();
        if (this.isLeftWheelDamaged()) {
            multiplier *= 0.75D;
        }
        if (this.isRightWheelDamaged()) {
            multiplier *= 0.75D;
        }
        return Math.max(0.2D, multiplier);
    }

    private void applyPassengerYaw() {
        Entity passenger = this.getControllingPassenger();
        if (passenger == null || !this.yawFollowsRider(passenger)) {
            return;
        }
        this.setYRot(passenger.getYRot());
        this.yRotO = this.getYRot();
    }

    /**
     * Whether this vehicle takes its heading from {@code rider}'s view (artillery and boats without a turret seat, the
     * mortar's baseplate): then the rider's view must not also turn with the vehicle, or each feeds the other and one
     * mouse nudge spins it for ever (the mortar, 2026-11-18; VehicleInputHandler.clampSeatView).
     */
    public boolean yawFollowsRider(Entity rider) {
        VehicleType type = this.vehicleData().defaults().vehicleType();
        if (rider != this.getControllingPassenger() || this.isFreeLookInputDown() || type == VehicleType.LAND
                || type == VehicleType.HELICOPTER || type == VehicleType.AIRCRAFT) {
            return false;
        }
        int fallbackIndex = this.getPassengers().indexOf(rider);
        if (fallbackIndex < 0) {
            return true;
        }
        // Whether the rider's seat can work the turret at all, not whether it has it now: the speedboat's driver keeps the
        // gun only while the gunner's seat is empty and the gun is on manual, and when a gunner took it or it went on
        // automatic the boat swung to wherever the driver looked (the user's review, 2026-11-19: "speed boat bugs out if
        // the sentry is on auto mode").
        var turret = this.vehicleData().defaults().turret();
        int seat = this.seatForPassenger(rider, fallbackIndex).index();
        boolean turretSeat = turret.enabled() && (seat == turret.seatIndex() || turret.hasFallbackSeat() && seat == turret.fallbackSeat());
        return !turretSeat;
    }

    @Override
    public void positionRider(@NotNull Entity passenger, @NotNull MoveFunction callback) {
        if (!this.hasPassenger(passenger)) {
            return;
        }
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        SeatInfo seat = this.seatForPassenger(passenger, fallbackIndex);
        // Seat heights are set for a player, whose attachment point (where they sit) is at the hips. Any other rider sits
        // by its own attachment point, as in a vanilla boat, so a mob's feet don't sink below the seat.
        double attachmentLift = PLAYER_VEHICLE_ATTACHMENT_Y - passenger.getVehicleAttachmentPoint(this).y;
        if (this.vehicleData().floorSeats().contains(seat.index())) {
            // A seat set at its floor (the pickup's bed): a mob on it as a player is. Lifted by its attachment point, the
            // pickup's bed riders floated 0.6 above the bed (2026-11-26).
            attachmentLift = 0.0D;
        } else if (this.seatsMobInCab(passenger)) {
            // Under a cab roof a mob sits no higher than a player: a villager in the pickup's cab sat 0.6 up by its feet,
            // its head through the roof (2026-11-26). A mob shorter than a player keeps some lift, to see out.
            attachmentLift = Math.min(attachmentLift, Math.max(0.0D, PLAYER_HEIGHT - passenger.getBbHeight()));
        }
        Vec3 offset = this.seatOffset(seat, passenger instanceof Player ? 0.0D : attachmentLift, 1.0F);
        callback.accept(passenger, this.getX() + offset.x, this.getY() + offset.y, this.getZ() + offset.z);
        if (passenger instanceof LivingEntity living) {
            living.fallDistance = 0.0F;
        }
    }

    private Vec3 seatOffset(SeatInfo seat, double eyeHeight, float partialTick) {
        if (this.usesVehiclePoseTransform()) {
            return this.rotateLocalOffsetWithPose(seat.x(), seat.y() + eyeHeight, seat.z(), partialTick);
        }
        if (this.seatRidesTurret(seat)) {
            var turret = this.vehicleData().defaults().turret();
            return this.articulatedTurretOffset(seat.x() - turret.originX(), seat.y() + eyeHeight - turret.originY(),
                    seat.z() - turret.originZ(), partialTick);
        }
        return this.rotateLocalOffset(seat.x(), seat.y() + eyeHeight, seat.z(), partialTick);
    }

    /** Client: how far each track has run (model pixels; left, right), now and a tick ago, for the track driver. */
    private float trackTravelLeft, trackTravelRight, trackTravelLeftO, trackTravelRightO;
    /** Client: where the hull was at the end of the last tick (a watched vehicle moves by interpolation, early in the tick). */
    private double trackLastX = Double.NaN, trackLastZ;
    private float trackLastYaw;

    /**
     * Client: runs each track by the distance its side of the hull moved over the ground this tick: forward motion
     * plus, turning, the turn times the track's distance from the centre line (turning right runs the left track
     * forward and the right one back, so a pivot on the spot counter-rotates them).
     */
    private void tickTrackTravel() {
        this.trackTravelLeftO = this.trackTravelLeft;
        this.trackTravelRightO = this.trackTravelRight;
        double xo = Double.isNaN(this.trackLastX) ? this.getX() : this.trackLastX;
        double zo = Double.isNaN(this.trackLastX) ? this.getZ() : this.trackLastZ;
        float yawO = Double.isNaN(this.trackLastX) ? this.getYRot() : this.trackLastYaw;
        this.trackLastX = this.getX();
        this.trackLastZ = this.getZ();
        this.trackLastYaw = this.getYRot();
        Vec3 forward = Vec3.directionFromRotation(0.0F, this.getYRot());
        double moved = (this.getX() - xo) * forward.x + (this.getZ() - zo) * forward.z;
        this.tickClientMotion(Math.abs(moved) > 4.0D ? 0.0D : moved);
        this.tickWheels(Math.abs(moved) > 4.0D ? 0.0D : moved, Mth.wrapDegrees(this.getYRot() - yawO));
        this.tickBoatVisuals(Math.abs(moved) > 4.0D ? 0.0D : moved, Mth.wrapDegrees(this.getYRot() - yawO));
        var tracks = this.vehicleData().tracks();
        if (tracks == null) {
            return;
        }
        if (Math.abs(moved) > 4.0D) {
            moved = 0.0D; // a teleport or resync, not driving
        }
        double turn = Mth.wrapDegrees(this.getYRot() - yawO) * Mth.DEG_TO_RAD * tracks.halfWidth();
        this.trackTravelLeft += (float) ((moved + turn) * 16.0D);
        this.trackTravelRight += (float) ((moved - turn) * 16.0D);
        // Keep the floats precise (a step in the wheels' turn every 60 km driven is not seen).
        if (Math.abs(this.trackTravelLeft) > 1.0E6F || Math.abs(this.trackTravelRight) > 1.0E6F) {
            this.trackTravelLeft %= tracks.length();
            this.trackTravelRight %= tracks.length();
            this.trackTravelLeftO = this.trackTravelLeft;
            this.trackTravelRightO = this.trackTravelRight;
        }
    }

    /** Client: how far the hull has rolled (model pixels, for road wheels) and the steered wheels' angle (degrees). */
    private float wheelTravel, wheelTravelO, wheelSteer, wheelSteerO;

    /**
     * Client: road wheels roll with the distance driven and steer by how fast the hull turns for its speed, as a real
     * wheelbase does (tan steer = wheelbase x turn rate / speed), so every client agrees without syncing the input.
     */
    private void tickWheels(double moved, float yawDelta) {
        this.wheelTravelO = this.wheelTravel;
        this.wheelSteerO = this.wheelSteer;
        var wheels = this.vehicleData().wheels();
        if (wheels == null) {
            return;
        }
        this.wheelTravel += (float) (moved * 16.0D);
        float target = 0.0F;
        if (Math.abs(moved) > 0.02D) {
            double turn = yawDelta * Mth.DEG_TO_RAD;
            target = (float) Math.toDegrees(Math.atan(wheels.wheelbase() * turn / moved));
            target = Mth.clamp(target, -ttv.migami.jeg.vehicle.data.subdata.WheelInfo.MAX_STEER,
                    ttv.migami.jeg.vehicle.data.subdata.WheelInfo.MAX_STEER);
        }
        this.wheelSteer = Mth.lerp(0.3F, this.wheelSteer, target);
        if (Math.abs(this.wheelTravel) > 1.0E6F) {
            this.wheelTravel %= 1000.0F;
            this.wheelTravelO = this.wheelTravel;
        }
    }

    /** Client: road wheel travel, model pixels (the wheel driver's input). */
    public float wheelTravel(float partialTick) {
        return Mth.lerp(partialTick, this.wheelTravelO, this.wheelTravel);
    }

    /** Client: the steered wheels' angle, degrees (positive turning right). */
    public float wheelSteer(float partialTick) {
        return Mth.lerp(partialTick, this.wheelSteerO, this.wheelSteer);
    }

    /** Client: the hull's speed along its heading last tick, and whether it is braking or reversing (the lamps). */
    private double clientForwardSpeed;
    private boolean clientBraking, clientReversing;

    private void tickClientMotion(double moved) {
        this.clientBraking = Math.abs(moved) < Math.abs(this.clientForwardSpeed) - 0.004D && Math.abs(this.clientForwardSpeed) > 0.02D;
        this.clientReversing = moved < -0.02D;
        this.clientForwardSpeed = moved;
    }

    /**
     * Client: a boat's bow rise, propeller and rudder from how every client sees the hull move (no extra sync), and the
     * spray and wake once it is on the plane. The bow comes up through the hump below planing speed and settles to half
     * as the hull runs flat out.
     */
    private void tickBoatVisuals(double moved, float yawDelta) {
        if (this.vehicleData().defaults().vehicleType() != VehicleType.BOAT) {
            return;
        }
        var hull = this.vehicleData().boat();
        this.boatBowRiseO = this.boatBowRise;
        this.boatPropellerAngleO = this.boatPropellerAngle;
        this.boatRudderO = this.boatRudder;
        boolean afloat = this.hasBoatWaterContact() || this.hasBoatWaterBelow(BOAT_AFLOAT_PROBE_BELOW);
        float target = 0.0F;
        if (afloat && hull.planes() && hull.bowRiseDegrees() > 0.0F) {
            double onset = hull.planeSpeed() * 0.55D;
            double top = Math.max(hull.planeSpeed() + 0.01D, this.vehicleData().defaults().engine().maxForwardSpeed());
            if (moved > onset && moved < hull.planeSpeed()) {
                target = (float) (hull.bowRiseDegrees() * (moved - onset) / (hull.planeSpeed() - onset));
            } else if (moved >= hull.planeSpeed()) {
                target = (float) (hull.bowRiseDegrees() * (1.0D - 0.5D * Math.min(1.0D, (moved - hull.planeSpeed()) / (top - hull.planeSpeed()))));
            }
        }
        this.boatBowRise += (target - this.boatBowRise) * 0.12F;
        // The screw turns with the water past it, and ticks over at idle while someone is at the helm.
        float spin = (float) (moved * 720.0D) + (this.getControllingPassenger() != null ? 18.0F : 0.0F);
        this.boatPropellerAngle += spin;
        if (Math.abs(this.boatPropellerAngle) > 3600.0F) {
            this.boatPropellerAngle %= 360.0F;
            this.boatPropellerAngleO = this.boatPropellerAngle - spin;
        }
        this.boatRudder += (Mth.clamp(-yawDelta * 6.0F, -30.0F, 30.0F) - this.boatRudder) * 0.3F;
        if (afloat && hull.planes() && moved > hull.planeSpeed() * 0.8D) {
            this.spawnBoatSpray(moved);
        }
    }

    private void spawnBoatSpray(double speed) {
        // The hull's own extent, from its "body" boxes (the entity box is square, and a bow gun overhangs the stem).
        double front = 0.0D, back = 0.0D, beam = this.getBbWidth() * 0.5D;
        for (OBBInfo.Box box : this.vehicleData().defaults().obb().boxes()) {
            if (box.part() == OBBInfo.Part.BODY) {
                front = Math.max(front, box.z() + box.halfDepth());
                back = Math.min(back, box.z() - box.halfDepth());
                beam = Math.max(beam, Math.abs(box.x()) + box.halfWidth());
            }
        }
        Vec3 forward = Vec3.directionFromRotation(0.0F, this.getYRot());
        Vec3 side = new Vec3(-forward.z, 0.0D, forward.x);
        double draft = this.vehicleData().boat().draft();
        double water = this.getY() + (Double.isNaN(draft) ? -0.2D : draft) + 0.05D;
        var random = this.random;
        // Bow spray thrown up and out from both sides a third of the way back from the stem, and the wake churned white
        // behind the transom.
        for (int sign = -1; sign <= 1; sign += 2) {
            Vec3 bow = this.position().add(forward.scale(front * 0.45D)).add(side.scale(sign * (beam + 0.1D)));
            for (int i = 0; i < 5; i++) {
                double along = (random.nextDouble() - 0.5D) * 1.6D;
                this.level().addParticle(net.minecraft.core.particles.ParticleTypes.SPLASH, bow.x + forward.x * along, water + 0.3D, bow.z + forward.z * along,
                        side.x * sign * 0.3D, 0.3D + random.nextDouble() * 0.25D, side.z * sign * 0.3D);
            }
            if (random.nextInt(2) == 0) {
                this.level().addParticle(net.minecraft.core.particles.ParticleTypes.CLOUD, bow.x, water + 0.35D, bow.z,
                        side.x * sign * 0.08D, 0.03D, side.z * sign * 0.08D);
            }
        }
        Vec3 stern = this.position().add(forward.scale(back - 0.4D));
        for (int i = 0; i < 3; i++) {
            double spread = (random.nextDouble() - 0.5D) * beam * 1.4D;
            this.level().addParticle(net.minecraft.core.particles.ParticleTypes.CLOUD, stern.x + side.x * spread, water + 0.3D, stern.z + side.z * spread,
                    -forward.x * speed * 0.15D, 0.01D, -forward.z * speed * 0.15D);
            this.level().addParticle(net.minecraft.core.particles.ParticleTypes.SPLASH, stern.x + side.x * spread, water + 0.3D, stern.z + side.z * spread,
                    0.0D, 0.15D, 0.0D);
        }
    }

    /** Client: the bow's rise above level, degrees. */
    public float boatBowRise(float partialTick) {
        return Mth.lerp(partialTick, this.boatBowRiseO, this.boatBowRise);
    }

    /** Client: the propeller's turn, degrees. */
    public float boatPropellerAngle(float partialTick) {
        return Mth.lerp(partialTick, this.boatPropellerAngleO, this.boatPropellerAngle);
    }

    /** Client: the rudder's angle, degrees, positive to port. */
    public float boatRudder(float partialTick) {
        return Mth.lerp(partialTick, this.boatRudderO, this.boatRudder);
    }

    /** Client: how far the hull moved forward last tick, as every client sees it (blocks a tick). */
    public double clientForwardSpeed() {
        return this.clientForwardSpeed;
    }

    /** The driver is braking (the brake held, or throttling against the hull's motion); synced to every client. */
    public boolean driverBraking() {
        return this.entityData.get(DATA_DRIVER_BRAKING);
    }

    /** Client: the hull is slowing (its brake lamps light), as every client sees it from its motion. */
    public boolean clientBraking() {
        return this.clientBraking;
    }

    /** Client: the hull is going backwards. */
    public boolean clientReversing() {
        return this.clientReversing;
    }

    /** Client: how far a track has run, model pixels along its path (the track driver's input). */
    public float trackTravel(boolean left, float partialTick) {
        return left ? Mth.lerp(partialTick, this.trackTravelLeftO, this.trackTravelLeft)
                : Mth.lerp(partialTick, this.trackTravelRightO, this.trackTravelRight);
    }

    /**
     * Whether a seat rides on the turret (a hatch in its roof, the PLZ-05's; the data's "turret_riders"): its position,
     * given in hull coordinates with the turret straight ahead, turns with the turret.
     */
    protected boolean seatRidesTurret(SeatInfo seat) {
        return this.vehicleData().turretRiders().contains(seat.index());
    }

    public boolean usesVehiclePoseTransform() {
        VehicleType type = this.vehicleData().defaults().vehicleType();
        return type == VehicleType.HELICOPTER || type == VehicleType.AIRCRAFT;
    }

    public Vec3 vehiclePoseOffset(double localX, double localY, double localZ, float partialTick) {
        return this.rotateLocalOffsetWithPose(localX, localY, localZ, partialTick);
    }

    private Vec3 firstPersonSeatCameraOffset(double localX, double localY, double localZ, float partialTick) {
        if (this.usesVehiclePoseTransform()) {
            return this.seatEyeOffsetWithPose(localX, localY, localZ, partialTick);
        }
        return this.rotateLocalOffset(localX, localY, localZ, partialTick);
    }

    /**
     * First-person eye inside the hull: at the seat with the hull's whole pose, roll included. Only the view's own roll
     * stays level through ordinary sway (cameraRoll); the eye placed by that level roll stayed where an unbanked cockpit
     * would be while the model banked round it, a metre and more on the CH-47 (its pilot's eye 2.5 m above the pivot),
     * so swaying put the camera through the cockpit's posts and out of the airframe (the user, 2026-11-21).
     */
    private Vec3 seatEyeOffsetWithPose(double localX, double localY, double localZ, float partialTick) {
        return this.rotateLocalOffsetWithPose(localX, localY, localZ, partialTick);
    }

    /** Offset of a camera that orbits the vehicle: turned by the camera's pitch, without roll. */
    private Vec3 chaseCameraOffset(double localX, double localY, double localZ, float partialTick) {
        Vec3 origin = this.interpolatedVehiclePosition(partialTick);
        double pivotY = this.rotateOffsetHeight();
        Matrix4d transform = new Matrix4d();
        transform.translate(origin.x, origin.y + pivotY, origin.z);
        transform.rotate(Axis.YP.rotationDegrees(-Mth.rotLerp(partialTick, this.yRotO, this.getYRot())));
        transform.rotate(Axis.XP.rotationDegrees(this.cameraPitch(partialTick)));
        transform.translate(0.0D, -pivotY, 0.0D);
        Vector4d worldPosition = transform.transform(new Vector4d(localX, localY, localZ, 1.0D));
        return new Vec3(worldPosition.x - origin.x, worldPosition.y - origin.y, worldPosition.z - origin.z);
    }

    private Vec3 cameraOffsetWithPose(double localX, double localY, double localZ, float partialTick) {
        return this.keepsCameraLevel()
                ? this.chaseCameraOffset(localX, localY, localZ, partialTick)
                : this.rotateLocalOffsetWithPose(localX, localY, localZ, partialTick);
    }

    private Vec3 simulatedThirdPersonCameraPosition(Entity passenger, CameraPos camera, float partialTick) {
        Vec3 view = passenger.getViewVector(partialTick);
        double x = Mth.lerp(partialTick, passenger.xo, passenger.getX()) - camera.simulatedThirdPersonDistance() * view.x;
        double y = Mth.lerp(partialTick, passenger.yo + passenger.getEyeHeight() + camera.simulatedThirdPersonHeight(), passenger.getEyeY() + camera.simulatedThirdPersonHeight())
                - camera.simulatedThirdPersonDistance() * view.y;
        double z = Mth.lerp(partialTick, passenger.zo, passenger.getZ()) - camera.simulatedThirdPersonDistance() * view.z;
        return new Vec3(x, y, z);
    }

    private Vec3 fixedSeatCameraPosition(CameraPos camera, float partialTick) {
        if ("barrel".equalsIgnoreCase(camera.transform())) {
            return this.articulatedBarrelPosition(camera.x(), camera.y(), camera.z(), partialTick);
        }
        if ("turret".equalsIgnoreCase(camera.transform())) {
            // On the turret (its origin plus the offset), turning with its yaw but not its gun's elevation: the place
            // for the gunner of a slew-limited mount, whose view leads the gun (the Mk42's roof sight).
            return this.interpolatedVehiclePosition(partialTick).add(this.articulatedTurretOffset(camera.x(), camera.y(), camera.z(), partialTick));
        }
        Vec3 offset = this.usesVehiclePoseTransform()
                ? this.seatEyeOffsetWithPose(camera.x(), camera.y(), camera.z(), partialTick)
                : this.rotateLocalOffset(camera.x(), camera.y(), camera.z(), partialTick);
        return this.interpolatedVehiclePosition(partialTick).add(offset);
    }

    private boolean usesArticulatedSeatTransform(SeatInfo seat) {
        return this.vehicleData().defaults().turret().enabled() && seat.index() == this.turretSeat();
    }

    private boolean usesArticulatedTurretAim(LivingEntity shooter) {
        VehicleWeaponInfo weapon = this.selectedWeapon(shooter);
        if (weapon == null || !this.vehicleData().defaults().turret().enabled()) {
            return false;
        }
        int turretSeat = this.turretSeat();
        return this.canUseSelectedWeapon(shooter, weapon)
                && this.seatIndexForPassenger(shooter, this.getPassengers().indexOf(shooter)) == turretSeat
                && (!weapon.guided() || this.guidedWeaponsUseArticulatedTurret());
    }

    private boolean usesArticulatedTurretMuzzle(VehicleWeaponInfo weapon) {
        if (!this.vehicleData().defaults().turret().enabled() || !weapon.hasMuzzle()) {
            return false;
        }
        if (weapon.turretMounted() != null) {
            return weapon.turretMounted();
        }
        return !weapon.guided() || this.guidedWeaponsUseArticulatedTurret();
    }

    private Vec3 rotateLocalOffset(double localX, double localY, double localZ) {
        return this.rotateLocalOffset(localX, localY, localZ, 1.0F);
    }

    private Vec3 rotateLocalOffset(double localX, double localY, double localZ, float partialTick) {
        double yaw = Math.toRadians(Mth.rotLerp(partialTick, this.yRotO, this.getYRot()));
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        double x = localX * cos - localZ * sin;
        double z = localX * sin + localZ * cos;
        return new Vec3(x, localY, z);
    }

    private Vec3 toLocalVehicleSpace(Vec3 world) {
        double dx = world.x - this.getX();
        double dz = world.z - this.getZ();
        double yaw = Math.toRadians(this.getYRot());
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        double x = dx * cos + dz * sin;
        double z = -dx * sin + dz * cos;
        return new Vec3(x, world.y - this.getY(), z);
    }

    Vec3 rotateLocalOffsetWithPose(double localX, double localY, double localZ, float partialTick) {
        Vec3 origin = this.interpolatedVehiclePosition(partialTick);
        Vector4d worldPosition = this.vehiclePoseTransform(partialTick).transform(new Vector4d(localX, localY, localZ, 1.0D));
        return new Vec3(worldPosition.x - origin.x, worldPosition.y - origin.y, worldPosition.z - origin.z);
    }

    private Vec3 rotateLocalDirectionWithPose(double localX, double localY, double localZ, float partialTick) {
        Vector4d localOrigin = this.vehiclePoseRotation(partialTick).transform(new Vector4d(0.0D, 0.0D, 0.0D, 1.0D));
        Vector4d worldDirection = this.vehiclePoseRotation(partialTick).transform(new Vector4d(localX, localY, localZ, 1.0D));
        return new Vec3(worldDirection.x - localOrigin.x, worldDirection.y - localOrigin.y, worldDirection.z - localOrigin.z);
    }

    /** Data coordinates to the world at this point between ticks: the pose the model is drawn at (walk-in cabins use it). */
    public Matrix4d localToWorld(float partialTick) {
        return this.vehiclePoseTransform(partialTick);
    }

    private Matrix4d vehiclePoseTransform(float partialTick) {
        Vec3 origin = this.interpolatedVehiclePosition(partialTick);
        double pivotY = this.rotateOffsetHeight();
        Matrix4d transform = new Matrix4d();
        transform.translate(origin.x, origin.y + pivotY, origin.z);
        transform.rotate(this.poseRotation(partialTick));
        transform.translate(0.0D, -pivotY, 0.0D);
        return transform;
    }

    /**
     * The hull's orientation at this point between ticks. A jet's is slerped from last tick's to this tick's: through a
     * loop's vertical, yaw and roll each jump half a turn in one tick, and easing the angles one by one swung the hull
     * round its own axis for a frame.
     */
    public org.joml.Quaterniond poseRotation(float partialTick) {
        if (this.isJet()) {
            return JetFlight.pose(this.yRotO, this.xRotO, this.rollO)
                    .slerp(JetFlight.pose(this.getYRot(), this.getXRot(), this.roll()), partialTick);
        }
        return JetFlight.pose(Mth.rotLerp(partialTick, this.yRotO, this.getYRot()), Mth.lerp(partialTick, this.xRotO, this.getXRot()), this.roll(partialTick));
    }

    /** Yaw, pitch and roll of {@link #poseRotation} at this point between ticks. */
    public Vec3 poseAngles(float partialTick) {
        if (!this.isJet()) {
            return new Vec3(Mth.rotLerp(partialTick, this.yRotO, this.getYRot()), Mth.lerp(partialTick, this.xRotO, this.getXRot()), this.roll(partialTick));
        }
        double[] angles = JetFlight.euler(this.poseRotation(partialTick));
        return new Vec3(angles[0], angles[1], angles[2]);
    }

    /** The yaw the hull is drawn at this frame. */
    public float renderYaw(float partialTick) {
        return (float) this.poseAngles(partialTick).x;
    }

    /**
     * The roll a jet's cameras take of the airframe's: like a helicopter's, none through an ordinary bank (the jet banks
     * on screen, the horizon stays level), blending in past 75 degrees so a roll or a loop's inverted top turns the view
     * with it. At the top of a loop the angles swap (yaw half a turn, roll 180) and this is 1 there, so the view does not
     * jump.
     */
    private static float jetLevelRoll(float roll) {
        float wrapped = Mth.wrapDegrees(roll);
        float blend = Mth.clamp((Math.abs(wrapped) - 75.0F) / 75.0F, 0.0F, 1.0F);
        return wrapped * blend * blend * (3.0F - 2.0F * blend);
    }

    /** The chase camera's angles: the lagging orientation's yaw and pitch, and its roll levelled as above. */
    private double[] jetChaseAngles(float partialTick) {
        double[] angles = JetFlight.euler(this.jetChaseRotation(partialTick));
        angles[2] = jetLevelRoll((float) angles[2]);
        return angles;
    }

    /** A jet's chase camera: its own orientation, a moment behind the jet's. */
    private org.joml.Quaterniond jetChaseRotation(float partialTick) {
        if (this.jetChaseRotation == null || this.jetChaseRotationO == null) {
            return this.poseRotation(partialTick);
        }
        return new org.joml.Quaterniond(this.jetChaseRotationO).slerp(this.jetChaseRotation, partialTick);
    }

    private Vec3 jetChaseCameraPosition(CameraPos camera, float partialTick) {
        double pivotY = this.rotateOffsetHeight();
        double[] angles = this.jetChaseAngles(partialTick);
        org.joml.Vector3d offset = JetFlight.pose(angles[0], angles[1], angles[2])
                .transform(new org.joml.Vector3d(camera.aircraftX(), camera.aircraftY() - pivotY, camera.aircraftZ()));
        return this.interpolatedVehiclePosition(partialTick).add(offset.x, offset.y + pivotY, offset.z);
    }

    private Matrix4d vehiclePoseRotation(float partialTick) {
        return new Matrix4d().rotate(this.poseRotation(partialTick));
    }

    private Vec3 articulatedTurretOffset(double localX, double localY, double localZ, float partialTick) {
        var turret = this.vehicleData().defaults().turret();
        if (this.usesVehiclePoseTransform()) {
            Vec3 turretOrigin = this.rotateLocalOffsetWithPose(turret.originX(), turret.originY(), turret.originZ(), partialTick);
            Vec3 turretLocal = this.rotateLocalOffsetByYaw(localX, localY, localZ, -this.turretYaw(partialTick));
            return turretOrigin.add(this.rotateLocalDirectionWithPose(turretLocal.x, turretLocal.y, turretLocal.z, partialTick));
        }
        Vec3 turretOrigin = this.rotateLocalOffset(turret.originX(), turret.originY(), turret.originZ(), partialTick);
        Vec3 turretLocal = this.rotateLocalOffsetByYaw(localX, localY, localZ, this.articulatedWorldTurretYaw(partialTick));
        return turretOrigin.add(turretLocal);
    }

    private Vec3 articulatedBarrelPosition(double localX, double localY, double localZ, float partialTick) {
        var turret = this.vehicleData().defaults().turret();
        Vec3 barrelOrigin = this.articulatedTurretOffset(turret.barrelX(), turret.barrelY(), turret.barrelZ(), partialTick);
        Vec3 barrelLocal = this.usesVehiclePoseTransform()
                ? this.rotateLocalOffsetByYawAndPitch(localX, localY, localZ, -this.turretYaw(partialTick), this.articulatedTurretPitch(partialTick))
                : this.rotateLocalOffsetByYawAndPitch(localX, localY, localZ, this.articulatedWorldTurretYaw(partialTick), this.articulatedTurretPitch(partialTick));
        Vec3 barrelOffset = this.usesVehiclePoseTransform()
                ? this.rotateLocalDirectionWithPose(barrelLocal.x, barrelLocal.y, barrelLocal.z, partialTick)
                : barrelLocal;
        return this.interpolatedVehiclePosition(partialTick)
                .add(barrelOrigin)
                .add(barrelOffset);
    }

    private Vec3 articulatedBarrelDirection(float partialTick) {
        if (this.usesVehiclePoseTransform()) {
            Vec3 barrelLocal = this.rotateLocalOffsetByYawAndPitch(0.0D, 0.0D, 1.0D, -this.turretYaw(partialTick), this.articulatedTurretPitch(partialTick));
            return this.rotateLocalDirectionWithPose(barrelLocal.x, barrelLocal.y, barrelLocal.z, partialTick);
        }
        return this.rotateLocalOffsetByYawAndPitch(0.0D, 0.0D, 1.0D, this.articulatedWorldTurretYaw(partialTick), this.articulatedTurretPitch(partialTick));
    }

    private float articulatedWorldTurretYaw(float partialTick) {
        return Mth.rotLerp(partialTick, this.yRotO, this.getYRot()) - this.turretYaw(partialTick);
    }

    private float articulatedTurretPitch(float partialTick) {
        return this.turretPitch(partialTick);
    }

    private Vec3 rotateLocalOffsetByYawAndPitch(double localX, double localY, double localZ, float yaw, float pitch) {
        double pitchRadians = Math.toRadians(pitch);
        double cosPitch = Math.cos(pitchRadians);
        double sinPitch = Math.sin(pitchRadians);
        double pitchedY = localY * cosPitch - localZ * sinPitch;
        double pitchedZ = localY * sinPitch + localZ * cosPitch;
        return this.rotateLocalOffsetByYaw(localX, pitchedY, pitchedZ, yaw);
    }

    private Vec3 rotateLocalOffsetByYaw(double localX, double localY, double localZ, float yaw) {
        double yawRadians = Math.toRadians(yaw);
        double cos = Math.cos(yawRadians);
        double sin = Math.sin(yawRadians);
        double x = localX * cos - localZ * sin;
        double z = localX * sin + localZ * cos;
        return new Vec3(x, localY, z);
    }

    private float yRotFromVector(Vec3 vec3) {
        return (float) -Math.toDegrees(Math.atan2(vec3.x, vec3.z));
    }

    private float xRotFromVector(Vec3 vec3) {
        return (float) -Math.toDegrees(Math.atan2(vec3.y, vec3.horizontalDistance()));
    }

    private Vec3 interpolatedVehiclePosition(float partialTick) {
        // From xOld, as the entity renderer draws the hull (EntityRenderer lerps xOld; xo is the camera entity's). Taken
        // from xo, a crew camera and the cab drawn round it could stand a fraction apart within a tick and the cab shook
        // round the driver (the FSV-6 in first person, the user's review, 2026-11-18).
        return new Vec3(
                Mth.lerp(partialTick, this.xOld, this.getX()),
                Mth.lerp(partialTick, this.yOld, this.getY()),
                Mth.lerp(partialTick, this.zOld, this.getZ())
        );
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        output.putString(TAG_VEHICLE_ID, this.entityData.get(DATA_VEHICLE_ID));
        output.putFloat(TAG_HEALTH, this.vehicleHealth());
        output.putInt(TAG_WRECK, this.wreckState());
        output.putInt(TAG_WRECK_TICKS, this.wreckTicks);
        output.putInt(TAG_ENERGY, this.vehicleEnergy());
        output.putInt(TAG_REPAIR_COOLDOWN, this.repairCooldown);
        output.putInt(TAG_SELECTED_WEAPON, this.entityData.get(DATA_SELECTED_WEAPON));
        ValueOutput.ValueOutputList selectedWeapons = output.childrenList(TAG_SELECTED_WEAPONS);
        int seatCount = this.vehicleData().defaults().seats().size();
        for (int seatIndex = 0; seatIndex < seatCount; seatIndex++) {
            ValueOutput selectedWeaponTag = selectedWeapons.addChild();
            selectedWeaponTag.putInt(TAG_SEAT_INDEX, seatIndex);
            selectedWeaponTag.putInt(TAG_LOADED_WEAPON_SLOT, this.selectedVehicleWeaponIndexForSeat(seatIndex));
        }
        ValueOutput.ValueOutputList loadedAmmo = output.childrenList(TAG_LOADED_WEAPON_AMMO);
        for (Map.Entry<Integer, Integer> entry : this.loadedAmmoByWeaponSlot.entrySet()) {
            ValueOutput weaponTag = loadedAmmo.addChild();
            weaponTag.putInt(TAG_LOADED_WEAPON_SLOT, entry.getKey());
            weaponTag.putInt(TAG_LOADED_WEAPON_COUNT, entry.getValue());
        }
        output.putInt(TAG_DECOY_COOLDOWN, this.decoyCooldown);
        output.putFloat(TAG_LEFT_WHEEL_HEALTH, this.leftWheelHealth);
        output.putFloat(TAG_RIGHT_WHEEL_HEALTH, this.rightWheelHealth);
        if (this.partWear != null) this.partWear.forEach((id, wear) -> output.putFloat("PartWear_" + id, wear));
        output.putFloat(TAG_ENGINE_HEALTH, this.engineHealth);
        if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER) {
            output.putBoolean(TAG_HELICOPTER_RUNNING, this.engineStart && this.engineStartOver);
        }
        output.putFloat(TAG_SUB_ENGINE_HEALTH, this.subEngineHealth);
        output.putFloat(TAG_TURRET_HEALTH, this.turretHealth);
        net.minecraft.world.item.DyeColor paint = this.paint();
        if (paint != null) {
            output.putString(TAG_PAINT, paint.getName());
        }
        if (!this.persistentData.isEmpty()) {
            output.store(TAG_PERSISTENT_DATA, CompoundTag.CODEC, this.persistentData.copy());
        }
        ValueOutput.ValueOutputList seats = output.childrenList(TAG_SEAT_ASSIGNMENTS);
        for (Map.Entry<UUID, Integer> assignment : this.seatAssignments.entrySet()) {
            ValueOutput seat = seats.addChild();
            seat.putString(TAG_SEAT_PASSENGER, assignment.getKey().toString());
            seat.putInt(TAG_SEAT_INDEX, assignment.getValue());
        }
        // Always saved: a volume or inside/PA choice made before any link is loaded must survive a reload too.
        output.putString("RadioSourceUrl", this.radioSourceUrl);
        output.putFloat("RadioVolume", this.radioVolume);
        output.putBoolean("RadioShuffle", this.radioShuffle);
        output.putInt("RadioRepeatMode", this.radioRepeatMode);
        output.putBoolean("RadioPaMode", this.radioPaMode);
        ContainerHelper.saveAllItems(output.child(TAG_ITEMS), this.inventory.getItems());
    }

    private String radioSourceUrl = "";
    private float radioVolume = 0.85F;
    private boolean radioShuffle = false;
    private int radioRepeatMode = ttv.migami.jeg.vehicle.radio.RadioStatePayload.REPEAT_QUEUE;
    private boolean radioPaMode = false;

    public String radioSourceUrl() { return this.radioSourceUrl; }
    public float radioVolume() { return this.radioVolume; }
    public boolean radioShuffle() { return this.radioShuffle; }
    public int radioRepeatMode() { return this.radioRepeatMode; }
    public boolean radioPaMode() { return this.radioPaMode; }

    public void setRadioSettings(String sourceUrl, float volume, boolean shuffle, int repeatMode, boolean paMode) {
        this.radioSourceUrl = sourceUrl == null ? "" : sourceUrl;
        this.radioVolume = Mth.clamp(volume, 0.0F, 1.0F);
        this.radioShuffle = shuffle;
        this.radioRepeatMode = Math.floorMod(repeatMode, 3);
        this.radioPaMode = paMode;
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        this.selectedWeaponSlotBySeat.clear();
        this.entityData.set(DATA_VEHICLE_ID, input.getStringOr(TAG_VEHICLE_ID, this.entityData.get(DATA_VEHICLE_ID)));
        float health = input.getFloatOr(TAG_HEALTH, this.maxVehicleHealth());
        this.entityData.set(DATA_HEALTH, Mth.clamp(health, 0.0F, this.maxVehicleHealth()));
        this.entityData.set(DATA_WRECK, Mth.clamp(input.getIntOr(TAG_WRECK, WRECK_NONE), WRECK_NONE, WRECK_BURNING));
        this.wreckTicks = input.getIntOr(TAG_WRECK_TICKS, 0);
        // A wreck saved mid-fall carries on falling from where it was.
        this.wreckStartedGrounded = false;
        int energy = input.getIntOr(TAG_ENERGY, this.maxVehicleEnergy());
        this.entityData.set(DATA_ENERGY, Mth.clamp(energy, 0, this.maxVehicleEnergy()));
        this.repairCooldown = input.getIntOr(TAG_REPAIR_COOLDOWN, 0);
        this.entityData.set(DATA_SELECTED_WEAPON, this.readSelectedWeapon(input));
        this.readSelectedWeaponsBySeat(input);
        this.readLoadedWeaponAmmo(input);
        this.reloadTicksByWeaponSlot.clear();
        this.fireCooldownByWeaponSlot.clear();
        this.decoyCooldown = input.getIntOr(TAG_DECOY_COOLDOWN, 0);
        this.leftWheelHealth = input.getFloatOr(TAG_LEFT_WHEEL_HEALTH, PART_MAX_HEALTH);
        this.rightWheelHealth = input.getFloatOr(TAG_RIGHT_WHEEL_HEALTH, PART_MAX_HEALTH);
        this.partWear = null;
        for (var part : this.vehicleData().defaults().obb().breakableParts()) {
            float wear = input.getFloatOr("PartWear_" + part.id(), 0.0F);
            if (wear > 0) this.setPartWear(part, wear);
        }
        this.syncPartStages();
        this.engineHealth = input.getFloatOr(TAG_ENGINE_HEALTH, PART_MAX_HEALTH);
        // Engines running when saved run on: a CH-47 holding its hover for its crew when the world was saved loaded with
        // them stopped, fell 60 m and was lost with what its cabin held (the user's test world, 2026-11-25). Saves from
        // before this key: an airborne helicopter that lands itself (autolandsUnattended) is taken to have been running,
        // only when loading a saved vehicle (not a fresh /summon, whose NBT is empty and onGround is false).
        boolean savedVehicle = !input.getStringOr(TAG_VEHICLE_ID, "").isEmpty();
        if (this.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER && this.wreckState() == WRECK_NONE
                && input.getBooleanOr(TAG_HELICOPTER_RUNNING, savedVehicle && !this.onGround() && this.autolandsUnattended())) {
            this.engineStart = true;
            this.engineStartOver = true;
            this.entityData.set(DATA_HELICOPTER_STARTUP, this.helicopterStartupTicks());
            this.enginePower = Math.max(this.enginePower, HELICOPTER_HOVER_POWER);
            this.entityData.set(DATA_PROPELLER_SPEED, Math.max(this.propellerSpeed(), (float) HELICOPTER_HOVER_POWER));
        }
        this.subEngineHealth = input.getFloatOr(TAG_SUB_ENGINE_HEALTH, PART_MAX_HEALTH);
        this.turretHealth = input.getFloatOr(TAG_TURRET_HEALTH, PART_MAX_HEALTH);
        String paint = input.getStringOr(TAG_PAINT, "");
        this.setPaint(paint.isEmpty() ? null : net.minecraft.world.item.DyeColor.byName(paint, null));
        this.clearPersistentData();
        input.read(TAG_PERSISTENT_DATA, CompoundTag.CODEC).ifPresent(this.persistentData::merge);
        this.readSeatAssignments(input);
        this.syncPartDamageFlags();
        this.radioSourceUrl = input.getStringOr("RadioSourceUrl", "");
        this.radioVolume = Mth.clamp(input.getFloatOr("RadioVolume", 0.85F), 0.0F, 1.0F);
        this.radioShuffle = input.getBooleanOr("RadioShuffle", false);
        this.radioRepeatMode = Math.floorMod(input.getIntOr("RadioRepeatMode", ttv.migami.jeg.vehicle.radio.RadioStatePayload.REPEAT_QUEUE), 3);
        this.radioPaMode = input.getBooleanOr("RadioPaMode", false);
        input.child(TAG_ITEMS).ifPresent(items -> ContainerHelper.loadAllItems(items, this.inventory.getItems()));
        this.syncSelectedWeaponAmmoState();
    }

    private void clearPersistentData() {
        for (String key : Set.copyOf(this.persistentData.keySet())) {
            this.persistentData.remove(key);
        }
    }

    private int readSelectedWeapon(ValueInput input) {
        int weaponCount = this.vehicleData().defaults().weapons().size();
        if (weaponCount <= 0) {
            return 0;
        }
        return Mth.clamp(input.getIntOr(TAG_SELECTED_WEAPON, 0), 0, weaponCount - 1);
    }

    private void readSelectedWeaponsBySeat(ValueInput input) {
        int seatCount = this.vehicleData().defaults().seats().size();
        int weaponCount = this.vehicleData().defaults().weapons().size();
        if (seatCount <= 0 || weaponCount <= 0) {
            return;
        }
        ValueInput.ValueInputList selectedWeapons = input.childrenListOrEmpty(TAG_SELECTED_WEAPONS);
        if (!selectedWeapons.isEmpty()) {
            for (ValueInput selectedWeapon : selectedWeapons) {
                int seatIndex = selectedWeapon.getIntOr(TAG_SEAT_INDEX, -1);
                int slot = selectedWeapon.getIntOr(TAG_LOADED_WEAPON_SLOT, -1);
                this.setSelectedWeaponSlotForSeat(seatIndex, slot);
            }
        }
        if (this.selectedWeaponSlotBySeat.isEmpty()) {
            this.setSelectedWeaponSlotForSeat(0, this.readSelectedWeapon(input));
        }
        for (int seatIndex = 0; seatIndex < seatCount; seatIndex++) {
            if (!this.selectedWeaponSlotBySeat.containsKey(seatIndex)) {
                int firstSlot = this.firstUsableWeaponSlotForSeat(seatIndex);
                if (firstSlot >= 0) {
                    this.setSelectedWeaponSlotForSeat(seatIndex, firstSlot);
                }
            }
        }
    }

    private void readLoadedWeaponAmmo(ValueInput input) {
        this.loadedAmmoByWeaponSlot.clear();
        ValueInput.ValueInputList loadedAmmo = input.childrenListOrEmpty(TAG_LOADED_WEAPON_AMMO);
        if (loadedAmmo.isEmpty()) {
            return;
        }
        int weaponCount = this.vehicleData().defaults().weapons().size();
        for (ValueInput weaponTag : loadedAmmo) {
            int slot = weaponTag.getIntOr(TAG_LOADED_WEAPON_SLOT, -1);
            int ammo = weaponTag.getIntOr(TAG_LOADED_WEAPON_COUNT, 0);
            if (slot >= 0 && slot < weaponCount && ammo > 0) {
                this.loadedAmmoByWeaponSlot.put(slot, ammo);
            }
        }
    }

    private void readSeatAssignments(ValueInput input) {
        this.seatAssignments.clear();
        ValueInput.ValueInputList seats = input.childrenListOrEmpty(TAG_SEAT_ASSIGNMENTS);
        if (seats.isEmpty()) {
            return;
        }
        int seatCount = this.vehicleData().defaults().seats().size();
        for (ValueInput seat : seats) {
            String passenger = seat.getStringOr(TAG_SEAT_PASSENGER, "");
            if (passenger.isBlank()) {
                continue;
            }
            int seatIndex = seat.getIntOr(TAG_SEAT_INDEX, -1);
            if (seatIndex >= 0 && seatIndex < seatCount) {
                try {
                    this.seatAssignments.put(UUID.fromString(passenger), seatIndex);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    public CompoundTag saveVehicleContainerState() {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, this.level().registryAccess());
        this.addAdditionalSaveData(output);
        return output.buildResult();
    }

    public void loadVehicleContainerState(CompoundTag tag) {
        this.readAdditionalSaveData(TagValueInput.create(ProblemReporter.DISCARDING, this.level().registryAccess(), tag));
        this.refreshDimensions();
    }

    @Override
    public boolean hurtServer(ServerLevel serverLevel, DamageSource source, float amount) {
        if (OUTPOST_TRACE && this.entityTags().contains("jeg_outpost_vehicle")) {
            OUTPOST_TRACE_LOG.info("[outpost-trace] {} {} hurt {} by {} via {} ({}), health {}", this.vehicleDataId().getPath(),
                    this.getUUID(), amount, source.getEntity() == null ? "-" : source.getEntity().getType().toShortString(),
                    source.getDirectEntity() == null ? "-" : source.getDirectEntity().getType().toShortString(),
                    source.getMsgId(), this.vehicleHealth());
        }
        if (this.isRemoved() || this.isWrecked() || this.isInvulnerableToBase(source)) {
            return false;
        }
        if (source.getDirectEntity() instanceof ttv.migami.jeg.entity.BulletEntity round && round.sparesFriendlyVehicles()
                && this.friendlyToBaseGuards()) {
            return false;
        }
        // An outpost's own people never wear down its vehicles: the guards' rounds at a player went into the trucks between
        // them, and a pickup was shot to pieces by its own side in the yard (2026-12-15). The hull still stops the round.
        // One a player has taken (rides) is fair game.
        if (source.getEntity() instanceof net.minecraft.world.entity.raid.Raider
                && this.entityTags().contains("jeg_outpost_vehicle")
                && !this.carriesPlayer()) {
            return false;
        }
        if (this.isEnemyAiVehicle() && source.getEntity() instanceof LivingEntity attacker) {
            EnemyVehicleController.rememberTarget(this, attacker, 20 * 30);
        }
        boolean flakBurst = source.getDirectEntity() instanceof BulletEntity round && round.isFlakBurst();
        boolean fitted = !this.vehicleData().defaults().obb().breakableParts().isEmpty();
        OBBInfo.Box impact = fitted && !flakBurst ? this.breakableImpact(source) : null;
        OBBInfo.Part hitPart = flakBurst ? OBBInfo.Part.BODY : !fitted ? this.estimateHitPart(source)
                : impact == null ? OBBInfo.Part.BODY : impact.part();
        ArmorHit armorHit = this.applyVehicleArmor(source, amount, hitPart);
        float finalDamage = this.vehicleData().defaults().damageModifier().apply(armorHit.finalDamage());
        float minimumDamage = source.is(ModDamageTypes.VEHICLE_STRIKE) ? 0.0F : 1.0F;
        if (finalDamage <= minimumDamage) {
            return false;
        }
        // A flak burst wears down the hull only: a hit through the crew's open cabin made vanilla's hurt tilt and flash
        // throw the pilot's camera about on every burst (the user, 2026-12-15: reduce the camera impact from flak).
        if (!flakBurst) {
            if (impact != null && impact.breakable() >= 0) {
                var part = this.vehicleData().defaults().obb().breakableParts().get(impact.breakable());
                float wear = this.partWear == null ? 0 : this.partWear.getOrDefault(part.id(), 0F);
                float nextWear = this.setPartWear(part, wear + finalDamage / part.durability());
                if (wear < 1F && nextWear >= 1F) {
                    this.playPartCue(serverLevel, part, true);
                } else if (wear < 0.5F && nextWear >= 0.5F) {
                    this.playPartCue(serverLevel, part, false);
                }
                this.syncPartStages();
            } else {
                this.applyPartDamage(hitPart, finalDamage);
            }
            this.applyPassengerLeakDamage(source, finalDamage, hitPart, armorHit.penetrated());
        }
        this.repairCooldown = this.vehicleData().defaults().autoRepairCooldownTicks();
        float oldHealth = this.vehicleHealth();
        float newHealth = oldHealth - finalDamage;
        this.entityData.set(DATA_HEALTH, Math.max(0.0F, newHealth));
        if (newHealth < oldHealth) {
            OutpostReplacements.contact(this);
            if (source.is(ModDamageTypes.VEHICLE_STRIKE)) {
                this.playVehicleStrikeSound();
            } else {
                this.playVehicleDamageSound(armorHit.penetrated());
            }
        }
        this.hurtMarked = !flakBurst;
        if (newHealth <= 0.0F) {
            this.destroyVehicle();
        }
        return true;
    }

    boolean hurtVehicleIgnoringArmor(DamageSource source, float amount) {
        if (this.level().isClientSide() || this.isRemoved() || this.isWrecked() || this.isInvulnerableToBase(source) || amount <= 0.0F) {
            return false;
        }
        this.repairCooldown = this.vehicleData().defaults().autoRepairCooldownTicks();
        float oldHealth = this.vehicleHealth();
        float newHealth = oldHealth - amount;
        this.entityData.set(DATA_HEALTH, Math.max(0.0F, newHealth));
        if (newHealth < oldHealth) {
            OutpostReplacements.contact(this);
            this.playVehicleStrikeSound();
        }
        this.hurtMarked = true;
        if (newHealth <= 0.0F) {
            this.destroyVehicle();
        }
        return true;
    }

    boolean hurtVehicleStrikeWithArmor(DamageSource source, float amount) {
        if (!(this.level() instanceof ServerLevel serverLevel)) {
            return false;
        }
        return this.hurtServer(serverLevel, source, amount);
    }

    /** Whether a player rides it, in any seat or on anything it carries. */
    private boolean carriesPlayer() {
        for (Entity rider : this.getIndirectPassengers()) {
            if (rider instanceof Player) {
                return true;
            }
        }
        return false;
    }

    /** Play-test trace (-Djeg.outpostTrace=true): every hit on an outpost vehicle and how it leaves the world. */
    private static final boolean OUTPOST_TRACE = Boolean.getBoolean("jeg.outpostTrace");
    private static final org.slf4j.Logger OUTPOST_TRACE_LOG = org.slf4j.LoggerFactory.getLogger("jeg-outpost-trace");

    @Override
    public void remove(Entity.RemovalReason reason) {
        if (OUTPOST_TRACE && !this.level().isClientSide() && this.entityTags().contains("jeg_outpost_vehicle")) {
            OUTPOST_TRACE_LOG.info("[outpost-trace] {} {} removed {} at {} health {} wrecked {}", this.vehicleDataId().getPath(),
                    this.getUUID(), reason, this.blockPosition().toShortString(), this.vehicleHealth(), this.isWrecked());
        }
        if (reason.shouldDestroy()) OutpostReplacements.lost(this, false);
        super.remove(reason);
    }

    private void destroyVehicle() {
        if (this.isWrecked()) {
            return;
        }
        OutpostReplacements.lost(this, false);
        for (Entity passenger : java.util.List.copyOf(this.getPassengers())) {
            if (passenger.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG)) {
                passenger.discard();
            }
        }
        this.ejectPassengers();
        if (this.level() instanceof ServerLevel serverLevel && this.goesDownAsWreck()) {
            // Aircraft do not vanish: they go down burning, blow up where they hit, and burn out (tickWreck).
            this.entityData.set(DATA_WRECK, WRECK_GOING_DOWN);
            this.wreckTicks = 0;
            this.wreckStartedGrounded = this.wrecksOnTheGround() || this.onGround() || this.verticalCollisionBelow || this.isInWater();
            if (this.isJet()) {
                // A wing and fin tear away; a jet that hit the ground fast goes up at once.
                serverLevel.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,
                                net.minecraft.world.level.block.Blocks.IRON_BLOCK.defaultBlockState()),
                        this.getX(), this.getY() + 2.0D, this.getZ(), 80, 4.0D, 1.0D, 4.0D, 0.4D);
                ttv.migami.jeg.network.SmokeScreenPayload.send(serverLevel, this.position().add(0.0D, 1.0D, 0.0D), 4.0F, 60, 384.0D);
                if (this.wreckStartedGrounded && this.lastTickSpeed > 0.8D) {
                    this.wreckTicks = WRECK_COOK_OFF_TICKS;
                }
            }
            this.enginePower = 0.0D;
            this.engineStart = false;
            this.engineStartOver = false;
            serverLevel.sendParticles(ModParticleTypes.SMALL_EXPLOSION.get(), this.getX(), this.getY() + 0.6D, this.getZ(), 6, 0.6D, 0.4D, 0.6D, 0.06D);
            serverLevel.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.NEUTRAL, 2.0F, 1.4F);
            return;
        }
        if (this.level() instanceof ServerLevel serverLevel) {
            var destroy = this.vehicleData().defaults().destroy();
            if (destroy.explodes() && destroy.explosionPower() > 0.0F) {
                ttv.migami.jeg.vehicle.projectile.RealisticBlast.explode(serverLevel, this, null, this.position().add(0.0D, 0.4D, 0.0D),
                        destroy.explosionPower(), true, ExplosionInteraction.MOB);
            } else {
                ttv.migami.jeg.vehicle.projectile.RealisticBlast.show(serverLevel, this.position().add(0.0D, 0.6D, 0.0D), 2.0F, 3.0F, false);
            }
            // After the blast, so it does not destroy what was aboard.
            this.spillCargo(serverLevel);
        }
        this.discard();
    }

    /**
     * What a damaged vehicle looks like, by how much hull it has left (client side): a wisp of smoke from the engine
     * below 60%, thick smoke and sparks below 35%, fire and black smoke below 15% or once it is going down, and a hulk
     * burning all over under a column of smoke once it has blown up.
     */
    private void tickDamageEffects() {
        float max = this.maxVehicleHealth();
        float ratio = max <= 0.0F ? 1.0F : Mth.clamp(this.vehicleHealth() / max, 0.0F, 1.0F);
        int wreck = this.wreckState();
        if (wreck == WRECK_NONE && ratio >= 0.6F) {
            return;
        }
        if (this.isJet()) {
            this.tickJetDamageEffects(ratio, wreck);
            return;
        }
        Level level = this.level();
        RandomSource random = this.random;
        double yaw = Math.toRadians(this.getYRot());
        // The engine: high on the hull and a little aft.
        double back = this.getBbWidth() * 0.25D;
        double ex = this.getX() + Math.sin(yaw) * back;
        double ey = this.getY() + this.getBbHeight() * 0.75D;
        double ez = this.getZ() - Math.cos(yaw) * back;
        if (wreck != WRECK_NONE && this.sinksAsWreck() && this.wreckSubmerged()) {
            // A sunk boat: no fire under water, only air escaping (the server sends the sinking's bubbles).
            if (random.nextInt(3) == 0) {
                level.addParticle(ParticleTypes.BUBBLE, this.getX() + (random.nextDouble() - 0.5D) * this.getBbWidth(),
                        this.getY() + this.getBbHeight() * 0.6D, this.getZ() + (random.nextDouble() - 0.5D) * this.getBbWidth(), 0.0D, 0.08D, 0.0D);
            }
            return;
        }
        // Real smoke and flame (SmokeFx: the blasts' soft lit puffs), not vanilla's sprites (the user's review,
        // 2026-11-19): grey from a hit engine, dark when badly hurt, then fire under a thick black column; a burning
        // hulk is ablaze along its length.
        Vec3 engine = new Vec3(ex, ey, ez);
        if (wreck == WRECK_BURNING) {
            double w = this.getBbWidth();
            for (int i = 0; i < 3; i++) {
                Vec3 at = new Vec3(this.getX() + (random.nextDouble() - 0.5D) * w, this.getY() + random.nextDouble() * this.getBbHeight() * 0.7D,
                        this.getZ() + (random.nextDouble() - 0.5D) * w);
                ttv.migami.jeg.vehicle.effect.SmokeFx.emit(level, at, new Vec3(0.0D, 0.05D, 0.0D), ttv.migami.jeg.vehicle.effect.SmokeFx.FIRE, 1.0F + (float) w * 0.15F);
            }
            ttv.migami.jeg.vehicle.effect.SmokeFx.emit(level, engine.add((random.nextDouble() - 0.5D) * w * 0.5D, 0.2D, (random.nextDouble() - 0.5D) * w * 0.5D),
                    new Vec3((random.nextDouble() - 0.5D) * 0.03D, 0.12D, (random.nextDouble() - 0.5D) * 0.03D), ttv.migami.jeg.vehicle.effect.SmokeFx.BLACK, 1.0F + (float) w * 0.2F);
            if (random.nextInt(8) == 0) {
                level.addParticle(ParticleTypes.LAVA, ex, ey, ez, 0.0D, 0.0D, 0.0D);
            }
            return;
        }
        if (wreck == WRECK_GOING_DOWN || ratio < 0.15F) {
            for (int i = 0; i < 2; i++) {
                ttv.migami.jeg.vehicle.effect.SmokeFx.emit(level, engine.add((random.nextDouble() - 0.5D) * 0.6D, 0.0D, (random.nextDouble() - 0.5D) * 0.6D),
                        new Vec3(0.0D, 0.05D, 0.0D), ttv.migami.jeg.vehicle.effect.SmokeFx.FIRE, 0.9F);
            }
            ttv.migami.jeg.vehicle.effect.SmokeFx.emit(level, engine.add(0.0D, 0.3D, 0.0D),
                    new Vec3((random.nextDouble() - 0.5D) * 0.03D, 0.1D, (random.nextDouble() - 0.5D) * 0.03D), ttv.migami.jeg.vehicle.effect.SmokeFx.BLACK, 1.0F);
            return;
        }
        if (ratio < 0.35F) {
            ttv.migami.jeg.vehicle.effect.SmokeFx.emit(level, engine, new Vec3((random.nextDouble() - 0.5D) * 0.03D, 0.08D,
                    (random.nextDouble() - 0.5D) * 0.03D), ttv.migami.jeg.vehicle.effect.SmokeFx.DARK, 1.0F);
            if (random.nextInt(6) == 0) {
                for (int i = 0; i < 5; i++) {
                    level.addParticle(ParticleTypes.ELECTRIC_SPARK, ex, ey, ez, (random.nextDouble() - 0.5D) * 0.5D,
                            random.nextDouble() * 0.35D, (random.nextDouble() - 0.5D) * 0.5D);
                }
            }
            return;
        }
        // A grey plume from a hit engine, plain to see from a distance.
        if (this.tickCount % 2 == 0) {
            ttv.migami.jeg.vehicle.effect.SmokeFx.emit(level, new Vec3(ex, ey, ez), new Vec3((random.nextDouble() - 0.5D) * 0.02D, 0.06D,
                    (random.nextDouble() - 0.5D) * 0.02D), ttv.migami.jeg.vehicle.effect.SmokeFx.GREY, 0.9F);
        }
    }

    /**
     * Whether destruction leaves a wreck instead of vanishing on the spot. Aircraft go down burning; land vehicles and
     * guns cook off where they stand (smoke and sparks, then the fireball) and burn as a charred hulk before breaking
     * apart; boats burn on the water, their fuel goes up, and they sink ({@link #sinksAsWreck()}).
     */
    protected boolean goesDownAsWreck() {
        return true;
    }

    /** A boat's wreck sinks stern first after its fuel goes up, rather than burning where it lies (tickSinkingWreck). */
    public boolean sinksAsWreck() {
        return this.vehicleData().defaults().vehicleType() == VehicleType.BOAT;
    }

    /** A vehicle that never leaves the ground: its wreck cooks off where it stands rather than spinning down. */
    private boolean wrecksOnTheGround() {
        VehicleType type = this.vehicleData().defaults().vehicleType();
        return type == VehicleType.LAND || type == VehicleType.ARTILLERY;
    }

    /** WRECK_NONE while intact, else WRECK_GOING_DOWN or WRECK_BURNING. */
    public int wreckState() {
        return this.entityData.get(DATA_WRECK);
    }

    /** Destroyed, and now only a wreck: it cannot be boarded, repaired or damaged any further. */
    public boolean isWrecked() {
        return this.wreckState() != WRECK_NONE;
    }

    private void tickWreck(ServerLevel level) {
        this.wreckTicks++;
        if (this.wreckState() == WRECK_GOING_DOWN) {
            boolean grounded = this.onGround() || this.verticalCollisionBelow || this.isInWater();
            boolean hit = this.wreckStartedGrounded
                    ? this.wreckTicks >= WRECK_COOK_OFF_TICKS
                    : this.wreckTicks > 2 && (grounded || this.horizontalCollision);
            if (hit || this.wreckTicks >= WRECK_MAX_FALL_TICKS) {
                this.explodeWreck(level);
                return;
            }
            // Out of control: the tail spins up, the nose drops and it falls, the rotor winding down.
            Vec3 velocity = this.getDeltaMovement();
            velocity = new Vec3(velocity.x * 0.97D, Math.max(velocity.y - WRECK_GRAVITY, -WRECK_MAX_FALL_SPEED), velocity.z * 0.97D);
            if (grounded) {
                // A boat burning on the water loses way gently; a hull on the ground stops short.
                double keep = this.sinksAsWreck() && this.isInWater() ? 0.92D : 0.5D;
                velocity = new Vec3(velocity.x * keep, Math.max(velocity.y, 0.0D), velocity.z * keep);
            }
            if (!this.wreckStartedGrounded && this.isJet()) {
                velocity = new Vec3(this.getDeltaMovement().x * 0.995D, Math.max(this.getDeltaMovement().y - WRECK_GRAVITY * 0.6D, -2.4D), this.getDeltaMovement().z * 0.995D);
                this.destroyRot = Math.min(12.0F, this.destroyRot + 0.4F);
                this.xRotO = this.getXRot();
                this.setXRot(Mth.lerp(0.04F, this.getXRot(), 50.0F));
                // It rolls towards the wing it lost (the right one: positive roll).
                this.setRoll(this.roll() + this.destroyRot);
            } else if (!this.wreckStartedGrounded) {
                this.destroyRot = Math.min(WRECK_MAX_SPIN, this.destroyRot + 0.7F);
                this.yRotO = this.getYRot();
                this.setYRot(this.getYRot() + this.destroyRot);
                this.xRotO = this.getXRot();
                this.setXRot(Mth.lerp(0.05F, this.getXRot(), 28.0F));
                this.setRoll(Mth.lerp(0.05F, this.roll(), 18.0F));
            }
            float rotor = this.propellerSpeed() * 0.97F;
            this.entityData.set(DATA_PROPELLER_SPEED, rotor);
            this.entityData.set(DATA_PROPELLER_ROT, this.propellerRot() + this.rotorTurnPerTick(rotor));
            this.setDeltaMovement(velocity);
            this.move(MoverType.SELF, velocity);
            return;
        }
        if (this.sinksAsWreck()) {
            this.tickSinkingWreck(level);
            return;
        }
        // Burning hulk: settles where it came down, then breaks apart.
        Vec3 velocity = this.onGround() ? Vec3.ZERO : new Vec3(0.0D, Math.max(this.getDeltaMovement().y - WRECK_GRAVITY, -WRECK_MAX_FALL_SPEED), 0.0D);
        this.setDeltaMovement(velocity);
        if (velocity.lengthSqr() > 0.0D) {
            this.move(MoverType.SELF, velocity);
        }
        if (this.wreckTicks % 25 == 0) {
            level.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.FIRE_AMBIENT, SoundSource.NEUTRAL, 1.6F, 0.7F + this.random.nextFloat() * 0.3F);
        }
        if (this.wreckTicks >= WRECK_BURN_TICKS) {
            this.breakUpWreck(level, false);
        }
    }

    /** How long a boat's wreck burns afloat, settling by the stern, before it goes under; and lies on the bottom. */
    private static final int SINK_AFLOAT_TICKS = 50, SINK_REST_TICKS = 160, SINK_MAX_TICKS = 900;
    private int wreckRestTicks;

    /** Whether the wreck's hull (its middle) is under water. */
    public boolean wreckSubmerged() {
        return this.level().getFluidState(BlockPos.containing(this.getX(), this.getY() + this.getBbHeight() * 0.6D, this.getZ()))
                .is(net.minecraft.tags.FluidTags.WATER);
    }

    /**
     * A boat after its fuel went up: it burns on the water while it floods, settling by the stern and listing; then it
     * goes under, stern first, sinking at about half a block a second with air bubbling up, settles on the bottom and
     * breaks up there. Out of water (beached), it burns out as a land wreck does.
     */
    private void tickSinkingWreck(ServerLevel level) {
        boolean water = this.isInWater() || this.wreckSubmerged();
        if (!water) {
            Vec3 velocity = this.onGround() ? Vec3.ZERO : new Vec3(0.0D, Math.max(this.getDeltaMovement().y - WRECK_GRAVITY, -WRECK_MAX_FALL_SPEED), 0.0D);
            this.setDeltaMovement(velocity);
            if (velocity.lengthSqr() > 0.0D) this.move(MoverType.SELF, velocity);
            if (this.wreckTicks % 25 == 0) {
                level.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.FIRE_AMBIENT, SoundSource.NEUTRAL, 1.6F, 0.7F + this.random.nextFloat() * 0.3F);
            }
            if (this.wreckTicks >= WRECK_BURN_TICKS) this.breakUpWreck(level, false);
            return;
        }
        boolean afloat = this.wreckTicks < SINK_AFLOAT_TICKS;
        boolean submerged = this.wreckSubmerged();
        // Settling as it floods, then going down; stopped by the bottom.
        double sink = afloat ? -0.006D : -0.03D;
        Vec3 drift = this.getDeltaMovement();
        Vec3 velocity = new Vec3(drift.x * 0.9D, this.onGround() ? 0.0D : sink, drift.z * 0.9D);
        this.setDeltaMovement(velocity);
        this.move(MoverType.SELF, velocity);
        // Down by the stern (bow up) and listing, more as it floods; it levels a little on the bottom.
        float bow = this.onGround() ? -8.0F : afloat ? -6.0F : -20.0F;
        this.xRotO = this.getXRot();
        this.setXRot(Mth.lerp(0.03F, this.getXRot(), bow));
        this.setRoll(Mth.lerp(0.03F, this.roll(), this.onGround() ? 6.0F : 14.0F));
        if (this.wreckTicks == SINK_AFLOAT_TICKS) {
            // Going under: the water closes over it.
            level.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.GENERIC_SPLASH, SoundSource.NEUTRAL, 2.0F, 0.6F);
            level.sendParticles(ParticleTypes.SPLASH, this.getX(), this.getY() + this.getBbHeight() * 0.5D, this.getZ(), 60, 1.6D, 0.2D, 1.6D, 0.2D);
        }
        if (!afloat && !this.onGround()) {
            // Air coming out of the hull as it sinks.
            level.sendParticles(ParticleTypes.BUBBLE_COLUMN_UP, this.getX(), this.getY() + this.getBbHeight() * 0.5D, this.getZ(), 6, 0.9D, 0.3D, 0.9D, 0.05D);
            if (this.wreckTicks % 16 == 0) {
                level.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT, SoundSource.NEUTRAL, 1.4F, 0.7F + this.random.nextFloat() * 0.2F);
            }
        } else if (submerged && this.wreckTicks % 5 == 0) {
            level.sendParticles(ParticleTypes.BUBBLE, this.getX(), this.getY() + this.getBbHeight() * 0.5D, this.getZ(), 3, 0.8D, 0.2D, 0.8D, 0.02D);
        }
        if (!submerged && this.wreckTicks % 25 == 0) {
            level.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.FIRE_AMBIENT, SoundSource.NEUTRAL, 1.6F, 0.7F + this.random.nextFloat() * 0.3F);
        }
        if (this.onGround() && !afloat) {
            this.wreckRestTicks++;
        }
        if (this.wreckRestTicks >= SINK_REST_TICKS || this.wreckTicks >= SINK_MAX_TICKS) {
            this.breakUpWreck(level, true);
        }
    }

    /** The wreck breaks apart: under water in a last rush of air; on land in a burst of smoke and embers. */
    private void breakUpWreck(ServerLevel level, boolean underwater) {
        if (underwater) {
            level.sendParticles(ParticleTypes.BUBBLE_COLUMN_UP, this.getX(), this.getY() + 0.6D, this.getZ(), 40, 1.2D, 0.4D, 1.2D, 0.1D);
            level.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.BUBBLE_COLUMN_UPWARDS_INSIDE, SoundSource.NEUTRAL, 1.5F, 0.6F);
        } else {
            ttv.migami.jeg.network.SmokeScreenPayload.send(level, this.position(), 2.5F, 50, 256.0D);
            level.sendParticles(ParticleTypes.LAVA, this.getX(), this.getY() + 0.6D, this.getZ(), 12, 0.8D, 0.3D, 0.8D, 0.0D);
            level.playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.FIRE_EXTINGUISH, SoundSource.NEUTRAL, 1.5F, 0.6F);
        }
        this.discard();
    }

    /** The fuel and munitions go up: a fireball where the wreck hit, what was aboard thrown clear, then it burns. */
    private void explodeWreck(ServerLevel level) {
        Vec3 at = this.position().add(0.0D, this.getBbHeight() * 0.4D, 0.0D);
        var destroy = this.vehicleData().defaults().destroy();
        float power = destroy.explodes() ? destroy.explosionPower() : 0.0F;
        if (this.isJet()) {
            // Wreckage strewn round the fireball.
            level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,
                            net.minecraft.world.level.block.Blocks.IRON_BLOCK.defaultBlockState()),
                    at.x, at.y, at.z, 160, 6.0D, 2.0D, 6.0D, 0.7D);
            level.sendParticles(ParticleTypes.LAVA, at.x, at.y, at.z, 40, 5.0D, 1.0D, 5.0D, 0.0D);
        }
        // Drawn by clients like a missile's blast (fireball, smoke column, shockwave, boom as it reaches them).
        MissileBlastPayload blast = new MissileBlastPayload(at, Math.max(3.0F, power * 1.5F), Math.max(4.0F, power * 2.0F), true, true);
        for (ServerPlayer player : level.players()) {
            if (player.position().distanceToSqr(at) < WRECK_BLAST_VISIBLE_RANGE * WRECK_BLAST_VISIBLE_RANGE
                    && ServerPlayNetworking.canSend(player, MissileBlastPayload.TYPE)) {
                ServerPlayNetworking.send(player, blast);
            }
        }
        if (power > 0.0F) {
            level.explode(this, null, null, at.x, at.y, at.z, power, false, ExplosionInteraction.MOB,
                    ParticleTypes.SMOKE, ParticleTypes.SMOKE, net.minecraft.util.random.WeightedList.of(), net.minecraft.core.Holder.direct(SoundEvents.EMPTY));
        }
        this.spillCargo(level);
        this.entityData.set(DATA_WRECK, WRECK_BURNING);
        this.entityData.set(DATA_PROPELLER_SPEED, 0.0F);
        this.wreckTicks = 0;
        this.setDeltaMovement(Vec3.ZERO);
    }

    /** Throws everything in the vehicle's inventory out around it, so nothing aboard is lost with it. */
    private void spillCargo(ServerLevel level) {
        double y = this.getY() + this.getBbHeight() * 0.5D;
        for (int slot = 0; slot < this.inventory.getContainerSize(); slot++) {
            ItemStack stack = this.inventory.removeItemNoUpdate(slot);
            if (stack.isEmpty()) {
                continue;
            }
            net.minecraft.world.entity.item.ItemEntity item = new net.minecraft.world.entity.item.ItemEntity(level, this.getX(), y, this.getZ(), stack);
            double angle = this.random.nextDouble() * Math.PI * 2.0D;
            double speed = 0.15D + this.random.nextDouble() * 0.25D;
            item.setDeltaMovement(Math.cos(angle) * speed, 0.25D + this.random.nextDouble() * 0.25D, Math.sin(angle) * speed);
            item.setPickUpDelay(20);
            level.addFreshEntity(item);
        }
        this.inventory.setChanged();
    }

    public void destroyFromEnemyCrewLoss() {
        if (!this.level().isClientSide() && !this.isRemoved() && this.isEnemyAiVehicle()) {
            this.destroyVehicle();
        }
    }

    private ArmorHit applyVehicleArmor(DamageSource source, float amount, OBBInfo.Part hitPart) {
        if (!(source.getDirectEntity() instanceof BulletEntity bullet)) {
            if (source.is(ModDamageTypes.VEHICLE_STRIKE)) {
                VehiclePartArmorProfile armor = this.vehicleData().defaults().armor().forPart(hitPart);
                float armorMultiplier = Mth.clamp(1.05F - armor.rating() * 0.07F, 0.32F, 1.05F);
                return new ArmorHit(amount * armorMultiplier, true);
            }
            return new ArmorHit(amount, true);
        }
        VehiclePartArmorProfile armor = this.vehicleData().defaults().armor().forPart(hitPart);
        BallisticProtection.IntrinsicArmorProfile intrinsic = new BallisticProtection.IntrinsicArmorProfile(
                armor.rating(),
                armor.undermatchMultiplier(),
                armor.overmatchMultiplier()
        );
        BallisticProtection.BallisticResult result = BallisticProtection.applyToIntrinsicArmor(
                amount,
                bullet.getGunStats(),
                intrinsic,
                BallisticProtection.isRocketDirectHit(bullet.getGunStats())
        );
        return new ArmorHit(result.finalDamage(), !result.armorApplied() || result.overmatched());
    }

    private void applyPassengerLeakDamage(DamageSource source, float finalDamage, OBBInfo.Part hitPart, boolean penetrated) {
        VehiclePartArmorProfile armor = this.vehicleData().defaults().armor().forPart(hitPart);
        float leakMultiplier = armor.passengerLeakMultiplier();
        if (leakMultiplier <= 0.0F || this.getPassengers().isEmpty()) {
            return;
        }
        if (source.is(ModDamageTypes.VEHICLE_STRIKE) && source.getDirectEntity() == this
                && finalDamage < this.maxVehicleHealth() * SELF_STRIKE_PASSENGER_LEAK_MIN_RATIO) {
            return;
        }
        Entity sourceEntity = source.getEntity();
        Entity directEntity = source.getDirectEntity();
        for (int index = 0; index < this.getPassengers().size(); index++) {
            Entity passenger = this.getPassengers().get(index);
            if (!(passenger instanceof LivingEntity living) || passenger == sourceEntity || passenger == directEntity) {
                continue;
            }
            SeatInfo seat = this.seatForPassenger(passenger, index);
            if (seat.enclosed()) {
                continue;
            }
            ttv.migami.jeg.vehicle.util.PillagerPlayerDamage.from(source).hurt(living, source, finalDamage * leakMultiplier);
        }
    }

    private SeatInfo seatForPassenger(int index) {
        var seats = this.vehicleData().defaults().seats();
        if (index >= 0 && index < seats.size()) {
            return seats.get(index);
        }
        return SeatInfo.DRIVER;
    }

    private SeatInfo seatForPassenger(Entity passenger, int fallbackIndex) {
        return this.seatForPassenger(this.seatIndexForPassenger(passenger, fallbackIndex));
    }

    /** The seat a passenger sits in (its index in the vehicle data), or -1 if it isn't aboard. */
    public int seatOf(Entity passenger) {
        int index = this.getPassengers().indexOf(passenger);
        return index < 0 ? -1 : this.seatIndexForPassenger(passenger, index);
    }

    private int seatIndexForPassenger(Entity passenger, int fallbackIndex) {
        int seatCount = this.vehicleData().defaults().seats().size();
        int assignedSeat = this.seatAssignments.getOrDefault(passenger.getUUID(), fallbackIndex);
        if (assignedSeat >= 0 && assignedSeat < seatCount) {
            return assignedSeat;
        }
        return Mth.clamp(fallbackIndex, 0, Math.max(0, seatCount - 1));
    }

    public int getSeatIndex(Entity passenger) {
        return this.seatIndexForPassenger(passenger, this.getPassengers().indexOf(passenger));
    }

    /**
     * Whether a mob rides in a seat that shows it under a roof (an enclosed seat that is drawn): it sits no higher than a
     * player (positionRider), and a villager, which has no seated pose of its own, is drawn from the waist up
     * (VillagerModelSeatedMixin).
     */
    public boolean seatsMobInCab(Entity passenger) {
        int index = this.getPassengers().indexOf(passenger);
        if (index < 0 || passenger instanceof Player) {
            return false;
        }
        SeatInfo seat = this.seatForPassenger(passenger, index);
        return seat.enclosed() && !seat.hidePassenger();
    }

    /**
     * How many ride in the cab's seats (the enclosed ones), for doors that swing only when someone gets in or out of the
     * cab: the pickup's doors swung open for a gunner climbing into the bed (2026-11-26).
     */
    public int cabOccupants() {
        return this.cabOccupants(0);
    }

    private final java.util.Map<Integer, Integer> clientCabPassengerSides = new java.util.HashMap<>();
    private boolean clientCabTrackingInitialized;
    private int clientLeftCabDoorEvents;
    private int clientRightCabDoorEvents;

    private void updateClientCabDoorEvents() {
        if (!this.vehicleDataId().getPath().startsWith("pickup")) {
            return;
        }
        java.util.Map<Integer, Integer> current = new java.util.HashMap<>();
        for (int index = 0; index < this.getPassengers().size(); index++) {
            Entity passenger = this.getPassengers().get(index);
            SeatInfo seat = this.seatForPassenger(passenger, index);
            int side = seat.enclosed() ? (seat.x() >= 0.0D ? 1 : -1) : 0;
            current.put(passenger.getId(), side);
        }
        if (!this.clientCabTrackingInitialized) {
            this.clientCabPassengerSides.putAll(current);
            this.clientCabTrackingInitialized = true;
            return;
        }
        for (var entry : current.entrySet()) {
            if (!this.clientCabPassengerSides.containsKey(entry.getKey())) {
                int side = entry.getValue();
                if (side > 0) this.clientLeftCabDoorEvents++;
                else if (side < 0) this.clientRightCabDoorEvents++;
            }
        }
        for (var entry : this.clientCabPassengerSides.entrySet()) {
            if (!current.containsKey(entry.getKey())) {
                int side = entry.getValue();
                if (side > 0) this.clientLeftCabDoorEvents++;
                else if (side < 0) this.clientRightCabDoorEvents++;
            }
        }
        this.clientCabPassengerSides.clear();
        this.clientCabPassengerSides.putAll(current);
    }

    /**
     * Client: monotonic count of board/dismount events for a pickup cab door side (+1 left, -1 right, 0 both).
     * Internal seat changes keep the rider in {@code getPassengers()}, so doors never open when sliding seats.
     */
    public int cabDoorEvents(int side) {
        if (side > 0) return this.clientLeftCabDoorEvents;
        if (side < 0) return this.clientRightCabDoorEvents;
        return this.clientLeftCabDoorEvents + this.clientRightCabDoorEvents;
    }

    /**
     * Riders in the enclosed seats on one side of the cab: {@code side} 1 the left (seat x at or above 0, the driver's
     * door in the pickup), -1 the right, 0 both. Each cab door opens only for its own side's riders (the user's review,
     * 2026-12-03: both doors swung open for the driver).
     */
    public int cabOccupants(int side) {
        int count = 0;
        for (int index = 0; index < this.getPassengers().size(); index++) {
            SeatInfo seat = this.seatForPassenger(this.getPassengers().get(index), index);
            if (seat.enclosed() && (side == 0 || (seat.x() >= 0.0D ? 1 : -1) == side)) {
                count++;
            }
        }
        return count;
    }

    @Nullable
    public Entity passengerForSeat(int seatIndex) {
        for (int index = 0; index < this.getPassengers().size(); index++) {
            Entity passenger = this.getPassengers().get(index);
            if (this.seatIndexForPassenger(passenger, index) == seatIndex) {
                return passenger;
            }
        }
        return null;
    }

    private boolean isSeatOccupied(int seatIndex, @Nullable Entity except) {
        if (this.seatBlocked(seatIndex)) {
            return true;
        }
        for (int index = 0; index < this.getPassengers().size(); index++) {
            Entity passenger = this.getPassengers().get(index);
            if (passenger != except && this.seatIndexForPassenger(passenger, index) == seatIndex) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether shots are tested against the fitted collision boxes instead of the entity's whole box. A land vehicle's
     * entity box encloses every part at any yaw, so it registers hits in the empty space around the hull; turn this on
     * once the vehicle's boxes are fitted to its model (see docs/vehicle-development-guide.md).
     */
    public boolean preciseHitbox() {
        if (!this.vehicleData().defaults().obb().breakableParts().isEmpty()) return true;
        return switch (this.vehicleDataId().getPath()) {
            // Data-configured vehicles whose collision boxes are fitted to the model (the LAV-25's seven, the LAV-AD's eight).
            case "lav25", "lavad", "ac130" -> true;
            default -> false;
        };
    }

    /**
     * Whether the segment passes through this vehicle, so nothing on one side can see the other: the same shape a
     * bullet strikes (its fitted boxes when {@link #preciseHitbox()}, else its entity box), so a gun never sees what
     * its rounds would only bury in the hull (a pickup's fitted bed box let a sentry see a zombie over the tailgate and
     * empty its bursts into the truck).
     */
    public boolean blocksSight(Vec3 from, Vec3 to) {
        if (this.preciseHitbox()) {
            return this.clipHitbox(from, to, 0.05D) != null;
        }
        AABB box = this.getBoundingBox();
        return box.contains(from) || box.contains(to) || box.clip(from, to).isPresent();
    }

    /** Where the segment first enters one of the fitted collision boxes (grown by {@code inflate}), or null. */
    @Nullable
    public Vec3 clipHitbox(Vec3 start, Vec3 end, double inflate) {
        Vec3 localStart = this.toLocalVehiclePosition(start);
        Vec3 localEnd = this.toLocalVehiclePosition(end);
        double length = localEnd.subtract(localStart).length();
        if (length < 1.0E-9D) {
            return null;
        }
        double best = Double.MAX_VALUE;
        for (OBBInfo.Box box : this.obbBoxes()) {
            AABB local = new AABB(box.x() - box.halfWidth(), box.y() - box.halfHeight(), box.z() - box.halfDepth(),
                    box.x() + box.halfWidth(), box.y() + box.halfHeight(), box.z() + box.halfDepth()).inflate(inflate);
            // A box on the turret or barrel is tested in its own rest frame; the move is rigid, so the share of the
            // segment where it enters is the same in every frame.
            Vec3 boxStart = this.toBoxRestFrame(box, localStart);
            Vec3 boxEnd = this.toBoxRestFrame(box, localEnd);
            Vec3 hit = local.contains(boxStart) ? boxStart : local.clip(boxStart, boxEnd).orElse(null);
            if (hit != null) {
                best = Math.min(best, hit.distanceTo(boxStart) / length);
            }
        }
        return best == Double.MAX_VALUE ? null : start.add(end.subtract(start).scale(best));
    }

    @Nullable
    private OBBInfo.Box breakableImpact(DamageSource source) {
        Vec3 point = source.getSourcePosition();
        if (point == null) return null;
        Vec3 hull = this.toLocalVehiclePosition(point);
        OBBInfo.Box fallback = null;
        for (var box : this.obbBoxes()) {
            Vec3 p = this.toBoxRestFrame(box, hull);
            // clipHitbox expands fitted boxes by 0.05 blocks for projectiles.
            if (Math.abs(p.x - box.x()) <= box.halfWidth() + 0.05001
                    && Math.abs(p.y - box.y()) <= box.halfHeight() + 0.05001
                    && Math.abs(p.z - box.z()) <= box.halfDepth() + 0.05001) {
                if (box.breakable() >= 0) return box;
                if (fallback == null) fallback = box;
            }
        }
        return fallback;
    }

    private OBBInfo.Part estimateHitPart(DamageSource source) {
        Entity direct = source.getDirectEntity();
        if (direct == null) {
            return OBBInfo.Part.BODY;
        }
        Vec3 hullLocal = this.toLocalVehiclePosition(direct.position());
        for (OBBInfo.Box box : this.obbBoxes()) {
            Vec3 local = this.toBoxRestFrame(box, hullLocal);
            if (Math.abs(local.x - box.x()) <= box.halfWidth()
                    && Math.abs(local.y - box.y()) <= box.halfHeight()
                    && Math.abs(local.z - box.z()) <= box.halfDepth()) {
                return box.part();
            }
        }
        Vec3 local = hullLocal;
        if (local.y < 0.65D && Math.abs(local.x) > 0.35D) {
            return local.x < 0.0D ? OBBInfo.Part.WHEEL_LEFT : OBBInfo.Part.WHEEL_RIGHT;
        }
        if (local.y < 0.9D && local.z < -0.35D) {
            return OBBInfo.Part.MAIN_ENGINE;
        }
        return OBBInfo.Part.BODY;
    }

    private Vec3 toLocalVehiclePosition(Vec3 worldPosition) {
        if (!this.vehicleData().defaults().obb().breakableParts().isEmpty() && this.usesVehiclePoseTransform()) {
            Vector4d point = this.localToWorld(1F).invert().transform(new Vector4d(worldPosition.x, worldPosition.y, worldPosition.z, 1));
            return new Vec3(point.x, point.y, point.z);
        }
        double dx = worldPosition.x - this.getX();
        double dy = worldPosition.y - this.getY();
        double dz = worldPosition.z - this.getZ();
        double yaw = Math.toRadians(this.getYRot());
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        return new Vec3(dx * cos + dz * sin, dy, -dx * sin + dz * cos);
    }

    /**
     * A hull-local point carried into a box's rest frame (turret yaw 0, barrel level), where the box's data is written
     * (OBBInfo.Follows). The same turret and barrel geometry places the muzzle (articulatedBarrelPosition).
     */
    private Vec3 toBoxRestFrame(OBBInfo.Box box, Vec3 hullLocal) {
        if (box.followsHull()) {
            return hullLocal;
        }
        var turret = this.vehicleData().defaults().turret();
        Vec3 origin = new Vec3(turret.originX(), turret.originY(), turret.originZ());
        Vec3 turretLocal = this.rotateLocalOffsetByYaw(hullLocal.x - origin.x, hullLocal.y - origin.y, hullLocal.z - origin.z, this.turretYaw());
        if (box.follows() == OBBInfo.Follows.BARREL) {
            Vec3 pivot = new Vec3(turret.barrelX(), turret.barrelY(), turret.barrelZ());
            double pitch = Math.toRadians(this.turretPitch());
            double cos = Math.cos(pitch);
            double sin = Math.sin(pitch);
            double y = turretLocal.y - pivot.y;
            double z = turretLocal.z - pivot.z;
            turretLocal = new Vec3(turretLocal.x, pivot.y + y * cos + z * sin, pivot.z - y * sin + z * cos);
        }
        return origin.add(turretLocal);
    }

    /** A point of a box's rest frame carried to where the turret and barrel hold it now, in hull-local coordinates. */
    private Vec3 fromBoxRestFrame(OBBInfo.Box box, Vec3 rest) {
        return this.fromBoxRestFrame(box, rest, this.turretYaw(), this.turretPitch());
    }

    private Vec3 fromBoxRestFrame(OBBInfo.Box box, Vec3 rest, float turretYaw, float turretPitch) {
        if (box.followsHull()) {
            return rest;
        }
        var turret = this.vehicleData().defaults().turret();
        Vec3 origin = new Vec3(turret.originX(), turret.originY(), turret.originZ());
        Vec3 turretLocal = rest.subtract(origin);
        if (box.follows() == OBBInfo.Follows.BARREL) {
            Vec3 pivot = new Vec3(turret.barrelX(), turret.barrelY(), turret.barrelZ());
            double pitch = Math.toRadians(turretPitch);
            double cos = Math.cos(pitch);
            double sin = Math.sin(pitch);
            double y = turretLocal.y - pivot.y;
            double z = turretLocal.z - pivot.z;
            turretLocal = new Vec3(turretLocal.x, pivot.y + y * cos - z * sin, pivot.z + y * sin + z * cos);
        }
        return origin.add(this.rotateLocalOffsetByYaw(turretLocal.x, turretLocal.y, turretLocal.z, -turretYaw));
    }

    /**
     * The boxes as hull-aligned boxes where they stand now: a box on the turret or barrel becomes the hull-aligned
     * box round it as posed. Used for the block and entity envelopes, which only take hull-aligned boxes.
     */
    protected java.util.List<OBBInfo.Box> posedHullBoxes(java.util.List<OBBInfo.Box> boxes, boolean includeBarrel) {
        boolean allHull = true;
        for (int i = 0, n = boxes.size(); i < n; i++) {
            if (!boxes.get(i).followsHull()) {
                allHull = false;
                break;
            }
        }
        if (allHull) {
            return boxes;
        }
        java.util.ArrayList<OBBInfo.Box> posed = new java.util.ArrayList<>(boxes.size());
        for (OBBInfo.Box box : boxes) {
            if (box.followsHull()) {
                posed.add(box);
                continue;
            }
            if (box.follows() == OBBInfo.Follows.BARREL && !includeBarrel) {
                continue;
            }
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            double maxZ = Double.NEGATIVE_INFINITY;
            for (int corner = 0; corner < 8; corner++) {
                Vec3 at = this.fromBoxRestFrame(box, new Vec3(
                        box.x() + ((corner & 1) == 0 ? -box.halfWidth() : box.halfWidth()),
                        box.y() + ((corner & 2) == 0 ? -box.halfHeight() : box.halfHeight()),
                        box.z() + ((corner & 4) == 0 ? -box.halfDepth() : box.halfDepth())));
                minX = Math.min(minX, at.x);
                minY = Math.min(minY, at.y);
                minZ = Math.min(minZ, at.z);
                maxX = Math.max(maxX, at.x);
                maxY = Math.max(maxY, at.y);
                maxZ = Math.max(maxZ, at.z);
            }
            posed.add(new OBBInfo.Box(box.part(), (minX + maxX) * 0.5D, (minY + maxY) * 0.5D, (minZ + maxZ) * 0.5D,
                    (maxX - minX) * 0.5D, (maxY - minY) * 0.5D, (maxZ - minZ) * 0.5D));
        }
        return posed;
    }

    /** True when some box follows the turret or barrel, so the entity box must follow the aim. */
    private boolean hasTurretBoxes() {
        for (OBBInfo.Box box : this.obbBoxes()) {
            if (!box.followsHull()) {
                return true;
            }
        }
        return false;
    }

    private float boxesTurretYaw = Float.NaN;
    private float boxesTurretPitch = Float.NaN;

    /** Refits the entity box when the turret has moved, for vehicles with turret-following boxes. */
    private void followTurretWithEntityBox() {
        float yaw = this.turretYaw();
        float pitch = this.turretPitch();
        if (yaw == this.boxesTurretYaw && pitch == this.boxesTurretPitch || !this.hasTurretBoxes()) {
            return;
        }
        this.boxesTurretYaw = yaw;
        this.boxesTurretPitch = pitch;
        this.updateVehicleBoundingBox();
    }

    private void playPartCue(ServerLevel level, OBBInfo.Breakable part, boolean broken) {
        String cue = !broken ? "damage" : switch (part.id()) {
            case "rotor", "rotor_front", "rotor_rear", "tail_rotor" -> "shear";
            case "track_left", "track_right" -> "track";
            case "wheels_left", "wheels_right" -> "tyre";
            case "engine", "engine_left", "engine_right", "engine_1", "engine_2", "engine_3", "engine_4", "outboard" -> "engine";
            case "radar", "director", "fire_control", "sight" -> "spark";
            default -> switch (part.effect()) {
                case TRAVERSE, STEER -> "grind";
                case FIRE_RATE -> "clunk";
                default -> "tear";
            };
        };
        Vec3 at = this.position().add(this.vehiclePoseOffset(part.x(), part.y(), part.z(), 1F));
        var sound = ModSounds.ALL.get(Reference.id("vehicle.part." + cue)).get();
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, broken ? 2F : 1.25F, 1F);
    }

    private float setPartWear(OBBInfo.Breakable part, float wear) {
        // Repeated fractional hits can land just below a stage even at exactly its durability.
        if (wear >= 1F - 1.0E-5F) wear = 1F;
        else if (Math.abs(wear - 0.5F) <= 1.0E-5F) wear = 0.5F;
        if (this.partWear == null) this.partWear = new HashMap<>();
        this.partWear.put(part.id(), wear);
        return wear;
    }

    // Low 16 bits emit smoke, upper 16 bits also lose their bones and authority.
    private void syncPartStages() {
        int stages = 0;
        if (this.partWear != null) {
            var parts = this.vehicleData().defaults().obb().breakableParts();
            for (int i = 0; i < parts.size(); i++) {
                float wear = this.partWear.getOrDefault(parts.get(i).id(), 0F);
                if (wear >= 0.5F) stages |= 1 << i;
                if (wear >= 1F) stages |= 1 << (16 + i);
            }
        }
        if (this.entityData.get(DATA_PART_STAGES) != stages) this.entityData.set(DATA_PART_STAGES, stages);
    }

    public int damagedPartMask() {
        return this.entityData.get(DATA_PART_STAGES) & 0xffff;
    }

    public float partFireRate(int slot) {
        int mask = this.brokenPartMask();
        if (mask == 0) return 1F;
        var parts = this.vehicleData().defaults().obb().breakableParts();
        float rate = 1F;
        for (int bits = mask; bits != 0; bits &= bits - 1) {
            int i = Integer.numberOfTrailingZeros(bits);
            if (i >= parts.size()) break;
            var part = parts.get(i);
            if (part.effect() == OBBInfo.Effect.FIRE_RATE && part.coversSlot(slot)) rate *= part.remaining();
        }
        return Math.max(PART_EFFECT_FLOOR, rate);
    }

    public int brokenPartMask() {
        return this.entityData.get(DATA_PART_STAGES) >>> 16;
    }

    public float partAuthority(OBBInfo.Effect effect) {
        int mask = this.brokenPartMask();
        if (mask == 0) return 1F;
        if (mask != this.handlingMask) {
            if (this.handlingFactors == null) this.handlingFactors = new float[OBBInfo.Effect.values().length];
            java.util.Arrays.fill(this.handlingFactors, 1F);
            float pull = 0F;
            var parts = this.vehicleData().defaults().obb().breakableParts();
            for (int bits = mask; bits != 0; bits &= bits - 1) {
                int slot = Integer.numberOfTrailingZeros(bits);
                if (slot >= parts.size()) break;
                var part = parts.get(slot);
                this.handlingFactors[part.effect().ordinal()] *= part.remaining();
                if (part.effect() == OBBInfo.Effect.PULL) {
                    // Hull +x is the left side; steering right is positive.
                    pull += (part.x() > 0 ? -1F : part.x() < 0 ? 1F : 0F) * (1F - part.remaining());
                }
            }
            // Ground, boat and gun effects keep a floor so one lost part never takes the vehicle out of control.
            for (OBBInfo.Effect floored : new OBBInfo.Effect[]{OBBInfo.Effect.SPEED, OBBInfo.Effect.STEER,
                    OBBInfo.Effect.PULL, OBBInfo.Effect.TRAVERSE, OBBInfo.Effect.FIRE_RATE}) {
                this.handlingFactors[floored.ordinal()] = Math.max(PART_EFFECT_FLOOR, this.handlingFactors[floored.ordinal()]);
            }
            this.handlingPull = Mth.clamp(pull, -PART_PULL_LIMIT, PART_PULL_LIMIT);
            this.handlingMask = mask;
        }
        return this.handlingFactors[effect.ordinal()];
    }

    /** A dragging wheel or track's steady steer toward its side, as a share of full lock (negative left). */
    public float partPull() {
        if (this.brokenPartMask() == 0) return 0F;
        this.partAuthority(OBBInfo.Effect.PULL);
        return this.handlingPull;
    }

    /** Drive power left by broken ground and boat parts. */
    private double partDriveAuthority() {
        return this.partAuthority(OBBInfo.Effect.SPEED) * this.partAuthority(OBBInfo.Effect.PULL);
    }

    private void tickPartEffects() {
        int stages = this.entityData.get(DATA_PART_STAGES);
        int broken = stages >>> 16;
        int lost = broken & ~this.lastBroken;
        this.lastBroken = broken;
        int smoke = stages & 0xffff;
        if (smoke == 0 || (lost == 0 && (this.tickCount & 3) != 0) || this.isWrecked()) return;
        int next = smoke & (-1 << this.smokeCursor);
        int i = Integer.numberOfTrailingZeros(lost != 0 ? lost : next != 0 ? next : smoke);
        this.smokeCursor = i + 1;
        var parts = this.vehicleData().defaults().obb().breakableParts();
        if (i >= parts.size()) return;
        var part = parts.get(i);
        Vec3 at = this.position().add(this.vehiclePoseOffset(part.x(), part.y(), part.z(), 1F));
        boolean burning = (broken & (1 << i)) != 0 && !this.isInWater();
        SmokeFx.emit(this.level(), at, new Vec3(0, 0.075, 0), burning ? SmokeFx.BLACK : SmokeFx.GREY,
                burning ? 0.85F : 0.5F);
        if (burning) SmokeFx.emit(this.level(), at, new Vec3(0, 0.04, 0), SmokeFx.FIRE, 0.75F);
        if (lost != 0 && this.tickCount > 2) {
            for (int n = 0; n < 5; n++) {
                this.level().addParticle(ParticleTypes.CRIT, at.x, at.y, at.z,
                        this.random.nextGaussian() * .15, .1, this.random.nextGaussian() * .15);
            }
        }
    }

    private void applyPartDamage(OBBInfo.Part hitPart, float finalDamage) {
        VehiclePartArmorProfile armor = this.vehicleData().defaults().armor().forPart(hitPart);
        float partDamage = finalDamage * armor.partDamageMultiplier();
        switch (hitPart) {
            case WHEEL_LEFT -> this.leftWheelHealth = Math.max(0.0F, this.leftWheelHealth - partDamage);
            case WHEEL_RIGHT -> this.rightWheelHealth = Math.max(0.0F, this.rightWheelHealth - partDamage);
            case MAIN_ENGINE -> this.engineHealth = Math.max(0.0F, this.engineHealth - partDamage);
            case SUB_ENGINE -> this.subEngineHealth = Math.max(0.0F, this.subEngineHealth - partDamage);
            case TURRET -> this.turretHealth = Math.max(0.0F, this.turretHealth - partDamage);
            default -> {
            }
        }
        this.syncPartDamageFlags();
    }

    private void syncPartDamageFlags() {
        this.entityData.set(DATA_LEFT_WHEEL_DAMAGED, this.leftWheelHealth <= 0.0F);
        this.entityData.set(DATA_RIGHT_WHEEL_DAMAGED, this.rightWheelHealth <= 0.0F);
        this.entityData.set(DATA_ENGINE_DAMAGED, this.engineHealth <= 0.0F);
        this.entityData.set(DATA_SUB_ENGINE_DAMAGED, this.subEngineHealth <= 0.0F);
        this.entityData.set(DATA_TURRET_DAMAGED, this.turretHealth <= 0.0F);
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 hitLocation) {
        if (this.isWrecked() || this.isSlung()) {
            return InteractionResult.PASS;
        }
        if (this.consumeCarryOnPlacement(player)) {
            // This click put the player's carried mob aboard (or found no seat for it): it doesn't board the player too.
            return InteractionResult.SUCCESS_SERVER;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (stack.is(ModItems.REPAIR_KIT.get()) && !this.vehicleData().defaults().obb().breakableParts().isEmpty()) {
            if (this.level().isClientSide()) return InteractionResult.SUCCESS;
            if (this.repairWithTool(REPAIR_KIT_HULL_REPAIR, REPAIR_KIT_PART_REPAIR)) {
                if (!player.getAbilities().instabuild) stack.shrink(1);
                this.level().playSound(null, this.blockPosition(), SoundEvents.ANVIL_USE, SoundSource.PLAYERS, 0.5F, 1.3F);
            }
            return InteractionResult.CONSUME;
        }
        if (stack.getItem() instanceof RepairToolItem repairTool) {
            if (this.level().isClientSide()) {
                return InteractionResult.SUCCESS;
            }
            if (player instanceof ServerPlayer serverPlayer && this.level() instanceof ServerLevel serverLevel) {
                repairTool.useOnVehicle(serverLevel, serverPlayer, hand, stack, this);
                return InteractionResult.CONSUME;
            }
        }
        if (!this.level().isClientSide() && player.isShiftKeyDown() && stack.is(ModItems.CROWBAR.get()) && player instanceof ServerPlayer serverPlayer) {
            if (!this.getPassengers().isEmpty()) {
                serverPlayer.sendSystemMessage(Component.translatable("message.jeg.vehicle.occupied"));
                return InteractionResult.CONSUME;
            }
            ItemStack container = VehicleContainerBlockEntity.createItemFor(this);
            if (!serverPlayer.getInventory().add(container)) {
                serverPlayer.drop(container, false);
            }
            if (!serverPlayer.getAbilities().instabuild) {
                stack.hurtAndBreak(1, serverPlayer, hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
            }
            this.discard();
            return InteractionResult.CONSUME;
        }
        InteractionResult painted = this.tryPaint(player, hand, stack);
        if (painted != null) {
            return painted;
        }
        if (!this.level().isClientSide() && player.isShiftKeyDown() && player instanceof ServerPlayer serverPlayer) {
            serverPlayer.openMenu(this);
            return InteractionResult.CONSUME;
        }
        if (!this.level().isClientSide() && !player.isPassenger() && this.canBoardByUse(player)) {
            if (this.yardDriver != null) this.yardDriver.stopRiding();
            player.startRiding(this);
        }
        return this.level().isClientSide() ? InteractionResult.SUCCESS : InteractionResult.SUCCESS_SERVER;
    }

    protected boolean canBoardByUse(Player player) {
        return true;
    }

    /**
     * Right-clicking with a dye paints the vehicle that colour, using up the dye; a water bucket washes the paint off.
     * Returns null when the held item does neither, so the click goes on to board or open the vehicle.
     */
    @Nullable
    private InteractionResult tryPaint(Player player, InteractionHand hand, ItemStack stack) {
        net.minecraft.world.item.DyeColor dye = stack.get(net.minecraft.core.component.DataComponents.DYE);
        if (dye != null && stack.getItem() instanceof net.minecraft.world.item.DyeItem) {
            if (dye == this.paint()) {
                // Already that colour: keep the dye, and do not climb in either.
                return this.level().isClientSide() ? InteractionResult.SUCCESS : InteractionResult.SUCCESS_SERVER;
            }
            if (!this.level().isClientSide()) {
                this.setPaint(dye);
                this.level().playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.DYE_USE, SoundSource.PLAYERS, 1.0F, 1.0F);
                this.level().playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.SLIME_BLOCK_PLACE, SoundSource.PLAYERS, 0.6F, 0.8F);
                stack.consume(1, player);
            }
            return this.level().isClientSide() ? InteractionResult.SUCCESS : InteractionResult.SUCCESS_SERVER;
        }
        if (this.paint() != null && stack.is(net.minecraft.world.item.Items.WATER_BUCKET)) {
            if (!this.level().isClientSide()) {
                this.setPaint(null);
                this.level().playSound(null, this.getX(), this.getY(), this.getZ(), SoundEvents.GENERIC_SPLASH, SoundSource.PLAYERS, 0.8F, 1.0F);
            }
            return this.level().isClientSide() ? InteractionResult.SUCCESS : InteractionResult.SUCCESS_SERVER;
        }
        return null;
    }

    // The entity's name (kill messages, commands, the hold's title) is the vehicle's own, e.g. "BD-40 Bulldozer"; it was
    // "Vehicle Inventory" for every vehicle because MenuProvider and Entity share getDisplayName.
    @Override
    protected Component getTypeName() {
        return Component.translatable("entity." + this.vehicleDataId().getNamespace() + "." + this.vehicleDataId().getPath());
    }

    /** The hold key from a seat: the hold, unless the seat has a store of its own (a Chinook door gunner's ammo can). */
    public void openHoldFor(ServerPlayer player) {
        player.openMenu(this);
    }

    @Override
    @Nullable
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new VehicleMenu(containerId, playerInventory, this.inventory, this.vehicleContainerSlots(), this);
    }

    @Override
    public VehicleMenu.OpeningData getScreenOpeningData(ServerPlayer player) {
        return new VehicleMenu.OpeningData(this.vehicleContainerSlots(), this.toolSlotStart(), this.toolSlotCount(), this.getId());
    }

    /** First hold slot of a bay that feeds one of the vehicle's tools, shown and restricted in its menu; -1 for none. */
    public int toolSlotStart() {
        return -1;
    }

    /** How many slots that bay has. */
    public int toolSlotCount() {
        return 0;
    }

    public int vehicleContainerSlots() {
        VehicleContainerType containerType = this.vehicleData().defaults().containerType();
        return Math.min(containerType.slots(), this.inventory.getContainerSize());
    }

    @Override
    protected boolean canAddPassenger(Entity passenger) {
        if (this.isWrecked()) {
            return false;
        }
        if (this.isEnemyAiVehicle() && !passenger.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG)) {
            return false;
        }
        if (this.getPassengers().size() >= this.vehicleData().defaults().seats().size()) {
            return false;
        }
        // A mob (e.g. one placed by Carry On) only rides as a passenger, so it needs a free seat that isn't the pilot's.
        return canDrive(passenger) || this.firstFreePassengerSeat(passenger) >= 0;
    }

    // Transient, specific to this driver and this vehicle. No enemy crew or weapon permissions.
    @Nullable private LivingEntity yardDriver;

    public boolean boardOutpostDriver(net.minecraft.world.entity.monster.illager.Pillager guard) {
        if (this.level().isClientSide() || this.isVehicle() || this.isPassenger() || this.isWrecked()
                || this.yardDriver != null || guard.isPassenger() || guard.level() != this.level()
                || !this.entityTags().contains("jeg_outpost_vehicle")
                || !ttv.migami.jeg.outpost.Outposts.reservedDriver(guard, this)
                || this.getBoundingBox().distanceToSqr(guard.position()) > 4) return false;
        this.yardDriver = guard;
        if (guard.startRiding(this) && this.getControllingPassenger() == guard) return true;
        if (guard.getVehicle() == this) guard.stopRiding();
        this.yardDriver = null;
        return false;
    }

    private boolean canDrive(Entity rider) {
        return rider == this.yardDriver || canCrewVehicle(rider);
    }

    /** How far off an outpost crew's aim is, degrees (a pillager behind a mounted gun, firing on the move). */
    private static final float OUTPOST_CREW_AIM_ERROR = 2.5F;

    /** Server: what this vehicle's outpost driver is firing on, until when, with which weapon, and its aim's error. */
    @Nullable private Entity outpostFireTarget;
    private int outpostCrewShots;

    /** Server: rounds, rockets, shells and missiles its outpost driver has fired from it so far. */
    public int outpostCrewShots() {
        return this.outpostCrewShots;
    }

    /**
     * Server: tops up a single magazine on demand for weapons usable by {@code this.yardDriver} during an active
     * outpost sortie, only when a slot has no loaded rounds, no reserve ammo, and no reload already in progress.
     */
    public void outpostCrewEnsureAmmo(boolean immediateLoad) {
        LivingEntity driver = this.yardDriver;
        if (this.level().isClientSide() || driver == null || driver.getVehicle() != this || !this.hasVehicleWeapons()
                || this.isWrecked()) {
            return;
        }
        int seat = this.getSeatIndex(driver);
        var weapons = this.vehicleData().defaults().weapons();
        boolean loadNow = false;
        for (int slot = 0; slot < weapons.size(); slot++) {
            VehicleWeaponInfo weapon = weapons.get(slot);
            if (!this.weaponUsableBySeat(weapon, seat) || this.weaponLoadedAmmo(slot) > 0
                    || this.isWeaponSlotReloading(slot) || this.hasAmmo(weapon)) {
                continue;
            }
            GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
            int magazine = stats == null ? 0 : stats.magazineSize();
            this.addAmmoForAi(weapon.ammoId(), magazine > 0 ? magazine : 40);
            if (!immediateLoad && this.usesSharedVehicleReloadSystem(slot)) {
                this.startWeaponSlotReload(slot);
            } else {
                loadNow = true;
            }
        }
        if (loadNow) {
            this.reloadAiVehicleWeapons();
        }
    }
    private int outpostFireUntil;
    private int outpostFireSlot = -1;
    private float outpostErrorYaw;
    private float outpostErrorPitch;

    /**
     * Server: the vehicle's outpost driver ({@link #boardOutpostDriver}) fires its own weapons at {@code target} for the
     * next {@code ticks}: it picks the weapon for the target (a vehicle's main gun on a vehicle, HE or a machine gun on a
     * man, missiles only for what they are made for), lays the gun and pulls the trigger through the vehicle's ordinary
     * fire path, rounds, report and reload. A short belt or magazine is put in the hold when it has none, as an AI
     * crew's (JEG's raid vehicles) are. Returns whether it has a weapon to fire.
     */
    public boolean outpostCrewEngage(Entity target, int ticks) {
        LivingEntity driver = this.yardDriver;
        if (this.level().isClientSide() || driver == null || driver.getVehicle() != this || !this.hasVehicleWeapons()
                || this.isWrecked() || !target.isAlive()) {
            return false;
        }
        int seat = this.getSeatIndex(driver);
        int slot = this.outpostWeaponFor(target, seat);
        if (slot < 0 || !this.selectAiWeaponForSeat(seat, slot)) {
            return false;
        }
        VehicleWeaponInfo weapon = this.vehicleData().defaults().weapons().get(slot);
        if (!this.hasAmmo(weapon) && this.weaponLoadedAmmo(slot) <= 0) {
            GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
            int magazine = stats == null ? 0 : stats.magazineSize();
            this.addAmmoForAi(weapon.ammoId(), magazine > 0 ? magazine : 40);
            this.reloadAiVehicleWeapons();
        }
        if (target != this.outpostFireTarget || slot != this.outpostFireSlot) {
            this.sampleOutpostAimError();
        }
        this.outpostFireTarget = target;
        this.outpostFireSlot = slot;
        this.outpostFireUntil = this.tickCount + Math.max(1, ticks);
        return true;
    }

    private void sampleOutpostAimError() {
        var random = this.getRandom();
        this.outpostErrorYaw = (random.nextFloat() * 2.0F - 1.0F) * OUTPOST_CREW_AIM_ERROR;
        this.outpostErrorPitch = (random.nextFloat() * 2.0F - 1.0F) * OUTPOST_CREW_AIM_ERROR * 0.6F;
    }

    /** Server: the driver stops firing (the order ran out, or the target or the driver is gone). */
    public void outpostCrewCease() {
        LivingEntity driver = this.yardDriver;
        this.outpostFireTarget = null;
        this.outpostFireSlot = -1;
        if (driver != null && driver.getVehicle() == this) {
            this.setAiWeaponControl(driver, false, false);
        }
    }

    /** The weapon slot an outpost driver uses on {@code target} from {@code seat}, or -1. */
    private int outpostWeaponFor(Entity target, int seat) {
        var weapons = this.vehicleData().defaults().weapons();
        Entity root = target.getRootVehicle();
        boolean armour = root instanceof VehicleEntity;
        boolean air = root instanceof VehicleEntity vehicle && !vehicle.onGround()
                && (vehicle.vehicleData().defaults().vehicleType() == VehicleType.HELICOPTER
                || vehicle.vehicleData().defaults().vehicleType() == VehicleType.AIRCRAFT);
        int best = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int slot = 0; slot < weapons.size(); slot++) {
            VehicleWeaponInfo weapon = weapons.get(slot);
            if (!this.weaponUsableBySeat(weapon, seat) || VehicleWeaponStats.get(weapon.weaponId()) == null) {
                continue;
            }
            String path = weapon.weaponId().getPath();
            // Countermeasures and smoke never; an anti-aircraft missile only on what flies.
            if (path.endsWith("_cm") || path.endsWith("_gs") || path.contains("fim92") && !air) {
                continue;
            }
            boolean light = path.contains("machine_gun") || path.contains("coax") || path.endsWith("_hmg") || path.endsWith("_rws");
            boolean he = path.endsWith("_he");
            int score = -slot;
            if (armour) {
                score += (path.endsWith("_ap") || weapon.guided() ? 30 : 0) + (light ? -20 : 10);
            } else {
                score += (light ? 30 : 0) + (he ? 20 : 0) + (weapon.guided() ? -30 : 0);
            }
            if (air && (path.contains("fim92") || this instanceof ttv.migami.jeg.vehicle.entity.Mk42Entity
                    && weapon.weaponId().equals(ttv.migami.jeg.vehicle.entity.Mk42Entity.HE_WEAPON))) {
                score += 60;
            }
            if (score > bestScore) {
                bestScore = score;
                best = slot;
            }
        }
        return best;
    }

    /** Server, each tick of an outpost order: lay the gun and the driver's eyes on the target and hold or release fire. */
    private void tickOutpostFire() {
        LivingEntity driver = this.yardDriver;
        Entity target = this.outpostFireTarget;
        if (driver == null || driver.getVehicle() != this || target == null || !target.isAlive() || target.isRemoved()
                || target.level() != this.level() || this.tickCount >= this.outpostFireUntil || this.isWrecked()
                || this.level().getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
            this.outpostCrewCease();
            return;
        }
        int seat = this.getSeatIndex(driver);
        int slot = this.outpostFireSlot;
        if (!this.selectAiWeaponForSeat(seat, slot)) {
            this.outpostCrewCease();
            return;
        }
        VehicleWeaponInfo weapon = this.vehicleData().defaults().weapons().get(slot);
        GunStats stats = VehicleWeaponStats.get(weapon.weaponId());
        Vec3 muzzle = this.aiWeaponMuzzlePosition(slot);
        Entity root = target.getRootVehicle();
        Vec3 aim = root.getBoundingBox().getCenter();
        if (root == target) {
            aim = target.getBoundingBox().getCenter().add(0.0D, target.getBbHeight() * 0.15D, 0.0D);
        }
        // Lead what moves (its motion, or how far it moved since the last tick when its client flies it).
        Vec3 velocity = root.getDeltaMovement();
        Vec3 moved = new Vec3(root.getX() - root.xo, root.getY() - root.yo, root.getZ() - root.zo);
        if (moved.lengthSqr() > velocity.lengthSqr()) {
            velocity = moved;
        }
        double speed = stats == null ? 10.0D : Math.max(2.0D, stats.projectileSpeed());
        aim = aim.add(velocity.scale(aim.distanceTo(muzzle) / speed));
        Vec3 to = aim.subtract(muzzle);
        double horizontal = Math.sqrt(to.x * to.x + to.z * to.z);
        float worldYaw = (float) -Math.toDegrees(Math.atan2(to.x, to.z)) + this.outpostErrorYaw;
        float pitch = (float) -Math.toDegrees(Math.atan2(to.y, horizontal)) + this.outpostErrorPitch;
        driver.setYRot(worldYaw);
        driver.setYHeadRot(worldYaw);
        driver.yBodyRot = worldYaw;
        driver.setXRot(pitch);
        if (this.vehicleData().defaults().turret().enabled()) {
            this.setAiTurretAim(Mth.wrapDegrees(this.getYRot() - worldYaw), pitch);
        }
        boolean clear = this.level().clip(new net.minecraft.world.level.ClipContext(muzzle, aim,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, driver))
                .getType() == net.minecraft.world.phys.HitResult.Type.MISS;
        boolean inLine = this.outpostCrewInLine(muzzle, aim, root);
        this.setAiWeaponControl(driver, clear && !inLine, false);
        if (OUTPOST_TRACE && this.tickCount % 20 == 0) {
            OUTPOST_TRACE_LOG.info("[outpost-trace] {} fire {} slot {} clear {} inLine {} loaded {} hasAmmo {} reloading {} cooldown {} energy {} canFire {} controller {}",
                    this.vehicleDataId().getPath(), weapon.weaponId().getPath(), slot, clear, inLine, this.weaponLoadedAmmo(slot),
                    this.hasAmmo(weapon), this.isWeaponSlotReloading(slot), this.weaponFireCooldown(slot, -1),
                    this.hasEnergy(weapon.energyCost()), this.canFireWeapon(weapon),
                    this.weaponController() == null ? "-" : this.weaponController().getType().toShortString());
        }
    }

    /** Whether another of the outpost's people or vehicles stands in the line of fire (pillagers never fire through their own). */
    private boolean outpostCrewInLine(Vec3 from, Vec3 to, Entity targetRoot) {
        Vec3 path = to.subtract(from);
        double length2 = Math.max(1.0E-6D, path.lengthSqr());
        for (Entity entity : this.level().getEntities(this, new net.minecraft.world.phys.AABB(from, to).inflate(1.0D),
                entity -> entity.isAlive() && entity.getRootVehicle() != this && entity.getRootVehicle() != targetRoot
                        && (entity instanceof net.minecraft.world.entity.raid.Raider
                        || entity instanceof VehicleEntity vehicle && vehicle.entityTags().contains("jeg_outpost_vehicle")))) {
            Vec3 centre = entity.getBoundingBox().getCenter();
            double t = Mth.clamp(centre.subtract(from).dot(path) / length2, 0.0D, 1.0D);
            double reach = 0.5D + Math.max(entity.getBbWidth(), entity.getBbHeight()) * 0.5D;
            if (from.add(path.scale(t)).distanceToSqr(centre) <= reach * reach) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether this entity may sit in a pilot/driver seat and crew the vehicle: players, and the crews of JEG's enemy-AI
     * vehicles. Any other mob only rides along as a passenger.
     */
    public static boolean canCrewVehicle(Entity passenger) {
        return passenger instanceof Player || passenger.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
    }

    /** A pilot/driver seat; in a vehicle with none flagged, the first seat is the one that steers. */
    public boolean isDriverSeat(int seatIndex) {
        var seats = this.vehicleData().defaults().seats();
        if (seatIndex < 0 || seatIndex >= seats.size()) {
            return false;
        }
        if (seats.get(seatIndex).driver()) {
            return true;
        }
        return seatIndex == 0 && seats.stream().noneMatch(SeatInfo::driver);
    }

    /** A seat that can't be taken just now though nobody is in it (a Chinook door gunner's place with cargo in it). Server. */
    protected boolean seatBlocked(int seatIndex) {
        return false;
    }

    private boolean canTakeSeat(Entity passenger, int seatIndex) {
        return canDrive(passenger) || !this.isDriverSeat(seatIndex);
    }

    private int firstFreePassengerSeat(@Nullable Entity except) {
        int seatCount = this.vehicleData().defaults().seats().size();
        for (int seat = 0; seat < seatCount; seat++) {
            if (!this.isDriverSeat(seat) && !this.isSeatOccupied(seat, except)) {
                return seat;
            }
        }
        return -1;
    }

    /**
     * Moves any mob found in a pilot/driver seat (e.g. from a world saved before mobs were kept out of them), or aboard
     * without a seat of its own (a forced mount, such as /ride, skips canAddPassenger), to a free passenger seat, or
     * puts it off the vehicle when there is none.
     */
    private void evictMobsFromDriverSeats() {
        int seatCount = this.vehicleData().defaults().seats().size();
        for (Entity passenger : java.util.List.copyOf(this.getPassengers())) {
            if (canDrive(passenger)) {
                continue;
            }
            int assigned = this.seatAssignments.getOrDefault(passenger.getUUID(), -1);
            if (assigned >= 0 && assigned < seatCount && !this.isDriverSeat(assigned)) {
                continue;
            }
            int seat = this.firstFreePassengerSeat(passenger);
            if (seat >= 0) {
                this.claimMountedSeat(passenger, seat);
                this.syncSeatAssignments();
            } else {
                this.ejectMobPassenger(passenger);
            }
        }
    }

    /** Whether a mob could board now: a free seat that isn't a pilot's/driver's. */
    public boolean hasFreePassengerSeat() {
        return !this.isWrecked() && !this.isEnemyAiVehicle() && this.firstFreePassengerSeat(null) >= 0;
    }

    /**
     * Called (through the Carry On compat mixin) when a player carrying a mob right-clicks this vehicle: Carry On puts
     * the mob in a passenger seat, and this click must not also board the player.
     */
    public void markCarryOnPlacement(Player player) {
        this.carryOnPlacer = player.getUUID();
        this.carryOnPlacementTime = this.level().getGameTime();
    }

    private boolean consumeCarryOnPlacement(Player player) {
        if (this.level().isClientSide() || !player.getUUID().equals(this.carryOnPlacer) || this.level().getGameTime() != this.carryOnPlacementTime) {
            return false;
        }
        this.carryOnPlacer = null;
        return true;
    }

    /**
     * Puts a mob off the vehicle (the inventory's eject buttons, or a mob found in the pilot's seat). Never ejects a
     * player or an enemy-AI crew member. A mob put off an airborne vehicle gets Slow Falling so it lands safely.
     * Returns whether the mob was ejected.
     */
    public boolean ejectMobPassenger(Entity passenger) {
        if (this.level().isClientSide() || canCrewVehicle(passenger) || passenger.getVehicle() != this) {
            return false;
        }
        boolean airborne = !this.onGround() && !this.isInWater();
        passenger.stopRiding();
        if (airborne && passenger instanceof LivingEntity living) {
            living.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 20 * 30, 0));
        }
        return true;
    }

    @Override
    protected void addPassenger(@NotNull Entity passenger) {
        super.addPassenger(passenger);
        int seatCount = this.vehicleData().defaults().seats().size();
        int savedSeat = this.seatAssignments.getOrDefault(passenger.getUUID(), -1);
        if (savedSeat >= 0 && savedSeat < seatCount && !this.isSeatOccupied(savedSeat, passenger) && this.canTakeSeat(passenger, savedSeat)) {
            this.claimMountedSeat(passenger, savedSeat);
            this.alignPassengerViewToVehicle(passenger, savedSeat);
        } else {
            for (int seat = 0; seat < seatCount; seat++) {
                if (!this.isSeatOccupied(seat, passenger) && this.canTakeSeat(passenger, seat)) {
                    this.claimMountedSeat(passenger, seat);
                    this.alignPassengerViewToVehicle(passenger, seat);
                    break;
                }
            }
        }
        if (passenger instanceof ServerPlayer && this.entityTags().contains("jeg_outpost_vehicle"))
            OutpostReplacements.driver(this, false);
        this.syncSeatAssignments();
        if (this.level().isClientSide()) {
            if (this.isLocalInstanceAuthoritative()) {
                this.dismountLerpSuppressionTicks = 0;
            }
        } else if (this.getControllingPassenger() != null) {
            this.recentDismountSyncPlayerId = null;
            this.recentDismountSyncTicks = 0;
        }
    }

    @Override
    protected void removePassenger(@NotNull Entity passenger) {
        boolean controllingPassenger = passenger == this.getControllingPassenger();
        if (controllingPassenger && passenger instanceof ServerPlayer && this.entityTags().contains("jeg_outpost_vehicle"))
            OutpostReplacements.driver(this, true);
        if (passenger == this.yardDriver) this.yardDriver = null;
        ServerPlayer syncPlayer = !this.level().isClientSide() && passenger instanceof ServerPlayer player ? player : null;
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        if (fallbackIndex >= 0 || this.seatAssignments.containsKey(passenger.getUUID())) {
            if (this.recentDismountSeatAssignments.size() > 16) {
                this.recentDismountSeatAssignments.clear();
            }
            this.recentDismountSeatAssignments.put(passenger.getUUID(), this.seatIndexForPassenger(passenger, fallbackIndex));
        }
        boolean preserveSeatAssignment = this instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity
                ? this.preservedSeatAssignments.contains(passenger.getUUID())
                : this.preservedSeatAssignments.remove(passenger.getUUID());
        if (controllingPassenger) {
            this.cancelWeaponReload();
            if (this.holdsHoverWhenPilotLeaves()) {
                // The engines stay on for the autopilot: only the pilot's hands come off the controls.
                this.releasePilotControls();
            } else {
                this.clearControlState(true);
            }
        }
        if (passenger instanceof LivingEntity living) {
            living.fallDistance = 0.0F;
            VehicleType type = this.vehicleData().defaults().vehicleType();
            if (!this.level().isClientSide() && !preserveSeatAssignment
                    && (type == VehicleType.AIRCRAFT || type == VehicleType.HELICOPTER)) {
                this.aircraftDismountRamGrace.put(passenger.getUUID(), this.tickCount + AIRCRAFT_DISMOUNT_RAM_GRACE_TICKS);
            }
        }
        super.removePassenger(passenger);
        // Only the server drops a seat: the client takes its seats from the server's map. On any change of riders the
        // client removes every passenger and adds them back (vanilla's set-passengers handling), so dropping seats here
        // re-seated everyone in boarding order and the screen showed riders in seats they weren't in.
        if (!preserveSeatAssignment && !this.level().isClientSide()) {
            this.seatAssignments.remove(passenger.getUUID());
        }
        this.syncSeatAssignments();
        if (controllingPassenger && syncPlayer != null) {
            this.recentDismountSyncPlayerId = syncPlayer.getUUID();
            // A helicopter that flies on for its crew hands over once: a forced state every tick snapped it (and the
            // camera of whoever stood in its cabin) to each tick's pose for two seconds, a judder as it levelled out
            // (the CH-47 at 21 m/s, the user's report, 2026-11-25). Its regular, eased syncs follow.
            this.recentDismountSyncTicks = this.holdsHoverWhenPilotLeaves() ? 0 : DISMOUNT_FOLLOWUP_SYNC_TICKS;
            NetworkHandler.broadcastForcedVehicleState(this);
        }
        if (controllingPassenger && this.vehicleData().defaults().vehicleType() == VehicleType.LAND) {
            Vec3 passengerMotion = passenger.getDeltaMovement();
            passenger.setDeltaMovement(0.0D, passengerMotion.y, 0.0D);
        }
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        int fallbackIndex = this.getPassengers().indexOf(passenger);
        SeatInfo seat = this.dismountSeatForPassenger(passenger, fallbackIndex);
        DismountLocation exit = this.findDismountLocation(passenger, seat);
        if (exit == null) {
            // Forced removal can reach this hook after the rider has already been detached.
            return passenger.position();
        }
        passenger.setPose(exit.pose());
        return exit.position();
    }

    public boolean canDismountPlayer(ServerPlayer player) {
        return this.findDismountLocation(player,
                this.seatForPassenger(player, this.getPassengers().indexOf(player))) != null;
    }

    private record DismountLocation(Vec3 position, Pose pose) {}

    @Nullable
    private DismountLocation findDismountLocation(LivingEntity passenger, @Nullable SeatInfo seat) {
        boolean hasConfiguredDismount = seat != null && seat.dismount() != DismountInfo.DEFAULT;
        DismountInfo dismount = hasConfiguredDismount ? seat.dismount() : this.vehicleData().defaults().dismount();
        Vec3 offset = this.rotateLocalOffset(dismount.x(), dismount.y(), dismount.z());
        Vec3 candidate = this.position().add(offset);
        if (hasConfiguredDismount && this.usesDirectConfiguredDismount()) {
            DismountLocation direct = this.findValidDismountPosition(passenger, candidate);
            if (direct != null) {
                return direct;
            }
        }
        Vec3 from = seat != null ? this.position().add(this.rotateLocalOffset(seat.x(), seat.y() + 0.5D, seat.z())) : null;
        DismountLocation configured = this.findReachableDismountPosition(passenger, from, candidate);
        if (configured != null) {
            return configured;
        }
        if (hasConfiguredDismount) {
            // Blocked (a wall beside the hull): the nearest other seat's way out, so the crew of a vehicle against a wall
            // leave by the free side or the back rather than over the roof.
            DismountLocation alternative = this.findOtherSeatDismount(passenger, from, dismount);
            if (alternative != null) {
                return alternative;
            }
        }

        DismountLocation side = this.findSideDismountPosition(passenger);
        if (side != null) {
            return side;
        }
        Vec3 roof = super.getDismountLocationForPassenger(passenger);
        if (DismountHelper.canDismountTo(this.level(), roof, passenger, Pose.STANDING)) {
            return new DismountLocation(roof, Pose.STANDING);
        }
        if (passenger instanceof Player && DismountHelper.canDismountTo(this.level(), roof, passenger, Pose.CROUCHING)) {
            return new DismountLocation(roof, Pose.CROUCHING);
        }
        return null;
    }

    @Nullable
    private SeatInfo dismountSeatForPassenger(LivingEntity passenger, int fallbackIndex) {
        if (fallbackIndex >= 0 || this.seatAssignments.containsKey(passenger.getUUID())) {
            return this.seatForPassenger(passenger, fallbackIndex);
        }
        Integer recentSeat = this.recentDismountSeatAssignments.remove(passenger.getUUID());
        return recentSeat != null ? this.seatForPassenger(recentSeat) : null;
    }

    private boolean usesDirectConfiguredDismount() {
        return "mi28".equals(this.vehicleDataId().getPath());
    }

    @Nullable
    private DismountLocation findSideDismountPosition(LivingEntity passenger) {
        double clearance = (this.getBbWidth() + passenger.getBbWidth()) * 0.5D + 0.2D;
        Vec3[] offsets = {
                this.rotateLocalOffset(clearance, 0.0D, 0.0D),
                this.rotateLocalOffset(-clearance, 0.0D, 0.0D)
        };
        for (Vec3 offset : offsets) {
            Vec3 base = this.position().add(offset);
            DismountLocation candidate = this.findGroundedDismountPosition(passenger, base);
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    @Nullable
    private DismountLocation findGroundedDismountPosition(LivingEntity passenger, Vec3 base) {
        BlockPos exitPos = BlockPos.containing(base.x, this.getY(), base.z);
        BlockPos floorPos = exitPos.below();
        double exitHeight = this.level().getBlockFloorHeight(exitPos);
        if (DismountHelper.isBlockFloorValid(exitHeight)) {
            DismountLocation candidate = this.findValidDismountPosition(passenger, new Vec3(base.x, exitPos.getY() + exitHeight, base.z));
            if (candidate != null) {
                return candidate;
            }
        }
        double floorHeight = this.level().getBlockFloorHeight(floorPos);
        if (DismountHelper.isBlockFloorValid(floorHeight)) {
            return this.findValidDismountPosition(passenger, new Vec3(base.x, floorPos.getY() + floorHeight, base.z));
        }
        return null;
    }

    /** The other seats' dismount spots, nearest to {@code own} first; the first clear one the passenger can reach. */
    @Nullable
    private DismountLocation findOtherSeatDismount(LivingEntity passenger, @Nullable Vec3 from, DismountInfo own) {
        var seats = this.vehicleData().defaults().seats();
        // Few seats, and only when the own spot is blocked: pick the nearest untried spot each round.
        java.util.Set<DismountInfo> tried = new java.util.HashSet<>();
        tried.add(own);
        while (true) {
            DismountInfo best = null;
            double bestDistance = Double.MAX_VALUE;
            for (SeatInfo other : seats) {
                DismountInfo spot = other.dismount();
                if (spot.equals(DismountInfo.DEFAULT) || tried.contains(spot)) {
                    continue;
                }
                double dx = spot.x() - own.x();
                double dz = spot.z() - own.z();
                double distance = dx * dx + dz * dz;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = spot;
                }
            }
            if (best == null) {
                return null;
            }
            tried.add(best);
            DismountLocation found = this.findReachableDismountPosition(passenger, from,
                    this.position().add(this.rotateLocalOffset(best.x(), best.y(), best.z())));
            if (found != null) {
                return found;
            }
        }
    }

    /** A clear spot the passenger can get to from the seat: no block between them (a spot behind a wall is not a way out). */
    @Nullable
    private DismountLocation findReachableDismountPosition(LivingEntity passenger, @Nullable Vec3 from, Vec3 candidate) {
        if (from != null) {
            Vec3 to = candidate.add(0.0D, 1.0D, 0.0D);
            if (this.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, passenger)).getType()
                    != HitResult.Type.MISS) {
                return null;
            }
        }
        return this.findValidDismountPosition(passenger, candidate);
    }

    @Nullable
    private DismountLocation findValidDismountPosition(LivingEntity passenger, Vec3 candidate) {
        for (Pose pose : passenger.getDismountPoses()) {
            if (DismountHelper.canDismountTo(this.level(), candidate, passenger, pose)) {
                return new DismountLocation(candidate, pose);
            }
        }
        return null;
    }

    @Override
    @Nullable
    public LivingEntity getControllingPassenger() {
        if (this.getPassengers().isEmpty()) {
            // Called many times a tick (control clearing, movement, weapon lookup, state sync): an empty vehicle has none,
            // and finding that out by walking every seat grew with the seat count.
            return null;
        }
        Entity passenger = null;
        boolean hasDriverSeat = false;
        for (int index = 0; index < this.getPassengers().size(); index++) {
            Entity candidate = this.getPassengers().get(index);
            if (canDrive(candidate) && this.seatForPassenger(candidate, index).driver()) {
                passenger = candidate;
                break;
            }
        }
        for (SeatInfo seat : this.vehicleData().defaults().seats()) {
            hasDriverSeat |= seat.driver();
        }
        if (passenger == null && !hasDriverSeat) {
            // No seat is flagged as the driver's: the first crew member aboard steers; a mob never does.
            for (Entity candidate : this.getPassengers()) {
                if (canDrive(candidate)) {
                    passenger = candidate;
                    break;
                }
            }
        }
        return passenger instanceof LivingEntity living ? living : null;
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        // Helicopter hull boxes are smaller than the airframe, so size render distance from the full part bounds.
        double size = this.partBounds().getSize();
        if (Double.isNaN(size)) {
            size = 1.0D;
        }
        size *= 64.0D * getViewScale();
        return distance < Math.max(size * size, this.trackedRenderSqrDistance());
    }

    /**
     * Draw range squared, in 3D: wherever the server tracks it horizontally plus a height allowance, so a pilot far
     * above a tracked vehicle still sees it. Scaled by the player's Entity Distance setting.
     */
    private double trackedRenderSqrDistance() {
        double track = this.getType().clientTrackingRange() * 16.0D;
        double range = Math.sqrt(track * track + TRACKED_HEIGHT_ALLOWANCE * TRACKED_HEIGHT_ALLOWANCE) * getViewScale();
        return range * range;
    }

    private static final double TRACKED_HEIGHT_ALLOWANCE = 256.0D;

    @Override
    public boolean isPickable() {
        return true;
    }

    /** A helicopter and its slung load pass through each other (keepsClearOf), in every move either makes. */
    @Override
    public boolean canCollideWith(Entity other) {
        return !this.keepsClear(other) && super.canCollideWith(other);
    }

    @Override
    public boolean canBeCollidedWith(@Nullable Entity other) {
        // People and creatures on foot collide with the fitted parts (VehicleBodyCollision), not this box.
        return !this.isRemoved()
                && this.vehicleData().defaults().collisionLevel() != CollisionLevel.NONE
                && !this.usesCustomObbEntityCollision()
                && !(this.hasFittedBoxes() && ttv.migami.jeg.vehicle.collision.VehicleBodyCollision.handles(other));
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public void push(Entity entity) {
    }

    @Override
    public void push(Vec3 movement) {
    }

    @Override
    public void push(double x, double y, double z) {
    }

    /** A rotor disc checked against the ground: its hub in vehicle data coordinates and its radius (blocks). */
    public record RotorContactInfo(double centerX, double centerY, double centerZ, double radius) {
    }

    private record ArmorHit(float finalDamage, boolean penetrated) {
    }
}
