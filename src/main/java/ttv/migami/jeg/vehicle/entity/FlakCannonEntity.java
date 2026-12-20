package ttv.migami.jeg.vehicle.entity;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.outpost.Outposts;
import ttv.migami.jeg.vehicle.data.subdata.VehicleWeaponInfo;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.AirDefenceTargets;

/**
 * The flak cannon: a 35 mm anti-aircraft gun on the HPJ-11's powered mount, firing time- and proximity-fuzed shells
 * about two and a half times a second. Each burst leaves a dark puff where it went off and hurts an aircraft within
 * {@link #FUZE_RADIUS}. A pillager outpost mounts two on its airfield's lookout roofs ({@link #OUTPOST_TAG}): their crew
 * orders them onto a hostile player's aircraft ({@link AutoDefenceEntity#orderTarget}). A player who climbs into one
 * takes it from the outpost for good. Placed by a player, it guards like the HPJ-11 on automatic, against the enemy's
 * aircraft, missiles and phantoms, but never ground targets.
 */
public final class FlakCannonEntity extends AutoDefenceEntity {
    public static final String ID = "flak";
    public static final String OUTPOST_TAG = "jeg_outpost_flak";
    public static final Identifier FLAK_WEAPON = Reference.id("vehicle_flak_35mm");
    public static final double SEARCH_RANGE = 128.0D;
    public static final float MIN_ELEVATION = 5.0F;
    /** The fuze's reach, blocks: a 35 mm shell's fragments. */
    public static final double FUZE_RADIUS = 3.0D;
    /** The shell's speed, blocks a tick (its stats). */
    public static final double ROUND_SPEED = 22.0D;
    private static final Vec3 MUZZLE_REST = new Vec3(0.0D, 1.625D, 2.875D);

    public FlakCannonEntity(EntityType<? extends VehicleEntity> type, Level level) {
        super(type, level);
        this.setVehicleData(Reference.id(ID));
    }

    @Override
    public void tick() {
        if (this.level() instanceof ServerLevel level && this.outpostOwned()) {
            Outposts.tickFlak(level, this);
        }
        super.tick();
    }

    /** Still its pillager outpost's (not captured). */
    public boolean outpostOwned() {
        return this.entityTags().contains(OUTPOST_TAG);
    }

    @Override
    protected void addPassenger(Entity passenger) {
        super.addPassenger(passenger);
        if (passenger instanceof Player && this.outpostOwned()) {
            ttv.migami.jeg.outpost.OutpostReplacements.lost(this, true);
            this.removeTag(OUTPOST_TAG);
            this.cancelOrder();
        }
    }

    /** Whether it can see {@code entity} from its sensor (the outpost's crew lays it only on what it sees). */
    @Override
    public boolean canSee(Entity entity) {
        return super.canSee(entity);
    }

    @Override
    protected int targetPriority(Entity entity) {
        // An outpost's gun fires only on its crew's orders; a player's engages the enemy in the air.
        return this.outpostOwned() ? -1 : AirDefenceTargets.priority(entity);
    }

    @Override
    protected boolean lineOfFireBlocked(Vec3 from, Vec3 to) {
        return this.friendlyInLine(from, to);
    }

    @Override
    protected double searchRange() {
        return SEARCH_RANGE;
    }

    @Override
    protected float minAutoElevation() {
        return MIN_ELEVATION;
    }

    @Override
    protected float fireTolerance() {
        return 3.0F;
    }

    @Override
    protected Vec3 muzzleRest() {
        return MUZZLE_REST;
    }

    @Override
    protected double roundSpeed() {
        return ROUND_SPEED;
    }

    @Override
    protected double sensorHeight() {
        return 2.4D;
    }

    @Override
    protected void configureDefenceRound(BulletEntity bullet, VehicleWeaponInfo weapon) {
        bullet.setNoBlockDamage();
        if (FLAK_WEAPON.equals(weapon.weaponId())) {
            bullet.setProximityFuze(FUZE_RADIUS);
            Entity target = this.tracked();
            if (target != null) {
                // Set to burst at the range of where the aircraft will be when the round gets there, so a near miss
                // leaves its puff beside the aircraft, not past it.
                // From the muzzle (the round is put there after this, see VehicleEntity#fireUnmanned).
                Vec3 muzzle = this.barrelPoint(this.muzzleRest(), 1.0F);
                Vec3 centre = target.getBoundingBox().getCenter();
                Vec3 ahead = centre.add(observedVelocity(target).scale(muzzle.distanceTo(centre) / ROUND_SPEED));
                bullet.setAirburstRange(muzzle.distanceTo(ahead));
            } else {
                bullet.setAirburstRange(SEARCH_RANGE);
            }
        }
    }

    @Override
    protected void configureOrderedRound(BulletEntity bullet, Entity target) {
        // Its fuze knows only the aircraft it was laid on: it never bursts beside the outpost's own helicopter.
        bullet.setFuzeTarget(target);
    }

    @Override
    protected boolean firesLongRangeRounds(VehicleWeaponInfo weapon) {
        return FLAK_WEAPON.equals(weapon.weaponId()) || super.firesLongRangeRounds(weapon);
    }
}
