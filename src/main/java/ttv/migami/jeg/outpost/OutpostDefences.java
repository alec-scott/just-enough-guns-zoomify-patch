package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.AutoDefenceEntity;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.entity.SentryEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Regional sites' extra defences: roof flak and sentries, cliff casemates and the coast battery's Mk42. Legacy sites
 * have none. Each regional flak or sentry has a pillager operator standing at its post, and takes crew orders
 * (OutpostVehicles) only while that operator lives and stands there; each Mk42 has a seated pillager gunner who works
 * the gun through its ordinary fire path (VehicleEntity#outpostCrewEngage).
 */
public final class OutpostDefences {
    enum Kind { SENTRY, FLAK, MK42 }

    /** A named pad: site (or battery) local feet position, local facing and, for a gun, its half arc in degrees. */
    record Mount(String key, Kind kind, boolean battery, int x, int y, int z, float yaw, float arc) {
        BlockPos pos(Site site) {
            return battery ? site.profile.battery().orElseThrow().at(x, y, z) : site.at(x, y, z);
        }

        Rotation rotation(Site site) {
            return battery ? site.profile.battery().orElseThrow().rotation() : site.rotation;
        }

        /** Where a flak or sentry operator stands: two blocks behind the gun, on its pad or roof. */
        BlockPos post(Site site) {
            int bx = yaw == 90 ? 2 : yaw == 270 ? -2 : 0;
            int bz = yaw == 0 ? -2 : yaw == 180 ? 2 : 0;
            return battery ? site.profile.battery().orElseThrow().at(x + bx, y, z + bz) : site.at(x + bx, y, z + bz);
        }
    }

    static final String GUNNER = "jeg_outpost_gunner";
    private static final String GUN_PREFIX = "jeg_outpost_gun:";
    private static final String GUNNER_ID = "JegOutpostGunner";
    private static final String CREW_AFTER = "JegOutpostCrewAfter";
    private static final String MISSING = "JegOutpostGunnerMissing";
    private static final long MOUNT_SALT = 0x4D4F554E54L;
    /** How far the Mk42's crew engages, and the nearest it fires (its own blast). */
    static final double MK42_RANGE = 160.0D;
    private static final double MK42_MIN_RANGE = 14.0D;
    /** A hostile on foot this close to the gunhouse, or the gun this battered, and the gunner leaves to fight. */
    private static final double BAIL_REACH = 5.0D;
    private static final float BAIL_HEALTH = 0.35F;

    // Regional core frame (families 1..7, the airfield included): the purpose-built 7x7 gun roofs at y8, facing south,
    // reached by the ladders at x2/45 z39 (architecture contract). The east roof takes a second flak where the region
    // calls for it; the yard's own ground sentry (fleet key "sentry") stays. No ground pads: the loop lanes are kept clear.
    private static final Mount FLAK_ROOF = new Mount("flak_roof", Kind.FLAK, false, 7, 9, 41, 0, 0);
    private static final Mount SENTRY_ROOF = new Mount("sentry_roof", Kind.SENTRY, false, 40, 9, 41, 0, 0);
    private static final Mount FLAK_ROOF_EAST = new Mount("flak_roof_east", Kind.FLAK, false, 40, 9, 41, 0, 0);
    // Cliff casemates and ledges (regional contract, cliff anchors).
    private static final List<Mount> CLIFF = List.of(
            new Mount("sentry_hall", Kind.SENTRY, false, 34, 1, 30, 0, 0),
            new Mount("mk42_w", Kind.MK42, false, 14, 13, 41, 0, 70),
            new Mount("mk42_e", Kind.MK42, false, 82, 13, 41, 0, 70),
            new Mount("flak_w", Kind.FLAK, false, 4, 15, 40, 0, 0),
            new Mount("flak_e", Kind.FLAK, false, 91, 15, 40, 0, 0),
            new Mount("flak_t", Kind.FLAK, false, 30, 24, 41, 0, 0));

    private OutpostDefences() {}

    static void register() {
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof Pillager gunner && gunner.level() instanceof ServerLevel level
                    && gunner.entityTags().contains(GUNNER)) died(level, gunner);
        });
    }

    /** Stable for a site: the family, region and saved seed decide which pads are armed. Legacy sites get none. */
    static List<Mount> mounts(Site site) {
        if (site.variant == 0 || site.profile.version() == 0) return List.of();
        var list = new ArrayList<Mount>();
        if (site.variant == Outposts.CLIFF) {
            list.addAll(CLIFF);
        } else {
            boolean cold = site.variant == Outposts.POLAR || site.profile.region() == OutpostRegion.SNOW
                    || site.profile.region() == OutpostRegion.MOUNTAIN;
            boolean guerrilla = site.variant == 1 || site.variant == Outposts.STOCKADE;
            int roll = site.profile.pick(MOUNT_SALT, 4);
            // Every regional yard mans its west flak roof; the east roof and the ground sentry follow role and region.
            boolean twoFlak = !guerrilla && site.variant != Outposts.AIRFIELD
                    && (cold || site.variant == 2 && roll >= 2 || roll == 3);
            list.add(FLAK_ROOF);
            list.add(twoFlak ? FLAK_ROOF_EAST : SENTRY_ROOF);
        }
        site.profile.batteryLayout().ifPresent(layout -> {
            for (var mount : layout.mounts()) {
                BlockPos position = mount.position();
                list.add(new Mount(mount.key(), Kind.MK42, true, position.getX(), position.getY(), position.getZ(),
                        0, mount.halfArc()));
            }
        });
        return list;
    }

    static boolean complete(Site site) {
        for (Mount mount : mounts(site)) if (!site.assets.containsKey(mount.key)) return false;
        return true;
    }

    static void deploy(ServerLevel level, Site site, boolean replacement) {
        for (Mount mount : mounts(site)) {
            var type = switch (mount.kind) {
                case SENTRY -> ModEntities.SENTRY.get();
                case FLAK -> ModEntities.FLAK.get();
                case MK42 -> ModEntities.MK42.get();
            };
            OutpostVehicles.placeAt(level, site, replacement, mount.key, type, mount.pos(site),
                    mount.yaw + mount.rotation(site).ordinal() * 90F);
        }
    }

    /** Each camp scan with a player near: extra sentries fire under orders, and each Mk42's gunner works its gun. */
    static void tick(ServerLevel level, Site site) {
        tick(level, site, false);
    }

    static void tickFlak(ServerLevel level, Site site) {
        tick(level, site, true);
    }

    private static void tick(ServerLevel level, Site site, boolean flakOnly) {
        for (Mount mount : mounts(site)) {
            if (flakOnly) {
                if (mount.kind != Kind.FLAK || !level.isPositionEntityTicking(mount.pos(site))
                        || !level.isPositionEntityTicking(mount.post(site))) continue;
                if (!site.assets.containsKey(mount.key) && OutpostGuards.canSpawn(level))
                    OutpostVehicles.placeAt(level, site, false, mount.key, ModEntities.FLAK.get(), mount.pos(site),
                            mount.yaw + mount.rotation(site).ordinal() * 90F);
            }
            var id = site.assets.get(mount.key);
            if (id == null || site.lostAssets.containsKey(id)) continue;
            var entity = level.getEntity(id);
            if (mount.kind != Kind.MK42 && entity instanceof AutoDefenceEntity gun) {
                operate(level, site, mount, gun);
            }
        }
    }

    /**
     * A naval gun's crew works from the gun's own ticking chunk, like the roof flak (Outposts#tickFlak): a boat or a
     * column coming in from the sea is in its 160-block reach long before it is near the camp's staffing radius.
     */
    public static void tickGun(ServerLevel level, Mk42Entity gun) {
        if (level.getGameTime() % Outposts.SCAN_INTERVAL != 0 || !Outposts.canUseOutpostGun(level, gun)) return;
        var site = OutpostSites.get(level).owner(gun.getUUID());
        if (site == null || !site.staffed || site.lostAssets.containsKey(gun.getUUID())) return;
        var mount = mountOf(site, gun);
        if (mount != null && mount.kind == Kind.MK42) crew(level, site, mount, gun);
    }

    static Site operatorSite(ServerLevel level, Pillager operator) {
        for (String tag : operator.entityTags()) {
            if (!tag.startsWith(GUN_PREFIX)) continue;
            UUID id;
            try {
                id = UUID.fromString(tag.substring(GUN_PREFIX.length()));
            } catch (IllegalArgumentException e) {
                return null;
            }
            Site site = OutpostSites.get(level).owner(id);
            if (site == null || site.lostAssets.containsKey(id)
                    || !(level.getEntity(id) instanceof VehicleEntity gun) || !gun.isAlive() || gun.isWrecked()
                    || mountOf(site, gun) == null
                    || !operator.getUUID().toString().equals(gun.getPersistentData().getStringOr(GUNNER_ID, ""))) return null;
            if (gun instanceof Mk42Entity mk42) return mk42.outpostOwned() ? site : null;
            return gun instanceof AutoDefenceEntity defence && owned(defence) ? site : null;
        }
        return null;
    }

    static boolean reserved(Pillager gunner, VehicleEntity vehicle) {
        return vehicle instanceof Mk42Entity && gunner.entityTags().contains(GUN_PREFIX + vehicle.getUUID());
    }

    // ------------------------------------------------------------------ flak and sentry operators

    private static boolean owned(AutoDefenceEntity gun) {
        return gun instanceof SentryEntity sentry ? sentry.outpostOwned()
                : gun instanceof FlakCannonEntity flak && flak.outpostOwned();
    }

    /** The regional mount a gun stands on, or null for the legacy yard sentry and airfield lookout flak. */
    static Mount mountOf(Site site, VehicleEntity gun) {
        for (Mount mount : mounts(site)) {
            if (gun.getUUID().equals(site.assets.get(mount.key))) return mount;
        }
        return null;
    }

    /**
     * Whether a regional flak or sentry may take a crew order now: only with its living pillager operator standing at
     * its post. Legacy guns (not on a regional mount) keep their original crew orders.
     */
    static boolean manned(ServerLevel level, VehicleEntity gun) {
        var site = OutpostSites.get(level).owner(gun.getUUID());
        if (site == null) return true;
        var mount = mountOf(site, gun);
        if (mount == null || mount.kind == Kind.MK42) return true;
        Pillager operator = gunner(level, gun);
        return operator != null && atPost(site, mount, operator);
    }

    private static boolean atPost(Site site, Mount mount, Pillager operator) {
        return operator.isNoAi() && !operator.isPassenger()
                && operator.position().distanceToSqr(Vec3.atBottomCenterOf(mount.post(site))) <= 2.25D;
    }

    private static void operate(ServerLevel level, Site site, Mount mount, AutoDefenceEntity gun) {
        long now = level.getGameTime();
        Pillager operator = gunner(level, gun);
        if (operator != null && OutpostUniform.get(operator) == null) OutpostUniform.dress(operator, site);
        if (!owned(gun) || gun.isWrecked() || !gun.isAlive() || gun.isVehicle()
                || !gun.blockPosition().equals(mount.pos(site))) {
            // Taken, wrecked or moved: the operator is released to fight on foot.
            if (operator != null && operator.isNoAi()) operator.setNoAi(false);
            if (!owned(gun) || gun.isWrecked()) gun.getPersistentData().remove(GUNNER_ID);
            gun.cancelOrder();
            return;
        }
        var data = gun.getPersistentData();
        if (operator == null) {
            gun.cancelOrder();
            if (missing(data, now)) return;
            recruit(level, site, gun, Vec3.atBottomCenterOf(mount.post(site)), now);
            return;
        }
        data.remove(MISSING);
        ServerPlayer close = closeThreat(level, site, gun, BAIL_REACH);
        if (close == null) close = closeTo(level, operator, BAIL_REACH);
        if (close != null || gun.vehicleHealth() < gun.maxVehicleHealth() * BAIL_HEALTH) {
            // Off its post the gun gets no orders; the operator fights whoever came up the ladder.
            gun.cancelOrder();
            operator.setNoAi(false);
            if (close != null && OutpostVehicles.hostile(operator, close)) operator.setTarget(close);
            return;
        }
        Vec3 post = Vec3.atBottomCenterOf(mount.post(site));
        if (!atPost(site, mount, operator)) {
            gun.cancelOrder();
            if (operator.getTarget() != null) operator.setTarget(null);
            if (operator.position().distanceToSqr(post) <= 2.25D) {
                stand(operator, post, gun);
            } else {
                operator.setNoAi(false);
                operator.getNavigation().moveTo(post.x, post.y, post.z, 1.1);
            }
            return;
        }
        // Flak orders come from its own tick (Outposts#tickFlak, gated by manned); the sentry's from here.
        if (gun instanceof SentryEntity sentry && !sentry.automatic()) OutpostVehicles.defendExtra(level, site, sentry);
    }

    private static void stand(Pillager operator, Vec3 post, VehicleEntity gun) {
        operator.getNavigation().stop();
        operator.setNoAi(true);
        operator.snapTo(post.x, post.y, post.z, gun.getYRot(), 0);
        operator.setYHeadRot(gun.getYRot());
    }

    private static ServerPlayer closeTo(ServerLevel level, Pillager operator, double reach) {
        for (ServerPlayer player : level.players()) {
            if (!player.isPassenger() && OutpostVehicles.hostile(operator, player)
                    && player.distanceToSqr(operator) <= reach * reach) return player;
        }
        return null;
    }

    /** A crewman that died out of reach of its gun never reported in: after a quiet period it counts as lost. */
    private static boolean missing(net.minecraft.nbt.CompoundTag data, long now) {
        if (data.getStringOr(GUNNER_ID, "").isEmpty()) return false;
        long since = data.getLongOr(MISSING, 0L);
        if (since == 0) data.putLong(MISSING, now);
        else if (now - since >= OutpostReplacements.QUIET) {
            data.remove(GUNNER_ID);
            data.remove(MISSING);
            data.putLong(CREW_AFTER, now);
        }
        return true;
    }

    // ------------------------------------------------------------------ Mk42 crew

    private static void crew(ServerLevel level, Site site, Mount mount, Mk42Entity gun) {
        long now = level.getGameTime();
        Pillager gunner = gunner(level, gun);
        if (gunner != null && OutpostUniform.get(gunner) == null) OutpostUniform.dress(gunner, site);
        if (gun.isWrecked() || !gun.isAlive()) {
            if (gunner != null && gunner.getVehicle() == gun) bail(gunner, gun, null);
            return;
        }
        var data = gun.getPersistentData();
        if (gunner == null) {
            if (missing(data, now)) return;
            recruit(level, site, gun, null, now);
            return;
        }
        data.remove(MISSING);
        if (gunner.getVehicle() != gun) {
            rejoin(level, site, gun, gunner);
            return;
        }
        if (gun.getControllingPassenger() != gunner) {
            // After a reload the seat is kept but the yard order isn't: seat the gunner again.
            gunner.stopRiding();
            if (!board(gun, gunner)) gunner.setNoAi(false);
            return;
        }
        ServerPlayer close = closeThreat(level, site, gun, BAIL_REACH);
        if (close != null || gun.vehicleHealth() < gun.maxVehicleHealth() * BAIL_HEALTH) {
            bail(gunner, gun, close != null ? close : closeThreat(level, site, gun, 24));
            return;
        }
        Entity target = target(level, site, mount, gun);
        if (target == null || level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
            gun.layFor(null);
            gun.outpostCrewCease();
            gun.setAiTurretAim(0F, 0F);
            return;
        }
        OutpostReplacements.contact(gun);
        gun.layFor(target);
        gun.outpostCrewEngage(target, Outposts.SCAN_INTERVAL + 5);
    }

    /** The nearest hostile player (or their vehicle) the gun can reach in its arc, out of the yard, in sight. */
    static Entity target(ServerLevel level, Site site, Mount mount, Mk42Entity gun) {
        Vec3 eye = gun.muzzle(1.0F);
        Entity best = null;
        double bestDistance = Double.MAX_VALUE;
        var yard = site.bounds().inflate(12);
        var casemate = mount.battery && gun.inCasemate() ? site.profile.batteryBounds().orElse(null) : null;
        for (ServerPlayer player : level.players()) {
            if (!OutpostVehicles.hostile(gun, player) || player.level() != level) continue;
            Entity root = player.getRootVehicle();
            if (root != player) {
                // A JEG vehicle or any other ride (a boat, a horse): every living aboard must be a hostile player.
                if (!root.isAlive() || root instanceof VehicleEntity ride && ride.isWrecked()) continue;
                boolean crewHostile = true;
                for (Entity occupant : root.getIndirectPassengers())
                    if (occupant instanceof ServerPlayer rider ? !OutpostVehicles.hostile(gun, rider)
                            : occupant instanceof net.minecraft.world.entity.LivingEntity) crewHostile = false;
                if (!crewHostile) continue;
            }
            Vec3 at = root.getBoundingBox().getCenter();
            double distance = gun.position().distanceTo(at);
            if (distance > MK42_RANGE || distance < MK42_MIN_RANGE || distance >= bestDistance
                    || yard.contains(at) || casemate != null && casemate.contains(at) || !arc(gun, mount, at)
                    || !OutpostVehicles.loadedBetween(level, gun.blockPosition(), root.blockPosition())
                    || Double.isNaN(Mk42Entity.elevationFor(Mk42Entity.BALLISTICS,
                            Math.hypot(at.x - eye.x, at.z - eye.z), at.y - eye.y))) continue;
            if (level.clip(new ClipContext(eye, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, gun))
                    .getType() != HitResult.Type.MISS) continue;
            best = root;
            bestDistance = distance;
        }
        return best;
    }

    static boolean arc(Mk42Entity gun, Mount mount, Vec3 at) {
        if (mount.arc <= 0) return true;
        Vec3 to = at.subtract(gun.position());
        float bearing = (float) -Math.toDegrees(Math.atan2(to.x, to.z));
        return Math.abs(Mth.wrapDegrees(gun.getYRot() - bearing)) <= mount.arc;
    }

    private static ServerPlayer closeThreat(ServerLevel level, Site site, VehicleEntity gun, double reach) {
        var box = gun.getBoundingBox().inflate(reach);
        for (ServerPlayer player : level.players()) {
            if (!player.isPassenger() && OutpostVehicles.hostile(gun, player) && box.contains(player.position()))
                return player;
        }
        return null;
    }

    private static void bail(Pillager gunner, Mk42Entity gun, ServerPlayer threat) {
        gun.layFor(null);
        gun.outpostCrewCease();
        gunner.stopRiding();
        gunner.setNoAi(false);
        if (threat != null && OutpostVehicles.hostile(gunner, threat)) gunner.setTarget(threat);
    }

    /** A gunner on foot goes back to its gun once nothing hostile is close. */
    private static void rejoin(ServerLevel level, Site site, Mk42Entity gun, Pillager gunner) {
        if (gun.isVehicle() || closeThreat(level, site, gun, 12) != null
                || gun.vehicleHealth() < gun.maxVehicleHealth() * BAIL_HEALTH) return;
        if (gunner.getTarget() != null) gunner.setTarget(null);
        if (gun.getBoundingBox().distanceToSqr(gunner.position()) <= 4) {
            if (board(gun, gunner)) return;
        }
        if (!gunner.isNoAi()) gunner.getNavigation().moveTo(gun, 1.1);
    }

    private static boolean board(Mk42Entity gun, Pillager gunner) {
        if (!gun.boardOutpostDriver(gunner)) return false;
        gunner.setNoAi(true);
        gunner.getNavigation().stop();
        return true;
    }

    private static Pillager gunner(ServerLevel level, VehicleEntity gun) {
        String saved = gun.getPersistentData().getStringOr(GUNNER_ID, "");
        if (saved.isEmpty()) return null;
        UUID id;
        try {
            id = UUID.fromString(saved);
        } catch (IllegalArgumentException e) {
            gun.getPersistentData().remove(GUNNER_ID);
            return null;
        }
        // Seated with the gun or standing beside it: it is loaded with it. Absent means not here, not dead.
        return level.getEntity(id) instanceof Pillager gunner && gunner.isAlive() ? gunner : null;
    }

    /**
     * The first crew joins when the gun is placed. A lost gunner is replaced only after the yard's quiet period, never at
     * a defeated or unstaffed yard, and never while a player holds the gun.
     */
    private static void recruit(ServerLevel level, Site site, VehicleEntity gun, Vec3 post, long now) {
        var data = gun.getPersistentData();
        if (!data.getStringOr(GUNNER_ID, "").isEmpty() || gun.isVehicle() || !OutpostGuards.canSpawn(level)
                || !OutpostRepair.operational(level, site) || !level.isPositionEntityTicking(gun.blockPosition())) return;
        long after = data.getLongOr(CREW_AFTER, 0L);
        if (now < after || after != 0 && !site.staffed) return;
        if (after != 0 && OutpostReplacements.engaged(level, site, now)) {
            data.putLong(CREW_AFTER, now + OutpostReplacements.QUIET);
            return;
        }
        Pillager gunner = EntityType.PILLAGER.create(level, EntitySpawnReason.STRUCTURE);
        if (gunner == null) return;
        Vec3 at = post != null ? post : gun.position();
        gunner.snapTo(at.x, at.y, at.z, gun.getYRot(), 0);
        gunner.addTag(GUNNER);
        gunner.addTag(GUN_PREFIX + gun.getUUID());
        // GunnerMobSpawner checks this during addFreshEntity.
        gunner.addTag("jeg_gunner_spawn_checked");
        gunner.setPersistenceRequired();
        gunner.setCanJoinRaid(false);
        gunner.setItemSlot(EquipmentSlot.MAINHAND, site.manualFirearms && site.variant > 0
                ? OutpostGuards.loadedWeapon("combat_pistol") : new ItemStack(Items.CROSSBOW));
        gunner.setNoAi(true);
        OutpostUniform.dress(gunner, site);
        if (!level.addFreshEntity(gunner)) return;
        // A flak or sentry operator stands at its post behind the gun; the Mk42's gunner sits in its seat.
        if (post == null && !(gun instanceof Mk42Entity mk42 && board(mk42, gunner))) {
            gunner.discard();
            return;
        }
        data.putString(GUNNER_ID, gunner.getUUID().toString());
        data.remove(CREW_AFTER);
    }

    private static void died(ServerLevel level, Pillager gunner) {
        for (String tag : gunner.entityTags()) {
            if (!tag.startsWith(GUN_PREFIX)) continue;
            UUID id;
            try {
                id = UUID.fromString(tag.substring(GUN_PREFIX.length()));
            } catch (IllegalArgumentException e) {
                return;
            }
            if (level.getEntity(id) instanceof VehicleEntity gun
                    && gunner.getUUID().toString().equals(gun.getPersistentData().getStringOr(GUNNER_ID, ""))) {
                if (gun instanceof Mk42Entity mk42) mk42.layFor(null);
                if (gun instanceof AutoDefenceEntity defence) defence.cancelOrder();
                gun.getPersistentData().remove(GUNNER_ID);
                gun.getPersistentData().putLong(CREW_AFTER, level.getGameTime() + OutpostReplacements.QUIET);
            }
            return;
        }
    }
}
