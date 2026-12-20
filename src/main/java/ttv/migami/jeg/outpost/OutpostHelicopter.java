package ttv.migami.jeg.outpost;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostDrivers.Bay;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.ai.EnemyContacts;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

final class OutpostHelicopter {
    static final Bay WEST = new Bay("helipad_west", 8, -16, 0);
    static final Bay EAST = new Bay("helipad_east", 40, -16, 0);
    static final List<Bay> PADS = List.of(WEST, EAST);
    private static final Bay HEAVY = new Bay("mi28", 76, 19, 0);
    private static final List<Bay> SHAFTS = List.of(new Bay("ah6_a", 12, 20, 0),
            new Bay("ah6_b", 25, 20, 0), HEAVY);
    private static final List<Bay> HEAVY_ALTERNATES = List.of(new Bay("mi28", 66, 59, 0),
            new Bay("mi28", 70, 59, 0), new Bay("mi28", 46, 53, 0));
    private static final VehicleInput UP = new VehicleInput(true, false, false, false, false,
            false, false, false, false, false, false, false, -1, false, false, 0, 0);
    private static final Map<VehicleEntity, Long> DISPATCHED = new WeakHashMap<>();
    private static final VehicleInput DOWN = new VehicleInput(false, false, false, false, false,
            false, true, false, false, false, false, false, -1, false, false, 0, 0);

    private final Site site;
    private final Bay bay;
    private final Vec3 station;
    private boolean clearOfRim;
    private long nextCheck;
    private boolean free;
    private final Pillager pilot;
    private final VehicleEntity heli;
    private final Vec3 pad;
    private final double returnHeight;
    private final long deadline;
    private long returnUntil;
    private boolean descending;
    private Bay diversion;

    static List<Bay> pads(Site site) {
        return site.variant == Outposts.CLIFF ? SHAFTS : PADS;
    }

    static void renewAlert(ServerLevel level, Site site) {
        for (Bay pad : pads(site)) {
            var id = site.assets.get(pad.key());
            if (id != null && level.getEntity(id) instanceof VehicleEntity heli) DISPATCHED.remove(heli);
        }
    }

    static boolean ready(Site site, Bay bay, VehicleEntity heli, long now) {
        return DISPATCHED.getOrDefault(heli, 0L) <= now && !heli.isVehicle() && heli.onGround()
                && !site.lostAssets.containsKey(heli.getUUID()) && heli.vehicleEnergy() > 0
                && heli.getType() == (bay == EAST || bay == HEAVY ? ModEntities.MI28.get() : ModEntities.AH6.get())
                && heli.position().distanceToSqr(bay.home(site)) <= 2.25
                && heli.getDeltaMovement().horizontalDistance() < .05
                && (site.variant != Outposts.CLIFF || heli.position().subtract(bay.home(site)).horizontalDistance() < .25
                && Math.abs(Mth.wrapDegrees(heli.getYRot() - site.rotation.ordinal() * 90)) < 2
                && openColumn(site, bay, (ServerLevel) heli.level()));
    }

    private static boolean openColumn(Site site, Bay bay, ServerLevel level) {
        int radius = bay.key().equals(HEAVY.key()) ? 11 : 6;
        int tail = bay.key().equals(HEAVY.key()) ? 15 : 8;
        boolean apron = !SHAFTS.contains(bay);
        for (int x = -radius; x <= radius; x++) {
            for (int z = -tail; z <= radius; z++) {
                // On the apron only the narrow tail extends behind the main rotor disk.
                if (apron && z < -radius && Math.abs(x) > 4) continue;
                var p = site.at(bay.x() + x, 1, bay.z() + z);
                if (!level.hasChunkAt(p)) return false;
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, p.getX(), p.getZ());
                if (top <= p.getY()) continue;
                if (top != p.getY() + 1 || site.variant != Outposts.CLIFF) return false;
                var floor = level.getBlockState(p);
                if (!floor.is(Blocks.SNOW) || floor.getValue(SnowLayerBlock.LAYERS) != 1
                        || !floor.getFluidState().isEmpty() || !floor.getCollisionShape(level, p).isEmpty()) return false;
            }
        }
        return true;
    }

    static boolean clear(Site site, Bay bay, VehicleEntity heli, Pillager pilot) {
        var level = (ServerLevel) heli.level();
        if (!openColumn(site, bay, level)) return false;
        int r = bay.key().equals(HEAVY.key()) ? 11 : 6;
        var shaft = AABB.encapsulatingFullBlocks(site.at(bay.x()-r, 1, bay.z()-(bay.key().equals(HEAVY.key()) ? 15 : 8)),
                site.at(bay.x()+r, 66, bay.z()+r));
        return level.getEntities(heli, shaft, e -> e != pilot && e.isAlive() && !e.isSpectator()
                && (e instanceof VehicleEntity || e instanceof net.minecraft.world.entity.LivingEntity)).isEmpty();
    }

    OutpostHelicopter(Site site, Bay bay, Pillager pilot, VehicleEntity heli, ServerPlayer target, long now) {
        this.site = site;
        this.bay = bay;
        station = site.at(bay.x(), 1, 45).getBottomCenter();
        this.pilot = pilot;
        this.heli = heli;
        pad = bay.home(site);
        // Keep the heavier aircraft above the Little Bird until each is over its own pad.
        returnHeight = site.variant == Outposts.CLIFF ? 60 : bay == EAST ? 32 : 20;
        deadline = now + 1000;
        DISPATCHED.put(heli, site.alertUntil);
        EnemyVehicleController.forget(heli);
        EnemyVehicleController.setAnchor(heli, site.center.getCenter());
        heli.getPersistentData().putString(EnemyVehicleController.VEHICLE_KIND_TAG, heli.vehicleDataId().toString());
        EnemyVehicleController.rememberTarget(heli, target, 240);
        heli.outpostCrewEnsureAmmo(true);
    }

    boolean recall(long now) {
        if (site.variant == Outposts.CLIFF) return now >= deadline;
        return now >= deadline || heli.distanceToSqr(site.center.getCenter()) >= 70 * 70;
    }

    private void fly() {
        // Scope the enemy role to the controller call. Permanent enemy vehicles reject player boarding,
        // and configureCrew strips the equipment and AI of a permanent crew.
        var main = pilot.getMainHandItem();
        var off = pilot.getOffhandItem();
        var chances = pilot.getDropChances();
        boolean pickup = pilot.canPickUpLoot();
        boolean invisible = pilot.isInvisible();
        pilot.addTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
        heli.addTag(EnemyVehicleController.ENEMY_VEHICLE_TAG);
        try {
            heli.outpostCrewEnsureAmmo(false);
            EnemyVehicleController.tickEntity(heli);
        } finally {
            heli.removeTag(EnemyVehicleController.ENEMY_VEHICLE_TAG);
            pilot.removeTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
            pilot.setNoAi(false);
            pilot.noPhysics = false;
            pilot.setInvisible(invisible);
            pilot.setCanPickUpLoot(pickup);
            pilot.setItemSlot(EquipmentSlot.MAINHAND, main);
            pilot.setItemSlot(EquipmentSlot.OFFHAND, off);
            pilot.setDropChance(EquipmentSlot.MAINHAND, chances.byEquipment(EquipmentSlot.MAINHAND));
            pilot.setDropChance(EquipmentSlot.OFFHAND, chances.byEquipment(EquipmentSlot.OFFHAND));
        }
    }

    void recall() {
        returnUntil = heli.level().getGameTime() + 640;
        heli.setAiWeaponControl(null, false, false);
        EnemyVehicleController.forget(heli);
        EnemyContacts.forget((ServerLevel) heli.level(), heli.getUUID());
        var data = heli.getPersistentData();
        data.remove(EnemyVehicleController.VEHICLE_KIND_TAG);
        data.remove(EnemyVehicleController.CREW_ID_TAG);
        data.remove("JEGEnemyVehicleCrewIdSeat0");
        data.remove("JEGEnemyVehicleTarget");
        data.remove("JEGEnemyVehicleTargetMemory");
        data.remove("JEGEnemyVehicleAnchor");
    }

    boolean tick(long now, boolean returning) {
        if (site.variant == Outposts.CLIFF) return shaftFlight(now, returning);
        if (!returning) {
            fly();
            return true;
        }
        if (now >= returnUntil) return false;
        Vec3 offset = pad.subtract(heli.position());
        double distance = offset.horizontalDistance();
        double height = heli.getBoundingBox().minY - pad.y;
        float yaw = 180 + 90 * site.rotation.ordinal();
        float error = heli.turnAiVehicleYawToward(yaw, 3);
        heli.setRoll(Mth.approach(heli.roll(), 0, 2));
        heli.setXRot(Mth.approach(heli.getXRot(), 0, 2));
        if (heli.onGround()) {
            heli.setAiVehicleInput(DOWN);
            return heli.propellerSpeed() > .001F;
        }
        if (distance < .45 && Math.abs(error) < 3) descending = true;
        double altitude = descending ? 0 : returnHeight;
        double vertical = Mth.clamp((altitude - height) * .12, -.34, .32);
        if (descending && height < 2) vertical = -.08;
        // Keep clearance until over the pad. Feed velocity through normal hull movement and collision.
        var horizontal = offset.multiply(1, 0, 1).scale(Math.min(.12, .48 / Math.max(.01, distance)));
        if (!descending && height < returnHeight - 5) horizontal = Vec3.ZERO;
        var goal = horizontal.add(0, vertical, 0);
        var change = goal.subtract(heli.getDeltaMovement());
        if (change.length() > .06) change = change.normalize().scale(.06);
        heli.setDeltaMovement(heli.getDeltaMovement().add(change));
        heli.setAiVehicleInput(descending ? DOWN : VehicleInput.EMPTY);
        return true;
    }

    private List<Bay> alternates() {
        if (bay == HEAVY) return HEAVY_ALTERNATES;
        return List.of(new Bay(bay.key(), bay.x(), 59, 0), new Bay(bay.key(), 38, 59, 0),
                new Bay(bay.key(), 51, 59, 0), new Bay(bay.key(), 64, 59, 0));
    }

    private boolean apronClear(Bay alternate) {
        var floor = site.at(alternate.x(), 0, alternate.z());
        return clear(site, alternate, heli, pilot)
                && heli.level().getBlockState(floor).isFaceSturdy(heli.level(), floor, Direction.UP);
    }

    private boolean shaftFlight(long now, boolean returning) {
        double height = heli.getBoundingBox().minY - pad.y;
        float yaw = site.rotation.ordinal() * 90;
        if (heli.onGround()) {
            if (!returning) {
                heli.setAiVehicleInput(UP);
                return true;
            }
            heli.setAiVehicleInput(DOWN);
            if (heli.propellerSpeed() > .001F && now < returnUntil) return true;
            if (diversion != null && stranded()) OutpostReplacements.strand(heli);
            return false;
        }
        if (now >= nextCheck) {
            free = diversion == null ? clear(site, bay, heli, pilot) : apronClear(diversion);
            // Reserve 400 ticks for crossing the apron, descending and spinning down.
            if (!free && returning && now >= returnUntil - 400 && height >= returnHeight - 2) {
                descending = false;
                if (diversion != null && clear(site, bay, heli, pilot)) {
                    diversion = null;
                    free = true;
                } else {
                    for (var alternate : alternates()) {
                        if (apronClear(alternate)) {
                            diversion = alternate;
                            free = true;
                            break;
                        }
                    }
                }
            }
            nextCheck = now + 8;
        }
        var offset = (diversion == null ? pad : diversion.home(site)).subtract(heli.position());
        if (height >= returnHeight - .3) clearOfRim = true;
        boolean engaging = clearOfRim && !returning;
        if (engaging) {
            fly();
        } else {
            float error = heli.turnAiVehicleYawToward(yaw, 4);
            if (returning && offset.horizontalDistance() < .12 && Math.abs(error) < 1
                    && heli.getDeltaMovement().horizontalDistance() < .03) descending = true;
        }
        heli.setRoll(Mth.approach(heli.roll(), 0, 3));
        heli.setXRot(Mth.approach(heli.getXRot(), 0, 3));
        var to = engaging ? station.subtract(heli.position()) : offset;
        double speed = clearOfRim && height > returnHeight - 2 ? .4 : .035;
        var horizontal = to.multiply(1, 0, 1).scale(Math.min(.14, speed / Math.max(.01, to.horizontalDistance())));
        boolean land = returning && descending && free;
        double vertical = land ? -Mth.clamp(height * .15, .08, .34)
                : Mth.clamp((returnHeight - height) * .14, -.24, .43);
        if (!free && !clearOfRim && !returning) vertical = 0;
        heli.setAiVehicleInput(land ? DOWN : height < returnHeight - 2 ? UP : VehicleInput.EMPTY);
        heli.setDeltaMovement(horizontal.add(0, vertical, 0));
        return true;
    }

    /** Intact but off its pad: it can no longer be dispatched or ticked home, so the airfield must replace it. */
    boolean stranded() {
        return heli.isAlive() && !heli.isWrecked()
                && !(heli.onGround() && heli.position().distanceToSqr(pad) <= 2.25);
    }

    void release() {
        if (returnUntil == 0) recall();
    }
}
